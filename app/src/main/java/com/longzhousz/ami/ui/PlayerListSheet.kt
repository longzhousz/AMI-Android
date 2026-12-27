package com.longzhousz.ami.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Each dialog owns its backdrop. Never share a GraphicsLayer across player windows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerListSheet(
    tag: String,
    cover: String?,
    onDismiss: () -> Unit,
    snackbar: SnackbarHostState? = null,
    content: @Composable (close: () -> Unit, closing: Boolean) -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    val close = {
        if (!closing) {
            closing = true
            scope.launch { sheet.hide() }.invokeOnCompletion {
                closing = false
                if (!sheet.isVisible) onDismiss()
            }
        }
        Unit
    }
    MaterialTheme(colorScheme = PlayerColors) {
        ModalBottomSheet(
            onDismiss,
            sheetState = sheet,
            dragHandle = null,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            containerColor = PlayerColors.surface,
            contentColor = Color.White,
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                GlassBackdropHost(
                    Modifier.fillMaxWidth().height((maxHeight * .82f).coerceAtMost(640.dp)).testTag("$tag-surface"),
                    background = {
                        CompositionLocalProvider(LocalVisualsActive provides false) { PlayerBackdrop(cover, dark = true) }
                    },
                ) {
                    Column(Modifier.fillMaxSize()) {
                        BottomSheetDefaults.DragHandle(
                            Modifier.align(Alignment.CenterHorizontally).testTag("$tag-drag-handle"),
                            color = Color.White.copy(alpha = .3f),
                        )
                        content(close, closing)
                    }
                    if (snackbar != null) GlassSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
                }
            }
        }
    }
}
