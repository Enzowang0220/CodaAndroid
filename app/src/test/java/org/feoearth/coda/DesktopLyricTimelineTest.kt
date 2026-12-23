// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import org.junit.Assert.*
import org.junit.Test

class DesktopLyricTimelineTest {
    private val timeline = DesktopLyricTimeline(LyricDocument(listOf(
        LyricLine(1000, "春", "spring", "haru"),
        LyricLine(3200, "夏", "summer", "natsu"),
        LyricLine(4800, "……"),
        LyricLine(6800, "秋"),
    )))

    @Test fun schedulesOnlyLineBoundariesUsingPlaybackSpeedAndSongOffset() {
        fun at(time: Long, offset: Long = 0L, speed: Float = 1f) =
            timeline.frame(time, offset, speed, translation = true, romanization = true)
        assertEquals(DesktopLyricFrame(null, 800), at(0))
        assertEquals(DesktopLyricFrame(DesktopLyricText("春", "haru", "spring"), 1000), at(800, 200, 2f))
        assertEquals("夏", at(3000).text?.original)
        assertEquals("春", at(3000, -1).text?.original)
        assertEquals(DesktopLyricFrame(null, 800), at(5000, speed = 2f))
        assertEquals(DesktopLyricFrame(null, null), at(1000, speed = 0f))
        assertNull(at(8000).delayMs)
    }

    @Test fun repeatedPhrasesKeepTheirOwnTimingEvenWhenWordsAndTranslationMatch() {
        fun line(time: Long) = LyricLine(time, "晨光", "dawn", syllables = listOf(
            LyricSyllable(time, 500, "晨"), LyricSyllable(time + 500, 500, "光"),
        ))
        val timeline = DesktopLyricTimeline(LyricDocument(listOf(line(1000), line(3000))))
        val first = timeline.frame(550, 450, 2f, true, false)
        val second = timeline.frame(3600, -600, 1f, true, false)
        assertEquals(1000L, first.delayMs)
        assertEquals(1000L, first.text?.timed?.syllables?.first()?.time)
        assertEquals(3000L, second.text?.timed?.syllables?.first()?.time)
        assertEquals(first.text?.original, second.text?.original)
        assertNotEquals(first.text, second.text)
    }

    @Test fun hidesMissingOrDisabledAnnotationsAndInstrumentals() {
        val text = timeline.frame(1200, 0, 1f, translation = false, romanization = false).text
        assertEquals(DesktopLyricText("春", null, null), text)
        val empty = DesktopLyricTimeline(LyricDocument(instrumental = true))
        assertEquals(DesktopLyricFrame(null, null), empty.frame(100, 0, 1f, true, true))
    }

    @Test fun snapsAndKeepsTheWholeWindowVisibleWhenRotatedOrResized() {
        val center = DesktopLyricPosition(.2f, .5f).drag(306f, 0f, 1000, 500, 8f, false)
        assertEquals(.5f, center.x)
        val left = center.drag(-600f, 500f, 1000, 500, 8f, false)
        assertEquals(8, left.left(500, 470, 8))
        assertEquals(912, left.top(1000, 80, 8))
        assertEquals(1, left.left(302, 300, 8))
        assertEquals(.5f, left.drag(5f, 10f, 1000, 500, 8f, true).x)
    }

    @Test fun timedSilenceWakesForTheTitleAndThenForTheNextLyric() {
        fun line(time: Long) = LyricLine(time, "听见", syllables = listOf(
            LyricSyllable(time, 500, "听"), LyricSyllable(time + 500, 500, "见"),
        ))
        val source = DesktopLyricTimeline(LyricDocument(listOf(line(1000), line(9000))))
        fun at(ms: Long) = source.frame(ms, 0, 2f, true, false)
        assertEquals(DesktopLyricFrame(null, 500), at(0))
        assertEquals("听见", at(1000).text?.original)
        assertEquals(500L, at(1000).delayMs)
        assertEquals(DesktopLyricFrame(null, 3500), at(2000))
        assertEquals(DesktopLyricFrame(null, 500), source.frame(7500, 500, 2f, true, false))
        assertEquals("听见", at(9000).text?.original)
        assertEquals(DesktopLyricFrame(null, null), at(10000))
        val shorter = DesktopLyricTimeline(LyricDocument(listOf(line(0), line(1500))))
        assertEquals("听见", shorter.frame(1200, 0, 1f, true, false).text?.original)
    }
}
