// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import java.util.Base64

internal fun loginQrImage(value: String?): ByteArray? {
    if (value.isNullOrBlank() || value.length >= 4_000_000) return null
    val encoded = if (value.startsWith("data:image/", ignoreCase = true)) {
        val comma = value.indexOf(',')
        if (comma < 0 || !value.substring(0, comma).endsWith(";base64", ignoreCase = true)) return null
        value.substring(comma + 1)
    } else value
    return try {
        Base64.getDecoder().decode(encoded).takeIf { it.isNotEmpty() }
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal class LoginQrExpired : java.io.IOException("二维码已过期，请刷新")

/** A scan can start a second verification screen near the QR expiry. Repeated
 * scanned replies must not keep that screen alive indefinitely. */
internal class LoginQrDeadline(started: Long) {
    private var until = started + 300_000L
    var confirming = false
        private set

    fun scanned(now: Long) {
        if (confirming) return
        confirming = true
        until = now + 600_000L
    }

    fun remaining(now: Long): Long = (until - now).takeIf { it > 0 } ?: throw LoginQrExpired()
}

internal data class AccountQrProgress(
    val phase: QrLoginPhase, val message: String, val url: String? = null, val image: ByteArray? = null,
)
