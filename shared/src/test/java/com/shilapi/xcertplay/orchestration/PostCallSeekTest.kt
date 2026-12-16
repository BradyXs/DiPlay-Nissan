package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.airplay.CarPlayMediaButton.NEXT
import com.shilapi.xcertplay.airplay.CarPlayMediaButton.PREVIOUS
import com.shilapi.xcertplay.airplay.CarPlayMediaButton.PAUSE
import org.junit.Assert.*
import org.junit.Test

class PostCallSeekTest {
    private val state = PostCallSeek()

    @Test fun pauseBeforeRingingOnlyRecoversOnExplicitSeek() {
        state.playbackChanged(false, false, 100)
        state.begin(false, 1104)
        state.end(9000)
        assertFalse(state.hasPending())
        assertTrue(state.command(NEXT, false, 9200))
        assertEquals(NEXT, state.playbackChanged(true, false, 9500))
        assertNull(state.takePending())
    }

    @Test fun timeoutConsumesPreviousOnlyOnce() {
        state.begin(true, 0)
        state.playbackChanged(false, true, 50)
        state.end(3000)
        assertTrue(state.command(PREVIOUS, false, 8000))
        assertEquals(PREVIOUS, state.takePending())
        assertNull(state.playbackChanged(true, false, 10000))
    }

    @Test fun manualPauseAndLongStandingPauseAreRespected() {
        state.command(PAUSE, true, 0)
        state.playbackChanged(false, false, 100)
        state.begin(false, 200)
        state.end(300)
        assertFalse(state.command(NEXT, false, 350))
        state.playbackChanged(false, false, 400)
        state.begin(false, 3000)
        state.end(4000)
        assertFalse(state.command(NEXT, false, 4100))
    }

    @Test fun anotherCallOrManualCommandCancelsPendingSeek() {
        state.begin(true, 0)
        state.end(100)
        assertTrue(state.command(PREVIOUS, false, 200))
        state.begin(false, 300)
        assertNull(state.takePending())
        state.begin(true, 1000)
        state.end(2000)
        assertTrue(state.command(NEXT, false, 2200))
        state.command(PAUSE, false, 2300)
        assertNull(state.takePending())
    }

    @Test fun recoveredOrExpiredSessionsKeepNormalSeek() {
        state.begin(true, 0)
        state.end(100)
        state.playbackChanged(true, false, 200)
        state.playbackChanged(false, false, 300)
        assertFalse(state.command(NEXT, false, 400))
        state.begin(true, 500)
        state.end(600)
        assertFalse(state.command(NEXT, false, 60601))
    }
}
