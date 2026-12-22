// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import java.io.IOException
import java.util.concurrent.TimeUnit

/** Attribute errors to the catalog that actually failed. Never display a script's message. */
internal class LxCatalogFailure(
    val provider: MusicProvider, failure: PluginFailure, hint: String = pluginProblem(failure),
) : IOException("${provider.label} · $hint", failure)

/** Keep the same catalog and account from lookup through media verification. */
internal class LxCatalogTarget(val track: Track, val provider: MusicProvider) {
    val account = PlaybackStreams.accountRevision(provider)

    fun checkCurrent() {
        if (track.playbackProvider == provider) return
        if (PlaybackStreams.accountRevision(provider) != account)
            throw LxCatalogFailure(provider, PluginFailure("permission", "stale"), "曲库账号或授权已变更，请重试")
        if (!PluginHub.isScript(provider)) return
        if (PlaybackAccounts.version(provider).expired)
            throw LxCatalogFailure(provider, PluginFailure("auth-required", "expired"))
        if (!PluginHub.allowed(provider, "automatic") || !PluginHub.allowed(provider, "search"))
            throw LxCatalogFailure(provider, PluginFailure("permission", "denied"), "请在插件权限中开启搜索和自动选源")
    }
}

/** A disabled catalog can supply a saved public id. An active one must still authorize matching. */
internal class LxCatalogMatches(
    private val versions: PlaybackVersionIndex = playbackVersions,
    private val favorites: () -> List<Track>,
) {
    private class Result(val track: Track?) {
        private val time = System.nanoTime()
        fun valid() = System.nanoTime() - time < TimeUnit.SECONDS.toNanos(if (track == null) 15L else 600L)
    }
    private val cache = FastLruCache<String, Result>(64)

    private fun saved(track: Track, provider: MusicProvider): Track? {
        val candidates = (versions.candidates(track, provider).asSequence() + favorites().asSequence().filter {
            it.playbackProvider == provider && track.title.trim().equals(it.title.trim(), ignoreCase = true)
        }).filter { it.isPublicRecording() && LxCatalog.hasId(it) }
            .distinctBy(Track::id).take(PLAYBACK_HITS + 1).toList()
        // A longer list could hide a tie.
        if (candidates.isEmpty() || candidates.size > PLAYBACK_HITS) return null
        return TrackMatch.findCrossPlatform(track, candidates)
    }

    fun find(
        target: LxCatalogTarget,
        sourceId: String? = null,
        sourceRevision: String? = null,
        authorizationFingerprint: String = "",
        requestPriority: LxRequestPriorityState? = null,
    ): Track? {
        val track = target.track
        val provider = target.provider
        if (!track.isPublicRecording()) return null
        if (track.playbackProvider == provider) return track
        if (!track.canMatchPlaybackSource()) return null
        target.checkCurrent()
        val catalog = provider.scriptPlatform() ?: return saved(track, provider).also { target.checkCurrent() }
        if (!catalog.has("search@1", "searchSongs")) return null
        val key = CustomPlatformMatchIdentity(
            sourceId = sourceId.orEmpty(),
            sourceRevision = sourceRevision.orEmpty(),
            authorizationFingerprint = authorizationFingerprint,
            requestedTrackId = track.id,
            requestedProvider = track.playbackProvider,
            targetProvider = provider,
            targetAccountFingerprint = target.account.cacheFingerprint(),
            query = Hashing.sha256Hex(track.toJson().toString().toByteArray()),
            targetDurationMs = track.duration,
        ).cacheKeyMaterial()
        cache[key]?.takeIf(Result::valid)?.let { target.checkCurrent(); return it.track }
        val priority = requestPriority ?: LxRequestPriorityState(LxRequestPriority.Playback)
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LxBudget.SOURCE_MS)
        val found = runPlatformMatchSearch {
            LxRequestScheduler.executeCoalesced(key, priority, deadline, maxAttempts = 1) {
                val metadata = PlaybackMetadata(track)
                val result = metadata.find { query ->
                    target.checkCurrent()
                    try {
                        catalog.playbackCandidates(query, metadata).filter(LxCatalog::hasId)
                    } catch (failure: PluginFailure) {
                        throw LxCatalogFailure(provider, failure)
                    }
                }
                target.checkCurrent()
                Result(result)
            }
        } ?: return null
        target.checkCurrent()
        cache[key] = found
        return found.track
    }
}
