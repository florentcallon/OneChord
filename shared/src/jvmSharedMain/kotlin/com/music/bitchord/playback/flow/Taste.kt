package com.music.bitchord.playback.flow

import com.music.bitchord.data.model.Song
import kotlin.math.exp

/** The first artist credited, lower-cased: "A, B et C" and "A" count together. */
fun leadArtist(credit: String): String =
    credit.split(',', '&').first().substringBefore(" et ").trim().lowercase()

/** Only what the catalogue says about a song, without the queue entry or page it was met in. */
internal fun Song.catalogueOnly() = Song(
    videoId = videoId,
    title = title,
    artist = artist,
    thumbnailUrl = thumbnailUrl,
    durationText = durationText,
    artistId = artistId,
    artists = artists,
    albumId = albumId,
    albumName = albumName,
    isVideo = isVideo,
    isVideoOrigin = isVideoOrigin,
    isPodcast = isPodcast,
    localUri = localUri,
    isExplicit = isExplicit,
)

internal fun String.oneCell() = replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

/**
 * What has been listened to and skipped in this app. It stays on the device.
 *
 * Safe to use from any thread: the player notes a listen while a draw reads.
 */
class Taste {

    private class Heard(val song: Song, var plays: Int, var skips: Int, var last: Long)
    private class Tally(var plays: Int = 0, var skips: Int = 0)

    private val songs = LinkedHashMap<String, Heard>()
    private val artists = HashMap<String, Tally>()
    private val moods = LinkedHashMap<String, Int>()

    /** What is never served. */
    @Volatile var avoid: Avoid = Avoid()

    /** Records [song] as listened to ([liked]) or skipped. */
    @Synchronized
    fun note(song: Song, liked: Boolean, atSeconds: Long) {
        if (song.videoId.isEmpty()) return
        val heard = songs.getOrPut(song.videoId) { Heard(song.catalogueOnly(), 0, 0, 0) }
        val artist = artists.getOrPut(leadArtist(song.artist)) { Tally() }
        if (liked) {
            heard.plays++
            artist.plays++
            // Heard through again: an earlier skip is forgiven.
            heard.skips = (heard.skips - 1).coerceAtLeast(0)
        } else {
            heard.skips++
            artist.skips++
        }
        heard.last = atSeconds
        if (songs.size > MAX_SONGS) {
            val limit = songs.values.map { it.last }.sorted()[FORGOTTEN_AT_ONCE]
            songs.values.removeAll { it.last <= limit }
        }
    }

    /** Songs heard here several times and not skipped since: they count as known. */
    @Synchronized
    fun favourites(): List<Song> = songs.values.filter { it.plays >= 2 && it.skips == 0 }.map { it.song }

    @Synchronized
    fun setMoods(id: String, moods: Int) {
        this.moods[id] = moods
    }

    @Synchronized
    fun addMood(id: String, mood: Int) {
        val known = moods[id]
        if (known != null) moods[id] = known or mood else if (mood != 0) moods[id] = mood
    }

    @Synchronized
    fun knowsMoods(id: String): Boolean = id in moods

    @Synchronized
    fun suits(mood: FlowMood, id: String): Float =
        if (mood == FlowMood.ALL) 1f else moods[id]?.let(mood::suits) ?: 0f

    /** How much the artist credited first is wanted. [lead]: see [leadArtist]. */
    @Synchronized
    internal fun artistWeight(lead: String): Double {
        val tally = artists[lead] ?: return 1.0
        return exp(tally.plays.coerceAtMost(12) * 0.10 - tally.skips * 0.45).coerceIn(0.05, 2.5)
    }

    @Synchronized
    internal fun knowsArtist(lead: String): Boolean = lead in artists

    @Synchronized
    internal fun skipsOf(id: String): Int = songs[id]?.skips ?: 0

    /** Whole days since [id] was last heard or skipped, or null if it never was. */
    @Synchronized
    internal fun daysSince(id: String, atSeconds: Long): Long? =
        songs[id]?.let { (atSeconds - it.last).coerceAtLeast(0) / DAY_SECONDS }

