package com.music.bitchord.playback.flow

import android.content.Context
import com.music.bitchord.data.LikeState
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * The app's one [FlowStation], tied to its settings, its ratings and whoever
 * is signed in. The screens and the playback service share it.
 */
object FlowController : FlowSource {

    /** One thread at a time, off the main one: see [FlowStation]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private lateinit var station: FlowStation

    val known: StateFlow<Int> get() = station.known
    val avoided: StateFlow<Avoided> get() = station.avoided

    private val share get() = AppSettings.flowShare.value
    private val mood get() = FlowMood.of(AppSettings.flowMood.value)

    /** [listener] is who is signed in, or null. Asks YouTube Music for nothing. */
    fun init(context: Context, listener: String?) {
        station = FlowStation(
            dir = File(context.filesDir, "flux"),
            scope = scope,
            catalogue = YouTubeCatalogue,
            radio = YtMusicRepository::flowRadio,
            nowSeconds = { System.currentTimeMillis() / 1000 },
        )
        station.onListener(listener)
        scope.launch {
            LikeState.overrides.collect { ratings ->
                station.onRatings(ratings) { YtMusicRepository.trackLinks(it).getOrNull() }
            }
        }
    }

    fun onListener(listener: String?) = station.onListener(listener)

    /** What to leave out of suggestions, or an empty list where there is no flow (unit tests). */
    suspend fun avoid(): Avoid = if (::station.isInitialized) station.avoid() else Avoid()

    fun setArtistAvoided(name: String, id: String?, on: Boolean) = station.setArtistAvoided(name, id, on)

    fun letSongBack(videoId: String) = station.letSongBack(videoId)

    /** The first songs of a flow, to be queued under [label]. Empty if there is nothing to play. */
    suspend fun start(label: String): List<Song> = station.start(share, mood).map { it.asFlow(label) }

    override suspend fun more(): List<Song> = station.more(share, mood)
    override fun giveBack(songs: List<Song>) = station.giveBack(songs)
    override fun note(song: Song, liked: Boolean) = station.note(song, liked)
}
