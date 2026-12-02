package com.dotplayer.catalog

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FilmCatalogTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun groupsEpisodesFromMultipleSources() {
        val first = locateMedia("01.mkv", "root-a/01.mkv", listOf("电视", "North Shore", "Season 01"))
        val next = locateMedia("North.Shore.S02E03.1080p.mkv", "root-b/03.mkv", listOf("NAS", "North Shore"))
        assertEquals(first.groupKey, next.groupKey)
        assertEquals(1, first.season)
        assertEquals(1, first.episode)
        assertEquals(2, next.season)
        assertEquals(3, next.episode)
    }

    @Test fun keepsExplicitImdbIdAndYear() {
        val film = locateMedia("Arrival.2016.2160p.[tt1234567].mkv", "movie", listOf("片库"))
        assertEquals(2016, film.lookup.year)
        assertEquals("tt1234567", film.lookup.imdbId)
        assertFalse(film.lookup.series)
    }

    @Test fun parsesCachedDetailsAndRejectsInvalidArtwork() = runBlocking {
        val lookup = FilmLookup("Arrival", 2016, false, null)
        val caption = JSONObject()
            .put("title", "Arrival").put("id", 241).put("imdb", "tt1234567")
            .put("actors", "Actor A").put("runtime", 116)
            .put("poster", "https://image.tmdb.org/t/p/w500/poster.jpg")
            .put("backdrop", "https://untrusted.invalid/backdrop.jpg")
        val cacheFile = File(temporary.root, filmStorageKey(lookup.cacheKey) + ".json")
        cacheFile.writeText(JSONObject().put("result", caption).put("fetchedAt", System.currentTimeMillis()).toString())
        val catalog = TmdbCatalog(temporary.root, null, { if (it.isFile) JSONObject(it.readText()) else null }, { _, _ -> })
        val cached = requireNotNull(catalog.read(lookup))
        val details = requireNotNull(cached.details)
        assertTrue(cached.fresh)
        assertEquals(241, details.tmdbId)
        assertEquals("Actor A", details.actors)
        assertEquals(116, details.runtimeMinutes)
        assertNotNull(details.posterUrl)
        assertNull(details.backdropUrl)
    }

    @Test fun boundsPosterDimensionsAndEvictsOnlyPosterFiles() {
        assertTrue(safePosterSize(3840, 2160))
        assertFalse(safePosterSize(4096, 4096))
        assertFalse(safePosterSize(Int.MAX_VALUE, Int.MAX_VALUE))
        val old = temporary.newFile("a".repeat(64)).apply { writeBytes(ByteArray(8)); setLastModified(1_000) }
        val recent = temporary.newFile("b".repeat(64) + ".img").apply { writeBytes(ByteArray(8)) }
        val other = temporary.newFile("notes.txt")
        trimPosterCache(temporary.root, maxBytes = 8, maxFiles = 2)
        assertFalse(old.exists())
        assertTrue(recent.isFile)
        assertTrue(other.isFile)
        assertNull(readCachedPoster(recent, 4))
    }

    @Test fun diagnosticsUseExceptionTypeWithoutItsMessage() {
        val log = DiagnosticLog(File(temporary.root, "log.txt"))
        log.record(DiagnosticEvent.MEDIA_OPEN)
        assertTrue(log.read().isEmpty())
        log.enabled = true
        log.record(DiagnosticEvent.MEDIA_ERROR, 2, error = IllegalArgumentException("private path"))
        val text = log.read().decodeToString()
        assertTrue(text.contains("MEDIA_ERROR 2 IllegalArgumentException"))
        assertFalse(text.contains("private path"))
    }
}
