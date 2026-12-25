package com.music.bitchord.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.flow.FlowPlayback
import com.music.bitchord.playback.flow.FlowQueue
import com.music.bitchord.playback.flow.FlowSource
import com.music.bitchord.playback.flow.onDiscontinuity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

/** How the player's jumps read to My Flow. What it then does with them is tested in :shared. */
class FlowDiscontinuityTest {

    private val notes = ArrayList<Pair<String, Boolean>>()

    private val source = object : FlowSource {
        override suspend fun more() = emptyList<Song>()
        override fun giveBack(songs: List<Song>) = Unit
        override fun note(song: Song, liked: Boolean) { notes += song.videoId to liked }
    }

    private object EmptyQueue : FlowQueue {
        override val size = 0
        override val current = 0
        override fun songAt(index: Int) = error("vide")
        override val playing = true
        override val ranOut = false
        override val repeatsAll = false
        override val offLimits = false
        override val blending = false
        override fun add(songs: List<Song>) = Unit
        override fun remove(from: Int, to: Int) = Unit
        override fun playNext() = Unit
    }

    private val flow = FlowPlayback(CoroutineScope(Dispatchers.Unconfined), EmptyQueue, source)

    private fun at(row: Int, positionMs: Long = 0) = Player.PositionInfo(
        null, row, MediaItem.Builder().setMediaId("song$row").build(), null, row, positionMs, positionMs, -1, -1,
    )

    @Test
    fun aSongPlayedToItsEndIsAListen() {
        flow.onDiscontinuity(at(3, 200_000), at(4), Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        assertEquals(listOf("song3" to true), notes)
    }

    @Test
    fun aSongOnRepeatIsNotOneMoreListen() {
        flow.onDiscontinuity(at(3, 200_000), at(3), Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        assertEquals(emptyList<Any>(), notes)
    }

    /** An upgrade to a better copy, or an edit of the queue. */
    @Test
    fun aReplacedItemIsNeitherAListenNorASkip() {
        flow.onDiscontinuity(at(3, 60_000), at(4), Player.DISCONTINUITY_REASON_REMOVE)
        flow.onDiscontinuity(at(3, 60_000), at(3, 60_000), Player.DISCONTINUITY_REASON_INTERNAL)
        assertEquals(emptyList<Any>(), notes)
    }

    /** Previous, or a song picked further down the queue. */
    @Test
    fun goingAnywhereButToTheNextSongSaysNothing() {
        flow.onDiscontinuity(at(3, 60_000), at(2), Player.DISCONTINUITY_REASON_SEEK)
        flow.onDiscontinuity(at(3, 60_000), at(6), Player.DISCONTINUITY_REASON_SEEK)
        assertEquals(emptyList<Any>(), notes)
    }
}
