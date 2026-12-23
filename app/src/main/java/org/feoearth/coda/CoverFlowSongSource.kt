// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.runtime.*

/** Scoped to a single visible destination. The overlay uses the same filtered,
 * ordered rows as the list, including the offline scope for repeated tracks. */
internal val LocalCoverFlowSongs = compositionLocalOf<CoverFlowSongSource?> { null }

@Stable
internal class CoverFlowSongSource {
    var tracks by mutableStateOf<List<Track>?>(null, referentialEqualityPolicy())
        private set
    var downloads by mutableStateOf<List<OfflineAudioRecord>?>(null, referentialEqualityPolicy())
        private set
    var loading by mutableStateOf(true)
        private set

    @Composable
    fun PublishTracks(rows: List<Track>, busy: Boolean) {
        SideEffect {
            tracks = rows
            loading = busy
        }
    }

    @Composable
    fun PublishDownloads(rows: List<OfflineAudioRecord>) {
        SideEffect {
            downloads = rows
            loading = false
        }
    }
}