    /** One line per song, in the PC app's format. */
    @Synchronized
    fun text(): String = buildString {
        for (h in songs.values) {
            val s = h.song
            append("${s.videoId}\t${h.plays}\t${h.skips}\t${h.last}\t${s.title.oneCell()}\t${s.artist.oneCell()}\t")
            append("${s.thumbnailUrl.orEmpty().oneCell()}\t${s.durationText.orEmpty().oneCell()}\n")
        }
    }

    @Synchronized
    fun moodsText(): String = buildString { for ((id, m) in moods) append("$id\t$m\n") }

    companion object {
        private const val MAX_SONGS = 6000
        private const val FORGOTTEN_AT_ONCE = 1000
        private const val DAY_SECONDS = 86_400L

        /** Damaged lines are skipped. */
        fun parse(listens: String, moods: String): Taste = Taste().apply {
            listens.lineSequence().forEach { line ->
                val cells = line.split('\t')
                if (cells.size != 8 || cells[0].isEmpty()) return@forEach
                val plays = cells[1].toIntOrNull() ?: return@forEach
                val skips = cells[2].toIntOrNull() ?: return@forEach
                val last = cells[3].toLongOrNull() ?: return@forEach
                val song = Song(
                    videoId = cells[0],
                    title = cells[4],
                    artist = cells[5],
                    thumbnailUrl = cells[6].ifEmpty { null },
                    durationText = cells[7].ifEmpty { null },
                )
                songs[song.videoId] = Heard(song, plays, skips, last)
                artists.getOrPut(leadArtist(song.artist)) { Tally() }.let {
                    it.plays += plays
                    it.skips += skips
                }
            }
            moods.lineSequence().forEach { line ->
                val value = line.substringAfter('\t', "").trim().toIntOrNull() ?: return@forEach
                this.moods[line.substringBefore('\t')] = value
            }
        }
    }
}

// ── The known songs, kept so the flow is ready at launch ────────────────────

private const val KNOWN_HEADER = "connus v1"
private const val KNOWN_FOR_SECONDS = 12 * 3600L

class KnownFile(val at: Long, val account: Long, val songs: List<Song>, val liked: Set<String>)

/** A stable fingerprint of an account (FNV-1a), so its name is never written down. */
fun accountKey(name: String): Long =
    name.encodeToByteArray().fold(-0x340d631b7bdddcdbL) { h, b -> (h xor (b.toLong() and 0xff)) * 0x100000001b3L }

/** Whether kept songs can stand in for a full read of the library. */
fun keptSongsUsable(fileKey: Long, listenerKey: Long, ageSeconds: Long): Boolean =
    fileKey == listenerKey && ageSeconds in 0 until KNOWN_FOR_SECONDS

fun knownText(songs: List<Song>, liked: Set<String>, atSeconds: Long, account: Long): String = buildString {
    append("$KNOWN_HEADER\t$atSeconds\t${account.toULong()}\n")
    for (s in songs) {
        val cells = listOf(
            if (s.videoId in liked) "1" else "0", s.videoId, s.title, s.artist,
            s.thumbnailUrl.orEmpty(), s.durationText.orEmpty(), s.artistId.orEmpty(), s.albumId.orEmpty(),
        )
        append(cells.joinToString("\t", postfix = "\n") { it.oneCell() })
    }
}

fun parseKnown(text: String): KnownFile? {
    val lines = text.lineSequence().iterator()
    val head = lines.next().split('\t')
    if (head[0] != KNOWN_HEADER) return null
    val at = head.getOrNull(1)?.trim()?.toLongOrNull() ?: return null
    val account = head.getOrNull(2)?.trim()?.toULongOrNull()?.toLong() ?: 0L
    val liked = HashSet<String>()
    val songs = lines.asSequence().mapNotNull { line ->
        val cells = line.split('\t')
        if (cells.size < 4 || cells[1].isEmpty()) return@mapNotNull null
        fun cell(i: Int) = cells.getOrNull(i)?.ifEmpty { null }
        if (cells[0] == "1") liked += cells[1]
        Song(cells[1], cells[2], cells[3], cell(4), cell(5), artistId = cell(6), albumId = cell(7))
    }.toList()
    return KnownFile(at, account, songs, liked)
}
