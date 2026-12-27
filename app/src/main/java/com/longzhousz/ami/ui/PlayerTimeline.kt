package com.longzhousz.ami.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.longzhousz.ami.R
import com.longzhousz.ami.core.LyricLine
import com.longzhousz.ami.core.Lyrics
import com.longzhousz.ami.core.durationLabel
import com.longzhousz.ami.core.lyricTargets
import com.longzhousz.ami.core.relativeSeekTarget
import kotlin.math.abs
import kotlin.math.roundToInt

/** Frame-clock reads stop here: artwork, buttons and the library never observe each tick. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerTimeline(
    songId: String,
    duration: Long,
    buffering: Boolean,
    position: () -> Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    seekEnabled: Boolean = true,
    previewLines: List<LyricLine> = emptyList(),
    currentIndex: Int? = null,
) = key(songId, currentIndex, duration, seekEnabled) {
    // Own Slider's internal drag state as well as the preview for this occurrence.
    val enabled = duration > 0 && seekEnabled
    var seeking by remember { mutableStateOf<Float?>(null) }
    var origin by remember { mutableLongStateOf(0L) }
    val interaction = remember { MutableInteractionSource() }
    val dragged by interaction.collectIsDraggedAsState()
    val focused by interaction.collectIsFocusedAsState()
    var pressed by remember { mutableStateOf(false) }
    val rail = rememberLayerBackdrop()
    val lensBackdrop = rememberGlassBackdropOver(LocalGlassBackdrop.current, rail)
    val end = duration.coerceAtLeast(1).toFloat()
    var railWidth by remember { mutableIntStateOf(0) }
    val displayed = (seeking ?: timelinePosition(position, duration, railWidth, pressed || focused || dragged).toFloat()).coerceIn(0f, end)
    val steps = if (enabled) Modifier.seekSteps(duration, position, onSeek, previewLines) else Modifier
    val fraction = displayed / end
    val dragFraction = if (dragged) fraction else null
    Column {
        Slider(
            value = displayed,
            onValueChange = {
                if (seeking == null) origin = position().coerceIn(0L, duration)
                seeking = it
            },
            onValueChangeFinished = {
                // A cancelled drag may finish before our pointer observer sees cancellation.
                // Only a real up reaches the initial pass first. Non-touch actions never press.
                if (enabled && !pressed) seeking?.toLong()?.coerceIn(0L, duration)?.let(onSeek)
                seeking = null
            },
            valueRange = 0f..end,
            enabled = enabled,
            interactionSource = interaction,
            thumb = { SeekLens(lensBackdrop, enabled, focused, dragged || pressed, dragFraction) },
            track = {
                // Capture the complete uninterrupted rail. Slider places the thumb above it.
                Box(Modifier.fillMaxWidth().height(48.dp).layerBackdrop(rail), contentAlignment = Alignment.CenterStart) {
                    val track = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
                    Spacer(track.onSizeChanged { railWidth = it.width }.progressRail(enabled, fraction))
                }
            },
            modifier =
                modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("playback-seek")
                    .then(steps)
                    .observeSeekPress(enabled, onCancel = { seeking = null }) { pressed = it },
        )
        val elapsed = displayed.toLong()
        val preview = if (seeking != null) seekPreview(previewLines, elapsed, origin) else null
        TimelineLabels(elapsed / 1000, duration, buffering, preview)
    }
}

@Composable
private fun SeekLens(
    backdrop: Backdrop,
    enabled: Boolean,
    focused: Boolean,
    active: Boolean,
    dragFraction: Float?,
) {
    val motion = LocalAmiMotion.current
    val pressure = animateFloatAsState(if (motion.enabled && active) 1f else 0f, motion.springSpec(.82f, 560f, 890f), label = "seek-lens")
    Box(Modifier.size(40.dp, 48.dp), contentAlignment = Alignment.Center) {
        val amount = pressure.value.coerceIn(0f, 1f)
        // The distance from a damped follower grows with drag speed and decays
        // when the finger pauses. Only the lens changes shape, never the input.
        val stretch =
            if (dragFraction != null && motion.enabled) {
                val follower by animateFloatAsState(dragFraction, motion.springSpec(1f, 600f, 900f), label = "seek-motion")
                1f + (abs(dragFraction - follower) * 3f).coerceAtMost(.18f)
            } else {
                1f
            }
        CompositionLocalProvider(LocalInsideGlass provides false) {
            Box(
                Modifier
                    .requiredSize((16.dp + 24.dp * amount) * stretch, (13.dp + 13.dp * amount) / stretch)
                    .liquidGlass(CircleShape, backdrop = backdrop, lensMotion = { pressure.value.coerceIn(0f, 1f) })
                    .background(Color.White.copy(alpha = if (enabled) .82f * (1f - amount) else .28f), CircleShape)
                    .then(if (focused) Modifier.border(2.dp, Color.White, CircleShape) else Modifier)
                    .testTag("playback-seek-lens"),
            )
        }
    }
}

/** A stationary thumb only needs a new layout when its pixel or elapsed label changes.
 * Touch, keyboard and screen readers always use the exact live position. */
