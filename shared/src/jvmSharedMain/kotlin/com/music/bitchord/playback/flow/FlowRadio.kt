package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.Song

/**
 * A radio as My Flow reads it: its songs, and the [moodBit]s of the song it was
 * started from, null when the answer didn't say.
 */
data class FlowRadio(val songs: List<Song>, val moods: Int?)
