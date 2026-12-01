package com.longzhousz.ami.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.staticCompositionLocalOf

internal val LocalNativeLibraryHeader = staticCompositionLocalOf<MutableState<Boolean>?> { null }

/** Only the active native library toolbar reports; a departing collection cannot describe the next page. */
@Composable
internal fun ReportNativeLibraryHeader(visible: Boolean) {
    val presence = LocalNativeLibraryHeader.current ?: return
    DisposableEffect(presence, visible) {
        presence.value = visible
        onDispose { presence.value = false }
    }
}