private class SliderPixel(
    private val duration: Long,
    private val width: Int,
) : SnapshotMutationPolicy<Long> {
    private fun pixel(ms: Long) = (width * (ms.toFloat() / duration)).roundToInt()

    override fun equivalent(
        a: Long,
        b: Long,
    ): Boolean {
        if (a == 0L || b == 0L || a == duration || b == duration) return a == b
        return a / 1000 == b / 1000 && pixel(a) == pixel(b)
    }
}

@Composable
private fun timelinePosition(
    position: () -> Long,
    duration: Long,
    width: Int,
    interacting: Boolean,
): Long {
    val exploring by rememberTouchExplorationEnabled()
    if (interacting || exploring || width <= 0 || duration <= 0) return position()
    val playback by remember(position, duration, width) { derivedStateOf(SliderPixel(duration, width), position) }
    return playback
}

/** Updating the fill only invalidates drawing, not the width of a child layout. */
private fun Modifier.progressRail(
    enabled: Boolean,
    fraction: Float,
): Modifier =
    drawBehind {
        drawRect(Color.White.copy(alpha = if (enabled) .24f else .12f))
        val width = size.width * fraction
        val left = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
        drawRect(Color(0xFF81BDFF).copy(alpha = if (enabled) 1f else .38f), Offset(left, 0f), Size(width, size.height))
    }

/** Open the lens on initial contact without consuming Slider's drag or tap. */
private fun Modifier.observeSeekPress(
    enabled: Boolean,
    onCancel: () -> Unit,
    pressed: (Boolean) -> Unit,
): Modifier =
    pointerInput(enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            pressed(true)
            var released = false
            try {
                while (true) {
                    val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                    if (changes.none { it.pressed }) {
                        released = changes.any { it.changedToUp() }
                        break
                    }
                }
            } finally {
                // A consumed synthetic up can also arrive before the finish callback.
                if (!released) onCancel()
                pressed(false)
            }
        }
    }

/** Only the target moves during a drag. Keep its distance relative to the initial touch. */
@Composable
private fun seekPreview(
    lines: List<LyricLine>,
    target: Long,
    origin: Long,
): String {
    val delta = target - origin
    val label = if (delta < 0) R.string.player_seek_delta_back else R.string.player_seek_delta_forward
    val seconds = abs(delta) / 1000
    val lyric = lines.getOrNull(Lyrics.active(lines, target))?.text
    val resources = LocalResources.current
    return remember(LocalConfiguration.current, label, seconds, lyric) {
        val change = resources.getString(label, durationLabel(seconds * 1000))
        if (lyric.isNullOrBlank()) change else resources.getString(R.string.player_seek_preview, change, lyric)
    }
}

@Composable
private fun TimelineLabels(
    elapsedSeconds: Long,
    duration: Long,
    buffering: Boolean,
    preview: String?,
) {
    val color = lerp(MaterialTheme.colorScheme.onSurfaceVariant, MaterialTheme.colorScheme.onSurface, .8f)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(remember(elapsedSeconds) { durationLabel(elapsedSeconds * 1000) }, fontSize = 11.sp, color = color)
        val middle = Modifier.weight(1f)
        if (preview != null || buffering) {
            Text(
                preview ?: stringResource(R.string.player_buffering),
                middle.padding(horizontal = 8.dp),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 10.sp,
                color = color,
            )
        } else {
            Spacer(middle)
        }
        Text(remember(duration) { durationLabel(duration) }, fontSize = 11.sp, color = color)
    }
}

private const val STEP_SECONDS = 15

@Composable
private fun Modifier.seekSteps(
    duration: Long,
    position: () -> Long,
    seek: (Long) -> Unit,
    lines: List<LyricLine>,
): Modifier {
    val resources = LocalResources.current
    return remember(this, duration, position, seek, lines, LocalConfiguration.current) {
        fun go(target: Long?): Boolean {
            if (target == null) return false
            seek(target)
            return true
        }

        fun step(offset: Long) = go(relativeSeekTarget(position(), duration, offset))

        val actions =
            buildList {
                add(CustomAccessibilityAction(resources.getString(R.string.player_rewind, STEP_SECONDS)) { step(-STEP_SECONDS * 1000L) })
                add(CustomAccessibilityAction(resources.getString(R.string.player_fast_forward, STEP_SECONDS)) { step(STEP_SECONDS * 1000L) })
                if (lines.firstOrNull()?.time != null) {
                    add(CustomAccessibilityAction(resources.getString(R.string.player_previous_line)) { go(lyricTargets(lines, position(), duration)?.previous) })
                    add(CustomAccessibilityAction(resources.getString(R.string.player_next_line)) { go(lyricTargets(lines, position(), duration)?.next) })
                }
            }
        semantics { customActions = actions }
    }
}
