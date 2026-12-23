// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [26, 35], qualifiers = "w320dp-h720dp-port-notnight-mdpi")
class InteractionMotionTest : CodaSettingsComposeFixture() {
    private fun ComposeView.advance(ms: Long) {
        for (time in 0L until ms step 16) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(minOf(16, ms - time), TimeUnit.MILLISECONDS)
            (getChildAt(0) as? RootForTest)?.measureAndLayoutForTest()
        }
    }

    private fun ComposeView.frame() = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        .also { draw(Canvas(it)) }

    private fun ComposeView.tap(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, now, action, x, y, 0)
            try { dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    @Test fun sameFrameTapShowsADipAtFixedBoundsWithoutRecomposingTheCard() {
        var clicks = 0
        var compositions = 0
        render(false, {
            CompositionLocalProvider(LocalReducedMotion provides false) {
                Column(Modifier.fillMaxSize().background(Color.White)) {
                    Box(Modifier.size(200.dp, 80.dp)
                        .clickable(null, pressIndication(PressFeedback.Card)) { clicks++ }
                        .background(Color.Black)) {
                        Text("card", color = Color.White)
                        SideEffect { compositions++ }
                    }
                }
            }
        }) {
            val before = awaitLabel("card").boundsInRoot
            val count = compositions
            assertEquals(android.graphics.Color.BLACK, frame().getPixel(100, 40))
            tap(100f, 40f)
            advance(112)
            val pressed = frame()
            assertEquals(1, clicks)
            assertEquals(android.graphics.Color.WHITE, pressed.getPixel(1, 40))
            assertTrue(android.graphics.Color.red(pressed.getPixel(100, 40)) in 20..45)
            assertEquals(before, nodes().first { "card" in it.labels }.boundsInRoot)
            tap(1f, 40f) // Still inside the original hit area.
            advance(850)
            assertEquals(2, clicks)
            assertEquals(android.graphics.Color.BLACK, frame().getPixel(1, 40))
            assertEquals(count, compositions)
        }
    }

    @Test fun headerAnchorsToTheLeadingEdgeAndReducedMotionKeepsOnlyDimming() {
        val events = MutableInteractionSource()
        var reduced by mutableStateOf(false)
        var rtl by mutableStateOf(false)
        var left = 0
        render(false, {
            CompositionLocalProvider(LocalReducedMotion provides reduced,
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                Column(Modifier.width(200.dp).background(Color.White)) {
                    Box(Modifier.size(200.dp, 60.dp).onGloballyPositioned { left = it.positionInRoot().x.toInt() }
                        .indication(events, pressIndication(PressFeedback.Header))
                        .background(Color.Black))
                    Text("header")
                }
            }
        }) {
            awaitLabel("header")
            fun hold(): PressInteraction.Press {
                val down = PressInteraction.Press(Offset.Zero)
                events.tryEmit(down)
                advance(180)
                return down
            }
            val first = hold()
            fun shade(x: Int) = android.graphics.Color.red(frame().getPixel(left + x, 30))
            assertTrue(shade(1) in 120..135)
            assertEquals(255, shade(198))
            events.tryEmit(PressInteraction.Cancel(first))
            advance(800)
            assertEquals(0, shade(198))
            rtl = true
            advance(48)
            val second = hold()
            assertEquals(255, shade(1))
            assertTrue(shade(198) in 120..135)
            events.tryEmit(PressInteraction.Release(second))
            reduced = true
            advance(80)
            val final = hold()
            assertTrue("reduced left=$left shades=${shade(1)}, ${shade(198)}", shade(1) in 120..135)
            assertTrue(shade(198) in 120..135)
            events.tryEmit(PressInteraction.Release(final))
            advance(16)
            assertEquals(0, shade(1))
        }
    }

    @Test fun selectionMarkHasFixedSizeAndClearsAfterRapidChanges() {
        var checked by mutableStateOf(false)
        var reduced by mutableStateOf(false)
        render(false, {
            CompositionLocalProvider(LocalReducedMotion provides reduced) {
                Column(Modifier.fillMaxSize().background(Color.White)) {
                    CodaCheck(checked)
                    Text("below")
                }
            }
        }) {
            val below = awaitLabel("below").boundsInRoot
            val initial = frame()
            checked = true
            advance(64)
            val halfway = frame()
            assertFalse(halfway.sameAs(initial))
            advance(500)
            val selected = frame()
            assertFalse(halfway.sameAs(selected))
            assertEquals(android.graphics.Color.WHITE, selected.getPixel(22, 27))
            assertTrue(android.graphics.Color.green(selected.getPixel(17, 18)) < 160)
            checked = false
            advance(48)
            checked = true
            advance(48)
            checked = false
            advance(250)
            assertTrue(initial.sameAs(frame()))
            reduced = true
            checked = true
            advance(64)
            assertTrue(selected.sameAs(frame()))
            assertEquals(below, nodes().first { "below" in it.labels }.boundsInRoot)
        }
    }

    @Test fun scrollingCancelsRowHighlightAndAnOldReleaseCannotInterruptANewTouch() {
        val source = MutableInteractionSource()
        render(false, {
            CompositionLocalProvider(LocalReducedMotion provides false) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    Box(Modifier.size(200.dp, 64.dp).indication(source, pressIndication(PressFeedback.Row, Color.Black))) {
                        Text("row")
                    }
                }
            }
        }) {
            awaitLabel("row")
            fun shade() = android.graphics.Color.red(frame().getPixel(100, 32))
            fun press() = PressInteraction.Press(Offset.Zero).also { source.tryEmit(it) }
            val first = press()
            advance(48)
            val partial = shade()
            assertTrue(partial in 236..254)
            source.tryEmit(PressInteraction.Cancel(first))
            advance(112)
            assertTrue(shade() > partial)
            val second = press()
            source.tryEmit(PressInteraction.Release(first))
            advance(500)
            assertTrue(shade() in 233..236)
            source.tryEmit(PressInteraction.Release(second))
            advance(450)
            assertEquals(255, shade())
        }
    }

    @Test fun shortcutLensEntersAtItsOwnSlotAndFollowsInterruptedDragAndReversal() {
        var index by mutableIntStateOf(-1)
        var reduced by mutableStateOf(false)
        lateinit var motion: ShortcutMotion
        render(false, {
            CompositionLocalProvider(LocalReducedMotion provides reduced) {
                motion = rememberShortcutMotion(index, 3)
                Box(Modifier.size(180.dp, 52.dp)) {
                    Text("lens")
                    Box(Modifier.size(60.dp, 44.dp).shortcutLens(motion, 60.dp, 3, rtl = false).background(Color.Red))
                }
            }
        }) {
            awaitLabel("lens")
            assertFalse(motion.visible)
            index = 2
            advance(80)
            assertEquals(2f, motion.position.value, .001f)
            assertTrue(motion.opacity in 0.01f..0.99f)
            advance(800)
            assertEquals(1f, motion.opacity, .001f)
            index = 0
            advance(96)
            val moving = motion.position.value
            assertTrue(moving in .01f..1.99f)
            assertTrue(motion.elevation > 0f)
            index = 2
            advance(16)
            assertEquals(moving, motion.position.value, .35f)
            advance(900)
            assertEquals(2f, motion.position.value, .001f)
            motion.position.finger = .4f
            advance(96)
            assertEquals(.4f, motion.position.value, .001f)
            motion.position.release() // A cancelled gesture returns to the selected item.
            assertEquals(.4f, motion.position.value, .001f)
            advance(48)
            assertTrue(motion.position.value in .4f..1.2f)
            advance(900)
            assertEquals(2f, motion.position.value, .001f)
            assertEquals(0f, motion.elevation, .001f)
            index = -1
            advance(850)
            assertFalse(motion.visible)
            reduced = true
            index = 1
            advance(64)
            assertEquals(1f, motion.position.value, .001f)
            assertEquals(1f, motion.opacity, .001f)
            assertEquals(0f, motion.elevation, .001f)
        }
    }

    @Test
    @Config(application = CodaApplication::class)
    fun outgoingTransportKeepsItsPauseGlyphButDisablesAllThreeButtons() {
        var enabled by mutableStateOf(true)
        render(false, {
            val host = LocalActivity.current as ComponentActivity
            val model = remember(host) {
                // Supply a playing session without attaching an actual player or starting audio.
                val factory = ViewModelProvider.AndroidViewModelFactory(host.application)
                ViewModelProvider(host, factory)[CodaModel::class.java].also { model ->
                    val field = PlaybackClock::class.java.getDeclaredField("transport\$delegate").apply { isAccessible = true }
                    @Suppress("UNCHECKED_CAST")
                    (field.get(model.clock) as MutableState<PlaybackTransport>).value = PlaybackTransport.Playing
                }
            }
            Column(Modifier.fillMaxSize().background(Color.White)) {
                Text("transport")
                Row { TransportButtons(model, Modifier.size(60.dp), enabled, 28.dp, 40.dp, compact = false) }
            }
        }) {
            awaitLabel("transport")
            val pause = context.getString(R.string.media_pause)
            fun description() = nodes().flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            assertTrue(pause in description())
            val playing = frame()
            enabled = false
            advance(300)
            assertEquals(3, nodes().count { SemanticsProperties.Disabled in it.config })
            assertTrue(pause in description())
            assertTrue(playing.sameAs(frame()))
        }
    }

    @Test fun shortBufferKeepsTheGlyphAndLongBufferRestoresItWithoutChangingLayout() {
        var loading by mutableStateOf(false)
        render(false, {
            CompositionLocalProvider(LocalReducedMotion provides false) {
                Column(Modifier.background(Color.White)) {
                    TransportGlyph(true, rememberLoadingMotion { loading }, 40.dp, Color.Black, 28.dp, 2.dp)
                    Text("below")
                }
            }
        }) {
            val location = awaitLabel("below").boundsInRoot
            val original = frame()
            loading = true
            advance(120)
            assertTrue(frame().sameAs(original))
            loading = false
            advance(220)
            assertTrue(frame().sameAs(original))
            loading = true
            advance(380)
            assertFalse(frame().sameAs(original))
            assertEquals(location, nodes().first { "below" in it.labels }.boundsInRoot)
            loading = false
            advance(230)
            assertTrue(frame().sameAs(original))
        }
    }

    @Test fun latePlaybackEndpointJoinsTheSameSpinnerWithoutAnotherDelayOrClock() {
        var buffering by mutableStateOf(true)
        var second by mutableStateOf(false)
        var reduced by mutableStateOf(false)
        var compositions = 0
        lateinit var motion: LoadingMotion
        render(false, {
            CompositionLocalProvider(LocalReducedMotion provides reduced) {
                motion = rememberLoadingMotion { buffering }
                Column(Modifier.fillMaxSize().background(Color.White)) {
                    Row {
                        TransportGlyph(true, motion, 40.dp, Color.Black, 28.dp, 2.dp)
                        if (second) TransportGlyph(true, motion, 40.dp, Color.Black, 28.dp, 2.dp)
                    }
                    Text("player")
                    SideEffect { compositions++ }
                }
            }
        }) {
            fun assertMatched() {
                val bitmap = frame()
                val first = Bitmap.createBitmap(bitmap, 0, 0, 40, 40)
                val other = Bitmap.createBitmap(bitmap, 40, 0, 40, 40)
                assertTrue(first.sameAs(other))
            }
            awaitLabel("player")
            advance(468)
            assertEquals(1f, motion.blend, .001f)
            second = true
            advance(32)
            assertMatched()
            val before = frame()
            val count = compositions
            advance(140)
            assertMatched()
            assertFalse(before.sameAs(frame()))
            assertEquals(count, compositions)
            buffering = false
            advance(32)
            buffering = true
            advance(64)
            assertEquals(1f, motion.blend, .001f)
            assertMatched()
            reduced = true
            advance(48)
            val still = frame()
            advance(350)
            assertTrue(still.sameAs(frame()))
            buffering = false
            advance(48)
            assertFalse(motion.visible)
            assertMatched()
        }
    }

    @Test fun lyricControlsStayHiddenAcrossBufferingButRealChangesRevealThem() {
        var transport by mutableStateOf(PlaybackTransport.Playing)
        var missing by mutableStateOf(false)
        var accessibility by mutableStateOf(false)
        var lyrics by mutableStateOf(true)
        lateinit var hidden: MutableState<Boolean>
        render(false, {
            hidden = rememberLyricControlsHidden(lyrics, transport == PlaybackTransport.Playing, transport.loading,
                accessibility, missing)
            Text("controls")
        }) {
            awaitLabel("controls")
            hidden.value = true
            for (state in listOf(PlaybackTransport.Buffering, PlaybackTransport.Initializing, PlaybackTransport.Playing)) {
                transport = state
                advance(64)
                assertTrue(hidden.value)
            }
            transport = PlaybackTransport.Paused
            advance(64)
            assertFalse(hidden.value)
            transport = PlaybackTransport.Playing
            advance(64)
            hidden.value = true
            missing = true
            advance(64)
            assertFalse(hidden.value)
            missing = false
            advance(64)
            hidden.value = true
            accessibility = true
            advance(64)
            assertFalse(hidden.value)
            accessibility = false
            advance(64)
            hidden.value = true
            lyrics = false
            advance(64)
            assertFalse(hidden.value)
        }
    }

    @Test fun annotationTargetsRemainAccessibleWhenSpaceChangesAndDisappearWithThePanel() {
        var height by mutableIntStateOf(96)
        var shown by mutableStateOf(true)
        val changes = mutableListOf<String>()
        render(false, {
            CompositionLocalProvider(LocalReducedMotion provides false) {
                Box(Modifier.fillMaxSize()) {
                    Text("lyrics", Modifier.padding(top = 180.dp))
                    LyricAnnotationActions(shown, shown, height.dp, Modifier, true, false, false,
                        { changes += "roma" }, { changes += "translation" })
                }
            }
        }) {
            fun targets(name: String) = nodes().filter {
                name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }
            fun bounds(name: String) = targets(name).single().boundsInRoot.also {
                assertEquals(44f, it.width, .01f)
                assertEquals(44f, it.height, .01f)
            }
            awaitLabel("lyrics")
            val upper = bounds("罗马音")
            val lower = bounds("歌词翻译")
            assertEquals(upper.right, lower.right, .01f)
            assertEquals(8f, lower.top - upper.bottom, .01f)
            height = 95
            advance(860)
            val start = bounds("罗马音")
            val end = bounds("歌词翻译")
            assertEquals(start.bottom, end.bottom, .01f)
            assertEquals(8f, end.left - start.right, .01f)
            tap(end.center.x, end.center.y)
            advance(32)
            assertEquals(listOf("translation"), changes)
            shown = false
            advance(48)
            assertTrue(targets("罗马音").isEmpty())
            assertTrue(targets("歌词翻译").isEmpty())
            tap(start.center.x, start.center.y)
            advance(36)
            assertEquals(listOf("translation"), changes)
            shown = true
            height = 96
            advance(800)
            assertEquals(upper, bounds("罗马音"))
            assertEquals(lower, bounds("歌词翻译"))
        }
    }

    @Test fun favoritePulsesOnConfirmationOnlyAndStopsOnInterruption() {
        var liked by mutableStateOf<Boolean?>(null)
        var reduced by mutableStateOf(false)
        lateinit var scale: State<Float>
        render(false, {
            scale = favoriteBounce(liked, reduced)
            Text("favorite")
        }) {
            awaitLabel("favorite")
            liked = true
            advance(96)
            assertEquals(1f, scale.value, 0f)
            liked = false
            advance(64)
            liked = true
            advance(112)
            assertTrue(scale.value in 1.06f..1.121f)
            liked = false
            advance(220)
            assertEquals(1f, scale.value, 0f)
            liked = true
            advance(80)
            reduced = true
            advance(48)
            assertEquals(1f, scale.value, 0f)
        }
    }

    @Test fun movingPageDisablesOutgoingClicksAndOnlyTheDestinationCanAct() {
        var page by mutableStateOf(false)
        val hits = mutableListOf<Boolean>()
        render(false, {
            AnimatedContent(page, Modifier.fillMaxSize(), transitionSpec = {
                pageTransition(direction = 1, forward = targetState, replace = false)
            }, label = "Navigation") { current ->
                Box(Modifier.fillMaxSize().then(if (current == page) Modifier else Modifier.inactivePage())
                    .clickable { hits += current }) { Text(if (current) "new" else "old") }
            }
        }) {
            awaitLabel("old")
            page = true
            advance(80)
            assertTrue(nodes().none { "old" in it.labels })
            tap(10f, 110f)
            assertTrue(hits.isEmpty())
            page = false
            advance(48)
            page = true
            advance(500)
            tap(70f, 110f)
            advance(32)
            assertEquals(listOf(true), hits)
        }
    }

    @Test fun internalPanelReversesAndReducedMotionHasNoResidualOffset() {
        var panel by mutableStateOf(false)
        var reduced by mutableStateOf(false)
        render(false, {
            CompositionLocalProvider(LocalReducedMotion provides reduced) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    AnimatedContent(panel, transitionSpec = {
                        (EnterTransition.None togetherWith ExitTransition.None).using(null)
                    }, label = "Pages") { shown ->
                        val title = Modifier.playerPageHeading(transition, !shown)
                        Column(Modifier.fillMaxSize()) {
                            Box(Modifier.size(180.dp, 40.dp).then(title).background(if (shown) Color.Blue else Color.Red))
                            if (shown) Box(Modifier.size(180.dp).playerPageBody(transition).background(Color.Black))
                        }
                    }
                    Text("page", Modifier.padding(top = 300.dp))
                }
            }
        }) {
            awaitLabel("page")
            val cover = frame()
            panel = true
            advance(112)
            val incoming = frame()
            assertTrue(android.graphics.Color.red(incoming.getPixel(80, 125)) in 1..254)
            panel = false
            advance(700)
            assertTrue(cover.sameAs(frame()))
            reduced = true
            panel = true
            advance(48)
            val shown = frame()
            assertEquals(android.graphics.Color.BLUE, shown.getPixel(50, 4))
            assertEquals(android.graphics.Color.BLACK, shown.getPixel(1, 125))
            advance(520)
            assertTrue(shown.sameAs(frame()))
        }
    }
}
