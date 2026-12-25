package com.music.bitchord.playback.flow

import com.music.bitchord.data.YtMusicRepository.SongPage
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlowGathererTest {

    /** A library whose pages are named `id`, `id/1`, `id/2`… and hold one song each. */
    private class Library(
        private val pages: Map<String, Int>,
        private val lists: List<String>? = pages.keys.toList(),
        private val torn: String? = null,
    ) : FlowCatalogue {
        val read = ArrayList<String>()

        private fun page(id: String, n: Int): Result<SongPage> {
            val name = if (n == 0) id else "$id/$n"
            read += name
            val count = pages[id]?.takeIf { name != torn } ?: return Result.failure(IOException("illisible"))
            return Result.success(SongPage(listOf(song(name)), "$id/${n + 1}".takeIf { n + 1 < count }))
        }

        override suspend fun open(browseId: String) = page(browseId, 0)
        override suspend fun more(token: String) = page(token.substringBefore('/'), token.substringAfter('/').toInt())
        override suspend fun playlists() = lists?.let { Result.success(it) } ?: Result.failure(IOException())
    }

    private val learned = ArrayList<String>()
    private val liked = ArrayList<String>()

    private fun gather(library: Library, likedOnly: Boolean = false, wanted: () -> Boolean = { true }): Boolean = runBlocking {
        FlowGatherer(library).gather(likedOnly) { songs: List<Song>, areLiked: Boolean ->
            songs.mapTo(if (areLiked) liked else learned) { it.videoId }
            wanted()
        }
    }

    @Test
    fun likedSongsComeFirstThenPlaylists() {
        val library = Library(mapOf("VLLM" to 2, "VLSE" to 1, "VLa" to 1))
        assertTrue(gather(library))
        assertEquals(listOf("VLLM", "VLLM/1", "VLa"), library.read)
        assertEquals(listOf("VLLM", "VLLM/1"), liked)
        assertEquals(listOf("VLa"), learned)
    }

    @Test
    fun hugeLibrariesAreReadInPart() {
        val lists = (1..30).associate { "VL$it" to 9 }
        val library = Library(mapOf("VLLM" to 99) + lists)
        gather(library)
        assertEquals(30, liked.size)
        assertEquals(20 * 5, learned.size)
    }

    @Test
    fun anUnreadablePlaylistDoesNotStopTheOthers() {
        assertTrue(gather(Library(mapOf("VLLM" to 1, "VLb" to 1), lists = listOf("VLabîmée", "VLb"))))
        assertEquals(listOf("VLb"), learned)
    }

    /** What was not read must not be kept for twelve hours as if it were the whole library. */
    @Test
    fun aDeadNetworkIsNotACompleteReading() {
        val offline = Library(emptyMap(), lists = null)
        assertFalse(gather(offline))
        assertEquals(listOf("VLLM"), offline.read)
    }

    /** The connection dropped among the liked songs: the playlists still help tonight. */
    @Test
    fun likedSongsCutShortStillLeaveThePlaylists() {
        assertFalse(gather(Library(mapOf("VLLM" to 3, "VLa" to 1), torn = "VLLM/1")))
        assertEquals(listOf("VLLM"), liked)
        assertEquals(listOf("VLa"), learned)
    }

    @Test
    fun aMissingPlaylistListIsNotACompleteReading() {
        assertFalse(gather(Library(mapOf("VLLM" to 1), lists = null)))
        assertEquals(listOf("VLLM"), liked)
    }

    @Test
    fun aFreshCopyOnlyNeedsTheLastLikedSongs() {
        val library = Library(mapOf("VLLM" to 9, "VLa" to 1))
        assertTrue(gather(library, likedOnly = true))
        assertEquals(listOf("VLLM"), library.read)
    }

    /** Another account signed in halfway: nothing more is read for the old one. */
    @Test
    fun readingStopsWhenItIsNoLongerWanted() {
        val library = Library(mapOf("VLLM" to 9, "VLa" to 1))
        assertFalse(gather(library) { liked.size < 2 })
        assertEquals(listOf("VLLM", "VLLM/1"), library.read)
    }
}
