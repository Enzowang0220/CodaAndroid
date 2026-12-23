// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w900dp-h720dp-land-mdpi")
class DockSeekComposeTest : CodaSettingsComposeFixture() {
    @Test fun horizontalIntentOnly() = exercise(LayoutDirection.Ltr)
    @Test fun mirrored() = exercise(LayoutDirection.Rtl)

    private fun exercise(direction: LayoutDirection) {
        val state = PlayerSliderState(holdOnRelease = false)
        val commits = mutableListOf<Float>()
        var taps = 0
        var pulls = 0
        var starts = 0
        render(true, content = {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().height(52.dp)
                        .playerVerticalDrag(true, direction = -1, onEnd = { _, _ -> pulls++ })) {
                        Box(Modifier.fillMaxSize().dockSeek(state, true, { starts++ }, commits::add)) {
                            Text("Track", Modifier.fillMaxWidth().height(44.dp).clickable { taps++ })
                            PlayerSlider(state, { 0f }, "播放进度", 3.dp,
                                Modifier.align(Alignment.BottomCenter).padding(horizontal = DockRailInset)
                                    .graphicsLayer { translationY = 8.dp.toPx() },
                                height = 24.dp, parentGesture = true, commit = commits::add)
                        }
                    }
                }
            }
        }) {
            awaitLabel("Track")
            var start = 0L
            fun send(action: Int, x: Int, y: Int) {
                if (action == MotionEvent.ACTION_DOWN) start = SystemClock.uptimeMillis()
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x.toFloat(), y.toFloat(), 0)
                try { dispatchTouchEvent(event) } finally { event.recycle() }
            }
            send(MotionEvent.ACTION_DOWN, 155, 27)
            send(MotionEvent.ACTION_UP, 155, 27)
            assertEquals(1, taps)
            send(MotionEvent.ACTION_DOWN, 100, 37)
            send(MotionEvent.ACTION_MOVE, 101, 16)
            send(MotionEvent.ACTION_UP, 103, 1)
            assertEquals(1, pulls)
            assertEquals(0, starts)
            send(MotionEvent.ACTION_DOWN, 100, 17)
            assertFalse(state.touching)
            send(MotionEvent.ACTION_MOVE, 450, 22)
            assertEquals(.5f, state.position(0f), .001f)
            assertTrue(state.touching)
            assertTrue(commits.isEmpty())
            send(MotionEvent.ACTION_UP, 665, 34)
            assertFalse(state.touching)
            assertEquals(if (direction == LayoutDirection.Ltr) .75f else .25f, commits.single(), .001f)
            send(MotionEvent.ACTION_DOWN, 170, 28)
            send(MotionEvent.ACTION_MOVE, 500, 24)
            send(MotionEvent.ACTION_CANCEL, 500, 24)
            assertFalse(state.touching)
            assertEquals(1, commits.size)
            send(MotionEvent.ACTION_DOWN, 450, 46)
            send(MotionEvent.ACTION_UP, 450, 46)
            assertEquals(.5f, commits.last(), .001f)
            assertEquals(2, commits.size)
            assertEquals(1, taps)
            assertEquals(1, pulls)
        }
    }
}
