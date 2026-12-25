package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.ShelfItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AvoidTest {

    @Test
    fun anArtistIsFoundInAnyCredit() {
        val a = Avoid()
        a.setArtist("Drake", "UC1", true)
        for (credit in listOf("Drake", "drake", "Rihanna, Drake", "Rihanna & Drake", "Rihanna et Drake")) {
            assertTrue(a.rejects(song("x", credit)), credit)
        }
        assertFalse(a.rejects(song("x", "Nick Drake")))
        assertFalse(a.rejects(song("x", "")))
        assertTrue(a.rejects(song("x", "Un autre nom").copy(artistId = "UC1")))
        a.setArtist("Simon & Garfunkel", null, true)
        assertTrue(a.rejects(song("x", "Simon & Garfunkel")))
        assertFalse(a.rejects(song("x", "Paul Simon")))
        a.setArtist("DRAKE", null, false)
        assertFalse(a.rejects(song("x", "Drake")))
    }

    @Test
    fun secondArtistIsRejectedById() {
        val a = Avoid().apply { setArtist("B", "UCb", true) }
        val credited = listOf(ArtistRef("A", "UCa"), ArtistRef("C", "UCb"))
        assertTrue(a.rejects(song("x", "Autre nom").copy(artists = credited)))
    }

    @Test
    fun theListSurvivesARoundTrip() {
        val a = Avoid()
        a.setSong(song("un", "A\tB"), true)
        a.setSong(song("un", "A\tB"), true)
        a.setSong(song("deux", "C"), true)
        a.setSong(song("deux", "C"), false)
        a.setArtist("Drake", "UC1", true)
        a.setArtist("Autre", null, true)
        val b = Avoid.parse(a.text() + "abîmé\ntitre\t\tsans\tidentifiant\n")
        assertEquals(1, b.songs.size)
        assertEquals(a.artists, b.artists)
        assertEquals("A B", b.songs[0].artist)
    }

    @Test
    fun aRadioKeepsWhatWasAsked() {
        val a = Avoid()
        a.setSong(song("2", "Y"), true)
        a.setArtist("X", null, true)
        val fromOther = listOf(song("1", "Y"), song("2", "Y"), song("3", "X"), song("4", "Z"))
        assertEquals("14", a.trim(fromOther).joinToString("") { it.videoId })
        // Started from an avoided artist: that artist is what was asked for.
        val fromAvoided = listOf(song("1", "X"), song("2", "Y"), song("3", "X"), song("4", "Z"))
        assertEquals("134", a.trim(fromAvoided).joinToString("") { it.videoId })
    }

    @Test
    fun aRatingMovesItsSongInAndOut() {
        val a = Avoid().apply { setSong(song("old"), true) }
        val changes = a.changesFrom(
            mapOf("new" to LikeStatus.DISLIKE, "old" to LikeStatus.INDIFFERENT, "other" to LikeStatus.LIKE),
        )
        assertEquals(mapOf("new" to true, "old" to false), changes)
    }

    @Test
    fun aRatingAlreadyFollowedChangesNothing() {
        val a = Avoid().apply { setSong(song("old"), true) }
        assertEquals(emptyMap(), a.changesFrom(mapOf("old" to LikeStatus.DISLIKE)))
    }

    /** Changing account empties the ratings in memory. The list on this device is not theirs to empty. */
    @Test
    fun forgottenRatingsLeaveTheListAlone() {
        val a = Avoid().apply { setSong(song("old"), true) }
        assertEquals(emptyMap(), a.changesFrom(emptyMap()))
    }

    @Test
    fun homeLosesTheCardsOfWhatIsAvoided() {
        fun card(title: String, by: String, videoId: String? = null, browseId: String? = null) =
            ShelfItem(title, by, thumbnailUrl = null, videoId = videoId, browseId = browseId)
        val kept = card("Phare", "Song • Sacha", videoId = "p")
        val shelves = listOf(
            HomeShelf("Mélange", listOf(
                card("Rengaine", "Zoé", videoId = "r"),
                kept,
                card("Titre de Drake", "Song • Drake", videoId = "d"),
                card("Album de Drake", "Album • Drake • 2020", browseId = "MPRE1"),
                card("Drake", "Artist", browseId = "UC1"),
            )),
            HomeShelf("Drake seulement", listOf(card("Un autre", "Drake", videoId = "a"))),
        )
        val avoided = Avoided(listOf(song("r")), listOf(AvoidedArtist("Drake", "UC1")))
        assertEquals(listOf(HomeShelf("Mélange", listOf(kept))), shelves.without(avoided))
        assertEquals(shelves, shelves.without(Avoided()))
    }

    @Test
    fun aSongNamesTheOneArtistToAvoid() {
        assertEquals(ArtistRef("A", "UCa"), song("x", "A & B").copy(artists = listOf(ArtistRef("A", "UCa"), ArtistRef("B"))).leadArtist())
        assertEquals(ArtistRef("A", "UC1"), song("x", "A, B & C").copy(artistId = "UC1").leadArtist())
        assertEquals(ArtistRef("Simon & Garfunkel"), song("x", "Simon & Garfunkel").leadArtist())
        assertEquals(null, song("x", " ").leadArtist())
    }

    @Test
    fun theListKnowsAnArtistByNameOrById() {
        val avoided = Avoided(artists = listOf(AvoidedArtist("Drake", "UC1")))
        assertTrue(ArtistRef("drake") in avoided)
        assertTrue(ArtistRef("Autre nom", "UC1") in avoided)
        assertFalse(ArtistRef("Autre", "UC2") in avoided)
        assertFalse(ArtistRef("Autre") in Avoided(artists = listOf(AvoidedArtist("X", null))))
    }
}
