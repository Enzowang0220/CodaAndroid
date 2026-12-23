// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.os.Build
import android.util.LruCache
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

internal class FluidTexture private constructor(
    val width: Int,
    val height: Int,
    private val preparedRaw: Bitmap?,
    private var srgbPixels: IntArray?,
    @Volatile private var layers: CanvasLayers?,
    internal val cacheWeightBytes: Int,
) {
    val raw: Bitmap
        get() = preparedRaw ?: error("RGBA_F16 texture is only prepared on API 33+")

    private class CanvasLayers(val canvas: Bitmap, val feathered: Bitmap, val motif: Bitmap)

    val canvasReady get() = layers != null
    val canvas: Bitmap get() = (layers ?: materializeCanvasBitmaps()).canvas
    val feathered: Bitmap get() = (layers ?: materializeCanvasBitmaps()).feathered
    val motif: Bitmap get() = (layers ?: materializeCanvasBitmaps()).motif

    suspend fun prepareCanvas() {
        if (!canvasReady) withContext(preparation) { materializeCanvasBitmaps() }
    }

    @Synchronized
    private fun materializeCanvasBitmaps(): CanvasLayers {
        layers?.let { return it }
        val base = checkNotNull(srgbPixels) { "Missing base pixels for Canvas fluid fallback" }
        val prepared = canvasLayers(base, width, height)
        srgbPixels = null
        layers = prepared
        return prepared
    }

    companion object {
        private val cache = object : LruCache<String, FluidTexture>(8 * 1024 * 1024) {
            override fun sizeOf(key: String, value: FluidTexture) = value.cacheWeightBytes
        }

        // A switch can briefly have two decodes in flight. Serialize only the CPU step,
        // and check the cache again once the previous cover has finished.
        private val preparation = Dispatchers.Default.limitedParallelism(1)
        private val halfScratchBuffer = AtomicReference<ByteBuffer?>()

        fun trimMemory(hidden: Boolean) {
            halfScratchBuffer.set(null)
            FluidPixelPipeline.clearScratch()
            if (hidden) cache.trimToSize(2 * 1024 * 1024) else cache.evictAll()
        }

        fun cached(url: String): FluidTexture? = cache.get(url)

        suspend fun load(context: Context, url: String): FluidTexture? {
            cache.get(url)?.let { return it }
            val data = withContext(Dispatchers.IO) {
                OfflineMetadataStore.obtain(context).artworkFile(url) ?: coverUrl(url, 384)
            }
            val request = ImageRequest.Builder(context).data(data)
                .size(320).precision(Precision.INEXACT).allowHardware(false).build()
            val decoded = context.imageLoader.execute(request).image ?: return null
            return withContext(preparation) {
                cache.get(url) ?: prepare(decoded.toBitmap()).also { cache.put(url, it) }
            }
        }

        private fun canvasLayers(base: IntArray, w: Int, h: Int): CanvasLayers {
            val (edge, motif) = FluidPixelPipeline.buildFeatheredLayers(base, w, h)
            return CanvasLayers(
                Bitmap.createBitmap(base, w, h, Bitmap.Config.ARGB_8888),
                Bitmap.createBitmap(edge, w, h, Bitmap.Config.ARGB_8888),
                Bitmap.createBitmap(motif, w, h, Bitmap.Config.ARGB_8888),
            )
        }

        private fun prepare(source: Bitmap): FluidTexture {
            val scale = minOf(1f, 320f / maxOf(source.width, source.height))
            val w = (source.width * scale).roundToInt().coerceAtLeast(1)
            val h = (source.height * scale).roundToInt().coerceAtLeast(1)
            val bitmap = if (source.width == w && source.height == h) source else Bitmap.createScaledBitmap(source, w, h, true)
            val count = w * h
            val pixels = IntArray(count)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

            return if (Build.VERSION.SDK_INT >= 33) {
                val byteCount = count * 8
                val buffer = halfScratchBuffer.getAndSet(null)?.takeIf { it.capacity() >= byteCount }
                    ?: ByteBuffer.allocate(byteCount).order(ByteOrder.nativeOrder())
                buffer.clear()
                buffer.limit(byteCount)
                FluidPixelPipeline.blurToSrgbAndHalf(pixels, w, h, buffer)
                val raw = Bitmap.createBitmap(w, h, Bitmap.Config.RGBA_F16, false, ColorSpace.get(ColorSpace.Named.SRGB))
                raw.copyPixelsFromBuffer(buffer)
                halfScratchBuffer.set(buffer)
                // Keep the compact sRGB copy until Canvas fallback materializes. Reserve
                // its full eventual cost (F16 plus three ARGB layers) in the LRU budget.
                FluidTexture(
                    width = w,
                    height = h,
                    preparedRaw = raw,
                    srgbPixels = pixels,
                    layers = null,
                    cacheWeightBytes = count * 20,
                )
            } else {
                // API 26-32 never executes AGSL RuntimeShader; skip RGBA_F16 and half-float conversion entirely.
                FluidPixelPipeline.blurToSrgb(pixels, w, h)
                FluidTexture(
                    width = w,
                    height = h,
                    preparedRaw = null,
                    srgbPixels = null,
                    layers = canvasLayers(pixels, w, h),
                    cacheWeightBytes = count * 12,
                )
            }
        }
    }
}

