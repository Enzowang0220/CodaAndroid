// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [26, 35], application = Application::class, qualifiers = "w360dp-h640dp-port-mdpi")
class DesktopLyricLayoutTest {
    private val row = LyricLine(1000, "Sunshine", syllables = listOf(
        LyricSyllable(1000, 500, "Sun"), LyricSyllable(3200, 600, "shine"),
    ))
    private val timed = DesktopLyricText(row.text, null, null, row)
    private fun layout(style: DesktopLyricStyle = DesktopLyricStyle()) =
        DesktopLyricLayout(RuntimeEnvironment.getApplication(), style, 344, 620, true, true)

    private fun DesktopLyricLayout.Block.image(time: Double) =
        Bitmap.createBitmap(344, 320, Bitmap.Config.ARGB_8888).also {
            draw(Canvas(it), 0, time, reduced = false)
        }

    @Test fun originalNotesProduceDistinctReversibleFramesAndSleepThroughGaps() {
        val block = layout().prepare(timed)
        assertEquals(1.0, block.nextChange(.4), 0.0)
        assertEquals(1.3, block.nextChange(1.3), 0.0)
        assertEquals(3.2, block.nextChange(2.7), 1e-8)
        assertEquals(Double.POSITIVE_INFINITY, block.nextChange(5.0), 0.0)
        val start = block.image(.6)
        val middle = block.image(1.25)
        val finished = block.image(5.0)
        assertFalse(start.sameAs(middle))
        assertFalse(middle.sameAs(finished))
        assertTrue(middle.sameAs(block.image(1.25)))
        for (plain in listOf(layout().prepare(timed.copy(timed = null)), layout(DesktopLyricStyle(karaoke = false)).prepare(timed))) {
            assertEquals(Double.POSITIVE_INFINITY, plain.nextChange(1.3), 0.0)
            assertTrue(plain.image(.6).sameAs(plain.image(1.25)))
        }
    }

    @Test fun noPanelLeavesInkAndShadowIntactAndZeroBackgroundEvenOnTheBorder() {
        fun sample(transparency: Int) = layout(DesktopLyricStyle(transparency = transparency)).prepare(timed)
        val clear = sample(100)
        val hidden = clear.image(1.25)
        val y = clear.boxTop + clear.boxHeight / 2
        assertEquals(0, Color.alpha(hidden.getPixel(0, y)))
        assertEquals(0, Color.alpha(hidden.getPixel(4, y)))
        assertEquals(255, Color.alpha(sample(0).image(1.25).getPixel(4, y)))
        assertEquals(107, Color.alpha(sample(58).image(1.25).getPixel(4, y)))
        assertTrue((0 until clear.boxWidth).any { x -> Color.alpha(hidden.getPixel(x, y)) > 0 })
    }

    @Test fun largeSizesStylesEllipsisAndTimedReadingsStayBounded() {
        val plain = timed.copy(timed = null)
        assertTrue(layout(DesktopLyricStyle(size = 12)).prepare(plain).boxHeight <
            layout(DesktopLyricStyle(size = 48)).prepare(plain).boxHeight)
        val reading = row.copy(romanization = "Sunshine", romanizationSyllables = row.syllables)
        val two = layout().prepare(timed.copy(reading = "Sunshine", timed = reading))
        assertTrue(two.boxHeight > layout().prepare(timed).boxHeight)
        assertFalse(two.image(1.0).sameAs(two.image(2.7)))
        val notes = List(100) { LyricSyllable(500L * it, 500, "W") }
        val wrapped = LyricLine(0, "W".repeat(100), syllables = notes)
        for (font in DesktopLyricFont.entries) {
            val layout = layout(DesktopLyricStyle(size = 48, font = font))
            val block = layout.prepare(DesktopLyricText(wrapped.text, "拼音", "翻译", wrapped))
            assertTrue(block.boxWidth in 1..layout.width)
            assertTrue(block.boxTop + block.boxHeight <= layout.height)
            assertEquals(Double.POSITIVE_INFINITY, block.nextChange(45.0), 0.0)
            block.image(.25)
        }
    }

    @Test fun adaptiveFitsOnlyOverflowingRowsWithoutResizingTheWindowOrPersistingASmallerSize() {
        val style = DesktopLyricStyle(size = 42)
        val fixed = layout(style.copy(adaptive = false))
        val adaptive = layout(style)
        val short = DesktopLyricText("Hi", null, null)
        val long = DesktopLyricText("The summer wind is singing in the trees", "a reading across the sky", "a translation across the sky")
        val clipped = fixed.prepare(long)
        val fit = adaptive.prepare(long)
        assertEquals(fixed.width, adaptive.width)
        assertEquals(fixed.height, adaptive.height)
        assertEquals(42f, clipped.main.pixels, .1f)
        fun overflows(row: DesktopLyricLayout.Paragraph) = with(row.layout) {
            hasVisualOverflow || (0 until lineCount).any { isLineEllipsized(it) || getLineRight(it) - getLineLeft(it) > size.width + .5f }
        }
        assertTrue(overflows(clipped.main))
        assertTrue(fit.main.pixels in 12f..41.99f)
        assertTrue(fit.main.layout.lineCount <= 2)
        for (row in listOf(fit.main, requireNotNull(fit.top), requireNotNull(fit.bottom))) {
            assertFalse(overflows(row))
        }
        assertEquals(42f, adaptive.prepare(short).main.pixels, .1f)
        val crowded = adaptive.prepare(DesktopLyricText("歌".repeat(300), null, null))
        assertEquals(12f, crowded.main.pixels, .1f)
        assertTrue(crowded.boxWidth <= adaptive.width && crowded.boxHeight <= adaptive.height)
    }
}
