package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.airplay.CarPlayMediaButton

/** Guarded by the controller's callState lock. A pre-ring pause is only a hint for an
 * explicit seek, never permission to start music automatically. */
internal class PostCallSeek {
    private var pausedAt: Long? = null
    private var manualPause = false
    private var interrupted = false
    private var endedAt: Long? = null
    private var pending: Int? = null

    fun playbackChanged(playing: Boolean, inCall: Boolean, now: Long): Int? {
        if (inCall) return null
        if (!playing) {
            if (!manualPause) pausedAt = now
            return null
        }
        val key = pending
        reset()
        return key
    }

    fun begin(playing: Boolean, now: Long) {
        interrupted = !manualPause && (playing || pausedAt?.let { now - it in 0L..2_000L } == true)
        pausedAt = null
        endedAt = null
        pending = null
    }

    fun end(now: Long) {
        if (interrupted) endedAt = now
    }

    fun command(index: Int, playing: Boolean, now: Long): Boolean {
        val seek = index == CarPlayMediaButton.NEXT || index == CarPlayMediaButton.PREVIOUS
        if (seek && !playing && endedAt?.let { now - it in 0L..60_000L } == true) {
            pending = index
            return true
        }
        reset()
        manualPause = index == CarPlayMediaButton.PAUSE ||
            (index == CarPlayMediaButton.PLAY_PAUSE && playing)
        return false
    }

    fun hasPending() = pending != null

    fun takePending(): Int? = pending?.also { reset() }

    fun reset() {
        interrupted = false
        pausedAt = null
        endedAt = null
        pending = null
        manualPause = false
    }
}
