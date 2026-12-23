// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

internal fun favoriteDescription(liked: Boolean?, local: Boolean): String = when (liked) {
    true -> if (local) "已收藏到本地" else "已收藏到「我喜欢」"
    false -> "未收藏"
    null -> "收藏状态未知"
}

internal fun favoriteIcon(liked: Boolean?) = if (liked == true) PlayerIcons.StarFilled else PlayerIcons.Star

@Composable
internal fun FavoriteMenuItem(model: CodaModel, track: Track, open: () -> Unit) {
    val liked = model.favoriteState(track)
    CodaMenuItem("收藏…", icon = favoriteIcon(liked),
        subtitle = favoriteDescription(liked, track.libraryProvider == null), onClick = open)
}

// A song row only marks a known favorite. Its menu is the interactive entry point.
@Composable
internal fun TrackFavoriteIndicator(model: CodaModel, track: Track) {
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        if (model.favoriteState(track) == true) {
            Icon(PlayerIcons.StarFilled, "已收藏", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun PlayerFavoriteButton(
    model: CodaModel, track: Track, tint: Color, selected: Boolean, onOpen: () -> Unit,
) = key(track.id) {
    val liked = model.favoriteState(track)
    val description = favoriteDescription(liked, track.libraryProvider == null)
    PlayerAction(Modifier.semantics {
        contentDescription = "收藏"
        stateDescription = description
    }, selected, tint, enabled = true, onClick = onOpen) {
        FavoriteGlyph(liked, tint)
    }
}

@Composable
internal fun FavoriteGlyph(
    liked: Boolean?, tint: Color, modifier: Modifier = Modifier.size(22.dp),
    selectedIcon: ImageVector = PlayerIcons.StarFilled,
) {
    val reduced = LocalReducedMotion.current
    val selection = animateFloatAsState(if (liked == true) 1f else 0f,
        if (reduced) snap() else tween(180, easing = CodaEaseInOut), label = "Favorite selection")
    val bounce = favoriteBounce(liked, reduced)
    Box(modifier.graphicsLayer {
        scaleX = bounce.value
        scaleY = scaleX
    }) {
        Icon(PlayerIcons.Star, null, Modifier.matchParentSize().graphicsLayer {
            val fill = selection.value
            alpha = 1f - fill
            scaleX = 1f - .24f * fill
            scaleY = scaleX
        }, tint)
        Icon(selectedIcon, null, Modifier.matchParentSize().graphicsLayer {
            val fill = selection.value
            alpha = fill
            scaleX = .76f + .24f * fill
            scaleY = scaleX
        }, tint)
    }
}

/** Only a known change to liked should pulse. Resolving an unknown state or mounting
 * an already liked song (including after switching layouts) is not a new favorite. */
@Composable
internal fun favoriteBounce(liked: Boolean?, reduced: Boolean): State<Float> {
    val scale = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(liked) }
    LaunchedEffect(liked, reduced) {
        val added = previous == false && liked == true
        previous = liked
        when {
            reduced -> scale.snapTo(1f)
            added -> {
                scale.animateTo(1.12f, tween(100, easing = CodaEaseOut))
                scale.animateTo(1f, spring(.6f, 504f, visibilityThreshold = .001f))
            }
            scale.value != 1f -> scale.animateTo(1f, tween(120, easing = CodaEaseOut))
        }
    }
    return scale.asState()
}
