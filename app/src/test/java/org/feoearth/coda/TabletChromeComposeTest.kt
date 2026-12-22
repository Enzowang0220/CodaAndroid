// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w900dp-h720dp-land-mdpi")
class TabletChromeComposeTest : CodaSettingsComposeFixture() {
    @Test fun wideBarLeavesTheMeasuredPlayerBetweenTwoSelectableShortcutGroups() {
        var selection by mutableStateOf(LandscapeShortcut.Home)
        var player = Rect.Zero
        val metrics = LandscapeBarMetrics(900.dp)
        render(true, content = {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                LandscapeCapsules(WindowInsets(0), metrics, selection, { selection = it }) {
                    Box(Modifier.fillMaxSize().onGloballyPositioned { player = it.boundsInRoot() }) {
                        Text("Player $selection")
                    }
                }
            }
        }) {
            awaitLabel("Player Home") { player != Rect.Zero }
            assertEquals(Rect(197f, 656f, 650f, 708f), player)
            val resources = RuntimeEnvironment.getApplication().resources
            for (item in LandscapeShortcut.ordered) {
                val label = resources.getString(item.title)
                val node = nodes().single { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
                assertTrue(node.boundsInRoot.right <= player.left || node.boundsInRoot.left >= player.right)
                node.press()
                awaitLabel("Player $item")
                assertEquals(item, selection)
            }
        }
    }

    @Test fun tabletDockUsesOneGestureInsetAndKeepsPhoneSpacingSeparate() {
        var inset by mutableIntStateOf(24)
        var phone by mutableStateOf(false)
        var player = Rect.Zero
        render(true, content = {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                LandscapeCapsules(WindowInsets(bottom = inset.dp), LandscapeBarMetrics(900.dp, phone = phone),
                    LandscapeShortcut.Home, {}) {
                    Box(Modifier.fillMaxSize().onGloballyPositioned { player = it.boundsInRoot() }) { Text("Bar $inset $phone") }
                }
            }
        }) {
            for (safe in listOf(24, 48, 0, 14)) {
                inset = safe
                awaitLabel("Bar $safe false")
                assertEquals(720f - maxOf(12, safe + 4), player.bottom, 0f)
                assertEquals(52f, player.height, 0f)
            }
            phone = true
            for (safe in listOf(0, 14, 24)) {
                inset = safe
                awaitLabel("Bar $safe true")
                assertEquals(720f - safe - 12, player.bottom, 0f)
            }
        }
    }

    @Test fun splitDetailKeepsHeaderAndSearchOutOfTheListAndReclaimsWidthInCompact() {
        var wide by mutableStateOf(true)
        render(true, content = {
            CompositionLocalProvider(LocalWideBrowse provides wide) {
                CollectionPanes(64.dp, header = { Text("Cover $it") }, search = { Text("Search") }) {
                    Text("List $it", Modifier.fillMaxSize())
                }
            }
        }) {
            val list = awaitLabel("List 588.0")
            val cover = awaitLabel("Cover 234.0")
            val search = awaitLabel("Search")
            assertEquals(312f, list.boundsInRoot.left, 0f)
            assertTrue(cover.boundsInRoot.right < list.boundsInRoot.left)
            assertTrue(search.boundsInRoot.bottom < cover.boundsInRoot.top)
            wide = false
            assertEquals(0f, awaitLabel("List 900.0").boundsInRoot.left, 0f)
            assertTrue(nodes().none { "Search" in it.labels })
        }
    }

    @Test fun separatingHingeResizesTheWholeSceneAndUnfoldingRestoresIt() {
        var hinge by mutableStateOf<SettingsHinge?>(SettingsHinge(IntRect(0, 300, 900, 320), vertical = false))
        render(true, content = {
            BoxWithConstraints(Modifier.fillMaxSize().avoidSeparatingHinge(hinge)) {
                Text("Pane ${constraints.maxWidth}x${constraints.maxHeight}", Modifier.fillMaxSize())
            }
        }) {
            assertEquals(Rect(0f, 320f, 900f, 720f), awaitLabel("Pane 900x400").boundsInRoot)
            hinge = SettingsHinge(IntRect(500, 0, 500, 720), vertical = true)
            assertEquals(Rect(0f, 0f, 500f, 720f), awaitLabel("Pane 500x720").boundsInRoot)
            hinge = null
            assertEquals(Rect(0f, 0f, 900f, 720f), awaitLabel("Pane 900x720").boundsInRoot)
        }
    }

    @Test fun coverFlowPreferenceDefaultsOnAndSurvivesRecreation() {
        val context = RuntimeEnvironment.getApplication()
        val preference = TabletCoverFlowPreference(context)
        assertTrue(preference.enabled)
        preference.toggle()
        assertFalse(TabletCoverFlowPreference(context).enabled)
        preference.toggle()
        assertTrue(TabletCoverFlowPreference(context).enabled)
    }
}
