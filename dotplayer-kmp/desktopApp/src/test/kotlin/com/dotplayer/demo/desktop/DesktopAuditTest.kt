package com.dotplayer.demo.desktop

import com.dotplayer.demo.Clip
import com.dotplayer.demo.DemoState
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DesktopAuditTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun overlappingAndUnavailableRootsDoNotAffectOtherFolders() = runBlocking {
        val movies = temporary.newFolder("movies")
        val show = File(movies, "Harbor").apply { mkdir() }
        File(show, "Harbor.S01E01.mp4").writeBytes(byteArrayOf(0))
        val second = temporary.newFolder("second")
        File(second, "Harbor.S01E02.mkv").writeBytes(byteArrayOf(0))
        val result = indexFolders(listOf(movies, show, File(temporary.root, "missing"), second), emptyMap())
        assertTrue(result.issue.orEmpty().contains("missing"))
        assertEquals(listOf(1, 2), result.entries.single().files.map { it.episode })
    }

    @Test fun windowsCredentialsAndProgressMigrateWithoutLosingSettings() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val root = temporary.newFolder("media")
        val clip = Clip("Example", File(root, "example.mp4").absolutePath)
        val token = "playback_fixture.jwt_test_payload.local_signature"
        val settings = File(temporary.root, "settings.json")
        settings.writeText(JSONObject()
            .put("library", root.absolutePath)
            .put("positions", JSONObject().put(clip.address, 12_000))
            .put("tmdbDefault", token)
            .put("volume", 72).toString())
        val fallback = File(temporary.root, "no-config")
        val state = DemoState()
        val store = DesktopStore(temporary.root, fallback).also { it.restore(state) }
        val written = JSONObject(settings.readText())
        assertFalse(written.has("tmdbDefault"))
        assertFalse(written.has("positions"))
        assertFalse(written.toString().contains(token))
        assertEquals(token, store.token)
        assertEquals(12_000L, store.position(clip))
        assertEquals(listOf(root), store.roots)
        val reopened = DesktopStore(temporary.root, fallback)
        assertEquals(token, reopened.token)
        assertEquals(72, reopened.volume)
        assertEquals(12_000L, reopened.position(clip))
        reopened.configure("")
        assertTrue(reopened.save(state))
        assertEquals("", DesktopStore(temporary.root, fallback).token)
    }

    @Test fun outputKeeps4KOnA4KDisplayAndFitsSmallerDisplays() {
        assertEquals(VideoSize(3840, 2160), fitVideo(VideoSize(3840, 2160), VideoSize(3840, 2160)))
        assertEquals(VideoSize(2560, 1440), fitVideo(VideoSize(3840, 2160), VideoSize(2560, 1440)))
        val bounded = fitVideo(VideoSize(7680, 4320), VideoSize(7680, 4320))
        assertTrue(bounded.width.toLong() * bounded.height <= 16_777_216L)
    }
}
