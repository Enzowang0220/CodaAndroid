// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Base64
import kotlin.math.sin

class PerformanceBenchmarkTest {
    @Test
    fun runSuite() {
        assumeTrue(System.getProperty("coda.runBenchmarks") == "true")

        // Pre-initialize lazy dictionaries before steady-state throughput measurement,
        // while also recording cold dictionary init time separately.
        val coldOpenCcStart = System.nanoTime()
        LyricTextIdentity.simplified("還記得你說家是唯一的城堡 隨着稻香河流繼續奔跑")
        val coldOpenCcMs = (System.nanoTime() - coldOpenCcStart) / 1_000_000.0

        val results = linkedMapOf<String, Map<String, Double>>()
        results["opencc_cold_init_ms"] = mapOf("ms" to coldOpenCcMs)

        // 1. OpenCC + LyricTextIdentity normalization corpus
        val lyricCorpus = listOf(
            "還記得你說家是唯一的城堡 隨着稻香河流繼續奔跑 微微笑 小時候的夢我知道",
            "不要哭讓螢火蟲帶着你逃跑 鄉間的歌謠永遠的依靠 回家吧 回到最初的美好",
            "風吹過的思念 穿越了千年的時間 在這片星空下與你相見 Live at Taipei Arena 2024",
            "澤野弘之 / 濱崎步 / 廣瀨香美 / 齊藤和義 (feat. 初音ミク)",
            "Yesterday once more, every sha-la-la-la every wo-o-wo-o still shines!",
            "夜空中最亮的星 能否聽清 那仰望的人 心底的孤獨和嘆息 (2023 Remastered Version)",
            "一生所愛 (電影《大話西遊》片尾曲) - 盧冠廷 / 莫文蔚",
            "給你一瓶魔法藥水 宇宙的有趣我才不在意 我在意的是你 牽我的手而亂跳的心",
        )
        results["lyric_text_identity"] = benchmark(warmup = 40, iterations = 160) {
            var sink = 0
            for (line in lyricCorpus) {
                sink += LyricTextIdentity.simplified(line).length
                sink += LyricTextIdentity.key(line).length
                sink += LyricTextIdentity.artist(line).length
            }
            sink
        }

        // 2. Cross-platform TrackMatching + LyricMatching + SearchIdentity (30 x 40 = 1200 pairs)
        val queryTracks = (0 until 30).map { idx ->
            Track(
                id = "${10000 + idx}",
                title = "稻香 (Live ${2010 + (idx % 10)}) - 特別版 $idx",
                artist = "周杰倫 / 袁詠琳",
                album = "魔杰座 第${idx % 5}輯",
                duration = 223_000L + (idx * 500L),
                artists = listOf(TrackArtist("周杰倫", id = 6452, aliases = listOf("Jay Chou")), TrackArtist("袁詠琳", id = 10562)),
                aliases = listOf("Rice Field $idx"),
                isrc = "TWK97080${1000 + idx}",
            )
        }
        val candidateTracks = (0 until 40).map { idx ->
            Track(
                id = "qq:003aAYrm3GE0Ac$idx",
                title = "稻香 (Live ${2010 + (idx % 10)})",
                artist = "周杰伦 / 袁咏琳",
                album = "魔杰座 第${idx % 5}辑",
                duration = 223_200L + (idx * 500L),
                artists = listOf(TrackArtist("周杰伦", mid = "0025NhlN2yWrP4")),
            )
        }
        results["cross_platform_matching"] = benchmark(warmup = 15, iterations = 60) {
            var matched = 0
            for (q in queryTracks) {
                if (SearchIdentity.song(q) != null) matched++
                if (TrackMatch.find(q, candidateTracks) != null) matched++
                for (c in candidateTracks) {
                    if (LyricMatching.match(q, c) != null) matched++
                }
            }
            matched
        }

        // 3. QQ QRC Triple-DES Decryption + Zlib Inflate + Lyric Fusion Document Parsing
        val encryptedQrc = "0C8D67DD3E549974B64ED2680459F13881AA15D10DB4CC8324B86311D0D741BD6AF5D8724F2B7571B2B2BF976BE395E454A23CCB367E464B21D3E3D96109C4A83E6466F98A1F73E1B6B981815534BDDC730599B49A3FACF542101A9E03D39F52BC5BC91DE2D9553D76B29D2964581A063A6C4249DCE21EBC0C13186BFEF3E82B5B64C3F85E586BD054CD1A15F71393630958584CB8CA0617A11B8B6B99215619"
        val qrcPayload = JSONObject()
            .put("crypt", 0)
            .put("lyric", encryptedQrc)
            .put("trans", Base64.getEncoder().encodeToString("[00:11.20]你好世界\n[00:13.20]再次见面".toByteArray()))
        val yongchunLrc = requireNotNull(javaClass.getResource("/lyrics/yongchun/netease.lrc")).readText()
        val yongchunYrc = requireNotNull(javaClass.getResource("/lyrics/yongchun/netease.yrc")).readText()
        results["qrc_decrypt_and_lyric_fusion"] = benchmark(warmup = 30, iterations = 120) {
            val qrc = QQMusicQrc.parse(qrcPayload, encoded = true, originalLrc = "[00:11.20]Hello world\n[00:13.20]Again")
            val doc1 = Lyrics.parse(qrc.original, qrc.translation, qrc.timed)
            val doc2 = Lyrics.document(TrackLyrics(yongchunLrc, "[00:44.160]Spring", yongchunYrc, "[00:41.030]Reading"), 271_036L)
            doc1.size + doc2.lines.size
        }

        // 3a-3c. Split QRC & Lyric Fusion pipeline stages to pinpoint true bottleneck
        results["stage_qrc_decrypt_parse"] = benchmark(warmup = 30, iterations = 120) {
            QQMusicQrc.parse(qrcPayload, encoded = true, originalLrc = "[00:11.20]Hello world\n[00:13.20]Again").timed.length
        }
        results["stage_lyric_parse_only"] = benchmark(warmup = 30, iterations = 120) {
            Lyrics.parseLrcRows(yongchunLrc).size + Lyrics.parseTimedRows(yongchunYrc).size
        }
        results["stage_lyric_fusion_document"] = benchmark(warmup = 30, iterations = 120) {
            Lyrics.document(TrackLyrics(yongchunLrc, "[00:44.160]Spring", yongchunYrc, "[00:41.030]Reading"), 271_036L).lines.size
        }

        // 4. Offline SHA-256 hex encoding
        val samplePayloads = (0 until 50).map { "https://p1.music.126.net/album_cover_$it.jpg?param=384y384".toByteArray() }
        results["sha256_hex"] = benchmark(warmup = 30, iterations = 120) {
            var acc = 0
            for (bytes in samplePayloads) {
                acc += OfflineStore.sha256Hex(bytes).length
            }
            acc
        }

        // 5. UI-thread OfflineMetadataStore.artworkFile(url) lookup (99% catalog miss + 1% hit)
        val tempMetaDir = Files.createTempDirectory("coda-bench-meta").toFile()
        try {
            val metaStore = OfflineMetadataStore(tempMetaDir)
            val hitUrls = (0 until 10).map { "https://p2.music.126.net/offline_hit_$it.jpg?param=384y384" }
            val validPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
            hitUrls.forEach { metaStore.saveArtwork(it, validPng) }
            val catalogUrls = (0 until 990).map { "https://p1.music.126.net/online_miss_$it.jpg?param=128y128" } + hitUrls
            results["ui_artwork_file_lookup_1000"] = benchmark(warmup = 15, iterations = 60) {
                var hits = 0
                for (url in catalogUrls) {
                    if (metaStore.artworkFile(url) != null) hits++
                }
                hits
            }
        } finally {
            tempMetaDir.deleteRecursively()
        }

        // 6. SpectrumAnalyzer 1024-pt FFT + PCM 16-bit Stereo Ingestion (512 hops = ~6 seconds of audio per op)
        val analyzer = SpectrumAnalyzer(1024)
        analyzer.reset(44100)
        val windowSamples = FloatArray(1024) { i -> (sin(i * 0.11) * 0.6 + sin(i * 0.47) * 0.3).toFloat() }
        val pcmBytes = ByteBuffer.allocateDirect(512 * 4).order(ByteOrder.nativeOrder()).apply {
            repeat(512 * 2) { idx -> putShort((sin(idx * 0.09) * 18000).toInt().toShort()) }
            flip()
        }
        results["spectrum_fft_512_hops"] = benchmark(warmup = 10, iterations = 40) {
            var energy = 0f
            repeat(512) {
                val bands = analyzer.analyze(windowSamples, 512)
                energy += bands[0] + bands[3]
            }
            pcmBytes.position(0)
            while (pcmBytes.remaining() >= 4) {
                energy += readPcm(pcmBytes, androidx.media3.common.C.ENCODING_PCM_16BIT)
            }
            energy.toInt()
        }

        // 7. DownloadedLibrary grouping + DownloadSort Chinese Collator search & sort (600 records)
        val offlineRecords = (0 until 600).map { i ->
            val track = Track(
                id = "qq:song_$i",
                title = "第${(600 - i)}首夜曲與稻香 ${i % 17}",
                artist = "周杰倫 / 陳奕迅 ${i % 23}",
                album = "十一月的蕭邦 Vol.${i % 19}",
                artwork = "https://y.gtimg.cn/music/photo_new/T002R300x300M00000$i.jpg",
                duration = 210_000L,
                albumId = (i % 40 + 1).toLong(),
                artists = listOf(TrackArtist("周杰倫", id = (i % 23 + 1).toLong())),
            )
            OfflineAudioRecord(
                assetId = "asset-$i",
                scope = "qq-10001",
                track = track,
                relativePath = "qq-10001/song_$i/audio.flac",
                meta = OfflineAudioQualityMeta(AudioQuality.Lossless, bytes = 25_000_000L + i),
                collections = setOf(OfflineStore.MANUAL_OWNER, "col-${i % 8}"),
                downloadedAt = 1_700_000_000_000L + i,
            )
        }
        val savedCollections = (0 until 8).map { c ->
            DownloadCollectionRecord(
                id = "col-$c",
                scope = "qq-10001",
                title = "精選歌單 $c",
                kind = CatalogKind.Playlists,
                provider = MusicProvider.QQ,
                trackIds = (0 until 50).map { "qq:song_${c * 50 + it}" },
            )
        }
        results["downloaded_library_index_and_sort_600"] = benchmark(warmup = 8, iterations = 30) {
            val lib = DownloadedLibrary(offlineRecords, savedCollections)
            val a = lib.groups(DownloadCategory.Albums).size
            val b = lib.groups(DownloadCategory.Artists).size
            val sortedTitle = DownloadSort.Title.tracks(lib.songs, "稻香 周杰伦")
            val sortedArtist = DownloadSort.Artist.tracks(lib.songs, "")
            a + b + sortedTitle.size + sortedArtist.size
        }

        // 8. Cache-regime benchmarks: cold unique inputs, over-capacity eviction, and mixed workload
        var coldSeq = 0
        results["regime_lyric_identity_cold_unique_200"] = benchmark(warmup = 5, iterations = 20) {
            val base = coldSeq++ * 200
            var acc = 0
            for (i in 0 until 200) {
                acc += LyricTextIdentity.key("臺灣音樂電影夢裡花落知多少-${base + i}").length
            }
            acc
        }
        val overCapInputs = (0 until 5_000).map { "風起時繁體歌詞樣本編號-$it (Live)" }
        results["regime_lyric_identity_over_cap_5000"] = benchmark(warmup = 2, iterations = 8) {
            var acc = 0
            for (s in overCapInputs) acc += LyricTextIdentity.key(s).length
            acc
        }
        var mixSeq = 0
        results["regime_downloaded_library_mixed_200"] = benchmark(warmup = 4, iterations = 15) {
            val gen = mixSeq++
            val mixed = (0 until 200).map { i ->
                val fresh = i >= 140
                val suffix = if (fresh) "new-$gen-$i" else "hot-${i % 40}"
                val rec = offlineRecords[i]
                rec.copy(
                    assetId = "mix-$suffix",
                    track = rec.track.copy(id = "qq:mix_$suffix", title = "夜曲與稻香 $suffix"),
                )
            }
            val lib = DownloadedLibrary(mixed, emptyList())
            val sorted = DownloadSort.Title.tracks(lib.songs, "稻香")
            lib.groups(DownloadCategory.Albums).size + sorted.size
        }

        // Album reflections (175 px) and the full linear-light player texture (320 px).
        for (side in listOf(175, 320)) {
            val input = IntArray(side * side) { i -> i * 16127 or (0xff shl 24) }
            val work = IntArray(input.size)
            val half = ByteBuffer.allocate(input.size * 8).order(ByteOrder.nativeOrder())
            results["cover_blur_$side"] = benchmark(warmup = 12, iterations = 40) {
                input.copyInto(work)
                if (side == 175) FluidPixelPipeline.blurToSrgb(work, side, side)
                else FluidPixelPipeline.blurToSrgbAndHalf(work, side, side, half)
                work[work.size / 2] xor half.getShort(half.capacity() / 2).toInt()
            }
        }

        // A transport event that changes the current occurrence but not the playlist.
        val slots = List(10_000) { QueueSlot("slot-$it", queryTracks[it % queryTracks.size]) }
        var queue = PlaybackQueue(1, slots, slots.first().id)
        results["queue_cursor_10000"] = benchmark(warmup = 60, iterations = 300) {
            val next = if (queue.currentId == slots.last().id) slots[9500].id else slots.last().id
            queue = queue.updated(slots, next)
            queue.currentIndex + queue.currentIndex + queue.currentIndex
        }
        var destination = 0
        results["queue_drag_preview_10000"] = benchmark(warmup = 60, iterations = 300) {
            destination = (destination + 37) % 9900
            val visible = queue.preview(9_990, destination)
            var sum = 0
            for (row in destination until destination + 12) sum += visible[row].id.length
            sum
        }

        // Keystrokes against a stable list larger than the global text LRU.
        val scope = "plugin-test-music-" + "a".repeat(64)
        val largeLibrary = List(5_000) { i ->
            val record = offlineRecords[i % offlineRecords.size]
            record.copy(scope = scope, track = record.track.copy(id = "song-$i", title = "夜曲 星海 $i"))
        }
        val search = DownloadSearchIndex(largeLibrary)
        // Include building the row index independently from subsequent edits.
        results["download_search_first_5000"] = benchmark(warmup = 5, iterations = 25) {
            DownloadSearchIndex(largeLibrary).filter("星海 2").size
        }
        val queries = listOf("星海 2", "星海 23", "夜曲 星海 237", "夜曲 星海 23")
        results["download_search_edits_5000"] = benchmark(warmup = 5, iterations = 25) {
            queries.sumOf { search.filter(it).size }
        }

        val mixedSources = List(5_000) { i ->
            val track = largeLibrary[i].track
            when (i % 5) {
                0 -> track.copy(id = "local:$i", localUri = "content://example/$i")
                1 -> track.copy(id = "sample-provider:$i", sourceId = "sample-provider")
                2 -> track.copy(id = "sample-provider:$i")
                3 -> track.copy(id = i.toString())
                else -> track.copy(id = "qq:$i")
            }
        }
        results["playlist_provider_lookup_5000"] = benchmark(warmup = 10, iterations = 40) {
            mixedSources.count { it.playbackProvider != null }
        }

        val savedSlots = List(1_000) { QueueSlot(QueueSlot.newId(), offlineRecords[it % offlineRecords.size].track) }
        val savedQueue = QueueArrangement(savedSlots, savedSlots.indices.reversed().toList(), shuffled = true)
        val payload = PlaybackQueueCodec.encode(savedQueue)
        // Whole-playlist loops need longer warmup than the small in-memory
        // operations above. Keep JSON compilation out of the steady-state samples.
        results["queue_save_1000"] = benchmark(warmup = 120, iterations = 60) {
            PlaybackQueueCodec.encode(savedQueue).length
        }
        results["queue_restore_1000"] = benchmark(warmup = 120, iterations = 60) {
            requireNotNull(PlaybackQueueCodec.decode(payload)).slots.size
        }

        // Underfill each hop, so this measures the audio-thread tap independently
        // of FFT scheduling or ring overflow. Identical reset cost on both versions.
        val tap = PlaybackSpectrum()
        PlaybackSpectrumSource.readers.incrementAndGet()
        try {
            val stereo = ByteBuffer.allocateDirect(511 * 4).order(ByteOrder.nativeOrder())
            for (i in 0 until 1022) stereo.putShort((i * 1931).toShort())
            results["spectrum_stereo_256_buffers"] = benchmark(warmup = 20, iterations = 80) {
                repeat(256) {
                    tap.configure(48_000, 2, androidx.media3.common.C.ENCODING_PCM_16BIT)
                    tap.accept(stereo, 0, stereo.limit())
                }
                stereo.position()
            }
        } finally {
            PlaybackSpectrumSource.readers.decrementAndGet()
            tap.close()
        }

        val providers = listOf(MusicProvider.Netease, MusicProvider.QQ, MusicProvider.Kugou)
        val pages = List(4) { page ->
            List(120) { i ->
                val provider = providers[i % providers.size]
                val rank = page * 40 + i / providers.size
                val item = offlineRecords[rank].track.copy(id = provider.name + "-" + rank)
                SearchGroups.Hit(provider, item, rank)
            }
        }
        results["aggregate_search_pages_480"] = benchmark(warmup = 10, iterations = 30) {
            val groups = SearchGroups(providers, SearchIdentity::song, { it.fee == 0 }, true)
            pages.sumOf { page ->
                groups.append(page)
                groups.results.sumOf { it.second.size }
            }
        }

        val json = JSONObject()
        for ((name, stats) in results) {
            val obj = JSONObject()
            for ((k, v) in stats) obj.put(k, v)
            json.put(name, obj)
        }
        println("CODA_BENCHMARK_JSON=${json}")
        val outPath = System.getProperty("coda.benchOut").orEmpty().trim()
        if (outPath.isNotEmpty()) {
            File(outPath).apply {
                parentFile?.mkdirs()
                writeText(json.toString(2), Charsets.UTF_8)
            }
        }
        assertTrue(results.isNotEmpty())
    }

