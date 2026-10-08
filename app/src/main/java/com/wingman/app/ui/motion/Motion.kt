package com.wingman.app.ui.motion

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntOffset

/**
 * Wingman's motion tokens. Every animation in the app picks its duration, easing or spring from here, so
 * the app moves as one thing.
 *
 * - Durations: [SHORT] for small things (press, fades of a label), [MEDIUM] for screens and expanding
 *   sections, [LONG] for the complete animation and the splash exit.
 * - Easing: things arriving decelerate ([EmphasizedDecelerate]), things leaving accelerate
 *   ([EmphasizedAccelerate]), things changing in place use [Standard].
 * - The system's "Remove animations" setting: Compose already scales its animations by the animator
 *   duration scale (0 = instant). [LocalReduceMotion] covers what would otherwise loop or bounce (shimmer,
 *   typing dots, press scale) and plain `delay`s, which aren't scaled.
 */
object Motion {
    const val SHORT = 150
    const val MEDIUM = 280
    const val LONG = 400

    /** Gap between cards entering one after another. */
    const val STAGGER = 40

    /** How far an entering card rises, in dp. */
    const val RISE_DP = 8

    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    fun <T> enter(duration: Int = MEDIUM, delay: Int = 0): FiniteAnimationSpec<T> =
        tween(duration, delay, EmphasizedDecelerate)

    fun <T> exit(duration: Int = SHORT): FiniteAnimationSpec<T> = tween(duration, 0, EmphasizedAccelerate)

    fun <T> standard(duration: Int = MEDIUM): FiniteAnimationSpec<T> = tween(duration, 0, Standard)

    /** Pressed cards and pills: quick down, a small bounce back. */
    fun <T> press(): AnimationSpec<T> = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)

    /** Something arriving with a little life (the Chat confirmation card). */
    fun <T> enterSpring(): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow)

    /** List rows moving to a new place (priority changed, a row above went away). */
    val itemPlacement: FiniteAnimationSpec<IntOffset> =
        spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntOffset(1, 1))
}

/** Pure timing rules, unit tested. */
object MotionRules {
    /** Cards after this many don't wait any longer (a long list shouldn't take ages to appear). */
    const val MAX_STAGGERED = 8

    /** After this long, a card composed for the first time (scrolled into view) just appears. */
    const val ENTRANCE_WINDOW_MS = 700L

    /** The delay before card [index] (0-based) starts entering. */
    fun staggerDelay(index: Int): Int = index.coerceIn(0, MAX_STAGGERED) * Motion.STAGGER

    /** Whether a card first composed [sinceStartMs] after the screen's first data should play its entrance. */
    fun shouldEnter(sinceStartMs: Long): Boolean = sinceStartMs in 0..ENTRANCE_WINDOW_MS

    /** The system animator duration scale reads 0 when "Remove animations" is on. */
    fun reduced(animatorDurationScale: Float): Boolean = animatorDurationScale == 0f

    /** A plain delay that should follow the system's animation scale (Compose doesn't scale `delay`). */
    fun scaledDelay(ms: Long, reduced: Boolean): Long = if (reduced) 0 else ms
}

/**
 * The typing indicator's bounce for dot [index] (0–2) at [phase] (0–1 through one cycle): 0 at rest, 1 at the top.
 * Each dot rises and falls over 40% of the cycle, 20% after the one before; the last 20% is a rest for all three.
 */
fun dotBounce(phase: Float, index: Int): Float {
    val start = index * 0.2f
    val t = (phase - start) / 0.4f
    if (t <= 0f || t >= 1f) return 0f
    return kotlin.math.sin(t * Math.PI).toFloat()
}
