// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogMetadataSafetyTest {
    @Test
    fun genericJsonStringAccessorKeepsScalarCompatibilityButRejectsContainers() {
        val json = JSONObject("""{
            "numericId": 713, "count": 28, "enabled": false,
            "object": {"nickname":"must not serialize"}, "array": ["must not serialize"],
            "nullValue": null, "empty": "  ", "fallback": "usable"
        }""")

        assertEquals("713", json.string("numericId"))
        assertEquals("28", json.string("count"))
        assertEquals("false", json.string("enabled"))
        assertEquals("usable", json.string("object", "array", "nullValue", "missing", "empty", "fallback"))
        assertNull(json.string("object", "array", "nullValue", "missing", "empty"))
        assertEquals("usable", json.displayText("object", "array", "fallback"))
        assertNull(json.displayText("object", "array", "numericId", "enabled"))
        assertNull(" {\"creator\":{\"nickname\":\"leak\"}} ".safeDisplayText())
        assertNull("[\"serialized\",\"array\"]".safeDisplayText())
        assertNull("unsafe\u0000text".safeDisplayText())
        assertEquals("valid title", " valid title ".safeDisplayText())
        assertEquals("第一行\n第二行", "第一行\n第二行".safeDisplayText())
    }

    @Test
    fun singleFieldReadersPreserveDisplayRulesAndMixedArtistRows() {
        val aliases = JSONArray().apply { repeat(35) { put("别名$it") } }
        val json = JSONObject().put("id", "sample:123").put("title", "  Song  ")
            .put("artist", false).put("album", "[1, 2]").put("mediaMid", 17L)
            .put("artistLinks", JSONArray()
                .put("bad row").put(JSONObject.NULL)
                .put(JSONObject().put("name", JSONObject().put("x", "bad")))
                .put(JSONObject().put("name", "bad\u0000text"))
                .put(JSONObject().put("name", "   艺人  ").put("id", 42).put("aliases", aliases))
                .put(JSONObject().put("name", "Guest").put("mid", 256).put("aliases", JSONArray())))
        assertEquals("false", json.string("artist"))
        assertNull(json.text("artist"))
        assertNull(json.displayText("album"))
        assertEquals("Song", json.displayText("artist", "album", "title"))
        val restored = Track.fromJson(json)
        assertEquals("Song", restored.title)
        assertEquals("", restored.artist)
        assertEquals("", restored.album)
        assertEquals("17", restored.mediaMid)
        assertEquals(listOf(TrackArtist("艺人", 42, aliases = List(30) { "别名$it" }),
            TrackArtist("Guest", mid = "256")), restored.artists)
        assertEquals(restored, Track.fromJson(JSONObject(restored.toJson().toString())))
    }

    @Test
    fun searchSuggestionsCommentsAndAccountNamesNeverPromoteContainersToDisplayText() {
        val selected = SearchKeywords.select(listOf(
            SearchKeyword(" {\"creator\":{\"id\":123}} "), SearchKeyword("安全文字"), SearchKeyword("bad\u0000text"),
        ), "")
        assertEquals(listOf("安全文字"), selected.map(SearchKeyword::text))

        val author = commentAuthor("9911", "{\"nickname\":\"不显示\"}")
        assertEquals("9911", author?.userId)
        assertEquals("", author?.nickname)
        assertNull(commentRow("comment-1", author, "{\"token\":\"secret\"}", 0, fallbackName = "评论用户"))
        val replies = JSONObject("""{"replies":[
            {"nickname":{"raw":"bad"},"content":{"raw":"secret"}},
            {"nickname":"安全作者","content":"安全回复"}
        ]}""").commentReplies("replies") { row ->
            commentAuthor(row.string("id"), row.displayText("nickname"))
        }
        assertEquals(2, replies.size)
        assertNull(replies[0].content)
        assertNull(replies[0].user)
        assertEquals("安全回复", replies[1].content)
        assertEquals("安全作者", replies[1].user?.nickname)

        assertNull(JSONObject("""{"nickname":{"private":"secret"}}""").displayText("nickname"))
    }

    @Test
    fun featuredAccessibilityTextAndCatalogIdentityDoNotExposeRejectedMetadata() {
        val jsonLeak = "{\"creator\":{\"id\":12345}}"
        val description = featuredCardDescription(MusicProvider.QQ, "  安全標題  ", " $jsonLeak ")
        assertEquals("QQ 音乐，安全標題", description)
        assertFalse(description.contains("12345"))
        assertFalse(description.contains("creator"))

        val first = CatalogEntry(7001, "身份稳定", "建立者甲", null, CatalogKind.Playlists, MusicProvider.QQ)
        val refreshed = first.copy(subtitle = "建立者乙")
        assertEquals(first.searchKey(), refreshed.searchKey())
        assertEquals(first.id, refreshed.id)
    }

    @Test
    fun lyricParsersNeverSerializeContainerFieldsIntoVisibleLines() {

        val qqError = runCatching {
            QQMusicQrc.parse(JSONObject("""{"lyric":{"raw":"secret"}}"""), encoded = false)
        }.exceptionOrNull()
        assertTrue(qqError is java.io.IOException)

        val unsafeLine = JSONArray().put(JSONObject().put("private", "must not display"))
        val annotation = JSONObject().put("content", JSONArray()
            .put(JSONObject().put("type", 1).put("lyricContent", JSONArray().put(unsafeLine)))
            .put(JSONObject().put("type", 0).put("lyricContent", JSONArray().put(unsafeLine))))
        val encoded = java.util.Base64.getEncoder().encodeToString(annotation.toString().toByteArray(Charsets.UTF_8))
        val kugou = KugouLyrics.parse("[language:$encoded]\n[0,1000]<0,1000,0>安全歌詞")
        assertEquals("", kugou.translation)
        assertEquals("", kugou.romanization)
    }
}
