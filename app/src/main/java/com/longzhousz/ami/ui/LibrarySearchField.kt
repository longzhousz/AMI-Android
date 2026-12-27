package com.longzhousz.ami.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.R
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole
import com.longzhousz.ami.motion.DropOutline

@Composable
internal fun Transition<Boolean>.LibrarySearchExpansion(content: @Composable () -> Unit) {
    val motion = LocalAmiMotion.current
    val open = motion.millis(360, 250)
    val close = motion.millis(280, 200)
    AnimatedVisibility(
        visible = { it },
        enter = fadeIn(tween(open)) + expandVertically(tween(open), expandFrom = Alignment.Top),
        exit = fadeOut(tween(close)) + shrinkVertically(tween(close), shrinkTowards = Alignment.Top),
    ) { content() }
}

private val ClearGap = 8.dp

private fun Modifier.searchOutline(
    merged: State<Float>,
    focus: Boolean,
    border: Color,
) = drawWithCache {
    val shape = DropOutline(size.width, size.height, ClearGap.toPx(), layoutDirection == LayoutDirection.Rtl)
    val outline = ActionOutline()
    val stroke = Stroke(if (focus) 2.dp.toPx() else 1.dp.toPx())
    onDrawWithContent {
        val path = outline.path
        path.rewind()
        shape.trace(outline, merged.value)
        clipPath(path) { this@onDrawWithContent.drawContent() }
        drawPath(path, border, style = stroke)
    }
}

@Composable
internal fun LibrarySearchField(
    query: String,
    onQuery: (String) -> Unit,
    focus: FocusRequester,
    placeholder: String,
    tag: String,
    modifier: Modifier = Modifier,
    onClear: () -> Unit = { onQuery("") },
    clearDescription: String = stringResource(R.string.library_search_clear),
    onSubmit: () -> Unit,
) {
    ReadableGlassContent {
        val interaction = remember { MutableInteractionSource() }
        val focused by interaction.collectIsFocusedAsState()
        val colors = glassFieldColors()
        val type = MaterialTheme.typography.bodyLarge
        val lineHeight = with(LocalDensity.current) { type.lineHeight.toDp() }
        val filled = query.isNotEmpty()
        val merged = animateFloatAsState(if (filled) 0f else 1f, LocalAmiMotion.current.springSpec(.84f, 280f, 500f), label = "Clear search")
        val diameter = maxOf(48.dp, lineHeight + 12.dp)
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            modifier =
                modifier
                    .fillMaxWidth()
                    .searchOutline(merged, focused, if (focused) colors.focusedIndicatorColor else colors.unfocusedIndicatorColor)
                    .liquidGlass(CircleShape, ExperienceSurfaceRole.Panel)
                    .focusRequester(focus)
                    .testTag(tag),
            singleLine = true,
            textStyle = type.copy(color = if (focused) colors.focusedTextColor else colors.unfocusedTextColor),
            cursorBrush = SolidColor(colors.cursorColor),
            interactionSource = interaction,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            decorationBox = { editor ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 14.dp, end = if (filled) 0.dp else 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Scope belongs to the decoration so Android can navigate the editor's actual text.
                    val scope = if (query.isEmpty()) Modifier else Modifier.semantics { contentDescription = placeholder }
                    Icon(Icons.Rounded.Search, null, scope.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f).padding(vertical = 6.dp).heightIn(min = lineHeight), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(placeholder, style = type, color = colors.unfocusedPlaceholderColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        editor()
                    }
                    if (filled) {
                        Spacer(Modifier.width(ClearGap + 12.dp))
                        // Remove the target as soon as the draft is cleared. Only the glass animates back.
                        IconButton(
                            onClick = {
                                focus.requestFocus()
                                onClear()
                            },
                            modifier = Modifier.size(diameter),
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                clearDescription,
                                Modifier.size(19.dp).graphicsLayer {
                                    alpha = (1f - merged.value).coerceIn(0f, 1f)
                                    scaleX = .6f + .4f * alpha
                                    scaleY = scaleX
                                },
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            },
        )
    }
}

@Composable
internal fun LibraryOnlineSearchAction(
    tag: String,
    onClick: () -> Unit,
) {
    GlassButton(onClick, Modifier.padding(start = 24.dp, bottom = 6.dp).testTag(tag)) {
        Text(stringResource(R.string.music_search_online))
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
    }
}
