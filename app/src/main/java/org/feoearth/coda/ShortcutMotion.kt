// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// Coda 0.1.7 LiquidGlassTabBarMotion uses separate springs for horizontal motion
// (k=230, c=22) and presence/lift (k=340, c=27), both with unit mass.
private val slotSpring = spring<Float>(.725f, 230f, visibilityThreshold = .001f)
private val touchSpring = spring<Float>(.732f, 420f, visibilityThreshold = .001f)
private val liftSpring = spring<Float>(.732f, 340f, visibilityThreshold = .001f)

/** One lens per group. A change of groups never flies across the mini player. */
internal class ShortcutMotion(initial: Int) {
    val position = RailPosition(initial.coerceAtLeast(0).toFloat())
    private val presence = Animatable(if (initial >= 0) 1f else 0f)
    private val lift = Animatable(0f)
    private var last = initial
    private var handledTap = 0
    private var pressedAt = 0L
    private var pulseMillis = 180L
    var contact by mutableStateOf<Float?>(null)
        private set
    var taps by mutableIntStateOf(0)
        private set
    val visible by derivedStateOf { presence.value > 0f || position.dragging || contact != null }
    val opacity get() = presence.value.coerceIn(0f, 1f)
    val elevation get() = lift.value.coerceIn(0f, 1f)

    fun hold(slot: Float?) {
        contact = slot
        if (slot != null) pressedAt = SystemClock.uptimeMillis()
    }

    fun tapped() {
        // Keyboard selection has no contact. A long touch has already lifted the lens.
        pulseMillis = if (contact == null) 180L else (180L - (SystemClock.uptimeMillis() - pressedAt)).coerceAtLeast(0L)
        taps++
    }

    suspend fun follow(index: Int, reduced: Boolean) = coroutineScope {
        val previous = last
        val tapped = taps != handledTap
        handledTap = taps
        val dragging = position.dragging
        val pressed = contact
        val released = position.released
        if (!dragging) {
            if (pressed == null) last = index
            if (released != null) position.spring.snapTo(released)
            position.released = null
            if (pressed != null || index >= 0) {
                val target = pressed ?: index.toFloat()
                when {
                    reduced -> position.spring.snapTo(target.roundToInt().toFloat())
                    previous < 0 && released == null && presence.value < .05f -> position.spring.snapTo(target)
                    position.spring.value != target -> launch {
                        position.spring.animateTo(target, if (pressed != null) touchSpring else slotSpring)
                    }
                }
            }
        }
        val present = if (dragging || pressed != null || index >= 0) 1f else 0f
        if (reduced) {
            presence.snapTo(present)
            lift.snapTo(0f)
        } else {
            if (presence.value != present) launch { presence.animateTo(present, liftSpring) }
            when {
                dragging || pressed != null -> lift.animateTo(1f, liftSpring)
                index >= 0 && released == null && (if (tapped) pulseMillis > 0 else previous >= 0 && previous != index) -> {
                    val rise = launch { lift.animateTo(.6f, liftSpring) }
                    delay(if (tapped) pulseMillis else 180L)
                    rise.cancelAndJoin()
                    lift.animateTo(0f, liftSpring)
                }
                lift.value != 0f -> lift.animateTo(0f, liftSpring)
            }
        }
        Unit
    }
}

@Composable
internal fun rememberShortcutMotion(index: Int, count: Int): ShortcutMotion {
    val motion = remember(count) { ShortcutMotion(index) }
    val reduced = LocalReducedMotion.current
    LaunchedEffect(motion, index, motion.contact, motion.position.dragging, motion.position.gestureEnd, motion.taps, reduced) {
        motion.follow(index, reduced)
    }
    return motion
}

internal fun Modifier.shortcutLens(motion: ShortcutMotion, cell: Dp, count: Int, rtl: Boolean) = graphicsLayer {
    val slot = motion.position.value.coerceIn(0f, count - 1f)
    val speed = if (motion.position.dragging) 0f else abs(motion.position.spring.velocity)
    val lift = motion.elevation
    // Bound the deformation to this capsule, even after a fast reversal at its edge.
    val margin = minOf(slot, count - 1 - slot) * cell.toPx() + 4.dp.toPx()
    val stretch = 1f + minOf(.5f, speed * .055f)
    scaleX = minOf((1f + .34f * lift) * stretch, 1f + 2f * margin / size.width.coerceAtLeast(1f))
    scaleY = minOf(1.15f, (1f + .52f * lift) * (1f - minOf(.14f, speed * .014f)))
    translationX = slot * cell.toPx() * if (rtl) -1f else 1f
    translationY = -lift * .5.dp.toPx()
    alpha = motion.opacity
}
