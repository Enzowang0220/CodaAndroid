// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppUpdatesTest {
    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("updates", 0)

    @Test fun checksAreSingleFlightAndDisablingSuppressesLatePrompts() = runBlocking {
        val result = CompletableDeferred<UpdateCheck>()
        var calls = 0
        val updates = AppUpdates(prefs, this, true) { calls++; result.await() }
        updates.checkAtStartup()
        updates.check()
        yield()
        assertEquals(1, calls)
        assertEquals(UpdateCheck.Checking, updates.state)
        updates.setAutomaticChecks(false)
        val available = UpdateCheck.Available(AndroidRelease("v1.2.3", 25))
        result.complete(available)
        yield()
        assertEquals(available, updates.state)
        assertNull(updates.startupUpdate)
        assertFalse(AppUpdates(prefs, this, true) { error("disabled") }.automatic)
    }

    @Test fun successThrottlesStartupOnlyAndFailureCanBeRetried() = runBlocking {
        val failed = AppUpdates(prefs, this, true) { UpdateCheck.Failed }
        failed.checkAtStartup()
        yield()
        assertEquals(UpdateCheck.Failed, failed.state)
        val release = AndroidRelease("v1.2.3", 25)
        val next = AppUpdates(prefs, this, true) { UpdateCheck.Available(release) }
        next.checkAtStartup()
        yield()
        assertEquals(release, next.startupUpdate)
        next.dismiss(release)
        assertNull(next.startupUpdate)
        val restarted = AppUpdates(prefs, this, true) { UpdateCheck.UpToDate }
        restarted.checkAtStartup()
        assertEquals(UpdateCheck.Idle, restarted.state)
        restarted.check()
        yield()
        assertEquals(UpdateCheck.UpToDate, restarted.state)
    }
}
