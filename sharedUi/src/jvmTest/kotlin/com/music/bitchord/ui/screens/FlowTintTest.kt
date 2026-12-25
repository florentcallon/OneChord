package com.music.bitchord.ui.screens

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.music.bitchord.playback.flow.FlowMood
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowTintTest {

    private fun contrast(text: Color, behind: Color): Float {
        val a = text.compositeOver(behind).luminance() + 0.05f
        val b = behind.luminance() + 0.05f
        return maxOf(a, b) / minOf(a, b)
    }

    /** WCAG AA for small text, whichever mood colours the card. */
    @Test
    fun everyMoodLeavesItsTextReadable() {
        for (mood in FlowMood.entries) {
            val card = mood.tint.background
            val colors = mood.tint.colors()
            val pill = colors.ink.copy(alpha = PILL_ALPHA).compositeOver(card)
            val pairs = mapOf(
                "title" to contrast(colors.ink, card),
                "line" to contrast(colors.muted, card),
                "eyebrow" to contrast(mood.tint.eyebrow, card),
                "mood" to contrast(colors.ink, pill),
                "chosen mood" to contrast(colors.onInk, colors.ink),
            )
            for ((what, ratio) in pairs) assertTrue("$mood, $what: $ratio", ratio >= 4.5f)
        }
    }
}
