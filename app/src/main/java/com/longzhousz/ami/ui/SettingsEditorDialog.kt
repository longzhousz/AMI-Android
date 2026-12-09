package com.longzhousz.ami.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun SettingsEditorDialog(
    dismiss: () -> Unit,
    title: String,
    editing: Boolean,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
    keepActionsWithKeyboard: Boolean = false,
    text: @Composable (compact: Boolean) -> Unit,
) {
    val onDismiss = glassDialogDismiss(dismiss)
    DialogGlassPanel(RoundedCornerShape(28.dp), Modifier.glassDialogMotion()) { glass ->
        Dialog(onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            var bounds by remember { mutableStateOf<Rect?>(null) }
            val close by rememberUpdatedState(onDismiss)
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { if (bounds?.contains(it) == false) close() } },
                contentAlignment = Alignment.Center,
            ) {
                BoxWithConstraints(Modifier.safeDrawingPadding().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                    val compact = editing && keyboardOpen && maxHeight < 240.dp
                    Column(
                        Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .then(glass)
                            .onGloballyPositioned { bounds = it.boundsInRoot() }
                            .semantics { paneTitle = title }
                            .padding(horizontal = if (compact) 12.dp else 24.dp, vertical = if (compact) 4.dp else 24.dp),
                    ) {
                        if (!compact) {
                            Text(title, style = MaterialTheme.typography.headlineSmall)
                            Spacer(Modifier.height(16.dp))
                        }
                        Box(Modifier.weight(1f, fill = false)) { text(compact) }
                        if (!compact || keepActionsWithKeyboard) {
                            Spacer(Modifier.height(if (compact) 4.dp else 16.dp))
                            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                                dismissButton()
                                confirmButton()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ModelIdField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    compact: Boolean,
    onFocus: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    hint: String? = null,
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    OutlinedTextField(
        value,
        onValueChange,
        modifier.fillMaxWidth().onFocusChanged { onFocus(it.isFocused) }.then(if (compact) Modifier.semantics { contentDescription = label } else Modifier),
        label =
            if (compact) {
                null
            } else {
                { Text(label) }
            },
        trailingIcon = { GlassFieldClearButton(value.isNotEmpty(), "清空模型 ID") { onValueChange("") } },
        shape = GlassFieldShape,
        colors = glassFieldColors(),
        singleLine = true,
        isError = isError,
        supportingText =
            if (!compact && hint != null) {
                { Text(hint) }
            } else {
                null
            },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions =
            KeyboardActions(onDone = {
                keyboard?.hide()
                focus.clearFocus()
            }),
    )
}
