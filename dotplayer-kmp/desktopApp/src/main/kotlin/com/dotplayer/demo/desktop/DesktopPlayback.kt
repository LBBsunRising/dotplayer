package com.dotplayer.demo.desktop

import com.dotplayer.demo.Clip
import com.dotplayer.demo.DemoState
import com.dotplayer.demo.Playback

internal class DesktopPlayback(
    private val state: DemoState,
    private val player: DesktopDemoPlayer,
    private val store: DesktopStore,
    private val persist: () -> Unit,
) {
    private var resumeAt = 0L
    private var lastSaved = 0L
    private var finished = false

    fun play(clips: List<Clip>, index: Int) {
        if (index !in clips.indices) return
        checkpoint()
        begin(clips[index])
        state.launchGroup(player, clips, index)
        persist()
    }

    private fun begin(clip: Clip) {
        resumeAt = store.position(clip)
        finished = false
        lastSaved = System.nanoTime()
    }

    fun update(clip: Clip, progress: Playback) {
        if (clip != state.currentClip) return
        if (progress.ended && !finished) {
            finished = true
            resumeAt = 0
            store.checkpoint(clip, 0)
            if (state.next(player)) state.currentClip?.let(::begin)
            persist()
            return
        }
        if (resumeAt > 0 && progress.seekable && progress.duration > 0) {
            val start = resumeAt
            resumeAt = 0
            if (start < progress.duration - 1_000) player.seek(start)
            return
        }
        if (progress.playing && System.nanoTime() - lastSaved >= 5_000_000_000L) {
            if (save(clip, progress)) persist()
            lastSaved = System.nanoTime()
        }
    }

    private fun save(clip: Clip, progress: Playback): Boolean {
        if (!store.resume || finished || resumeAt > 0 || !progress.seekable || progress.duration <= 0) return false
        val position = progress.position.takeIf { it >= 1_500 && it < progress.duration - 1_000 } ?: 0L
        store.checkpoint(clip, position, progress.duration)
        return true
    }

    fun checkpoint() {
        val clip = state.currentClip ?: return
        if (save(clip, player.snapshot())) persist()
    }

    fun leave() {
        checkpoint()
        state.exitPlayer(player)
        persist()
    }
}
