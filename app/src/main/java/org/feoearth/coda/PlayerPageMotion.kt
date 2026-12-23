// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** Internal page motion only. The artwork's fixed endpoint and the player's
 * dock-to-fullscreen transition must not move with the header text. */
@Composable
internal fun Modifier.playerPageHeading(transition: Transition<EnterExitState>, cover: Boolean): Modifier {
    if (LocalReducedMotion.current) return this
    val visible = transition.animateFloat(transitionSpec = {
        when {
            targetState != EnterExitState.Visible -> tween(240, easing = CodaEaseOut)
            cover -> tween(220, delayMillis = 70, easing = CodaEaseOut)
            else -> tween(400, delayMillis = 80, easing = CodaEaseOut)
        }
    }, label = "Player heading") { if (it == EnterExitState.Visible) 1f else 0f }
    return graphicsLayer {
        alpha = visible.value.coerceIn(0f, 1f)
        translationY = (if (cover) -300.dp else 40.dp).toPx() * (1f - alpha)
    }
}

@Composable
internal fun Modifier.playerPageBody(transition: Transition<EnterExitState>): Modifier {
    if (LocalReducedMotion.current) return this
    // Coda's portrait panel spring has unit mass, stiffness 350 and damping 40.
    val zoom = transition.animateFloat(transitionSpec = {
        spring(dampingRatio = 1.069f, stiffness = 350f, visibilityThreshold = .001f)
    }, label = "Player panel scale") { if (it == EnterExitState.Visible) 1f else .9f }
    val opacity = transition.animateFloat(transitionSpec = {
        tween(180, easing = CodaEaseInOut)
    }, label = "Player panel opacity") { if (it == EnterExitState.Visible) 1f else 0f }
    return graphicsLayer {
        alpha = opacity.value
        scaleX = zoom.value
        scaleY = scaleX
    }
}
