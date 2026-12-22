// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Handler
import android.os.PowerManager
import android.provider.Settings
import androidx.annotation.MainThread
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.common.Player
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

/** Owned by the existing media session. There is no second service, player or polling clock. */
@MainThread
internal class DesktopLyricController(
    private val app: Context,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val player: () -> Player,
    private val source: ServiceLyricSource,
) : DefaultLifecycleObserver {
    private val handler = Handler(player().applicationLooper)
    private val tick = Runnable { display() }
    private val lifecycle get() = ProcessLifecycleOwner.get().lifecycle
    private val ops get() = app.getSystemService(AppOpsManager::class.java)
    private val permission = AppOpsManager.OnOpChangedListener { _, _ ->
        handler.post { if (enabled) checkAccess() }
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) suspendOutput() else refresh()
        }
    }
    private var enabled = false
    private var visible = false
    private var window: DesktopLyricWindow? = null
    private var quality: Job? = null
    private var loading: Job? = null
    private var resource: String? = null
    private var recording: LyricRecording? = null
    private var timeline: DesktopLyricTimeline? = null
    private var offset = 0L
    private var translation = true
    private var romanization = false

    private val preferenceChange = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == DesktopLyrics.ENABLED || key == null) {
            setEnabled(prefs.getBoolean(DesktopLyrics.ENABLED, false))
        } else if (visible && (key.startsWith("lyric") || key.startsWith("desktop-lyrics-"))) {
            val id = recording?.storageId
            when (key) {
                "lyric-source:$id", "lyric-match:$id", "lyric-sidecar-folder", "lyric-local-online" -> {
                    release()
                    refresh()
                }
                "lyric-offset:$id" -> readOptions()
                "lyrics-translation", "lyrics-romanization" -> {
                    window?.reconfigure()
                    readOptions()
                }
                DesktopLyrics.CENTER, DesktopLyrics.LOCK, DesktopLyrics.SIZE, DesktopLyrics.FONT,
                DesktopLyrics.KARAOKE, DesktopLyrics.TRANSPARENCY -> window?.reconfigure()
            }
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(preferenceChange)
        setEnabled(prefs.getBoolean(DesktopLyrics.ENABLED, false))
    }

    private fun checkAccess(): Boolean {
        if (Settings.canDrawOverlays(app)) return true
        prefs.edit { putBoolean(DesktopLyrics.ENABLED, false) }
        return false
    }

    private fun setEnabled(value: Boolean) {
        if (enabled == value || (value && !checkAccess())) return
        enabled = value
        if (value) {
            ContextCompat.registerReceiver(app, screen, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_ON)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            ops.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, app.packageName, permission)
            lifecycle.addObserver(this)
            refresh()
        } else {
            lifecycle.removeObserver(this)
            ops.stopWatchingMode(permission)
            app.unregisterReceiver(screen)
            suspendOutput()
        }
    }

    override fun onStart(owner: LifecycleOwner) = suspendOutput()
    override fun onStop(owner: LifecycleOwner) = refresh()

    fun onEvents(events: Player.Events) {
        if (!enabled || !visible) return
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_PLAYER_ERROR, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY)) refresh()
        else if (events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) display()
    }

    private fun refresh() {
        if (!enabled || lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
            !app.getSystemService(PowerManager::class.java).isInteractive ||
            app.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            suspendOutput()
            return
        }
        visible = true
        val deck = player()
        val item = deck.currentMediaItem
        val id = item?.playbackResourceId()
        // A seek can briefly rebuffer without pausing. Freeze the current ink in place.
        if (recording != null && id == resource && deck.rebuffering()) return display()
        val track = if (deck.isPlaying && deck.playerError == null) item?.track() else null
        val selected = if (track != null && id != null) LyricRecording.from(track, id, PlayerQuality.state.value) else null
        if (selected == null) {
            release()
            return
        }
        if (recording == selected && resource == id) {
            display()
            return
        }
        release()
        recording = selected
        resource = id
        readOptions()
        quality = scope.launch { PlayerQuality.state.drop(1).collect { refresh() } }
        loading = scope.launch {
            source.documents(selected).collectLatest { document ->
                val prepared = withContext(Dispatchers.Default) {
                    document?.takeIf { !it.instrumental && it.lines.isNotEmpty() }?.let(::DesktopLyricTimeline)
                }
                if (recording === selected) {
                    timeline = prepared
                    display()
                }
            }
        }
    }

    private fun readOptions() {
        val id = recording?.storageId ?: return
        offset = prefs.getLong("lyric-offset:$id", 0).coerceIn(-15_000L, 15_000L)
        translation = prefs.getBoolean("lyrics-translation", true)
        romanization = prefs.showLyricRomanization
        display()
    }

    private fun Player.rebuffering() = playWhenReady && playerError == null && playbackState == Player.STATE_BUFFERING

    private fun display() {
        handler.removeCallbacks(tick)
        val deck = player()
        if (!visible || deck.currentMediaItem?.playbackResourceId() != resource) {
            window?.hide()
            return
        }
        // Timers, lyric source updates and speed changes can arrive between player events.
        if (!deck.isPlaying) {
            if (deck.rebuffering()) window?.freeze() else window?.hide()
            return
        }
        val position = deck.contentPosition
        val sampledAt = System.nanoTime()
        val speed = deck.playbackParameters.speed
        val frame = timeline?.frame(position, offset, speed, translation, romanization)
        if (frame?.text == null) window?.hide() else {
            val overlay = window ?: DesktopLyricWindow(app, prefs).also { window = it }
            overlay.show(frame.text, LyricPlaybackClock(rate = speed.toDouble(),
                anchor = (position + offset) / 1000.0, sampledAt = sampledAt))
        }
        if (visible) frame?.delayMs?.let { handler.postDelayed(tick, it) }
    }

    private fun release() {
        handler.removeCallbacks(tick)
        loading?.cancel()
        loading = null
        quality?.cancel()
        quality = null
        resource = null
        recording = null
        timeline = null
        window?.close()
        window = null
    }

    private fun suspendOutput() {
        visible = false
        release()
    }

    fun close() {
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceChange)
        setEnabled(false)
    }
}
