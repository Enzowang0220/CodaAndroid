// SPDX-License-Identifier: AGPL-3.0-or-later
// Feed state and request fields follow Coda v0.1.7 QishuiFeedModels.swift.
package org.feoearth.coda

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject

internal data class ListeningScene(val title: String, val mode: String, val id: Int? = null) {
    companion object {
        val default = ListeningScene("默认推荐", "default")
        val preferences = listOf(default, ListeningScene("熟悉模式", "familiar"), ListeningScene("新鲜模式", "fresh"))
    }
}

/** Serializable field of historical CatalogEntry snapshots. */
data class QishuiRadio(val id: String, val flow: Int, val trigger: String) : java.io.Serializable {
    private companion object { const val serialVersionUID = 1L }
}

internal sealed interface ListeningFeed {
    data class Scene(val value: ListeningScene) : ListeningFeed
    data class Radio(val value: QishuiRadio) : ListeningFeed
}

internal data class ListeningFeedState(
    val kind: ListeningFeed, val startedAt: Long, val count: Int = 0, val cursor: String = "", val more: Boolean = true,
)

internal data class ListeningFeedPage(val tracks: List<Track>, val state: ListeningFeedState)

internal data class ListeningHistoryItem(val id: String, val position: Long, val duration: Long) {
    fun json(): JSONObject = JSONObject().put("type", "track").put("media_id", id)
        .put("played_mills", position).put("duration", duration / 1000)
}

internal class ListeningFeedSession(
    val provider: MusicProvider,
    val valid: () -> Boolean,
    private val fetch: (ListeningFeedState, List<ListeningHistoryItem>, Set<String>) -> ListeningFeedPage,
) {
    constructor(adapter: ScriptPlatformAdapter) : this(adapter.provider,
        { adapter.revision == PluginHub.revision(adapter.provider) }, ScriptDiscovery(adapter)::sceneFeed)

    suspend fun feed(state: ListeningFeedState, history: List<ListeningHistoryItem>, excluded: Set<String>) =
        runInterruptible(Dispatchers.IO) {
            check(valid())
            fetch(state, history, excluded)
        }
}

/** Shared on the main looper. The screen selects the first page, the service owns all refills. */
internal class ListeningQueueContinuation {
    var pendingMode by mutableStateOf<String?>(null)
        private set
    var activeMode by mutableStateOf<String?>(null)
        private set
    var sceneIssue by mutableStateOf<SceneIssue?>(null)
        private set
    var sceneFailureCode by mutableStateOf<String?>(null)
        private set

    private fun sceneFailure(error: Throwable?) {
        sceneIssue = error?.sceneIssue()
        sceneFailureCode = error.homeCode
    }
    private var revision = 0L
    var error by mutableStateOf<String?>(null)
        private set
    var provider by mutableStateOf<MusicProvider?>(null)
        private set
    private class Active(
        val session: ListeningFeedSession, var state: ListeningFeedState, var slots: Set<String>,
        val previousGeneration: Long,
    ) {
        var loading: Job? = null
        var nextRequest = 0L
        val played = linkedMapOf<String, ListeningHistoryItem>()
    }

    private var active: Active? = null
    private var selection: Job? = null

    /** A pending replacement can still fail. Keep refilling the playing feed
     * until a new queue is actually handed to the player. */
    fun cancelSelection() {
        revision++
        pendingMode = null
        selection?.cancel()
        selection = null
    }

    fun reset() {
        cancelSelection()
        active?.loading?.cancel()
        active = null
        provider = null
        activeMode = null
        sceneFailure(null)
        error = null
    }

