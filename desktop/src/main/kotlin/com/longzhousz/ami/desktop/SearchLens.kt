package com.longzhousz.ami.desktop

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.motion.DropOutline

@Composable
internal fun Modifier.searchLens(
    source: MutableInteractionSource,
    split: Boolean,
): Modifier {
    val ringColor = accent
    val focus = source.collectIsFocusedAsState()
    val join = animateFloatAsState(if (split) 0f else 1f, spring(.84f, 280f), label = "Search outline")
    return drawWithCache {
        val shape = DropOutline(size.width, size.height, 8.dp.toPx(), layoutDirection == LayoutDirection.Rtl)
        val outline = ActionOutline()
        val ring = Stroke(2.dp.toPx())
        val hairline = Stroke(1.dp.toPx())
        onDrawWithContent {
            val path = outline.path
            path.rewind()
            shape.trace(outline, join.value)
            clipPath(path) { this@onDrawWithContent.drawContent() }
            if (focus.value) {
                drawPath(path, ringColor, style = ring)
            } else {
                drawPath(path, ringColor.copy(.19f), style = hairline)
            }
        }
    }.liveLens(50.dp, GlassFinish.Search)
}

@Composable
internal fun ClearDraft(
    label: String,
    diameter: Dp = 42.dp,
    clear: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    val fill = accent
    IconButton(
        onClick = clear,
        modifier =
            Modifier
                .size(diameter)
                .pointerHoverIcon(PointerIcon.Hand)
                .onFocusChanged { focused = it.isFocused }
                .buttonFeedback(interaction, symbol = true)
                .drawBehind { if (focused) drawCircle(fill, radius = size.minDimension / 2f - 3.dp.toPx()) },
        interactionSource = interaction,
    ) {
        Icon(Icons.Rounded.Close, label, Modifier.size(17.dp), if (focused) ink else subtle)
    }
}
