package com.dotplayer.app

import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.dotplayer.catalog.locateMedia
import java.util.Locale

data class FilmLibrarySettings(
    val roots: List<MediaFolder> = emptyList(),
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
    val roots: List<MediaFolder> = emptyList(),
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

internal suspend fun AndroidLibrary.indexFilmFolders(
    roots: List<MediaFolder>,
    browseSmb: suspend (MediaFolder) -> FolderSnapshot,
): FilmIndex = withContext(Dispatchers.IO) {
    val seenFolders = mutableSetOf<String>()
    val seenMedia = mutableSetOf<String>()
    val located = mutableListOf<LocatedFilm>()
    val pending = ArrayDeque<Pair<MediaFolder, List<String>>>()
    val unreadable = linkedSetOf<String>()
    for (root in roots) {
        pending.addLast(root to listOf(root.title))
        val smb = Uri.parse(root.id).scheme == "smb"
        while (pending.isNotEmpty()) {
            ensureActive()
            val (folder, names) = pending.removeFirst()
            val identity = documentIdentity(folder.id)
            if (identity in seenFolders) continue
            val current = if (smb) browseSmb(folder) else browse(folder)
            if (current.error != null) {
                unreadable.add(root.title)
                continue
            }
            seenFolders.add(identity)
            for (child in current.children) pending.addLast(child to (names + child.title))
            for (item in current.media) {
                ensureActive()
                if (item.kind == MediaKind.Video && seenMedia.add(documentIdentity(item.id))) {
                    located.add(locateFilm(item, names))
                }
            }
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
    FilmIndex(groups, unreadable.takeIf { it.isNotEmpty() }?.let { "部分目录暂不可读取 · ${it.joinToString("、")}" })
}

private fun documentIdentity(id: String): String {
    val uri = Uri.parse(id)
    if (uri.scheme != "content" || !DocumentsContract.isTreeUri(uri)) return id
    val document = runCatching { DocumentsContract.getDocumentId(uri) }.getOrElse { DocumentsContract.getTreeDocumentId(uri) }
    return "${uri.authority}/$document"
}
