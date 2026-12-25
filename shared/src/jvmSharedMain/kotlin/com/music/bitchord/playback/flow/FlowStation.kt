package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import kotlin.random.Random

/** What My Flow leaves out, as the settings show it. */
data class Avoided(val songs: List<Song> = emptyList(), val artists: List<AvoidedArtist> = emptyList()) {
    operator fun contains(artist: ArtistRef): Boolean = artists.any {
        it.name.equals(artist.name.trim(), ignoreCase = true) || (it.id != null && it.id == artist.browseId)
    }
}

/**
 * My Flow for whoever is signed in: reads their library, keeps what it learns
 * in [dir], and serves the next songs.
 *
 * Tastes belong to the device and outlive a change of account. The library
 * belongs to the account and goes with it.
 *
 * [scope] must run one thing at a time and off the main thread: files and
 * bookkeeping are only touched from there. Requests suspend, so they still
 * overlap.
 */
class FlowStation(
    private val dir: File,
    private val scope: CoroutineScope,
    private val catalogue: FlowCatalogue,
    private val radio: suspend (videoId: String, mood: Char?) -> Result<FlowRadio>,
    private val nowSeconds: () -> Long,
    private val random: Random = Random.Default,
    private val saveAfterMs: Long = 2_000,
    private val startWithinMs: Long = 8_000,
) {
    /** One listener's songs. [listener] is null when nobody is signed in. */
    private inner class Library(val listener: String?) {
        val engine = FlowEngine(random)
        val liked = HashSet<String>()
        var reading: Job? = null
        var readAt = 0L
        var complete = false

        /** How many songs can be drawn from. */
        val ready = MutableStateFlow(0)

        val isCurrent get() = library === this
    }

    @Volatile private var library = Library(null)

    private val drawing = Mutex()
    private val unsaved = HashSet<String>()

    private val _known = MutableStateFlow(0)

    /** How many songs the flow knows. Until it is started, how many it knew last time. */
    val known: StateFlow<Int> = _known.asStateFlow()

    private val _avoided = MutableStateFlow(Avoided())
    val avoided: StateFlow<Avoided> = _avoided.asStateFlow()

    // Last, because it starts at once and publishes above.
    private val taste = scope.async {
        Taste.parse(text(LISTENS), text(MOODS)).also {
            it.avoid = Avoid.parse(text(AVOID))
            _avoided.value = Avoided(it.avoid.songs, it.avoid.artists)
        }
    }

    /** The songs and artists to leave out, once read from the disk. */
    suspend fun avoid(): Avoid = taste.await().avoid

    /** Somebody else is listening. Signing out also erases the songs kept for the next launch. */
    fun onListener(listener: String?) {
        if (listener == library.listener) return
        val library = Library(listener).also { library = it }
        _known.value = 0
        scope.launch {
            if (listener == null) {
                File(dir, KNOWN).delete()
            } else {
                val kept = parseKnown(text(KNOWN))?.takeIf { it.account == accountKey(listener) } ?: return@launch
                if (library.isCurrent && library.ready.value == 0) _known.value = kept.songs.size
            }
        }
    }

    /** The first songs of a flow, as soon as enough of the library is known. Empty if there is nothing to play. */
    suspend fun start(share: Float, mood: FlowMood): List<Song> = onScope {
        val library = library
        val reading = read(library, RETRY_WHEN_ASKED)
        val enough = scope.launch { library.ready.first { it >= ENOUGH_TO_START } }
        withTimeoutOrNull(startWithinMs) {
            select {
                reading.onJoin {}
                enough.onJoin {}
            }
        }
        enough.cancel()
        draw(library, share, mood)
    }

    /** The songs that follow. */
    suspend fun more(share: Float, mood: FlowMood): List<Song> = onScope {
        val library = library
        val reading = read(library, RETRY_BY_ITSELF)
        // After the app was killed during a flow, nothing is known yet.
        if (library.engine.knownCount == 0) withTimeoutOrNull(startWithinMs) { reading.join() }
        draw(library, share, mood)
    }

    private suspend fun draw(library: Library, share: Float, mood: FlowMood): List<Song> = drawing.withLock {
        val taste = taste.await()
        library.engine.learn(taste.favourites())
        val songs = FlowSession(library.engine, taste, radio).draw(AT_ONCE, share, mood, nowSeconds())
        save(MOODS) { taste.moodsText() }
        if (library.isCurrent) songs else emptyList()
    }

    /** Songs that were served, then taken out of the queue before they played. */
    fun giveBack(songs: List<Song>) {
        if (songs.isNotEmpty()) library.engine.giveBack(songs)
    }

    /** [song] was listened to ([liked]) or skipped, in the flow or anywhere else. */
    fun note(song: Song, liked: Boolean) {
        val at = nowSeconds()
        scope.launch {
            val taste = taste.await()
            taste.note(song, liked, at)
            save(LISTENS) { taste.text() }
        }
    }

    /**
     * Follows the listener's [ratings]: a disliked song is no longer suggested.
     * They only name it by id, so [lookUp] finds its title for the settings.
     */
    fun onRatings(ratings: Map<String, LikeStatus>, lookUp: suspend (videoId: String) -> Song?) {
        scope.launch {
            val avoid = avoid()
            for ((id, on) in avoid.changesFrom(ratings)) {
                avoid.setSong(Song(id, title = "", artist = "", thumbnailUrl = null), on)
                if (on) scope.launch {
                    val song = lookUp(id) ?: return@launch
                    if (!avoid.hasSong(id)) return@launch
                    avoid.setSong(song.copy(videoId = id), true)
                    avoidedChanged(avoid)
                }
                avoidedChanged(avoid)
            }
        }
    }

    fun setArtistAvoided(name: String, id: String?, on: Boolean) {
        scope.launch {
            val avoid = avoid()
            avoid.setArtist(name, id, on)
            avoidedChanged(avoid)
        }
    }

    /** A disliked song may be suggested again. Its rating is not this class's business. */
    fun letSongBack(videoId: String) {
        scope.launch {
            val avoid = avoid()
            avoid.setSong(Song(videoId, title = "", artist = "", thumbnailUrl = null), false)
            avoidedChanged(avoid)
        }
    }

    private fun avoidedChanged(avoid: Avoid) {
        library.engine.forget(avoid)
        _avoided.value = Avoided(avoid.songs, avoid.artists)
        save(AVOID) { avoid.text() }
    }

    // ── The library ─────────────────────────────────────────────────────────

    /** The reading under way, or a new one if the last is too old: [retryAfter] seconds if it failed. */
    private fun read(library: Library, retryAfter: Long): Job {
        library.reading?.let {
            val age = nowSeconds() - library.readAt
            if (it.isActive || age < if (library.complete) READ_AGAIN_AFTER else retryAfter) return it
        }
        library.readAt = nowSeconds()
        return scope.launch { library.complete = gather(library) }.also { library.reading = it }
    }

    private suspend fun gather(library: Library): Boolean {
        learn(library, taste.await().favourites(), liked = false)
        val account = accountKey(library.listener ?: return true)
        val kept = parseKnown(text(KNOWN))?.takeIf { keptSongsUsable(it.account, account, nowSeconds() - it.at) }
        if (kept != null) {
            library.liked += kept.liked
            library.readAt = kept.at
            learn(library, kept.songs, liked = false)
        }
        val whole = FlowGatherer(catalogue).gather(likedOnly = kept != null) { songs, liked -> learn(library, songs, liked) }
        if (whole && kept == null && library.isCurrent) {
            write(KNOWN, knownText(library.engine.known, library.liked, nowSeconds(), account))
        }
        return whole
    }

    /** False once somebody else is listening. */
    private fun learn(library: Library, songs: List<Song>, liked: Boolean): Boolean {
        if (!library.isCurrent) return false
        if (liked) songs.mapTo(library.liked) { it.videoId }
        library.engine.learn(songs)
        library.ready.value = library.engine.knownCount
        _known.value = library.engine.knownCount
        return true
    }

    // ── Files ───────────────────────────────────────────────────────────────

    private fun text(name: String): String = try {
        File(dir, name).readText()
    } catch (_: IOException) {
        ""
    }

    /** Writes a file a little later, so that several changes in a row are written once. */
    private fun save(name: String, text: () -> String) {
        if (!unsaved.add(name)) return
        scope.launch {
            delay(saveAfterMs)
            unsaved -= name
            write(name, text())
        }
    }

    /** A full disk loses what was learned today, and nothing older. */
    private fun write(name: String, text: String) {
        val whole = File(dir, "$name.tmp")
        try {
            dir.mkdirs()
            whole.writeText(text)
            if (whole.renameTo(File(dir, name))) return
        } catch (_: IOException) {
            // Falls through to the clean-up.
        }
        whole.delete()
    }

    private suspend fun <T> onScope(block: suspend () -> T): T = withContext(scope.coroutineContext.minusKey(Job)) { block() }

    private companion object {
        const val LISTENS = "ecoutes.txt"
        const val MOODS = "ambiances.txt"
        const val AVOID = "je-n-aime-pas.txt"
        const val KNOWN = "flux-connus.txt"

        const val AT_ONCE = 6
        const val ENOUGH_TO_START = 20
        const val READ_AGAIN_AFTER = 12 * 3600L
        const val RETRY_WHEN_ASKED = 0L
        const val RETRY_BY_ITSELF = 600L
    }
}
