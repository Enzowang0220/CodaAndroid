// SPDX-License-Identifier: AGPL-3.0-or-later
// Coda v0.1.7 SongCollectionSplitPage and SplitDetailSidebarHeader.
package org.feoearth.coda

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Only the detail page owns this column. Its list is measured with the remaining width. */
@Composable
internal fun CollectionPanes(
    bottom: Dp, header: @Composable (Dp) -> Unit, search: (@Composable () -> Unit)? = null,
    content: @Composable (Dp) -> Unit,
) {
    val wide = LocalWideBrowse.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val left = if (wide) tabletDetailWidth(maxWidth) else 0.dp
        val available = (maxHeight - bottom).coerceAtLeast(0.dp)
        Row(Modifier.fillMaxSize()) {
            if (wide) {
                Column(Modifier.width(left).fillMaxHeight().padding(start = 24.dp, end = 16.dp, bottom = bottom).imePadding()) {
                    if (search != null) Box(Modifier.padding(top = 8.dp)) { search() }
                    // Retain the fixed search field even when a short split or large fonts
                    // require the cover and controls to scroll within their own pane.
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        header(tabletArtworkSize(left, available, search != null))
                    }
                }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) { content(maxWidth) }
        }
    }
}

internal fun tabletArtworkSize(width: Dp, height: Dp, search: Boolean): Dp {
    val reserved = (if (search) 76.dp else 24.dp) + if (height < 480.dp) 196.dp else 228.dp
    val byWidth = ((width.value - 40) * .86f).roundToInt().dp
    return minOf(280.dp, byWidth, height - reserved).coerceAtLeast(112.dp)
}

/** Keep the original playback index and stable provider key in either column. */
internal fun androidx.compose.foundation.lazy.LazyListScope.collectionRows(
    count: Int, width: Dp, wide: Boolean, key: (Int) -> String, contentType: String,
    cell: @Composable (Int) -> Unit,
) {
    val columns = if (wide && width >= 700.dp) 2 else 1
    val rows = (count + columns - 1) / columns
    items(rows, key = key, contentType = { contentType }) { row ->
        if (columns == 1) cell(row)
        else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Box(Modifier.weight(1f)) { cell(row) }
            Box(Modifier.weight(1f)) { if (row + rows < count) cell(row + rows) }
        }
    }
}
