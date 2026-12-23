// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset

/** PageSlide from Coda 0.1.7. Both edges of a push use one curve and duration. */
internal val PageSlideEasing = CubicBezierEasing(.32f, .72f, 0f, 1f)

internal fun <T> AnimatedContentTransitionScope<T>.pageTransition(
    direction: Int, forward: Boolean, replace: Boolean,
): ContentTransform {
    if (replace) {
        // The incoming opaque page covers the old page. Fading both would expose the window.
        return (fadeIn(tween(180, easing = CodaEaseInOut)) togetherWith
            ExitTransition.KeepUntilTransitionsFinished).using(null)
    }
    val slide = tween<IntOffset>(if (forward) 380 else 320, easing = PageSlideEasing)
    val move = if (forward) {
        slideInHorizontally(slide) { it * direction } togetherWith
            slideOutHorizontally(slide) { -it * direction / 4 }
    } else {
        (slideInHorizontally(slide) { -it * direction / 4 } togetherWith
            slideOutHorizontally(slide) { it * direction }).apply { targetContentZIndex = -1f }
    }
    return move.using(null)
}

internal fun topActionEnter(reduced: Boolean, scale: Float = .90f) =
    if (reduced) EnterTransition.None else fadeIn(tween(160, easing = CodaEaseOut)) +
        scaleIn(spring(.8f, 632f, visibilityThreshold = .001f), initialScale = scale)

internal fun topActionExit(reduced: Boolean, scale: Float = .90f) =
    if (reduced) ExitTransition.None else fadeOut(tween(135, easing = CodaEaseOut)) +
        scaleOut(spring(.8f, 632f, visibilityThreshold = .001f), targetScale = scale)
