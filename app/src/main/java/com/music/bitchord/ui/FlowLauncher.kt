package com.music.bitchord.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.media3.session.MediaController
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.UiState
import com.music.bitchord.data.model.withoutVideos
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.playback.PlayerDeepLink
import com.music.bitchord.playback.PlayerState
import com.music.bitchord.playback.beginRadioQueue
import com.music.bitchord.playback.commitRadioQueue
import com.music.bitchord.playback.flow.FlowController
import com.music.bitchord.playback.flow.FlowMood
import com.music.bitchord.playback.flow.isFlow
import com.music.bitchord.playback.flow.without
import com.music.bitchord.playback.playSongs
import com.music.bitchord.sharedui.resources.Res
import com.music.bitchord.sharedui.resources.flow_title
import com.music.bitchord.ui.screens.FlowCardState
import com.music.bitchord.ui.screens.flowStage
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * My Flow's card on Home, tied to the player.
 *
 * Starting it follows a Top Picks station: the songs are looked for before the
 * player is touched, so what is playing goes on until they are there, then the
 * whole queue is replaced.
 */
@Composable
fun rememberFlowCard(
    player: PlayerState,
    controller: MediaController?,
    signedIn: Boolean,
    /** Registers a wish to play something. The answer tells whether it is still the latest one. */
    newRequest: () -> (() -> Boolean),
    /** Says so, and returns true, when the party's host has the controls. */
    refusedByHost: () -> Boolean,
    onPlayPause: () -> Unit,
    onSignIn: () -> Unit,
    /** The queue is about to be replaced. */
    onReplacingQueue: () -> Unit,
): FlowCardState {
    val scope = rememberCoroutineScope()
    val label = stringResource(Res.string.flow_title)
    val latestController by rememberUpdatedState(controller)
    // The launch under way, if any: a second one takes over from the first.
    var starting by remember { mutableStateOf<Any?>(null) }
    var nothingFound by remember { mutableStateOf(false) }
    // The card was tapped, not only its play button: the list opens as soon as there is one.
    var listWanted by remember { mutableStateOf(false) }
    val queued = remember(player.queue) { player.queue.isFlow() }
    val playing = player.isPlaying

    fun start(openList: Boolean = false) {
        listWanted = openList
        if (latestController == null || refusedByHost()) return
        val stillWanted = newRequest()
        val launch = Any()
        starting = launch
        nothingFound = false
        scope.launch {
            try {
                val songs = FlowController.start(label)
                val target = latestController
                if (!stillWanted() || target == null) {
                    FlowController.giveBack(songs)
                } else if (songs.isEmpty()) {
                    nothingFound = true
                } else {
                    onReplacingQueue()
                    target.beginRadioQueue()
                    target.playSongs(songs, 0)
                    target.commitRadioQueue()
                    if (listWanted) PlayerDeepLink.requestQueue()
                }
            } finally {
                if (starting === launch) starting = null
            }
        }
    }

    return FlowCardState(
        stage = flowStage(signedIn, queued, playing, starting != null, nothingFound),
        song = player.song,
        onToggle = { if (queued) onPlayPause() else start() },
        onOpen = {
            when {
                starting != null -> listWanted = true
                queued -> PlayerDeepLink.requestQueue()
                else -> start(openList = true)
            }
        },
        onMood = { mood: FlowMood ->
            AppSettings.setFlowMood(mood.key)
            // In a flow, the service draws the rest of the queue again by itself.
            if (!queued) start() else if (!playing) onPlayPause()
        },
        onSignIn = onSignIn,
    )
}

/** Home's feed as the listener wants to see it: without what they hid, nor what they said they don't want suggested. */
@Composable
fun rememberVisibleHome(
    feed: UiState<List<HomeShelf>>,
    hideVideos: Boolean,
    hideRecents: Boolean = false,
): UiState<List<HomeShelf>> {
    val avoided by FlowController.avoided.collectAsState()
    return remember(feed, hideVideos, hideRecents, avoided) {
        if (feed !is UiState.Success) return@remember feed
        var shelves = feed.data
        if (hideRecents) shelves = shelves.filterNot { it.title == YtMusicRepository.RECENT_TITLE }
        if (hideVideos) shelves = shelves.withoutVideos()
        UiState.Success(shelves.without(avoided))
    }
}
