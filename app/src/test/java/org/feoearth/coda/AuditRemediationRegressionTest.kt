// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.QuickJSContext
import com.whl.quickjs.wrapper.QuickJSException
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

class AuditRemediationRegressionTest {
    @Test fun quickJsBridgePreservesSupplementaryUnicodeAndEmbeddedNul() {
        QuickJSLoader.init()
        val expected = "𝄞🎵📀中文\u0000tail-👨\u200D👩\u200D👧\u200D👦"
        val cx = QuickJSContext.forPlugin { _, _, _, _, _ -> expected }
        try {
            val fromJs = cx.evaluate("globalThis.__coda_host__.call('op', 'a', 'b', 'c')", "bridge.js") as String
            assertEquals(expected.length, fromJs.length)
            assertEquals(expected, fromJs)
            val jsCheck = cx.evaluate(
                "const s = globalThis.__coda_host__.call('op', 'a', 'b', 'c'); " +
                    "[s.length, s.codePointAt(0), s.indexOf('\\u0000')].join(',')",
                "len.js",
            ) as String
            assertEquals("${expected.length},${expected.codePointAt(0)},${expected.indexOf('\u0000')}", jsCheck)
        } finally {
            cx.destroy()
        }
    }

    @Test fun quickJsErrorTruncationNeverSplitsMultiByteOrSurrogatePairs() {
        QuickJSLoader.init()
        val cx = QuickJSContext.forPlugin { _, _, _, _, _ -> null }
        try {
            val anchors = listOf(120, 240, 496, 1000, 2020, 4070)
            for (anchor in anchors) {
                for (delta in 0..24) {
                    val prefix = "a".repeat(anchor + delta)
                    val sample = prefix + "🎵📀中\u0000文".repeat(16)
                    val escaped = sample.replace("\u0000", "\\u0000")
                    val thrown = try {
                        cx.evaluate("throw new Error('$escaped')", "trunc.js")
                        null
                    } catch (e: QuickJSException) {
                        e
                    }
                    val message = requireNotNull(thrown?.message)
                    assertTrue(message.isNotEmpty())
                    assertValidUtf16WithoutReplacement(message)
                }
            }
        } finally {
            cx.destroy()
        }
    }

    @Test fun sourceRoutesResolveProxyRejectsDisallowedAndResolvesUnresolved() {
        val allowed = InetAddress.getByName("93.184.216.34")
        val disallowed = listOf(
            InetAddress.getByName("198.18.0.1"),
            InetAddress.getByName("169.254.1.1"),
            InetAddress.getByName("224.0.0.1"),
            InetAddress.getByName("0.0.0.0"),
        )
        var resolvedDns: List<InetAddress> = listOf(allowed)
        var link: SourceLink? = object : SourceLink {
            override val id = SourceLinkId(1L, vpn = false, proxy = null, vpnProxy = false)
            override fun resolve(host: String) = resolvedDns
            override fun routes(address: InetAddress) = true
            override fun bind(socket: Socket) = Unit
        }
        val routes = SourceRoutes(
            current = { link },
            system = object : Dns { override fun lookup(hostname: String) = listOf(allowed) },
        )

        for (bad in disallowed) {
            val failure = kotlin.runCatching {
                routes.resolveProxy(InetSocketAddress(bad, 8080))
            }.exceptionOrNull() as? PluginTunnelFailure
            assertEquals("Expected Unsupported for $bad", PluginTunnelKind.Unsupported, failure?.kind)
        }

        val passthrough = routes.resolveProxy(InetSocketAddress(allowed, 8080))
        assertEquals(allowed, passthrough.address)
        assertEquals(8080, passthrough.port)

        val resolvedViaLink = routes.resolveProxy(InetSocketAddress.createUnresolved("proxy.example.invalid", 3128))
        assertFalse(resolvedViaLink.isUnresolved)
        assertEquals(allowed, resolvedViaLink.address)
        assertEquals(3128, resolvedViaLink.port)

        resolvedDns = listOf(InetAddress.getByName("198.18.0.2"))
        val badDns = kotlin.runCatching {
            routes.resolveProxy(InetSocketAddress.createUnresolved("proxy.example.invalid", 3128))
        }.exceptionOrNull() as? PluginTunnelFailure
        assertEquals(PluginTunnelKind.Resolution, badDns?.kind)

        link = null
        val fallback = routes.resolveProxy(InetSocketAddress.createUnresolved("system.example.invalid", 1080))
        assertFalse(fallback.isUnresolved)
        assertEquals(allowed, fallback.address)
        assertEquals(1080, fallback.port)
    }

