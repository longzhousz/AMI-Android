package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

// Only the playback strip and mini player handle the wheel. Scrolling a page
// over the settings slider must continue to scroll the page.
internal fun Modifier.volumeWheel(model: DesktopModel): Modifier =
    pointerInput(model) {
        awaitPointerEventScope {
            // Precision touchpads may need several events to leave 0%.
            var remainder = 0f
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Exit || event.buttons.isPrimaryPressed) remainder = 0f
                if (event.type != PointerEventType.Scroll || event.buttons.isPrimaryPressed) continue
                val change = event.changes.firstOrNull { !it.isConsumed } ?: continue
                val delta = change.scrollDelta.y
                if (!delta.isFinite() || delta == 0f) continue
                val start = if (model.options.muted) remainder else model.volume
                val level = start - delta.coerceIn(-1f, 1f) * .05f
                model.adjustVolume(level)
                remainder = if (model.options.muted) level.coerceAtLeast(0f) else 0f
                change.consume()
            }
        }
    }

@Composable
internal fun MuteButton(
    model: DesktopModel,
    inlineLevel: Boolean = false,
) {
    val muted = model.options.muted
    val level = model.options.volumeLabel
    val input = if (inlineLevel) Modifier else Modifier.volumeWheel(model)
    Box {
        Symbol(
            if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
            desktopText(if (muted) "audio.restore" else "audio.mute"),
            muted,
            input.semantics { stateDescription = level },
            action = model::toggleMute,
        )
        if (!inlineLevel) VolumeBadge(level)
    }
}

@Composable
private fun BoxScope.VolumeBadge(level: String) {
    var visible by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(level)
    LaunchedEffect(Unit) {
        snapshotFlow { latest }.drop(1).collectLatest {
            visible = true
            delay(1400)
            visible = false
        }
    }
    // Use the existing space above the speaker. Never move the slider,
    // cover the mute action, or create a second accessible control.
    Box(Modifier.matchParentSize().offset(y = (-30).dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visible,
            enter = fadeIn(tween(85)) + scaleIn(spring(.73f, 490f), .68f, TransformOrigin(.5f, 1f)),
            exit = fadeOut(tween(115)) + scaleOut(tween(130), .8f, TransformOrigin(.5f, 1f)),
        ) {
            Box(Modifier.requiredSize(48.dp, 22.dp).liveLens(11.dp, GlassFinish.Search), contentAlignment = Alignment.Center) {
                Text(level, fontSize = 12.sp, maxLines = 1, color = accent)
            }
        }
    }
}
