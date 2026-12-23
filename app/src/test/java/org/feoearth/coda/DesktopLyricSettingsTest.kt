// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Activity
import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26, 35], qualifiers = "zh-rCN-w900dp-h720dp-land-mdpi")
class DesktopLyricSettingsTest : CodaSettingsComposeFixture() {
    @Test fun appearanceCanBePreviewedAndSavedBeforeOptingIn() {
        ShadowSettings.setCanDrawOverlays(false)
        lateinit var host: ComponentActivity
        render(false, content = {
            host = LocalActivity.current as ComponentActivity
            CompositionLocalProvider(LocalDesktopLyrics provides rememberDesktopLyrics()) { DesktopLyricSettings() }
        }) {
            awaitLabel("歌词字号")
            val prefs = host.getSharedPreferences("coda", Context.MODE_PRIVATE)
            fun slide(end: Float, value: Float) {
                val slider = nodes().single {
                    it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)?.range?.endInclusive == end
                }
                assertTrue(slider.config[SemanticsActions.SetProgress].action?.invoke(value) == true)
            }
            slide(48f, 35f)
            awaitLabel("35 sp")
            choose("字体样式", "衬线")
            awaitLabel("衬线")
            slide(100f, 100f)
            awaitLabel("无背景")
            awaitLabel("逐字高亮").press()
            assertEquals(DesktopLyricStyle(35, DesktopLyricFont.Serif, 100, false), DesktopLyrics.style(prefs))
            awaitLabel("自适应字号").press()
            assertFalse(DesktopLyrics.style(prefs).adaptive)
            assertEquals(35, DesktopLyrics.style(prefs).size)
            assertFalse(prefs.getBoolean(DesktopLyrics.ENABLED, false))
            assertNull(shadowOf(host).nextStartedActivityForResult)
        }
    }

    @Test fun optInUsesActualPermissionAndSurvivesCancelledSettingsResults() {
        ShadowSettings.setCanDrawOverlays(false)
        lateinit var host: ComponentActivity
        render(true, content = {
            host = LocalActivity.current as ComponentActivity
            CompositionLocalProvider(LocalDesktopLyrics provides rememberDesktopLyrics()) { DesktopLyricSettings() }
        }) {
            val toggle = awaitLabel("桌面歌词")
            val prefs = host.getSharedPreferences("coda", Context.MODE_PRIVATE)
            fun enabled() = prefs.getBoolean(DesktopLyrics.ENABLED, false)
            assertFalse(enabled())
            assertNull(shadowOf(host).nextStartedActivityForResult)
            toggle.press()
            val denied = requireNotNull(shadowOf(host).nextStartedActivityForResult)
            assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, denied.intent.action)
            assertEquals("package:" + host.packageName, denied.intent.dataString)
            assertFalse(enabled())
            host.activityResultRegistry.dispatchResult(denied.requestCode, Activity.RESULT_OK, null)
            assertFalse(enabled())
            awaitLabel("桌面歌词").press()
            val granted = requireNotNull(shadowOf(host).nextStartedActivityForResult)
            ShadowSettings.setCanDrawOverlays(true)
            host.activityResultRegistry.dispatchResult(granted.requestCode, Activity.RESULT_CANCELED, null)
            awaitLabel("歌词字号")
            assertTrue(enabled())
            awaitLabel("锁定并允许触摸穿透").press()
            assertTrue(prefs.getBoolean(DesktopLyrics.LOCK, false))
            awaitLabel("桌面歌词").press()
            assertFalse(enabled())
            assertNull(shadowOf(host).nextStartedActivityForResult)
        }
    }
}
