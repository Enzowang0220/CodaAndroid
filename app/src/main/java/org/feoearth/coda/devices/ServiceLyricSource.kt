// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.MainThread
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File

/** Prefer the foreground selection, including manual imports, refreshes and interim results.
 * Playback can also start from a widget or Auto with no phone UI. In that case a passive
 * resolver follows the same permission and recording rules without writing either cache. */
internal fun serviceLyricDocuments(
    request: LyricRequest,
    resolver: () -> LyricResolver,
): Flow<LyricDocument?> = channelFlow {
    PlaybackLyricDocuments.current
        .map { it?.takeIf { selected -> selected.key == request.cacheKey } }
        .distinctUntilChanged()
        .collectLatest { selected ->
            if (selected != null) {
                trySend(selected.document)
                return@collectLatest
            }
            // Allow the MediaController to receive and bind this transition first.
            delay(150L)
            try {
                val result = resolver().resolve(request, false) { trySend(it.document) }
                trySend(result.selection?.document)
                if (result.failed) CodaLogger.event(LogModule.LYRICS, "lyrics.unavailable", LogLevel.WARN)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                trySend(null)
                CodaLogger.event(LogModule.LYRICS, "lyrics.failed", LogLevel.WARN)
            }
        }
}.conflate().distinctUntilChanged { old, next -> old === next }.flowOn(Dispatchers.IO)

/** One active request per recording and source choice, even when both outputs
 * are enabled. Attach and detach on the service looper, resolve off that looper. */
@MainThread
internal class ServiceLyricSource(
    context: Context,
    private val preferences: SharedPreferences,
    private val parent: CoroutineScope,
) {
    private val passiveResolver by lazy {
        val app = context.applicationContext
        LyricRepository(ProviderLyricGateway(AmllLyrics(AmllStorage.forCache(app.cacheDir))), LyricCache(File(app.filesDir, "lyrics"), readOnly = true),
            LocalLyrics(app)::available, connected = LyricConnectivity(app)::connected,
            offlineLyrics = OfflineMetadataStore.obtain(app)::peekLyrics,
            // A download joining a passive read must still run its own cache write.
            flights = LyricFlights())
    }

    private val requests = mutableMapOf<String, Feed>()

    private inner class Feed(request: LyricRequest) {
        var readers = 0
        val job = SupervisorJob(parent.coroutineContext[Job])
        val documents = serviceLyricDocuments(request) { passiveResolver }
            .shareIn(CoroutineScope(parent.coroutineContext + job), SharingStarted.Lazily, replay = 1)
    }

    fun documents(recording: LyricRecording): Flow<LyricDocument?> = flow {
        val request = withContext(Dispatchers.IO) {
            val prefs = AndroidLyricPreferences(preferences)
            val local = recording.queue.localUri != null
            LyricRequest(recording.queue, prefs.choice(recording.storageId), local && prefs.localNetwork,
                prefs.folder.takeIf { local }, recording)
        }
        val feed = requests.getOrPut(request.cacheKey) { Feed(request) }
        feed.readers++
        try {
            emitAll(feed.documents)
        } finally {
            if (--feed.readers == 0) {
                requests.remove(request.cacheKey)
                feed.job.cancel()
            }
        }
    }
}
