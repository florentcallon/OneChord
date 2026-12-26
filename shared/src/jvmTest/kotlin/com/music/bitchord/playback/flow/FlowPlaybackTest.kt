package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlowPlaybackTest {

    private class Queue(songs: List<Song>, override var current: Int = 0) : FlowQueue {
        val songs = songs.toMutableList()
        override val size get() = songs.size
        override fun songAt(index: Int) = songs[index]
        override var playing = true
        override var ranOut = false
        override var repeatsAll = false
        override var offLimits = false
        override var blending = false
        override fun add(songs: List<Song>) { this.songs += songs }
        override fun remove(from: Int, to: Int) { songs.subList(from, to).clear() }
        override fun playNext() { current++; ranOut = false }

        val ids get() = songs.map { it.videoId }
        val upcoming get() = ids.drop(current + 1)
    }

    /** Serves n1, n2, n3… six at a time. */
    private class Source : FlowSource {
        var served = 0
        var calls = 0
        var atOnce = 6
        var gate: CompletableDeferred<Unit>? = null
        val returned = ArrayList<String>()
        val notes = ArrayList<Pair<String, Boolean>>()

        override suspend fun more(): List<Song> {
            calls++
            val songs = List(atOnce) { song("n${++served}") }
            gate?.await()
            return songs
        }

        override fun giveBack(songs: List<Song>) { songs.mapTo(returned) { it.videoId } }
        override fun note(song: Song, liked: Boolean) { notes += song.videoId to liked }
    }

    private fun flow(vararg ids: String) = ids.map { song(it).asFlow("Mon flux") }
    private fun byHand(id: String) = song(id).copy(queueTier = QueueTier.USER_QUEUE)
    private val source = Source()

    private fun test(queue: Queue, block: suspend FlowPlayback.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        FlowPlayback(scope, queue, source, blendCheckMs = 1).block()
        scope.cancel()
    }

    private suspend fun settle() = repeat(20) { yield() }

    private fun FlowPlayback.skip(queue: Queue, atMs: Long = 30_000) {
        val left = queue.songAt(queue.current)
        queue.current++
        onLeft(left, Leaving.NEXT, atMs, 200_000)
    }

    // ── What counts as a listen ─────────────────────────────────────────────

    @Test
    fun aListenIsASongFinishedOrLeftPastItsMiddle() {
        assertEquals(true, listenVerdict(Leaving.FINISHED, 0, 0))
        assertEquals(false, listenVerdict(Leaving.NEXT, 60_000, 200_000))
        assertEquals(true, listenVerdict(Leaving.NEXT, 100_000, 200_000))
        assertNull(listenVerdict(Leaving.NEXT, 1_400, 200_000))
        assertNull(listenVerdict(Leaving.NEXT, 60_000, 0))
        assertNull(listenVerdict(Leaving.OTHER, 60_000, 200_000))
    }

    @Test
    fun theQueueIsToppedUpAtFourSongs() {
        assertTrue(flowNeedsMore(upcoming = 4, isFlow = true, repeatAll = false, offLimits = false))
        assertFalse(flowNeedsMore(upcoming = 5, isFlow = true, repeatAll = false, offLimits = false))
        assertFalse(flowNeedsMore(upcoming = 0, isFlow = false, repeatAll = false, offLimits = false))
        assertFalse(flowNeedsMore(upcoming = 0, isFlow = true, repeatAll = true, offLimits = false))
        assertFalse(flowNeedsMore(upcoming = 0, isFlow = true, repeatAll = false, offLimits = true))
    }

    /** Notes are taken everywhere, not only in the flow. A podcast says nothing about music. */
    @Test
    fun listensAreNotedOutsideTheFlowToo() = test(Queue(listOf(song("a"), song("b")))) {
        onLeft(song("a"), Leaving.FINISHED, 0, 0)
        onLeft(song("p").copy(isPodcast = true), Leaving.FINISHED, 0, 0)
        settle()
        assertEquals(listOf("a" to true), source.notes)
        assertEquals(0, source.calls)
    }

    /** What plays for a party is not this listener's choice alone. */
    @Test
    fun aPartyIsNotNoted() {
        val queue = Queue(flow("a", "b")).apply { offLimits = true }
        test(queue) {
            assertFalse(topUp())
            onLeft(queue.songs[0], Leaving.FINISHED, 0, 0)
            settle()
        }
        assertEquals(emptyList(), source.notes)
        assertEquals(0, source.calls)
    }

    // ── Recognising the flow ────────────────────────────────────────────────

    @Test
    fun aFlowSongSaysWhereItComesFrom() {
        val song = song("a").asFlow("Mon flux")
        assertTrue(song.isFlow)
        assertEquals("Mon flux", song.playbackSource)
        assertEquals(PlaybackSourceType.HOME, song.playbackSourceType)
        assertEquals(QueueTier.CONTEXT, song.queueTier)
    }

    /** Otherwise the usual radio of the song added by hand would run into the flow. */
    @Test
    fun aSongAddedByHandDoesNotEndTheFlow() {
        val queue = Queue(flow("a") + byHand("m") + flow("b"), current = 1)
        test(queue) { assertTrue(topUp()); settle() }
        assertEquals(listOf("a", "m", "b", "n1", "n2", "n3", "n4", "n5", "n6"), queue.ids)

        val last = Queue(flow("a") + byHand("m"), current = 1)
        test(last) { assertTrue(topUp()) }
    }

    @Test
    fun anotherQueueIsLeftAlone() {
        val album = Queue(listOf(song("a"), song("b")))
        test(album) { assertFalse(topUp()); settle() }
        // A radio started from a flow song keeps that song, and its radio carries its source.
        val radio = Queue(flow("a") + song("r").asFlow("Mon flux").copy(queueTier = QueueTier.AUTOPLAY))
        test(radio) { assertFalse(topUp()); settle() }
        assertEquals(0, source.calls)
    }

    // ── Topping up ──────────────────────────────────────────────────────────

    @Test
    fun songsAddedJoinTheFlow() {
        val queue = Queue(flow("a", "b"))
        test(queue) { topUp(); settle() }
        assertEquals(7, queue.upcoming.size)
        assertTrue(queue.songs.all { it.isFlow && it.playbackSource == "Mon flux" })
        assertEquals(1, source.calls)
    }

    @Test
    fun severalEventsAskOnce() {
        val queue = Queue(flow("a"))
        source.gate = CompletableDeferred()
        test(queue) {
            repeat(3) { topUp(); settle() }
            source.gate!!.complete(Unit)
            settle()
        }
        assertEquals(1, source.calls)
        assertEquals(6, queue.upcoming.size)
    }

    @Test
    fun nothingIsAskedWhilePaused() {
        val queue = Queue(flow("a")).apply { playing = false }
        test(queue) { assertTrue(topUp()); settle() }
        assertEquals(0, source.calls)
    }

    /** Six songs were on their way when the listener started an album. */
    @Test
    fun songsArrivingTooLateGoBack() {
        val queue = Queue(flow("a"))
        source.gate = CompletableDeferred()
        test(queue) {
            topUp()
            settle()
            queue.songs.clear()
            queue.songs += song("album")
            source.gate!!.complete(Unit)
            settle()
        }
        assertEquals(listOf("album"), queue.ids)
        assertEquals((1..6).map { "n$it" }, source.returned)
    }

    /** After a restart the engine no longer knows what is queued. */
    @Test
    fun aSongAlreadyQueuedIsNotAddedTwice() {
        val queue = Queue(flow("a", "n2"))
        test(queue) { topUp(); settle() }
        assertEquals(queue.ids.distinct(), queue.ids)
    }

    @Test
    fun havingNothingToServeStopsThere() {
        val queue = Queue(flow("a"))
        source.atOnce = 0
        test(queue) { topUp(); settle() }
        assertEquals(1, source.calls)
        // Only songs that are queued already: just as empty.
        val same = Queue(flow("a", "n1"))
        source.atOnce = 1
        test(same) { topUp(); settle() }
        assertEquals(2, source.calls)
    }

    /** The network came back after the last song had ended. */
    @Test
    fun aFlowThatRanOutPlaysOn() {
        val queue = Queue(flow("a")).apply { ranOut = true }
        test(queue) {
            onLeft(queue.songs[0], Leaving.FINISHED, 0, 0)
            topUp()
            settle()
            assertEquals(1, queue.current)
            // The player reports that move as a press on Next, at the end of the song.
            onLeft(queue.songs[0], Leaving.NEXT, 200_000, 200_000)
            settle()
        }
        assertEquals(listOf("a" to true), source.notes)
        assertEquals(1, source.calls)
    }

    // ── Skipping ────────────────────────────────────────────────────────────

    @Test
    fun skippingRedrawsWhatFollows() {
        val queue = Queue(flow("a", "b", "c") + byHand("m") + flow("d", "e", "f", "g"))
        test(queue) { skip(queue); settle() }
        assertEquals(listOf("a", "b", "m", "n1", "n2", "n3", "n4", "n5", "n6"), queue.ids)
        assertEquals(listOf("c", "d", "e", "f", "g"), source.returned)
        assertEquals(listOf("a" to false), source.notes)
    }

    /** The old songs stay until the new ones arrive, so a second press has somewhere to go. */
    @Test
    fun skippingTwiceInARowAlwaysFindsASong() {
        val queue = Queue(flow("a", "b", "c", "d", "e", "f", "g"))
        source.gate = CompletableDeferred()
        test(queue) {
            skip(queue)
            settle()
            assertEquals(listOf("c", "d", "e", "f", "g"), queue.upcoming)
            skip(queue)
            source.gate!!.complete(Unit)
            settle()
        }
        assertEquals((7..12).map { "n$it" }, queue.upcoming)
        assertTrue(source.returned.containsAll((1..6).map { "n$it" }))
    }

    @Test
    fun skippingWithoutAnythingNewKeepsTheQueue() {
        val queue = Queue(flow("a", "b", "c", "d"))
        source.atOnce = 0
        test(queue) { skip(queue); settle() }
        assertEquals(listOf("c", "d"), queue.upcoming)
    }

    /** The app moves on by itself from a song that won't play. That is nobody's opinion of it. */
    @Test
    fun aBrokenSongIsNotASkip() {
        val queue = Queue(flow("a", "b", "c", "d", "e", "f", "g"))
        test(queue) {
            ignoreNextLeaving()
            skip(queue)
            settle()
            assertEquals(emptyList(), source.notes)
            assertEquals(0, source.calls)
            skip(queue)
        }
        assertEquals(listOf("b" to false), source.notes)
    }

    @Test
    fun leavingAnotherQueueChangesNothingInIt() {
        val queue = Queue(listOf(song("a"), song("b"), song("c")))
        test(queue) { skip(queue); settle() }
        assertEquals(listOf("a", "b", "c"), queue.ids)
        assertEquals(listOf("a" to false), source.notes)
    }

    // ── The settings ────────────────────────────────────────────────────────

    /** The screens only change the settings: the queue has to follow by itself, whoever changed them. */
    @Test
    fun theQueueFollowsTheSettings() {
        val queue = Queue(flow("a", "b", "c", "d"))
        val share = MutableStateFlow(0.4f)
        val mood = MutableStateFlow("tout")
        test(queue) {
            follow(share, mood)
            settle()
            assertEquals(listOf("b", "c", "d"), queue.upcoming)
            share.value = 1f
            settle()
            assertEquals(listOf("b") + (1..6).map { "n$it" }, queue.upcoming)
            mood.value = "calme"
            settle()
            assertEquals((7..12).map { "n$it" }, queue.upcoming)
        }
    }

    @Test
    fun anotherShareKeepsTheNextSong() {
        val queue = Queue(flow("a", "b", "c", "d"))
        test(queue) { onShareChanged(); settle() }
        assertEquals(listOf("b", "n1", "n2", "n3", "n4", "n5", "n6"), queue.upcoming)
        assertEquals(listOf("c", "d"), source.returned)
    }

    @Test
    fun anotherMoodRedoesEverythingAfterTheCurrentSong() {
        val queue = Queue(flow("a", "b", "c") + byHand("m"))
        test(queue) { onMoodChanged(); settle() }
        assertEquals(listOf("m", "n1", "n2", "n3", "n4", "n5", "n6"), queue.upcoming)
    }

    /** What was drawn for the old mood goes back before the new one is drawn. */
    @Test
    fun aMoodChangedDuringADrawDrawsAgain() {
        val queue = Queue(flow("a"))
        source.gate = CompletableDeferred()
        test(queue) {
            topUp()
            settle()
            onMoodChanged()
            source.gate!!.complete(Unit)
            settle()
        }
        assertEquals((1..6).map { "n$it" }, source.returned)
        assertEquals((7..12).map { "n$it" }, queue.upcoming)
    }

    /** The setting is the listener's to change while paused, and shows at once. */
    @Test
    fun settingsApplyWhilePaused() {
        val queue = Queue(flow("a", "b")).apply { playing = false }
        test(queue) { onMoodChanged(); settle() }
        assertEquals((1..6).map { "n$it" }, queue.upcoming)
    }

    /** The entering song is already audible: nothing is taken out before it is the current one. */
    @Test
    fun aBlendIsNeverCut() {
        val queue = Queue(flow("a", "b", "c")).apply { blending = true }
        test(queue) {
            onMoodChanged()
            delay(20)
            assertEquals(listOf("a", "b", "c"), queue.ids)
            queue.current = 1
            queue.blending = false
            delay(20)
        }
        assertEquals("b", queue.ids[queue.current])
        assertEquals((1..6).map { "n$it" }, queue.upcoming)
    }

    /** The loop is what the listener asked for: skipping goes round it, and only a setting changes it. */
    @Test
    fun aRepeatedQueueOnlyChangesWithTheSettings() {
        val queue = Queue(flow("a", "b", "c")).apply { repeatsAll = true }
        test(queue) {
            skip(queue)
            settle()
            assertEquals(listOf("a", "b", "c"), queue.ids)
            onMoodChanged()
            settle()
        }
        assertEquals(listOf("a", "b") + (1..6).map { "n$it" }, queue.ids)
    }

    // ── Disliking ───────────────────────────────────────────────────────────

    private fun avoiding(vararg ids: String) = Avoid().apply { ids.forEach { setSong(song(it), true) } }

    @Test
    fun dislikingTheCurrentSongCountsAsOneSkip() {
        val queue = Queue(flow("a", "b", "c"))
        test(queue) {
            onAvoided(avoiding())
            onAvoided(avoiding("a"))
            // The app then moves on by itself, past the middle of the song.
            skip(queue, atMs = 150_000)
            settle()
        }
        assertEquals(listOf("a" to false), source.notes)
    }

    @Test
    fun aSongDislikedLongAgoIsNotSkippedAgain() {
        val queue = Queue(flow("a", "b"))
        test(queue) {
            onAvoided(avoiding("a"))
            onAvoided(avoiding("a", "z"))
            settle()
        }
        assertEquals(emptyList(), source.notes)
    }

    @Test
    fun avoidedSongsLeaveTheQueueUnlessTheyWereAskedFor() {
        val radio = song("a").copy(queueTier = QueueTier.AUTOPLAY)
        val queue = Queue(flow("x", "b") + byHand("a") + radio + flow("a", "c", "d", "e", "f", "g"))
        test(queue) {
            onAvoided(avoiding())
            onAvoided(avoiding("a"))
            settle()
        }
        assertEquals(listOf("x", "b", "a", "c", "d", "e", "f", "g"), queue.ids)
        assertEquals(QueueTier.USER_QUEUE, queue.songs[2].queueTier)
        assertEquals(0, source.calls)
    }

    @Test
    fun anAlbumKeepsTheSongsItCameWith() {
        val queue = Queue(listOf(song("x"), song("a")))
        test(queue) {
            onAvoided(avoiding())
            onAvoided(avoiding("a"))
            settle()
        }
        assertEquals(listOf("x", "a"), queue.ids)
    }

    /** Told from the end: a song queued by hand can be playing in the middle of a flow. */
    @Test
    fun aQueueIsAFlowWhateverIsPlaying() {
        val flow = song("f").asFlow("Mon flux")
        val byHand = song("h").copy(queueTier = QueueTier.USER_QUEUE)
        assertTrue(listOf(song("x"), flow, byHand).isFlow())
        assertFalse(listOf(flow, song("radio").copy(queueTier = QueueTier.AUTOPLAY)).isFlow())
        assertFalse(emptyList<Song>().isFlow())
    }
}
