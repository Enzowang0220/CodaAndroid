// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26, 35], qualifiers = "zh-rCN-w320dp-h720dp-port-mdpi")
class FavoriteControlsTest : CodaSettingsComposeFixture() {
    @Test fun deviceAndCloudTargetsHaveAlignedArtworkAndSeparateActionLabels() {
        var picked = ""
        render(false, content = {
            Column {
                FavoriteRow("本地收藏", "已包含这首歌", null, true, false,
                    Modifier.clickable { picked = "local" }, local = true)
                FavoriteRow("我喜欢的音乐", "红心歌曲", null, null, false,
                    Modifier.clickable { picked = "query" }, queryable = true)
            }
        }) {
            val first = awaitLabel("本地收藏")
            val second = awaitLabel("我喜欢的音乐")
            assertEquals(first.boundsInRoot.left, second.boundsInRoot.left, 0f)
            assertEquals(first.boundsInRoot.height, second.boundsInRoot.height, 0f)
            assertTrue("已包含这首歌" in first.labels)
            assertTrue("查询" in second.labels)
            second.press()
            assertEquals("query", picked)
            first.press()
            assertEquals("local", picked)
        }
    }

    @Test fun creationRetainsItsDraftAndOnlyAcceptsNonBlankNames() {
        val draft = FavoriteDraft(null)
        var created = ""
        var cancelled = false
        render(false, content = {
            FavoriteEditor(draft, working = false, ready = true, player = false,
                cancel = { cancelled = true }, save = { created = draft.title })
        }) {
            awaitLabel("在本地新建歌单")
            fun button(label: String) = nodes().first {
                label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }
            assertTrue(SemanticsProperties.Disabled in button("创建并收藏").config)
            val input = nodes().firstNotNullOf { it.config.getOrNull(SemanticsActions.SetText)?.action }
            assertTrue(input(AnnotatedString("夏夜")))
            awaitLabel("在本地新建歌单") { SemanticsProperties.Disabled !in button("创建并收藏").config }
            button("创建并收藏").press()
            assertEquals("夏夜", created)
            button("取消新建歌单").press()
            assertTrue(cancelled)
        }
    }
}
