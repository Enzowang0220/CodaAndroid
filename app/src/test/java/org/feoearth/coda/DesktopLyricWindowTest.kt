// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.content.Context
import android.os.Looper
import android.view.MotionEvent
import android.view.WindowManager.LayoutParams
import android.view.inspector.WindowInspector
import androidx.core.content.edit
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w820dp-h1280dp-port-mdpi")
@androidx.annotation.OptIn(UnstableApi::class)
class DesktopLyricWindowTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun overlay() = WindowInspector.getGlobalWindowViews().filterIsInstance<DesktopLyricView>().singleOrNull()
    private fun settle() = shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS)

    @Test fun windowStaysSmallCanBeDraggedAndRemovesInputOnLockOrDismissal() = exerciseWindow()

    @Test @Config(qualifiers = "ar-rEG-ldrtl-w820dp-h1280dp-port-mdpi")
    fun rtlDragFollowsPhysicalScreenCoordinates() = exerciseWindow()

    private fun exerciseWindow() {
        ShadowSettings.setCanDrawOverlays(true)
        val prefs = app.getSharedPreferences(UUID.randomUUID().toString(), Context.MODE_PRIVATE)
        val window = DesktopLyricWindow(app, prefs)
        try {
            window.show(DesktopLyricText("手动歌词", "reading", "translation"))
            settle()
            val view = requireNotNull(overlay())
            val params = view.layoutParams as LayoutParams
            assertEquals(LayoutParams.TYPE_APPLICATION_OVERLAY, params.type)
            assertTrue(params.flags and LayoutParams.FLAG_SECURE != 0)
            assertTrue(params.flags and LayoutParams.FLAG_NOT_FOCUSABLE != 0)
            assertTrue(params.width in 1..680)
            assertTrue(params.height in 1..300)
            assertEquals("reading\n手动歌词\ntranslation", view.contentDescription)
            fun bounds(): List<Int> = (view.layoutParams as LayoutParams).let { listOf(it.x, it.y, it.width, it.height) }
            val initial = bounds()
            for (phrase in listOf("短", "歌词".repeat(24), "短", "短")) {
                window.show(DesktopLyricText(phrase, null, if (phrase.length == 1) null else "translation"))
                assertEquals(initial, bounds())
                settle()
                assertSame(view, overlay())
                assertEquals(initial, bounds())
            }
            val left = params.x
            fun touch(action: Int, x: Float) {
                val event = MotionEvent.obtain(0, 0, action, x, 20f, 0)
                try { view.dispatchTouchEvent(event) } finally { event.recycle() }
            }
            touch(MotionEvent.ACTION_DOWN, 10f)
            touch(MotionEvent.ACTION_MOVE, 110f)
            assertFalse(prefs.contains(DesktopLyrics.X))
            touch(MotionEvent.ACTION_UP, 110f)
            assertTrue(prefs.getFloat(DesktopLyrics.X, 0f) > .5f)
            assertEquals(left + 100, (view.layoutParams as LayoutParams).x)
            prefs.edit { putBoolean(DesktopLyrics.LOCK, true) }
            window.reconfigure()
            val locked = view.layoutParams as LayoutParams
            assertTrue(locked.flags and LayoutParams.FLAG_NOT_TOUCHABLE != 0)
            assertTrue(locked.alpha <= .8f)
            window.show(DesktopLyricText("新句".repeat(500), null, null))
            settle()
            assertSame(view, overlay())
            assertTrue((view.layoutParams as LayoutParams).width <= 680)
            window.hide()
            settle()
            assertNull(overlay())
        } finally {
            window.close()
        }
    }

    @Test fun playingServiceTracksImportedLyricsSeekPauseScreenOffAndDisable() {
        ShadowSettings.setCanDrawOverlays(false)
        val prefs = app.getSharedPreferences(UUID.randomUUID().toString(), Context.MODE_PRIVATE)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val exo = ExoPlayer.Builder(app).build()
        val track = Track("local:37", "测试", "歌手", localUri = "content://local/37", duration = 50_000L)
        exo.setMediaItem(QueueSlot(QueueSlot.newId(), track).toMediaItem())
        val deck = object : ForwardingPlayer(exo) {
            var playing = true
            var at = 1000L
            var buffering = false
            override fun getPlaybackState() = if (buffering) Player.STATE_BUFFERING else Player.STATE_READY
            override fun getPlayWhenReady() = playing || buffering
            override fun isPlaying() = playing
            override fun getContentPosition() = at
        }
        val owner = Any()
        fun publish(first: String) {
            val doc = LyricDocument(listOf(LyricLine(0, first, "translation", "reading"), LyricLine(4000, "第二句")))
            val selected = LyricSelection(LyricSource.Embedded, null, doc, LyricMatch(100.0, LyricConfidence.Direct),
                LyricQuality.evaluate(doc, track.duration))
            PlaybackLyricDocuments.publish(owner, LyricRequest(track), LyricsState(selection = selected))
        }
        publish("第一句")
        val service = DesktopLyricController(app, prefs, scope, { deck }, ServiceLyricSource(app, prefs, scope))
        fun notify(event: Int) = service.onEvents(Player.Events(FlagSet.Builder().add(event).build()))
        try {
            prefs.edit { putBoolean(DesktopLyrics.ENABLED, true) }
            assertFalse(prefs.getBoolean(DesktopLyrics.ENABLED, true))
            assertNull(overlay())
            ShadowSettings.setCanDrawOverlays(true)
            prefs.edit { putBoolean(DesktopLyrics.ENABLED, true) }
            idleUntil { overlay()?.contentDescription == "第一句\ntranslation" }
            publish("本地导入")
            idleUntil { overlay()?.contentDescription == "本地导入\ntranslation" }
            prefs.edit { putBoolean("lyrics-translation", false); putBoolean("lyrics-romanization", true) }
            assertEquals("reading\n本地导入", overlay()?.contentDescription)
            val before = requireNotNull(overlay())
            deck.playing = false
            deck.buffering = true
            notify(Player.EVENT_PLAYBACK_STATE_CHANGED)
            notify(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)
            prefs.edit { putBoolean("lyrics-translation", true) }
            settle()
            assertSame(before, overlay())
            deck.playing = true
            deck.buffering = false
            deck.at = 4100L
            notify(Player.EVENT_POSITION_DISCONTINUITY)
            assertEquals("第二句", overlay()?.contentDescription)
            deck.playing = false
            notify(Player.EVENT_IS_PLAYING_CHANGED)
            assertNull(overlay())
            deck.playing = true
            notify(Player.EVENT_IS_PLAYING_CHANGED)
            idleUntil { overlay()?.contentDescription == "第二句" }
            app.sendBroadcast(android.content.Intent(android.content.Intent.ACTION_SCREEN_OFF))
            settle()
            assertNull(overlay())
            app.sendBroadcast(android.content.Intent(android.content.Intent.ACTION_USER_PRESENT))
            idleUntil { overlay()?.contentDescription == "第二句" }
            prefs.edit { putBoolean(DesktopLyrics.ENABLED, false) }
            assertNull(overlay())
        } finally {
            service.close()
            PlaybackLyricDocuments.release(owner)
            exo.release()
            scope.cancel()
        }
    }
}