    private fun benchmark(warmup: Int, iterations: Int, block: () -> Int): Map<String, Double> {
        var blackhole = 0
        repeat(warmup) { blackhole = blackhole xor block() }
        val allocReader: (() -> Long)? = runCatching {
            val mf = Class.forName("java.lang.management.ManagementFactory")
            val bean = mf.getMethod("getThreadMXBean").invoke(null)
            // Use the exported MXBean interface. JDK 21 encapsulates the implementation class.
            val m = Class.forName("com.sun.management.ThreadMXBean")
                .getMethod("getCurrentThreadAllocatedBytes")
            val reader: () -> Long = { (m.invoke(bean) as Number).toLong() }
            reader
        }.getOrNull()

        val samplesUs = DoubleArray(iterations)
        val startAlloc = allocReader?.let { runCatching { it() }.getOrNull() } ?: -1L
        for (i in 0 until iterations) {
            val t0 = System.nanoTime()
            blackhole = blackhole xor block()
            samplesUs[i] = (System.nanoTime() - t0) / 1_000.0
        }
        val endAlloc = allocReader?.let { runCatching { it() }.getOrNull() } ?: -1L
        if (blackhole == Int.MIN_VALUE + 42) println("unreachable $blackhole")
        samplesUs.sort()
        val medianUs = samplesUs[iterations / 2]
        val p90Us = samplesUs[(iterations * 0.90).toInt().coerceAtMost(iterations - 1)]
        val meanUs = samplesUs.average()
        val allocPerOpKb = if (startAlloc >= 0 && endAlloc >= startAlloc) {
            (endAlloc - startAlloc).toDouble() / iterations / 1024.0
        } else -1.0
        return mapOf(
            "median_us" to medianUs,
            "mean_us" to meanUs,
            "p90_us" to p90Us,
            "ops_per_sec" to (1_000_000.0 / medianUs.coerceAtLeast(0.001)),
            "alloc_kb_per_op" to allocPerOpKb,
        )
    }
}
