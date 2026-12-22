// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class PluginLoginProtocolTest {
    @Test fun onlyCompleteLoginMethodsAreOffered() {
        fun methods(vararg names: String) = pluginLoginMethods { it in names }
        assertTrue(methods("createQr", "smsLogin", "cancelLogin").isEmpty())
        assertEquals(listOf(PluginLoginMethod.Web), methods("webLogin", "sendSmsCode"))
        assertEquals(PluginLoginMethod.entries, methods("createQr", "checkLogin", "webLogin", "sendSmsCode", "smsLogin"))
    }

    @Test fun booleanPropertiesCannotImpersonateRegisteredMethods() {
        val manifest = PluginManifest.parse(JSONObject("""
            {"id":"demo","name":"Demo","coda":1,"main":"index.js","version":"1.0",
             "sources":[{"id":"demo","name":"Demo","requires":["auth@1"]}]}
        """))
        val bridge = object : CodaBridge {
            override val deviceId = "fixture"
            override fun call(method: String, args: JSONArray, progress: (Long, Long) -> Unit): Any? = null
            override fun changed(source: String) {}
        }
        val calls = CodaCalls(manifest, bridge, { _, _ -> error("unexpected dispatch") }) {}
        val registration = JSONObject("""
            {"capabilities":{"auth@1":{"values":{"webLogin":true,"smsLogin":true,"qrChannels":[]},
              "members":["sendSmsCode","createQr","checkLogin"]}}}
        """)
        calls.request("sources.register", 0, CodaWire.args("demo", registration))
        val auth = requireNotNull(calls.registration("demo")).getJSONObject("auth@1")
        assertEquals(listOf(PluginLoginMethod.QR), pluginLoginMethods { auth.optBoolean(it) })
        assertNotNull(auth.optJSONArray("qrChannels"))
    }

    @Test fun normalizesMainlandPrefixesAndRetainsInternationalNumbers() {
        for (raw in listOf("138 0000 0000", "+86 138-0000-0000", "008613800000000", "8613800000000")) {
            val (country, phone) = loginPhone("86", raw)
            assertEquals("86", country)
            assertEquals("13800000000", phone)
            assertTrue(validLoginPhone("86", phone))
        }
        for (invalid in listOf("12345", "23800000000", "138000000001"))
            assertFalse(validLoginPhone("86", invalid))
        assertEquals("1" to "2025550100", loginPhone("1", "+1 202-555-0100"))
        assertTrue(validLoginPhone("1", "2025550100"))
    }

    @Test fun internationalPasteSwitchesKnownPrefixesWithoutGuessingOthers() {
        for (raw in listOf("+852 5123 4567", "00852-51234567", "＋８５２５１２３４５６７")) {
            assertEquals("852" to "51234567", loginPhone("86", raw))
        }
        assertEquals("86" to "13800000000", loginPhone("852", "+86 13800000000"))
        assertEquals("852" to "51234567", loginPhone("852", "85251234567"))
        assertEquals("852" to "85212345", loginPhone("852", "85212345"))
        assertTrue(validLoginPhone("852", "51234567"))
        for (invalid in listOf("5123456", "512345678", "+1234567"))
            assertFalse(validLoginPhone("852", invalid))
        for (value in listOf("+", "00", "+44 12345678", "004412345678")) {
            val (country, phone) = loginPhone("86", value)
            assertTrue(phone.startsWith("+"))
            assertFalse(validLoginPhone(country, phone))
        }
    }

    @Test fun qrImagesAcceptBothRawBase64AndImageDataUris() {
        val png = byteArrayOf(-119, 80, 78, 71)
        assertArrayEquals(png, loginQrImage("iVBORw=="))
        assertArrayEquals(png, loginQrImage("data:image/png;base64,iVBORw=="))
        for (bad in listOf(null, "", "data:image/png,iVBORw==", "data:text/plain;base64,iVBORw==",
            "data:image/png;base64,", "iVB#Rw", "https://example.org/qr,iVBORw==")) assertNull(loginQrImage(bad))
    }

    @Test fun scannedQrGetsOneBoundedConfirmationWindow() {
        val deadline = LoginQrDeadline(1_000)
        assertEquals(1L, deadline.remaining(300_999))
        deadline.scanned(300_999)
        assertEquals(600_000L, deadline.remaining(300_999))
        deadline.scanned(870_000)
        assertEquals(30_999L, deadline.remaining(870_000))
        assertThrows(LoginQrExpired::class.java) { deadline.remaining(900_999) }
    }

    @Test fun onlyTheScannedPollMayContinueItsOwnPageUntilCancellationOrCompletion() {
        val manifest = PluginManifest.parse(JSONObject("""
            {"id":"demo","name":"Demo","coda":1,"main":"index.js","version":"1.0",
            "sources":[{"id":"demo","name":"Demo","requires":["auth@1"]}]}
        """))
        val bridge = object : CodaBridge {
            override val deviceId = "fixture"
            override fun changed(source: String) {}
            override fun call(method: String, args: JSONArray, progress: (Long, Long) -> Unit) = error("unexpected call")
            override fun callAsync(capability: String?, member: String?, method: String, args: JSONArray,
                progress: (Long, Long) -> Unit) = capability == "auth@1" && member == "checkLogin"
        }
        val replies = LinkedBlockingQueue<JSONArray>()
        lateinit var calls: CodaCalls
        var sequence = 0
        fun attributed(id: Int, op: String, page: String = "a", method: String = "ui.page"): Boolean {
            val request = CodaWire.args(id, JSONArray().put(op).put(page))
            assertEquals("{}", calls.request(method, ++sequence, request))
            val reply = checkNotNull(replies.poll(3, TimeUnit.SECONDS))
            assertEquals(sequence, reply.getInt(0))
            assertTrue(reply.getBoolean(1))
            return reply.getBoolean(2)
        }
        var poll = 0
        var touch = true
        var status = "waiting"
        calls = CodaCalls(manifest, bridge, { op, bytes ->
            val args = CodaWire.array(bytes.decodeToString())
            if (op == "reply") replies.add(args) else {
                poll = args.getInt(0)
                if (touch) assertTrue(attributed(poll, "evaluate"))
                calls.request("settle", 0, CodaWire.args(poll, true, JSONObject().put("status", status).toString()))
            }
        }, {})
        try {
            val registration = JSONObject("""{"capabilities":{"auth@1":{"values":{},"members":["checkLogin","cancelQr"]}}}""")
            calls.request("sources.register", 0, CodaWire.args("demo", registration))
            fun invoke(member: String = "checkLogin") = calls.invoke("demo", "auth@1", member, JSONArray())
            invoke()
            assertFalse(attributed(poll, "show"))
            for (terminal in listOf("cancelQr", "expired", "confirmed", "error")) {
                touch = true
                status = "scanned"
                invoke()
                val origin = poll
                touch = false
                invoke()
                assertTrue(attributed(origin, "script"))
                assertTrue(attributed(origin, "show"))
                assertFalse(attributed(poll, "show"))
                assertFalse(attributed(origin, "open"))
                assertFalse(attributed(origin, "cookies"))
                assertFalse(attributed(origin, "load"))
                assertFalse(attributed(origin, "show", "b"))
                assertFalse(attributed(origin, "show", method = "ui.webSession"))
                status = terminal
                if (terminal == "cancelQr") invoke("cancelQr") else invoke()
                assertFalse(attributed(origin, "evaluate"))
            }
        } finally { calls.close() }
    }

    @Test fun onlyFormCallsHaveTenMinutes() {
        for (member in listOf("webLogin", "sendSmsCode", "smsLogin"))
            assertEquals(600_000L, CodaCalls.authTimeoutMillis(member))
        assertEquals(300_000L, CodaCalls.authTimeoutMillis("createQr"))
        assertEquals(300_000L, CodaCalls.authTimeoutMillis("checkLogin"))
        for (member in listOf("validate", "restoreSession", "getMembership", "cancelLogin", "getProfile"))
            assertEquals(20_000L, CodaCalls.authTimeoutMillis(member))
    }

    @Test fun onlySmsDispatchAcceptsVoidAndBoundsTheCooldown() {
        for (response in listOf(null, JSONObject.NULL, JSONObject()))
            assertEquals(60, loginResponse("sendSmsCode", response).smsResendSeconds())
        for (member in listOf("smsLogin", "webLogin", "createQr", "checkLogin"))
            assertThrows(PluginFailure::class.java) { loginResponse(member, null) }
        for ((seconds, expected) in listOf(-5 to 1, 45 to 45, 9999 to 600))
            assertEquals(expected, JSONObject().put("resendSeconds", seconds).smsResendSeconds())
    }
}
