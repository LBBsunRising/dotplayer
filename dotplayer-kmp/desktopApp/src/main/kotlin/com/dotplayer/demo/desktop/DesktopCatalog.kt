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
import com.dotplayer.catalog.readCachedPoster
import com.dotplayer.catalog.readFilmBytes
import com.dotplayer.catalog.safePosterSize
import com.dotplayer.catalog.trimPosterCache
import com.dotplayer.catalog.trustedPoster
import com.dotplayer.demo.Clip
import com.dotplayer.demo.DemoState
import com.dotplayer.demo.EpisodeInfo
import com.dotplayer.demo.Film
import com.dotplayer.demo.FilmFile
import com.dotplayer.demo.LibraryFolder
import com.dotplayer.demo.SmbLocation
import com.dotplayer.demo.SmbLogin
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
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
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

    fun addFolders(folders: List<File>) {
        val error = updateSources(store.roots + folders.map { it.absoluteFile.normalize() }, store.smbAccounts)
        if (error != null) state.message = error
    }

    suspend fun addSmb(location: SmbLocation, login: SmbLogin?): String? {
        if (location.port != 445) return "Windows 共享目录使用 SMB 默认端口 445。"
        val folder = location.windowsFolder()
        val share = folder.smbLocation() ?: return "SMB 共享路径无效。"
        val encrypted = store.smbAccounts[share.shareKey]
        val validated = withContext(Dispatchers.IO) {
            try {
                val account = login ?: encrypted?.let { WindowsSmb.decrypt(share.shareKey, it) }
                val error = WindowsSmb.connect(location, account)
                when {
                    error != null -> error to null
                    !WindowsSmb.canList(folder) -> "无法读取共享目录，请检查共享地址、网络和权限。" to null
                    else -> null to login?.let { WindowsSmb.encrypt(share.shareKey, it) }
                }
            } catch (_: IOException) {
                "无法读取或保存 Windows SMB 凭据。" to null
            } catch (_: LinkageError) {
                "当前系统无法加载 Windows SMB 服务。" to null
            }
        }
        val (error, account) = validated
        if (error != null) return error
        val accounts = if (account == null) store.smbAccounts else store.smbAccounts + (share.shareKey to account)
        return updateSources(store.roots + folder, accounts)
    }

    fun removeFolder(id: String): String? {
        val remaining = store.roots.filterNot { it.sourceKey() == id }
        val shares = remaining.mapNotNull { it.smbLocation()?.shareKey }.toSet()
        return updateSources(remaining, store.smbAccounts.filterKeys { it in shares })
    }

    private fun updateSources(roots: List<File>, accounts: Map<String, String>): String? {
        val priorRoots = store.roots
        val priorAccounts = store.smbAccounts
        store.roots = roots.distinctBy(File::sourceKey)
        store.smbAccounts = accounts
        if (!store.save(state)) {
            store.roots = priorRoots
            store.smbAccounts = priorAccounts
            return "无法保存影音库设置。"
        }
        refresh()
        return null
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
        scan?.cancel()
        val roots = store.roots
        val accounts = store.smbAccounts
        state.readingFolder = roots.isNotEmpty()
        state.pendingMatches = 0
        state.wallIssue = null
        if (roots.isEmpty()) {
            entries = emptyList()
            state.updateFolder(null)
            return
        }
        if (entries.isEmpty()) state.updateFolder(LibraryFolder(roots.libraryTitle(), emptyList()))
        scan = scope.launch {
            val index = indexFolders(roots, accounts)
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
                    state.wallIssue = listOfNotNull(index.issue, problem).joinToString("\n")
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
        val roots = store.roots.takeIf { it.isNotEmpty() } ?: return
        val favorite = state.favorites.toHashSet()
        state.updateFolder(LibraryFolder(roots.libraryTitle(), entries.map { entry ->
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

internal data class CatalogEntry(val id: String, val lookup: FilmLookup, val files: List<FilmFile>, val audio: Boolean)
private data class MatchResult(val id: String, val details: FilmDetails? = null, val issue: String? = null)
internal data class FolderIndex(val entries: List<CatalogEntry>, val issue: String?)
private data class IndexedFile(val lookup: FilmLookup, val file: FilmFile, val audio: Boolean)

internal suspend fun indexFolders(roots: List<File>, accounts: Map<String, String>): FolderIndex = withContext(Dispatchers.IO) {
    val groups = linkedMapOf<String, MutableList<IndexedFile>>()
    val seenMedia = hashSetOf<Path>()
    val failed = linkedSetOf<String>()
    val connected = hashSetOf<String>()
    for (root in roots) {
        ensureActive()
        try {
            val smb = root.smbLocation()
            val account = smb?.let { accounts[it.shareKey] }
            if (smb != null && account != null && smb.shareKey !in connected) {
                val error = WindowsSmb.connect(smb, WindowsSmb.decrypt(smb.shareKey, account))
                if (error != null) throw IOException(error)
                connected.add(smb.shareKey)
            }
            if (scanFolder(root, groups, seenMedia)) failed.add(root.displayName())
        } catch (_: IOException) {
            failed.add(root.displayName())
        } catch (_: SecurityException) {
            failed.add(root.displayName())
        } catch (_: LinkageError) {
            failed.add(root.displayName())
        }
    }
    val order = compareBy<FilmFile> { it.season ?: Int.MAX_VALUE }.thenBy { it.episode ?: Int.MAX_VALUE }
        .thenBy { it.clip.title.lowercase(Locale.ROOT) }
    val entries = groups.map { (group, files) ->
        val lookup = files.first().lookup.copy(imdbId = files.mapNotNull { it.lookup.imdbId }.distinct().singleOrNull())
        CatalogEntry(group, lookup, files.map(IndexedFile::file).sortedWith(order), files.first().audio)
    }.sortedBy { it.lookup.title.lowercase(Locale.ROOT) }
    FolderIndex(entries, failed.takeIf { it.isNotEmpty() }?.let { "部分目录暂不可读取 · ${it.joinToString("、")}" })
}

private suspend fun scanFolder(
    root: File,
    groups: MutableMap<String, MutableList<IndexedFile>>,
    seenMedia: MutableSet<Path>,
): Boolean {
    val context = kotlin.coroutines.coroutineContext
    val base = root.toPath().toAbsolutePath().normalize()
    if (!Files.isDirectory(base)) throw IOException("Directory unavailable")
    val realBase = base.toRealPath()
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
            if (!seenMedia.add(realBase.resolve(base.relativize(path)))) return FileVisitResult.CONTINUE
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
    return skipped
}

internal fun File.displayName(): String = name.ifBlank { absolutePath }
internal fun File.sourceKey(): String = absoluteFile.normalize().path.lowercase(Locale.ROOT)
private fun List<File>.libraryTitle(): String = singleOrNull()?.displayName() ?: "$size 个目录"

private class DesktopPosters(private val directory: File) {
    private val permits = Semaphore(4)
    private val memory = LinkedHashMap<String, ImageBitmap>(32, .75f, true)
    private val cache by lazy { directory.also { trimPosterCache(it) } }

    suspend fun load(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        val address = trustedPoster(url) ?: return@withContext null
        val key = filmStorageKey(address)
        permits.withPermit {
            synchronized(memory) { memory[key] }?.let { return@withPermit it }
            val file = File(cache, "$key.img")
            val image = try {
                val cached = readCachedPoster(file, 8 * 1024 * 1024)
                cached?.let(::decode) ?: download(address)?.let { bytes ->
                    decode(bytes)?.also { if (writeBytes(file, bytes)) trimPosterCache(cache) }
                }
            } catch (_: IOException) {
                null
            }
            if (image != null) synchronized(memory) {
                memory[key] = image
                var bytes = memory.values.sumOf { it.width.toLong() * it.height * 4 }
                while (bytes > 48L * 1024 * 1024) {
                    val removed = memory.remove(memory.keys.first()) ?: break
                    bytes -= removed.width.toLong() * removed.height * 4
                }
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
        val allowed = Data.makeFromBytes(bytes).use { data ->
            Codec.makeFromData(data).use { codec -> safePosterSize(codec.width, codec.height) }
        }
        if (allowed) Image.makeFromEncoded(bytes).toComposeImageBitmap() else null
    } catch (_: RuntimeException) {
        null
    }
}
