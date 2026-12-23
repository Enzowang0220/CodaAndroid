// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w320dp-h720dp-port-mdpi")
class PlayerGestureComposeTest : CodaSettingsComposeFixture() {
    @Test
    @Config(qualifiers = "w900dp-h720dp-land-mdpi")
    fun resizingWhileSwitchingTabsPreservesEachPageAndHidesItsNeighbours() {
        var tab by mutableStateOf(PhoneTab.Home)
        var width by mutableStateOf(900)
        val mounted = mutableSetOf<PhoneTab>()
        val creations = mutableMapOf<PhoneTab, Int>()
        render(true, content = {
            val layout = rememberBrowseLayout(width.dp, 720.dp, width.dp)
            RetainedPhoneTabs(tab, Modifier.width(width.dp).fillMaxHeight(), settings = null, slide = false) { page, visible ->
                DisposableEffect(page) {
                    creations[page] = (creations[page] ?: 0) + 1
                    onDispose { mounted.remove(page) }
                }
                SideEffect { if (visible) mounted.add(page) else mounted.remove(page) }
                Text("Page $page $layout")
            }
        }) {
            awaitLabel("Page Home WideTablet")
            tab = PhoneTab.Library
            awaitLabel("Page Library WideTablet")
            width = 730
            awaitLabel("Page Library CompactTablet")
            tab = PhoneTab.Home
            awaitLabel("Page Home CompactTablet")
            width = 790
            tab = PhoneTab.Library
            awaitLabel("Page Library WideTablet")
            assertEquals(setOf(tab), mounted)
            assertEquals(mapOf(PhoneTab.Home to 1, PhoneTab.Library to 1), creations)
            assertTrue(nodes().none { node -> node.labels.any { it.contains("Page Home") } })
        }
    }

    @Test
    @Config(qualifiers = "w900dp-h720dp-land-mdpi")
    fun widePlayerClipsItsFixedForegroundAtTheMovingShellOrigin() {
        lateinit var shared: PlayerSharedLayout
        render(true, content = {
            val scope = rememberCoroutineScope()
            val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
            shared = remember(window) {
                val motion = PlayerSharedMotion(scope, false)
                motion.dock = PlayerDockAnchor(Rect(180f, 640f, 720f, 704f), window)
                motion.pull(-480f, 640f)
                PlayerSharedLayout(motion, true, true, PlayerMotionStyle.Pad, window)
            }
            Box(Modifier.fillMaxSize().then(shared.shellLayer)) {
                Box(Modifier.fillMaxSize().then(shared.foregroundLayer)
                    .onGloballyPositioned { shared.cover.fullViewport = it }) { Text("Wide") }
            }
        }) {
            awaitLabel("Wide") { shared.cover.fullViewport != null }
            val viewport = requireNotNull(shared.cover.fullViewport)
            assertEquals(Offset(45f, 160f), viewport.localToRoot(Offset.Zero))
            assertEquals(Offset(345f, 360f), viewport.localToRoot(Offset(300f, 200f)))
        }
    }

    @Test fun dockAndFullPlayerCanSeekCancelAndInterruptEachOther() {
        lateinit var motion: PlayerSharedMotion
        render(false, content = {
            val scope = rememberCoroutineScope()
            motion = remember { PlayerSharedMotion(scope, false) }
            val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
            Box(Modifier.fillMaxSize()) {
                val shared = remember(window) { PlayerSharedLayout(motion, false, true, PlayerMotionStyle.PhonePortrait, window) }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    PlayerMiniSurface(shared, 52.dp, true, {}) {
                        Row(Modifier.height(52.dp)) {
                            Text("Mini", Modifier.playerElement(PlayerElement.Title))
                            Box(Modifier.playerElement(PlayerElement.Playback)) { PlaybackGlyph(false, 23.dp, Color.Black) }
                        }
                    }
                    if (motion.showPlayer) {
                        CompositionLocalProvider(LocalPlayerEndpoint provides PlayerEndpoint(shared, mini = false)) {
                            Box(Modifier.fillMaxSize().then(shared.shellLayer)) {
                                Column(Modifier.fillMaxSize().then(shared.foregroundLayer)
                                    .onGloballyPositioned { shared.cover.fullViewport = it }) {
                                    Text("Full", Modifier.playerElement(PlayerElement.Title))
                                    Box(Modifier.playerElement(PlayerElement.Playback)) { PlaybackGlyph(true, 46.dp, Color.White) }
                                }
                            }
                        }
                    }
                    if (motion.moving) PlayerElementOverlay(shared, Modifier.matchParentSize())
                }
            }
        }) {
            fun advance(frames: Int) = repeat(frames) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(16, TimeUnit.MILLISECONDS)
            }
            awaitLabel("Mini")
            motion.pull(-150f, 500f)
            assertEquals(.3f, motion.frame.open, .002f)
            advance(10)
            assertEquals(.3f, motion.frame.open, .002f)
            motion.pull(-305f, 500f)
            advance(4)
            assertEquals(.61f, motion.frame.open, .002f)
            motion.cancelPull()
            awaitLabel("Mini") { !motion.moving }
            assertFalse(motion.settledOpen)
            motion.request(true, reduceMotion = false)
            advance(8)
            assertTrue(motion.frame.open in .001f.. .999f)
            motion.request(false, reduceMotion = false)
            advance(5)
            motion.request(true, reduceMotion = false)
            awaitLabel("Full") { !motion.moving }
            assertEquals(1f, motion.frame.open, 0f)
            motion.pull(250f, 500f)
            advance(7)
            assertEquals(.5f, motion.frame.open, .002f)
            motion.release(true, -100f, false)
            awaitLabel("Full") { !motion.moving }
            motion.pull(210f, 500f)
            motion.request(false, reduceMotion = true)
            awaitLabel("Mini") { !motion.moving }
            assertEquals(0f, motion.frame.open, 0f)
        }
    }
}
