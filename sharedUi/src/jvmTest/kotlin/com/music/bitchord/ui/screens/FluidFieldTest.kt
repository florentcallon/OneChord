package com.music.bitchord.ui.screens

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.music.bitchord.playback.flow.FlowMood
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test

class FluidFieldTest {

    private val field = FluidField(72, 54)

    private fun at(phase: Float, mood: FlowMood = FlowMood.ALL): IntArray {
        field.paint(phase, FLOW_SEED, mood.tint.fluid, FluidLayout(streamAt = 0.08f, calmFrom = 0.25f, light = 1.5f))
        return field.pixels.copyOf()
    }

    /** The largest step any colour channel of any point takes between the two pictures. */
    private fun step(a: IntArray, b: IntArray): Int = a.indices.maxOf { i ->
        listOf(16, 8, 0).maxOf { abs((a[i] shr it and 0xFF) - (b[i] shr it and 0xFF)) }
    }

    @Test
    fun theLoopHasNoSeam() {
        val across = step(at(0.999f), at(0f))
        assertTrue("$across", across <= 4)
    }

    @Test
    fun theShapesMove() {
        val moved = step(at(0f), at(0.25f))
        assertTrue("$moved", moved > 40)
    }

    /** WCAG AA for small text, wherever the shapes are and whichever mood colours the card. */
    @Test
    fun theTextStaysReadableAsTheShapesMove() {
        for (mood in FlowMood.entries) {
            val colors = mood.tint.colors()
            var lightest = Color.Black
            for (tick in 0 until 40) {
                at(tick / 40f, mood).drop(field.width * (field.height / 4 + 1)).forEach {
                    val colour = Color(it)
                    if (colour.luminance() > lightest.luminance()) lightest = colour
                }
            }
            val pill = colors.ink.copy(alpha = PILL_ALPHA).compositeOver(lightest)
            val pairs = mapOf(
                "line" to contrast(colors.muted, lightest),
                "eyebrow" to contrast(mood.tint.eyebrow, lightest),
                "mood" to contrast(colors.ink, pill),
            )
            for ((what, ratio) in pairs) assertTrue("$mood, $what: $ratio on $lightest", ratio >= 4.5f)
        }
    }
}
