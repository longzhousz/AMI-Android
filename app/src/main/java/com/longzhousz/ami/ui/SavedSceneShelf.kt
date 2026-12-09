package com.longzhousz.ami.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.longzhousz.ami.R
import com.longzhousz.ami.SceneController
import kotlinx.coroutines.launch

internal val LocalHomeSceneController = staticCompositionLocalOf<SceneController?> { null }

@Composable
internal fun homeScenesAvailable(): Boolean {
    val controller = LocalHomeSceneController.current ?: return false
    return controller.state
        .collectAsStateWithLifecycle()
        .value.saved
        .isNotEmpty()
}

internal fun sceneShelfFirstKey(
    show: Boolean,
    fallback: String?,
) = if (show) "saved-scenes" else fallback

internal fun LazyListScope.savedSceneItem(show: Boolean) {
    if (show) item("saved-scenes") { SavedSceneShelf() }
}

internal fun LazyGridScope.savedSceneItem(show: Boolean) {
    if (show) item("saved-scenes", span = { GridItemSpan(maxLineSpan) }) { SavedSceneShelf() }
}

@Composable
private fun SavedSceneShelf() {
    val controller = LocalHomeSceneController.current ?: return
    val state by controller.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var menu by rememberSaveable { mutableStateOf<String?>(null) }
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var remove by rememberSaveable { mutableStateOf<String?>(null) }
    var showError by rememberSaveable { mutableStateOf(false) }

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.saved.forEach { scene ->
            key(scene.id) {
                Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val label = stringResource(R.string.scene_home_play, scene.spec.name)
                        TextButton(
                            onClick = { scope.launch { showError = !controller.play(scene.id) } },
                            enabled = !state.busy,
                            modifier = Modifier.semantics { contentDescription = label },
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null)
                            Text(scene.spec.name, modifier = Modifier.widthIn(max = 220.dp))
                        }
                        Box {
                            IconButton({ menu = scene.id }, enabled = !state.busy) {
                                Icon(Icons.Rounded.MoreVert, stringResource(R.string.scene_home_manage, scene.spec.name))
                            }
                            DropdownMenu(menu == scene.id, { menu = null }) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.scene_home_edit)) }, onClick = {
                                    menu = null
                                    scope.launch { if (controller.edit(scene.id)) editor = scene.id else showError = true }
                                })
                                DropdownMenuItem(text = { Text(stringResource(R.string.scene_home_remove)) }, onClick = {
                                    menu = null
                                    remove = scene.id
                                })
                            }
                        }
                    }
                }
            }
        }
    }
    GlassDialogHost(editor != null && editor == state.draft?.id) {
        GlassAlertDialog({ editor = null }, title = { Text(stringResource(R.string.scene_home_edit)) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) { SceneDraftCard(controller) }
        }, confirmButton = {
            TextButton({ editor = null }) { Text(stringResource(R.string.scene_home_close)) }
        })
    }
    GlassDialogHost(state.saved.firstOrNull { it.id == remove }) { scene ->
        GlassAlertDialog({ remove = null }, title = { Text(stringResource(R.string.scene_home_confirm_remove, scene.spec.name)) }, confirmButton = {
            TextButton({
                remove = null
                scope.launch { showError = !controller.delete(scene.id) }
            }) { Text(stringResource(R.string.scene_home_remove)) }
        }, dismissButton = { TextButton({ remove = null }) { Text(stringResource(R.string.common_cancel)) } })
    }
    GlassDialogHost(state.error?.takeIf { showError }) { error ->
        GlassAlertDialog({ showError = false }, text = { Text(error) }, confirmButton = {
            TextButton({ showError = false }) { Text(stringResource(R.string.scene_home_close)) }
        })
    }
}
