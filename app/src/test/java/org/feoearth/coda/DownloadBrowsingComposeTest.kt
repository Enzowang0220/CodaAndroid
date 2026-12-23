// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26, 35], qualifiers = "w320dp-h720dp-port-mdpi")
class DownloadBrowsingComposeTest : CodaSettingsComposeFixture() {
    @Test fun reusedArtworkSlotDropsOldFileAndKeepsOfflineMissLocal() {
        val store = OfflineMetadataStore.obtain(RuntimeEnvironment.getApplication())
        val first = "https://p1.music.126.net/first.jpg"
        val second = "https://p1.music.126.net/next.jpg"
        val file = requireNotNull(store.saveArtwork(first, byteArrayOf(1, 2, 3, 4)))
        idleUntil { store.isArtworkIndexReady }
        var source by mutableStateOf(first)
        var offline by mutableStateOf(true)
        val stale = mutableListOf<Any?>()
        render(false, content = {
            val url = source
            val data = rememberArtworkData(url, 128, offline)
            SideEffect { if (url == second && data is File) stale.add(data) }
            Text(when (data) {
                file -> "first cached"
                null -> "offline miss"
                else -> data.toString()
            })
        }) {
            awaitLabel("first cached")
            source = second
            awaitLabel("offline miss")
            offline = false
            awaitLabel(coverUrl(second, 128))
            source = first
            awaitLabel("first cached")
            assertTrue(stale.isEmpty())
        }
    }

    @Test fun filteringAlwaysPublishesTheLatestQueryAndClearsRowsOnAccountChange() {
        fun record(scope: String, index: Int) = OfflineAudioRecord(
            "asset-$index", scope, Track("$index", "歌 $index", "歌手"), "$index.flac",
            OfflineAudioQualityMeta(AudioQuality.Lossless, bytes = index.toLong()),
        )
        var rows by mutableStateOf(List(3_000) { record("42", it) })
        var sort by mutableStateOf(DownloadSort.Original)
        var search by mutableStateOf("")
        val leaked = mutableListOf<String>()
        render(false, content = {
            val current = rows
            val result = rememberDownloadRows(current, search, sort)
            val first = result?.records?.firstOrNull()
            SideEffect {
                if (first != null && current.first().scope != first.scope) leaked.add(first.scope)
            }
            Text(if (first == null) "empty" else first.scope + "/" + first.trackId + "/" + result.records.size)
        }) {
            awaitLabel("42/0/3000")
            sort = DownloadSort.Size
            search = "歌 2"
            awaitLabel("42/2999/")
            search = "歌 27"
            sort = DownloadSort.Title
            rows = listOf(record("77", 27), record("77", 17))
            awaitLabel("77/27/1")
            search = "missing"
            awaitLabel("empty")
            search = ""
            sort = DownloadSort.Original
            awaitLabel("77/27/2")
            assertTrue(leaked.isEmpty())
        }
    }
}
