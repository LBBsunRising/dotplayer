package com.dotplayer.demo.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.dotplayer.catalog.FilmDetails
import com.dotplayer.catalog.FilmLookup
import com.dotplayer.catalog.TmdbCatalog
import com.dotplayer.catalog.TmdbProblem
import com.dotplayer.catalog.filmConnection
import com.dotplayer.catalog.filmStorageKey
import com.dotplayer.catalog.imdbIdFrom
import com.dotplayer.catalog.locateMedia
import com.dotplayer.catalog.readFilmBytes
import com.dotplayer.catalog.trustedPoster
import com.dotplayer.demo.Clip
import com.dotplayer.demo.DemoState
import com.dotplayer.demo.EpisodeInfo
import com.dotplayer.demo.Film
import com.dotplayer.demo.FilmFile
import com.dotplayer.demo.LibraryFolder
import com.dotplayer.demo.isAudioFile
import com.dotplayer.demo.isSupportedMedia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

internal class DesktopCatalog(
    private val scope: CoroutineScope,
    private val state: DemoState,
    private val store: DesktopStore,
) {
    private val tmdb = TmdbCatalog(File(store.directory, "tmdb-metadata"), null, { readJson(it) }) { file, data ->
        writeBytes(file, data)
    }
    private val posters = DesktopPosters(File(store.directory, "tmdb-posters"))
    private val details = mutableMapOf<String, FilmDetails?>()
    private val attempted = mutableSetOf<String>()
    private var entries = emptyList<CatalogEntry>()
    private var scan: Job? = null

    fun select(folder: File) {
        store.root = folder
        state.setFolder(LibraryFolder(folder.displayName(), emptyList()))
        persist()
        refresh()
    }

    fun persist() {
        if (!store.save(state)) state.message = "无法保存本机设置，请检查 dotplayer 数据目录。"
    }

    fun tokenChanged() {
        state.hasTmdbToken = store.token.isNotBlank()
        persist()
        refresh()
    }

    fun match(film: Film, input: String?): Boolean {
        val id = input?.let(::imdbIdFrom)
        if (input != null && id == null) return false
        if (id == null) store.matches.remove(film.id) else store.matches[film.id] = id
        persist()
        refresh(forceIds = setOf(film.id))
        return true
    }

    fun toggleFavorite(film: Film) {
        val clip = film.files.firstOrNull()?.clip ?: return
        if (!state.favorites.remove(clip)) state.favorites.add(clip)
        persist()
    }

    fun updateFavorites() {
        if (!state.readingFolder && entries.isNotEmpty()) publish()
    }

    fun refresh(force: Boolean = false, forceIds: Set<String> = emptySet()) {
        val root = store.root ?: return
        scan?.cancel()
        state.readingFolder = true
        state.pendingMatches = 0
        state.wallIssue = null
        scan = scope.launch {
            val index = try {
                indexFolder(root)
            } catch (_: IOException) {
                FolderIndex(emptyList(), "影音库目录暂不可访问，请重新选择。")
            } catch (_: SecurityException) {
                FolderIndex(emptyList(), "没有读取影音库目录的权限。")
            }
            entries = index.entries
            details.clear()
            attempted.clear()
            publish()
            state.readingFolder = false
            state.wallIssue = index.issue
            val token = store.token
            val pending = mutableListOf<Pair<CatalogEntry, FilmLookup>>()
            for (entry in entries) {
                ensureActive()
                if (entry.audio) continue
                val lookup = store.matches[entry.id]?.let { entry.lookup.copy(imdbId = it) } ?: entry.lookup
                val cached = tmdb.read(lookup)
                if (cached != null) {
                    details[entry.id] = cached.details
                    attempted.add(entry.id)
                }
                if (token.isNotBlank() && (force || entry.id in forceIds || cached?.fresh != true)) {
                    pending.add(entry to lookup)
                }
            }
            publish()
            state.pendingMatches = pending.size
            var remaining = pending.size
            for (batch in pending.chunked(3)) {
                val outcomes = coroutineScope {
                    batch.map { (entry, lookup) -> async {
                        try {
                            MatchResult(entry.id, tmdb.find(lookup, token).details)
                        } catch (problem: TmdbProblem) {
                            MatchResult(entry.id, issue = problem.message)
                        }
                    } }.awaitAll()
                }
                for (outcome in outcomes) {
                    if (outcome.issue == null) {
                        details[outcome.id] = outcome.details
                        attempted.add(outcome.id)
                    }
                }
                publish()
                remaining -= batch.size
                state.pendingMatches = remaining
                val problem = outcomes.firstNotNullOfOrNull(MatchResult::issue)
                if (problem != null) {
                    state.wallIssue = problem
                    state.pendingMatches = 0
                    break
                }
            }
        }
    }

    suspend fun poster(url: String): ImageBitmap? = posters.load(url)

    suspend fun episodes(film: Film): Map<Pair<Int, Int>, EpisodeInfo> {
        val id = film.tmdbId ?: return emptyMap()
        if (film.kind != "剧集") return emptyMap()
        val token = store.token
        return buildMap {
            for (season in film.files.mapNotNull { it.season }.distinct()) {
                for ((episode, info) in tmdb.season(id, season, token)) {
                    put(season to episode, EpisodeInfo(info.title, info.directors))
                }
            }
        }
    }

    private fun publish() {
        val root = store.root ?: return
        val favorite = state.favorites.toHashSet()
        state.updateFolder(LibraryFolder(root.displayName(), entries.map { entry ->
            val data = details[entry.id]
            Film(
                id = entry.id,
                name = data?.title ?: entry.lookup.title,
                original = data?.originalTitle.orEmpty().ifBlank { entry.lookup.title },
                year = data?.year ?: entry.lookup.year?.toString().orEmpty(),
                kind = if (entry.audio) "音频" else if (entry.lookup.series) "剧集" else "电影",
                length = data?.runtimeMinutes?.let { "$it 分钟" }.orEmpty(),
                rating = data?.rating.orEmpty(),
                genre = data?.genres.orEmpty(),
                plot = data?.plot.orEmpty(),
                director = data?.director.orEmpty(),
                creators = data?.creators.orEmpty(),
                actors = data?.actors.orEmpty(),
                files = entry.files,
                posterUrl = data?.posterUrl,
                backdropUrl = data?.backdropUrl,
                imdbId = data?.imdbId ?: entry.lookup.imdbId,
                tmdbId = data?.tmdbId,
                manualId = store.matches[entry.id],
                attempted = entry.id in attempted,
                favorited = entry.files.firstOrNull()?.clip in favorite,
            )
        }))
    }
}

