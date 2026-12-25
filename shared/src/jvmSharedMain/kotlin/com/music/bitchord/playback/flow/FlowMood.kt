package com.music.bitchord.playback.flow

/*
 * The moods YouTube Music attaches to a radio, one bit each. The codes are the
 * letter after `RDATm` in the playlist ids of the chips above a watch queue.
 * They are undocumented, and do not depend on the account's language.
 */
private const val RELAXED = 1
private const val LIVELY = 2
private const val SPORT = 4
private const val FOCUSED = 8
private const val SAD = 16
private const val FEAST = 32
private const val SLEEPY = 64
private const val FESTIVE = 128

/** The bit behind a mood radio's code letter, or 0 for one this app does not know. */
fun moodBit(code: Char): Int = when (code) {
    'X' -> RELAXED
    'Y' -> LIVELY
    'Z' -> SPORT
    'a' -> FOCUSED
    'b' -> FESTIVE
    'c' -> SAD
    'e' -> FEAST
    'f' -> SLEEPY
    else -> 0
}

/**
 * What My Flow is being asked to sound like. It filters the listener's own
 * songs and steers where discoveries come from.
 *
 * [key] is what gets stored, spelled as the PC app spells it. [codes] are the
 * mood radios to ask for, in turn.
 */
enum class FlowMood(val key: String, val codes: List<Char>) {
    ALL("tout", emptyList()),
    CALM("calme", listOf('X')),
    FOCUS("concentration", listOf('a')),
    ENERGY("energie", listOf('Y')),
    WORKOUT("entrainement", listOf('Z', 'Y')),
    PARTY("fete", listOf('e'));

    /** How well a song with these [moods] fits, from 0 (not at all) to 1. */
    fun suits(moods: Int): Float {
        fun has(mask: Int) = moods and mask != 0
        return when (this) {
            ALL -> 1f
            // Sad and lively at once is a sad song, not a calm one.
            CALM -> if (has(RELAXED or SLEEPY) || (has(SAD) && !has(LIVELY or SPORT or FEAST or FESTIVE))) 1f else 0f
            FOCUS -> if (has(FOCUSED)) 1f else 0f
            ENERGY -> if (has(LIVELY)) 1f else 0f
            // A lively song will do for sport, a little less than one made for it.
            WORKOUT -> if (has(SPORT)) 1f else if (has(LIVELY)) 0.5f else 0f
            PARTY -> if (has(FEAST or FESTIVE)) 1f else 0f
        }
    }

    companion object {
        fun of(key: String): FlowMood = entries.firstOrNull { it.key == key } ?: ALL
    }
}
