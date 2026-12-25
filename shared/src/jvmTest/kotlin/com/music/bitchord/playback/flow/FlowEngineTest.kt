package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.Song
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlowEngineTest {

    private fun flow(known: Int, fresh: Int, seed: Int = 1): FlowEngine {
        val e = FlowEngine(Random(seed))
        e.learn(songs('k', known, 30))
        songs('n', fresh, 40).chunked(14).forEachIndexed { i, part ->
            e.discover(song("départ", title = "départ $i"), part)
        }
        return e
    }

    private fun isNew(s: Song) = s.videoId.startsWith('n')

    @Test
    fun theMixFollowsTheSetting() {
        for (share in listOf(0f, 0.2f, 0.5f, 0.75f, 1f)) {
            val e = flow(400, 150, 3)
            val t = Taste()
            val got = List(100) { assertNotNull(e.pick(share, t, 0)) }
            val new = got.count(::isNew)
            assertTrue(abs(new - share * 100) <= 1f, "$share : $new")
            assertEquals(100, got.distinctBy { it.videoId }.size, "un titre est revenu")
            got.windowed(5).forEach { five ->
                assertEquals(5, five.distinctBy { it.artist }.size, "deux fois le même artiste en cinq titres")
            }
        }
    }

    @Test
    fun discoveriesComeFromSeveralPlaces() {
        val e = flow(50, 56, 4)
        val got = List(12) { assertNotNull(e.pick(1f, Taste(), 0)) }
        val from = got.map { e.origin.getValue(it.videoId) }
        assertTrue(from.zipWithNext().count { (a, b) -> a == b } <= 1, "$from")
    }

    @Test
    fun skippedArtistsComeBackLess() {
        fun count(t: Taste): Int {
            val e = flow(400, 0, 9)
            return List(200) { assertNotNull(e.pick(0f, t, 0)) }.count { it.artist == "k artiste 7" }
        }
        val t = Taste()
        val before = count(t)
        val all = songs('k', 400, 30)
        for (i in listOf(7, 37, 67, 97)) t.note(all[i], false, 0)
        val after = count(t)
        assertTrue(before >= 4 && after <= before / 2, "$before puis $after")
    }

    @Test
    fun whatIsDislikedNeverComesBack() {
        val e = flow(60, 40, 5)
        val t = Taste()
        t.avoid.setArtist("k artiste 7", null, true)
        t.avoid.setSong(songs('k', 1, 30)[0], true)
        t.avoid.setArtist("n artiste 3", null, true)
        e.forget(t.avoid)
        assertEquals(39, e.freshCount)
        repeat(300) {
            val s = assertNotNull(e.pick(0.3f, t, 0))
            assertTrue(!t.avoid.rejects(s), "$s")
            e.seed(t)?.let { seed -> assertTrue(!t.avoid.rejects(seed), "$seed") }
        }
        // Everything avoided: nothing left to serve, and no endless loop looking for it.
        val alone = FlowEngine(Random(1)).apply { learn(songs('k', 1, 1)) }
        assertNull(alone.pick(0f, t, 0))
        assertNull(alone.seed(t))
    }

    @Test
    fun forgottenSongsBeatYesterdays() {
        val all = songs('k', 60, 60)
        val t = Taste()
        val at = 100 * DAY
        all.forEachIndexed { i, s -> t.note(s, true, if (i < 30) at - 3600 else at - 60 * DAY) }
        var old = 0
        for (seed in 0 until 40) {
            val e = FlowEngine(Random(seed)).apply { learn(all) }
            old += List(10) { assertNotNull(e.pick(0f, t, at)) }.count { numberOf(it) >= 30 }
        }
        assertTrue(old > 340, "$old sur 400")
    }

    @Test
    fun smallLibrariesNeverRunDry() {
        for ((known, fresh) in listOf(1 to 0, 3 to 0, 0 to 2, 12 to 5)) {
            val e = FlowEngine(Random(1))
            e.learn(songs('k', known, 2))
            e.discover(song("départ"), songs('n', fresh, 1))
            // With nothing new coming in, only known songs can return.
            val picks = if (known == 0) fresh else 500
            repeat(picks) { i -> assertNotNull(e.pick(0.5f, Taste(), 0), "$known+$fresh : vide après $i") }
        }
        assertNull(FlowEngine(Random(1)).pick(0.5f, Taste(), 0))
    }

    @Test
    fun changingTheSettingGivesDiscoveriesBack() {
        val e = flow(50, 20, 2)
        val got = List(10) { assertNotNull(e.pick(1f, Taste(), 0)) }
        assertEquals(10 to 10, e.freshCount to e.origin.size)
        assertTrue(e.origin.getValue(got[0].videoId).startsWith("départ"))
        e.giveBack(got.drop(2))
        assertEquals(18 to 2, e.freshCount to e.origin.size)
    }

    @Test
    fun veryLongAndVeryShortTracksAreLeftOut() {
        val e = FlowEngine(Random(1))
        val lengths = listOf("3:20", "11:59", "1:02:00", "0:31", null)
        e.learn(lengths.mapIndexed { i, d -> song(idOf('k', i), duration = d) })
        assertEquals(listOf("3:20", "11:59", null), e.known.map { it.durationText })
    }

    @Test
    fun aMoodOnlyPlaysSongsThatSuitIt() {
        val e = flow(100, 0, 3)
        val t = Taste()
        // One song in four is calm, one in four lively, the rest unknown.
        for (i in 0 until 100) {
            when (i % 4) {
                0 -> t.setMoods(idOf('k', i), moodBit('X'))
                1 -> t.setMoods(idOf('k', i), moodBit('Y') or moodBit('c'))
            }
        }
        e.setMood(FlowMood.CALM)
        assertEquals(25, e.inMood(t))
        e.discover(song("départ"), songs('d', 14, 7))
        val got = List(20) { assertNotNull(e.pick(0.4f, t, 1_000_000)) }
        val known = got.filter { it.videoId.startsWith('k') }
        assertTrue(known.size >= 10, "${known.size} titres connus")
        assertTrue(known.all { numberOf(it) % 4 == 0 }, "un titre qui n'est pas calme est passé")
        // Only what is unknown gets asked about, and never the same song twice.
        val ask = e.unsure(t, 12)
        assertEquals(12, ask.distinctBy { it.videoId }.size)
        assertTrue(ask.all { numberOf(it) % 4 > 1 })
        // Another mood empties the discoveries, which no longer suit it.
        e.setMood(FlowMood.ENERGY)
        assertEquals(0 to 25, e.freshCount to e.inMood(t))
        e.setMood(FlowMood.ALL)
        assertTrue(e.inMood(t) >= 80)
    }

    @Test
    fun podcastsAndLocalFilesAreNeverLearned() {
        val e = FlowEngine(Random(1))
        val foreign = listOf(
            song("aaaaaaaaaaa").copy(isPodcast = true),
            song("bbbbbbbbbbb").copy(localUri = "content://1"),
            song("court"),
        )
        e.learn(foreign)
        e.discover(song("départ"), foreign)
        assertEquals(0 to 0, e.known.size to e.freshCount)
    }

    @Test
    fun clipAndSongCountOnce() {
        val e = FlowEngine(Random(1))
        e.learn(listOf(song("aaaaaaaaaaa", "X", "Titre"), song("bbbbbbbbbbb", "X", "Titre (Official Video)")))
        e.discover(song("ccccccccccc", "Y", "Départ"), listOf(song("ddddddddddd", "X", "Titre [Clip]")))
        assertEquals(1 to 0, e.known.size to e.freshCount)
    }

    /** Two untranslatable titles by one artist are two songs, not one. */
    @Test
    fun titlesMadeOfSymbolsStayApart() {
        val e = FlowEngine(Random(1))
        e.learn(listOf(song("aaaaaaaaaaa", "X", "!!!"), song("bbbbbbbbbbb", "X", "???")))
        assertEquals(2, e.known.size)
    }

    @Test
    fun aDiscoveryThatBecomesKnownLeavesTheReserve() {
        val e = FlowEngine(Random(1))
        e.discover(song("départ"), listOf(song("aaaaaaaaaaa", "X", "Titre")))
        e.learn(listOf(song("bbbbbbbbbbb", "X", "Titre")))
        assertEquals(1 to 0, e.known.size to e.freshCount)
    }
}
