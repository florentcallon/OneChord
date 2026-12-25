package com.music.bitchord.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.flow.Avoided
import com.music.bitchord.playback.flow.FlowController
import com.music.bitchord.ui.icons.SfIcons

/** Settings → the songs and artists the listener doesn't want suggested, each with the way back. */
@Composable
fun AvoidedScreen(onSuggestSongAgain: (Song) -> Unit, contentPadding: PaddingValues) {
    val avoided by FlowController.avoided.collectAsStateWithLifecycle()
    AvoidedList(
        avoided = avoided,
        onSongBack = onSuggestSongAgain,
        onArtistBack = { name, id -> FlowController.setArtistAvoided(name, id, false) },
        contentPadding = contentPadding,
    )
}

@Composable
internal fun AvoidedList(
    avoided: Avoided,
    onSongBack: (Song) -> Unit,
    onArtistBack: (name: String, id: String?) -> Unit,
    contentPadding: PaddingValues,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding),
    ) {
        SettingsPageTitle(stringResource(R.string.avoided_title))
        val nothing = avoided.artists.isEmpty() && avoided.songs.isEmpty()
        Text(
            text = stringResource(if (nothing) R.string.avoided_empty else R.string.avoided_about),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        // The last ones added first: they are the likeliest mistakes.
        if (avoided.artists.isNotEmpty()) {
            SettingsGroup(
                header = stringResource(R.string.artists),
                footer = stringResource(R.string.avoided_footer),
            ) {
                avoided.artists.asReversed().forEachIndexed { index, artist ->
                    if (index > 0) RowDivider()
                    AvoidedRow(SfIcons.Artist, artist.name, null) { onArtistBack(artist.name, artist.id) }
                }
            }
        }
        if (avoided.songs.isNotEmpty()) {
            SettingsGroup(header = stringResource(R.string.songs)) {
                avoided.songs.asReversed().forEachIndexed { index, song ->
                    if (index > 0) RowDivider()
                    // Its title is still being looked up, or couldn't be.
                    AvoidedRow(SfIcons.MusicNote, song.title.ifBlank { song.videoId }, song.artist.ifBlank { null }) {
                        onSongBack(song)
                    }
                }
            }
        }
    }
}

@Composable
private fun AvoidedRow(icon: ImageVector, name: String, artist: String?, onPutBack: () -> Unit) {
    val putBack = stringResource(R.string.avoided_put_back)
    SettingsRow(
        icon = icon,
        title = name,
        subtitle = artist,
        trailing = {
            TextButton(onClick = onPutBack, modifier = Modifier.semantics { contentDescription = "$putBack, $name" }) {
                Text(
                    text = putBack,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.W600),
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        },
    )
}
