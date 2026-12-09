package org.stypox.dicio.io.input.parakeet

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.stypox.dicio.di.LocaleManager
import org.stypox.dicio.io.input.InputEvent
import org.stypox.dicio.io.input.SttInputDevice
import org.stypox.dicio.io.input.SttState
import org.stypox.dicio.ui.util.Progress
import org.stypox.dicio.util.FileToDownload
import org.stypox.dicio.util.LocaleUtils
import org.stypox.dicio.util.distinctUntilChangedBlockingFirst
import org.stypox.dicio.util.downloadBinaryFilesWithPartial
import java.io.File
import java.io.IOException

/**
 * Runs NVIDIA's Parakeet through sherpa-onnx. Unlike Vosk, Parakeet transcribes a whole sentence at
 * once, so it only needs to be loaded by the time the user stops speaking. Therefore listening
 * starts right away, even while the model is still loading.
 */
class ParakeetInputDevice(
    @ApplicationContext appContext: Context,
    private val okHttpClient: OkHttpClient,
    localeManager: LocaleManager,
    private val silencesBeforeStop: StateFlow<Int>,
) : SttInputDevice {

    private val cacheDir = appContext.cacheDir
    private val modelDir = File(appContext.filesDir, "parakeet")
    private val encoder = modelFile("$PARAKEET_URL/encoder.int8.onnx")
    private val decoder = modelFile("$PARAKEET_URL/decoder.int8.onnx")
    private val joiner = modelFile("$PARAKEET_URL/joiner.int8.onnx")
    private val tokens = modelFile("$PARAKEET_URL/tokens.txt")
    private val vad = modelFile(VAD_URL)
    private val allFiles = listOf(encoder, decoder, joiner, tokens, vad)

    private val _uiState = MutableStateFlow<SttState>(SttState.NotInitialized)
    override val uiState: StateFlow<SttState> = _uiState

    // all of the fields below must only be changed while synchronized on this

    /** The state to show when not listening */
    private var idleState: SttState = SttState.NotInitialized
        @Synchronized set(value) {
            field = value
            updateUiState()
        }

    /** Not `null` only while listening */
    private var eventListener: ((InputEvent) -> Unit)? = null
        set(value) {
            field = value
            updateUiState()
        }

    /** Not `null` only if the model is loading, is loaded, or failed to load */
    private var recognizer: Deferred<OfflineRecognizer>? = null

    private var downloadJob: Job? = null
    private var listenJob: Job? = null

    /** Held while listening, to not release the [recognizer] while it is being used */
    private val listenMutex = Mutex()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    init {
        val (firstSupported, nextSupportedFlow) = localeManager.locale
            .map { LocaleUtils.isLocaleSupported(it, LANGUAGES) }
            .distinctUntilChangedBlockingFirst()

        initialize(firstSupported)
        scope.launch {
            nextSupportedFlow.collect { supported ->
                unload()
                initialize(supported)
            }
        }
    }

    private fun modelFile(url: String) =
        FileToDownload(url, File(modelDir, url.substringAfterLast('/')))

    private fun updateUiState() {
        _uiState.value = if (eventListener == null) idleState else SttState.Listening
    }

    @Synchronized
    private fun initialize(isLanguageSupported: Boolean) {
        if (!isLanguageSupported) {
            idleState = SttState.NotAvailable
        } else if (allFiles.any(FileToDownload::needsToBeDownloaded)) {
            download()
        } else {
            idleState = SttState.NotLoaded
        }
    }

    // shortcut: restarts from zero if the app is killed, resume with HTTP ranges if that's a problem
    private fun download() {
        idleState = SttState.Downloading(Progress.UNKNOWN)
        downloadJob = scope.launch {
            try {
                modelDir.mkdirs()
                downloadBinaryFilesWithPartial(allFiles, okHttpClient, cacheDir) { progress ->
                    idleState = SttState.Downloading(progress)
                }
                idleState = SttState.NotLoaded
            } catch (e: IOException) {
                Log.e(TAG, "Can't download Parakeet model", e)
                idleState = SttState.ErrorDownloading(e)
            }
        }
    }

    private fun load() {
        idleState = SttState.Loading(thenStartListening = false)
        recognizer = scope.async {
            try {
                val recognizer = OfflineRecognizer(
                    config = OfflineRecognizerConfig(
                        modelConfig = OfflineModelConfig(
                            transducer = OfflineTransducerModelConfig(
                                encoder = encoder.file.path,
                                decoder = decoder.file.path,
                                joiner = joiner.file.path,
                            ),
                            tokens = tokens.file.path,
                            modelType = "nemo_transducer",
                            numThreads = THREAD_COUNT,
                        )
                    )
                )
                onLoadFinished(SttState.Loaded)
                recognizer
            } catch (t: Throwable) {
                Log.e(TAG, "Can't load Parakeet model", t)
                onLoadFinished(SttState.ErrorLoading(t))
                throw t
            }
        }
    }

    @Synchronized
    private fun onLoadFinished(state: SttState) {
        // the state is not Loading anymore if unload() was called in the meantime
        if (idleState is SttState.Loading) {
            idleState = state
        }
    }

    @Synchronized
    override fun tryLoad(thenStartListeningEventListener: ((InputEvent) -> Unit)?): Boolean {
        if (idleState == SttState.NotLoaded || idleState is SttState.ErrorLoading) {
            load()
        }
        val recognizer = recognizer ?: return false

        if (thenStartListeningEventListener != null) {
            if (eventListener != null) {
                return false // already listening
            }
            startListening(recognizer, thenStartListeningEventListener)
        }
        return true
    }

    @Synchronized
    override fun onClick(eventListener: (InputEvent) -> Unit) {
        if (idleState is SttState.ErrorDownloading) {
            download() // retry
        } else if (this.eventListener != null) {
            stopListening()
        } else {
            tryLoad(eventListener)
        }
    }

    private fun startListening(
        recognizer: Deferred<OfflineRecognizer>,
        eventListener: (InputEvent) -> Unit,
    ) {
        this.eventListener = eventListener
        listenJob = scope.launch {
            val event = try {
                listenMutex.withLock { listen(recognizer) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(TAG, "Error while listening", t)
                InputEvent.Error(t)
            }

            withContext(Dispatchers.Main) {
                synchronized(this@ParakeetInputDevice) {
                    // not active if stopListening() was called in the meantime
                    if (isActive) {
                        finishListening(event)
                    }
                }
            }
        }
    }

    override fun stopListening() = finishListening(InputEvent.None)

    @Synchronized
    private fun finishListening(event: InputEvent) {
        val eventListener = eventListener ?: return
        this.eventListener = null
        listenJob?.cancel()
        eventListener(event)
    }

    /**
     * Records until the user has said something and then stopped speaking.
     */
    @SuppressLint("MissingPermission") // without permission startRecording() throws an exception
    private suspend fun listen(recognizer: Deferred<OfflineRecognizer>): InputEvent {
        var voiceDetector: Vad? = null
        val audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            AUDIO_BUFFER_BYTES,
        )

        try {
            // start recording before doing anything else, to not miss the beginning of the speech
            audioRecord.startRecording()
            voiceDetector = Vad(
                config = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = vad.file.path,
                        minSilenceDuration = SILENCE_AFTER_SPEECH_SECONDS,
                        minSpeechDuration = MIN_SPEECH_SECONDS,
                        maxSpeechDuration = MAX_SPEECH_SECONDS,
                    )
                )
            )

            val maxSilentSamples =
                silencesBeforeStop.value * SILENT_INTERVAL_SECONDS * SAMPLE_RATE
            var silentSamples = 0
            val audio = ShortArray(AUDIO_FRAME_SAMPLES)
            // the voice detector's own recording often misses the first word, so make another one
            val speech = ArrayDeque<FloatArray>()

            while (currentCoroutineContext().isActive && silentSamples < maxSilentSamples) {
                val count = audioRecord.read(audio, 0, audio.size)
                if (count <= 0) {
                    throw IOException("Can't read from the microphone: $count")
                }
                val frame = FloatArray(count) { audio[it] / 32768.0f }
                speech.addLast(frame)
                voiceDetector.acceptWaveform(frame)

                if (!voiceDetector.empty()) {
                    // the user stopped speaking
                    voiceDetector.pop()
                    val text = transcribe(recognizer.await(), speech)
                    if (text.isNotEmpty()) {
                        return InputEvent.Final(listOf(Pair(text, 1.0f)))
                    } // else it was just noise, so keep listening
                    speech.clear()
                }

                if (voiceDetector.isSpeechDetected()) {
                    silentSamples = 0
                } else {
                    silentSamples += count
                    if (speech.size > FRAMES_BEFORE_SPEECH) {
                        speech.removeFirst()
                    }
                }
            }
            return InputEvent.None
        } finally {
            audioRecord.release()
            voiceDetector?.release()
        }
    }

    private fun transcribe(recognizer: OfflineRecognizer, frames: Collection<FloatArray>): String {
        val samples = FloatArray(frames.sumOf { it.size })
        var offset = 0
        for (frame in frames) {
            frame.copyInto(samples, offset)
            offset += frame.size
        }

        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            return trimPunctuation(recognizer.getResult(stream).text)
        } finally {
            stream.release()
        }
    }

    /**
     * Stops anything that is going on and frees the RAM used by the model.
     */
    private suspend fun unload() {
        val prevRecognizer = synchronized(this) {
            idleState = SttState.NotInitialized
            stopListening()
            downloadJob?.cancel()
            recognizer.also { recognizer = null }
        }

        downloadJob?.join()
        listenMutex.withLock {
            // loading can't be interrupted, so wait for it to finish
            runCatching { prevRecognizer?.await()?.release() }
        }
    }

    override suspend fun destroy() {
        unload()
        scope.cancel()
    }

    companion object {
        private val TAG = ParakeetInputDevice::class.simpleName

        private const val SAMPLE_RATE = 16000
        private const val AUDIO_FRAME_SAMPLES = 512 // the voice detector processes these many at once
        private const val AUDIO_BUFFER_BYTES = 2 * 2 * SAMPLE_RATE // 2 seconds of 16-bit samples
        private const val FRAMES_BEFORE_SPEECH = SAMPLE_RATE / AUDIO_FRAME_SAMPLES // 1 second
        private const val THREAD_COUNT = 4
        private const val MIN_SPEECH_SECONDS = 0.1f
        private const val MAX_SPEECH_SECONDS = 20.0f

        // these are similar to what Vosk does
        private const val SILENCE_AFTER_SPEECH_SECONDS = 0.75f
        private const val SILENT_INTERVAL_SECONDS = 5

        private const val PARAKEET_URL = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/ed5d745623472f97cfc2e6c2916ee248798fc5a8"
        private const val VAD_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"

        /** The same model supports all of these languages */
        private val LANGUAGES = listOf(
            "bg", "cs", "da", "de", "el", "en", "es", "et", "fi", "fr", "hr", "hu", "it", "lt",
            "lv", "mt", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "uk",
        )
    }
}

/**
 * Parakeet writes full sentences ("How's the weather in Paris?"), but the punctuation at the end
 * must not become part of what skills extract from the sentence ("Paris?").
 */
internal fun trimPunctuation(text: String): String =
    text.trim { it.isWhitespace() || it in ".,;:!?…¿¡" }
