// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.content.SharedPreferences

internal enum class DesktopLyricFont(val label: Int) {
    Regular(R.string.desktop_lyrics_regular),
    Bold(R.string.desktop_lyrics_bold),
    Serif(R.string.desktop_lyrics_serif),
    Italic(R.string.desktop_lyrics_italic),
}

internal data class DesktopLyricStyle(
    val size: Int = 26,
    val font: DesktopLyricFont = DesktopLyricFont.Bold,
    val transparency: Int = 58,
    val karaoke: Boolean = true,
    val adaptive: Boolean = true,
) {
    val backgroundAlpha get() = (255 * (100 - transparency) + 50) / 100
}

internal object DesktopLyrics {
    const val ENABLED = "desktop-lyrics-enabled"
    const val SIZE = "desktop-lyrics-size"
    const val ADAPTIVE = "desktop-lyrics-adaptive"
    const val FONT = "desktop-lyrics-font"
    const val TRANSPARENCY = "desktop-lyrics-transparency"
    const val KARAOKE = "desktop-lyrics-karaoke"
    const val CENTER = "desktop-lyrics-center"
    const val LOCK = "desktop-lyrics-lock"
    const val X = "desktop-lyrics-x"
    const val Y = "desktop-lyrics-y"
    val sizes = 12..48

    fun style(prefs: SharedPreferences): DesktopLyricStyle {
        val defaults = DesktopLyricStyle()
        val name = prefs.getString(FONT, null)
        return DesktopLyricStyle(
            size = prefs.getInt(SIZE, defaults.size).coerceIn(sizes),
            font = DesktopLyricFont.entries.firstOrNull { it.name == name } ?: defaults.font,
            transparency = prefs.getInt(TRANSPARENCY, defaults.transparency).coerceIn(0, 100),
            karaoke = prefs.getBoolean(KARAOKE, defaults.karaoke),
            adaptive = prefs.getBoolean(ADAPTIVE, defaults.adaptive),
        )
    }
}
