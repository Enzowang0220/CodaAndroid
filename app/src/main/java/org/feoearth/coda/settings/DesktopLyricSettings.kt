// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import androidx.core.graphics.withTranslation
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

internal class DesktopLyricActions(val enabled: Boolean, val change: (Boolean) -> Unit)
internal val LocalDesktopLyrics = compositionLocalOf<DesktopLyricActions?> { null }

/** Keep the launcher above transient menus and both settings presentations.
 * The overlay settings activity does not return a meaningful result code. */
@Composable
internal fun rememberDesktopLyrics(): DesktopLyricActions? {
    if (!RuntimeSafety.mode.extensions) return null
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("coda", Context.MODE_PRIVATE) }
    val report = rememberCodaToast()
    var enabled by remember(prefs) { mutableStateOf(prefs.getBoolean(DesktopLyrics.ENABLED, false)) }
    var requested by rememberSaveable { mutableStateOf(false) }
    fun persist(value: Boolean) {
        enabled = value
        prefs.edit { putBoolean(DesktopLyrics.ENABLED, value) }
    }
    fun reconcile() {
        if (!requested && !enabled) return
        val granted = Settings.canDrawOverlays(context)
        if (requested && !granted) report(context.getString(R.string.desktop_lyrics_denied))
        requested = false
        persist(granted)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { reconcile() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { reconcile() }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == DesktopLyrics.ENABLED) enabled = prefs.getBoolean(DesktopLyrics.ENABLED, false)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return remember(enabled, context, report, launcher) {
        DesktopLyricActions(enabled) { turnOn ->
            if (!turnOn || Settings.canDrawOverlays(context)) {
                requested = false
                persist(turnOn)
            } else {
                requested = true
                try {
                    try {
                        launcher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, ("package:" + context.packageName).toUri()))
                    } catch (_: ActivityNotFoundException) {
                        launcher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                    }
                } catch (error: RuntimeException) {
                    if (error !is ActivityNotFoundException && error !is SecurityException) throw error
                    requested = false
                    report(context.getString(R.string.desktop_lyrics_unavailable))
                }
            }
        }
    }
}

@Composable
internal fun DesktopLyricSettings() {
    val actions = LocalDesktopLyrics.current ?: return
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("coda", Context.MODE_PRIVATE) }
    var style by remember(prefs) { mutableStateOf(DesktopLyrics.style(prefs)) }
    var center by remember(prefs) { mutableStateOf(prefs.getBoolean(DesktopLyrics.CENTER, false)) }
    var locked by remember(prefs) { mutableStateOf(prefs.getBoolean(DesktopLyrics.LOCK, false)) }
    SettingsSection(footer = stringResource(if (actions.enabled) R.string.desktop_lyrics_controls else R.string.desktop_lyrics_hint)) {
        SettingsToggle(stringResource(R.string.desktop_lyrics), actions.enabled, actions.change)
        SettingsDivider()
        DesktopLyricPreview(style)
        val size = stringResource(R.string.desktop_lyrics_size)
        SettingsLine(size, "${style.size} sp")
        CodaSlider(style.size, DesktopLyrics.sizes, size, "${style.size} sp", { style = style.copy(size = it) },
            { value -> prefs.edit { putInt(DesktopLyrics.SIZE, value) } }, Modifier.padding(horizontal = 16.dp))
        SettingsDivider()
        SettingsToggle(stringResource(R.string.desktop_lyrics_adaptive), style.adaptive, { enabled ->
            style = style.copy(adaptive = enabled)
            prefs.edit { putBoolean(DesktopLyrics.ADAPTIVE, enabled) }
        }, subtitle = stringResource(R.string.desktop_lyrics_adaptive_hint))
        SettingsDivider()
        val fonts = DesktopLyricFont.entries
        val labels = fonts.map { stringResource(it.label) }
        SettingsChoice(stringResource(R.string.desktop_lyrics_font), style.font, fonts, { labels[it.ordinal] }) { font ->
            style = style.copy(font = font)
            prefs.edit { putString(DesktopLyrics.FONT, font.name) }
        }
        SettingsDivider()
        val background = stringResource(R.string.desktop_lyrics_transparency)
        val value = if (style.transparency == 100) stringResource(R.string.desktop_lyrics_clear) else "${style.transparency}%"
        SettingsLine(background, value)
        CodaSlider(style.transparency, 0..100, background, value, { style = style.copy(transparency = it) },
            { amount -> prefs.edit { putInt(DesktopLyrics.TRANSPARENCY, amount) } }, Modifier.padding(horizontal = 16.dp))
        SettingsDivider()
        SettingsToggle(stringResource(R.string.desktop_lyrics_karaoke), style.karaoke, { enabled ->
            style = style.copy(karaoke = enabled)
            prefs.edit { putBoolean(DesktopLyrics.KARAOKE, enabled) }
        }, subtitle = stringResource(R.string.desktop_lyrics_fallback))
        SettingsDivider()
        SettingsToggle(stringResource(R.string.desktop_lyrics_center), center, {
            center = it
            prefs.edit { putBoolean(DesktopLyrics.CENTER, center) }
        })
        SettingsDivider()
        SettingsToggle(stringResource(R.string.desktop_lyrics_lock), locked, {
            locked = it
            prefs.edit { putBoolean(DesktopLyrics.LOCK, locked) }
        })
    }
}

/** A fixed sample from the real renderer. Styling is available before permission is granted. */
@Composable
private fun DesktopLyricPreview(style: DesktopLyricStyle) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val sample = stringResource(R.string.desktop_lyrics_preview)
    val text = remember(sample) {
        val notes = sample.mapIndexed { index, char -> LyricSyllable(index * 200L, 200L, char.toString()) }
        DesktopLyricText(sample, null, null, LyricLine(0, sample, syllables = notes))
    }
    val wallpaper = remember { Brush.linearGradient(listOf(Color(0xFF294762), Color(0xFF65838D), Color(0xFFBF947C))) }
    BoxWithConstraints(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth().height(144.dp)
        .clip(RoundedCornerShape(12.dp)).background(wallpaper)) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        // Transparency changes affect paint only, never reshape or rasterize the sample again.
        val preview = remember(context, density, text, style.size, style.font, style.karaoke, style.adaptive, width, height) {
            DesktopLyricLayout(context, style, width, height * 2, reading = false, translation = false).prepare(text)
        }
        Canvas(Modifier.fillMaxSize()) {
            val scale = minOf(1f, height.toFloat() / preview.boxHeight)
            drawContext.canvas.nativeCanvas.withTranslation(width / 2f, height / 2f) {
                scale(scale, scale)
                translate(-preview.boxWidth / 2f, -preview.boxHeight / 2f - preview.boxTop)
                preview.draw(this, 0, sample.length * .106, reduced = true,
                    background = style.backgroundAlpha)
            }
        }
    }
}
