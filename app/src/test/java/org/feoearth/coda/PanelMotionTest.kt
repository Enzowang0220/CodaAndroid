// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w900dp-h720dp-land-mdpi")
class PanelMotionTest : CodaSettingsComposeFixture() {
    @Test fun inlineSettingsKeepsOneStackUntilExitAndCanReverseDuringEntry() {
        var mounted by mutableStateOf(false)
        var reduced by mutableStateOf(false)
        var closed = 0
        lateinit var motion: PanelMotion
        render(true, content = {
            CompositionLocalProvider(LocalReducedMotion provides reduced) {
                val panel = if (mounted) rememberPanelMotion { closed++; mounted = false } else null
                if (panel != null) motion = panel
                val settings: (@Composable () -> Unit)? = if (mounted) {
                    { Text("设置页", Modifier.fillMaxSize()) }
                } else null
                RetainedPhoneTabs(PhoneTab.Library, Modifier.fillMaxSize(), settings, slide = true,
                    settingsMotion = panel) { _, _ ->
                    Text("音乐库", Modifier.fillMaxSize())
                }
            }
        }) {
            fun advance(ms: Long) {
                val looper = shadowOf(Looper.getMainLooper())
                for (elapsed in 0L until ms step 16) {
                    Snapshot.sendApplyNotifications()
                    looper.idleFor(minOf(16L, ms - elapsed), TimeUnit.MILLISECONDS)
                }
            }
            awaitLabel("音乐库")
            mounted = true
            awaitLabel("设置页")
            advance(80)
            assertTrue(motion.progress.value in .01f.. .99f)
            motion.close()
            motion.close()
            advance(60)
            assertTrue(mounted)
            advance(360)
            awaitLabel("音乐库")
            assertEquals(1, closed)
            assertFalse(mounted)
            val previous = motion
            mounted = true
            awaitLabel("设置页")
            assertNotSame(previous, motion)
            assertFalse(motion.closing)
            advance(440)
            assertEquals(1f, motion.progress.value, 0f)
            assertEquals(1, nodes().count { "设置页" in it.labels })
            motion.close()
            advance(90)
            assertTrue(motion.progress.value in .01f.. .99f)
            advance(300)
            awaitLabel("音乐库")
            assertEquals(2, closed)
            reduced = true
            mounted = true
            awaitLabel("设置页")
            assertEquals(1f, motion.progress.value, 0f)
            motion.close()
            assertFalse(mounted)
            assertEquals(3, closed)
        }
    }
}
