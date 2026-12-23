// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

internal data class ReportPresentation(
    val report: ListeningReport?,
    val current: Boolean,
    val failed: Boolean,
    val showProgress: Boolean,
)

/** Keep one complete snapshot while a different period, device or journal revision is read.
 * Clearing history is a hard boundary. A cancelled read must never put those rows back. */
@Composable
internal fun rememberListeningReport(
    range: ReportRange, device: String?, revision: Long, generation: Long, active: Boolean, retry: Int,
    onDevice: (String?) -> Unit, read: suspend () -> ListeningReport,
): ReportPresentation {
    var snapshot by remember(generation) { mutableStateOf<ListeningReport?>(null) }
    var failed by remember(generation, range, device) { mutableStateOf(false) }
    LaunchedEffect(range, device, revision, generation, active, retry) {
        if (!active) return@LaunchedEffect
        val result = runRequest { read() }
        ensureActive()
        failed = result.isFailure
        result.onSuccess {
            snapshot = it
            if (it.device != device) onDevice(it.device)
        }
    }
    val report = snapshot
    val current = report != null && report.range == range && report.device == device
    // Fast local reads need no spinner. Never hide a usable report on a background refresh.
    val switching = active && !current && !failed
    var slow by remember(switching, range, device) { mutableStateOf(false) }
    if (switching) LaunchedEffect(range, device) {
        delay(220)
        slow = true
    }
    return ReportPresentation(report.takeUnless { failed && !current }, current, failed, slow)
}
