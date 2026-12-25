package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.QueueTier
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.QueueTimeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Marks the songs of My Flow in a queue. It survives a restart, unlike anything in memory. */
const val FLOW_SOURCE_ID = "bitchord:flow"

/** Whether the flow put this song in the queue, as opposed to a radio started from one of its songs. */
val Song.isFlow: Boolean get() = playbackSourceId == FLOW_SOURCE_ID && queueTier == QueueTier.CONTEXT

/**
 * Whether this queue is a flow. Told from its end rather than the current
 * song, which may have been added by hand in the middle of a flow.
 */
fun List<Song>.isFlow(): Boolean = isFlow(size, ::get)

private inline fun isFlow(size: Int, songAt: (Int) -> Song): Boolean =
    (size - 1 downTo 0).firstNotNullOfOrNull { i ->
        songAt(i).takeIf { it.queueTier != QueueTier.USER_QUEUE }
    }?.isFlow == true

/** A queue entry of My Flow, shown under [label]. */
fun Song.asFlow(label: String?): Song = with(QueueTimeline) {
    copy(
        playbackSource = label,
        playbackSourceType = PlaybackSourceType.HOME,
        playbackSourceId = FLOW_SOURCE_ID,
    ).asQueueEntry(QueueTier.CONTEXT)
}

/** How a song stopped being the current one. [NEXT] is a press on Next, or on the song just after. */
enum class Leaving { FINISHED, NEXT, OTHER }

/** True for a listen, false for a skip, null when it says nothing. */
fun listenVerdict(leaving: Leaving, positionMs: Long, durationMs: Long): Boolean? = when (leaving) {
    Leaving.FINISHED -> true
    Leaving.OTHER -> null
    Leaving.NEXT -> if (positionMs < HEARD_AT_LEAST_MS || durationMs <= 0) null else positionMs * 2 >= durationMs
}

private const val HEARD_AT_LEAST_MS = 1_500L

fun flowNeedsMore(upcoming: Int, isFlow: Boolean, repeatAll: Boolean, offLimits: Boolean): Boolean =
    isFlow && !repeatAll && !offLimits && upcoming <= REFILL_AT

private const val REFILL_AT = 4

/** The player's queue as My Flow sees it. Only used from the player's own thread. */
interface FlowQueue {
    val size: Int
    val current: Int
    fun songAt(index: Int): Song

    /** Playing, or meant to be. */
    val playing: Boolean

    /** The last song ended with nothing after it. */
    val ranOut: Boolean
    val repeatsAll: Boolean

    /** Somebody else decides what plays: a party, or an edit being undone. */
    val offLimits: Boolean

    /** One song is being faded into the next: the queue may only grow. */
    val blending: Boolean

    fun add(songs: List<Song>)
    fun remove(from: Int, to: Int)
    fun playNext()
}

/** Where the songs come from, and where listens are noted. */
interface FlowSource {
    suspend fun more(): List<Song>
    fun giveBack(songs: List<Song>)
    fun note(song: Song, liked: Boolean)
}

/**
 * Keeps a flow going in the player's [queue], and notes what is listened to or
 * skipped there, in the flow or not.
 *
 * Everything here runs on [scope], which must be the player's thread.
 */
