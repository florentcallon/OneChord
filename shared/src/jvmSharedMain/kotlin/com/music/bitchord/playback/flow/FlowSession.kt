package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.Song
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Fills [engine]'s reserves from YouTube Music's radios, then draws from them.
 *
 * [radio] is asked for a song's radio, plain or kept to one mood (its code).
 * One draw asks a bounded number of radios once each, so a dead network costs
 * a few failed requests and the known songs play on.
 */
class FlowSession(
    private val engine: FlowEngine,
    private val taste: Taste,
    private val radio: suspend (videoId: String, mood: Char?) -> Result<FlowRadio>,
) {
    private class Request(val song: Song, val mood: Char?, val discovers: Boolean)

    /** The next [count] songs, fewer if there is nothing more to serve. */
    suspend fun draw(count: Int, share: Float, mood: FlowMood, atSeconds: Long): List<Song> {
        engine.setMood(mood)
        // Several starting points at once keep the discoveries varied.
        val missing = if (share <= 0f) 0 else (FRESH_WANTED - engine.freshCount).coerceAtLeast(0)
        val seeds = List((missing + FRESH_PER_RADIO - 1) / FRESH_PER_RADIO) { engine.seed(taste) }
            .filterNotNull()
            .distinctBy { it.videoId }
            .mapIndexed { i, song -> Request(song, mood.codes.getOrNull(i % mood.codes.size.coerceAtLeast(1)), true) }
        val unsure = engine.unsure(taste, moodsToAsk(count, share, mood)).map { Request(it, null, false) }

        val permits = Semaphore(REQUESTS_AT_ONCE)
        coroutineScope {
            (seeds + unsure)
                .map { request -> async { request to permits.withPermit { radio(request.song.videoId, request.mood) } } }
                .awaitAll()
        }.forEach { (request, answer) -> answer.getOrNull()?.let { take(request, it) } }

        return generateSequence { engine.pick(share, taste, atSeconds) }.take(count).toList()
    }

    /** How many known songs to ask the moods of, before the mood can be served from them. */
    private fun moodsToAsk(count: Int, share: Float, mood: FlowMood): Int {
        if (mood == FlowMood.ALL || share >= 1f) return 0
        val ready = engine.inMood(taste)
        return when {
            ready < count * 3 -> 12
            ready < 80 -> 4
            else -> 1
        }
    }

    private fun take(request: Request, answer: FlowRadio) {
        if (answer.songs.isEmpty()) return
        var songs = answer.songs
        if (request.mood == null) {
            answer.moods?.let { taste.setMoods(request.song.videoId, it) }
        } else {
            // This radio keeps to a mood but opens on its seed whatever that
            // sounds like, sometimes under the id of its other version.
            songs = songs.drop(1).filter { it.videoId != request.song.videoId }
            engine.knownAmong(songs).forEach { taste.addMood(it, moodBit(request.mood)) }
        }
        if (request.discovers) engine.discover(request.song, songs.filterNot(taste.avoid::rejects))
    }

    private companion object {
        const val FRESH_WANTED = 42
        const val FRESH_PER_RADIO = 14
        const val REQUESTS_AT_ONCE = 4
    }
}
