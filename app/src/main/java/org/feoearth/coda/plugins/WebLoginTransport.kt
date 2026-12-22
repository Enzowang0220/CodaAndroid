// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.webkit.CookieManager
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal fun webRedirect(url: HttpUrl, location: String): String {
    require(location.isNotBlank() && '\\' !in location && location.none { it.isISOControl() })
    // Check absolute and scheme-relative locations before URL resolution can
    // discard userinfo or normalize an invalid callback path.
    return when {
        location.startsWith("http://", true) || location.startsWith("https://", true) -> location
        location.startsWith("//") -> url.scheme + ":" + location
        else -> requireNotNull(url.resolve(location)).toString()
    }
}

internal fun Request.followInOrigin(next: HttpUrl, status: Int): Request {
    require(next.originKey() == url.originKey() && status in setOf(301, 302, 303, 307, 308))
    val builder = newBuilder().url(next).removeHeader("Cookie")
    if (method == "POST" && status in setOf(301, 302, 303)) {
        builder.get().removeHeader("Content-Type").removeHeader("Content-Length")
    }
    return builder.build()
}

/** An XHR owns one network call at a time, including its same-origin redirects. */
internal class LoginPageRequest {
    @Volatile private var active: Call? = null
    @Volatile var cancelled = false
        private set

    fun attach(call: Call) {
        active = call
        if (cancelled) call.cancel()
    }

    fun cancel() {
        cancelled = true
        active?.cancel()
    }
}

/** Only for the user-authorized programmable sandbox, never for browser login. */
internal class WebLoginTransport(
    private val policy: PluginWebPolicy, private val jar: CookieManager, private val check: () -> Unit,
    val observed: MutableSet<HttpUrl> = ConcurrentHashMap.newKeySet(),
) {
    private val active = ConcurrentHashMap.newKeySet<Call>()

    fun stop() = active.forEach(Call::cancel)

    fun <T> execute(
        request: Request, cookies: Boolean = true, followRedirects: Boolean = true,
        exchange: LoginPageRequest? = null, read: (Response) -> T,
    ): T {
        var current = request
        val sendCookies = cookies
        repeat(10) {
            check()
            if (exchange?.cancelled == true) throw pageClosed()
            val url = current.url
            policy.url(url.toString())
            check()
            if (sendCookies && observed.size < 64) observed.add(url.newBuilder().query(null).build())
            val builder = current.newBuilder().removeHeader("Cookie").tag(NetworkStage::class.java, NetworkStage.Web)
            if (sendCookies) jar.getCookie(url.toString())?.let { builder.header("Cookie", it) }
            val grant = policy.grant(url)
            val sent = AtomicBoolean()
            val call = PluginNetworkPolicy.clientFor(url, null, grant) {
                check()
                // The pinned socket transport checks authorization several times
                // during a single exchange. OkHttp calls once per network attempt.
                if (!url.isHttps || grant?.localIp != null) policy.url(url.toString())
                else if (current.body != null && !sent.compareAndSet(false, true))
                    throw PluginFailure("network", "表单不可重放")
            }.newBuilder().retryOnConnectionFailure(current.body == null)
                .callTimeout(20, TimeUnit.SECONDS).build().newCall(builder.build())
            active.add(call)
            try {
                exchange?.attach(call)
                check()
                call.execute().use { response ->
                    check()
                    if (exchange?.cancelled == true) throw pageClosed()
                    // The pinned HttpCore path bypasses OkHttp's responseHeadersEnd.
                    if (!url.isHttps || grant?.localIp != null) NetworkEvents.response(response.code, NetworkStage.Web)
                    if (sendCookies) response.headers("Set-Cookie").forEach { line ->
                        if (Cookie.parse(url, line) != null) jar.setCookie(url.toString(), line)
                    }
                    if (!followRedirects || !response.isRedirect) return read(response)
                    val raw = webRedirect(url, requireNotNull(response.header("Location")))
                    val next = requireNotNull(parseNetworkAddress(raw)).newBuilder().fragment(null).build()
                    if (url.originKey() != next.originKey()) denyPlugin("交互页面不能跨站转发请求")
                    current = current.followInOrigin(next, response.code)
                }
            } finally {
                active.remove(call)
            }
        }
        throw PluginFailure("network", "网页登录重定向过多")
    }
}
