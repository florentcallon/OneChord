package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.durationMillis
import com.music.bitchord.playback.QueueBuilder
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * My Flow: endless playback mixing songs the listener knows with discoveries
 * close to them.
 *
 * Two reserves feed it: the known songs (liked, in a playlist, often played
 * here) and what YouTube Music plays around them. The share decides which one
 * is drawn from; what gets listened to or skipped decides which song comes out.
 *
 * Pure bookkeeping, with no network, clock or files of its own. Safe to use
 * from any thread.
 */
class FlowEngine(private val random: Random) {

    private class Known(val song: Song, val lead: String)
    private class Fresh(val song: Song, val lead: String, val from: String, val recording: String)

    private val knownSongs = ArrayList<Known>()
    private val knownIds = HashSet<String>()
    private val knownRecordings = HashSet<String>()

    /** Discoveries in reserve, each with the title of the known song it is close to. */
    private val fresh = ArrayList<Fresh>()

    /** The last songs served, which stay out until they drop off the end. */
    private val recent = LinkedHashSet<String>()
    private val recentArtists = ArrayDeque<String>()

    /** Where the last two discoveries came from. */
    private val recentOrigins = ArrayDeque<String>()
    private val recentSeeds = ArrayDeque<String>()

    /** Discoveries owed and not served yet, which is what makes the share come out exact. */
    private var debt = 0f
    private var mood = FlowMood.ALL
    private val origins = HashMap<String, String>()

    val known: List<Song> @Synchronized get() = knownSongs.map { it.song }
    val knownCount: Int @Synchronized get() = knownSongs.size
    val freshCount: Int @Synchronized get() = fresh.size

    /** The discoveries served, and the title each was found around. */
    val origin: Map<String, String> @Synchronized get() = HashMap(origins)

    @Synchronized
    fun learn(songs: List<Song>) {
        for (s in songs) {
            if (!fits(s) || s.videoId in knownIds || !knownRecordings.add(recordingOf(s))) continue
            knownIds += s.videoId
            knownSongs += Known(s.catalogueOnly(), leadArtist(s.artist))
        }
        fresh.removeAll { it.song.videoId in knownIds || it.recording in knownRecordings }
    }

    /**
     * Adds the songs found [around] a known [seed] that the listener does not
     * know, up to a limit so that no single seed fills the reserve.
     */
    @Synchronized
    fun discover(seed: Song, around: List<Song>) {
        val waiting = fresh.mapTo(HashSet()) { it.song.videoId }
        val recordings = fresh.mapTo(HashSet()) { it.recording }
        var room = FRESH_PER_SEED
        for (s in around) {
            if (room == 0) break
            val recording = recordingOf(s)
            if (!fits(s) || s.videoId in knownIds || recording in knownRecordings || s.videoId in recent) continue
            if (s.videoId in waiting || recording in recordings) continue
            waiting += s.videoId
            recordings += recording
            fresh += Fresh(s.catalogueOnly(), leadArtist(s.artist), seed.title, recording)
            room--
        }
        // The oldest suggestions make way.
        if (fresh.size > FRESH_LIMIT) fresh.subList(0, fresh.size - FRESH_LIMIT).clear()
    }

    /** Another mood: the discoveries in reserve were found for the old one. */
    @Synchronized
    fun setMood(mood: FlowMood) {
        if (this.mood == mood) return
        this.mood = mood
        fresh.clear()
        recentOrigins.clear()
        recentSeeds.clear()
        debt = 0f
    }

    /** How many known songs suit the mood and have not been served recently. */
    @Synchronized
    fun inMood(taste: Taste): Int =
        knownSongs.count { taste.suits(mood, it.song.videoId) > 0f && it.song.videoId !in recent }

    /** Which of [songs] the listener already knows. */
    @Synchronized
    fun knownAmong(songs: List<Song>): List<String> = songs.map { it.videoId }.filter { it in knownIds }

    /**
     * Known songs whose moods have yet to be asked for. Artists whose other
     * songs suit the mood go first, so that asking pays off more often.
     */
    @Synchronized
    fun unsure(taste: Taste, count: Int): List<Song> {
        if (count <= 0) return emptyList()
        val suited = HashMap<String, Float>()
        val told = HashMap<String, Int>()
        for (k in knownSongs) {
            if (!taste.knowsMoods(k.song.videoId)) continue
            suited[k.lead] = (suited[k.lead] ?: 0f) + taste.suits(mood, k.song.videoId)
            told[k.lead] = (told[k.lead] ?: 0) + 1
        }
        val weights = DoubleArray(knownSongs.size) { i ->
            val k = knownSongs[i]
            if (taste.knowsMoods(k.song.videoId) || taste.avoid.rejects(k.song)) return@DoubleArray 0.0
            taste.artistWeight(k.lead) * ((suited[k.lead] ?: 0f) + 0.25) / ((told[k.lead] ?: 0) + 1)
        }
        val out = ArrayList<Song>()
        while (out.size < count) {
            val i = draw(weights) ?: break
            out += knownSongs[i].song
            // Rarely two songs by one artist in the same batch.
            for (j in weights.indices) if (knownSongs[j].lead == knownSongs[i].lead) weights[j] *= 0.05
            weights[i] = 0.0
        }
        return out
    }

    /** Drops waiting discoveries that have just been avoided. */
    @Synchronized
    fun forget(avoid: Avoid) {
        fresh.removeAll { avoid.rejects(it.song) }
    }

