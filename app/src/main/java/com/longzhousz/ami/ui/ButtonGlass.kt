package com.longzhousz.ami.ui

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateTo
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.longzhousz.ami.core.experience.ExperienceSurfaceRole
import com.longzhousz.ami.motion.ButtonGeometry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// A single runner follows the latest pointer target. Retargeting carries the last frame's
// velocity through reversals and release, without launching a coroutine per pointer event.
private class ButtonPress(
    motion: AmiMotion,
) {
    val release = motion.springSpec<Offset>(.58f, 158f, 360f)
    val pull = AnimationState(Offset.VectorConverter, Offset.Zero)
    var held by mutableStateOf(false)
    private var target = Offset.Zero
    private var response = release
    private var runner: Job? = null

    fun move(
        scope: CoroutineScope,
        destination: Offset,
        spec: FiniteAnimationSpec<Offset>,
    ) {
        if (target == destination && response == spec) return
        target = destination
        response = spec
        if (runner?.isActive == true || pull.value == destination) return
        runner =
            scope.launch {
                var continuing = false
                while (true) {
                    val goal = target
                    val curve = response
                    pull.animateTo(goal, curve, sequentialAnimation = continuing) {
                        if (goal != target || curve != response) cancelAnimation()
                    }
                    if (goal == target && curve == response) break
                    continuing = true
                }
            }
    }
}

/** The shape moves in the draw pass. Material still measures, focuses and hits the original button. */
@Composable
internal fun Modifier.buttonGlass(
    interaction: InteractionSource,
    role: ExperienceSurfaceRole?,
    enabled: Boolean,
): Modifier {
    val motion = LocalAmiMotion.current
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val ring = if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier
    if (role == null) {
        val factor = animateFloatAsState(if (motion.enabled && pressed) .96f else 1f, motion.springSpec(.78f, 700f, 1000f), label = "icon-press")
        return drawWithContent { scale(factor.value) { this@drawWithContent.drawContent() } }.then(ring)
    }
    if (!motion.enabled || !enabled) return then(ring).liquidGlass(CircleShape, role)
    val state = remember(motion, interaction) { ButtonPress(motion) }
    val hovered by interaction.collectIsHoveredAsState()
    val target =
        when {
            pressed || state.held -> 1f
            hovered -> .5f
            else -> 0f
        }
    val pressure = animateFloatAsState(target, motion.springSpec(.6f, 256f, 580f), label = "button-lift")
    val background = if (role == ExperienceSurfaceRole.Plain || LocalInsideGlass.current) null else LocalGlassBackdrop.current
    val sample = remember(background, state) { background?.let { PulledBackdrop(it, state) } }
    return observePull(state, motion)
        .drawWithCache {
            val button = ButtonGeometry(size.width, size.height, density)
            onDrawWithContent {
                val offset = state.pull.value
                val x = button.scaleX(pressure.value, offset.x, offset.y)
                val y = button.scaleY(pressure.value, offset.x, offset.y)
                translate(offset.x, offset.y) {
                    scale(x, y) { this@onDrawWithContent.drawContent() }
                }
            }
        }.then(ring)
        .liquidGlass(CircleShape, role, backdrop = sample, lensMotion = { pressure.value })
}

/** Sample the scene under the displaced lens without relocating the pointer target. */
private class PulledBackdrop(
    private val source: Backdrop,
    private val state: ButtonPress,
) : Backdrop by source {
    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
    ) {
        val offset = state.pull.value
        translate(-offset.x, -offset.y) {
            with(source) { this@translate.drawBackdrop(density, coordinates, layerBlock) }
        }
    }
}

private fun Modifier.observePull(
    state: ButtonPress,
    motion: AmiMotion,
): Modifier =
    pointerInput(state) {
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val shape = ButtonGeometry(size.width.toFloat(), size.height.toFloat(), density)
                val stiffness = shape.followStiffness
                val follow = motion.springSpec<Offset>(1f, stiffness, stiffness * 1.7f)
                state.held = true
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        val change = event.changes.singleOrNull() ?: break
                        if (change.id != down.id || !change.pressed || change.isConsumed) break
                        val next =
                            Offset(
                                shape.pullX(down.position.x, change.position.x),
                                shape.pullY(down.position.y, change.position.y),
                            )
                        state.move(this@coroutineScope, next, follow)
                    }
                } finally {
                    state.held = false
                    state.move(this@coroutineScope, Offset.Zero, state.release)
                }
            }
        }
    }
