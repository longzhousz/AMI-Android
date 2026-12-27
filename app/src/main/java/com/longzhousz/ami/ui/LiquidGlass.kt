package com.longzhousz.ami.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.shadow.Shadow
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole

internal val LocalGlassBackdrop = staticCompositionLocalOf<Backdrop?> { null }

// A native window can sample the finished page, including its text and artwork.
internal val LocalWindowGlassBackdrop = staticCompositionLocalOf<GlassLayer?> { null }
internal val LocalInsideGlass = staticCompositionLocalOf { false }
internal val LocalVisualsActive = compositionLocalOf { true }
internal val ColorScheme.isDark: Boolean get() = surface.luminance() < .5f

@Stable
internal class GlassLayer(
    private val layer: LayerBackdrop,
    private val popupBackground: GlassLayer?,
    backdrop: Backdrop,
) : Backdrop by backdrop {
    private var sourceCoordinates by mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy())

    fun capture(modifier: Modifier): Modifier = modifier.layerBackdrop(layer).onGloballyPositioned { sourceCoordinates = it }

    // A native DropdownMenu starts a new window. Align its sample to the source on screen.
    val inPopup: Backdrop =
        object : Backdrop {
            override val isCoordinatesDependent = true

            override fun DrawScope.drawBackdrop(
                density: Density,
                coordinates: LayoutCoordinates?,
                layerBlock: (GraphicsLayerScope.() -> Unit)?,
            ) {
                if (coordinates?.isAttached != true) return
                val screen = coordinates.localToScreen(Offset.Zero)
                if (!screen.isSpecified) return
                with(this@GlassLayer) { drawAt(screen) }
            }
        }

    private fun DrawScope.drawAt(screen: Offset) {
        popupBackground?.let { with(it) { drawAt(screen) } }
        val source = sourceCoordinates?.takeIf { it.isAttached } ?: return
        val offset = source.screenToLocal(screen)
        if (offset.isSpecified) translate(-offset.x, -offset.y) { drawLayer(layer.graphicsLayer) }
    }
}

/** Fill transparent shelf pixels with the page behind them before the glass blurs either layer. */
@Composable internal fun rememberGlassBackdropOver(
    background: Backdrop?,
    foreground: Backdrop,
): Backdrop = if (background == null) foreground else rememberCombinedBackdrop(background, foreground)

@Composable internal fun rememberGlassLayer(
    popupBackground: GlassLayer? = null,
    includeBackgroundInWindow: Boolean = false,
): GlassLayer {
    val layer = rememberLayerBackdrop()
    val backdrop = if (includeBackgroundInWindow) rememberGlassBackdropOver(popupBackground, layer) else layer
    return remember(layer, popupBackground, backdrop) { GlassLayer(layer, popupBackground, backdrop) }
}

/** Only the background is captured here. Glass children never sample their own output. */
@Composable internal fun GlassBackdropHost(
    modifier: Modifier = Modifier,
    background: @Composable () -> Unit = { GlassCanvas() },
    content: @Composable BoxScope.() -> Unit,
) {
    val backdrop = rememberGlassLayer()
    Box(modifier) {
        Box(backdrop.capture(Modifier.matchParentSize())) { background() }
        CompositionLocalProvider(
            LocalGlassBackdrop provides backdrop,
            LocalInsideGlass provides false,
            LocalContentColor provides MaterialTheme.colorScheme.onSurface,
        ) { content() }
    }
}

@Composable internal fun GlassCanvas() {
    val colors = MaterialTheme.colorScheme
    val wash = if (colors.isDark) .17f else .13f
    Canvas(Modifier.fillMaxSize()) {
        drawRect(colors.background)
        drawRect(
            Brush.radialGradient(
                listOf(colors.primary.copy(alpha = wash), Color.Transparent),
                center = Offset(size.width * .04f, size.height * .12f),
                radius = size.maxDimension * .68f,
            ),
        )
        drawRect(
            Brush.radialGradient(
                listOf(colors.tertiary.copy(alpha = wash), Color.Transparent),
                center = Offset(size.width, size.height * .9f),
                radius = size.maxDimension * .62f,
            ),
        )
    }
}

/** An independent window samples the same screen position, including when opened from another popup. */
@Composable internal fun popupGlassBackdrop(): Backdrop? {
    val source = LocalWindowGlassBackdrop.current ?: LocalGlassBackdrop.current
    return (source as? GlassLayer)?.inPopup ?: source
}

/** Keep secondary text and text actions readable on the darkest/lightest sampled pixels. */
@Composable internal fun ReadableGlassContent(content: @Composable () -> Unit) {
    val base = MaterialTheme.colorScheme
    val colors =
        remember(base) {
            base.copy(
                onSurfaceVariant = lerp(base.onSurfaceVariant, base.onSurface, .8f),
                primary = lerp(base.primary, base.onSurface, .75f),
                // Deepen red on light glass without mixing in the blue of AMI's body text.
                error = if (base.isDark) lerp(base.error, base.onSurface, .55f) else lerp(base.error, Color.Black, .35f),
            )
        }
    MaterialTheme(colorScheme = colors, content = content)
}