    /** A known song to search around, varied from one call to the next and suited to the mood if possible. */
    @Synchronized
    fun seed(taste: Taste): Song? {
        fun weights(mood: FlowMood?) = DoubleArray(knownSongs.size) { i ->
            val k = knownSongs[i]
            when {
                taste.avoid.rejects(k.song) -> 0.0
                // Every song has been a seed lately: any of them may be again.
                mood == null -> 1.0
                k.song.videoId in recentSeeds -> 0.0
                else -> taste.artistWeight(k.lead) * taste.suits(mood, k.song.videoId)
            }
        }
        val i = draw(weights(mood)) ?: draw(weights(FlowMood.ALL)) ?: draw(weights(null)) ?: return null
        val song = knownSongs[i].song
        recentSeeds += song.videoId
        if (recentSeeds.size > min(knownSongs.size / 2, SEEDS_REMEMBERED)) recentSeeds.removeFirst()
        return song
    }

    /** The next song. [share]: the part of discoveries, from 0 to 1. */
    @Synchronized
    fun pick(share: Float, taste: Taste, atSeconds: Long): Song? {
        while (true) {
            tryPick(share, taste, atSeconds)?.let { return it }
            // Everything was played recently: start again from the oldest half.
            if (recent.isEmpty()) return null
            val oldest = recent.take(recent.size - recent.size / 2)
            recent.removeAll(oldest.toSet())
            recentArtists.clear()
        }
    }

    private fun tryPick(share: Float, taste: Taste, atSeconds: Long): Song? {
        debt = (debt + share.coerceIn(0f, 1f)).coerceIn(-1f, 1.5f)
        val newFirst = debt >= 0.5f
        for (strict in listOf(true, false)) {
            for (new in listOf(newFirst, !newFirst)) {
                // At either end of the setting, the other reserve is a last resort, not a convenience.
                if (strict && ((new && share <= 0f) || (!new && share >= 1f))) continue
                val song = (if (new) pickFresh(taste, atSeconds, strict) else pickKnown(taste, atSeconds, strict))
                    ?: continue
                served(song)
                return song
            }
        }
        return null
    }

    private fun pickFresh(taste: Taste, atSeconds: Long, strict: Boolean): Song? {
        val weights = DoubleArray(fresh.size) { i ->
            val f = fresh[i]
            weight(f.song, f.lead, known = false, taste, atSeconds, strict) * if (f.from in recentOrigins) 0.02 else 1.0
        }
        val picked = fresh.removeAt(draw(weights) ?: return null)
        debt -= 1f
        recentOrigins += picked.from
        if (recentOrigins.size > 2) recentOrigins.removeFirst()
        origins[picked.song.videoId] = picked.from
        return picked.song
    }

    private fun pickKnown(taste: Taste, atSeconds: Long, strict: Boolean): Song? {
        val weights = DoubleArray(knownSongs.size) { i ->
            weight(knownSongs[i].song, knownSongs[i].lead, known = true, taste, atSeconds, strict)
        }
        return draw(weights)?.let { knownSongs[it].song }
    }

    private fun weight(s: Song, lead: String, known: Boolean, taste: Taste, atSeconds: Long, strict: Boolean): Double {
        if (s.videoId in recent || (strict && lead in recentArtists) || taste.avoid.rejects(s)) return 0.0
        val suits = if (known) taste.suits(mood, s.videoId) else 1f
        if (suits <= 0f) return 0.0
        val skipped = 0.25.pow(min(taste.skipsOf(s.videoId), 4))
        val days = taste.daysSince(s.videoId, atSeconds)
        val rest = when {
            days == null -> 1.0
            days == 0L -> 0.1
            days < 7 -> 0.45
            days < 30 -> 1.0
            // Liked, but not heard in a long while: the time to bring it back.
            else -> 1.7
        }
        // A discovery by an artist already listened to is less of a surprise.
        val novelty = if (known || !taste.knowsArtist(lead)) 1.0 else 0.7
        return taste.artistWeight(lead) * skipped * rest * novelty * suits
    }

    private fun served(s: Song) {
        recent += s.videoId
        if (recent.size > RECENT_SONGS) recent.remove(recent.first())
        recentArtists += leadArtist(s.artist)
        if (recentArtists.size > RECENT_ARTISTS) recentArtists.removeFirst()
    }

    /** Songs that were picked, then taken out of the queue before they played. */
    @Synchronized
    fun giveBack(songs: List<Song>) {
        for (s in songs) {
            recent -= s.videoId
            val from = origins.remove(s.videoId) ?: continue
            fresh += Fresh(s.catalogueOnly(), leadArtist(s.artist), from, recordingOf(s))
        }
        recentArtists.clear()
    }

    /** An index, the likelier the heavier it is, or null when nothing weighs anything. */
    private fun draw(weights: DoubleArray): Int? {
        val total = weights.sum()
        if (total <= 0.0) return null
        var x = random.nextDouble() * total
        for (i in weights.indices) {
            x -= weights[i]
            if (x < 0.0 && weights[i] > 0.0) return i
        }
        return weights.indices.last { weights[it] > 0.0 }
    }

    private companion object {
        const val FRESH_PER_SEED = 14
        const val FRESH_LIMIT = 160
        const val RECENT_SONGS = 300
        const val RECENT_ARTISTS = 5
        const val SEEDS_REMEMBERED = 40
        const val VIDEO_ID_LENGTH = 11
        val LENGTH_MS = 60_000L..720_000L

        /** Music from YouTube, neither a one-minute extract nor an hour-long mix. */
        fun fits(s: Song): Boolean {
            if (s.isPodcast || s.localUri != null || s.videoId.length != VIDEO_ID_LENGTH) return false
            val length = s.durationMillis()
            return length == 0L || length in LENGTH_MS
        }

        /** YouTube often has one recording under two ids, the clip's and the song's. */
        fun recordingOf(s: Song): String {
            val title = QueueBuilder.normalisedTitle(s.title).ifEmpty { s.title.trim().lowercase() }
            return "$title\t${leadArtist(s.artist)}"
        }
    }
}
