package com.dotplayer.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import android.util.LruCache
import com.dotplayer.catalog.filmConnection
import com.dotplayer.catalog.readCachedPoster
import com.dotplayer.catalog.readFilmBytes
import com.dotplayer.catalog.safePosterSize
import com.dotplayer.catalog.trimPosterCache
import com.dotplayer.catalog.trustedPoster
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

internal fun filmStorageKey(value: String): String = com.dotplayer.catalog.filmStorageKey(value)

internal class FilmArtwork(context: Context) {
    // Reuse the poster directory from the previous version.
    private val artwork by lazy { File(context.cacheDir, "omdb-posters").also { trimPosterCache(it) } }
    private val downloads = Semaphore(3)
    private val bitmaps = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    suspend fun poster(url: String): Bitmap? {
        val address = trustedPoster(url) ?: return null
        bitmaps.get(address)?.let { return it }
        return downloads.withPermit {
            withContext(Dispatchers.IO) {
                bitmaps.get(address)?.let { return@withContext it }
                val file = File(artwork, filmStorageKey(address))
                val stored = readCachedPoster(file, 6 * 1024 * 1024)
                val cached = stored?.let(::decodePoster)
                if (cached != null) {
                    bitmaps.put(address, cached)
                    return@withContext cached
                }
                val bytes = try {
                    val connection = filmConnection(address, "image/*")
                    try {
                        if (connection.responseCode !in 200..299) return@withContext null
                        connection.inputStream.use { it.readFilmBytes(6 * 1024 * 1024) }
                    } finally {
                        connection.disconnect()
                    }
                } catch (_: IOException) {
                    return@withContext null
                }
                ensureActive()
                val bitmap = decodePoster(bytes) ?: return@withContext null
                bitmaps.put(address, bitmap)
                writeFilmCache(file, bytes)
                trimPosterCache(artwork)
                bitmap
            }
        }
    }
}

private fun decodePoster(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (!safePosterSize(bounds.outWidth, bounds.outHeight)) return null
    var sample = 1
    while (bounds.outWidth / sample > 800 || bounds.outHeight / sample > 1_200) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

internal fun readFilmCache(file: File): JSONObject? {
    if (!file.exists()) return null
    return try {
        JSONObject(AtomicFile(file).readFully().toString(Charsets.UTF_8))
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }
}

@Synchronized
internal fun writeFilmCache(file: File, bytes: ByteArray) {
    file.parentFile?.mkdirs()
    val atomic = AtomicFile(file)
    try {
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            atomic.finishWrite(stream)
        } catch (_: IOException) {
            atomic.failWrite(stream)
        }
    } catch (_: IOException) {
        // A live result remains available when the cache cannot be written.
    }
}
