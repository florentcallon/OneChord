package com.music.bitchord.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.model.Song
import com.music.bitchord.playback.flow.FlowMood
import com.music.bitchord.sharedui.resources.*
import com.music.bitchord.ui.FlowUiHost
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.components.thumbnailBorder
import com.music.bitchord.ui.haptics.HapticsSettings
import com.music.bitchord.ui.icons.BitChordIcons
import java.text.NumberFormat
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Where My Flow stands, as its card on Home tells it. */
enum class FlowStage { SIGNED_OUT, READY, STARTING, PLAYING, PAUSED, NOTHING_FOUND }

fun flowStage(
    signedIn: Boolean,
    /** The player's queue is a flow, and [playing] is about it. */
    queued: Boolean,
    playing: Boolean,
    starting: Boolean,
    nothingFound: Boolean,
): FlowStage = when {
    starting -> FlowStage.STARTING
    queued -> if (playing) FlowStage.PLAYING else FlowStage.PAUSED
    !signedIn -> FlowStage.SIGNED_OUT
    nothingFound -> FlowStage.NOTHING_FOUND
    else -> FlowStage.READY
}

/** What My Flow's card shows, and what its buttons do. */
@Immutable
data class FlowCardState(
    val stage: FlowStage,
    /** What the player is on, in the flow or not. */
    val song: Song?,
    /** Starts, resumes or pauses the flow. */
    val onToggle: () -> Unit,
    /** Opens the flow's list, once it is there. */
    val onOpen: () -> Unit,
    val onMood: (FlowMood) -> Unit,
    val onSignIn: () -> Unit,
)

/** The colours of [FlowControls], which sit on Home's card or on the player's artwork. */
@Immutable
internal class FlowColors(
    val ink: Color,
    /** On top of [ink]. */
    val onInk: Color,
    val muted: Color,
    /** Around the slider's thumb: what is behind it. */
    val ring: Color = Color.Transparent,
)

/** A mood's colours: a card a shade deeper than the app's own mood cards, for its small text, and the fluid that moves on it. */
@Immutable
internal class FlowTint(val background: Color, val line: Color, deep: Color, side: Color) {
    val fluid = FluidPalette(deep = deep, body = background, side = side, glow = line)
    val eyebrow: Color get() = lerp(line, Color.White, 0.5f)
    fun colors() = FlowColors(ink = Color.White, onInk = background, muted = Color.White.copy(alpha = 0.9f), ring = background)
}

internal val FlowMood.tint: FlowTint
    get() = when (this) {
        FlowMood.ALL -> FlowTint(Color(0xFF4B36C4), Color(0xFFBDB0FF), deep = Color(0xFF1E1466), side = Color(0xFF8E2AA8))
        FlowMood.CALM -> FlowTint(Color(0xFF0C5F97), Color(0xFF9ADBFF), deep = Color(0xFF06304F), side = Color(0xFF0B6B74))
        FlowMood.FOCUS -> FlowTint(Color(0xFF9C4A00), Color(0xFFFFD09A), deep = Color(0xFF4F2200), side = Color(0xFFA8322B))
        FlowMood.ENERGY -> FlowTint(Color(0xFF0E6E25), Color(0xFFC6F58C), deep = Color(0xFF063A1E), side = Color(0xFF466600))
        FlowMood.WORKOUT -> FlowTint(Color(0xFF4E6306), Color(0xFFE6FA94), deep = Color(0xFF283505), side = Color(0xFF1F6B2E))
        FlowMood.PARTY -> FlowTint(Color(0xFFA81A65), Color(0xFFFFB3DA), deep = Color(0xFF5A0B4A), side = Color(0xFF7A2BB5))
    }

private val CARD_PADDING = 16.dp
private val CardShape = RoundedCornerShape(12.dp)

/**
 * The first row of Home: what the flow is playing, and what it is asked for.
 * One of the app's own coloured cards, in the colour of the chosen mood.
 */
@Composable
internal fun FlowCard(state: FlowCardState, host: FlowUiHost) {
    val mood = FlowMood.of(host.mood.collectAsStateWithLifecycle().value)
    val tint = mood.tint
    val background by animateColorAsState(tint.background, tween(TINT_MS), label = "flowBackground")
    val line by animateColorAsState(tint.line, tween(TINT_MS), label = "flowLine")
    val deep by animateColorAsState(tint.fluid.deep, tween(TINT_MS), label = "flowDeep")
    val side by animateColorAsState(tint.fluid.side, tween(TINT_MS), label = "flowSide")
    val colors = FlowTint(background, line, deep, side).colors()
    Box(
        Modifier
            .padding(start = PAGE_GUTTER, end = PAGE_GUTTER, bottom = 26.dp)
            .clip(CardShape)
            .thumbnailBorder(CardShape),
    ) {
        FluidArt(
            palette = { FluidPalette(deep, background, side, line) },
            layout = { FluidLayout(streamAt = STREAM_TOP.toPx() / size.height, calmFrom = HEADER_TOP.toPx() / size.height, light = 1.5f) },
            seed = FLOW_SEED,
            // It breathes slower while the flow is quiet.
            phase = loopPhase(if (state.stage == FlowStage.PLAYING) PLAYING_PERIOD_MS else RESTING_PERIOD_MS),
            modifier = Modifier.matchParentSize(),
        )
        FlowCardContent(state, host, colors, tint.eyebrow)
    }
}

