package org.stypox.dicio.io.speech

import android.content.Context
import android.media.AudioFormat
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import org.dicio.skill.context.SpeechOutputDevice
import org.stypox.dicio.R
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.sqrt

class AndroidTtsSpeechDevice(private var context: Context, locale: Locale) : SpeechOutputDevice {
    private var textToSpeech: TextToSpeech? = null
    private var initializedCorrectly = false
    private val runnablesWhenFinished: MutableList<Runnable> = ArrayList()
    private var lastUtteranceId = 0

    // TTS callbacks arrive on binder threads, while speechLevel() is called by the UI thread
    private val envelopes = ConcurrentHashMap<String, SpeechEnvelope>()
    private class Playing(val utteranceId: String, val startNanos: Long)
    @Volatile
    private var playing: Playing? = null

    init {
        textToSpeech = TextToSpeech(context) { status: Int ->
            if (status == TextToSpeech.SUCCESS) {
                textToSpeech?.run {
                    val errorCode = setLanguage(locale)
                    if (errorCode >= 0) { // errors are -1 or -2
                        initializedCorrectly = true
                        setOnUtteranceProgressListener(object :
                            UtteranceProgressListener() {
                            override fun onStart(utteranceId: String) {
                                // called when playback of the utterance begins
                                playing = Playing(utteranceId, System.nanoTime())
                            }

                            override fun onBeginSynthesis(
                                utteranceId: String,
                                sampleRateInHz: Int,
                                audioFormat: Int,
                                channelCount: Int
                            ) {
                                // shortcut: only 16-bit PCM is measured (what most engines use),
                                // other formats leave the orb still; decode them if that matters
                                if (audioFormat == AudioFormat.ENCODING_PCM_16BIT) {
                                    envelopes[utteranceId] =
                                        SpeechEnvelope(sampleRateInHz, channelCount)
                                }
                            }

                            override fun onAudioAvailable(utteranceId: String, audio: ByteArray) {
                                envelopes[utteranceId]?.add(audio)
                            }

                            override fun onStop(utteranceId: String, interrupted: Boolean) {
                                forgetUtterance(utteranceId)
                            }

                            override fun onDone(utteranceId: String) {
                                forgetUtterance(utteranceId)
                                if ("dicio_$lastUtteranceId" == utteranceId) {
                                    // run only when the last enqueued utterance is finished
                                    for (runnable in runnablesWhenFinished) {
                                        runnable.run()
                                    }
                                    runnablesWhenFinished.clear()
                                }
                            }

                            @Suppress("OVERRIDE_DEPRECATION")
                            @Deprecated("")
                            override fun onError(utteranceId: String) {
                                forgetUtterance(utteranceId)
                            }
                        })
                    } else {
                        Log.e(TAG, "Unsupported language: $errorCode")
                        handleInitializationError(R.string.android_tts_unsupported_language)
                    }
                }
            } else {
                Log.e(TAG, "TTS error: $status")
                handleInitializationError(R.string.android_tts_error)
            }
        }
    }

    override fun speak(speechOutput: String) {
        if (initializedCorrectly) {
            lastUtteranceId += 1
            textToSpeech?.speak(
                speechOutput, TextToSpeech.QUEUE_ADD, null,
                "dicio_$lastUtteranceId"
            )
        } else {
            Toast.makeText(context, speechOutput, Toast.LENGTH_LONG).show()
        }
    }

    override fun stopSpeaking() {
        textToSpeech?.stop()
        playing = null
        envelopes.clear()
    }

    /**
     * @return the loudness (0..1) of the audio being played right now, or null if nothing is being
     * played. Synthesis runs ahead of playback, so levels are looked up by playback time.
     */
    fun speechLevel(): Float? {
        val playing = playing ?: return null
        // on API < 24 there are no audio callbacks, hence no envelope
        val envelope = envelopes[playing.utteranceId] ?: return 0f
        // playback can only start once the first audio chunk has been synthesized
        val startNanos = max(playing.startNanos, envelope.firstAudioNanos)
        val index = (System.nanoTime() - startNanos) / (SpeechEnvelope.WINDOW_MS * 1_000_000L)
        return envelope.levelAt(index.toInt()) ?: 0f
    }

    private fun forgetUtterance(utteranceId: String) {
        envelopes.remove(utteranceId)
        if (playing?.utteranceId == utteranceId) {
            playing = null
        }
    }

    override val isSpeaking: Boolean
        get() = textToSpeech?.isSpeaking == true

    override fun runWhenFinishedSpeaking(runnable: Runnable) {
        if (isSpeaking) {
            runnablesWhenFinished.add(runnable)
        } else {
            runnable.run()
        }
    }

    override fun cleanup() {
        textToSpeech?.apply {
            shutdown()
            textToSpeech = null
        }
    }

    private fun handleInitializationError(@StringRes errorString: Int) {
        Toast.makeText(context, errorString, Toast.LENGTH_SHORT).show()
        cleanup()
    }

    companion object {
        val TAG: String = AndroidTtsSpeechDevice::class.simpleName!!
    }
}

/**
 * Loudness of 16-bit PCM audio, as one RMS level (0..1) per [WINDOW_MS] of audio. [add] may be
 * called from a different thread than [levelAt].
 */
class SpeechEnvelope(sampleRate: Int, channelCount: Int) {
    private val windowSamples = max(1, sampleRate * channelCount * WINDOW_MS / 1000)
    private val levels = ArrayList<Float>()
    private var sumOfSquares = 0.0
    private var samplesInWindow = 0

    @Volatile
    var firstAudioNanos = 0L
        private set

    fun add(pcm16: ByteArray) {
        if (firstAudioNanos == 0L) {
            firstAudioNanos = System.nanoTime()
        }
        // TTS audio is in native byte order
        val samples = ByteBuffer.wrap(pcm16).order(ByteOrder.nativeOrder()).asShortBuffer()
        while (samples.hasRemaining()) {
            val sample = samples.get() / 32768.0
            sumOfSquares += sample * sample
            samplesInWindow += 1
            if (samplesInWindow == windowSamples) {
                val level = sqrt(sumOfSquares / windowSamples).toFloat()
                synchronized(levels) { levels.add(level) }
                sumOfSquares = 0.0
                samplesInWindow = 0
            }
        }
    }

    fun levelAt(index: Int): Float? = synchronized(levels) { levels.getOrNull(index) }

    companion object {
        const val WINDOW_MS = 30
    }
}
