package com.dotplayer.catalog

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

fun filmStorageKey(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(Locale.ROOT, it) }

private val posterHosts = setOf(
    "image.tmdb.org", "m.media-amazon.com", "ia.media-imdb.com",
    "images-na.ssl-images-amazon.com", "images.amazon.com", "images.imdb.com",
)

fun trustedPoster(url: String): String? {
    val uri = try { URI(url) } catch (_: java.net.URISyntaxException) { return null }
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (host !in posterHosts || uri.userInfo != null || uri.port !in setOf(-1, 80, 443) ||
        uri.scheme !in setOf("http", "https")
    ) return null
    return "https://$host" + (uri.rawPath ?: "") + (uri.rawQuery?.let { "?$it" } ?: "")
}

fun filmConnection(address: String, accepts: String): HttpsURLConnection =
    (URI(address).toURL().openConnection() as HttpsURLConnection).apply {
        connectTimeout = 8_000
        readTimeout = 12_000
        instanceFollowRedirects = false
        setRequestProperty("Accept", accepts)
        setRequestProperty("User-Agent", "dotplayer")
    }

fun InputStream.readFilmBytes(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    while (true) {
        val size = read(buffer)
        if (size < 0) break
        if (out.size() + size > limit) throw IOException("Response too large")
        out.write(buffer, 0, size)
    }
    return out.toByteArray()
}
