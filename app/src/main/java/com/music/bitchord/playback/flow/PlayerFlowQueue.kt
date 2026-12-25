package com.music.bitchord.playback.flow

import androidx.media3.common.Player
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.durationMillis
import com.music.bitchord.playback.toMediaItem
import com.music.bitchord.playback.toSong

/**
 * The queue of whichever [player] the session is on, which changes with every
 * crossfade. [isPlaying] answers for the speaker in use, on this phone or not.
 */
internal class PlayerFlowQueue(
    private val player: () -> Player?,
    private val isPlaying: (Player) -> Boolean,
    private val isOffLimits: (Player) -> Boolean,
    private val isBlending: () -> Boolean,
) : FlowQueue {
    override val size get() = player()?.mediaItemCount ?: 0
    override val current get() = player()?.currentMediaItemIndex ?: 0
    override fun songAt(index: Int): Song = checkNotNull(player()).getMediaItemAt(index).toSong()

    override val playing get() = player()?.let(isPlaying) == true
    override val ranOut get() = player()?.playbackState == Player.STATE_ENDED
    override val repeatsAll get() = player()?.repeatMode == Player.REPEAT_MODE_ALL
    override val offLimits get() = player()?.let(isOffLimits) ?: true
    override val blending get() = isBlending()

    override fun add(songs: List<Song>) {
        player()?.addMediaItems(songs.map { it.toMediaItem() })
    }

    override fun remove(from: Int, to: Int) {
        player()?.removeMediaItems(from, to)
    }

    override fun playNext() {
        player()?.seekToNextMediaItem()
    }
}

/** Reads what the listener did from the player's jump from one song to another. */
internal fun FlowPlayback.onDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
    // Same row: a seek within the song, or the song on repeat.
    if (old.mediaItemIndex == new.mediaItemIndex) return
    val leaving = when (reason) {
        Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> Leaving.FINISHED
        Player.DISCONTINUITY_REASON_SEEK ->
            if (new.mediaItemIndex == old.mediaItemIndex + 1) Leaving.NEXT else Leaving.OTHER
        else -> return
    }
    val song = old.mediaItem?.toSong() ?: return
    onLeft(song, leaving, old.positionMs, song.durationMillis())
}
