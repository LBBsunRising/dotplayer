package com.dotplayer.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.dotplayer.catalog.locateMedia
import java.util.Locale

data class FilmLibrarySettings(
    val root: MediaFolder? = null,
    val tmdbToken: String = "",
    val canRestoreDefault: Boolean = false,
)

typealias FilmLookup = com.dotplayer.catalog.FilmLookup

data class FilmFile(val item: MediaItem, val season: Int? = null, val episode: Int? = null) {
    val episodeLabel: String?
        get() = episode?.let { if (season == null) "第 $it 集" else "第 $season 季 · 第 $it 集" }
}

data class FilmGroup(val id: String, val lookup: FilmLookup, val files: List<FilmFile>)

typealias FilmSource = com.dotplayer.catalog.FilmSource
typealias FilmDetails = com.dotplayer.catalog.FilmDetails
typealias FilmEpisodeDetails = com.dotplayer.catalog.FilmEpisodeDetails

data class FilmWallItem(
    val group: FilmGroup,
    val details: FilmDetails? = null,
    val attempted: Boolean = false,
    val manualId: String? = null,
)

data class FilmWallState(
    val root: MediaFolder? = null,
    val items: List<FilmWallItem> = emptyList(),
    val scanning: Boolean = false,
    val pending: Int = 0,
    val error: String? = null,
)

data class FilmIndex(val groups: List<FilmGroup>, val error: String? = null)

fun imdbIdFrom(value: String): String? = com.dotplayer.catalog.imdbIdFrom(value)

private data class LocatedFilm(val groupKey: String, val lookup: FilmLookup, val file: FilmFile)

private fun locateFilm(item: MediaItem, path: List<String>): LocatedFilm {
    val position = locateMedia(item.title, item.id, path)
    return LocatedFilm(position.groupKey, position.lookup, FilmFile(item, position.season, position.episode))
}

suspend fun AndroidLibrary.indexFilmFolder(root: MediaFolder): FilmIndex = withContext(Dispatchers.IO) {
    val seenFolders = mutableSetOf<String>()
    val seenMedia = mutableSetOf<String>()
    val located = mutableListOf<LocatedFilm>()
    val pending = ArrayDeque<Pair<MediaFolder, List<String>>>()
    pending.addLast(root to listOf(root.title))
    var unreadable = false
    while (pending.isNotEmpty()) {
        ensureActive()
        val (folder, names) = pending.removeFirst()
        if (!seenFolders.add(folder.id)) continue
        val current = browse(folder)
        if (current.error != null) {
            if (folder.id == root.id) return@withContext FilmIndex(emptyList(), current.error)
            unreadable = true
            continue
        }
        for (child in current.children) pending.addLast(child to (names + child.title))
        for (item in current.media) {
            ensureActive()
            if (item.kind == MediaKind.Video && seenMedia.add(item.id)) located.add(locateFilm(item, names))
        }
    }
    val order = compareBy<FilmFile> { it.season ?: Int.MAX_VALUE }
        .thenBy { it.episode ?: Int.MAX_VALUE }.thenBy { it.item.title.lowercase(Locale.ROOT) }
    val groups = located.groupBy(LocatedFilm::groupKey).map { (id, entries) ->
        val files = entries.map(LocatedFilm::file).sortedWith(order)
        val explicitId = entries.mapNotNull { it.lookup.imdbId }.distinct().singleOrNull()
        val lookup = entries.first().lookup.copy(imdbId = explicitId)
        FilmGroup(id, lookup, files)
    }.sortedBy { it.lookup.title.lowercase(Locale.ROOT) }
    FilmIndex(groups, if (unreadable) "部分子目录暂不可访问。" else null)
}
