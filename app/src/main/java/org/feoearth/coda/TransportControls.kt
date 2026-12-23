// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Both endpoints keep their original dimensions and shared-element identities. */
@Composable
internal fun TransportButtons(
    model: CodaModel, modifier: Modifier, enabled: Boolean, skipSize: Dp, playSize: Dp, compact: Boolean,
) {
    val ink = LocalContentColor.current
    // An empty dock has no track. In the full player a disabled row can still be
    // fading out above the queue. Its glyphs must reflect the ongoing session.
    val available = !compact || enabled
    val playing = available && model.playbackRequested
    fun tint(active: Boolean) = if (active) ink else ink.copy(alpha = if (compact) .65f else .38f)

    @Composable
    fun control(element: PlayerElement, size: Dp, label: Int, active: Boolean, action: () -> Unit,
                draw: @Composable (Color) -> Unit) {
        val description = stringResource(label)
        Box(modifier.playerElement(element)
            .clickable(null, pressIndication(PressFeedback.Transport, ink, size + 16.dp),
                enabled = enabled && active, role = Role.Button, onClick = action)
            .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
            draw(tint(active))
        }
    }
    control(PlayerElement.Previous, skipSize, R.string.media_previous, available && !model.personalFmPlaying, model::previous) {
        Icon(PlayerIcons.Previous, null, Modifier.size(skipSize), tint = it)
    }
    control(PlayerElement.Playback, playSize, if (playing) R.string.media_pause else R.string.media_play,
        available, model::togglePlay) {
        val loading = if (available) LocalPlaybackLoading.current ?: rememberLoadingMotion { model.buffering } else null
        TransportGlyph(playing, loading, playSize, it, if (compact) 20.dp else 28.dp,
            if (compact) 2.dp else 2.5.dp)
    }
    control(PlayerElement.Next, skipSize, R.string.media_next, available, model::next) {
        Icon(PlayerIcons.Next, null, Modifier.size(skipSize), tint = it)
    }
}

/** One timeline shared by the dock and full player, including a newly mounted endpoint. */
internal val LocalPlaybackLoading = staticCompositionLocalOf<LoadingMotion?> { null }

@Stable
internal class LoadingMotion {
    var blend by mutableFloatStateOf(0f)
        private set
    var spoke by mutableIntStateOf(0)
        private set
    val visible by derivedStateOf { blend > 0f }

    suspend fun follow(loading: Boolean, reduced: Boolean) {
        // Suppress short stalls, and bridge one or two missing samples during recovery.
        if (loading && blend == 0f) delay(160)
        if (!loading && !reduced && blend == 1f) delay(48)
        val target = if (loading) 1f else 0f
        if (reduced) blend = target
        else if (blend != target) animate(blend, target, animationSpec = tween(140, easing = CodaEaseInOut)) { value, _ ->
            blend = value
        }
        if (!loading) spoke = 0
        else if (!reduced) while (true) {
            // A stopped window has no frames. Suspend there instead of waking it on a timer.
            delay(80)
            withFrameMillis { spoke = (spoke + 1) % 8 }
        }
    }
}

@Composable
internal fun rememberLoadingMotion(buffering: () -> Boolean): LoadingMotion {
    val state = remember { LoadingMotion() }
    val latest by rememberUpdatedState(buffering)
    val reduced = LocalReducedMotion.current
    LaunchedEffect(state, reduced) {
        snapshotFlow { latest() }.collectLatest { state.follow(it, reduced) }
    }
    return state
}

/** The action label changes immediately. The spinner is purely decorative. */
@Composable
internal fun TransportGlyph(
    playing: Boolean, loading: LoadingMotion?, size: Dp, tint: Color, spinner: Dp, stroke: Dp,
) {
    val visible = loading?.visible == true
    Box(Modifier.size(maxOf(size, spinner)).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        val dim = if (!visible) Modifier else Modifier.graphicsLayer {
            val fraction = loading.blend
            alpha = 1f - fraction
            scaleX = 1f - .14f * fraction
            scaleY = scaleX
        }
        Box(dim) { PlaybackGlyph(playing, size, tint, announce = false) }
        // A small local surface keeps stroke rasterization independent of screen
        // coordinates. The idle play/pause glyph uses no extra graphics layer.
        if (visible) Spacer(Modifier.size(spinner).graphicsLayer {
            compositingStrategy = CompositingStrategy.Offscreen
        }.drawWithCache {
            val width = stroke.toPx()
            val radius = (this.size.minDimension - width) / 2f
            val tips = Array(8) { index ->
                val theta = index * PI / 4
                Offset(sin(theta).toFloat(), -cos(theta).toFloat()) * radius
            }
            onDrawBehind {
                val fraction = loading.blend
                val spoke = loading.spoke
                val scale = .86f + .14f * fraction
                repeat(8) { index ->
                    val age = (spoke + 8 - index) % 8
                    val tip = tips[index] * scale
                    drawLine(tint, center + tip * .53f, center + tip, width, StrokeCap.Round,
                        alpha = fraction * (1f - age * .11f))
                }
            }
        })
    }
}

@Composable
internal fun RepeatButton(model: CodaModel, modifier: Modifier, enabled: Boolean, size: Dp, compact: Boolean) {
    val mode = model.repeatMode
    val label = when (mode) {
        Player.REPEAT_MODE_ONE -> "单曲循环"
        Player.REPEAT_MODE_ALL -> "列表循环"
        else -> "顺序播放"
    }
    val single = animateFloatAsState(if (mode == Player.REPEAT_MODE_ONE) 1f else 0f,
        if (LocalReducedMotion.current) snap() else tween(180, easing = CodaEaseInOut), label = "Repeat one")
    val ink = LocalContentColor.current
    PlayerAction(modifier, selected = mode != Player.REPEAT_MODE_OFF && !model.personalFmPlaying,
        tint = ink, enabled = enabled, onClick = model::cycleRepeat) {
        val color = if (enabled || !compact && !model.personalFmPlaying) ink else ink.copy(alpha = .4f)
        Icon(PlayerIcons.Repeat, label, Modifier.size(size), tint = color)
        Text("1", Modifier.clearAndSetSemantics {}.graphicsLayer {
            alpha = single.value
            scaleX = .65f + .35f * single.value
            scaleY = scaleX
        }, color = color, fontSize = if (compact) 7.sp else 9.sp, lineHeight = if (compact) 8.sp else 10.sp)
    }
}
