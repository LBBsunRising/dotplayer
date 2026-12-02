package com.dotplayer.demo

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

data class TrackChoice(
    val id: Int,
    val name: String,
    val language: String? = null,
    val externalFile: String? = null,
) {
    companion object {
        fun external(name: String, file: String): TrackChoice =
            TrackChoice(-2, name, trackLanguage(null, name), file)
    }
}

data class FilmTrackSettings(
    val audio: TrackChoice? = null,
    val subtitles: TrackChoice? = null,
    val subtitleDelayMs: Int? = null,
) {
    fun preferredLanguage(subtitles: Boolean): String? {
        val track = if (subtitles) this.subtitles else audio
        return if (subtitles && track?.id == -1) Disabled else track?.language
    }

    fun encode(): String = toJson().toString()

    internal fun toJson(): JsonObject = buildJsonObject {
        audio?.let { put("audio", it.encode()) }
        subtitles?.let { put("subtitles", it.encode()) }
        subtitleDelayMs?.let { put("subtitleDelayMs", it) }
    }

    companion object {
        fun decode(text: String?): FilmTrackSettings =
            text?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                ?.trackSettings() ?: FilmTrackSettings()
    }
}

const val trackMemoryLimit = 2_000

private fun JsonObject.trackSettings() = FilmTrackSettings(
    (this["audio"] as? JsonObject)?.decodeTrack(),
    (this["subtitles"] as? JsonObject)?.decodeTrack(),
    (this["subtitleDelayMs"] as? JsonPrimitive)?.intOrNull,
)

class TrackMemory(private val films: Map<String, FilmTrackSettings> = emptyMap()) {
    fun forFilm(id: String): FilmTrackSettings = films[id] ?: FilmTrackSettings()
    fun entries(): List<Pair<String, FilmTrackSettings>> = films.toList()

    fun remember(id: String, change: (FilmTrackSettings) -> FilmTrackSettings): TrackMemory {
        val updated = LinkedHashMap(films)
        updated[id] = change(updated.remove(id) ?: FilmTrackSettings())
        if (updated.size > trackMemoryLimit) updated.remove(updated.keys.first())
        return TrackMemory(updated)
    }

    fun restore(id: String): TrackRestore = TrackRestore(
        forFilm(id), learnedLanguages(false), learnedLanguages(true),
    )

    private fun learnedLanguages(subtitles: Boolean): List<String> {
        val frequency = linkedMapOf<String, Int>()
        for (film in films.values.toList().asReversed()) {
            val language = film.preferredLanguage(subtitles)
            if (language != null) frequency[language] = (frequency[language] ?: 0) + 1
        }
        return frequency.keys.sortedByDescending { frequency.getValue(it) }
    }

    fun encode(): String = buildJsonObject {
        for ((id, settings) in films) put(id, settings.toJson())
    }.toString()

    companion object {
        fun decode(text: String?): TrackMemory {
            val root = text?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject
                ?: return TrackMemory()
            val films = root.mapNotNull { (id, value) ->
                val settings = value as? JsonObject ?: return@mapNotNull null
                id to settings.trackSettings()
            }.takeLast(trackMemoryLimit).toMap()
            return TrackMemory(films)
        }
    }
}

private const val Disabled = "off"
private val auxiliary = Regex(
    "commentary|audio description|descriptive audio|导演评论|導演評論|解说|解說|forced|hearing impaired|强制|強制|听障|聽障",
    RegexOption.IGNORE_CASE,
)

class TrackRestore(
    val remembered: FilmTrackSettings,
    private val audioLanguages: List<String>,
    private val subtitleLanguages: List<String>,
) {
    var audioPending = remembered.audio != null || audioLanguages.isNotEmpty()
    var subtitlesPending = remembered.subtitles != null || subtitleLanguages.isNotEmpty()
    var subtitleDelayMs = remembered.subtitleDelayMs
    val pending: Boolean get() = audioPending || subtitlesPending || subtitleDelayMs != null

    fun audio(tracks: List<TrackChoice>, selected: Int): Int? =
        pickTrack(tracks, selected, remembered.audio, audioLanguages)

    fun subtitles(tracks: List<TrackChoice>, selected: Int): Int? =
        pickTrack(tracks, selected, remembered.subtitles, subtitleLanguages)
}

class SubtitleFiles {
    private data class Pending(val file: TrackChoice, val existingIds: Set<Int>)

    private val byTrackId = mutableMapOf<Int, TrackChoice>()
    private var pending: Pending? = null

    fun added(file: TrackChoice, tracksBeforeLoad: List<TrackChoice>) {
        pending = Pending(file, tracksBeforeLoad.mapTo(mutableSetOf()) { it.id })
    }

    fun attach(tracks: List<TrackChoice>, selected: Int): List<TrackChoice> {
        pending?.let { added ->
            val current = tracks.firstOrNull { it.id >= 0 && it.id == selected && it.id !in added.existingIds }
            if (current != null) {
                byTrackId[current.id] = added.file
                pending = null
            }
        }
        return tracks.map { track ->
            val file = byTrackId[track.id] ?: return@map track
            file.copy(id = track.id, language = track.language ?: file.language)
        }
    }
}

private fun pickTrack(
    tracks: List<TrackChoice>,
    selected: Int,
    remembered: TrackChoice?,
    languages: List<String>,
): Int? {
    val available = tracks.filter { it.id >= 0 }
    if (available.isEmpty()) return null
    if (remembered?.id == -1) return -1
    if (remembered != null && remembered.externalFile == null) {
        val sameId = available.firstOrNull { it.id == remembered.id }
        if (sameId != null && (
                sameId.name.equals(remembered.name, ignoreCase = true) ||
                    sameId.language == remembered.language
                )) return sameId.id
        available.firstOrNull {
            it.name.equals(remembered.name, ignoreCase = true) &&
                (remembered.language == null || it.language == remembered.language)
        }?.let { return it.id }
    }
    for (language in listOfNotNull(remembered?.language) + languages) {
        if (language == Disabled) return -1
        val exact = available.filter { it.language == language }
        val matches = exact.ifEmpty { available.filter { it.language?.substringBefore('-') == language.substringBefore('-') } }
        if (matches.isEmpty()) continue
        val ordinary = matches.filterNot { auxiliary.containsMatchIn(it.name) }.ifEmpty { matches }
        return ordinary.firstOrNull { it.id == selected }?.id ?: ordinary.first().id
    }
    return null
}

private fun TrackChoice.encode() = buildJsonObject {
    put("id", id)
    put("name", name)
    language?.let { put("language", it) }
    externalFile?.let { put("externalFile", it) }
}

private fun JsonObject.decodeTrack(): TrackChoice? {
    val id = (get("id") as? JsonPrimitive)?.intOrNull ?: return null
    val name = (get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    val external = (get("externalFile") as? JsonPrimitive)?.takeIf { it.isString }?.content
    val language = (get("language") as? JsonPrimitive)?.takeIf { it.isString }?.content
    return TrackChoice(id, name, trackLanguage(language, name), external)
}
