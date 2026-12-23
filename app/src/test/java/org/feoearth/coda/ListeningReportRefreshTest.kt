// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26, 35], qualifiers = "zh-rCN-w320dp-h720dp-port-mdpi")
class ListeningReportRefreshTest : CodaSettingsComposeFixture() {
    private val day = LocalDate.of(2026, 3, 11)
    private fun data(period: ReportPeriod, minutes: Int, device: String? = null): ListeningReport {
        val start = day.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val event = ListeningEvent("event", Track("qq:1", "星光", "歌手"), start, minutes * 60_000L, 300_000L)
        return listeningReport(sequenceOf(event), period.range(0, day), start, ZoneOffset.UTC, day).copy(device = device)
    }

    @Test fun oldSnapshotSurvivesRefreshAndFailuresButCannotBeSharedForAnUnresolvedFilter() {
        var period by mutableStateOf(ReportPeriod.Month)
        var device by mutableStateOf<String?>(null)
        var revision by mutableLongStateOf(0L)
        var generation by mutableLongStateOf(0L)
        var active by mutableStateOf(true)
        var request = CompletableDeferred<ListeningReport>()
        val results = mutableListOf<ReportPresentation>()
        val first = data(ReportPeriod.Month, 2)
        render(false, content = {
            val response = request
            val status = rememberListeningReport(period.range(0, day), device, revision, generation, active,
                retry = 0, onDevice = { device = it }) { response.await() }
            SideEffect { results += status }
            Text("report ${status.report?.totalMs} ${status.current} ${status.failed} ${status.showProgress}")
        }) {
            awaitLabel("report null false false false")
            request.complete(first)
            awaitLabel("report 120000 true false false")
            results.clear()
            request = CompletableDeferred()
            revision++
            awaitLabel("report 120000 true false false")
            request.completeExceptionally(IllegalStateException("test"))
            awaitLabel("report 120000 true true false")
            request = CompletableDeferred()
            val stale = request
            period = ReportPeriod.Week
            awaitLabel("report 120000 false false false")
            awaitLabel("report 120000 false false true")
            request = CompletableDeferred()
            device = "speaker"
            awaitLabel("report 120000 false false false")
            request.complete(data(period, 3, device))
            awaitLabel("report 180000 true false false")
            stale.complete(data(period, 4))
            active = false
            awaitLabel("report 180000 true false false")
            assertTrue(results.isNotEmpty() && results.none { it.report == null || it.report.totalMs == 240_000L })
            generation++
            awaitLabel("report null false false false")
        }
    }

    @Test fun newCoverLoadsOverPreviousPaletteAndNeverLeaksIntoAnotherShare() {
        var url by mutableStateOf<String?>("a")
        val next = CompletableDeferred<ReportArtwork>()
        val first = ReportArtwork(ReportGradient.fallback, null, "a")
        val second = first.copy(source = "b")
        render(false, content = {
            val artwork = rememberReportArtwork(url) { if (it == "a") first else next.await() }
            Text("cover ${artwork.source}, share ${artwork.forSharing(url).source}")
        }) {
            awaitLabel("cover a, share a")
            url = "b"
            awaitLabel("cover a, share null")
            next.complete(second)
            awaitLabel("cover b, share b")
            url = null
            awaitLabel("cover null, share null")
        }
    }

    @Test fun selectedHourRemainsVisibleAsTheJournalUpdates() {
        var report by mutableStateOf(data(ReportPeriod.Month, 2))
        render(false, content = { ListeningHoursCard(report) }) {
            awaitLabel("听歌时段")
            nodes().first { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("9时 ·") }
            }.press()
            awaitLabel("9时 · 2 分钟")
            report = data(ReportPeriod.Month, 3)
            awaitLabel("9时 · 3 分钟")
        }
    }
}
