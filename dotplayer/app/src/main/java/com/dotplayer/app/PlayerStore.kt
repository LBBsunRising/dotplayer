package com.dotplayer.app

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import com.dotplayer.demo.FilmTrackSettings
import com.dotplayer.demo.TrackMemory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

@Entity(tableName = "media")
data class StoredMedia(
    @PrimaryKey val id: String,
    val title: String,
    val kind: String,
    val format: String,
    val sizeBytes: Long,
    val lengthMs: Long,
    val addedAt: Long,
    val quality: String,
) {
    fun toItem() = MediaItem(
        id, title, MediaKind.valueOf(kind), format, sizeBytes, lengthMs, addedAt, quality,
        artwork = if (id == sampleId) R.drawable.mist else 0,
    )
}

private fun MediaItem.stored() = StoredMedia(id, title, kind.name, format, sizeBytes, lengthMs, addedAt, quality)

@Entity(tableName = "history", foreignKeys = [ForeignKey(
    entity = StoredMedia::class, parentColumns = ["id"], childColumns = ["mediaId"], onDelete = ForeignKey.CASCADE,
)])
data class HistoryEntry(@PrimaryKey val mediaId: String, val positionMs: Long, val playedAt: Long)

data class RecentMedia(@Embedded val media: StoredMedia, val positionMs: Long)

@Entity(tableName = "favorites", foreignKeys = [ForeignKey(
    entity = StoredMedia::class, parentColumns = ["id"], childColumns = ["mediaId"], onDelete = ForeignKey.CASCADE,
)])
data class FavoriteEntry(@PrimaryKey val mediaId: String, val savedAt: Long)

@Entity(tableName = "folders")
data class SavedFolder(@PrimaryKey val id: String, val title: String, val addedAt: Long)

