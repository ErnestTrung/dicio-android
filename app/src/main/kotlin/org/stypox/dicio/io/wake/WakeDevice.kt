package org.stypox.dicio.io.wake

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Copies the model file picked by the user at [source] to [target], replacing any previous one.
 */
suspend fun importWakeModelFile(context: Context, source: Uri, target: File) {
    // Use a partial file to ensure atomicity
    withContext(Dispatchers.IO) {
        val partialFile = File.createTempFile(target.name, ".part", context.cacheDir)
        val inputStream = context.contentResolver.openInputStream(source)
        if (inputStream != null) {
            inputStream.use { source ->
                partialFile.outputStream().use {
                    source.copyTo(it)
                }
            }

            // Remove the previous file if it already exists
            target.delete()
            target.parentFile?.mkdirs()
            val renameOk = partialFile.renameTo(target)
            if (!renameOk) {
                throw IOException("Cannot rename partial file $partialFile to actual file $target")
            }
        }
    }
}

const val MAX_WAKE_SENSITIVITY = 4

/**
 * Moves the model's [threshold] towards 0 for a positive [sensitivity] (more detections) or towards
 * 1 for a negative one (fewer detections), by fifths of the gap, so it never reaches 0 or 1.
 */
fun adjustWakeThreshold(threshold: Float, sensitivity: Int): Float {
    val step = sensitivity.coerceIn(-MAX_WAKE_SENSITIVITY, MAX_WAKE_SENSITIVITY) /
        (MAX_WAKE_SENSITIVITY + 1f)
    return if (step >= 0) threshold * (1 - step) else threshold + (1 - threshold) * -step
}

interface WakeDevice {
    val state: StateFlow<WakeState>

    fun download()

    /**
     * This is blocking and should be called only from the background service.
     * @return `true` if the wake word was detected
     */
    fun processFrame(audio16bitPcm: ShortArray): Boolean

    /**
     * @return the size of audio frames passed to [processFrame]
     */
    fun frameSize(): Int

    fun destroy()

    /**
     * @return `true` only if the model has been loading and is using up precious system resources.
     * Otherwise, return `false`, so that the user of the [WakeDevice] knows it doesn't need to
     * [destroy] this instance to save resources (and possibly recreate it later if needed). This is
     * especially important in case an error occurred during loading, to avoid the error from being
     * destroyed along with the model as soon as [WakeService.onDestroy] ((([WakeService] is stopped
     * if there was an error loading the model))) calls
     * [org.stypox.dicio.di.WakeDeviceWrapper.reinitializeToReleaseResources].
     */
    fun isOccupyingResources(): Boolean

    /**
     * Returns `true` if the wake word is "Hey Dicio", `false` if a custom model is being used
     */
    fun isHeyDicio(): Boolean
}
