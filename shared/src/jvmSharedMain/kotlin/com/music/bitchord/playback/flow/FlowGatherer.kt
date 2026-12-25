package com.music.bitchord.playback.flow

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.YtMusicRepository.SongPage
import com.music.bitchord.data.model.Song

/** The listener's library, as far as My Flow reads it. */
interface FlowCatalogue {
    suspend fun open(browseId: String): Result<SongPage>
    suspend fun more(token: String): Result<SongPage>

    /** The browse ids of the playlists in the library. */
    suspend fun playlists(): Result<List<String>>
}

/** The signed-in account's own library on YouTube Music. */
object YouTubeCatalogue : FlowCatalogue {
    override suspend fun open(browseId: String) = YtMusicRepository.browseSongs(browseId)
    override suspend fun more(token: String) = YtMusicRepository.moreSongs(token)
    override suspend fun playlists() = YtMusicRepository.libraryPlaylists().map { all -> all.mapNotNull { it.browseId } }
}

/** Reads the songs the listener knows: the liked ones, then those in their playlists. */
class FlowGatherer(private val catalogue: FlowCatalogue) {

    /**
     * Hands every page to [learn] as it arrives, with whether its songs are
     * liked ones. [learn] answers false to stop there. With [likedOnly], only
     * the latest liked songs are read.
     *
     * True when the library was read to the end, so that the result can be
     * kept. A single unreadable playlist doesn't spoil it.
     */
    suspend fun gather(likedOnly: Boolean, learn: (songs: List<Song>, liked: Boolean) -> Boolean): Boolean {
        val liked = read(LIKED, if (likedOnly) 1 else LIKED_PAGES) { learn(it, true) }
        if (likedOnly || liked == Reading.UNREADABLE || liked == Reading.STOPPED) return liked == Reading.DONE
        val playlists = catalogue.playlists().getOrElse { return false }
        for (id in playlists.filter { it !in NOT_PLAYLISTS }.take(PLAYLISTS)) {
            if (read(id, PLAYLIST_PAGES) { learn(it, false) } == Reading.STOPPED) return false
        }
        return liked == Reading.DONE
    }

    private enum class Reading { DONE, CUT_SHORT, UNREADABLE, STOPPED }

    private suspend fun read(browseId: String, pages: Int, learn: (List<Song>) -> Boolean): Reading {
        var page = catalogue.open(browseId).getOrElse { return Reading.UNREADABLE }
        for (n in 1..pages) {
            if (!learn(page.songs)) return Reading.STOPPED
            val token = page.continuation?.takeIf { n < pages } ?: break
            page = catalogue.more(token).getOrElse { return Reading.CUT_SHORT }
        }
        return Reading.DONE
    }

    private companion object {
        const val LIKED = YtMusicRepository.LIKED_MUSIC

        /** Liked songs are read on their own, and `SE` is podcast episodes kept for later. */
        val NOT_PLAYLISTS = setOf(LIKED, "LM", "VLSE", "SE")
        const val LIKED_PAGES = 30
        const val PLAYLISTS = 20
        const val PLAYLIST_PAGES = 5
    }
}