@Entity(tableName = "playlists", indices = [Index(value = ["name"], unique = true)])
data class Playlist(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

data class PlaylistInfo(@Embedded val playlist: Playlist, val count: Int)

@Entity(
    tableName = "playlist_items",
    primaryKeys = ["playlistId", "mediaId"],
    indices = [Index("mediaId")],
    foreignKeys = [
        ForeignKey(entity = Playlist::class, parentColumns = ["id"], childColumns = ["playlistId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = StoredMedia::class, parentColumns = ["id"], childColumns = ["mediaId"], onDelete = ForeignKey.CASCADE),
    ],
)
data class PlaylistItem(val playlistId: Long, val mediaId: String, val position: Int)

@Entity(tableName = "session_queue")
data class SessionQueueEntry(@PrimaryKey val position: Int, val mediaId: String)

@Entity(tableName = "streams")
data class StreamEntry(@PrimaryKey val address: String, val openedAt: Long)

@Dao
interface PlayerDao {
    @Upsert suspend fun putMedia(item: StoredMedia)
    @Upsert suspend fun putMedia(items: List<StoredMedia>)
    @Upsert suspend fun putHistory(entry: HistoryEntry)
    @Upsert suspend fun putFavorite(entry: FavoriteEntry)
    @Upsert suspend fun putFolder(folder: SavedFolder)
    @Upsert suspend fun putStream(stream: StreamEntry)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addPlaylist(playlist: Playlist): Long
    @Upsert suspend fun putPlaylistItem(item: PlaylistItem)
    @Insert suspend fun putQueue(queue: List<SessionQueueEntry>)

    @Query("SELECT m.*, h.positionMs FROM media m JOIN history h ON h.mediaId = m.id ORDER BY h.playedAt DESC LIMIT 80")
    fun history(): Flow<List<RecentMedia>>

    @Query("SELECT positionMs FROM history WHERE mediaId = :id") suspend fun position(id: String): Long?
    @Query("SELECT m.* FROM media m JOIN favorites f ON f.mediaId = m.id ORDER BY f.savedAt DESC") fun favorites(): Flow<List<StoredMedia>>
    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE mediaId = :id)") suspend fun isFavorite(id: String): Boolean
    @Query("DELETE FROM favorites WHERE mediaId = :id") suspend fun removeFavorite(id: String)
    @Query("SELECT * FROM folders ORDER BY addedAt") fun folders(): Flow<List<SavedFolder>>
    @Query("DELETE FROM folders WHERE id = :id") suspend fun removeFolder(id: String)
    @Query("SELECT * FROM streams ORDER BY openedAt DESC LIMIT 20") fun streams(): Flow<List<StreamEntry>>
    @Query("DELETE FROM streams") suspend fun clearStreams()
    @Query("SELECT p.*, COUNT(i.mediaId) AS count FROM playlists p LEFT JOIN playlist_items i ON i.playlistId = p.id GROUP BY p.id ORDER BY p.name")
    fun playlists(): Flow<List<PlaylistInfo>>

    @Query("SELECT id FROM playlists WHERE name = :name") suspend fun playlistId(name: String): Long?
    @Query("DELETE FROM playlists WHERE id = :id") suspend fun removePlaylist(id: Long)
    @Query("SELECT i.* FROM playlist_items i WHERE i.playlistId = :id ORDER BY i.position")
    suspend fun playlistPositions(id: Long): List<PlaylistItem>

    @Query("SELECT m.* FROM media m JOIN playlist_items i ON i.mediaId = m.id WHERE i.playlistId = :id ORDER BY i.position")
    fun playlistMedia(id: Long): Flow<List<StoredMedia>>

    @Query("DELETE FROM playlist_items WHERE playlistId = :id AND mediaId = :mediaId")
    suspend fun removePlaylistMedia(id: Long, mediaId: String)

    @Query("SELECT m.* FROM media m JOIN session_queue q ON q.mediaId = m.id ORDER BY q.position")
    suspend fun queue(): List<StoredMedia>

    @Query("DELETE FROM session_queue") suspend fun clearQueue()
}

@Database(
    entities = [StoredMedia::class, HistoryEntry::class, FavoriteEntry::class, SavedFolder::class,
        Playlist::class, PlaylistItem::class, SessionQueueEntry::class, StreamEntry::class],
    version = 1,
    exportSchema = true,
)
abstract class PlayerDatabase : RoomDatabase() {
    abstract fun playerDao(): PlayerDao
}

private val Context.dotSettings by preferencesDataStore("dotplayer-settings")

class PlayerStore(private val context: Context, private val database: PlayerDatabase) {
    private val dao = database.playerDao()
    private val settingsFile = context.dotSettings

    private val themeKey = stringPreferencesKey("theme")
    private val resumeKey = booleanPreferencesKey("resume")
    private val hideKey = booleanPreferencesKey("auto-hide")
    private val backgroundKey = booleanPreferencesKey("background")
    private val pipKey = booleanPreferencesKey("pip")
    private val gesturesKey = booleanPreferencesKey("gestures")
    private val nextKey = booleanPreferencesKey("auto-next")
    private val decodeKey = stringPreferencesKey("decode")
    private val rateKey = floatPreferencesKey("rate")
    private val encodingKey = stringPreferencesKey("subtitle-encoding")
    private val subtitleSizeKey = intPreferencesKey("subtitle-size")
    private val filmRootKey = stringPreferencesKey("film-library-root")
    private val filmRootTitleKey = stringPreferencesKey("film-library-title")
    private val tmdbDefaultKey = stringPreferencesKey("tmdb-default-token")
    private val tmdbOverrideKey = stringPreferencesKey("tmdb-token-override")
    private val trackMemoryKey = stringPreferencesKey("playback-track-memory")

    private val preferences = settingsFile.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }

    val settings = preferences.map { p ->
        PlayerSettings(
            theme = ThemeMode.entries.firstOrNull { it.name == p[themeKey] } ?: ThemeMode.Dark,
            resume = p[resumeKey] ?: true, autoHide = p[hideKey] ?: true, background = p[backgroundKey] ?: true,
            pip = p[pipKey] ?: true, gestures = p[gesturesKey] ?: true, autoNext = p[nextKey] ?: true,
            decode = DecodeMode.entries.firstOrNull { it.name == p[decodeKey] } ?: DecodeMode.Auto,
            rate = p[rateKey]?.takeIf { it in speedOptions } ?: 1f, encoding = p[encodingKey] ?: "UTF-8",
            subtitleSize = p[subtitleSizeKey] ?: 16,
        )
    }
    val filmLibrarySettings = preferences.map { data ->
        val root = data[filmRootKey]?.let { MediaFolder(it, data[filmRootTitleKey] ?: "影音库") }
        val defaultToken = data[tmdbDefaultKey].orEmpty()
        val override = data[tmdbOverrideKey]
        FilmLibrarySettings(root, override ?: defaultToken, defaultToken.isNotEmpty() && override != null)
    }.distinctUntilChanged()
    val recent = dao.history()
    val favorites = dao.favorites().map { items -> items.map(StoredMedia::toItem) }
    val folders = dao.folders().map { items -> items.map { MediaFolder(it.id, it.title) } }
    val playlists = dao.playlists()
    val streams = dao.streams()

    suspend fun <T> set(key: SettingsKey<T>, value: T) {
        settingsFile.edit { it[key.preference] = value }
    }

    data class SettingsKey<T>(val preference: Preferences.Key<T>)
    val resumeSetting = SettingsKey(resumeKey)
    val hideSetting = SettingsKey(hideKey)
    val backgroundSetting = SettingsKey(backgroundKey)
    val pipSetting = SettingsKey(pipKey)
    val gesturesSetting = SettingsKey(gesturesKey)
    val nextSetting = SettingsKey(nextKey)
    val rateSetting = SettingsKey(rateKey)
    val encodingSetting = SettingsKey(encodingKey)
    val subtitleSizeSetting = SettingsKey(subtitleSizeKey)

    suspend fun updateTheme(mode: ThemeMode) = set(SettingsKey(themeKey), mode.name)
    suspend fun updateDecode(mode: DecodeMode) = set(SettingsKey(decodeKey), mode.name)
    suspend fun setDefaultTmdbToken(token: String) = settingsFile.edit {
        it[tmdbDefaultKey] = token
        it.remove(tmdbOverrideKey)
    }
    suspend fun setTmdbToken(token: String) = settingsFile.edit { it[tmdbOverrideKey] = token }
    suspend fun useDefaultTmdbToken() = settingsFile.edit { it.remove(tmdbOverrideKey) }

    suspend fun setFilmRoot(folder: MediaFolder) = settingsFile.edit {
        it[filmRootKey] = folder.treeId
        it[filmRootTitleKey] = folder.title
    }

    suspend fun clearFilmRoot(id: String) = settingsFile.edit {
        if (it[filmRootKey] == id) {
            it.remove(filmRootKey)
            it.remove(filmRootTitleKey)
        }
    }

    suspend fun filmMatches(groups: List<FilmGroup>): Map<String, String> {
        val snapshot = preferences.first()
        return groups.mapNotNull { group -> snapshot[matchKey(group.id)]?.let { group.id to it } }.toMap()
    }

    suspend fun setFilmMatch(id: String, imdbId: String?) = settingsFile.edit {
        if (imdbId == null) it.remove(matchKey(id)) else it[matchKey(id)] = imdbId
    }

    private fun matchKey(id: String) = stringPreferencesKey("film-match-" + filmStorageKey(id))

    suspend fun trackMemory(): TrackMemory = TrackMemory.decode(preferences.first()[trackMemoryKey])

    suspend fun rememberTracks(id: String, change: (FilmTrackSettings) -> FilmTrackSettings) {
        settingsFile.edit { settings ->
            val memory = TrackMemory.decode(settings[trackMemoryKey])
            settings[trackMemoryKey] = memory.remember(id, change).encode()
        }
    }

    suspend fun position(id: String) = dao.position(id) ?: 0L

    suspend fun rememberPlayback(item: MediaItem, position: Long, duration: Long) {
        if (item.isNetwork && !saveableAddress(item.uri)) return
        database.withTransaction {
            dao.putMedia(item.copy(lengthMs = duration.takeIf { it > 0 } ?: item.lengthMs).stored())
            dao.putHistory(HistoryEntry(item.id, position, System.currentTimeMillis()))
        }
    }

    suspend fun toggleFavorite(item: MediaItem) {
        if (item.isNetwork && !saveableAddress(item.uri)) return
        database.withTransaction {
            if (dao.isFavorite(item.id)) {
                dao.removeFavorite(item.id)
            } else {
                dao.putMedia(item.stored())
                dao.putFavorite(FavoriteEntry(item.id, System.currentTimeMillis()))
            }
        }
    }

    suspend fun addFavorites(items: List<MediaItem>) {
        val accepted = items.filterNot { it.isNetwork && !saveableAddress(it.uri) }
        database.withTransaction {
            for (item in accepted) {
                if (!dao.isFavorite(item.id)) {
                    dao.putMedia(item.stored())
                    dao.putFavorite(FavoriteEntry(item.id, System.currentTimeMillis()))
                }
            }
        }
    }

    suspend fun addFolder(folder: MediaFolder) = dao.putFolder(SavedFolder(folder.id, folder.title, System.currentTimeMillis()))
    suspend fun removeFolder(id: String) = dao.removeFolder(id)
    fun playlistItems(id: Long) = dao.playlistMedia(id).map { items -> items.map(StoredMedia::toItem) }
    suspend fun loadPlaylist(id: Long) = playlistItems(id).first()
    suspend fun removePlaylist(id: Long) = dao.removePlaylist(id)

    suspend fun createPlaylist(name: String): Long {
        val cleanName = name.trim().take(80)
        require(cleanName.isNotEmpty())
        return database.withTransaction {
            dao.playlistId(cleanName) ?: dao.addPlaylist(Playlist(name = cleanName))
        }
    }

    suspend fun addToPlaylist(id: Long, item: MediaItem) {
        if (item.isNetwork && !saveableAddress(item.uri)) return
        database.withTransaction {
            val positions = dao.playlistPositions(id)
            if (positions.none { it.mediaId == item.id }) {
                dao.putMedia(item.stored())
                dao.putPlaylistItem(PlaylistItem(id, item.id, (positions.lastOrNull()?.position ?: -1) + 1))
            }
        }
    }

    suspend fun movePlaylistItem(id: Long, mediaId: String, offset: Int) {
        database.withTransaction {
            val positions = dao.playlistPositions(id)
            val currentIndex = positions.indexOfFirst { it.mediaId == mediaId }
            val neighbor = positions.getOrNull(currentIndex + offset)
            if (currentIndex >= 0 && neighbor != null) {
                val current = positions[currentIndex]
                dao.putPlaylistItem(current.copy(position = neighbor.position))
                dao.putPlaylistItem(neighbor.copy(position = current.position))
            }
        }
    }

    suspend fun removePlaylistItem(id: Long, mediaId: String) = dao.removePlaylistMedia(id, mediaId)
    suspend fun loadQueue() = dao.queue().map(StoredMedia::toItem)

    suspend fun saveQueue(items: List<MediaItem>) {
        val entries = items.filterNot { it.isNetwork && !saveableAddress(it.uri) }
        database.withTransaction {
            dao.putMedia(entries.map(MediaItem::stored))
            dao.clearQueue()
            dao.putQueue(entries.mapIndexed { index, item -> SessionQueueEntry(index, item.id) })
        }
    }

    suspend fun rememberStream(uri: Uri) {
        if (saveableAddress(uri)) dao.putStream(StreamEntry(uri.toString(), System.currentTimeMillis()))
    }

    suspend fun clearStreams() = dao.clearStreams()

    private fun saveableAddress(uri: Uri) = uri.userInfo == null && uri.encodedQuery == null && uri.encodedFragment == null
}
