// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.core.graphics.withTranslation
import kotlin.math.ceil
import kotlin.math.roundToInt

/** The surface depends on the display and typography, never the length of the current sentence. */
internal class DesktopLyricLayout(
    context: Context, private val style: DesktopLyricStyle, maxWidth: Int, maxHeight: Int,
    reading: Boolean, translation: Boolean,
) {
    private val density = Density(context)
    private val dp = density.density
    private val measurer = TextMeasurer(createFontFamilyResolver(context), density, LayoutDirection.Ltr, cacheSize = 0)
    private val horizontal = minOf((20 * dp).roundToInt(), maxWidth / 8)
    private val vertical = minOf((10 * dp).roundToInt(), maxHeight / 8)
    private val gap = (4 * dp).roundToInt()
    private val extras = listOf(reading, translation).count { it }
    private val font = with(density) { style.size.sp.toPx() }
        .coerceAtMost(((maxHeight - 2 * vertical) / 3f).coerceAtLeast(1f))
    val width = minOf(maxWidth, maxOf(320 * dp, 20 * font + 2 * horizontal).roundToInt()).coerceAtLeast(1)
    val height = minOf(maxHeight, 2 * vertical + ceil(2.85f * font + extras * (gap + font * .92f)).toInt())
        .coerceAtLeast(1)
    private val available = Constraints(maxWidth = (width - 2 * horizontal).coerceAtLeast(1))
    private val shadow = Shadow(Color.Black.copy(alpha = .72f), Offset(0f, dp), 2f * dp)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        this.style = Paint.Style.STROKE
        strokeWidth = dp
    }

    fun prepare(text: DesktopLyricText): Block {
        val timed = text.timed?.takeIf { style.karaoke && it.text.length <= 512 &&
            it.syllables.size <= 512 && it.romanizationSyllables.size <= 512 }
        val annotations = (if (text.translation != null) 1 else 0) + (if (text.reading != null) 1 else 0)
        val minimumExtra = with(density) { 10.sp.toPx() } * 1.3f + gap
        val mainRoom = height - 2 * vertical - if (style.adaptive) (minimumExtra * annotations).roundToInt() else 0
        val main = paragraph(text.original, font, true, timed, mainRoom)
        var room = height - main.layout.size.height - 2 * vertical
        fun extra(value: String?, ratio: Float, line: LyricLine? = null): Paragraph? {
            if (value == null || room <= gap) return null
            val size = main.pixels * ratio
            val readable = if (style.adaptive) maxOf(size, with(density) { 10.sp.toPx() }) else size
            val row = paragraph(value, readable, false, line, room - gap)
            val needed = row.layout.size.height + gap
            if (needed > room) return null
            room -= needed
            return row
        }
        val bottom = extra(text.translation, 16f / 26)
        val reading = if (text.reading != null && text.reading.length <= 512 && timed != null &&
            timed.romanizationSyllables.isNotEmpty()) {
            LyricLine(timed.time, text.reading, syllables = timed.romanizationSyllables)
        } else null
        val top = extra(text.reading, 15f / 26, reading)
        return Block(main, top, bottom)
    }

    private fun paragraph(value: String, maximum: Float, main: Boolean, timed: LyricLine?, room: Int): Paragraph {
        val font = style.font
        val content = value.take(512)
        fun measure(pixels: Float) = measurer.measure(
            text = content,
            style = TextStyle(
                textAlign = TextAlign.Center,
                fontSize = with(density) { pixels.toSp() },
                fontWeight = if (main && font == DesktopLyricFont.Bold) FontWeight.Bold else FontWeight.Normal,
                fontFamily = if (font == DesktopLyricFont.Serif) FontFamily.Serif else FontFamily.SansSerif,
                fontStyle = if (font == DesktopLyricFont.Italic) FontStyle.Italic else FontStyle.Normal,
            ),
            overflow = TextOverflow.Ellipsis, maxLines = if (main) 2 else 1, constraints = available,
        )
        // Older Android text layout can report a clipped line as fitting the constraints.
        fun TextLayoutResult.fits() = size.height <= room && !hasVisualOverflow &&
            (0 until lineCount).all { !isLineEllipsized(it) && getLineRight(it) - getLineLeft(it) <= available.maxWidth + .5f }

        var pixels = maximum
        var layout = measure(maximum)
        // Usually just one measurement. Only search on overflow, and never build glyph
        // textures for trial sizes. The surface itself remains fixed across sentences.
        if (style.adaptive && !layout.fits()) {
            val minimum = with(density) { (if (main) 12 else 10).sp.toPx() }.coerceAtMost(maximum)
            if (minimum < maximum) {
                pixels = minimum
                layout = measure(minimum)
                if (layout.fits()) {
                    var upper = maximum
                    for (trial in 1..6) {
                        if (upper - pixels <= dp * .5f) break
                        val candidate = (pixels + upper) * .5f
                        val measured = measure(candidate)
                        if (measured.fits()) {
                            pixels = candidate
                            layout = measured
                        } else upper = candidate
                    }
                }
            }
        }
        val end = layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)
        val visible = if (timed == null) emptyList() else KaraokeTiming.glyphs(timed, reading = !main, visibleEnd = end)
        val renderer = if (visible.isEmpty()) null else KaraokeRenderer.create(layout, visible, pixels)
        return Paragraph(layout, pixels, if (main) Color.White else Color.White.copy(alpha = .82f), renderer, visible)
    }

    internal class Paragraph(
        val layout: TextLayoutResult, val pixels: Float, val color: Color, val renderer: KaraokeRenderer?,
        private val timings: List<KaraokeGlyphTiming>,
    ) {
        /** Sleep through rests, including long gaps inside one timed sentence. */
        fun nextChange(time: Double): Double {
            if (renderer == null) return Double.POSITIVE_INFINITY
            var next = Double.POSITIVE_INFINITY
            for (i in timings.indices) {
                val glyph = timings[i]
                if (time < glyph.beginsAt) next = minOf(next, glyph.beginsAt)
                else if (time < glyph.settledAt) return time
            }
            return next
        }
    }

    inner class Block internal constructor(
        val main: Paragraph, val top: Paragraph?, val bottom: Paragraph?,
    ) {
        private val above = top?.let { gap + it.layout.size.height } ?: 0
        private val below = bottom?.let { gap + it.layout.size.height } ?: 0
        val boxWidth = (maxOf(main.layout.size.width, top?.layout?.size?.width ?: 0,
            bottom?.layout?.size?.width ?: 0) + 2 * horizontal).coerceAtMost(width)
        val boxHeight = (main.layout.size.height + above + below + 2 * vertical).coerceAtMost(height)
        // Pin the main line when a translation or reading is missing on alternating sentences.
        val boxTop = ((height - main.layout.size.height) / 2 - above - vertical).coerceIn(0, height - boxHeight)

        fun nextChange(time: Double) = minOf(main.nextChange(time), top?.nextChange(time) ?: Double.POSITIVE_INFINITY)

        val hasBackground get() = style.backgroundAlpha > 0

        fun draw(canvas: Canvas, left: Int, time: Double, reduced: Boolean,
                 bounds: RectF? = null, background: Int = style.backgroundAlpha) {
            val x = left.toFloat()
            val y = boxTop.toFloat()
            if (background > 0) {
                fill.alpha = background
                border.alpha = (background * .24f).roundToInt()
                val panel = bounds ?: RectF(x, y, x + boxWidth, y + boxHeight)
                val radius = 14 * dp
                canvas.drawRoundRect(panel, radius, radius, fill)
                canvas.drawRoundRect(panel, radius, radius, border)
            }
            val destination = ComposeCanvas(canvas)
            fun drawRow(row: Paragraph, offset: Int) {
                canvas.withTranslation(x + (boxWidth - row.layout.size.width) / 2f, y + vertical + offset) {
                    if (row.renderer == null) {
                        row.layout.multiParagraph.paint(destination, color = row.color, shadow = shadow)
                    } else {
                        // Keep dark contrast on bright wallpapers without baking a shadow into glyph boundaries.
                        row.layout.multiParagraph.paint(destination, color = Color.Black.copy(alpha = .52f), shadow = shadow)
                        row.renderer.draw(canvas, time, reduced, baseInk = .45f)
                    }
                }
            }
            if (top != null) drawRow(top, 0)
            drawRow(main, above)
            if (bottom != null) drawRow(bottom, above + main.layout.size.height + gap)
        }
    }
}
