package com.afdalah.headunit.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * Motion tokens.
 *
 * HIG/CarPlay: short, functional springs; nothing decorative while driving; honor Reduce Motion.
 * Spring: damping 0.85, stiffness 500 -> settles in ~0.24 s (ζω ≈ 19/s, 1% band ≈ 4.6/ζω).
 *
 * Two switches gate motion:
 *  - reduceMotion: system animator scale is 0 (One UI "Remove animations") -> everything snaps.
 *  - decorative:   false while the vehicle moves -> only feedback motion (press, banner) runs.
 */
object HuMotion {
    const val DAMPING = 0.85f
    const val STIFFNESS = 500f
    const val PRESS_SCALE = 0.95f
    const val FADE_MS = 180

    fun <T> spring(reduceMotion: Boolean): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else spring(dampingRatio = DAMPING, stiffness = STIFFNESS)

    fun <T> fade(reduceMotion: Boolean): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else tween(FADE_MS)

    /** Layout changes (the dashboard folding and unfolding): one smooth ease, long enough to follow. */
    const val LAYOUT_MS = 480

    fun <T> layout(reduceMotion: Boolean): FiniteAnimationSpec<T> =
        if (reduceMotion) snap() else tween(LAYOUT_MS, easing = FastOutSlowInEasing)

    /** One content giving way to another in the same place: the old fades out, then the new fades in. */
    fun swap(reduceMotion: Boolean): ContentTransform =
        if (reduceMotion) EnterTransition.None togetherWith ExitTransition.None
        else fadeIn(tween(220, delayMillis = 120)) togetherWith fadeOut(tween(120))

    /** A control joining a row: it widens into its place, then fades in. */
    fun enterRow(reduceMotion: Boolean): EnterTransition =
        if (reduceMotion) EnterTransition.None
        else expandHorizontally(tween(320, easing = FastOutSlowInEasing)) + fadeIn(tween(FADE_MS, delayMillis = 120))

    /** A control leaving a row: it fades, then the row closes the gap. */
    fun exitRow(reduceMotion: Boolean): ExitTransition =
        if (reduceMotion) ExitTransition.None
        else fadeOut(tween(FADE_MS)) + shrinkHorizontally(tween(320, delayMillis = 60, easing = FastOutSlowInEasing))

    /** Something over the map (a card, Recenter, search): fades in with a slight grow. */
    fun enterPop(reduceMotion: Boolean): EnterTransition =
        if (reduceMotion) EnterTransition.None else fadeIn(tween(FADE_MS)) + scaleIn(tween(240, easing = FastOutSlowInEasing), initialScale = 0.94f)

    fun exitPop(reduceMotion: Boolean): ExitTransition =
        if (reduceMotion) ExitTransition.None else fadeOut(tween(FADE_MS)) + scaleOut(tween(FADE_MS), targetScale = 0.96f)

    /** Decorative transitions (screen changes, card entrances): off while moving or reduce-motion. */
    fun <T> decorative(enabled: Boolean, reduceMotion: Boolean): AnimationSpec<T> =
        if (!enabled || reduceMotion) snap() else spring(dampingRatio = DAMPING, stiffness = STIFFNESS)
}
