// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.os.Bundle
import android.os.Looper
import android.os.Process
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@androidx.annotation.OptIn(UnstableApi::class)
class ListeningQueueContinuationTest {
    private val mode = ListeningFeed.Scene(ListeningScene.default)
    private fun track(n: Int) = Track("qishui:$n", "歌曲$n", "歌手", duration = 180_000)
    private val first = (1..5).map(::track)

    // Install the first page over MediaSession, then remove the UI entirely. Drive real player
    // transitions without preparing a decoder or contacting a music service.
    private fun withFeed(session: ListeningFeedSession, test: (Player) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val service = Robolectric.buildService(PlaybackService::class.java).create()
        val screen = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val self = MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                app.packageName, Process.myPid(), Process.myUid(), 1, 1, true, Bundle.EMPTY, true)
            val media = requireNotNull(service.get().onGetSession(self))
            val player = requireNotNull(PlaybackDeck.current.value?.player)
            val request = MediaController.Builder(app, media.token).buildAsync()
            try {
                val controller = request.completed()
                PlayerQueue.listening.start(screen, mode, session) { tracks ->
                    val items = tracks.map { it.mediaItemFrom(0) }
                    PlayerQueue.listening.reset() // CodaModel.startPlayback retires the previous queue.
                    controller.setMediaItems(items, 0, 0)
                    items.mapTo(hashSetOf()) { requireNotNull(it.queueSlotId()) }
                }
                idleUntil { player.mediaItemCount == 5 && PlayerQueue.listening.activeMode == "default" }
            } finally {
                screen.cancel()
                MediaController.releaseFuture(request)
            }
            test(player)
        } finally {
            screen.cancel()
            service.destroy()
        }
        assertNull(PlayerQueue.listening.activeMode)
    }

    @Test fun repeatedTapWhileBindingKeepsTheOriginalSceneRequest() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val waiting = CompletableDeferred<Boolean>()
        val feed = ListeningQueueContinuation()
        val session = ListeningFeedSession(MusicProvider.Qishui, { true }) { state, _, _ ->
            ListeningFeedPage(first, state)
        }
        var bindings = 0
        val played = mutableListOf<Int>()
        try {
            repeat(2) { request ->
                feed.start(scope, mode, session, ready = { bindings++; waiting.await() }) {
                    played.add(request)
                    emptySet()
                }
            }
            assertEquals(1, bindings)
            assertTrue(waiting.complete(true))
            idleUntil { scope.coroutineContext.job.children.none() }
            assertEquals(listOf(0), played)
            assertEquals("default", feed.activeMode)
            assertNull(feed.pendingMode)
        } finally {
            waiting.cancel()
            scope.cancel()
        }
    }

    @Test fun supersededFeedDoesNotFetchAfterTheControllerConnects() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val waiting = CompletableDeferred<Boolean>()
        val fetched = AtomicBoolean()
        val feed = ListeningQueueContinuation()
        val session = ListeningFeedSession(MusicProvider.Qishui, { true }) { state, _, _ ->
            fetched.set(true)
            ListeningFeedPage(first, state)
        }
        try {
            feed.start(scope, mode, session, ready = { waiting.await() }) { error("unexpected queue") }
            assertEquals("default", feed.pendingMode)
            feed.cancelSelection()
            assertTrue(waiting.complete(true))
            idleUntil { scope.coroutineContext.job.children.none() }
            assertFalse(fetched.get())
            assertNull(feed.pendingMode)
            assertNull(feed.activeMode)
        } finally {
            waiting.cancel()
            scope.cancel()
        }
    }

    @Test fun cancellingANewSelectionPreservesThePlayingFeedAndItsNextPage() {
        val active = ListeningFeedSession(MusicProvider.Qishui, { true }) { state, _, _ ->
            ListeningFeedPage(if (state.count == 0) first else listOf(track(6)),
                state.copy(count = state.count + 1, more = state.count == 0))
        }
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pending = ListeningFeedSession(MusicProvider.Qishui, { true }) { state, _, _ ->
            entered.countDown()
            check(release.await(8, TimeUnit.SECONDS))
            ListeningFeedPage(listOf(track(100)), state)
        }
        withFeed(active) { player ->
            val screen = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            try {
                PlayerQueue.listening.start(screen, mode, pending) { error("cancelled feed replaced the queue") }
                idleUntil { entered.count == 0L }
                PlayerQueue.listening.cancelSelection()
                release.countDown()
                assertNull(PlayerQueue.listening.pendingMode)
                assertEquals("default", PlayerQueue.listening.activeMode)
                player.playWhenReady = true
                player.seekTo(4, 0)
                idleUntil { player.mediaItemCount == 6 }
                assertEquals(track(6).id, player.getMediaItemAt(5).track()?.id)
            } finally {
                release.countDown()
                screen.cancel()
            }
        }
    }

    @Test fun transientFailureRetriesTheSamePageAndAnAccountChangeRetiresTheFeed() {
        val valid = AtomicBoolean(true)
        val requests = CopyOnWriteArrayList<Int>()
        val session = ListeningFeedSession(MusicProvider.Qishui, valid::get) { state, _, _ ->
            requests.add(state.count)
            when (requests.size) {
                1 -> ListeningFeedPage(first, state.copy(count = 1))
                2 -> throw PluginFailure("network", "网络暂时不可用")
                else -> ListeningFeedPage(listOf(track(6)), state.copy(count = 2))
            }
        }
        withFeed(session) { player ->
            player.playWhenReady = true
            player.seekTo(3, 0)
            idleUntil { PlayerQueue.listening.sceneIssue == SceneIssue.Retry }
            player.seekTo(4, 0)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(0, 1), requests)
            shadowOf(Looper.getMainLooper()).idleFor(11, TimeUnit.SECONDS)
            player.pause()
            player.play()
            idleUntil { player.mediaItemCount == 6 }
            assertNull(PlayerQueue.listening.sceneIssue)
            assertEquals(listOf(0, 1, 1), requests)
            valid.set(false)
            player.seekTo(5, 0)
            idleUntil { PlayerQueue.listening.activeMode == null }
            assertEquals(listOf(0, 1, 1), requests)
        }
    }

    @Test fun serviceContinuesPastFiveAndTenWithTheSameSceneAndNoScreen() {
        val requests = CopyOnWriteArrayList<ListeningFeedState>()
        val histories = CopyOnWriteArrayList<List<ListeningHistoryItem>>()
        val exclusions = CopyOnWriteArrayList<Set<String>>()
        val session = ListeningFeedSession(MusicProvider.Qishui, { true }) { state, history, excluded ->
            requests.add(state)
            histories.add(history)
            exclusions.add(excluded)
            val page = state.count + 1
            val tracks = if (page == 1) first else ((page - 1) * 5..page * 5).map(::track)
            ListeningFeedPage(tracks, state.copy(count = page, cursor = "page$page", more = page < 3))
        }
        withFeed(session) { player ->
            val original = PlayerQueue.state.value.slots.map { it.id }
            player.playWhenReady = true
            player.seekTo(2, 42_000)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, requests.size)
            player.seekTo(3, 0)
            idleUntil { player.mediaItemCount == 10 }
            assertEquals(3, player.currentMediaItemIndex)
            assertEquals(original, PlayerQueue.state.value.slots.take(5).map { it.id })
            assertEquals(first.map { it.id }.toSet(), exclusions[1])
            assertTrue(ListeningHistoryItem("3", 42_000, 180_000) in histories[1])
            player.seekTo(4, 0)
            player.seekToNextMediaItem()
            assertEquals(track(6).id, player.currentMediaItem?.track()?.id)
            // Even when every original occurrence is removed, the appended page still belongs to this feed.
            player.removeMediaItems(0, 5)
            shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
            player.seekTo(3, 0)
            idleUntil { player.mediaItemCount == 10 }
            assertEquals((6..15).map { track(it).id }, PlayerQueue.state.value.slots.map { it.track.id })
            shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
            player.seekTo(9, 0)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(0, 1, 2), requests.map { it.count })
            assertEquals(listOf("", "page1", "page2"), requests.map { it.cursor })
            assertTrue(requests.all { it.kind == mode && it.startedAt == requests.first().startedAt })
        }
    }

    @Test fun pausedTailWaitsAndReplacingTheQueueCancelsAnOutstandingPage() {
        val gate = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val requests = CopyOnWriteArrayList<Int>()
        val session = ListeningFeedSession(MusicProvider.Qishui, { true }) { state, _, _ ->
            requests.add(state.count)
            if (state.count == 0) ListeningFeedPage(first, state.copy(count = 1))
            else try {
                gate.await()
                ListeningFeedPage(listOf(track(6)), state.copy(count = 2))
            } finally {
                finished.countDown()
            }
        }
        withFeed(session) { player ->
            try {
                player.seekTo(3, 0)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(listOf(0), requests)
                player.playWhenReady = true
                idleUntil { requests.size == 2 }
                player.seekTo(4, 0)
                val replacement = QueueSlot(QueueSlot.newId(), track(5))
                player.setMediaItem(replacement.toMediaItem())
                idleUntil { PlayerQueue.listening.activeMode == null && finished.count == 0L }
                assertEquals(listOf(0, 1), requests)
                assertEquals(listOf(replacement.id), PlayerQueue.state.value.slots.map { it.id })
            } finally {
                gate.countDown()
            }
        }
    }
}
