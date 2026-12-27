package com.longzhousz.ami.desktop

import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Two equal messages may arrive at different times. Only their own timers can dismiss them. */
internal class Notice(
    val text: String,
)

@Composable
internal fun PlayerNotices(
    message: Notice?,
    inspected: Int?,
    stop: () -> Unit,
    dismiss: (Notice) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.widthIn(max = 500.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Keep Stop at a stable distance from the transport even as messages come and go.
        AnimatedContent(
            targetState = message,
            transitionSpec = {
                val pivot = TransformOrigin(.5f, 1f)
                val enter = fadeIn(tween(120)) + scaleIn(spring(.72f, 330f), .86f, pivot) + slideInVertically(spring(.76f, 380f)) { if (inspected == null) it / 2 else 0 }
                val exit = fadeOut(tween(105)) + scaleOut(tween(145), .95f, pivot)
                enter togetherWith exit using SizeTransform(clip = false) { _, _ -> tween(185) }
            },
            contentAlignment = Alignment.BottomCenter,
        ) { item ->
            if (item != null) NoticeBubble(item, item === message, dismiss)
        }
        if (inspected != null) {
            Row(
                Modifier
                    .liveLens(24.dp, GlassFinish.Search)
                    .padding(start = 18.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Label(if (inspected == 0) desktopText("scan.check") else desktopText("scan.files").format(inspected))
                TextButton(onClick = stop) { Text(desktopText("scan.stop")) }
            }
        }
    }
}

@Composable
private fun NoticeBubble(
    item: Notice,
    current: Boolean,
    dismiss: (Notice) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hover by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val label = desktopText("notice.dismiss")
    if (current && !hover && !focused) {
        LaunchedEffect(item) {
            delay(3600L)
            dismiss(item)
        }
    }
    val action =
        if (current) {
            Modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .pointerHoverIcon(PointerIcon.Hand)
                .focusRing(source, RoundedCornerShape(22.dp))
                .clickable(source, indication = null, role = Role.Button, onClickLabel = label) { dismiss(item) }
        } else {
            Modifier.clearAndSetSemantics {}
        }
    Row(
        Modifier
            .liveLens(22.dp, GlassFinish.Search)
            .then(action)
            .heightIn(min = 46.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.Info, null, Modifier.size(18.dp), subtle)
        Text(item.text, Modifier.weight(1f, fill = false), color = Color.White, fontSize = 14.sp)
        Icon(Icons.Rounded.Close, null, Modifier.size(16.dp), subtle)
    }
}
