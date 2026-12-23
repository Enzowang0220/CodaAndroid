// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val artwork: String? = null,
    val duration: Long = 0,
    val localUri: String? = null,
    val mediaMid: String? = null,
    val providerToken: String? = null,
    val providerSongID: String? = null,
    val albumId: Long? = null,
    val fee: Int = 0,
    val qualityHashes: Map<String, String> = emptyMap(),
    val artists: List<TrackArtist> = emptyList(),
    val albumMid: String? = null,
    val aliases: List<String> = emptyList(),
    val isrc: String? = null,
    val localFilename: String? = null,
    val privateCloud: Boolean = false,
    val cloudAccount: String? = null,
    val localInfo: LocalPlaybackInfo? = null,
    val sourceId: String? = null,
    val remoteId: String? = null,
    val opaqueData: String? = null,
    val shareUrl: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("artist", artist)
        .put("album", album).put("artwork", artwork).put("duration", duration).put("localUri", localUri).put("mediaMid", mediaMid).put("providerToken", providerToken).put("providerSongID", providerSongID)
        .put("albumId", albumId).put("fee", fee).put("albumMid", albumMid).apply {
            put("sourceId", sourceId).put("remoteId", remoteId).put("dataJson", opaqueData).put("shareUrl", shareUrl)
            localInfo?.let { put("localInfo", it.json()) }
            if (privateCloud) put("privateCloud", true).put("cloudAccount", cloudAccount)
            if (aliases.isNotEmpty()) put("aliases", JSONArray(aliases))
            put("isrc", isrc).put("localFilename", localFilename)
            if (qualityHashes.isNotEmpty()) put("qualityHashes", JSONObject(qualityHashes))
            if (artists.isNotEmpty()) {
                val links = JSONArray()
                for (artist in artists) {
                    links.put(JSONObject().put("name", artist.name).put("id", artist.id)
                        .put("mid", artist.mid).put("aliases", JSONArray(artist.aliases)))
                }
                put("artistLinks", links)
            }
        }

    companion object {
        fun fromJson(json: JSONObject) = Track(
            json.getString("id"), json.displayText("title").orEmpty(), json.displayText("artist").orEmpty(),
            json.displayText("album").orEmpty(), json.stringOrNull("artwork"), json.optLong("duration"),
            json.stringOrNull("localUri"), json.stringOrNull("mediaMid"), json.stringOrNull("providerToken"),
            json.stringOrNull("providerSongID"),
            json.optLong("albumId").takeIf { it > 0 }, json.optInt("fee"),
            json.optJSONObject("qualityHashes")?.let { hashes ->
                hashes.keys().asSequence().mapNotNull { key -> hashes.stringOrNull(key)?.let { key to it } }.toMap()
            }.orEmpty(),
            json.optJSONArray("artistLinks").trackArtists(),
            json.stringOrNull("albumMid"), json.optJSONArray("aliases").lyricNames(),
            json.stringOrNull("isrc"), json.stringOrNull("localFilename"), json.optBoolean("privateCloud"),
            json.stringOrNull("cloudAccount"),
            json.optJSONObject("localInfo")?.let(LocalPlaybackInfo::from),
            json.stringOrNull("sourceId"), json.opt("remoteId") as? String, json.opt("dataJson") as? String, SongLinks.publicUrl(json.opt("shareUrl") as? String),
        )

    }
}

data class TrackArtist(val name: String, val id: Long = 0, val mid: String? = null, val aliases: List<String> = emptyList())

private fun JSONArray?.trackArtists(): List<TrackArtist> {
    if (this == null || length() == 0) return emptyList()
    val artists = ArrayList<TrackArtist>(length())
    for (i in 0 until length()) {
        val item = optJSONObject(i) ?: continue
        val name = item.displayText("name") ?: continue
        artists.add(TrackArtist(name, item.optLong("id"), item.stringOrNull("mid"), item.optJSONArray("aliases").lyricNames()))
    }
    return artists
}

internal fun JSONArray?.lyricNames(): List<String> =
    if (this == null || length() == 0) emptyList() else (0 until minOf(length(), 30)).mapNotNull {
        (opt(it) as? String).safeDisplayText()
    }

internal val Track.libraryProvider: MusicProvider? get() = playbackProvider

private val privateKinds = setOf("cloud", "local")
private fun JSONObject.hasPrivateFields() = !isNull("_drive") || !isNull("pc") || !isNull("kugouCloud") ||
    !isNull("cloudId") || optString("_kind") in privateKinds || optString("kind") in privateKinds ||
    optBoolean("privateCloud") || !isNull("localUri")

internal fun JSONObject.privateRecording() = hasPrivateFields() ||
    optJSONObject("data")?.hasPrivateFields() == true || optJSONObject("pluginData")?.hasPrivateFields() == true

// Keep an opaque provider row local unless its identity and privacy markers can be checked.
internal fun Track.catalogFields() = opaqueData?.let { runCatching { JSONObject(it) }.getOrNull() }

