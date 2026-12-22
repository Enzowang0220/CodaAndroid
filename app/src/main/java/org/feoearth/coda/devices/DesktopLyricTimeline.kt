// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import kotlin.math.ceil

internal data class DesktopLyricText(
    val original: String, val reading: String?, val translation: String?,
    val timed: LyricLine? = null,
)

internal data class DesktopLyricFrame(val text: DesktopLyricText?, val delayMs: Long?)

/** The service wakes only on line changes. The view owns the active line's word clock. */
internal class DesktopLyricTimeline(document: LyricDocument) {
    private val rows = if (document.instrumental) emptyList() else lyricDisplayRows(document.lines)
    private val timeline = LyricPlaybackTimeline(rows)

    fun frame(position: Long, offset: Long, speed: Float, translation: Boolean, romanization: Boolean): DesktopLyricFrame {
        if (speed <= 0f || !speed.isFinite()) return DesktopLyricFrame(null, null)
        val seconds = (position + offset.coerceIn(-15_000L, 15_000L)) / 1000.0
        val cursor = timeline.position(seconds)
        val next = if (cursor.focus < 0) cursor.nextTransition?.let { (it - timeline.advance - seconds) / speed }
            else timeline.timeUntilFollowingLine(cursor.focus, seconds, speed.toDouble())
        val line = rows.getOrNull(cursor.focus)?.takeUnless { it.isInterlude || it.text.isBlank() }
        val text = line?.let {
            DesktopLyricText(it.text, it.romanization?.takeIf { value -> romanization && value.isNotBlank() },
                it.translation?.takeIf { value -> translation && value.isNotBlank() },
                it.takeIf { row -> row.hasRenderableTiming || row.romanizationSyllables.isNotEmpty() })
        }
        return DesktopLyricFrame(text, next?.let { ceil(it * 1000 - 1e-6).toLong().coerceAtLeast(16) })
    }
}
