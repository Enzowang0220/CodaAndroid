// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import android.app.Application
import android.net.IpPrefix
import android.net.LinkProperties
import android.net.ProxyInfo
import android.net.RouteInfo
import android.net.Uri
import android.os.Build
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [26, 36])
class AndroidSourceNetworksTest {
    // Android 8 exposes the route table for reading only. Populate the
    // framework object through the same hidden constructors Robolectric uses.
    private fun properties() = LinkProperties::class.java.getConstructor().newInstance().apply {
        javaClass.getMethod("setInterfaceName", String::class.java).invoke(this, "tun0")
    }

    private fun LinkProperties.route(prefix: String, type: Int = 1, gateway: String = "0.0.0.0") {
        val subnet = IpPrefix::class.java.getConstructor(InetAddress::class.java, Int::class.javaPrimitiveType)
            .newInstance(InetAddress.getByName(prefix.substringBefore('/')), prefix.substringAfter('/').toInt())
        val route = RouteInfo::class.java.getConstructor(IpPrefix::class.java, InetAddress::class.java,
            String::class.java, Int::class.javaPrimitiveType).newInstance(subnet, InetAddress.getByName(gateway), "tun0", type)
        javaClass.getMethod("addRoute", RouteInfo::class.java).invoke(this, route)
    }

    @Test fun transparentRoutingRequiresADefaultGatewayAndRejectsMoreSpecificRoutes() {
        val fake = InetAddress.getByName("198.18.2.3")
        val onLink = properties().apply { route("0.0.0.0/0") }
        assertNull(AndroidSourceNetworks.defaultGateway(onLink))
        assertFalse(AndroidSourceNetworks.carries(onLink, fake, viaGateway = true))
        val link = properties().apply { route("0.0.0.0/0", gateway = "192.168.1.1") }
        assertEquals(InetAddress.getByName("192.168.1.1"), AndroidSourceNetworks.defaultGateway(link))
        assertTrue(AndroidSourceNetworks.carries(link, fake, viaGateway = true))
        link.route("198.18.0.0/15")
        assertFalse(AndroidSourceNetworks.carries(link, fake, viaGateway = true))
        assertTrue(AndroidSourceNetworks.carries(link, fake))
        val invalid = properties().apply { route("0.0.0.0/0", gateway = "198.19.0.1") }
        assertNull(AndroidSourceNetworks.defaultGateway(invalid))
    }

    @Test fun requireCoverageAndRespectMoreSpecificExclusions() {
        val fake = InetAddress.getByName("198.19.25.23")
        val link = properties()
        link.route("10.0.0.0/8")
        assertFalse(AndroidSourceNetworks.carries(link, fake))
        link.route("0.0.0.0/0")
        assertTrue(AndroidSourceNetworks.carries(link, fake))
        if (Build.VERSION.SDK_INT >= 33) {
            link.route("198.19.0.0/16", RouteInfo.RTN_THROW)
            assertFalse(AndroidSourceNetworks.carries(link, fake))
            assertTrue(AndroidSourceNetworks.carries(link, InetAddress.getByName("198.18.1.2")))
        }
    }

    @Test fun proxyPolicyIncludesPacUrlAndBypassRulesWithoutLoggingThem() {
        fun pac(path: String) = AndroidSourceNetworks.config(emptyList(),
            ProxyInfo.buildPacProxy(Uri.parse("https://example.com/$path")))
        fun direct(excluded: String) = AndroidSourceNetworks.config(emptyList(),
            ProxyInfo.buildDirectProxy("127.0.0.1", 7123, listOf(excluded)))
        assertEquals(pac("a"), pac("a"))
        assertNotEquals(pac("a"), pac("b"))
        assertFalse(pac("private").toString().contains("private"))
        assertEquals(direct("a.com"), direct("a.com"))
        assertNotEquals(direct("a.com"), direct("b.com"))
    }

    @Test fun delegationRequiresAStaticSystemEndpointNotPacOrDns() {
        assertNull(AndroidSourceNetworks.endpoint(ProxyInfo.buildPacProxy(Uri.parse("https://example.com/proxy.pac"))))
        assertNull(AndroidSourceNetworks.endpoint(ProxyInfo.buildDirectProxy("proxy.example.com", 7123)))
        assertNull(AndroidSourceNetworks.endpoint(ProxyInfo.buildDirectProxy("198.18.0.2", 7123)))
        val endpoint = requireNotNull(AndroidSourceNetworks.endpoint(ProxyInfo.buildDirectProxy("127.0.0.1", 7123)))
        assertTrue(endpoint.address.isLoopbackAddress)
        assertEquals(7123, endpoint.port)
    }
}
