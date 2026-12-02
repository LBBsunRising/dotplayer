package com.dotplayer.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.withTransaction
import com.dotplayer.demo.FilmTrackSettings
import com.dotplayer.demo.TrackMemory
import com.dotplayer.demo.TrackRestore
import com.dotplayer.demo.trackMemoryLimit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Entity(tableName = "track_preferences", indices = [Index("recency")])
data class TrackPreference(
    @PrimaryKey val mediaId: String,
    val settings: String,
    val audioLanguage: String?,
    val subtitleLanguage: String?,
    val recency: Long,
)

@Dao
interface TrackPreferenceDao {
    @Query("SELECT settings FROM track_preferences WHERE mediaId = :id")
    suspend fun settings(id: String): String?

    @Query("SELECT COALESCE(MAX(recency), 0) FROM track_preferences")
    suspend fun newest(): Long

    @Query("SELECT audioLanguage FROM track_preferences WHERE audioLanguage IS NOT NULL GROUP BY audioLanguage ORDER BY COUNT(*) DESC, MAX(recency) DESC")
    suspend fun audioLanguages(): List<String>

    @Query("SELECT subtitleLanguage FROM track_preferences WHERE subtitleLanguage IS NOT NULL GROUP BY subtitleLanguage ORDER BY COUNT(*) DESC, MAX(recency) DESC")
    suspend fun subtitleLanguages(): List<String>

    @Upsert suspend fun put(value: TrackPreference)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun importLegacy(values: List<TrackPreference>)

    @Query("DELETE FROM track_preferences WHERE mediaId IN (SELECT mediaId FROM track_preferences ORDER BY recency DESC LIMIT -1 OFFSET :limit)")
    suspend fun prune(limit: Int)
}

internal class TrackPreferences(private val database: PlayerDatabase, private val legacyStore: DataStore<Preferences>) {
    private val dao = database.trackPreferences()
    private val legacyKey = stringPreferencesKey("playback-track-memory")
    private val migration = Mutex()
    @Volatile private var migrated = false

    suspend fun restore(id: String): TrackRestore {
        migrate()
        return database.withTransaction {
            TrackRestore(FilmTrackSettings.decode(dao.settings(id)), dao.audioLanguages(), dao.subtitleLanguages())
        }
    }

    suspend fun remember(id: String, change: (FilmTrackSettings) -> FilmTrackSettings) {
        migrate()
        database.withTransaction {
            val updated = change(FilmTrackSettings.decode(dao.settings(id)))
            dao.put(updated.row(id, dao.newest() + 1))
            dao.prune(trackMemoryLimit)
        }
    }

    private suspend fun migrate() {
        if (migrated) return
        migration.withLock {
            if (migrated) return@withLock
            val legacy = legacyStore.data.first()[legacyKey]
            if (legacy != null) {
                val rows = withContext(Dispatchers.Default) {
                    TrackMemory.decode(legacy).entries().mapIndexed { index, (id, settings) ->
                        settings.row(id, index + 1L)
                    }
                }
                database.withTransaction {
                    dao.importLegacy(rows)
                    dao.prune(trackMemoryLimit)
                }
                legacyStore.edit { data ->
                    if (data[legacyKey] == legacy) data.remove(legacyKey)
                }
            }
            migrated = true
        }
    }
}

private fun FilmTrackSettings.row(id: String, recency: Long) =
    TrackPreference(id, encode(), preferredLanguage(false), preferredLanguage(true), recency)
