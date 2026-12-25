package com.music.bitchord.playback.flow

import com.music.bitchord.data.innertube.InnertubeParser
import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song

data class AvoidedArtist(val name: String, val id: String?)

/** The artist "Don't suggest this artist" is about: the first one credited. Null if the song names nobody. */
fun Song.leadArtist(): ArtistRef? =
    artists.firstOrNull { it.name.isNotBlank() }
        ?: artist.substringBefore(',').trim().ifEmpty { null }?.let { ArtistRef(it, artistId) }

/** These shelves without the songs, releases and artists [avoided], nor any shelf that leaves empty. */
fun List<HomeShelf>.without(avoided: Avoided): List<HomeShelf> {
    if (avoided.songs.isEmpty() && avoided.artists.isEmpty()) return this
    val avoid = Avoid(avoided)
    return map { it.copy(items = it.items.filterNot(avoid::rejects)) }.filter { it.items.isNotEmpty() }
}

/**
 * The songs and artists the listener does not want suggested. My Flow, the
 * automatic radios and Home leave them out; what the listener starts
 * themselves always plays.
 *
 * YouTube Music knows about disliked songs but has nothing for artists, so the
 * list is kept on this device.
 */
class Avoid(list: Avoided = Avoided()) {

    /** Swapped whole on every change, so a reader on another thread never sees half of one. */
    private class Index(val songs: List<Song>, val artists: List<AvoidedArtist>) {
        val songIds: Set<String> = songs.mapTo(HashSet()) { it.videoId }
        val artistIds: Set<String> = artists.mapNotNullTo(HashSet()) { it.id }
        val artistNames: Set<String> = artists.mapTo(HashSet()) { key(it.name) }
    }

    @Volatile private var index = Index(list.songs, list.artists)

    val songs: List<Song> get() = index.songs
    val artists: List<AvoidedArtist> get() = index.artists

    @Synchronized
    fun setSong(song: Song, on: Boolean) {
        val others = songs.filter { it.videoId != song.videoId }
        val added = if (on && song.videoId.isNotEmpty()) listOf(song.catalogueOnly()) else emptyList()
        index = Index(others + added, artists)
    }

    @Synchronized
    fun setArtist(name: String, id: String?, on: Boolean) {
        val others = artists.filterNot { key(it.name) == key(name) || (id != null && it.id == id) }
        val added = if (on && name.isNotBlank()) listOf(AvoidedArtist(name.trim(), id)) else emptyList()
        index = Index(songs, others + added)
    }

    fun hasSong(id: String): Boolean = id in index.songIds

    /** Whether any artist credited on [song] is avoided. */
    private fun hasArtist(song: Song): Boolean {
        val now = index
        if (now.artists.isEmpty()) return false
        return (song.artistId != null && song.artistId in now.artistIds) ||
            song.artists.any { it.browseId in now.artistIds || key(it.name) in now.artistNames } ||
            credits(song.artist).any { key(it) in now.artistNames }
    }

    /** True for a song that should not be suggested. */
    fun rejects(song: Song): Boolean = hasSong(song.videoId) || hasArtist(song)

    /** True for a card of such a song, of a release by such an artist, or of the artist. */
    fun rejects(card: ShelfItem): Boolean {
        val artistId = card.browseId?.takeIf { it.startsWith("UC") || it.startsWith("MPLAUC") }
        val by = if (artistId != null) card.title else InnertubeParser.artistFromSubtitle(card.subtitle)
        return rejects(Song(card.videoId.orEmpty(), card.title, by, thumbnailUrl = null, artistId = artistId?.removePrefix("MPLA")))
    }

    /**
     * A radio without what is avoided. One started from an avoided artist keeps
     * that artist: they are what was asked for.
     */
    fun trim(radio: List<Song>): List<Song> {
        val first = radio.firstOrNull() ?: return radio
        val asked = hasArtist(first)
        return radio.filter { it.videoId == first.videoId || if (asked) !hasSong(it.videoId) else !rejects(it) }
    }

    /**
     * What this session's [ratings] change here: a song's id, and whether it
     * is now avoided. Only a rating that is stated counts. Signing out or
     * switching account forgets them all, and that takes nothing off this list.
     */
    fun changesFrom(ratings: Map<String, LikeStatus>): Map<String, Boolean> {
        val avoided = index.songIds
        return ratings.mapValues { it.value == LikeStatus.DISLIKE }.filter { (id, on) -> on != (id in avoided) }
    }

    fun text(): String = buildString {
        for (s in songs) append("titre\t${s.videoId.oneCell()}\t${s.title.oneCell()}\t${s.artist.oneCell()}\n")
        for (a in artists) append("artiste\t${a.id.orEmpty().oneCell()}\t${a.name.oneCell()}\n")
    }

    companion object {
        private fun key(name: String) = name.trim().lowercase()

        /** "A, B & C" is A, B and C, then the whole credit, for the likes of Simon & Garfunkel. */
        private fun credits(artist: String): Sequence<String> =
            artist.splitToSequence(",", "&", " et ").map { it.trim() } + artist.trim()

        /** Damaged lines are skipped. */
        fun parse(text: String): Avoid = Avoid().apply {
            text.lineSequence().forEach { line ->
                val cells = line.split('\t')
                when {
                    cells.size == 4 && cells[0] == "titre" && cells[1].isNotEmpty() ->
                        setSong(Song(cells[1], cells[2], cells[3], thumbnailUrl = null), true)
                    cells.size == 3 && cells[0] == "artiste" && cells[2].isNotBlank() ->
                        setArtist(cells[2], cells[1].ifEmpty { null }, true)
                }
            }
        }
    }
}
