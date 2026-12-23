// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26, 35], qualifiers = "w320dp-h720dp-port-notnight-mdpi")
class RailGestureTest : CodaSettingsComposeFixture() {
    private var start = 0L

    private fun ComposeView.touch(action: Int, x: Int, y: Int = 23) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) start = now
        val event = MotionEvent.obtain(start, now, action, x.toFloat(), y.toFloat(), 0)
        try { dispatchTouchEvent(event) } finally { event.recycle() }
    }

    private fun ComposeView.frames(count: Int) {
        repeat(count) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(16, TimeUnit.MILLISECONDS)
            (getChildAt(0) as? RootForTest)?.measureAndLayoutForTest()
        }
    }

    @Test fun dockKeepsLiveChangesInOrderEvenBeforeTheNextFrame() {
        val taps = mutableListOf<PhoneTab>()
        val drag = mutableListOf<PhoneTab>()
        render(false, {
            Column {
                DockTabs(PhoneTab.Home, taps::add, drag::add)
                Text("ready")
            }
        }) {
            awaitLabel("ready")
            touch(MotionEvent.ACTION_DOWN, 48)
            touch(MotionEvent.ACTION_MOVE, 149)
            touch(MotionEvent.ACTION_MOVE, 166)
            touch(MotionEvent.ACTION_MOVE, 266)
            touch(MotionEvent.ACTION_UP, 42)
            assertEquals(listOf(PhoneTab.Explore, PhoneTab.Library, PhoneTab.Home), drag)
            assertTrue(taps.isEmpty())
            touch(MotionEvent.ACTION_DOWN, 160)
            touch(MotionEvent.ACTION_UP, 160)
            frames(3)
            assertEquals(listOf(PhoneTab.Explore), taps)
            assertEquals(3, drag.size)
        }
    }

    @Test fun releaseUsesUpSampleOnceAndCancelOrResizeCannotChangeSelection() {
        val changes = mutableListOf<Int>()
        var direction by mutableStateOf(LayoutDirection.Ltr)
        var width by mutableIntStateOf(320)
        render(false, {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(Modifier.fillMaxSize()) {
                    CodaSegmentedControl(listOf("A", "B", "C"), 0, "test",
                        Modifier.width(width.dp), glass = false, onSelect = changes::add)
                }
            }
        }) {
            awaitLabel("B")
            touch(MotionEvent.ACTION_DOWN, 50)
            touch(MotionEvent.ACTION_MOVE, 154)
            assertTrue(changes.isEmpty())
            touch(MotionEvent.ACTION_UP, 276)
            assertEquals(listOf(2), changes)
            touch(MotionEvent.ACTION_DOWN, 50)
            touch(MotionEvent.ACTION_MOVE, 158)
            touch(MotionEvent.ACTION_CANCEL, 156)
            assertEquals(listOf(2), changes)
            touch(MotionEvent.ACTION_DOWN, 40)
            touch(MotionEvent.ACTION_MOVE, 155)
            width = 240
            frames(5)
            touch(MotionEvent.ACTION_UP, 202)
            assertEquals(listOf(2), changes)
            direction = LayoutDirection.Rtl
            width = 320
            frames(5)
            touch(MotionEvent.ACTION_DOWN, 273)
            touch(MotionEvent.ACTION_MOVE, 167)
            touch(MotionEvent.ACTION_UP, 48)
            assertEquals(listOf(2, 2), changes)
        }
    }

    @Test fun switchKeepsNormalTapsAndCommitsOnlyWhereTheDragEnded() {
        val changes = mutableListOf<Boolean>()
        render(false, {
            Box(Modifier.fillMaxSize()) { SettingsToggle("toggle", false, changes::add) }
        }) {
            awaitLabel("toggle")
            touch(MotionEvent.ACTION_DOWN, 260)
            touch(MotionEvent.ACTION_MOVE, 296)
            touch(MotionEvent.ACTION_UP, 260)
            assertTrue(changes.isEmpty())
            touch(MotionEvent.ACTION_DOWN, 261)
            touch(MotionEvent.ACTION_MOVE, 275)
            touch(MotionEvent.ACTION_UP, 297)
            assertEquals(listOf(true), changes)
            touch(MotionEvent.ACTION_DOWN, 88)
            touch(MotionEvent.ACTION_UP, 88)
            frames(3)
            assertEquals(listOf(true, true), changes)
        }
    }

    @Test fun verticalScrubsNeverActivateTheTabUnderTheFinger() {
        val selected = mutableListOf<PhoneTab>()
        render(false, {
            Column {
                DockTabs(PhoneTab.Home, selected::add, selected::add)
                Text("ready")
            }
        }) {
            awaitLabel("ready")
            touch(MotionEvent.ACTION_DOWN, 150, 44)
            touch(MotionEvent.ACTION_MOVE, 152, 14)
            touch(MotionEvent.ACTION_UP, 151, 12)
            frames(4)
            assertTrue(selected.isEmpty())
            touch(MotionEvent.ACTION_DOWN, 150, 24)
            touch(MotionEvent.ACTION_UP, 150, 24)
            frames(4)
            assertEquals(listOf(PhoneTab.Explore), selected)
        }
    }

    @Test fun verticalGestureFromASegmentStillScrollsTheParent() {
        val list = LazyListState()
        val changes = mutableListOf<Int>()
        render(false, {
            LazyColumn(Modifier.fillMaxSize(), state = list) {
                item { CodaSegmentedControl(listOf("A", "B", "C"), 0, "test", glass = false, onSelect = changes::add) }
                items(30) { Text("item $it", Modifier.height(64.dp)) }
            }
        }) {
            awaitLabel("B")
            touch(MotionEvent.ACTION_DOWN, 153, 44)
            frames(2)
            touch(MotionEvent.ACTION_MOVE, 154, 30)
            frames(2)
            touch(MotionEvent.ACTION_MOVE, 154, 8)
            frames(2)
            touch(MotionEvent.ACTION_UP, 154, 6)
            frames(4)
            assertTrue(list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0)
            assertTrue(changes.isEmpty())
        }
    }

    @Test fun wideShortcutCommitsAQuickDragOnceAndCancelsWithoutOpeningAnotherPage() {
        val results = mutableListOf<LandscapeShortcut>()
        val metrics = LandscapeBarMetrics(900.dp)
        var selected by mutableStateOf(LandscapeShortcut.Home)
        render(true, {
            Box(Modifier.fillMaxSize()) {
                LandscapeCapsules(WindowInsets(0), metrics, selected, {
                    selected = it
                    results += it
                }) { Text("ready") }
            }
        }) {
            awaitLabel("ready")
            fun x(i: Int) = (metrics.inset.value + 4 + metrics.cell.value * (i + .5f)).toInt()
            touch(MotionEvent.ACTION_DOWN, x(1))
            frames(18)
            assertTrue(results.isEmpty())
            touch(MotionEvent.ACTION_CANCEL, x(1))
            frames(4)
            assertTrue(results.isEmpty())
            touch(MotionEvent.ACTION_DOWN, x(0))
            touch(MotionEvent.ACTION_MOVE, x(1))
            touch(MotionEvent.ACTION_UP, x(2))
            frames(4)
            assertEquals(listOf(LandscapeShortcut.Library), results)
            touch(MotionEvent.ACTION_DOWN, x(2))
            touch(MotionEvent.ACTION_UP, x(2))
            frames(4)
            assertEquals(listOf(LandscapeShortcut.Library, LandscapeShortcut.Library), results)
        }
    }

    @Test fun unselectedCapsulePreviewsOnDownAndClearsOnCancellation() {
        var reduced by mutableStateOf(false)
        lateinit var motion: ShortcutMotion
        val changes = mutableListOf<Int>()
        render(false, {
            CompositionLocalProvider(LocalReducedMotion provides reduced) {
                motion = rememberShortcutMotion(-1, 3)
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.size(300.dp, 48.dp)
                        .railDrag(motion.position, false, 3, hold = motion::hold, select = changes::add)) { Text("ready") }
                }
            }
        }) {
            awaitLabel("ready")
            touch(MotionEvent.ACTION_DOWN, 150)
            frames(6)
            assertEquals(1f, motion.position.value, .001f)
            assertTrue(motion.elevation > .1f && motion.opacity > .1f)
            assertTrue(changes.isEmpty())
            touch(MotionEvent.ACTION_CANCEL, 150)
            frames(52)
            assertFalse(motion.visible)
            assertEquals(0f, motion.elevation, .001f)
            assertTrue(changes.isEmpty())
            reduced = true
            frames(3)
            touch(MotionEvent.ACTION_DOWN, 244)
            frames(3)
            assertEquals(2f, motion.position.value, .001f)
            assertEquals(0f, motion.elevation, .001f)
            touch(MotionEvent.ACTION_MOVE, 158)
            touch(MotionEvent.ACTION_UP, 30)
            frames(4)
            assertEquals(listOf(0), changes)
            assertFalse(motion.visible)
        }
    }
}
