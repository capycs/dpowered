package dev.ivtracker

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler

/**
 * Mirrors the screen into an ImageReader and keeps only the newest frame.
 *
 * Android 14+ allows exactly one createVirtualDisplay() per consent, so the
 * display is created once per session and frames are grabbed on demand.
 */
class ScreenGrabber(
    projection: MediaProjection,
    private val width: Int,
    private val height: Int,
    densityDpi: Int,
    handler: Handler,
) {
    private val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
    private val lock = Any()
    private var latest: Image? = null
    private val display: VirtualDisplay

    init {
        reader.setOnImageAvailableListener({ r ->
            val img = try {
                r.acquireLatestImage()
            } catch (e: IllegalStateException) {
                null // all buffers in use; the next frame will come
            } ?: return@setOnImageAvailableListener
            synchronized(lock) {
                latest?.close()
                latest = img
            }
        }, handler)
        display = projection.createVirtualDisplay(
            "iv-tracker-capture", width, height, densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, handler,
        ) ?: run {
            reader.close()
            throw IllegalStateException("System refused to create the capture display")
        }
    }

    /** Copy of the most recent frame, or null if nothing has been drawn yet. */
    fun capture(): Bitmap? = synchronized(lock) {
        val img = latest ?: return null
        val plane = img.planes[0]
        val buffer = plane.buffer.apply { rewind() }
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * width
        val padded = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        if (rowPadding == 0) padded else Bitmap.createBitmap(padded, 0, 0, width, height).also { padded.recycle() }
    }

    fun release() {
        display.release()
        synchronized(lock) {
            latest?.close()
            latest = null
        }
        reader.close()
    }
}