/** Optical profiles for changing controls, static content and the lens that passes over type. */
internal enum class GlassMaterial(
    val blurRadius: Dp,
    val rimWidth: Dp,
    val lightTint: ClosedFloatingPointRange<Float>,
    val darkTint: ClosedFloatingPointRange<Float>,
    val frosted: Boolean = false,
) {
    Control(2.dp, 8.dp, 0.12f..0.56f, 0.12f..0.66f),
    Group(3.dp, 12.dp, 0.12f..0.64f, 0.12f..0.71f),
    Panel(10.25.dp, 12.dp, 0.4f..0.68f, 0.4f..0.74f, frosted = true),
    Card(3.dp, 12.dp, 0.85f..0.85f, 0.62f..0.62f, frosted = true),
    TextLens(0.dp, 8.dp, 0.02f..0.09f, 0.02f..0.09f),
}

/** Only the outer surface samples a backdrop. Text-heavy nested panels may add their own tint. */
@Composable internal fun Modifier.liquidGlass(
    shape: CornerBasedShape = RoundedCornerShape(24.dp),
    role: ExperienceSurfaceRole = ExperienceSurfaceRole.Floating,
    backdrop: Backdrop? = LocalGlassBackdrop.current,
    material: GlassMaterial? = null,
    lensMotion: () -> Float = { 0f },
): Modifier {
    val colors = MaterialTheme.colorScheme
    val profile =
        material ?: when (role) {
            ExperienceSurfaceRole.Plain -> return this
            ExperienceSurfaceRole.Solid -> return background(colors.surfaceContainer, shape)
            ExperienceSurfaceRole.Floating -> GlassMaterial.Control
            ExperienceSurfaceRole.Group -> GlassMaterial.Group
            ExperienceSurfaceRole.Panel -> GlassMaterial.Panel
        }
    val dark = colors.isDark
    val base = if (dark) Color(0xFF202633) else Color.White
    val tint = if (dark) profile.darkTint else profile.lightTint
    if (LocalInsideGlass.current) {
        return if (role == ExperienceSurfaceRole.Panel) background(base.copy(alpha = tint.endInclusive), shape) else this
    }
    val view = LocalView.current
    if (backdrop == null || (view.isAttachedToWindow && !view.isHardwareAccelerated)) {
        // RenderEffect cannot blur the labels behind controls on a software window.
        // A tab lens is drawn above its own label, so keep that highlight translucent.
        return background(if (profile == GlassMaterial.TextLens) colors.onSurface.copy(alpha = .14f) else base, shape)
    }
    return drawBackdrop(
        backdrop,
        shape = { shape },
        effects = {
            if (profile.blurRadius > 0.dp) {
                vibrancy()
                blur(profile.blurRadius.toPx())
            }
            glassOptics(shape, base, dark, tint.start, tint.endInclusive, profile.rimWidth, lensMotion(), profile.frosted)
        },
        highlight = null,
        shadow = { Shadow(radius = profile.rimWidth, color = Color.Black.copy(alpha = if (dark) .22f else .11f)) },
    )
}

@Composable internal fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: CornerBasedShape = RoundedCornerShape(24.dp),
    role: ExperienceSurfaceRole = ExperienceSurfaceRole.Group,
    content: @Composable BoxScope.() -> Unit,
) {
    WithGlassSurface(modifier, shape, role) { surface -> Box(surface, content = content) }
}

/** A small read-only card over artwork or colour. Its interior stays still. */
@Composable internal fun GlassCard(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val card = modifier.liquidGlass(RoundedCornerShape(28.dp), ExperienceSurfaceRole.Group, material = GlassMaterial.Card)
    CompositionLocalProvider(LocalInsideGlass provides true, LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        ReadableGlassContent { Box(card, content = content) }
    }
}

/** Lets a layout retain its own measurement and parent data while sharing the surface with its children. */
@Composable internal fun WithGlassSurface(
    modifier: Modifier,
    shape: CornerBasedShape,
    role: ExperienceSurfaceRole,
    content: @Composable (Modifier) -> Unit,
) {
    val surface = modifier.liquidGlass(shape, role)
    val inside = role != ExperienceSurfaceRole.Plain || LocalInsideGlass.current
    CompositionLocalProvider(LocalInsideGlass provides inside, LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        if (role == ExperienceSurfaceRole.Group || role == ExperienceSurfaceRole.Panel) {
            ReadableGlassContent { content(surface) }
        } else {
            content(surface)
        }
    }
}

