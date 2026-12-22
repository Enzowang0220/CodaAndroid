// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlaybackMetadataTest {
    private val song = Track("123", "离岸", "甲 / 乙", "海", duration = 180_000)
    private val other = song.copy(id = "qq:42", album = "", duration = 180_300)

    @Test fun onlySafeNamesCanBeSearchedAndOneMissCanUseAnAlias() {
        val metadata = PlaybackMetadata(song.copy(title = "离岸（电视剧《海》片尾曲）", artist = "甲&乙",
            aliases = listOf("https://private/track", "Bearer secret", "data:text/plain,test", "Offshore")))
        val searches = mutableListOf<String>()
        val match = metadata.find { query ->
            searches += query
            if (searches.size == 1) listOf(other.copy(title = "离岸 (Live)")) else listOf(other)
        }
        assertEquals(other, match)
        assertEquals(listOf("离岸 甲", "Offshore 甲"), searches)
        assertTrue(PlaybackMetadata(song.copy(artist = "未知歌手")).queries().isEmpty())
        assertTrue(PlaybackMetadata(song.copy(privateCloud = true)).queries().isEmpty())
        assertTrue(PlaybackMetadata(song.copy(title = "https://private/track")).queries().isEmpty())
        assertEquals(listOf("离岸 久石譲", "离岸 Joe Hisaishi"),
            PlaybackMetadata(song.copy(artist = "久石譲 (Joe Hisaishi)")).queries())
        assertEquals("离岸 AC/DC", PlaybackMetadata(song.copy(artist = "AC/DC")).queries().first())
    }

    @Test fun tiesAreFinalAndBatchCompletionCannotReplaceKnownFields() {
        val metadata = PlaybackMetadata(song)
        var attempts = 0
        assertNull(metadata.find {
            attempts++
            listOf(other, other.copy(id = "qq:43"))
        })
        assertEquals(1, attempts)
        val partial = other.copy(duration = 0, isrc = "CNABC2400001")
        val unrelated = other.copy(id = "qq:other", title = "别的歌", artist = "")
        val private = other.copy(id = "qq:private", privateCloud = true, duration = 0)
        assertEquals(listOf(other.copy(isrc = partial.isrc)), metadata.complete(listOf(partial, unrelated, private)) { requested ->
            assertEquals(listOf(partial), requested)
            listOf(other, unrelated)
        })
        for (replies in listOf(listOf(other, other), listOf(other.copy(artist = "甲 / 丙")),
            listOf(other.copy(isrc = "CNABC2400002")), listOf(other.copy(privateCloud = true)),
            listOf(other.copy(id = "qq:another")))) {
            assertTrue(metadata.complete(listOf(partial)) { replies }.isEmpty())
        }
        val complete = listOf(other, partial.copy(id = "qq:43"))
        assertEquals(complete, metadata.complete(complete) { error("already identified") })
    }

    @Test fun albumEvidenceAndCreditsAreComparedIndependentlyOfSearchOrder() {
        val album = other.copy(id = "qq:release", album = "海 (专辑版)", duration = 181_000)
        val guest = other.copy(id = "qq:wrong", artist = "甲 / 丙", album = "海")
        val hits = listOf(other, guest, album)
        assertEquals(album, TrackMatch.findCrossPlatform(song, hits))
        assertEquals(album, TrackMatch.findCrossPlatform(song, hits.reversed()))
        val translated = JSONObject("""{"id":"7","title":"离岸","artists":[{"name":"Alpha","aliases":["甲"]},"乙"],
            "durationMs":181000}""").scriptTrack(MusicProvider.QQ)
        assertEquals(translated, TrackMatch.findCrossPlatform(song, listOf(guest, translated)))
        assertNull(TrackMatch.findCrossPlatform(song.copy(title = "离岸 (Live in Berlin)"),
            listOf(other.copy(title = "离岸 - Live in Paris"))))
        assertNull(TrackMatch.findCrossPlatform(song.copy(title = "离岸 (Live)"),
            listOf(other.copy(duration = 182_001))))
    }

    @Test fun privateFieldsCannotBeHiddenByASecondKindOrAnOpaqueWrapper() {
        for (data in listOf("""{"_kind":"song","kind":"local"}""", """{"data":{"cloudId":"private"}}""",
            """{"pluginData":{"_drive":"private"}}""", """{"pc":{"id":"private"}}""", "bad-json")) {
            val hidden = song.copy(opaqueData = data)
            assertFalse(hidden.isPublicRecording())
            assertFalse(hidden.foreignSong().has("data"))
            assertNull(CustomSourceScript.musicInfo(hidden, "wy"))
            assertTrue(PlaybackMetadata(hidden).queries().isEmpty())
            assertNull(TrackMatch.findCrossPlatform(hidden, listOf(other)))
        }
    }

    @Test fun inactiveCatalogCanSupplyOnlyAnUnambiguousSavedPublicId() {
        var library = listOf(other, other.copy(id = "qq:private", privateCloud = true),
            other.copy(id = "qq:file", localUri = "file:///private"), other.copy(id = "qq:https://private/track"))
        val matches = LxCatalogMatches(PlaybackVersionIndex()) { library }
        val target = LxCatalogTarget(song, MusicProvider.QQ)
        assertEquals(other, matches.find(target))
        library = listOf(other, other.copy(id = "qq:second"))
        assertNull(matches.find(target))
        library = emptyList()
        assertNull(matches.find(target))
        assertNull(matches.find(LxCatalogTarget(song.copy(privateCloud = true), MusicProvider.Netease)))
    }

    @Test fun staleSavedIdsAreDiscardedAndTargetErrorsNeverExposePluginText() {
        val provider = MusicProvider.of("catalog-stale")
        val target = LxCatalogTarget(song, provider)
        val matches = LxCatalogMatches(PlaybackVersionIndex()) {
            PlaybackAccounts.accessChanged(provider)
            listOf(other.copy(id = "catalog-stale:id"))
        }
        val stale = assertThrows(LxCatalogFailure::class.java) { matches.find(target) }
        assertEquals(PlaybackFailureKind.Authorization, classifyPlaybackFailure(stale))
        assertTrue(playbackFailureMessage(stale).contains(provider.label))
        val denied = LxCatalogFailure(provider, PluginFailure("permission", "private value"))
        assertFalse(playbackFailureMessage(denied).contains("private"))
        assertTrue(playbackFailureMessage(denied).contains(provider.label))
        val timeout = LxCatalogFailure(provider, PluginFailure("timeout", "untrusted"))
        assertEquals(PlaybackFailureKind.Timeout, classifyPlaybackFailure(timeout))
        assertSame(timeout, assertThrows(LxCatalogFailure::class.java) { runPlatformMatchSearch<Track> { throw timeout } })
    }
}