class FlowPlayback(
    private val scope: CoroutineScope,
    private val queue: FlowQueue,
    private val source: FlowSource,
    private val blendCheckMs: Long = 100,
) {
    /** What to redo in the queue, the furthest-reaching last. */
    private enum class Redo { SHARE, SKIP, MOOD }

    /** The song whose end is already noted, although it is still the current one. */
    private class Noted(val videoId: String, val skipped: Boolean)

    private var work: Job? = null
    private var wanted: Redo? = null
    private var noted: Noted? = null
    private var avoided: Set<String>? = null

    /**
     * Adds songs if few are left. True when the queue is a flow, which AutoPlay
     * must then leave alone. Nothing is asked for while paused.
     */
    fun topUp(): Boolean {
        if (queue.offLimits || !isFlow()) return false
        if (queue.playing && needsMore()) start()
        return true
    }

    /**
     * Redraws the queue whenever the listener changes a setting, from any
     * screen. Both must start with their present value, which changes nothing.
     */
    fun follow(share: Flow<Float>, mood: Flow<String>) {
        scope.launch { share.drop(1).collect { onShareChanged() } }
        scope.launch { mood.drop(1).collect { onMoodChanged() } }
    }

    /** The share of discoveries changed: the next song stays, those after it are drawn again. */
    fun onShareChanged() = redo(Redo.SHARE)

    /** The mood changed: everything after the current song is drawn again. */
    fun onMoodChanged() = redo(Redo.MOOD)

    /** [song] has just stopped being the current one. */
    fun onLeft(song: Song, leaving: Leaving, positionMs: Long, durationMs: Long) {
        if (queue.offLimits || song.isPodcast) return
        val already = noted?.takeIf { it.videoId == song.videoId }
        noted = null
        val verdict = if (already == null) listenVerdict(leaving, positionMs, durationMs) else null
        verdict?.let { source.note(song, it) }
        if (queue.ranOut) noted = Noted(song.videoId, skipped = false)
        if (leaving == Leaving.NEXT && (verdict == false || already?.skipped == true)) redo(Redo.SKIP)
    }

    /**
     * What comes next will look like a press on Next and isn't one: the current
     * song won't play, or another was picked in the queue.
     */
    fun ignoreNextLeaving() {
        if (queue.current in 0 until queue.size) noted = Noted(queue.songAt(queue.current).videoId, skipped = false)
    }

    /**
     * The listener's avoid list, at first and on every change. Disliking the
     * current song is a skip, whether or not it is then left.
     */
    fun onAvoided(avoid: Avoid) {
        val before = avoided
        val now = avoid.songs.mapTo(HashSet()) { it.videoId }
        avoided = now
        if (before == null || queue.offLimits) return
        if (queue.current in 0 until queue.size) {
            val song = queue.songAt(queue.current)
            if (song.videoId in now && song.videoId !in before && !song.isPodcast) {
                source.note(song, false)
                noted = Noted(song.videoId, skipped = true)
            }
        }
        scope.launch {
            blendOver()
            if (queue.offLimits) return@launch
            removeAfter(queue.current) { (it.isFlow || it.fromAutoplay) && avoid.rejects(it) }
            topUp()
        }
    }

    private fun redo(what: Redo) {
        if (queue.offLimits || !isFlow() || (what == Redo.SKIP && queue.repeatsAll)) return
        wanted = maxOf(what, wanted ?: what)
        start()
    }

    /** One piece of work at a time: the one under way looks at [wanted] again before it ends. */
    private fun start() {
        if (work?.isActive != true) work = scope.launch { fill() }
    }

    private suspend fun fill() {
        while (true) {
            val redo = wanted
            wanted = null
            if (redo == null && !needsMore()) return
            when (redo) {
                Redo.SHARE -> cut(queue.current + 1)
                Redo.MOOD -> cut(queue.current)
                else -> Unit
            }
            val songs = source.more()
            // The songs being skipped stay until others can replace them, so
            // that Next always leads somewhere.
            if (redo == Redo.SKIP) blendOver()
            if (wanted != null || queue.offLimits || !isFlow() || (redo == null && queue.repeatsAll)) {
                source.giveBack(songs)
                if (wanted == null) return
                continue
            }
            if (redo == Redo.SKIP && songs.isNotEmpty()) cut(queue.current)
            if (!add(songs)) return
        }
    }

    /** False if there was nothing new among [songs]. */
    private fun add(songs: List<Song>): Boolean {
        val entries = (0 until queue.size).map(queue::songAt)
        val queued = entries.mapTo(HashSet()) { it.videoId }
        val label = entries.lastOrNull { it.isFlow }?.playbackSource
        val fresh = songs.filter { queued.add(it.videoId) }.map { it.asFlow(label) }
        if (fresh.isEmpty()) return false
        val resume = queue.ranOut && queue.playing
        queue.add(fresh)
        if (resume) queue.playNext()
        return true
    }

    /** Takes the flow's songs back out after [index]. What was queued by hand stays. */
    private suspend fun cut(index: Int) {
        val kept = index - queue.current
        blendOver()
        if (queue.offLimits) return
        source.giveBack(removeAfter(queue.current + kept) { it.isFlow })
    }

    private inline fun removeAfter(index: Int, which: (Song) -> Boolean): List<Song> {
        val removed = ArrayList<Song>()
        var end = queue.size
        while (end > index + 1) {
            var start = end
            while (start > index + 1) {
                val song = queue.songAt(start - 1)
                if (!which(song)) break
                removed += song
                start--
            }
            if (start < end) queue.remove(start, end)
            end = start - 1
        }
        return removed.asReversed()
    }

    private suspend fun blendOver() {
        while (queue.blending) delay(blendCheckMs)
    }

    private fun isFlow(): Boolean = isFlow(queue.size, queue::songAt)

    private fun needsMore() = flowNeedsMore(queue.size - 1 - queue.current, isFlow(), queue.repeatsAll, queue.offLimits)
}
