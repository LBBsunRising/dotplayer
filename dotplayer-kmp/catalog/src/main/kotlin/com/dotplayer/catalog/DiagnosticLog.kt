package com.dotplayer.catalog

import java.io.File
import java.io.IOException

enum class DiagnosticEvent {
    MEDIA_OPEN, MEDIA_ERROR, SOFTWARE_RETRY, NATIVE_LOAD, WINDOWS_PICKER, SMB_READ, VIDEO_OUTPUT, VIDEO_FRAMES
}

class DiagnosticLog(private val file: File) {
    @Volatile var enabled = false

    @Synchronized
    fun record(event: DiagnosticEvent, vararg values: Int, error: Throwable? = null) {
        if (!enabled) return
        val exception = error?.javaClass?.simpleName.orEmpty()
        val line = "${System.currentTimeMillis()} ${event.name} ${values.joinToString(" ")} $exception\n"
        try {
            file.parentFile?.mkdirs()
            if (file.length() + line.length > limit) file.writeText(line) else file.appendText(line)
        } catch (_: IOException) {
            // Playback can continue with an unavailable diagnostics directory.
        } catch (_: SecurityException) {
        }
    }

    @Synchronized
    fun read(): ByteArray = try {
        file.inputStream().use { it.readFilmBytes(limit) }
    } catch (_: IOException) {
        byteArrayOf()
    } catch (_: SecurityException) {
        byteArrayOf()
    }

    private companion object { const val limit = 128 * 1024 }
}
