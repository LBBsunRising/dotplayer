package com.dotplayer.catalog

import java.io.File
import java.io.IOException

private val posterFileName = Regex("[0-9a-f]{64}(\\.img)?")

fun safePosterSize(width: Int, height: Int): Boolean =
    width in 1..4096 && height in 1..4096 && width.toLong() * height <= 8_388_608L

fun readCachedPoster(file: File, maxBytes: Int): ByteArray? = try {
    file.inputStream().use { it.readFilmBytes(maxBytes) }.also {
        val now = System.currentTimeMillis()
        if (now - file.lastModified() > 30L * 60 * 1000) file.setLastModified(now)
    }
} catch (_: IOException) {
    null
} catch (_: SecurityException) {
    null
}

@Synchronized
fun trimPosterCache(directory: File, maxBytes: Long = 128L * 1024 * 1024, maxFiles: Int = 800) {
    val files = directory.listFiles { file -> file.isFile && posterFileName.matches(file.name) } ?: return
    var bytes = files.sumOf(File::length)
    var count = files.size
    if (bytes <= maxBytes && count <= maxFiles) return
    for (file in files.sortedBy(File::lastModified)) {
        if (bytes <= maxBytes && count <= maxFiles) break
        val size = file.length()
        if (file.delete()) {
            bytes -= size
            count--
        }
    }
}
