// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

class LxCatalogCompatibilityTest {
    private val prelude = File("src/main/assets/lx-host.js").readText()

    @Test fun explicitRegistrationWinsWithoutChangingCacheOrDownloadIdentity() {
        val plugin = MusicProvider.of("demo.test")
        val kuwo = MusicProvider.of("kuwo")
        val capabilities = mapOf("qq" to listOf("hires"), "tx" to listOf("flac"),
            "kw" to listOf("320k"), "demo.test" to listOf("24bit"))
        assertEquals(listOf("hires"), capabilities.lxTokens("tx"))
        assertEquals(listOf("320k"), capabilities.lxTokens("kuwo"))
        assertNotEquals(CustomSourceScript.platform(kuwo), CustomSourceScript.platform(MusicProvider.Bodian))
        assertEquals(plugin, resolveCustomDownloadPlatform(capabilities.keys, null, plugin))
        assertEquals(MusicProvider.QQ, resolveCustomDownloadPlatform(setOf("qq"), MusicProvider.QQ, null))
        assertNull(resolveCustomDownloadPlatform(setOf("qq"), MusicProvider.Kugou, null))
        val track = Track("demo.test:id", "歌", "歌手")
        val rows = customTierRows(track, listOf(CustomAudioSource("id", "name", null, true,
            capabilities = capabilities)), listOf(plugin, MusicProvider.QQ, kuwo))
        assertEquals(listOf("24bit", "hires", "320k"), rows.map { (it.selection as PlaybackSelection.Script).token })
    }

    @Test fun aMissCannotMaskTimeoutOrPermissionFailuresAndPromptsAreNotRetried() {
        val failures = listOf(LxRequestTimeout(), PluginFailure("permission", "denied"),
            CustomSourceAccessDenied("https://audio.example"), CustomSourceApprovalRequired("https://audio.example"),
            LxScriptException("script failed"))
        for (failure in failures) {
            val calls = java.util.concurrent.CopyOnWriteArrayList<String>()
            val thrown = assertThrows(Exception::class.java) {
                resolveCustomAudio(listOf("wy", "tx"), tokensFor = { listOf("flac", "128k") },
                    infoFor = { if (it == "wy") null else CustomAudioMatch(JSONObject(), "qq:1") },
                    request = { _, token, _ -> calls += token; throw failure },
                    probe = { error("unexpected probe") }, targetQuality = AudioQuality.Lossless)
            }
            assertSame(failure, thrown)
            if (failure is LxRequestTimeout || failure is CustomSourceAccessDenied)
                assertEquals(listOf("flac", "128k"), calls)
            else assertEquals(listOf("flac"), calls)
        }
    }

