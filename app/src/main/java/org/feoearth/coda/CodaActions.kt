// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun CodaAction(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    prominent: Boolean = false, selected: Boolean? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val focused by interactions.collectIsFocusedAsState()
    val feedback = pressIndication(PressFeedback.Card, colors.onSurface)
    val action = if (selected == null) Modifier.clickable(interactions, indication = feedback, enabled = enabled,
        role = Role.Button, onClick = onClick)
    else Modifier.selectable(selected, interactions, indication = feedback, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    val tint = when {
        prominent -> CodaRed
        selected == true -> colors.primary.copy(alpha = .18f)
        else -> Color.Transparent
    }
    val ink = when {
        prominent -> Color.White
        selected == true -> colors.primary
        else -> colors.onSurface
    }
    Box(modifier.then(action).alpha(if (enabled) 1f else .46f).background(tint, CircleShape)
        .then(if (focused) Modifier.border(2.dp, colors.primary, CircleShape) else Modifier)) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            Row(Modifier.align(Alignment.Center).heightIn(min = 44.dp).padding(horizontal = 15.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                content = content)
        }
    }
}

@Composable
internal fun CodaFilter(
    selected: Boolean, onClick: () -> Unit, leadingIcon: (@Composable () -> Unit)? = null, label: @Composable () -> Unit,
) = CodaAction(onClick, selected = selected) {
    leadingIcon?.invoke()
    label()
}

@Composable
internal fun CodaCheck(checked: Boolean) {
    val reduced = LocalReducedMotion.current
    val fill = animateFloatAsState(if (checked) 1f else 0f,
        if (reduced) snap() else if (checked) spring(.72f, 560f, visibilityThreshold = .001f)
        else tween(145, easing = CodaEaseOut), label = "Selection mark")
    SelectionMark(fill, 24.dp, Modifier.size(48.dp), MaterialTheme.colorScheme.outline)
}

/** Draw both states in one pass. Large selection lists need no layers per mark. */
@Composable
internal fun SelectionMark(fill: State<Float>, diameter: Dp, modifier: Modifier, outline: Color? = null) {
    Spacer(modifier.drawWithCache {
        val radius = diameter.toPx() / 2f
        val ring = Stroke(1.5.dp.toPx())
        val pen = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val center = size.center
        val tick = Path().apply {
            moveTo(center.x - 5.5.dp.toPx(), center.y)
            lineTo(center.x - 1.5.dp.toPx(), center.y + 4.dp.toPx())
            lineTo(center.x + 5.5.dp.toPx(), center.y - 4.dp.toPx())
        }
        onDrawBehind {
            val value = fill.value
            val alpha = value.coerceIn(0f, 1f)
            if (outline != null && alpha < 1f) drawCircle(outline, radius - ring.width / 2f, alpha = 1f - alpha, style = ring)
            if (alpha > 0f) scale(.65f + .35f * value) {
                drawCircle(CodaRed, radius, alpha = alpha)
                drawPath(tick, Color.White, alpha = alpha, style = pen)
            }
        }
    })
}
