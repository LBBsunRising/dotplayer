package com.dotplayer.demo.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.dotplayer.catalog.DiagnosticEvent
import com.dotplayer.catalog.DiagnosticLog
import com.sun.jna.Memory
import com.sun.jna.Pointer
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.awt.GraphicsEnvironment
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

internal data class VideoSize(val width: Int, val height: Int)

internal fun fitVideo(source: VideoSize, display: VideoSize): VideoSize {
    val width = source.width.coerceAtLeast(2)
    val height = source.height.coerceAtLeast(2)
    val maxPixels = 16_777_216.0 // Bound each native or raster buffer to 64 MiB.
    val scale = minOf(1.0, display.width.toDouble() / width, display.height.toDouble() / height,
        sqrt(maxPixels / (width.toDouble() * height)))
    return VideoSize((width * scale).toInt().coerceAtLeast(2), (height * scale).toInt().coerceAtLeast(2))
}

private class Frame(val size: VideoSize) {
    val pitch = ((size.width * 4 + 31) / 32) * 32
    val lines = ((size.height + 31) / 32) * 32
    val bytes = ByteArray(pitch * lines)
    val memory = Memory(bytes.size.toLong())
    val info = ImageInfo(size.width, size.height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
}

internal class DesktopVideoOutput(private val log: DiagnosticLog) : AutoCloseable {
    val bitmap = MutableStateFlow<ImageBitmap?>(null)
    private val buffers = Any()
    private val busy = AtomicBoolean()
    private val displayed = AtomicInteger()
    private val skipped = AtomicInteger()
    private val uploader = Executors.newSingleThreadExecutor { task ->
        Thread(task, "dotplayer-video").apply { isDaemon = true }
    }
    private val displaySize = if (GraphicsEnvironment.isHeadless()) VideoSize(3840, 2160) else {
        val modes = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.displayMode }
        VideoSize(modes.maxOfOrNull { it.width } ?: 3840, modes.maxOfOrNull { it.height } ?: 2160)
    }
    private var frame: Frame? = null

    val format = object : VideoFormat {
        override fun invoke(data: Pointer, chroma: Pointer, width: Pointer, height: Pointer, pitch: Pointer, lines: Pointer): Int {
            val source = VideoSize(width.getInt(0), height.getInt(0))
            val output = Frame(fitVideo(source, displaySize))
            chroma.write(0, "RV32".encodeToByteArray(), 0, 4)
            width.setInt(0, output.size.width)
            height.setInt(0, output.size.height)
            pitch.setInt(0, output.pitch)
            lines.setInt(0, output.lines)
            synchronized(buffers) {
                frame?.memory?.close()
                frame = output
            }
            log.record(DiagnosticEvent.VIDEO_OUTPUT, source.width, source.height, output.size.width, output.size.height)
            return 1
        }
    }

    val cleanup = object : VideoCleanup {
        override fun invoke(data: Pointer?) {
            synchronized(buffers) {
                frame?.memory?.close()
                frame = null
            }
        }
    }

    val lock = object : VideoLock {
        override fun invoke(data: Pointer?, planes: Pointer): Pointer? {
            synchronized(buffers) { planes.setPointer(0, frame?.memory) }
            return null
        }
    }

    val display = object : VideoDisplay {
        override fun invoke(data: Pointer?, picture: Pointer?) {
            if (!busy.compareAndSet(false, true)) {
                skipped.incrementAndGet()
                return
            }
            try {
                val current = synchronized(buffers) {
                    frame?.also { it.memory.read(0, it.bytes, 0, it.bytes.size) }
                }
                if (current == null) {
                    busy.set(false)
                    return
                }
                uploader.execute {
                    try {
                        val image = Image.makeRaster(current.info, current.bytes, current.pitch).toComposeImageBitmap()
                        synchronized(buffers) {
                            if (frame === current) {
                                bitmap.value = image
                                displayed.incrementAndGet()
                            }
                        }
                    } catch (error: RuntimeException) {
                        log.record(DiagnosticEvent.MEDIA_ERROR, error = error)
                    } finally {
                        busy.set(false)
                    }
                }
            } catch (error: RuntimeException) {
                busy.set(false)
                log.record(DiagnosticEvent.MEDIA_ERROR, error = error)
            }
        }
    }

    fun reset() {
        synchronized(buffers) {
            frame?.memory?.close()
            frame = null
            bitmap.value = null
        }
        val drawn = displayed.getAndSet(0)
        val dropped = skipped.getAndSet(0)
        if (drawn + dropped > 0) log.record(DiagnosticEvent.VIDEO_FRAMES, drawn, dropped)
    }

    override fun close() {
        reset()
        uploader.shutdownNow()
    }
}
