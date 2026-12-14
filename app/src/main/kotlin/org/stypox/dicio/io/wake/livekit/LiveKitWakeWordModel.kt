package org.stypox.dicio.io.wake.livekit

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import org.stypox.dicio.io.wake.adjustWakeThreshold
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Runs a livekit-wakeword v2 "standard" model (e.g. hey_kafka.onnx).
 *
 * The model is fully self-contained: it takes raw 16 kHz mono audio in 1280-sample
 * (80 ms) chunks, computes its own mel features, and carries its streaming state as
 * explicit inputs/outputs (`chunk`, then `audio`, `sub0..2`, `k`, `v`, `conv`, `ctx`, `step` and the
 * matching `*_out`). State starts as all zeros.
 */
class LiveKitWakeWordModel(modelFile: File, sensitivity: Int = 0) : AutoCloseable {

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = env.createSession(
        modelFile.absolutePath,
        OrtSession.SessionOptions().apply { setIntraOpNumThreads(1) },
    )

    /** Threshold stored in the model's metadata by the trainer (0.5 by default), adjusted by the
     * user's sensitivity setting. */
    val threshold: Float = adjustWakeThreshold(
        session.metadata.customMetadata["threshold"]?.toFloatOrNull() ?: 0.5f,
        sensitivity,
    )

    private val stateNames: List<String> = session.inputNames.filter { it != CHUNK }
    private val stateShapes: Map<String, LongArray> =
        stateNames.associateWith { (session.inputInfo.getValue(it).info as TensorInfo).shape }

    private val chunk = FloatArray(FRAME_SIZE)

    // State tensors for the next run. They're either the zero tensors made in reset()
    // or tensors owned by prevResult, so they're freed by closing whichever owns them.
    private var state: Map<String, OnnxTensor> = emptyMap()
    private var initialState: Map<String, OnnxTensor>? = null
    private var prevResult: OrtSession.Result? = null

    init {
        reset()
    }

    /** Clears the streaming state. Call after a detection and when the mic restarts. */
    fun reset() {
        releaseState()
        val zeros = stateNames.associateWith { name ->
            val shape = stateShapes.getValue(name)
            val size = shape.fold(1L) { acc, d -> acc * d }.toInt()
            if (name == STEP) {
                OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(size)), shape)
            } else {
                OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(size)), shape)
            }
        }
        initialState = zeros
        state = zeros
    }

    /**
     * @param pcm exactly [FRAME_SIZE] samples of 16 kHz mono 16-bit PCM
     * @return wake word score in 0..1
     */
    fun score(pcm: ShortArray): Float {
        require(pcm.size == FRAME_SIZE) { "Expected $FRAME_SIZE samples, got ${pcm.size}" }
        // The model expects floats in [-1, 1], not int16-range values.
        for (i in pcm.indices) chunk[i] = pcm[i] / 32768f

        val result = OnnxTensor.createTensor(
            env, FloatBuffer.wrap(chunk), longArrayOf(1, FRAME_SIZE.toLong())
        ).use { input ->
            session.run(state + (CHUNK to input))
        }

        val score = (result.get(SCORE).get().value as FloatArray)[0]

        // The *_out tensors are owned by `result`, so keep it alive until the next run.
        releaseState()
        state = stateNames.associateWith { result.get(it + OUT_SUFFIX).get() as OnnxTensor }
        prevResult = result
        return score
    }

    /** Convenience: true when the score crosses the threshold; resets state on detection. */
    fun detect(pcm: ShortArray): Boolean {
        val detected = score(pcm) >= threshold
        if (detected) reset()
        return detected
    }

    private fun releaseState() {
        initialState?.values?.forEach { it.close() }
        initialState = null
        prevResult?.close()
        prevResult = null
    }

    override fun close() {
        releaseState()
        session.close()
    }

    companion object {
        const val FRAME_SIZE = 1280 // 80 ms at 16 kHz
        private const val CHUNK = "chunk"
        private const val STEP = "step"
        private const val SCORE = "score"
        private const val OUT_SUFFIX = "_out"
    }
}