internal fun Track.isPublicRecording(data: JSONObject? = catalogFields()): Boolean =
    !privateCloud && localUri == null && localInfo == null && cloudAccount == null && !id.startsWith("cloud/") &&
        playbackProvider?.sourceId?.let(::validCatalogId) == true && (opaqueData == null || data?.privateRecording() == false)

private fun JSONObject.stringOrNull(key: String): String? =
    string(key)

internal class TrackUnavailable(message: String = "当前平台未提供这首歌的完整音频") : IOException(message)

internal data class TrackLyrics(
    val original: String,
    val translation: String,
    val timed: String,
    val romanization: String,
    val instrumental: Boolean = false,
    val additionalTiming: List<String> = emptyList(),
    val timedTranslation: String = "",
    val timedRomanization: String = "",
)

enum class CatalogKind(val label: String) {
    Songs("歌曲"),
    Artists("歌手"),
    Albums("专辑"),
    Playlists("歌单"),
}

data class CatalogEntry(
    val id: Long,
    val title: String,
    val subtitle: String,
    val artwork: String?,
    val kind: CatalogKind,
    val provider: MusicProvider = MusicProvider.of("unknown"),
    val providerSource: Int = 0,
    val remoteKey: String? = null,
    val owned: Boolean = false,
    val likedList: Boolean = false,
    val isChart: Boolean = false,
    val playCount: Long = 0,
    val trackCount: Int = -1,
    val releaseTime: Long = 0,
    val releaseType: String? = null,
    val isRadio: Boolean = false,
    val qishuiRadio: QishuiRadio? = null,
    val remoteId: String? = null,
    val opaqueData: String? = null,
    val creatorName: String? = null,
    val creatorAvatarUrl: String? = null,
    val ownerId: String? = null,
) : java.io.Serializable {
    val knownTrackCount: Int? get() = trackCount.takeIf { it >= 0 }

    // Older serialized cards defaulted missing plugin counts to zero.
    private val hasCountSemantics = true
    private fun readResolve(): Any {
        val rawJson = opaqueData
        if (hasCountSemantics || rawJson == null) return this
        val raw = runCatching { JSONObject(rawJson) }.getOrNull() ?: return this
        val creator = if (kind == CatalogKind.Playlists) raw.scriptCreator(provider) else null
        return copy(trackCount = if (trackCount == 0) raw.scriptTrackCount() ?: -1 else trackCount,
            creatorName = creator?.name, creatorAvatarUrl = creator?.avatar, ownerId = creator?.id)
    }

    fun displayTrack() = Track("collection:$id", title, subtitle, artwork = artwork)

    private companion object {
        const val serialVersionUID = -6952089461989381340L
    }
}

internal data class CatalogResults(
    val tracks: List<Track> = emptyList(), val entries: List<CatalogEntry> = emptyList(), val nextOffset: Int? = null,
) {
    fun append(page: CatalogResults): CatalogResults {
        val songs = (tracks + page.tracks).distinctBy(Track::id)
        val cards = (entries + page.entries).distinctBy { it.remoteKey ?: it.id.toString() }
        val next = page.nextOffset?.takeIf { it != nextOffset && (songs.size > tracks.size || cards.size > entries.size) }
        return CatalogResults(songs, cards, next)
    }
}
internal const val ARTIST_ALBUM_PAGE_SIZE = 20
internal data class CatalogPage(val entries: List<CatalogEntry>, val next: String? = null)
data class ChartRank(val position: Int, val previous: Int? = null, val growth: Double? = null)
internal data class CollectionDetails(
    val tracks: List<Track> = emptyList(),
    val title: String? = null,
    val subtitle: String? = null,
    val artwork: String? = null,
    val avatar: String? = null,
    val trackCount: Int? = null,
    val albumCount: Int? = null,
    val releaseTime: Long = 0,
    val playCount: Long = 0,
    val ranks: Map<String, ChartRank> = emptyMap(),
    val description: String? = null,
    val albumArtist: CatalogEntry? = null,
    val ownerId: String? = null,
    val owned: Boolean? = null,
    // null for previews and metadata, false for a detail read with missing rows.
    val tracksComplete: Boolean? = null,
    // Occurrence-aligned playlist metadata, never part of a recording's identity.
    val addedTimes: List<Long> = emptyList(),
)

internal enum class ListeningPeriod { Recent, Week, Overall }

internal data class ListeningEntry(val track: Track, val count: Int? = null, val playedAtMillis: Long? = null)

internal fun playedAtMillis(timestamp: Double): Long? =
    timestamp.takeIf { it.isFinite() && it > 0 && it < 100_000_000_000_000.0 }
        ?.let { (if (it > 10_000_000_000.0) it else it * 1_000).toLong() }

internal data class ListeningStatistics(
    val level: Int?, val songs: Int?, val follows: Int?, val followers: Int?, val playlists: Int?,
)