    fun start(
        scope: CoroutineScope, kind: ListeningFeed, session: ListeningFeedSession,
        ready: suspend () -> Boolean = { true }, play: (List<Track>) -> Set<String>,
    ) {
        val source = session.provider
        if (source != provider) reset()
        provider = source
        val mode = (kind as? ListeningFeed.Scene)?.value?.mode
        if (mode != null && mode == pendingMode) return
        val request = ++revision
        selection?.cancel()
        pendingMode = mode
        sceneFailure(null)
        error = null
        val state = ListeningFeedState(kind, System.currentTimeMillis() / 1000)
        selection = scope.launch {
            try {
                // Binding belongs to this selection too. A later tap can cancel
                // it without cancelling the shared player connection.
                if (!ready() || request != revision || !session.valid()) return@launch
                val page = session.feed(state, emptyList(), emptySet())
                if (request != revision || !session.valid()) return@launch
                if (page.tracks.isEmpty()) throw TrackUnavailable("${source.label}暂时没有推荐歌曲")
                selection = null
                val previousGeneration = PlayerQueue.state.value.generation
                val slots = play(page.tracks)
                provider = source
                active = Active(session, page.state, slots, previousGeneration)
                activeMode = mode
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (request == revision && session.valid()) {
                    if (kind is ListeningFeed.Scene) sceneFailure(failure)
                    error = message(failure)
                }
            } finally {
                if (request == revision) {
                    selection = null
                    pendingMode = null
                }
            }
        }
    }

    fun record(item: MediaItem?, position: Long, next: MediaItem? = null) {
        val current = active ?: return
        val slot = item?.queueSlotId() ?: return
        if (position <= 0 || slot !in current.slots || slot == next?.queueSlotId()) return
        val track = item.track() ?: return
        if (track.playbackProvider != provider || track.duration <= 0) return
        val played = current.played
        val id = track.remoteKey
        played.remove(id)
        played[id] = ListeningHistoryItem(id, position.coerceAtMost(track.duration), track.duration)
        if (played.size > 20) played.remove(played.keys.first())
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    fun update(scope: CoroutineScope, player: Player, queue: PlaybackQueueController, events: Player.Events? = null) {
        val current = active ?: return
        if (events != null && !events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED,
                Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) return
        if (!current.session.valid()) return reset()
        val snapshot = queue.snapshot()
        // setMediaItems crosses MediaSession asynchronously. Ignore the outgoing timeline until
        // the selected occurrences arrive, but retire the feed if another queue replaces them.
        if (snapshot.currentId !in current.slots && snapshot.slots.none { it.id in current.slots }) {
            if (snapshot.generation != current.previousGeneration) reset()
            return
        }
        if (!player.playWhenReady || !current.state.more || current.loading?.isActive == true ||
            SystemClock.elapsedRealtime() < current.nextRequest || !player.needsQueueContinuation()) return
        val continuationId = snapshot.currentId ?: return
        record(player.currentMediaItem, player.currentPosition)
        val excluded = snapshot.slots.mapTo(hashSetOf()) { it.track.id }
        val history = current.played.values.toList().asReversed()
        current.loading = scope.launch {
            try {
                val page = current.session.feed(current.state, history, excluded)
                if (active !== current || !current.session.valid()) return@launch
                val before = queue.snapshot().slots
                if (before.none { it.id == continuationId } || before.none { it.id in current.slots }) return@launch
                val added = page.tracks.isNotEmpty() && queue.extend(continuationId, page.tracks)
                if (added) current.slots = queue.snapshot().slots.mapTo(hashSetOf(), QueueSlot::id)
                current.state = page.state
                sceneFailure(null)
                error = null
                current.nextRequest = SystemClock.elapsedRealtime() + if (added) 1_000 else 5_000
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (active === current && current.session.valid()) {
                    val issue = failure.sceneIssue()
                    if (current.state.kind is ListeningFeed.Scene) sceneFailure(failure)
                    current.nextRequest = if (issue == SceneIssue.Retry) SystemClock.elapsedRealtime() + 10_000 else Long.MAX_VALUE
                    error = message(failure)
                }
            }
        }
    }

    private fun message(error: Exception) = when (error) {
        is PluginFailure, is TrackUnavailable -> error.localizedMessage.orEmpty()
        else -> "${provider?.label.orEmpty()}暂时无法载入下一批推荐"
    }
}
