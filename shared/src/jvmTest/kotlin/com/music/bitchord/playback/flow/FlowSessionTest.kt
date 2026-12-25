package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.Song
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlowSessionTest {

    private val asked = java.util.Collections.synchronizedList(ArrayList<Pair<String, Char?>>())
    private val taste = Taste()
    private val engine = FlowEngine(Random(1)).apply { learn(songs('k', 60, 30)) }

    private fun session(radio: suspend (String, Char?) -> Result<FlowRadio>) =
        FlowSession(engine, taste) { id, mood -> asked += id to mood; radio(id, mood) }

    private fun offline() = session { _, _ -> Result.failure(IOException("offline")) }

    /** A radio of ten songs nobody has seen, opening on its seed as YouTube's do. */
    private val unseen = AtomicInteger()
    private fun radioFrom(id: String, moods: Int? = 0) = Result.success(
        FlowRadio(listOf(song(id)) + List(10) { unseen.incrementAndGet() }.map { song(idOf('n', it), "n $it", "n $it") }, moods),
    )

    private fun FlowSession.six(share: Float, mood: FlowMood = FlowMood.ALL): List<Song> =
        runBlocking { draw(6, share, mood, atSeconds = 0) }

    @Test
    fun offlineStillPlaysKnownSongs() {
        val got = offline().six(share = 0.4f)
        assertEquals(6, got.size)
        assertTrue(got.all { it.videoId.startsWith('k') })
        assertEquals(asked.size, asked.distinct().size, "une même radio a été redemandée")
        assertTrue(asked.size <= 3, "${asked.size} demandes")
    }

    @Test
    fun discoveriesArriveInTheFirstDraw() {
        val got = session { id, _ -> radioFrom(id) }.six(share = 0.5f)
        assertEquals(3, got.count { it.videoId.startsWith('n') })
    }

    @Test
    fun shareZeroAsksNothingInAllMood() {
        assertEquals(6, offline().six(share = 0f).size)
        assertTrue(asked.isEmpty())
    }

    @Test
    fun atMostFourRequestsAtOnce() {
        val running = AtomicInteger()
        val most = AtomicInteger()
        session { id, _ ->
            most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            delay(20)
            running.decrementAndGet()
            radioFrom(id)
        }.six(share = 0.4f, mood = FlowMood.CALM)
        assertTrue(asked.size > 4, "le test ne demande que ${asked.size} radios")
        assertEquals(4, most.get())
    }

    /** A mood radio opens on its seed whatever that song sounds like. */
    @Test
    fun aMoodRadioSaysNothingAboutItsSeed() {
        val neighbour = idOf('k', 59)
        session { id, mood ->
            if (mood == null) Result.failure(IOException())
            else Result.success(FlowRadio(listOf(song(id), song(neighbour)), 0))
        }.six(share = 0.4f, mood = FlowMood.CALM)
        val seeds = asked.filter { it.second != null }.map { it.first }.filter { it != neighbour }
        assertTrue(seeds.isNotEmpty())
        seeds.forEach { assertFalse(taste.knowsMoods(it), it) }
        assertEquals(1f, taste.suits(FlowMood.CALM, neighbour))
    }

    @Test
    fun aPlainRadioTellsItsSeedsMoods() {
        session { id, _ -> radioFrom(id, moods = moodBit('X')) }.six(share = 0f, mood = FlowMood.CALM)
        val sounded = asked.filter { it.second == null }.map { it.first }
        assertEquals(12, sounded.size)
        sounded.forEach { assertEquals(1f, taste.suits(FlowMood.CALM, it)) }
    }

    /** An empty answer is a failed one: remembering "no mood" would hide the song for good. */
    @Test
    fun anEmptyRadioTeachesNothing() {
        session { _, _ -> Result.success(FlowRadio(emptyList(), 0)) }.six(share = 0f, mood = FlowMood.CALM)
        assertTrue(asked.isNotEmpty())
        asked.forEach { (id, _) -> assertFalse(taste.knowsMoods(id)) }
    }

    /** YouTube sometimes sends the queue without its mood chips: the song stays to be asked about. */
    @Test
    fun aRadioWithoutMoodsTeachesNone() {
        session { id, _ -> Result.success(FlowRadio(listOf(song(id)), moods = null)) }.six(share = 0f, mood = FlowMood.CALM)
        asked.forEach { (id, _) -> assertFalse(taste.knowsMoods(id)) }
    }

    @Test
    fun avoidedSongsNeverReachTheReserve() {
        taste.avoid.setArtist("Écarté", null, true)
        session { id, _ -> Result.success(FlowRadio(listOf(song(id), song("nnnnnnnnnnn", "Écarté")), 0)) }.six(share = 1f)
        assertEquals(0, engine.freshCount)
    }

    @Test
    fun workoutAlternatesItsTwoRadios() {
        session { id, _ -> radioFrom(id) }.six(share = 1f, mood = FlowMood.WORKOUT)
        assertEquals(setOf<Char?>('Z', 'Y'), asked.map { it.second }.toSet())
    }
}
