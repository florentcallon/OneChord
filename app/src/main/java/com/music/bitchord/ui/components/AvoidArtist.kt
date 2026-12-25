package com.music.bitchord.ui.components

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.flow.FlowController
import com.music.bitchord.playback.flow.leadArtist

/** The song menu's "Don't suggest this artist", or the way back once [avoided]. */
class AvoidArtistAction(val artist: String, val avoided: Boolean, val toggle: () -> Unit)

/**
 * That row for [song], or null where there is nobody to avoid: a device file
 * is never suggested, and some songs name no artist.
 */
@Composable
fun rememberAvoidArtist(
    song: Song,
    /** Shows a message that can be undone, or null where it wouldn't be seen: a toast says it then. */
    showUndo: ((message: String, undo: () -> Unit) -> Unit)?,
    onDone: () -> Unit,
): AvoidArtistAction? {
    val context = LocalContext.current
    val avoided by FlowController.avoided.collectAsStateWithLifecycle()
    val artist = song.takeIf { it.localUri == null && !it.isPodcast }?.leadArtist() ?: return null
    val out = artist in avoided
    return AvoidArtistAction(artist.name, out) {
        FlowController.setArtistAvoided(artist.name, artist.browseId, !out)
        val message = context.getString(if (out) R.string.artist_suggested_again else R.string.artist_avoided, artist.name)
        if (showUndo != null) {
            showUndo(message) { FlowController.setArtistAvoided(artist.name, artist.browseId, out) }
        } else {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
        onDone()
    }
}
