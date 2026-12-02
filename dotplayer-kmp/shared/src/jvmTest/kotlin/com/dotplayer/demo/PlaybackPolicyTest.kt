package com.dotplayer.demo

import org.junit.Assert.*
import org.junit.Test

class PlaybackPolicyTest {
    @Test fun waitsForAStableClockBeforeSeeking() {
        val resume = ResumeSeek(12_000)
        assertNull(resume.target(0, 60_000, true, true, 1_500))
        assertNull(resume.target(300, 60_000, false, true, 1_500))
        assertNull(resume.target(350, 60_000, true, false, 1_500))
        assertNull(resume.target(400, 60_000, true, true, 1_500))
        assertNull(resume.target(400, 60_000, true, true, 1_500))
        assertEquals(12_000L, resume.target(650, 60_000, true, true, 1_500))
        assertFalse(resume.pending)
        assertNull(resume.target(900, 60_000, true, true, 1_500))
    }

    @Test fun cancelsNearTheEndOrAfterManualSeek() {
        val resume = ResumeSeek(59_000)
        assertNull(resume.target(200, 60_000, true, true, 1_500))
        assertNull(resume.target(300, 60_000, true, true, 1_500))
        assertFalse(resume.pending)
        val manual = ResumeSeek(8_000)
        manual.cancel()
        assertNull(manual.target(500, 60_000, true, true, 1_500))
    }

    @Test fun canonicalizesLanguagesAndRemembersExactTracks() {
        assertEquals("en", trackLanguage("English", ""))
        assertEquals("en", trackLanguage("eng", ""))
        assertEquals("zh-hant", trackLanguage(null, "繁體中文"))
        val en = TrackChoice(2, "English", "en")
        val ja = TrackChoice(3, "Japanese", "ja")
        val off = TrackChoice(-1, "关闭")
        val comment = TrackChoice(5, "English Commentary", "en")
        val memory = TrackMemory()
            .remember("one") { FilmTrackSettings(en, off, 500) }
            .remember("two") { FilmTrackSettings(ja) }
            .remember("three") { FilmTrackSettings(comment) }
        val reopened = TrackMemory.decode(memory.encode())
        assertEquals(2, reopened.restore("new").audio(listOf(comment, en, ja), 5))
        assertEquals(5, reopened.restore("three").audio(listOf(en, comment), 2))
        assertEquals(-1, reopened.restore("one").subtitles(listOf(en), 2))
        assertEquals(500, FilmTrackSettings.decode(reopened.forFilm("one").encode()).subtitleDelayMs)
        assertFalse(TrackMemory.decode("{bad").restore("new").pending)
    }

    @Test fun parsesSmbWithoutCredentialsInAddress() {
        val path = requireNotNull(SmbLocation.parse("\\\\NAS\\Media\\电影"))
        assertEquals("smb://nas/Media/电影", path.displayAddress)
        assertEquals("nas/media", path.shareKey)
        assertNull(SmbLocation.parse("smb://name:secret@nas/Media"))
        assertNull(SmbLocation.parse("smb://nas/Media/../Documents"))
    }
}
