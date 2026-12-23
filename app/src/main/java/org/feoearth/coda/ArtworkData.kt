// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Use the in-memory index during composition. Only verify candidates or cold
 * misses on IO, before falling back to the network. Scope the state to the URL
 * so a reused row cannot show the previous track's file while a lookup runs. */
@Composable
internal fun rememberArtworkData(raw: String, pixels: Int, offlineOnly: Boolean = false): Any? {
    if (raw.isBlank()) return null
    if (raw.startsWith("file:") || raw.startsWith("content:")) return raw
    val context = LocalContext.current
    val store = remember(context) { OfflineMetadataStore.obtain(context) }
    return key(store, raw, pixels, offlineOnly) {
        val ready = remember { store.isArtworkIndexReady }
        val candidate = remember { store.peekIndexedArtworkFile(raw) }
        if (ready && candidate == null) {
            remember { if (offlineOnly) null else coverUrl(raw, pixels) }
        } else {
            produceState<Any?>(candidate) {
                value = withContext(Dispatchers.IO) {
                    store.artworkFile(raw) ?: if (offlineOnly) null else coverUrl(raw, pixels)
                }
            }.value
        }
    }
}
