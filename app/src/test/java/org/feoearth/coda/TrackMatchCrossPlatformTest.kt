// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Playback matches are ranked within a single catalog result. No network request occurs here. */
class TrackMatchCrossPlatformTest {
    private val netease = Track(
        id = "186016",
        title = "晴天",
        artist = "周杰伦",
        album = "叶惠美",
        duration = 269_000L,
        artists = listOf(TrackArtist("周杰伦", id = 6452)),
    )

    private fun qq(
        title: String = "晴天",
        artist: String = "周杰伦",
        album: String = "叶惠美",
        duration: Long = 269_000L,
        isrc: String? = null,
        id: String = "qq:0039MnYb0qxYhV",
    ) = Track(
        id = id,
        title = title,
        artist = artist,
        album = album,
        duration = duration,
        isrc = isrc,
        artists = listOf(TrackArtist(artist, mid = "0025NhlN2yWrP4")),
    )

    @Test
    fun theStrictComparisonStillWinsWhenItMatches() {
        val plain = qq()
        val decorated = qq(title = "晴天 (电影《不能说的秘密》插曲)", id = "qq:decorated")
        // Both are the same recording; the strict comparison decides which one is served.
        assertSame(plain, TrackMatch.findCrossPlatform(netease, listOf(plain, decorated)))
    }

    @Test
    fun aDecoratedTitleOnAnotherPlatformIsRecovered() {
        val decorated = qq(title = "晴天 (电影《不能说的秘密》插曲)")
        assertNull(TrackMatch.find(netease, listOf(decorated)))
        assertSame(decorated, TrackMatch.findCrossPlatform(netease, listOf(decorated)))
    }

    @Test
    fun anIsrcReissueOnAnotherAlbumIsRecovered() {
        // Same recording identified by its code, on another album and with a decorated title.
        val reissue = qq(title = "晴天 (电影《不能说的秘密》插曲)", album = "杰伦金曲", isrc = "TWA530300003")
        val original = netease.copy(isrc = "TW-A53-03-00003")
        assertNull(TrackMatch.find(original, listOf(reissue)))
        assertSame(reissue, TrackMatch.findCrossPlatform(original, listOf(reissue)))
    }

    @Test
    fun aDifferentRecordingIsNeverMatched() {
        val live = qq(title = "晴天 (Live)", duration = 271_000L)
        val cover = qq(artist = "翻唱者", id = "qq:cover")
        val otherSong = qq(title = "七里香", id = "qq:other")
        val farAway = qq(duration = 190_000L, id = "qq:short")
        assertNull(TrackMatch.findCrossPlatform(netease, listOf(live, cover, otherSong, farAway)))
    }

    @Test
    fun theSecondPassNeverAcceptsACandidateFromTheSamePlatform() {
        val sameProvider = netease.copy(id = "186017", title = "晴天 (电影《不能说的秘密》插曲)")
        assertNull(TrackMatch.find(netease, listOf(sameProvider)))
        assertNull(TrackMatch.findCrossPlatform(netease, listOf(sameProvider)))
    }

    @Test
    fun anEmptyResultListIsNeverSearchedAgain() {
        assertNull(TrackMatch.findCrossPlatform(netease, emptyList()))
    }

    @Test fun aConflictingCodeOrAmbiguousIdCannotWinByListOrder() {
        val original = netease.copy(isrc = "TW-A53-03-00003")
        val same = qq(album = "", isrc = "TWA530300003", id = "qq:confirmed")
        val wrong = qq(isrc = "TWA530300004")
        assertNull(TrackMatch.findCrossPlatform(original, listOf(wrong)))
        assertSame(same, TrackMatch.findCrossPlatform(original, listOf(qq(), same)))
        assertSame(same, TrackMatch.findCrossPlatform(original, listOf(same, same)))
        assertNull(TrackMatch.findCrossPlatform(original, listOf(same, same.copy(id = "qq:tie"))))
        assertNull(TrackMatch.findCrossPlatform(original, listOf(qq(artist = "另一位", isrc = same.isrc))))
    }

    @Test fun rejectPrivateHitsAndLookalikeEditionsEvenWhenTheTitlesAreIdentical() {
        for (other in listOf(qq().copy(privateCloud = true), qq().copy(localUri = "file:///track"),
            qq().copy(opaqueData = """{"_drive":{}}"""), qq(album = "晴天 (Instrumental)"),
            qq(album = "晴天 (Acoustic)"), qq(title = "晴天 (粤)"), qq(title = "晴天 (独唱)"),
            qq(title = "晴天 (重录版)"), qq(duration = 275_000))) {
            assertNull(other.toString(), TrackMatch.findCrossPlatform(netease, listOf(other)))
        }
        assertNull(TrackMatch.findCrossPlatform(netease.copy(privateCloud = true), listOf(qq())))
    }

    @Test fun namesAndAliasesCanRecoverARecordingWithoutAnAlbumButNotAConflictingGuest() {
        val song = Track("123", "离岸（电视剧《海》片尾曲）", "甲&乙", "海", duration = 180_000,
            artists = listOf(TrackArtist("甲&乙")), aliases = listOf("Offshore"))
        val duet = Track("qishui:1", "Offshore", "乙 / 甲", duration = 180_800)
        val cover = duet.copy(id = "qishui:2", title = "离岸", artist = "甲 / 丙", album = "海")
        assertSame(duet, TrackMatch.findCrossPlatform(song, listOf(cover, duet)))
        assertNull(TrackMatch.findCrossPlatform(song, listOf(cover)))
        val band = song.copy(title = "Song", artist = "AC/DC", artists = emptyList())
        assertNull(TrackMatch.findCrossPlatform(band, listOf(duet.copy(title = "Song", artist = "AC"))))
    }
}
