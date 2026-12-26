package com.music.bitchord.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.music.bitchord.ui.graphics.imageBitmapOf
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The living colour behind Home's drawn cards: large soft shapes sliding over
 * one another, and a stream of light that winds across them and breathes.
 *
 * It is worked out on a grid of a couple of thousand points and stretched to the
 * card, and the stretch is what makes it blurred. So it costs next to nothing
 * and needs no blur effect, which Android only has since version 12.
 */
@Immutable
internal class FluidPalette(
    /** In the hollows, and at the foot of a card that ends in a caption. */
    val deep: Color,
    /** The card's own colour. */
    val body: Color,
    /** A neighbouring hue the body drifts to. */
    val side: Color,
    /** The stream. */
    val glow: Color,
)

/** Where a card needs the fluid quiet. Shares of its height. */
@Immutable
internal class FluidLayout(
    /** The middle of the stream. */
    val streamAt: Float,
    /** From here down, no light: there is text on it. */
    val calmFrom: Float = 1f,
    /** How far the foot sinks into the deep colour. */
    val foot: Float = 0f,
    /** How bright the stream gets. */
    val light: Float = 1f,
)

/** One card's fluid, on a grid it keeps from frame to frame. */
internal class FluidField(val width: Int, val height: Int) {
    val pixels = IntArray(width * height)

    /**
     * Draws the fluid at [phase], 0 to 1. Every motion in it turns a whole
     * number of times over the loop, so its end runs into its start.
     */
    fun paint(phase: Float, seed: Float, palette: FluidPalette, layout: FluidLayout) {
        val deep = palette.deep.toArgb()
        val body = palette.body.toArgb()
        val side = palette.side.toArgb()
        val glow = palette.glow.toArgb()
        val short = min(width, height).toFloat()
        val tall = height / short
        val breath = 0.5f + 0.5f * turn(BREATHS * phase + seed)
        for (row in 0 until height) {
            val v = (row + 0.5f) / height
            val y = v * tall
            val foot = layout.foot * smooth((v - 0.5f) / 0.4f)
            for (column in 0 until width) {
                val x = (column + 0.5f) / short
                // Bent twice by slow waves, so that nothing keeps a straight edge.
                val bentX = x + 0.22f * turn(0.45f * y + 0.30f * x + phase + seed)
                val bentY = y + 0.20f * turn(0.50f * x - 0.20f * y - phase + 1.7f * seed)
                val shape = turn(0.55f * bentX + 0.40f * bentY - phase + seed)
                val other = turn(0.42f * bentX - 0.75f * bentY + phase + 2.3f * seed + 0.12f * shape)
                val current = turn(0.60f * bentX + 0.25f * bentY - 2f * phase + 3.1f * seed)

                val middle = layout.streamAt * tall +
                    0.13f * turn(0.45f * x - phase + 0.6f * seed) + 0.05f * turn(0.95f * x - 2f * phase + seed)
                val reach = (0.15f + 0.05f * breath) * (1f + 0.45f * current)
                val across = (bentY - middle) / reach
                val stream = 1f / (1f + across * across)

                // The light goes out along a wave too, never past where the text starts.
                val shore = layout.calmFrom - 0.05f - 0.05f * turn(0.55f * x + phase + 0.4f * seed)
                val lit = layout.light * (1f - smooth((v - shore + CALM_FADE) / CALM_FADE))

                var colour = mix(deep, body, smooth(0.62f + 0.55f * shape))
                colour = mix(colour, side, 0.9f * smooth(0.45f + 0.6f * other))
                colour = mix(colour, glow, lit * stream * stream * (0.55f + 0.25f * current) * (0.75f + 0.25f * breath))
                pixels[row * width + column] = mix(colour, deep, foot)
            }
        }
    }
}

private const val BREATHS = 4

/** Over what share of the height the light goes out above the text. */
private const val CALM_FADE = 0.2f

private const val TURN_STEPS = 1024
private val Turns = FloatArray(TURN_STEPS + 1) { sin(2.0 * PI * it / TURN_STEPS).toFloat() }

/** The sine of [t] whole turns, from a table: it is asked for tens of thousands of times a frame. */
private fun turn(t: Float): Float {
    val at = (t - floor(t)) * TURN_STEPS
    val step = at.toInt().coerceAtMost(TURN_STEPS - 1)
    return Turns[step] + (Turns[step + 1] - Turns[step]) * (at - step)
}

private fun smooth(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

private fun mix(from: Int, to: Int, share: Float): Int {
    val t = (share.coerceIn(0f, 1f) * 256f).toInt()
    if (t == 0) return from
    fun channel(shift: Int): Int {
        val a = from shr shift and 0xFF
        return a + ((((to shr shift and 0xFF) - a) * t) shr 8) shl shift
    }
    return 0xFF shl 24 or channel(16) or channel(8) or channel(0)
}

/** A canvas-side holder: one grid, matched to the size it is drawn at. */
internal class FluidPainter(private val seed: Float) {
    private var field: FluidField? = null

    fun DrawScope.draw(phase: Float, palette: FluidPalette, layout: FluidLayout) {
        val target = IntSize(size.width.roundToInt(), size.height.roundToInt())
        if (target.width <= 0 || target.height <= 0) return
        val scale = GRID / max(size.width, size.height)
        val columns = (size.width * scale).roundToInt().coerceAtLeast(2)
        val rows = (size.height * scale).roundToInt().coerceAtLeast(2)
        val field = field?.takeIf { it.width == columns && it.height == rows }
            ?: FluidField(columns, rows).also { field = it }
        field.paint(phase, seed, palette, layout)
        drawImage(imageBitmapOf(field.pixels, columns, rows), dstSize = target, filterQuality = FilterQuality.Low)
    }
}

/** Points along a card's longer side. */
private const val GRID = 56f

/** A card's fluid background. All it is given is read as it is drawn, so that a frame recomposes nothing. */
@Composable
internal fun FluidArt(
    palette: () -> FluidPalette,
    layout: DrawScope.() -> FluidLayout,
    seed: Float,
    phase: State<Float>,
    modifier: Modifier = Modifier,
) {
    val painter = remember(seed) { FluidPainter(seed) }
    val at by phase
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // A layer of its own, so that a frame redraws this picture and not the text on it.
    Canvas(modifier.graphicsLayer { if (rtl) scaleX = -1f }) {
        with(painter) { draw(at, palette(), layout()) }
    }
}

/** The same, held still: never asks for a frame. */
@Composable
internal fun StillFluid(palette: FluidPalette, layout: FluidLayout, seed: Float, modifier: Modifier = Modifier) =
    FluidArt({ palette }, { layout }, seed, StillPhase, modifier)

private val StillPhase = mutableFloatStateOf(0f)
