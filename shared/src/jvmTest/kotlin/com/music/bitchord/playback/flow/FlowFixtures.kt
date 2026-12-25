package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.Song

internal const val DAY = 86_400L

/** A track with a real-looking id: the engine only accepts eleven characters. */
internal fun song(
    id: String,
    artist: String = "X",
    title: String = "Titre $id",
    duration: String? = "3:20",
) = Song(videoId = id, title = title, artist = artist, thumbnailUrl = null, durationText = duration)

/** Eleven characters: [tag] followed by the number. */
internal fun idOf(tag: Char, i: Int): String = tag + i.toString().padStart(10, '0')

internal fun numberOf(song: Song): Int = song.videoId.drop(1).toInt()

internal fun songs(tag: Char, count: Int, artists: Int): List<Song> = (0 until count).map { i ->
    song(idOf(tag, i), artist = "$tag artiste ${i % artists}", title = "$tag $i")
}
