// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26, 35], qualifiers = "w320dp-h720dp-port-mdpi")
class QueueDragComposeTest : CodaSettingsComposeFixture() {
    @Test fun pointerMotionWithinARowDoesNotRecomposeTheQueueAndCancelRestoresIt() {
        val rows = List(1_000) { QueueSlot("slot-$it", Track("$it", "Song [$it]", "Artist")) }
        val queue = PlaybackQueue(1, rows, rows[0].id)
        render(false, content = {
            val scope = rememberCoroutineScope()
            val context = LocalContext.current
            val controls = remember { PlaybackQueueControls({}) { null } }
            val sync = remember { DeviceSync(context, scope, controls, { false }, { false }, { false }, {}, {}, {}) }
            QueuePanel(queue, controls, sync)
        }) {
            val start = awaitLabel("Song [4]").boundsInRoot.center.y
            val next = awaitLabel("Song [5]").boundsInRoot.center.y
            val down = SystemClock.uptimeMillis()
            fun settle(ms: Long) {
                // LazyColumn subcomposition runs during measurement. This fixture
                // pauses automatic traversals, so drive each drag frame explicitly.
                var remaining = ms
                while (remaining > 0) {
                    Snapshot.sendApplyNotifications()
                    shadowOf(Looper.getMainLooper()).idleFor(minOf(16L, remaining), TimeUnit.MILLISECONDS)
                    (getChildAt(0) as RootForTest).measureAndLayoutForTest()
                    remaining -= 16
                }
            }
            fun touch(action: Int, y: Float) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, width - 24f, y, 0)
                try { dispatchTouchEvent(event) } finally { event.recycle() }
                settle(32)
            }
            touch(MotionEvent.ACTION_DOWN, start)
            touch(MotionEvent.ACTION_MOVE, start + 20f) // beyond touch slop, before the next row
            settle(250)
            assertFalse(nodes().any { "Song [4]" in it.labels })
            val before = changeBatches
            for (i in 1..12) touch(MotionEvent.ACTION_MOVE, start + 10 + i)
            assertEquals(before, changeBatches)
            touch(MotionEvent.ACTION_MOVE, next)
            settle(400)
            assertEquals(start, awaitLabel("Song [5]").boundsInRoot.center.y, 1f)
            touch(MotionEvent.ACTION_CANCEL, next)
            settle(400)
            assertEquals(start, awaitLabel("Song [4]").boundsInRoot.center.y, 1f)
            assertEquals(next, awaitLabel("Song [5]").boundsInRoot.center.y, 1f)
        }
    }
}
