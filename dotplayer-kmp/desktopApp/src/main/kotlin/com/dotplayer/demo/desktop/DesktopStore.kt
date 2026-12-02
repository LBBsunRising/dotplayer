package com.dotplayer.demo.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dotplayer.catalog.DiagnosticLog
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

internal class DesktopStore(
    val directory: File = System.getenv("DOTPLAYER_HOME_DIR")?.let(::File)
        ?: File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "dotplayer"),
    defaultTmdbConfig: File = System.getenv("DOTPLAYER_TMDB_CONFIG")?.let(::File)
        ?: File(directory, "dotplayer-tmdb.local.json"),
) {
    private val file = File(directory, "settings.json")
    private val progressFile = File(directory, "progress.json")
    private val trackFile = File(directory, "tracks.json")
    private val trackLock = File(directory, "tracks.lock")
    private val saved = readJson(file, 4 * 1024 * 1024) ?: JSONObject()
    val diagnostics = DiagnosticLog(File(directory, "diagnostics.log")).apply { enabled = saved.optBoolean("diagnostics") }
    var roots by mutableStateOf(saved.optJSONArray("libraries")?.let { items ->
        (0 until items.length()).mapNotNull { i -> items.optString(i).takeIf(String::isNotBlank)?.let(::File) }
    } ?: listOfNotNull(saved.optString("library").takeIf(String::isNotBlank)?.let(::File)))
    var smbAccounts: Map<String, String> = saved.optJSONObject("smbAccounts")?.let { accounts ->
        accounts.keys().asSequence().mapNotNull { key ->
            accounts.optString(key).takeIf(String::isNotBlank)?.let { key to it }
        }.toMap()
    }.orEmpty()
    private val defaultToken = DesktopToken(saved, "tmdbDefault") { readDefaultToken(defaultTmdbConfig) }
    private val overrideToken = DesktopToken(saved, "tmdbOverride") { null }
    val token: String get() = overrideToken.value ?: defaultToken.value.orEmpty()
    val canRestoreDefault: Boolean get() = !defaultToken.value.isNullOrBlank() && overrideToken.value != null
    var resume = saved.optBoolean("resume", true)
    var volume = saved.optInt("volume", 100).coerceIn(0, 100)
    var rate = saved.optDouble("rate", 1.0).toFloat().coerceIn(.25f, 4f)
    var softwareDecode = saved.optBoolean("softwareDecode", false)
    val matches = linkedMapOf<String, String>()
    private val positions = linkedMapOf<String, Long>()
    private val durations = mutableMapOf<String, Long>()
    private var progressDirty = false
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
        val progress = readJson(progressFile)
        val source = progress ?: saved
        source.optJSONObject("positions")?.let { json ->
            for (key in json.keys()) positions[key] = json.optLong(key)
        }
        source.optJSONObject("durations")?.let { json ->
            for (key in positions.keys) {
                val length = json.optLong(key)
                if (length > 0) durations[key] = length
            }
        }
        progressDirty = progress == null && positions.isNotEmpty()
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
        if ((saved.has("tmdbDefault") || saved.has("tmdbOverride") || progressDirty) && !save(state)) {
            state.message = "无法迁移 Windows 设置，请检查本机数据目录。"
        }
    }

    fun installDefault(token: String) {
        defaultToken.value = token
        overrideToken.value = null
    }

    fun configure(token: String?) {
        overrideToken.value = token
    }

    fun position(clip: Clip): Long = positions[clip.positionKey()].takeIf { resume } ?: 0L

    fun checkpoint(clip: Clip, position: Long, duration: Long = 0L) {
        val key = clip.positionKey() ?: return
        if (position <= 0 && key !in positions) return
        if (positions[key] == position && (durations[key] ?: 0L) == duration) return
        progressDirty = true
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

    fun saveProgress(state: DemoState): Boolean {
        updateWatchProgress(state)
        if (!progressDirty) return true
        val data = JSONObject().put("positions", JSONObject(positions)).put("durations", JSONObject(durations))
        val wrote = writeBytes(progressFile, data.toString().toByteArray())
        progressDirty = !wrote
        return wrote
    }

    fun save(state: DemoState): Boolean {
        if (!saveProgress(state)) return false
        val protectedTokens = try {
            defaultToken.encoded() to overrideToken.encoded()
        } catch (_: IOException) {
            return false
        } catch (_: LinkageError) {
            return false
        }
        val settings = JSONObject()
            .put("version", 2).put("libraries", JSONArray(roots.map(File::getAbsolutePath)))
            .put("smbAccounts", JSONObject(smbAccounts))
            .put("diagnostics", diagnostics.enabled)
            .put("tmdbDefaultProtected", protectedTokens.first).put("tmdbOverrideProtected", protectedTokens.second)
            .put("light", state.isLight()).put("resume", resume)
            .put("volume", volume).put("rate", rate.toDouble()).put("softwareDecode", softwareDecode)
            .put("matches", JSONObject(matches))
            .put("recent", state.recent.asJson()).put("favorites", state.favorites.asJson())
            .put("playlists", JSONArray().apply {
                state.playlists.forEach { put(JSONObject().put("name", it.name).put("clips", it.clips.asJson())) }
            })
        return writeBytes(file, settings.toString().toByteArray())
    }
}

private class DesktopToken(saved: JSONObject, field: String, fallback: () -> String?) {
    private val scope = "dotplayer/token/$field"
    private var ciphertext = saved.optString("${field}Protected").takeIf(String::isNotBlank)
    var value = if (ciphertext != null) {
        runCatching { WindowsSecrets.open(scope, requireNotNull(ciphertext)) }.getOrDefault("")
    } else {
        val legacy = saved.optString(field).takeIf { saved.has(field) }
        if (field == "tmdbOverride" && legacy == "") "" else legacy?.let(::tmdbReadToken) ?: fallback()
    }
    private var protectedValue = value.takeIf { ciphertext != null }

    fun encoded(): String? {
        if (protectedValue != value) {
            ciphertext = value?.let { WindowsSecrets.seal(scope, it) }
            protectedValue = value
        }
        return ciphertext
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
