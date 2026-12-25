package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.QueueTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TasteTest {

    @Test
    fun tasteSurvivesARoundTrip() {
        val t = Taste()
        val s = song("abc", "X, Y", "A\tB", "3:05")
        t.note(s, true, 5)
        t.note(s, true, 9)
        val u = Taste.parse(t.text() + "ligne abîmée\n", "")
        assertEquals(listOf("A B"), u.favourites().map { it.title })
        assertEquals("abc\t2\t0\t9\tA B\tX, Y\t\t3:05\n", u.text())
    }

    @Test
    fun aSkippedSongIsNoLongerAFavouriteUntilHeardAgain() {
        val t = Taste()
        val s = song("abc")
        repeat(2) { t.note(s, true, 1) }
        t.note(s, false, 2)
        assertTrue(t.favourites().isEmpty())
        t.note(s, true, 3)
        assertEquals(1, t.favourites().size)
    }

    /** A favourite goes back into queues: it must not drag along the entry it was heard from. */
    @Test
    fun favouritesCarryNoQueueState() {
        val t = Taste()
        val s = song("abc").copy(queueEntryId = "entry", queueTier = QueueTier.USER_QUEUE, playbackSourceId = "PL1", setVideoId = "set")
        repeat(2) { t.note(s, true, 1) }
        assertEquals(song("abc"), t.favourites().single())
    }

    @Test
    fun moodsAreRemembered() {
        val t = Taste()
        t.setMoods("a", 0)
        t.setMoods("b", moodBit('Z'))
        t.addMood("b", moodBit('Y'))
        val u = Taste.parse("", t.moodsText())
        assertEquals(1f, u.suits(FlowMood.WORKOUT, "b"))
        assertEquals(1f, u.suits(FlowMood.ENERGY, "b"))
        assertTrue(u.knowsMoods("a"))
        assertEquals(0f, u.suits(FlowMood.CALM, "a"))
        assertFalse(u.knowsMoods("c"))
    }

    @Test
    fun moodsSuitTheirFlow() {
        val sad = moodBit('c')
        val lively = moodBit('Y')
        assertEquals(1f, FlowMood.WORKOUT.suits(moodBit('Z')))
        assertEquals(0.5f, FlowMood.WORKOUT.suits(lively))
        assertEquals(1f, FlowMood.CALM.suits(sad))
        assertEquals(0f, FlowMood.CALM.suits(sad or lively))
        assertEquals(1f, FlowMood.PARTY.suits(moodBit('b')))
        assertEquals(0, moodBit('?'))
        for (mood in FlowMood.entries) assertEquals(mood, FlowMood.of(mood.key))
        assertEquals(FlowMood.ALL, FlowMood.of("inconnu"))
    }

    @Test
    fun knownSongsAreKept() {
        val a = song("abc", "X", "Un\ttitre", "3:41").copy(albumId = "MPRE1")
        val b = song("def", "Y", "Deux", null).copy(thumbnailUrl = "https://c")
        val text = knownText(listOf(a, b), setOf("def"), 1234, accountKey("Florent"))
        val kept = parseKnown(text)!!
        assertEquals(1234L to accountKey("Florent"), kept.at to kept.account)
        assertNotEquals(accountKey("Florent"), accountKey("Autre"))
        assertEquals(listOf(a.copy(title = "Un titre"), b), kept.songs)
        assertEquals(setOf("def"), kept.liked)
        assertNull(parseKnown("autre chose"))
        // The PC writes the same fingerprint as an unsigned number.
        assertFalse('-' in text.lineSequence().first())
    }

    @Test
    fun keptSongsServeTheirOwnAccountForTwelveHours() {
        assertTrue(keptSongsUsable(fileKey = 1, listenerKey = 1, ageSeconds = 60))
        assertFalse(keptSongsUsable(fileKey = 1, listenerKey = 2, ageSeconds = 60))
        assertFalse(keptSongsUsable(fileKey = 1, listenerKey = 1, ageSeconds = 12 * 3600))
        // A clock set back must not make the file immortal.
        assertFalse(keptSongsUsable(fileKey = 1, listenerKey = 1, ageSeconds = -5))
    }

    @Test
    fun theFirstCreditedArtistLeads() {
        assertEquals("a", leadArtist("A, B et C"))
        assertEquals("a", leadArtist("A & B"))
        assertEquals("a", leadArtist("A et B"))
        assertEquals("", leadArtist(""))
    }
}
