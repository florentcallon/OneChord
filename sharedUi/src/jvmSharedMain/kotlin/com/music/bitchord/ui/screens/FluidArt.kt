package com.music.bitchord.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The living colour behind Home's drawn cards: large soft shapes sliding over
 * one another, and a stream of light that winds across them and breathes.
 *
 * It is worked out on a grid of a couple of thousand points and stretched to the
 * card, and the stretch is what makes it blurred. So it costs next to nothing
 * and needs no blur effect, which Android only has since version 12.
 */
@Immutable
internal data class FluidPalette(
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
internal data class FluidLayout(
    /** The middle of the stream. */
    val streamAt: Float,
    /** From here down, no light: there is text on it. */
    val calmFrom: Float = 1f,
    /** How far the foot sinks into the deep colour. */
    val foot: Float = 0f,
    /** How bright the stream gets. */
    val light: Float = 1f,
)

/** One picture of the fluid. */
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

/** What a picture of the fluid is of, but for the moment it was taken. */
private data class FluidSubject(
    val columns: Int,
    val rows: Int,
    val seed: Float,
    val palette: FluidPalette,
    val layout: FluidLayout,
)

private class FluidPicture(val subject: FluidSubject, val phase: Float, val image: ImageBitmap)

private fun FluidSubject.at(phase: Float): FluidPicture {
    val field = FluidField(columns, rows)
    field.paint(phase, seed, palette, layout)
    return FluidPicture(this, phase, imageBitmapOf(field.pixels, columns, rows))
}

/**
 * The last picture of each card, so that coming back to a page shows its cards
 * as they were left instead of working them all out while the page opens. A
 * few kilobytes each. Main thread only.
 */
private object LastPictures {
    private val byCard = object : LinkedHashMap<Triple<Float, Int, Int>, FluidPicture>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Triple<Float, Int, Int>, FluidPicture>) = size > 64
    }

    /** The one kept for [subject]'s card, if its colours haven't changed since. */
    fun of(subject: FluidSubject): FluidPicture? = byCard[subject.card]?.takeIf { it.subject == subject }

    fun keep(picture: FluidPicture) {
        byCard[picture.subject.card] = picture
    }

    private val FluidSubject.card get() = Triple(seed, columns, rows)
}

/**
 * One card's pictures. Each is worked out off the main thread and shown on the
 * beat after; only a card that has never been drawn, or whose colours are
 * changing, has its picture made as it is drawn.
 */
private class FluidPainter(private val seed: Float) {
    private var shown by mutableStateOf<FluidPicture?>(null)
    private var next: FluidPicture? = null
    private var drawn: FluidPicture? = null
    private var painting: Job? = null

    /** Where the loop was when this card was last seen. */
    val phase: Float get() = drawn?.phase ?: 0f

    fun beat(phase: Float, scope: CoroutineScope) {
        next?.let { shown = it }
        next = null
        val subject = drawn?.subject ?: return
        if (painting?.isActive == true) return
        painting = scope.launch { next = withContext(Dispatchers.Default) { subject.at(phase) } }
    }

    fun DrawScope.draw(palette: FluidPalette, layout: FluidLayout) {
        val target = IntSize(size.width.roundToInt(), size.height.roundToInt())
        if (target.width <= 0 || target.height <= 0) return
        val scale = GRID / max(size.width, size.height)
        val columns = (size.width * scale).roundToInt().coerceAtLeast(2)
        val rows = (size.height * scale).roundToInt().coerceAtLeast(2)
        val subject = FluidSubject(columns, rows, seed, palette, layout)
        val picture = shown?.takeIf { it.subject == subject }
            ?: drawn?.takeIf { it.subject == subject }
            ?: LastPictures.of(subject)
            ?: subject.at(phase)
        if (picture !== drawn) {
            drawn = picture
            LastPictures.keep(picture)
        }
        drawImage(picture.image, dstSize = target, filterQuality = FilterQuality.Low)
    }
}

/** Points along a card's longer side. */
private const val GRID = 56f

/** Fifteen pictures a second: plenty for soft shapes that take ten to cross a card. */
private const val FLUID_BEAT_MS = 2 * ARTWORK_BEAT_MS

/** A card's fluid background. All it is given is read as it is drawn, so that a frame recomposes nothing. */
@Composable
internal fun FluidArt(
    palette: () -> FluidPalette,
    layout: DrawScope.() -> FluidLayout,
    seed: Float,
    /** How long the loop lasts, or null for a card that holds still and never asks for a frame. */
    periodMs: Int?,
    modifier: Modifier = Modifier,
) {
    val painter = remember(seed) { FluidPainter(seed) }
    if (periodMs != null) {
        val scope = rememberCoroutineScope()
        ArtworkLoop(periodMs, FLUID_BEAT_MS, { painter.phase }) { painter.beat(it, scope) }
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // A layer of its own, so that a frame redraws this picture and not the text on it.
    Canvas(modifier.graphicsLayer { if (rtl) scaleX = -1f }) {
        with(painter) { draw(palette(), layout()) }
    }
}
