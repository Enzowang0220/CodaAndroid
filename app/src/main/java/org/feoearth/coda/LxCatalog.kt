// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** LX musicInfo is a public catalog projection. Never pass artwork URLs or the plugin's data object. */
internal object LxCatalog {
    private val handle = Regex("[a-zA-Z0-9_.-]{1,256}")
    private val kugouHash = Regex("[0-9a-fA-F]{32}")
    fun hasId(track: Track) = handle.matches(track.remoteKey)
    private fun String?.valid() = this?.takeIf(handle::matches)
    private fun String?.positive() = this?.toLongOrNull()?.takeIf { it > 0 }
    private fun JSONObject?.identifier(name: String) = when (val value = this?.opt(name)) {
        is String -> value.valid()
        is Number -> value.toString().valid()
        else -> null
    }

    fun musicInfo(track: Track, platform: String): JSONObject? {
        val provider = track.playbackProvider ?: return null
        val data = track.catalogFields()
        if (provider != CustomSourceScript.provider(platform) || !track.isPublicRecording(data)) return null
        val id = track.remoteKey.valid() ?: return null
        val seconds = track.duration.coerceAtLeast(0L) / 1000
        val info = JSONObject()
            .put("name", track.title)
            .put("singer", track.artist.replace(" / ", "、"))
            .put("albumName", track.album)
            .put("interval", String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60))
            .put("img", "")
            .put("albumId", track.albumMid.valid() ?: track.albumId?.takeIf { it > 0 }?.toString().orEmpty())
            .put("types", JSONArray())
            .put("_types", JSONObject())
            .put("typeUrl", JSONObject())
            .put("source", platform)
            .put("songmid", id)
        when (CustomSourceScript.platform(provider)) {
            "tx" -> {
                val mid = data.identifier("qqMid") ?: id
                val numeric = data.identifier("qqSongId").positive() ?: track.providerSongID.positive() ?: id.positive()
                info.put("songmid", mid).put("strMediaMid", data.identifier("qqMediaMid") ?: track.mediaMid.valid() ?: mid)
                    .put("songId", numeric ?: 0L)
            }
            "kg" -> {
                val hash = (data.identifier("kugouHash")?.takeIf(kugouHash::matches) ?: id).uppercase(Locale.ROOT)
                val albumAudio = data.identifier("kugouAlbumAudioId") ?: track.mediaMid.valid()
                info.put("hash", hash).put("songmid", albumAudio ?: hash).put("albumAudioId", albumAudio.orEmpty())
            }
            "mg" -> {
                data.identifier("miguSongId")?.let { info.put("songmid", it) }
                info.put("copyrightId", data.identifier("miguCopyrightId").orEmpty())
                data.identifier("miguAlbumId")?.let { info.put("albumId", it) }
            }
            "qs" -> {
                val trackId = data?.optJSONObject("qishui").identifier("trackID") ?: id
                info.put("id", trackId).put("songmid", trackId)
            }
        }
        return info
    }
}
