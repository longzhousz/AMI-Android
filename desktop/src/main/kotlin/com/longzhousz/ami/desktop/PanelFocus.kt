package com.longzhousz.ami.desktop

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*

// The content stays mounted while a narrow window shows a panel above it.
@Composable
internal fun rememberPanelReturn(
    model: DesktopModel,
    covered: Boolean,
): FocusRequester {
    val content = remember { FocusRequester() }
    DisposableEffect(covered) {
        val saved = covered && content.saveFocusedChild()
        onDispose {
            if (saved && model.panel == null && !model.searchRequested && model.handoff == null && model.dialog == null) {
                content.restoreFocusedChild()
            }
        }
    }
    return content
}

// Follow the live focus order, including filtered queue rows. The zero-size
// boundaries wrap keyboard traversal without adding accessible buttons.
internal class PanelFocus {
    val close = FocusRequester()
    private val start = FocusRequester()
    private val end = FocusRequester()
    private var inside = false
    private var atStart = false
    private var atEnd = false
    private var attached = false

    fun tab(
        event: KeyEvent,
        manager: FocusManager,
    ): Boolean {
        if (!attached || event.type != KeyEventType.KeyDown || event.key != Key.Tab || event.isAltPressed || event.isCtrlPressed) return false
        val reverse = event.isShiftPressed
        val direction = if (reverse) FocusDirection.Previous else FocusDirection.Next
        if (inside) manager.moveFocus(direction)
        if (!inside || atStart || atEnd) {
            val from = if (reverse) end else start
            if (from.requestFocus()) manager.moveFocus(direction)
        }
        return true
    }

    @Composable
    fun Start() {
        DisposableEffect(this) {
            attached = true
            onDispose { attached = false }
        }
        Spacer(Modifier.focusRequester(start).onFocusChanged { atStart = it.isFocused }.focusTarget())
    }

    @Composable
    fun End() {
        Spacer(Modifier.focusRequester(end).onFocusChanged { atEnd = it.isFocused }.focusTarget())
    }

    fun group() = Modifier.onFocusChanged { inside = it.hasFocus }.focusGroup()
}
