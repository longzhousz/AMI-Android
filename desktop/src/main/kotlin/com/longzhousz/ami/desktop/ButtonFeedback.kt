package com.longzhousz.ami.desktop

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.unit.dp
import com.longzhousz.ami.motion.ButtonGeometry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal val actionRim =
    BorderStroke(
        1.dp,
        Brush.linearGradient(
            0f to Color.White.copy(.58f),
            .26f to Color.White.copy(.14f),
            .68f to Color.White.copy(.05f),
            1f to Color.White.copy(.32f),
        ),
    )

private val release = spring<Offset>(.58f, 158f)

// A single runner follows the latest pointer target. Retargeting carries the last frame's
// velocity through reversals and release, without launching a coroutine per pointer event.
private class ButtonPull {
    val offset = AnimationState(Offset.VectorConverter, Offset.Zero)
    var held by mutableStateOf(false)
    private var target = Offset.Zero
    private var response = release
    private var runner: Job? = null

    fun move(
        scope: CoroutineScope,
        destination: Offset,
        spec: SpringSpec<Offset>,
    ) {
        if (target == destination && response == spec) return
        target = destination
        response = spec
        if (runner?.isActive == true || offset.value == destination) return
        runner =
            scope.launch {
                var continuing = false
                while (true) {
                    val goal = target
                    val curve = response
                    offset.animateTo(goal, curve, sequentialAnimation = continuing) {
                        if (goal != target || curve != response) cancelAnimation()
                    }
                    if (goal == target && curve == response) break
                    continuing = true
                }
            }
    }
}

// Observe the final pass so a scroll can take over. The native button still owns the
// down/up pair, cancellation outside its bounds, accessibility and keyboard activation.
private fun Modifier.observePull(pull: ButtonPull) =
    pointerInput(pull) {
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val geometry = ButtonGeometry(size.width.toFloat(), size.height.toFloat(), density)
                val follow = spring<Offset>(1f, geometry.followStiffness)
                pull.held = true
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Final)
                        val change = event.changes.singleOrNull() ?: break
                        if (!change.pressed || change.id != down.id || change.isConsumed) break
                        val dx = geometry.pullX(down.position.x, change.position.x)
                        val dy = geometry.pullY(down.position.y, change.position.y)
                        pull.move(this@coroutineScope, Offset(dx, dy), follow)
                    }
                } finally {
                    pull.held = false
                    pull.move(this@coroutineScope, Offset.Zero, release)
                }
            }
        }
    }

@Composable
internal fun Modifier.buttonFeedback(
    source: InteractionSource,
    symbol: Boolean = false,
): Modifier {
    val pull = remember(source) { ButtonPull() }
    val pressed by source.collectIsPressedAsState()
    val hover by source.collectIsHoveredAsState()
    val pressure =
        animateFloatAsState(
            when {
                pull.held || pressed -> 1f
                hover -> .5f
                else -> 0f
            },
            spring(.6f, 256f),
        )
    return observePull(pull).drawWithCache {
        val geometry = ButtonGeometry(size.width, size.height, density)
        onDrawWithContent {
            val amount = pressure.value
            val (x, y) = pull.offset.value
            if (amount == 0f && x == 0f && y == 0f) {
                drawContent()
            } else {
                translate(x, y) {
                    scale(geometry.scaleX(amount, x, y), geometry.scaleY(amount, x, y)) {
                        if (symbol && amount > 0) drawCircle(Color.White.copy(.09f * amount))
                        this@onDrawWithContent.drawContent()
                    }
                }
            }
        }
    }
}
