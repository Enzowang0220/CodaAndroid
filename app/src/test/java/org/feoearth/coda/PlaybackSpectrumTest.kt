// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.media3.common.C
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSpectrumTest {
    @Test
    fun silentWindowsAndSixTonesAtDifferentSampleRates() {
        val size = 1024
        val analyzer = SpectrumAnalyzer(size)
        for (rate in intArrayOf(44100, 48000, 96000)) {
            analyzer.reset(rate)
            assertTrue(analyzer.analyze(FloatArray(size), size / 2).all { it == 0f })
            listOf(105, 210, 545, 1260, 3300, 7500).forEachIndexed { band, frequency ->
                analyzer.reset(rate)
                val hop = size / 2
                val samples = FloatArray(size)
                var bands = FloatArray(PLAYBACK_BANDS)
                repeat(24) { frame ->
                    for (i in samples.indices) samples[i] = (sin(2 * PI * frequency * (frame * hop + i) / rate) * .55).toFloat()
                    bands = analyzer.analyze(samples, hop)
                    if (frame == 0) {
                        assertEquals(0f, analyzer.bass, 0f)
                        assertEquals(0f, analyzer.melody, 0f)
                    }
                }
                assertEquals("Frequency $frequency at $rate", band, bands.indices.maxBy { bands[it] })
                assertTrue("Frequency $frequency at $rate reached ${bands[band]}", bands[band] > .09f)
            }
        }
    }

    @Test
    fun fluxOnsetRequiresAnAudibleIncreaseAndHasACooldown() {
        val detector = SpectrumOnsetDetector()
        repeat(24) { assertEquals(0f, detector.advance(.003f, true, .012f), 0f) }
        assertEquals(0f, detector.advance(.04f, false, .012f), 0f)
        assertTrue(detector.advance(.12f, true, .012f) > .7f)
        repeat(6) { assertEquals(0f, detector.advance(.9f, true, .012f), 0f) }
        detector.reset()
        assertEquals(0f, detector.advance(.9f, true, .012f), 0f)
    }

    @Test
    fun pcmDecodingKeepsSignAndReadsOnlyTheSampleBytes() {
        val values = listOf(
            C.ENCODING_PCM_8BIT to byteArrayOf(64),
            C.ENCODING_PCM_16BIT to byteArrayOf(0, -64),
            C.ENCODING_PCM_16BIT_BIG_ENDIAN to byteArrayOf(-64, 0),
            C.ENCODING_PCM_24BIT to byteArrayOf(0, 0, -64),
            C.ENCODING_PCM_32BIT to byteArrayOf(0, 0, 0, -64),
            C.ENCODING_PCM_FLOAT to byteArrayOf(0, 0, 0, -65),
        )
        for ((encoding, bytes) in values) {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(-.5f, readPcm(buffer, encoding), 0f)
            assertEquals(bytes.size, buffer.position())
        }
    }

    @Test
    fun blockDownmixMatchesSampleDecoderForSplitBuffersAndAllFormats() {
        val formats = intArrayOf(C.ENCODING_PCM_8BIT, C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN,
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT)
        val random = kotlin.random.Random(84)
        for (encoding in formats) for (ch in intArrayOf(1, 2, 6)) {
            val stride = pcmBytes(encoding) * ch
            val start = 5
            val frames = 693
            val bytes = random.nextBytes(start + stride * frames + 2)
            val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
            if (encoding == C.ENCODING_PCM_FLOAT) {
                buffer.putFloat(start, Float.NaN)
                buffer.putFloat(start + 4, Float.POSITIVE_INFINITY)
                buffer.putFloat(start + 8, -7f)
            }
            val pcm = buffer.asReadOnlyBuffer().order(ByteOrder.nativeOrder())
            val expected = pcm.duplicate().order(ByteOrder.nativeOrder())
            expected.position(start)
            val actual = FloatArray(frames + 7) { -3f }
            copySpectrumPcm(pcm, start, ch, encoding, actual, 3, 181)
            copySpectrumPcm(pcm, start + stride * 181, ch, encoding, actual, 184, frames - 181)
            if (ch <= 2 && (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT)) {
                assertEquals(buffer.position(), pcm.position())
            }
            assertEquals(-3f, actual[2], 0f)
            assertEquals(-3f, actual[frames + 3], 0f)
            for (i in 0 until frames) {
                var sum = 0f
                repeat(ch) { sum += readPcm(expected, encoding) }
                assertEquals(sum * (1f / ch), actual[i + 3], 0f)
            }
        }
    }

    @Test
    fun samplingLeavesTheSinkPositionMarkAndOrderIntact() {
        val spectrum = PlaybackSpectrum()
        PlaybackSpectrumSource.readers.incrementAndGet()
        try {
            for (encoding in intArrayOf(C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_24BIT)) {
                for (order in listOf(ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN)) {
                    spectrum.configure(48_000, 2, encoding)
                    val pcm = ByteBuffer.allocateDirect(9000).asReadOnlyBuffer().order(order)
                    pcm.position(1).mark()
                    val frameBytes = 2 * pcmBytes(encoding)
                    val split = 3 + 111 * frameBytes
                    val end = 3 + 1024 * frameBytes
                    pcm.position(split)
                    spectrum.accept(pcm, 3, split)
                    assertEquals(split, pcm.position())
                    pcm.position(end)
                    spectrum.accept(pcm, split, end)
                    assertEquals(end, pcm.position())
                    assertEquals(order, pcm.order())
                    assertEquals(9000, pcm.limit())
                    pcm.reset()
                    assertEquals(1, pcm.position())
                }
            }
        } finally {
            PlaybackSpectrumSource.readers.decrementAndGet()
            spectrum.close()
        }
    }

    @Test
    fun switchingTracksAndExpiredPcmDiscardOldLevelsAndOnsets() {
        val source = PlaybackSpectrumSource
        source.selectTrack("old")
        val now = 1_000_000_000L
        val old = SpectrumFrame(FloatArray(6) { 1f }, now, source.generation.get())
        source.publish(old, 1f, .5f)
        assertNotNull(source.levels(now, "old"))
        assertNull(source.levels(now + 151_000_000L, "old"))
        source.selectTrack("next")
        source.publish(old, 1f, .5f)
        assertNull(source.levels(now, "next"))
        assertNull(source.takePeaks(now, "next"))
    }
}
