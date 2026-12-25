package com.music.bitchord.playback.flow

import com.music.bitchord.data.YtMusicRepository.SongPage
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FlowStationTest {

    /** Liked songs only, and no playlists. */
    private class Library(var liked: List<Song>?) : FlowCatalogue {
        var opened = 0
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun open(browseId: String): Result<SongPage> {
            opened++
            gate?.await()
            return liked?.let { Result.success(SongPage(it, null)) } ?: Result.failure(IOException())
        }

        override suspend fun more(token: String) = error("une seule page")
        override suspend fun playlists() = if (liked == null) Result.failure(IOException()) else Result.success(emptyList<String>())
    }

    private val dir: File = Files.createTempDirectory("flux").toFile()
    private val scopes = ArrayList<CoroutineScope>()
    private var now = 1_000_000L

    /** A launch of the app on the same files. */
    private fun station(library: FlowCatalogue, listener: String? = "a:1", wait: Long = 8_000): FlowStation {
        val scope = CoroutineScope(Job() + Dispatchers.Default.limitedParallelism(1)).also { scopes += it }
        return FlowStation(
            dir, scope, library, { _, _ -> Result.failure(IOException()) }, { now }, Random(1),
            saveAfterMs = 0, startWithinMs = wait,
        ).also { it.onListener(listener) }
    }

    @AfterTest
    fun cleanUp() {
        scopes.forEach { it.cancel() }
        dir.deleteRecursively()
    }

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(10_000, block) }
    private suspend fun until(condition: () -> Boolean) { while (!condition()) delay(5) }
    private fun file(name: String) = File(dir, name)
    private fun text(name: String) = file(name).takeIf { it.exists() }?.readText().orEmpty()

    private suspend fun FlowStation.start() = start(0.4f, FlowMood.ALL)
    private suspend fun FlowStation.more() = more(0.4f, FlowMood.ALL)

    @Test
    fun startingServesSixSongsTheListenerKnows() = test {
        val library = Library(songs('k', 40, artists = 20))
        val served = station(library).start()
        assertEquals(6, served.map { it.videoId }.distinct().size)
        assertTrue(served.all { it in library.liked!! })
    }

    @Test
    fun startingDoesNotWaitForeverForTheLibrary() = test {
        val library = Library(songs('k', 40, artists = 20)).apply { gate = CompletableDeferred() }
        assertEquals(emptyList(), station(library, wait = 50).start())
    }

    /** The card says how many songs it starts from, before anything is asked for. */
    @Test
    fun theNextLaunchRemembersHowManySongsAreKnown() = test {
        val first = station(Library(songs('k', 40, artists = 20)))
        first.start()
        assertEquals(40, first.known.value)
        until { file("flux-connus.txt").exists() }
        now += 48 * 3600
        val library = Library(songs('k', 40, artists = 20))
        val station = station(library)
        station.known.first { it == 40 }
        assertEquals(0, library.opened)
        // That number alone must not pass for songs that are ready to play.
        assertEquals(6, station.start().size)

        val other = station(Library(null), listener = "b:1")
        delay(30)
        assertEquals(0, other.known.value)
    }

    @Test
    fun aSongCanBeLetBackIn() = test {
        val station = station(Library(null))
        val id = idOf('d', 1)
        station.onRatings(mapOf(id to LikeStatus.DISLIKE)) { null }
        station.avoided.first { it.songs.isNotEmpty() }
        station.letSongBack(id)
        station.avoided.first { it.songs.isEmpty() }
        until { file("je-n-aime-pas.txt").exists() && id !in text("je-n-aime-pas.txt") }
    }

    @Test
    fun theLibraryIsReadOnce() = test {
        val library = Library(songs('k', 40, artists = 20))
        val station = station(library)
        station.start()
        station.more()
        station.start()
        assertEquals(1, library.opened)
    }

    /** Nothing at all is read before the listener asks for the flow. */
    @Test
    fun launchingTheAppAsksForNothing() = test {
        val library = Library(songs('k', 40, artists = 20))
        station(library).avoid()
        delay(30)
        assertEquals(0, library.opened)
    }

    @Test
    fun theNextLaunchStartsFromTheKeptSongs() = test {
        station(Library(songs('k', 40, artists = 20))).start()
        until { file("flux-connus.txt").exists() }
        now += 3600
        val served = station(Library(null)).start()
        assertEquals(6, served.size)
    }

    @Test
    fun keptSongsNeverServeAnotherAccount() = test {
        station(Library(songs('k', 40, artists = 20))).start()
        until { file("flux-connus.txt").exists() }
        assertEquals(emptyList(), station(Library(null), listener = "b:1").start())
    }

    @Test
    fun switchingAccountForgetsTheOldLibrary() = test {
        val library = Library(songs('k', 40, artists = 20))
        val station = station(library)
        station.start()
        library.liked = songs('n', 40, artists = 20)
        station.onListener("b:1")
        assertTrue(station.start().all { it.videoId.startsWith("n") })
    }

    /** The old account's songs were still arriving when the other one signed in. */
    @Test
    fun aReadingUnderWayStopsWithItsAccount() = test {
        val gate = CompletableDeferred<Unit>()
        val library = Library(songs('k', 40, artists = 20)).apply { this.gate = gate }
        val station = station(library)
        val old = async { station.start() }
        until { library.opened == 1 }
        station.onListener("b:1")
        gate.complete(Unit)
        assertEquals(emptyList(), old.await())
        assertEquals(0, station.known.value)
        assertFalse(file("flux-connus.txt").exists())
    }

    @Test
    fun signingOutErasesTheKeptSongsAndKeepsTheTastes() = test {
        val station = station(Library(songs('k', 40, artists = 20)))
        station.start()
        station.note(song(idOf('k', 1)), liked = true)
        until { file("flux-connus.txt").exists() && file("ecoutes.txt").exists() }
        station.onListener(null)
        until { !file("flux-connus.txt").exists() }
        assertTrue(text("ecoutes.txt").startsWith(idOf('k', 1)))
    }

    /** Without an account, what is often played here is all there is to go by. */
    @Test
    fun withoutAnAccountTheFavouritesPlay() = test {
        val library = Library(songs('k', 40, artists = 20))
        val station = station(library, listener = null)
        repeat(2) { station.note(song(idOf('f', 1)), liked = true) }
        assertEquals(setOf(idOf('f', 1)), station.start().mapTo(HashSet()) { it.videoId })
        assertEquals(0, library.opened)
        assertFalse(file("flux-connus.txt").exists())
    }

    /** Offline, each top-up would otherwise read the library all over again. */
    @Test
    fun aFailedReadingIsNotRepeatedAtEveryTopUp() = test {
        val library = Library(null)
        val station = station(library)
        station.start()
        repeat(5) { station.more() }
        assertEquals(1, library.opened)
        now += 3600
        station.more()
        until { library.opened == 2 }
    }

    /** The app was killed during a flow: the queue is back, the library is not. */
    @Test
    fun aRestoredFlowReadsTheLibraryAgain() = test {
        assertEquals(6, station(Library(songs('k', 40, artists = 20))).more().size)
    }

    @Test
    fun ratingsFillTheAvoidListWithReadableTitles() = test {
        val station = station(Library(null))
        val id = idOf('d', 1)
        station.onRatings(mapOf(id to LikeStatus.DISLIKE)) { song(it, title = "Rengaine") }
        val avoided = station.avoided.first { list -> list.songs.any { it.title.isNotEmpty() } }
        assertEquals("Rengaine", avoided.songs.single().title)
        until { "Rengaine" in text("je-n-aime-pas.txt") }

        val relaunched = station(Library(null))
        assertTrue(relaunched.avoid().hasSong(id))
        relaunched.onRatings(emptyMap()) { null }
        relaunched.onRatings(mapOf(id to LikeStatus.INDIFFERENT)) { null }
        relaunched.avoided.first { it.songs.isEmpty() }
    }

    /** YouTube refused the rating while its title was being looked up. */
    @Test
    fun aRatingTakenBackIsNotPutBackByItsTitle() = test {
        val station = station(Library(null))
        val id = idOf('d', 1)
        val title = CompletableDeferred<Song>()
        station.onRatings(mapOf(id to LikeStatus.DISLIKE)) { title.await() }
        station.avoided.first { it.songs.isNotEmpty() }
        station.onRatings(mapOf(id to LikeStatus.INDIFFERENT)) { null }
        station.avoided.first { it.songs.isEmpty() }
        title.complete(song(id))
        delay(30)
        assertFalse(station.avoid().hasSong(id))
    }

    @Test
    fun anAvoidedArtistIsKeptAcrossLaunches() = test {
        val station = station(Library(null))
        station.setArtistAvoided("Zed", "UCzed", true)
        until { "Zed" in text("je-n-aime-pas.txt") }
        assertNotNull(station(Library(null)).avoid().artists.singleOrNull { it.name == "Zed" })
    }

    /** Nothing half-written is ever left where the next launch would read it. */
    @Test
    fun filesAreSwappedInWhole() = test {
        val station = station(Library(null))
        station.note(song(idOf('k', 1)), liked = false)
        until { file("ecoutes.txt").exists() }
        assertEquals(listOf("ecoutes.txt"), dir.list()!!.filter { it != "ambiances.txt" })
    }
}