    @Test fun playbackUsesOnlyPublicCatalogFieldsAndTheOriginalPlatformIdentifiers() {
        fun track(provider: String, data: String) = Track(
            "$provider:old", "Song", "A / B", artwork = "https://secret.example/private",
            remoteId = "178", sourceId = provider, albumMid = "ALBUM_A", opaqueData = data,
        )
        val qq = track("qq", """{"qqMid":"A_1","qqMediaMid":"media","qqSongId":79,"token":"secret"}""")
        val info = requireNotNull(CustomSourceScript.musicInfo(qq, "tx"))
        assertEquals("A_1", info.getString("songmid"))
        assertEquals("media", info.getString("strMediaMid"))
        assertEquals(79L, info.getLong("songId"))
        assertEquals("ALBUM_A", info.getString("albumId"))
        assertEquals("A、B", info.getString("singer"))
        assertEquals("", info.getString("img"))
        assertFalse(info.toString().contains("secret"))
        assertNull(CustomSourceScript.musicInfo(qq.copy(privateCloud = true), "tx"))
        assertNull(CustomSourceScript.musicInfo(qq.copy(localUri = "file:///private"), "tx"))
        assertNull(CustomSourceScript.musicInfo(qq.copy(remoteId = "https://private"), "tx"))
        assertNull(CustomSourceScript.musicInfo(qq, "kg"))
        val fallback = requireNotNull(CustomSourceScript.musicInfo(qq.copy(
            opaqueData = """{"qqMid":"file:///private","qqSongId":-100}""", albumMid = "https://private"), "tx"))
        assertEquals("178", fallback.getString("songmid"))
        assertEquals(178L, fallback.getLong("songId"))
        assertEquals("", fallback.getString("albumId"))
        val hash = "abcdef12".repeat(4)
        val kg = track("kugou", """{"kugouHash":"$hash","kugouAlbumAudioId":"09"}""")
        val kugou = requireNotNull(CustomSourceScript.musicInfo(kg, "kg"))
        assertEquals(hash.uppercase(), kugou.getString("hash"))
        assertEquals("09", kugou.getString("songmid"))
        assertEquals("09", kugou.getString("albumAudioId"))
        val mg = track("migu", """{"miguSongId":23,"miguCopyrightId":"abc","miguAlbumId":"456"}""")
        val migu = requireNotNull(CustomSourceScript.musicInfo(mg, "mg"))
        assertEquals("23", migu.getString("songmid"))
        assertEquals("abc", migu.getString("copyrightId"))
        assertEquals("456", migu.getString("albumId"))
        val qs = track("qishui", """{"qishui":{"trackID":"6910237827576347000"}}""")
        val qishui = requireNotNull(CustomSourceScript.musicInfo(qs, "qs"))
        assertEquals("6910237827576347000", qishui.getString("id"))
        assertEquals(qishui.getString("id"), qishui.getString("songmid"))
    }

    @Test fun onlyDeclaredMusicActionsAreExposedAndScriptKeysArePreserved() {
        val script = """
            const music = { type: 'music', actions: ['musicUrl'], qualitys: ['24bit'] }
            const lyrics = { type: 'music', actions: ['lyric'], qualitys: ['flac'] }
            lx.send(lx.EVENT_NAMES.inited, {sources: {
                qs: lyrics, qsvip: music, 'demo.test': music, 'bad/key': music,
                kw: {type:'music', actions:['musicUrl']}, mg: lyrics
            }})
            lx.on(lx.EVENT_NAMES.request, ({source, info}) => ({
                data: {playUrl:'https://audio.example/' + source + '/' + info.musicInfo.source + '/' + info.type},
                get headers() { throw new Error('unrelated data') }
            }))
        """.trimIndent()
        LxScriptHost(prelude).use { host ->
            val result = host.load(script, JSONObject())
            assertEquals(setOf("qs", "demo.test", "kw"), result.capabilities.keys)
            assertEquals(listOf("128k", "320k", "flac", "flac24bit"), result.capabilities["kw"])
            assertEquals("https://audio.example/qsvip/qs/24bit",
                host.musicUrl("qs", "24bit", JSONObject().put("source", "qs")))
            assertEquals("https://audio.example/demo.test/demo.test/24bit",
                host.musicUrl("demo.test", "24bit", JSONObject().put("source", "demo.test")))
        }
    }

    @Test fun aRealMusicRegistrationWinsAndOnlyAnHttpAddressCanLeaveTheSandbox() {
        val script = """
            const music = { type: 'music', actions: ['musicUrl'], qualitys: ['flac'] }
            lx.send(lx.EVENT_NAMES.inited, {sources:{qs:music, qsvip:music}})
            lx.on(lx.EVENT_NAMES.request, ({source, info}) => {
                if (info.musicInfo.invalid) return {url:'file:///private'}
                return {music_url:'https://audio.example/' + source, data:{url:'file:///fake'}}
            })
        """.trimIndent()
        LxScriptHost(prelude).use { host ->
            assertEquals(setOf("qs"), host.load(script, JSONObject()).capabilities.keys)
            assertEquals("https://audio.example/qs", host.musicUrl("qs", "flac", JSONObject()))
            assertThrows(LxScriptException::class.java) {
                host.musicUrl("qs", "flac", JSONObject().put("invalid", true))
            }
        }
    }
}