    @Test fun serializableNavigationAndCatalogRoutesRoundTrip() {
        val entry = CatalogEntry(
            id = 42L,
            title = "Test Album",
            subtitle = "Artist",
            artwork = "https://example.com/art.jpg",
            kind = CatalogKind.Albums,
            provider = MusicProvider.Netease,
            remoteKey = "remote-42",
        )
        val nav = PhoneNavigation(
            tab = PhoneTab.Library,
            destinations = mapOf(
                PhoneTab.Library to PhoneDestination(
                    tab = PhoneTab.Library,
                    page = PhonePage.Downloads,
                    collection = entry,
                    artistSection = ArtistSectionDestination(entry, ArtistSection.Albums),
                    searchResults = SearchResultRoute("abc", SearchTab.Albums, MusicProvider.of("custom-x")),
                    downloadRoute = DownloadLibraryRoute.Tasks,
                ),
            ),
        )
        val restoredNav = roundTrip(nav)
        assertEquals(nav, restoredNav)
        assertSame(DownloadLibraryRoute.Tasks, restoredNav.current.downloadRoute)
        assertEquals(
            DownloadLibraryRoute.Category(DownloadCategory.Songs),
            roundTrip(DownloadLibraryRoute.Category(DownloadCategory.Songs)),
        )
        assertEquals(
            DownloadLibraryRoute.Collection(DownloadCategory.Playlists, "col-1"),
            roundTrip(DownloadLibraryRoute.Collection(DownloadCategory.Playlists, "col-1")),
        )
    }

    @Test fun downloadSchedulePolicyAvoidsForegroundServiceInBackgroundOnApi31To33() {
        assertEquals(
            DownloadBackend.WorkManagerForeground,
            DownloadSchedulePolicy.selectBackend(30, userInitiated = false, appInForeground = false, taskCount = 1, estimatedTotalBytes = 1L, requestedQuality = AudioQuality.Standard, alwaysHighest = false),
        )
        assertEquals(
            DownloadBackend.WorkManagerForeground,
            DownloadSchedulePolicy.selectBackend(33, userInitiated = true, appInForeground = true, taskCount = 1, estimatedTotalBytes = 1L, requestedQuality = AudioQuality.Standard, alwaysHighest = false),
        )
        assertEquals(
            DownloadBackend.WorkManager,
            DownloadSchedulePolicy.selectBackend(31, userInitiated = false, appInForeground = false, taskCount = 1, estimatedTotalBytes = 1L, requestedQuality = AudioQuality.Standard, alwaysHighest = false),
        )
        assertEquals(
            DownloadBackend.WorkManager,
            DownloadSchedulePolicy.selectBackend(33, userInitiated = true, appInForeground = false, taskCount = 1, estimatedTotalBytes = 1L, requestedQuality = AudioQuality.Standard, alwaysHighest = false),
        )
        assertEquals(
            DownloadBackend.WorkManager,
            DownloadSchedulePolicy.selectBackend(34, userInitiated = false, appInForeground = false, taskCount = 1, estimatedTotalBytes = 1_000_000L, requestedQuality = AudioQuality.Standard, alwaysHighest = false),
        )
        assertEquals(
            DownloadBackend.Uidt,
            DownloadSchedulePolicy.selectBackend(34, userInitiated = true, appInForeground = true, taskCount = 2, estimatedTotalBytes = 1_000_000L, requestedQuality = AudioQuality.Standard, alwaysHighest = false),
        )
    }

    @Test fun crashMarkerBoundsOversizedDetailAndHandlesSmallBuffersAndOom() {
        val page = java.nio.ByteBuffer.allocate(LogStorage.CRASH_RESERVED.toInt())
        CrashMarker(page).write(IllegalStateException("Z".repeat(4000)))
        assertEquals(0x434f4441, page.getInt(0))
        assertEquals(0, page.getInt(12))
        val written = page.getInt(16)
        assertTrue("Written length $written must fit MAX_DETAIL", written in 1..LogEntry.MAX_DETAIL)

        val tiny = java.nio.ByteBuffer.allocate(48)
        CrashMarker(tiny).write(RuntimeException("Y".repeat(500)))
        assertEquals(0x434f4441, tiny.getInt(0))
        assertEquals(28, tiny.getInt(16))

        val oomPage = java.nio.ByteBuffer.allocate(64)
        CrashMarker(oomPage).write(OutOfMemoryError("oom"))
        assertEquals(0x434f4441, oomPage.getInt(0))
        assertEquals(1, oomPage.getInt(12))
        assertEquals(0, oomPage.getInt(16))
    }

    private fun <T> roundTrip(value: T): T {
        val out = ByteArrayOutputStream()
        ObjectOutputStream(out).use { it.writeObject(value) }
        @Suppress("UNCHECKED_CAST")
        return ObjectInputStream(ByteArrayInputStream(out.toByteArray())).use { it.readObject() as T }
    }

    private fun assertValidUtf16WithoutReplacement(text: String) {
        assertFalse("Unexpected replacement char U+FFFD in: $text", text.contains('\uFFFD'))
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            assertFalse("Unexpected unpaired low surrogate at $i", Character.isLowSurrogate(ch))
            if (Character.isHighSurrogate(ch)) {
                assertTrue("Trailing unpaired high surrogate at $i", i + 1 < text.length && Character.isLowSurrogate(text[i + 1]))
                i += 2
            } else {
                i++
            }
        }
    }
}