@Composable
private fun FlowCardContent(state: FlowCardState, host: FlowUiHost, colors: FlowColors, eyebrow: Color) {
    // Beside the button, large text would be left a few letters a line.
    val largeText = LocalDensity.current.isLargeText
    val open = stringResource(Res.string.flow_open_list)
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = CARD_PADDING),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(
            Modifier.clickable(
                enabled = state.stage != FlowStage.SIGNED_OUT,
                onClickLabel = open,
                role = Role.Button,
                onClick = state.onOpen,
            ),
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_logo),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 12.dp, end = 12.dp)
                    .height(15.dp)
                    .aspectRatio(730f / 484f),
            )
            Row(
                modifier = Modifier.padding(start = CARD_PADDING, end = CARD_PADDING, top = HEADER_TOP, bottom = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                FlowCaption(state, host, colors, eyebrow, Modifier.weight(1f))
                when {
                    state.stage != FlowStage.SIGNED_OUT -> PlayButton(state.stage, colors, state.onToggle)
                    !largeText -> SignInButton(colors, state.onSignIn)
                }
            }
        }
        if (state.stage != FlowStage.SIGNED_OUT) {
            FlowControls(host, state.onMood, colors, gutter = CARD_PADDING)
        } else if (largeText) {
            SignInButton(colors, state.onSignIn, Modifier.padding(horizontal = CARD_PADDING))
        }
    }
}

@Composable
private fun FlowCaption(state: FlowCardState, host: FlowUiHost, colors: FlowColors, eyebrow: Color, modifier: Modifier) {
    Column(modifier) {
        Text(
            text = stringResource(Res.string.top_pick_made_for_you),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 16.sp),
            color = eyebrow,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(Res.string.flow_title),
                style = MaterialTheme.typography.headlineLarge,
                color = colors.ink,
                modifier = Modifier.weight(1f, fill = false).semantics { heading() },
            )
            // As on the shelves whose heading opens a page.
            if (state.stage != FlowStage.SIGNED_OUT && !LocalDensity.current.isLargeText) {
                Icon(
                    imageVector = BitChordIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.muted,
                    modifier = Modifier.padding(start = 2.dp).size(24.dp),
                )
            }
        }
        val news = state.stage == FlowStage.STARTING || state.stage == FlowStage.NOTHING_FOUND
        Text(
            text = flowLine(state, host),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.muted,
            maxLines = if (state.stage == FlowStage.PLAYING || state.stage == FlowStage.PAUSED) 2 else Int.MAX_VALUE,
            overflow = TextOverflow.Ellipsis,
            modifier = if (news) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
        )
    }
}

/** The room the stream has to itself above the text. */
private val HEADER_TOP = 78.dp
private val STREAM_TOP = 24.dp
internal const val FLOW_SEED = 0.37f
private const val PLAYING_PERIOD_MS = 20_000
private const val RESTING_PERIOD_MS = 36_000
private const val TINT_MS = 450

private val Density.isLargeText get() = fontScale > 1.3f

/** How much of the ink an unchosen mood is filled with. */
internal const val PILL_ALPHA = 0.14f

@Composable
private fun flowLine(state: FlowCardState, host: FlowUiHost): String = when (state.stage) {
    FlowStage.SIGNED_OUT -> stringResource(Res.string.flow_sign_in)
    FlowStage.STARTING -> stringResource(
        if (state.song == null) Res.string.flow_preparing else Res.string.flow_preparing_meanwhile,
    )
    FlowStage.NOTHING_FOUND -> stringResource(Res.string.flow_nothing_found)
    FlowStage.PLAYING, FlowStage.PAUSED ->
        stringResource(Res.string.flow_now_playing, state.song?.title.orEmpty(), state.song?.artist.orEmpty())
    FlowStage.READY -> {
        val known by host.known.collectAsStateWithLifecycle()
        if (known == 0) {
            stringResource(Res.string.flow_endless)
        } else {
            pluralStringResource(Res.plurals.flow_endless_from, known, NumberFormat.getIntegerInstance().format(known))
        }
    }
}

@Composable
private fun SignInButton(colors: FlowColors, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(CircleShape)
            .background(colors.ink)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(Res.string.sign_in),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.W600),
            color = colors.onInk,
        )
    }
}

@Composable
private fun PlayButton(stage: FlowStage, colors: FlowColors, onClick: () -> Unit) {
    val label = stringResource(
        when (stage) {
            FlowStage.STARTING -> Res.string.flow_preparing
            FlowStage.PLAYING -> Res.string.flow_pause
            else -> Res.string.flow_play
        },
    )
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(CircleShape)
            .background(colors.ink)
            .clickable(enabled = stage != FlowStage.STARTING, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        if (stage == FlowStage.STARTING) {
            CircularProgressIndicator(Modifier.size(24.dp), color = colors.onInk, strokeWidth = 2.5.dp)
        } else {
            Icon(
                painter = painterResource(
                    if (stage == FlowStage.PLAYING) Res.drawable.ic_player_pause else Res.drawable.ic_player_play,
                ),
                contentDescription = null,
                tint = colors.onInk,
                modifier = Modifier.size(34.dp),
            )
        }
    }
}