/** A native popup owns a new sampling surface, including when its trigger already sits on glass. */
@Composable internal fun WindowGlassPanel(
    shape: CornerBasedShape,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit,
) {
    CompositionLocalProvider(LocalGlassBackdrop provides popupGlassBackdrop(), LocalInsideGlass provides false) {
        val panel = modifier.liquidGlass(shape, ExperienceSurfaceRole.Panel)
        CompositionLocalProvider(LocalInsideGlass provides true) {
            ReadableGlassContent { content(panel) }
        }
    }
}

@Composable internal fun rememberDialogGlassLayer(): GlassLayer = rememberGlassLayer(LocalWindowGlassBackdrop.current ?: LocalGlassBackdrop.current as? GlassLayer)

/** Sample the parent window for the panel, then publish the finished panel to child windows. */
@Composable internal fun DialogGlassPanel(
    shape: CornerBasedShape,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit,
) {
    val result = rememberDialogGlassLayer()
    WindowGlassPanel(shape, result.capture(Modifier).then(modifier)) { panel ->
        CompositionLocalProvider(LocalWindowGlassBackdrop provides result) { content(panel) }
    }
}

@Composable internal fun GlassAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(38.dp)
    val dismiss = glassDialogDismiss(onDismissRequest)
    DialogGlassPanel(shape, modifier.glassDialogMotion()) { panel ->
        AlertDialog(
            dismiss,
            confirmButton,
            panel,
            dismissButton = dismissButton,
            icon = icon,
            title = title,
            text = text,
            shape = shape,
            containerColor = Color.Transparent,
        )
    }
}

@Composable internal fun GlassSnackbarHost(
    state: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    // Material3's Snackbar draws its own Surface inside the glass, which shows a second
    // rounded rectangle around the text. Compose the message directly in one glass surface.
    SnackbarHost(state, modifier) { data ->
        var drag by remember(data) { mutableFloatStateOf(0f) }
        val motion = LocalAmiMotion.current
        val y by animateFloatAsState(drag, motion.springSpec(1f, 800f, 1100f), label = "toast-drag")
        GlassSurface(
            Modifier
                .widthIn(max = 440.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .graphicsLayer { translationY = y }
                .pointerInput(data) {
                    detectVerticalDragGestures(
                        onDragCancel = { drag = 0f },
                        onDragEnd = {
                            if (drag >= size.height * .45f) data.dismiss()
                            drag = 0f
                        },
                    ) { change, amount ->
                        change.consume()
                        drag = (drag + amount).coerceAtLeast(0f)
                    }
                },
            shape = RoundedCornerShape(22.dp),
            role = ExperienceSurfaceRole.Panel,
        ) {
            Row(
                Modifier.padding(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    data.visuals.message,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                data.visuals.actionLabel?.let { label ->
                    TextButton({ data.performAction() }) { Text(label, color = MaterialTheme.colorScheme.primary) }
                }
                if (data.visuals.withDismissAction) {
                    IconButton({ data.dismiss() }) {
                        Icon(Icons.Rounded.Close, "关闭提示", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** Apply pressure in the draw pass so the Material button keeps its original hit area. */
@Composable internal fun Modifier.buttonGlass(
    interaction: MutableInteractionSource,
    role: ExperienceSurfaceRole?,
): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val motion = LocalAmiMotion.current
    val progress = animateFloatAsState(if (motion.enabled && pressed) 1f else 0f, motion.springSpec(.78f, 700f, 1000f), label = "button-press")
    val focused by interaction.collectIsFocusedAsState()
    var pull by remember { mutableStateOf(Offset.Zero) }
    val offset = animateOffsetAsState(if (motion.enabled && pressed) pull else Offset.Zero, motion.springSpec(1f, 800f, 1100f), label = "button-pull")
    val observer =
        if (role == null || !motion.enabled) {
            Modifier
        } else {
            Modifier.pointerInput(Unit) {
                // Observe the finger without consuming motion from a button, long press or scrolling parent.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val limit = 5.dp.toPx()
                    try {
                        do {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            val delta = (change.position - down.position) * .16f
                            pull = Offset(delta.x.coerceIn(-limit, limit), delta.y.coerceIn(-limit, limit))
                        } while (change.pressed)
                    } finally {
                        pull = Offset.Zero
                    }
                }
            }
        }
    val surface =
        then(observer)
            .drawWithContent {
                val factor = 1f + progress.value * (if (role == null) -.04f else .04f)
                translate(offset.value.x, offset.value.y) {
                    scale(factor) { this@drawWithContent.drawContent() }
                }
            }.then(if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
    return if (role == null) surface else surface.liquidGlass(CircleShape, role, lensMotion = { progress.value.coerceIn(0f, 1f) })
}

@Composable internal fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    primary: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick,
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).buttonGlass(interaction, ExperienceSurfaceRole.Group),
        enabled = enabled,
        interactionSource = interaction,
        colors =
            ButtonDefaults.buttonColors(
                containerColor = if (primary) MaterialTheme.colorScheme.primary.copy(alpha = .94f) else Color.Transparent,
                contentColor = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            ),
        contentPadding = contentPadding,
        content = content,
    )
}