/**
 * Pure-JVM linear-sRGB 85-tap separable Gaussian blur + sRGB/IEEE-754 binary16 encoder.
 * Extracted so JVM unit tests and microbenchmarks can verify accuracy and throughput directly.
 */
internal object FluidPixelPipeline {
    private const val RADIUS = 42
    private const val KERNEL_SIZE = RADIUS * 2 + 1
    private const val SRGB_LUT_STEPS = 4096

    // A memory-pressure callback can arrive before the first frame. Keep it
    // from building gamma and convolution tables just to release idle buffers.
    private object Tables {
        val gaussian: FloatArray = FloatArray(KERNEL_SIZE) { exp(-((it - RADIUS.toFloat()) / 14f).pow(2) / 2f) }.let { values ->
            val sum = values.sum()
            FloatArray(values.size) { values[it] / sum }
        }

        val linearLut: FloatArray = FloatArray(256) {
            val s = it / 255f
            if (s <= .04045f) s / 12.92f else ((s + .055f) / 1.055f).pow(2.4f)
        }

        // Piecewise-linear LUT over [0, 1] with 4096 intervals: max error < 1.5e-5 (30x finer than RGBA_F16 ULP).
        val srgbLut: FloatArray = FloatArray(SRGB_LUT_STEPS + 1) {
            val x = it.toFloat() / SRGB_LUT_STEPS
            if (x <= .0031308f) 12.92f * x else 1.055f * x.pow(1f / 2.4f) - .055f
        }
    }

    // Only the 85 horizontally blurred rows contributing to the current output
    // row are live. The padded input row doubles as the vertical accumulator.
    private class Scratch(w: Int, h: Int) {
        val row = FloatArray((w + 2 * RADIUS) * 3)
        val rows = Array(minOf(h, KERNEL_SIZE)) { FloatArray(w * 3) }
        fun fits(w: Int, h: Int) = row.size >= (w + 2 * RADIUS) * 3 && rows.size >= minOf(h, KERNEL_SIZE)
    }

    // Featured cards and the player run on a shared dispatcher. Keep one idle
    // workspace process-wide, without sharing a mutable array between workers.
    private val idle = AtomicReference<Scratch?>()
    fun clearScratch() = idle.set(null)

    fun srgbFast(x: Float): Float {
        if (x <= .0031308f) return if (x <= 0f) 0f else 12.92f * x
        if (x >= 1f) return 1f
        val scaled = x * SRGB_LUT_STEPS
        val index = scaled.toInt()
        val frac = scaled - index
        val srgbLut = Tables.srgbLut
        val base = srgbLut[index]
        return base + (srgbLut[index + 1] - base) * frac
    }

    fun floatToHalfBits(value: Float): Short {
        val bits = value.toRawBits()
        val sign = (bits ushr 16) and 0x8000
        val valAbs = bits and 0x7fffffff
        if (valAbs >= 0x47800000) {
            if (valAbs > 0x7f800000) {
                return (sign or 0x7c00 or ((valAbs and 0x007fffff) ushr 13).coerceAtLeast(1)).toShort()
            }
            return (sign or 0x7c00).toShort()
        }
        if (valAbs < 0x38800000) {
            if (valAbs < 0x33000000) return sign.toShort()
            val exp = valAbs ushr 23
            val mant = (valAbs and 0x007fffff) or 0x00800000
            val shift = 126 - exp
            val out = mant ushr shift
            val rem = mant and ((1 shl shift) - 1)
            val halfway = 1 shl (shift - 1)
            val rounded = out + if (rem > halfway || (rem == halfway && (out and 1) != 0)) 1 else 0
            return (sign or rounded).toShort()
        }
        val out = (valAbs - 0x38000000) ushr 13
        val rem = valAbs and 0x1fff
        val rounded = out + if (rem > 0x1000 || (rem == 0x1000 && (out and 1) != 0)) 1 else 0
        return (sign or rounded).toShort()
    }

    fun blurToSrgb(pixels: IntArray, w: Int, h: Int) = blur(pixels, w, h, null)

    fun blurToSrgbAndHalf(pixels: IntArray, w: Int, h: Int, halfOut: ByteBuffer) = blur(pixels, w, h, halfOut)