/**
 * The moods, and the share of discoveries. Runs to both edges of its parent,
 * with [gutter] around what doesn't scroll.
 */
@Composable
internal fun FlowControls(
    host: FlowUiHost,
    onMood: (FlowMood) -> Unit,
    colors: FlowColors,
    gutter: Dp,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        MoodRow(host, onMood, colors, gutter)
        ShareSlider(host, colors, Modifier.padding(horizontal = gutter))
    }
}

@Composable
private fun MoodRow(host: FlowUiHost, onMood: (FlowMood) -> Unit, colors: FlowColors, gutter: Dp) {
    val chosen = FlowMood.of(host.mood.collectAsStateWithLifecycle().value)
    val haptics = LocalHapticFeedback.current
    LazyRow(
        state = rememberLazyListState(initialFirstVisibleItemIndex = chosen.ordinal),
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        contentPadding = PaddingValues(horizontal = gutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(FlowMood.entries) { mood ->
            MoodPill(stringResource(mood.label), mood == chosen, colors) {
                if (HapticsSettings.enabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onMood(mood)
            }
        }
    }
}

private val FlowMood.label: StringResource
    get() = when (this) {
        FlowMood.ALL -> Res.string.flow_mood_all
        FlowMood.CALM -> Res.string.flow_mood_calm
        FlowMood.FOCUS -> Res.string.flow_mood_focus
        FlowMood.ENERGY -> Res.string.flow_mood_energy
        FlowMood.WORKOUT -> Res.string.flow_mood_workout
        FlowMood.PARTY -> Res.string.flow_mood_party
    }

/** Drawn like Home's chips, in a taller area to touch. */
@Composable
private fun MoodPill(name: String, selected: Boolean, colors: FlowColors, onClick: () -> Unit) {
    val fill by animateColorAsState(if (selected) colors.ink else colors.ink.copy(alpha = PILL_ALPHA), label = "moodFill")
    val ink by animateColorAsState(if (selected) colors.onInk else colors.ink, label = "moodInk")
    val touches = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .selectable(selected, touches, indication = null, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .heightIn(min = 34.dp)
                .clip(CircleShape)
                .background(fill)
                .indication(touches, ripple())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = name, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
        }
    }
}

/** How many discoveries out of ten songs. Applied when it is let go of, since each change redraws the queue. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareSlider(host: FlowUiHost, colors: FlowColors, modifier: Modifier) {
    val share by host.share.collectAsStateWithLifecycle()
    var outOfTen by remember(share) { mutableFloatStateOf(share * 10) }
    val count = outOfTen.roundToInt()
    val said = when (count) {
        0 -> stringResource(Res.string.flow_only_known)
        10 -> stringResource(Res.string.flow_only_discoveries)
        else -> pluralStringResource(Res.plurals.flow_discoveries, count, count)
    }
    val name = stringResource(Res.string.flow_share)
    val style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp)
    val largeText = LocalDensity.current.isLargeText
    Column(modifier) {
        if (largeText) Text(said, style = style, color = colors.ink)
        Slider(
            value = outOfTen,
            onValueChange = { outOfTen = it },
            onValueChangeFinished = { host.setShare(outOfTen.roundToInt() / 10f) },
            valueRange = 0f..10f,
            steps = 9,
            thumb = {
                Box(Modifier.size(THUMB).background(colors.ring, CircleShape).padding(3.dp).background(colors.ink, CircleShape))
            },
            track = { ShareTrack(it.value / 10, colors) },
            modifier = Modifier
                .height(40.dp)
                .semantics {
                    contentDescription = name
                    stateDescription = said
                },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(Res.string.flow_known), style = style, color = colors.muted)
            if (!largeText) {
                Text(said, Modifier.weight(1f).padding(horizontal = 8.dp), colors.ink, textAlign = TextAlign.Center, style = style)
            }
            Text(stringResource(Res.string.flow_new), style = style, color = colors.muted)
        }
    }
}

private val THUMB = 22.dp

/** As thin as the player's own bar. The slider keeps half a thumb free at each end: the bar fills it. */
@Composable
private fun ShareTrack(fraction: Float, colors: FlowColors) {
    Canvas(Modifier.fillMaxWidth().height(7.dp)) {
        val end = THUMB.toPx() / 2
        val whole = size.width + 2 * end
        val filled = end + size.width * fraction
        val round = CornerRadius(size.height / 2)
        val from = if (layoutDirection == LayoutDirection.Rtl) whole - filled else 0f
        drawRoundRect(colors.ink.copy(alpha = 0.26f), Offset(-end, 0f), Size(whole, size.height), round)
        drawRoundRect(colors.ink, Offset(from - end, 0f), Size(filled, size.height), round)
    }
}