private data class CatalogEntry(val id: String, val lookup: FilmLookup, val files: List<FilmFile>, val audio: Boolean)
private data class MatchResult(val id: String, val details: FilmDetails? = null, val issue: String? = null)
private data class FolderIndex(val entries: List<CatalogEntry>, val issue: String?)
private data class IndexedFile(val lookup: FilmLookup, val file: FilmFile, val audio: Boolean)

private suspend fun indexFolder(root: File): FolderIndex = withContext(Dispatchers.IO) {
    val context = coroutineContext
    val base = root.toPath().toAbsolutePath().normalize()
    if (!Files.isDirectory(base)) throw IOException("Directory unavailable")
    val realBase = base.toRealPath()
    val groups = linkedMapOf<String, MutableList<IndexedFile>>()
    val visited = hashSetOf<Path>()
    var skipped = false
    Files.walkFileTree(base, object : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
            context.ensureActive()
            val target = try { dir.toRealPath() } catch (_: IOException) {
                skipped = true
                return FileVisitResult.SKIP_SUBTREE
            }
            // Do not follow junctions out of the library or visit a directory twice.
            if (!target.startsWith(realBase) || !visited.add(target)) return FileVisitResult.SKIP_SUBTREE
            return FileVisitResult.CONTINUE
        }

        override fun visitFile(path: Path, attrs: BasicFileAttributes): FileVisitResult {
            context.ensureActive()
            val name = path.fileName.toString()
            if (!attrs.isRegularFile || !isSupportedMedia(name)) return FileVisitResult.CONTINUE
            val audio = isAudioFile(name)
            val names = listOf(root.displayName()) + base.relativize(path.parent).map(Path::toString).filter(String::isNotBlank)
            val clip = Clip(name, path.toString())
            val located = locateMedia(name, path.toString(), names)
            val group = if (audio) "audio|$path" else located.groupKey
            val lookup = if (audio) FilmLookup(name.substringBeforeLast('.'), null, false, null) else located.lookup
            val file = if (audio) FilmFile(clip) else FilmFile(clip, located.season, located.episode)
            groups.getOrPut(group) { mutableListOf() }.add(IndexedFile(lookup, file, audio))
            return FileVisitResult.CONTINUE
        }

        override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
            if (file == base) throw exc
            skipped = true
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            if (exc != null) {
                if (dir == base) throw exc
                skipped = true
            }
            return FileVisitResult.CONTINUE
        }
    })
    val order = compareBy<FilmFile> { it.season ?: Int.MAX_VALUE }.thenBy { it.episode ?: Int.MAX_VALUE }
        .thenBy { it.clip.title.lowercase(Locale.ROOT) }
    val entries = groups.map { (group, files) ->
        val lookup = files.first().lookup.copy(imdbId = files.mapNotNull { it.lookup.imdbId }.distinct().singleOrNull())
        CatalogEntry(group, lookup, files.map(IndexedFile::file).sortedWith(order), files.first().audio)
    }.sortedBy { it.lookup.title.lowercase(Locale.ROOT) }
    FolderIndex(entries, if (skipped) "部分子目录暂不可访问。" else null)
}

internal fun File.displayName(): String = name.ifBlank { absolutePath }

private class DesktopPosters(private val directory: File) {
    private val permits = Semaphore(4)
    private val memory = LinkedHashMap<String, ImageBitmap>(32, .75f, true)

    suspend fun load(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        val address = trustedPoster(url) ?: return@withContext null
        val key = filmStorageKey(address)
        permits.withPermit {
            synchronized(memory) { memory[key] }?.let { return@withPermit it }
            val file = File(directory, "$key.img")
            val image = try {
                val cached = if (file.isFile) file.inputStream().use { it.readFilmBytes(8 * 1024 * 1024) } else null
                cached?.let(::decode) ?: download(address)?.let { bytes ->
                    decode(bytes)?.also { writeBytes(file, bytes) }
                }
            } catch (_: IOException) {
                null
            }
            if (image != null) synchronized(memory) {
                memory[key] = image
                if (memory.size > 36) memory.remove(memory.keys.first())
            }
            image
        }
    }

    private fun download(url: String): ByteArray? {
        val connection = filmConnection(url, "image/*")
        return try {
            if (connection.responseCode in 200..299 && connection.contentType.orEmpty().startsWith("image/")) {
                connection.inputStream.use { it.readFilmBytes(8 * 1024 * 1024) }
            } else null
        } finally {
            connection.disconnect()
        }
    }

    private fun decode(bytes: ByteArray): ImageBitmap? = try {
        Image.makeFromEncoded(bytes).toComposeImageBitmap()
    } catch (_: RuntimeException) {
        null
    }
}
