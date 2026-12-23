// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import org.junit.Assert.assertEquals
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(application = android.app.Application::class, sdk = [35])
class PlatformPlaylistsTest {
    @get:org.junit.Rule
    val registry: org.junit.rules.TestRule = org.feoearth.coda.RegisteredPlatforms()

    private val netease = MusicProvider.Netease
    private val qq = MusicProvider.QQ
    private val qishui = MusicProvider.Qishui
    private val owned = CatalogEntry(10, "创建的", "", null, CatalogKind.Playlists, provider = netease, owned = true)
    private val liked = owned.copy(id = 11, title = "我喜欢", likedList = true)
    private val saved = owned.copy(id = 12, title = "收藏的", owned = false)

    @Test fun neteaseSectionKeepsLikedFirstAndDropsOtherPlatforms() {
        val stale = owned.copy(id = 13, provider = qq)
        assertEquals(listOf(liked, owned, saved), orderedPlatformPlaylists(netease, listOf(saved, owned, liked, owned, stale)))
    }

    @Test fun qishuiSeparatesOwnedFromSaved() {
        val items = listOf(liked, owned, saved).map { it.copy(provider = qishui) }
        assertEquals(items, orderedPlatformPlaylists(qishui, items.reversed()))
    }

    @Test fun likedSongsStayAggregatedWhileEachPlatformKeepsItsOwnList() {
        val qqLiked = liked.copy(id = 21, provider = qq, title = "我喜欢")
        val qqOwned = owned.copy(id = 22, provider = qq)
        val playlists = mapOf(netease to listOf(liked, owned), qq to listOf(qqOwned, qqLiked))
        assertEquals(listOf(liked, qqLiked), likedPlaylistsOf(listOf(netease, qq)) { playlists.getValue(it) })
        assertEquals(listOf(qqLiked, qqOwned), orderedPlatformPlaylists(qq, playlists.getValue(qq)))
        val merged = mergeLikedTracks(listOf(
            listOf(Track("a", "甲", "A"), Track("c", "丙", "A")),
            listOf(Track("b", "乙", "B"), Track("a", "甲", "B")),
        ))
        assertEquals(listOf("a", "b", "c"), merged.map(Track::id))
    }
}
