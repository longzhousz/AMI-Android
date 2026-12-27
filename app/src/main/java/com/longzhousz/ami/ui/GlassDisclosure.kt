package com.longzhousz.ami.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility

@Composable
internal fun GlassDisclosure(
    expanded: Boolean,
    content: @Composable () -> Unit,
) {
    val duration = LocalAmiMotion.current.millis(220, 145)
    val focus = LocalFocusManager.current
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(expanded) {
        if (!expanded && hasFocus) focus.clearFocus(force = true)
    }
    AnimatedVisibility(
        visible = expanded,
        modifier =
            Modifier
                // After reversal, wait for a fresh press before accepting another gesture.
                .pointerInput(expanded) {
                    awaitPointerEventScope {
                        var waitingForNewPress = true
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.none { it.previousPressed }) waitingForNewPress = false
                            if (!expanded || waitingForNewPress) event.changes.forEach { it.consume() }
                        }
                    }
                }.onPreviewKeyEvent { !expanded }
                .onFocusChanged { hasFocus = it.hasFocus }
                .focusProperties { onEnter = { if (!expanded) cancelFocusChange() } }
                .focusGroup()
                .focusProperties { if (!expanded) canFocus = false }
                .then(if (expanded) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() }),
        enter = expandVertically(tween(duration), expandFrom = Alignment.Top) + fadeIn(tween(duration)),
        exit = shrinkVertically(tween(duration), shrinkTowards = Alignment.Top) + fadeOut(tween(duration)),
    ) { content() }
}
