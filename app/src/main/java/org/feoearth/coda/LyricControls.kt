// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** A brief buffer or a track change with lyrics still pending must not reveal the
 * controls. A real pause, a page switch or resolved missing lyrics should reveal them. */
@Composable
internal fun rememberLyricControlsHidden(
    lyricsPage: Boolean, playing: Boolean, buffering: Boolean, touchExploration: Boolean, noLyrics: Boolean,
): MutableState<Boolean> = rememberSaveable(lyricsPage, playing || buffering, touchExploration, noLyrics) {
    mutableStateOf(false)
}

@Composable
internal fun LyricAnnotationButtons(
    model: CodaModel, visible: Boolean, modifier: Modifier, enabled: Boolean = true, availableHeight: Dp = 44.dp,
) {
    val lines = if (visible) model.lyricsStore.forTrack(model.current).document?.lines.orEmpty() else emptyList()
    val romanization = remember(lines) { lines.any { !it.romanization.isNullOrBlank() } }
    val translation = remember(lines) { lines.any { !it.translation.isNullOrBlank() } }
    LyricAnnotationActions(romanization, translation, availableHeight, modifier, enabled,
        model.showRomanization, model.showTranslation, model::changeLyricRomanization, model::changeLyricTranslation)
}

private data class AnnotationLayout(val romanization: Boolean, val translation: Boolean, val stacked: Boolean)

/** Floating controls stack at the trailing edge. Split footers and short windows keep both 44 dp targets. */
@Composable
internal fun LyricAnnotationActions(
    romanization: Boolean, translation: Boolean, availableHeight: Dp, modifier: Modifier, enabled: Boolean,
    showRomanization: Boolean, showTranslation: Boolean, onRomanization: (Boolean) -> Unit, onTranslation: (Boolean) -> Unit,
) {
    val gap = 8.dp
    val layout = AnnotationLayout(romanization, translation,
        romanization && translation && availableHeight >= PlayerMetadataPlan.ActionSize * 2 + gap)
    val reduced = LocalReducedMotion.current
    AnimatedContent(layout, modifier, contentAlignment = Alignment.BottomEnd, transitionSpec = {
        if (reduced) (EnterTransition.None togetherWith ExitTransition.None).using(null)
        else topActionEnter(false) togetherWith topActionExit(false)
    }, label = "Lyrics annotations") { displayed ->
        val active = displayed == layout
        val input = if (active) Modifier else Modifier.inactivePage()
        val buttons: @Composable () -> Unit = {
            if (displayed.romanization) PlayerButton(PlayerIcons.Romanization, "罗马音",
                selected = showRomanization, enabled = enabled && active) { onRomanization(!showRomanization) }
            if (displayed.translation) PlayerButton(PlayerIcons.Translation, "歌词翻译",
                selected = showTranslation, enabled = enabled && active) { onTranslation(!showTranslation) }
        }
        if (displayed.stacked) Column(input, verticalArrangement = Arrangement.spacedBy(gap)) { buttons() }
        else Row(input, horizontalArrangement = Arrangement.spacedBy(gap)) { buttons() }
    }
}
