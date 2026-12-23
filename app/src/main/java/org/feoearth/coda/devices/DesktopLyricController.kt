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
    private val endHandoff = Runnable { refresh(allowHandoff = false) }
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
    private var title: DesktopLyricText? = null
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
                    resetLyrics()
                    refresh()
                }
                "lyric-offset:$id" -> readOptions()
                "lyrics-translation", "lyrics-romanization" -> {
                    window?.reconfigure()
                    readOptions()
                }
                DesktopLyrics.CENTER, DesktopLyrics.LOCK, DesktopLyrics.SIZE, DesktopLyrics.FONT,
                DesktopLyrics.KARAOKE, DesktopLyrics.ADAPTIVE, DesktopLyrics.TRANSPARENCY -> window?.reconfigure()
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
        if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED,
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
                Player.EVENT_PLAYER_ERROR, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_POSITION_DISCONTINUITY)) refresh()
        else if (events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) display()
    }

    private fun refresh(allowHandoff: Boolean = true) {
        if (!enabled || lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
            !app.getSystemService(PowerManager::class.java).isInteractive ||
            app.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            suspendOutput()
            return
        }
        visible = true
        val deck = player()
        val item = deck.currentMediaItem
        val track = item?.track()
        val name = track?.title?.takeIf(String::isNotBlank)
            ?: item?.mediaMetadata?.title?.toString()?.takeIf(String::isNotBlank)
        val pending = deck.playWhenReady && deck.playerError == null &&
            deck.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
        // Replacing a queue can transiently leave an idle player or an empty timeline.
        // Bound this grace period even if repeated player events arrive during the handoff.
        if (allowHandoff && pending && window != null &&
            (deck.playbackState == Player.STATE_IDLE || (name == null && deck.playbackState != Player.STATE_ENDED))) {
            title?.let { previous ->
                resetLyrics()
                if (name == null) window?.show(previous)
                title = null
                resource = null
                handler.postDelayed(endHandoff, 650L)
            }
            // A new title can arrive before buffering begins. Do not restart the deadline.
            if (name != null) window?.show(DesktopLyricText(name, null, null))
            return
        }
        handler.removeCallbacks(endHandoff)
        if (name == null || deck.playerError != null || (!deck.isPlaying && !(pending && deck.rebuffering()))) {
            release()
            return
        }

        // Queue metadata is available before the resolved recording. Keep observing quality
        // even if the resolver has not reported an origin yet.
        if (quality == null) quality = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            PlayerQuality.state.drop(1).collect { refresh() }
        }
        val id = item?.playbackResourceId()
        val selected = if (track != null && id != null) LyricRecording.from(track, id, PlayerQuality.state.value) else null
        val changed = resource != id || recording != selected || title?.original != name
        if (!changed) return display()
        resetLyrics()
        resource = id
        recording = selected
        val heading = DesktopLyricText(name, null, null)
        title = heading
        val overlay = window ?: DesktopLyricWindow(app, prefs).also { window = it }
        overlay.show(heading)
        if (selected == null || !visible) return
        readOptions()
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
        if (!visible || title == null) return
        if (deck.currentMediaItem?.playbackResourceId() != resource) return refresh()
        // Timers, lyric source updates and speed changes can arrive between player events.
        if (!deck.isPlaying) {
            if (deck.rebuffering()) window?.freeze() else refresh()
            return
        }
        val position = deck.contentPosition
        val sampledAt = System.nanoTime()
        val speed = deck.playbackParameters.speed
        val frame = timeline?.frame(position, offset, speed, translation, romanization)
        val line = frame?.text
        if (line == null) title?.let { window?.show(it) }
        else window?.show(line, LyricPlaybackClock(rate = speed.toDouble(),
            anchor = (position + offset) / 1000.0, sampledAt = sampledAt))
        if (visible) frame?.delayMs?.let { handler.postDelayed(tick, it) }
    }

    private fun resetLyrics() {
        handler.removeCallbacks(tick)
        loading?.cancel()
        loading = null
        recording = null
        timeline = null
    }

    private fun release() {
        handler.removeCallbacks(endHandoff)
        resetLyrics()
        quality?.cancel()
        quality = null
        resource = null
        title = null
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
