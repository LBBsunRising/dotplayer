package com.dotplayer.demo.desktop

import com.dotplayer.catalog.readFilmBytes
import com.dotplayer.catalog.readTmdbConfig
import com.dotplayer.catalog.tmdbReadToken
import com.dotplayer.demo.Clip
import com.dotplayer.demo.DemoState
import com.dotplayer.demo.FilmTrackSettings
import com.dotplayer.demo.Playlist
import com.dotplayer.demo.TrackMemory
import com.dotplayer.demo.WatchProgress
import com.dotplayer.demo.isStream
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

private val trackWrites = Any()

internal class DesktopStore {
    val directory = System.getenv("DOTPLAYER_HOME_DIR")?.let(::File)
        ?: File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "dotplayer")
    private val file = File(directory, "settings.json")
    private val trackFile = File(directory, "tracks.json")
    private val trackLock = File(directory, "tracks.lock")
    private val saved = readJson(file, 4 * 1024 * 1024) ?: JSONObject()
    var root: File? = saved.optString("library").takeIf { it.isNotBlank() }?.let(::File)
    private var defaultToken = tmdbReadToken(saved.optString("tmdbDefault")).orEmpty().ifBlank {
        val config = System.getenv("DOTPLAYER_TMDB_CONFIG")?.let(::File)
            ?: File(directory, "dotplayer-tmdb.local.json")
        readDefaultToken(config).orEmpty()
    }
    private var overrideToken = saved.optString("tmdbOverride").takeIf { saved.has("tmdbOverride") }
    val token: String get() = overrideToken ?: defaultToken
    val canRestoreDefault: Boolean get() = defaultToken.isNotBlank() && overrideToken != null
    var resume = saved.optBoolean("resume", true)
    var volume = saved.optInt("volume", 100).coerceIn(0, 100)
    var rate = saved.optDouble("rate", 1.0).toFloat().coerceIn(.25f, 4f)
    var softwareDecode = saved.optBoolean("softwareDecode", false)
    val matches = linkedMapOf<String, String>()
    private val positions = linkedMapOf<String, Long>()
    private val durations = mutableMapOf<String, Long>()
    val trackMemory: TrackMemory get() = TrackMemory.decode(readJson(trackFile)?.toString())

    fun rememberTracks(id: String, change: (FilmTrackSettings) -> FilmTrackSettings): Boolean = synchronized(trackWrites) {
        try {
            Files.createDirectories(directory.toPath())
            FileChannel.open(trackLock.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
                channel.lock().use {
                    val updated = trackMemory.remember(id, change)
                    writeBytes(trackFile, updated.encode().toByteArray())
                }
            }
        } catch (_: IOException) {
            false
        }
    }

    init {
        saved.optJSONObject("matches")?.let { json ->
            for (key in json.keys()) matches[key] = json.optString(key)
        }
        saved.optJSONObject("positions")?.let { json ->
            for (key in json.keys()) positions[key] = json.optLong(key)
        }
        saved.optJSONObject("durations")?.let { json ->
            for (key in positions.keys) {
                val length = json.optLong(key)
                if (length > 0) durations[key] = length
            }
        }
    }

    fun restore(state: DemoState) {
        state.setLight(saved.optBoolean("light"))
        state.recent.addAll(saved.optJSONArray("recent").clips())
        state.favorites.addAll(saved.optJSONArray("favorites").clips())
        saved.optJSONArray("playlists")?.let { lists ->
            for (index in 0 until lists.length()) {
                val row = lists.optJSONObject(index) ?: continue
                val name = row.optString("name")
                val clips = row.optJSONArray("clips").clips()
                if (name.isNotBlank() && clips.isNotEmpty()) state.playlists.add(Playlist(name, clips))
            }
        }
        state.hasTmdbToken = token.isNotBlank()
        updateWatchProgress(state)
    }

    fun installDefault(token: String) {
        defaultToken = token
        overrideToken = null
    }

    fun configure(token: String?) {
        overrideToken = token
    }

    fun position(clip: Clip): Long = positions[clip.positionKey()].takeIf { resume } ?: 0L

    fun checkpoint(clip: Clip, position: Long, duration: Long = 0L) {
        val key = clip.positionKey() ?: return
        positions.remove(key)
        durations.remove(key)
        if (position > 0) {
            positions[key] = position
            if (duration > 0) durations[key] = duration
        }
        if (positions.size > 750) {
            val oldest = positions.keys.first()
            positions.remove(oldest)
            durations.remove(oldest)
        }
    }

    private fun updateWatchProgress(state: DemoState) {
        state.watchProgress = if (resume) state.recent.mapNotNull { clip ->
            val address = clip.address ?: return@mapNotNull null
            val position = positions[address]?.takeIf { it > 0 } ?: return@mapNotNull null
            WatchProgress(address, position, durations[address] ?: 0L)
        } else emptyList()
    }

    fun save(state: DemoState): Boolean {
        updateWatchProgress(state)
        val settings = JSONObject()
            .put("version", 1).put("library", root?.absolutePath)
            .put("tmdbDefault", defaultToken).put("tmdbOverride", overrideToken)
            .put("light", state.isLight()).put("resume", resume)
            .put("volume", volume).put("rate", rate.toDouble()).put("softwareDecode", softwareDecode)
            .put("positions", JSONObject(positions)).put("durations", JSONObject(durations)).put("matches", JSONObject(matches))
            .put("recent", state.recent.asJson()).put("favorites", state.favorites.asJson())
            .put("playlists", JSONArray().apply {
                state.playlists.forEach { put(JSONObject().put("name", it.name).put("clips", it.clips.asJson())) }
            })
        return writeBytes(file, settings.toString().toByteArray())
    }
}

internal fun readDefaultToken(file: File): String? = try {
    file.inputStream().use(::readTmdbConfig)
} catch (_: IOException) {
    null
} catch (_: org.json.JSONException) {
    null
}

internal fun readJson(file: File, maxBytes: Int = 4 * 1024 * 1024): JSONObject? = try {
    JSONObject(file.inputStream().use { it.readFilmBytes(maxBytes) }.toString(Charsets.UTF_8))
} catch (_: IOException) {
    null
} catch (_: org.json.JSONException) {
    null
}

internal fun writeBytes(file: File, bytes: ByteArray): Boolean {
    try {
        val parent = file.parentFile.toPath()
        Files.createDirectories(parent)
        val temp = Files.createTempFile(parent, ".dotplayer-", ".tmp")
        try {
            Files.write(temp, bytes)
            try {
                Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
        return true
    } catch (_: IOException) {
        return false
    }
}

private fun Clip.positionKey(): String? {
    if (isStream(address)) return null
    return address ?: "#sample"
}

private fun List<Clip>.asJson() = JSONArray().apply {
    for (clip in this@asJson) {
        if (!isStream(clip.address)) put(JSONObject().put("title", clip.title).put("address", clip.address))
    }
}

private fun JSONArray?.clips(): List<Clip> = buildList {
    if (this@clips != null) {
        for (index in 0 until length()) {
            val row = optJSONObject(index) ?: continue
            val title = row.optString("title")
            val address = row.optString("address").takeIf { it.isNotBlank() }
            if (title.isNotBlank() && !isStream(address)) add(Clip(title, address))
        }
    }
}
