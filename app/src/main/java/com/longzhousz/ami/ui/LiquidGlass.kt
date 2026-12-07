package com.longzhousz.ami.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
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
private val LocalInsideGlass = staticCompositionLocalOf { false }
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
    val dark = MaterialTheme.colorScheme.isDark
    val base = MaterialTheme.colorScheme.background
    Canvas(Modifier.fillMaxSize()) {
        drawRect(base)
        if (!dark) {
            drawRect(
                Brush.radialGradient(
                    listOf(Color(0xFF7A9EFF).copy(alpha = .12f), Color.Transparent),
                    center = Offset(size.width * .08f, size.height * .12f),
                    radius = size.maxDimension * .7f,
                ),
            )
            drawRect(
                Brush.radialGradient(
                    listOf(Color(0xFFC49DBD).copy(alpha = .10f), Color.Transparent),
                    center = Offset(size.width, size.height * .62f),
                    radius = size.maxDimension * .6f,
                ),
            )
        }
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

/** Only the outer surface samples a backdrop. Text-heavy nested panels may add their own tint. */
@Composable internal fun Modifier.liquidGlass(
    shape: CornerBasedShape = RoundedCornerShape(24.dp),
    role: ExperienceSurfaceRole = ExperienceSurfaceRole.Floating,
    backdrop: Backdrop? = LocalGlassBackdrop.current,
    lensMotion: () -> Float = { 0f },
): Modifier {
    val colors = MaterialTheme.colorScheme
    val dark = colors.isDark
    val base = if (dark) Color(0xFF202633) else Color.White
    val maximumTint =
        when (role) {
            ExperienceSurfaceRole.Plain -> return this
            ExperienceSurfaceRole.Solid -> return background(colors.surfaceContainer, shape)
            ExperienceSurfaceRole.Floating -> if (dark) .66f else .56f
            ExperienceSurfaceRole.Group -> if (dark) .71f else .64f
            ExperienceSurfaceRole.Panel -> if (dark) .74f else .68f
        }
    if (LocalInsideGlass.current) {
        return if (role == ExperienceSurfaceRole.Panel) background(base.copy(alpha = maximumTint), shape) else this
    }
    if (backdrop == null) return background(base, shape)
    val panel = role == ExperienceSurfaceRole.Panel
    val floating = role == ExperienceSurfaceRole.Floating
    val minimumTint = if (panel) .4f else .12f
    val rimWidth = if (floating) 8.dp else 12.dp
    val blurRadius =
        if (panel) {
            14.dp
        } else if (floating) {
            2.dp
        } else {
            3.dp
        }
    return drawBackdrop(
        backdrop,
        shape = { shape },
        effects = {
            vibrancy()
            blur(blurRadius.toPx())
            glassOptics(shape, base, dark, minimumTint, maximumTint, rimWidth, lensMotion())
        },
        highlight = null,
        shadow = { Shadow(radius = if (floating) 8.dp else 12.dp, color = Color.Black.copy(alpha = if (dark) .22f else .11f)) },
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

@Composable internal fun GlassAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    WindowGlassPanel(RoundedCornerShape(28.dp), modifier) { panel ->
        AlertDialog(
            onDismissRequest,
            confirmButton,
            panel,
            dismissButton = dismissButton,
            icon = icon,
            title = title,
            text = text,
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
        GlassSurface(
            Modifier.padding(12.dp),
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

@Composable internal fun GlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    WindowGlassPanel(shape, modifier) { panel ->
        DropdownMenu(
            expanded,
            onDismissRequest,
            panel,
            shape = shape,
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            content = content,
        )
    }
}

/** Apply pressure in the draw pass so the Material button keeps its original hit area. */
@Composable internal fun Modifier.buttonGlass(
    interaction: MutableInteractionSource,
    role: ExperienceSurfaceRole?,
): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val progress = animateFloatAsState(if (pressed) 1f else 0f, spring(dampingRatio = .78f, stiffness = 700f), label = "button-press")
    val surface =
        drawWithContent {
            val factor = 1f + progress.value * (if (role == null) -.14f else .04f)
            scale(factor) { this@drawWithContent.drawContent() }
        }
    return if (role == null) surface else surface.liquidGlass(CircleShape, role, lensMotion = { progress.value.coerceIn(0f, 1f) })
}

@Composable internal fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick,
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).buttonGlass(interaction, ExperienceSurfaceRole.Group),
        enabled = enabled,
        interactionSource = interaction,
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface),
        contentPadding = contentPadding,
        content = content,
    )
}
