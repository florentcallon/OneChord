package com.music.bitchord.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class FlowStageTest {
    private fun stage(
        signedIn: Boolean = true,
        queued: Boolean = false,
        playing: Boolean = false,
        starting: Boolean = false,
        nothingFound: Boolean = false,
    ) = flowStage(signedIn, queued, playing, starting, nothingFound)

    @Test
    fun `other music playing leaves the card ready to start`() {
        assertEquals(FlowStage.READY, stage(playing = true))
        assertEquals(FlowStage.SIGNED_OUT, stage(signedIn = false, playing = true))
    }

    @Test
    fun `a flow already queued can be paused and resumed, even signed out`() {
        assertEquals(FlowStage.PLAYING, stage(queued = true, playing = true, signedIn = false))
        assertEquals(FlowStage.PAUSED, stage(queued = true, nothingFound = true))
    }

    @Test
    fun `starting again shows, and so does finding nothing`() {
        assertEquals(FlowStage.STARTING, stage(starting = true, nothingFound = true))
        assertEquals(FlowStage.NOTHING_FOUND, stage(nothingFound = true, playing = true))
    }
}
