package com.dotplayer.demo

class ResumeSeek(private val positionMs: Long = 0L) {
    var pending = positionMs > 0
        private set
    private var previousClock = 0L

    fun target(clockMs: Long, durationMs: Long, seekable: Boolean, playing: Boolean, tailMs: Long): Long? {
        if (!pending || !playing || !seekable || durationMs <= 0 || clockMs <= previousClock) return null
        val last = previousClock
        previousClock = clockMs
        if (last == 0L) return null
        cancel()
        return positionMs.takeIf { it < durationMs - tailMs }
    }

    fun cancel() { pending = false }
}
