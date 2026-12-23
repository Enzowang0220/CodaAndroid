// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = CodaApplication::class, sdk = [35], qualifiers = "zh-rCN-sw720dp-w900dp-h720dp-land-mdpi")
class TabletScreenComposeTest : CodaSettingsComposeFixture() {
    @Composable private fun model(): CodaModel {
        val host = LocalActivity.current as ComponentActivity
        return remember(host) {
            val factory = ViewModelProvider.AndroidViewModelFactory(host.application)
            ViewModelProvider(host, factory)[CodaModel::class.java].apply {
                acceptFirstLaunchDisclaimer()
                completeFirstLaunch()
            }
        }
    }

    @Test fun sidebarStaysPinnedWhileLyricsScroll() {
        val panels = TabletPanels().apply { toggle(TabletPanel.Lyrics) }
        val track = Track("local:71", "测试", "歌手", duration = 100_000L)
        val doc = LyricDocument(List(40) { LyricLine(it * 2000L, "第" + it + "句", "译文" + it) })
        val selected = LyricSelection(LyricSource.Embedded, null, doc, LyricMatch(100.0, LyricConfidence.Direct),
            LyricQuality.evaluate(doc, track.duration))
        render(true, content = {
            val player = model()
            remember(player) {
                @Suppress("UNCHECKED_CAST")
                fun <T> assign(target: Any, name: String, value: T) {
                    val field = target.javaClass.getDeclaredField(name + "\$delegate").apply { isAccessible = true }
                    (field.get(target) as MutableState<T>).value = value
                }
                assign(player, "current", track)
                assign(player.lyricsStore, "snapshot", LyricsState(track.id, status = LyricStatus.Ready, selection = selected))
                true
            }
            Box(Modifier.fillMaxSize()) {
                TabletPlaybackPanel(player, panels, Modifier.align(Alignment.CenterEnd))
            }
        }) {
            val header = awaitLabel("歌词").boundsInRoot
            val first = awaitLabel("第0句")
            assertTrue("译文0" in first.labels)
            fun list() = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == "syncedLyricsScroll" }
            val bounds = list().boundsInRoot
            assertEquals(width - 32f, bounds.right, 1f)
            assertEquals(288f, bounds.width, 1f)
            val clock = shadowOf(Looper.getMainLooper())
            val start = SystemClock.uptimeMillis()
            fun send(action: Int, dy: Float) {
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, bounds.center.x, bounds.center.y + dy, 0)
                try { dispatchTouchEvent(event) } finally { event.recycle() }
                clock.idleFor(32, TimeUnit.MILLISECONDS)
            }
            send(MotionEvent.ACTION_DOWN, 120f)
            send(MotionEvent.ACTION_MOVE, 40f)
            send(MotionEvent.ACTION_MOVE, -90f)
            val scroll = list().config[SemanticsProperties.VerticalScrollAxisRange]
            assertTrue(scroll.value() > 100f)
            send(MotionEvent.ACTION_UP, -90f)
            assertEquals(header, awaitLabel("歌词").boundsInRoot)
            assertEquals(bounds, list().boundsInRoot)
            panels.close()
            repeat(20) {
                Snapshot.sendApplyNotifications()
                clock.idleFor(32, TimeUnit.MILLISECONDS)
                (getChildAt(0) as RootForTest).measureAndLayoutForTest()
            }
            assertTrue(nodes().none { it.config.getOrNull(SemanticsProperties.TestTag) == "syncedLyricsScroll" })
        }
    }

    @Test fun coverFlowUsesFilteredRowsIncludingEmptyResults() {
        val tracks = listOf(Track("1", "第一首", "Alice"), Track("2", "第二首", "Bob"))
        val source = CoverFlowSongSource()
        render(true, content = {
            CompositionLocalProvider(LocalWideBrowse provides true, LocalCoverFlowSongs provides source) {
                CodaMenuHost(Modifier.fillMaxSize()) {
                    RecommendedSongs(model(), MusicProvider.of("test"), "新歌速递", "推荐",
                        DiscoveryState(tracks = tracks), 64.dp, Modifier.fillMaxSize(), "test", {}, {})
                }
            }
        }) {
            awaitLabel("第一首") { source.tracks == tracks }
            nodes().first { it.config.getOrNull(SemanticsActions.SetText) != null }.press()
            fun enter(query: String) {
                val action = nodes().firstNotNullOf { it.config.getOrNull(SemanticsActions.SetText)?.action }
                assertTrue(action(AnnotatedString(query)))
            }
            enter("bob")
            awaitLabel("第二首") { source.tracks == listOf(tracks.last()) }
            enter("absent")
            awaitLabel("没有匹配的歌曲") { source.tracks == emptyList<Track>() && !source.loading }
            awaitLabel("取消").press()
            awaitLabel("第一首") { source.tracks == tracks }
        }
    }

    @Test fun recentsAndItsStyleSurviveCompactResizeAndSettings() {
        var width by mutableStateOf(900)
        render(true, content = {
            val model = model()
            CompositionLocalProvider(LocalReducedMotion provides true) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.width(width.dp).fillMaxHeight()) { CodaScreen(model, null, {}) }
                }
            }
        }) {
            fun button(text: String) = nodes().firstOrNull {
                text in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }
            awaitLabel("未在播放") { button("最近") != null }
            assertNotNull(button("设置"))
            assertNull(button("返回"))
            assertNull(button("切换到封面流"))
            requireNotNull(button("最近")).press()
            awaitLabel("最近播放") { button("切换到一般样式") != null }
            requireNotNull(button("切换到一般样式")).press()
            val search = awaitLabel("在最近播放中搜索") { button("切换到封面流") != null }
            assertTrue(search.boundsInRoot.right <= 312f)
            requireNotNull(button("设置")).press()
            awaitLabel("设置") { button("设置") == null }
            val close = context.getString(R.string.network_close_page, "设置")
            requireNotNull(button(close)).press()
            awaitLabel("在最近播放中搜索")
            width = 680
            awaitLabel("音乐库") { button("切换到封面流") == null }
            assertTrue(awaitLabel("在最近播放中搜索").boundsInRoot.width > 312f)
            width = 800
            awaitLabel("在最近播放中搜索") { button("切换到封面流") != null }
            requireNotNull(button("返回")).press()
            awaitLabel("未在播放") { button("返回") == null }
            assertTrue(nodes().none { "在最近播放中搜索" in it.labels })
        }
    }
}
