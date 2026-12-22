// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Owns the update presentation and the frequency of automatic checks for one app session. */
internal class AppUpdates(
    private val preferences: SharedPreferences,
    private val scope: CoroutineScope,
    enabled: Boolean,
    private val query: suspend () -> UpdateCheck,
) {
    constructor(context: Context, preferences: SharedPreferences, scope: CoroutineScope) : this(
        preferences, scope, context.packageName == AndroidReleases.packageId && !BuildConfig.DEBUG,
        { withContext(Dispatchers.IO) { AndroidReleases.check(context) } },
    )

    var state by mutableStateOf<UpdateCheck>(if (enabled) UpdateCheck.Idle else UpdateCheck.Disabled)
        private set
    var automatic by mutableStateOf(preferences.getBoolean("auto-check-updates", true))
        private set
    var startupUpdate by mutableStateOf<AndroidRelease?>(null)
        private set
    private var started = false

    fun setAutomaticChecks(enabled: Boolean) {
        automatic = enabled
        if (!enabled) startupUpdate = null
        preferences.edit().putBoolean("auto-check-updates", enabled).apply()
    }

    fun checkAtStartup() {
        if (started || state != UpdateCheck.Idle) return
        started = true
        if (!RuntimeSafety.mode.extensions || !automatic) return
        val last = preferences.getLong("app-update-last-success", 0L)
        if (shouldCheck(last, System.currentTimeMillis())) check(atStartup = true)
    }

    fun check(atStartup: Boolean = false) {
        if (state == UpdateCheck.Disabled || state == UpdateCheck.Checking) return
        state = UpdateCheck.Checking
        startupUpdate = null
        scope.launch {
            val result = try {
                query()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                UpdateCheck.Failed
            }
            state = result
            if (result is UpdateCheck.Available || result == UpdateCheck.UpToDate) {
                preferences.edit().putLong("app-update-last-success", System.currentTimeMillis()).apply()
                if (atStartup && automatic && result is UpdateCheck.Available) startupUpdate = result.release
            }
        }
    }

    fun dismiss(release: AndroidRelease) {
        if (startupUpdate == release) startupUpdate = null
    }

    companion object {
        internal fun shouldCheck(last: Long, now: Long): Boolean =
            last <= 0L || last > now || now - last >= 24 * 60 * 60 * 1000L
    }
}
