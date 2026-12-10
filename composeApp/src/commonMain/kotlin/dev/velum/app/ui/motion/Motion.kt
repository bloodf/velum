package dev.velum.app.ui.motion

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.velum.app.platform.HapticKind
import dev.velum.app.platform.LocalHaptics
import dev.velum.app.platform.reduceMotionPreferred
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * Motion tokens translated from Emil Kowalski / Appllama mobile craft for Compose.
 * Durations stay under 300ms for UI chrome; ease-out on enter/exit; never ease-in.
 */
object Motion {
    /** Strong ease-out (cubic-bezier(0.23, 1, 0.32, 1)). */
    val EaseOut: Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** Exponential ease-out for screen push/pop transitions (cubic-bezier(0.16, 1, 0.3, 1)). */
    val EaseOutExpo: Easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

    /** Strong ease-in-out for on-screen morphs (cubic-bezier(0.77, 0, 0.175, 1)). */
    val EaseInOut: Easing = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

    const val PressMs: Int = 120
    const val ToggleMs: Int = 180
    const val OverlayMs: Int = 220
    const val ExitMs: Int = 150
    const val SheetMs: Int = 280
    const val NavMs: Int = 180
    const val NavPushMs: Int = 220
    const val NavPopExitMs: Int = 110
    const val NavExitMs: Int = 120

    /** Entrance scale floor — never scale(0). */
    const val EnterScaleFrom: Float = 0.96f
    const val PressScale: Float = 0.97f

    @Composable
    fun reduceMotion(): Boolean = reduceMotionPreferred()

    @Composable
    fun <T> tweenOut(durationMs: Int = ToggleMs): TweenSpec<T> =
        if (reduceMotion()) {
            tween(0)
        } else {
            tween(durationMs, easing = EaseOut)
        }

    @Composable
    fun <T> tweenMorph(durationMs: Int = ToggleMs): TweenSpec<T> =
        if (reduceMotion()) {
            tween(0)
        } else {
            tween(durationMs, easing = EaseInOut)
        }

    @Composable
    fun <T> settleSpring(): androidx.compose.animation.core.SpringSpec<T> =
        if (reduceMotion()) {
            spring(stiffness = Spring.StiffnessHigh, dampingRatio = Spring.DampingRatioNoBouncy)
        } else {
            spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy)
        }

    /** Non-bouncy, interruptible height/layout expansion spec; snaps when Reduce Motion is enabled. */
    @Composable
    fun contentSizeSpec(): FiniteAnimationSpec<IntSize> =
        if (reduceMotion()) {
            SnapSpec()
        } else {
            spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy)
        }

    /** Purposeful enter reveal (fade + subtle 0.96 scale, EaseOut; never scale(0), never EaseIn). */
    @Composable
    fun enterReveal(): EnterTransition =
        if (reduceMotion()) {
            fadeIn(tween(0))
        } else {
            fadeIn(tween(OverlayMs, easing = EaseOut)) +
                scaleIn(tween(OverlayMs, easing = EaseOut), initialScale = EnterScaleFrom)
        }

    /** Asymmetric faster exit reveal (ExitMs < OverlayMs). */
    @Composable
    fun exitReveal(): ExitTransition =
        if (reduceMotion()) {
            fadeOut(tween(0))
        } else {
            fadeOut(tween(ExitMs, easing = EaseOut)) +
                scaleOut(tween(ExitMs, easing = EaseOut), targetScale = EnterScaleFrom)
        }
}

/**
 * Press-in scale feedback (100–150ms). No ripple — Plaud chrome stays flat.
 * Fires a light haptic on press-in when [haptic] is true.
 */
@Composable
fun Modifier.pressableScale(
    enabled: Boolean = true,
    haptic: Boolean = false,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduce = Motion.reduceMotion()
    val haptics = LocalHaptics.current
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) Motion.PressScale else 1f,
        animationSpec = if (reduce) SnapSpec() else tween(Motion.PressMs, easing = Motion.EaseOut),
        label = "pressScale",
    )
    // clickable before graphicsLayer so a contentDescription applied on the
    // same chain stays on the clickable a11y node (#106). TabIcon uses plain
    // clickable instead — graphicsLayer after clickable still split a11y under R8.
    return this
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = role,
            onClick = {
                if (haptic) haptics.perform(HapticKind.Light)
                onClick()
            },
        )
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
}

/**
 * Crisp staggered entrance (fade + subtle 8dp vertical settle) capped at 5 items so lists feel snappy.
 * Instant when [Motion.reduceMotion] is true.
 */
@Composable
fun StaggeredReveal(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reduce = Motion.reduceMotion()
    val progress = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(reduce) {
        if (reduce) {
            progress.snapTo(1f)
        } else {
            val staggerMs = (index.coerceIn(0, 5) * 28L)
            if (staggerMs > 0L) delay(staggerMs)
            progress.animateTo(1f, tween(Motion.OverlayMs, easing = Motion.EaseOut))
        }
    }
    Box(
        modifier = modifier.graphicsLayer {
            alpha = progress.value
            translationY = (1f - progress.value) * 18f
        },
    ) {
        content()
    }
}

/**
 * Breathing live-activity dot for active recording, processing, or model downloads.
 * Renders as a calm static dot when [Motion.reduceMotion] is true.
 */
@Composable
fun PulsingStatusDot(
    color: Color,
    size: Dp = 8.dp,
    modifier: Modifier = Modifier,
) {
    val reduce = Motion.reduceMotion()
    if (reduce) {
        Box(modifier = modifier.size(size).clip(CircleShape).background(color))
        return
    }
    val infinite = rememberInfiniteTransition(label = "pulseDot")
    val alpha by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 0.32f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = Motion.EaseInOut),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseAlpha",
    )
    val scale by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = Motion.EaseInOut),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulseScale",
    )
    Box(
        modifier = modifier
            .size(size)
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(color),
    )
}

/** Subtle tonal shimmer block for loading states; static when [Motion.reduceMotion] is true. */
@Composable
fun ShimmerBox(
    baseColor: Color,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp,
) {
    val reduce = Motion.reduceMotion()
    val alpha = if (reduce) {
        0.55f
    } else {
        val infinite = rememberInfiniteTransition(label = "shimmer")
        infinite.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(850, easing = Motion.EaseInOut),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "shimmerAlpha",
        ).value
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(baseColor.copy(alpha = alpha)),
    )
}

/**
 * 3-dot staggered streaming wave indicator (modeled on Vezuna's PulsingDots).
 * Renders as calm static dots when [Motion.reduceMotion] is true.
 */
@Composable
fun PulsingDots(
    color: Color,
    modifier: Modifier = Modifier,
    dotSize: Dp = 8.dp,
) {
    val reduce = Motion.reduceMotion()
    val phase = if (reduce) {
        0f
    } else {
        val infinite = rememberInfiniteTransition(label = "pulsingDots")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "pulsingDotsPhase",
        ).value
    }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        repeat(3) { index ->
            val wave = if (reduce) 0.5f else ((sin(phase - index * 1.1f) + 1f) * 0.5f)
            val s = if (reduce) 1f else 0.75f + wave * 0.35f
            val a = if (reduce) 0.7f else 0.4f + wave * 0.6f
            Box(
                modifier = Modifier
                    .size(dotSize)
                    .graphicsLayer {
                        scaleX = s
                        scaleY = s
                        alpha = a
                    }
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}
