package org.stypox.dicio.io.wake.livekit

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.stypox.dicio.io.wake.WakeDevice
import org.stypox.dicio.io.wake.WakeState
import java.io.File
import java.io.IOException

class LiveKitWakeWordDevice(
    @ApplicationContext appContext: Context,
    private val sensitivity: Int,
) : WakeDevice {
    private val modelFile = modelFile(appContext)
    private val _state = MutableStateFlow(stateFromModelFile())
    override val state: StateFlow<WakeState> = _state

    private var model: LiveKitWakeWordModel? = null

    private fun stateFromModelFile() =
        if (modelFile.exists()) WakeState.NotLoaded else WakeState.NoModel

    // there is nothing to download, the model is imported from settings; this is also what
    // the "Retry" button calls after an ErrorLoading
    override fun download() {
        _state.value = stateFromModelFile()
    }

    override fun processFrame(audio16bitPcm: ShortArray): Boolean {
        if (model == null) {
            if (_state.value.let { it != WakeState.NotLoaded && it !is WakeState.ErrorLoading }) {
                throw IOException("No livekit-wakeword model has been imported yet")
            }

            try {
                _state.value = WakeState.Loading
                model = LiveKitWakeWordModel(modelFile, sensitivity)
                _state.value = WakeState.Loaded
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to load model", t)
                _state.value = WakeState.ErrorLoading(t)
                throw t
            }
        }

        // destroy() may be called from another thread while the model is running
        return synchronized(this) { model?.detect(audio16bitPcm) ?: false }
    }

    override fun frameSize(): Int = LiveKitWakeWordModel.FRAME_SIZE

    override fun isOccupyingResources(): Boolean = model != null

    override fun destroy() = synchronized(this) {
        model?.close()
        model = null
    }

    override fun isHeyDicio(): Boolean = false

    companion object {
        val TAG = LiveKitWakeWordDevice::class.simpleName

        fun modelFile(context: Context) = File(context.filesDir, "livekitWakeWord/model.onnx")
    }
}