    private fun blur(pixels: IntArray, w: Int, h: Int, halfOut: ByteBuffer?) {
        if (w == 0 || h == 0) return
        val scratch = idle.getAndSet(null)?.takeIf { it.fits(w, h) } ?: Scratch(w, h)
        val row = scratch.row
        val rows = scratch.rows
        val stride = w * 3
        var loaded = 0
        var pixel = 0
        for (y in 0 until h) {
            // Consume input before overwriting pixels in place. Row y+42 replaces
            // y-43, which was last used for the preceding output row.
            while (loaded <= minOf(y + RADIUS, h - 1)) {
                horizontal(pixels, loaded * w, w, row, rows[loaded % KERNEL_SIZE])
                loaded++
            }
            vertical(y, h, row, rows, stride)
            var i = 0
            while (i < stride) {
                val r = srgbFast(row[i])
                val g = srgbFast(row[i + 1])
                val b = srgbFast(row[i + 2])
                if (halfOut != null) {
                    val pos = pixel * 8
                    halfOut.putShort(pos, floatToHalfBits(r))
                    halfOut.putShort(pos + 2, floatToHalfBits(g))
                    halfOut.putShort(pos + 4, floatToHalfBits(b))
                    halfOut.putShort(pos + 6, 0x3c00)
                }
                pixels[pixel++] = (255 shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
                i += 3
            }
        }
        if (w <= 320 && h <= 320) idle.compareAndSet(null, scratch)
    }

    private fun vertical(y: Int, h: Int, row: FloatArray, rows: Array<FloatArray>, stride: Int) {
        val kernel = Tables.gaussian
        val centerWeight = kernel[RADIUS]
        val center = rows[y % KERNEL_SIZE]
        for (i in 0 until stride) row[i] = center[i] * centerWeight
        for (k in 1..RADIUS) {
            val weight = kernel[RADIUS + k]
            val top = rows[(y - k).coerceAtLeast(0) % KERNEL_SIZE]
            val bottom = rows[(y + k).coerceAtMost(h - 1) % KERNEL_SIZE]
            for (i in 0 until stride) row[i] += (top[i] + bottom[i]) * weight
        }
    }

    private fun horizontal(
        pixels: IntArray, start: Int, w: Int, row: FloatArray, output: FloatArray,
    ) {
        val pad = RADIUS * 3
        val stride = w * 3
        val lin = Tables.linearLut
        var index = pad
        for (i in start until start + w) {
            val p = pixels[i]
            val alpha = (p ushr 24) * (1f / 255f)
            row[index++] = lin[(p ushr 16) and 255] * alpha
            row[index++] = lin[(p ushr 8) and 255] * alpha
            row[index++] = lin[p and 255] * alpha
        }
        // Replicate the edge pixels once, even for images narrower than the radius.
        for (x in 0 until RADIUS) {
            val i = x * 3
            for (channel in 0..2) {
                row[i + channel] = row[pad + channel]
                row[index + i + channel] = row[index - 3 + channel]
            }
        }
        val kernel = Tables.gaussian
        val centerWeight = kernel[RADIUS]
        for (i in 0 until stride) output[i] = row[pad + i] * centerWeight
        // 42 symmetric pairs, three at a time. Each pass reads and writes the
        // destination once, retaining the original summation order per channel.
        var k = 1
        while (k <= RADIUS) {
            val w0 = kernel[RADIUS + k]
            val w1 = kernel[RADIUS + k + 1]
            val w2 = kernel[RADIUS + k + 2]
            val left = pad - k * 3
            val right = pad + k * 3
            for (i in 0 until stride) {
                val l = left + i
                val r = right + i
                var sum = output[i]
                sum += (row[l] + row[r]) * w0
                sum += (row[l - 3] + row[r + 3]) * w1
                sum += (row[l - 6] + row[r + 6]) * w2
                output[i] = sum
            }
            k += 3
        }
    }

    fun buildFeatheredLayers(rgbPixels: IntArray, w: Int, h: Int): Pair<IntArray, IntArray> {
        val count = w * h
        val edge = IntArray(count)
        val motif = IntArray(count)
        val edgeCol = FloatArray(w)
        val motifCol = FloatArray(w)
        val invW = 1f / w
        for (col in 0 until w) {
            val x = (col + .5f) * invW
            val marginX = minOf(x, 1f - x)
            edgeCol[col] = fluidSmooth(0f, .24f, marginX)
            motifCol[col] = fluidSmooth(0f, .18f, marginX)
        }
        val invH = 1f / h
        var i = 0
        for (row in 0 until h) {
            val y = (row + .5f) * invH
            val marginY = minOf(y, 1f - y)
            val edgeY = fluidSmooth(0f, .24f, marginY)
            val motifY = fluidSmooth(0f, .18f, marginY)
            for (col in 0 until w) {
                val color = rgbPixels[i] and 0x00ffffff
                val edgeAlpha = byte(minOf(edgeCol[col], edgeY))
                val motifAlpha = byte(motifCol[col] * motifY)
                edge[i] = (edgeAlpha shl 24) or color
                motif[i] = (motifAlpha shl 24) or color
                i++
            }
        }
        return edge to motif
    }

    private fun byte(value: Float): Int = (value.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
}

internal fun fluidSmooth(start: Float, end: Float, value: Float): Float {
    val x = ((value - start) / (end - start)).coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}
