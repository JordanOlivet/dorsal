package io.lakio.dorsal.protocol.pairing

import java.net.URLEncoder
import java.util.Base64
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// The pairing offer parser of docs/PROTOCOL.md section 2: the link carries the offer as base64url
// JSON, version 2. The vector below is the shape the live spike of 2026-12-19 decoded.
class PairingOfferTest {

    private val hostKeyB64 = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })

    @Test
    fun `a valid pairing link yields its code`() {
        val link = link("""{"v":2,"endpoint":"ws://100.64.0.5:6768","deviceToken":"tok","publicKeyB64":"$hostKeyB64","pairedDeviceId":"dev-1"}""")
        val code = parsePairingLink(link)
        assertNotNull(code)
        assertEquals("ws://100.64.0.5:6768", code!!.endpoint)
        assertEquals("tok", code.deviceToken)
        assertEquals(hostKeyB64, code.publicKeyB64)
        assertEquals("dev-1", code.pairedDeviceId)
    }

    @Test
    fun `an offer without a paired device id yields null for it`() {
        val code = parsePairingLink(link("""{"v":2,"endpoint":"wss://orca.lan:6768","deviceToken":"tok","publicKeyB64":"$hostKeyB64"}"""))
        assertNotNull(code)
        assertNull(code!!.pairedDeviceId)
    }

    @Test
    fun `an offer with unknown fields still parses`() {
        val code = parsePairingLink(link("""{"v":2,"endpoint":"ws://h:6768","deviceToken":"tok","publicKeyB64":"$hostKeyB64","scope":"full","relay":{"host":"r"}}"""))
        assertNotNull(code)
        assertEquals("ws://h:6768", code!!.endpoint)
    }

    @Test
    fun `a link of another scheme is null`() {
        assertNull(parsePairingLink("https://pair?code=${encoded("""{"v":2}""")}"))
    }

    @Test
    fun `a link of another host is null`() {
        assertNull(parsePairingLink("orca://other?code=${encoded("""{"v":2}""")}"))
    }

    @Test
    fun `a link without the code parameter is null`() {
        assertNull(parsePairingLink("orca://pair?other=x"))
        assertNull(parsePairingLink("orca://pair"))
    }

    @Test
    fun `a code that is not base64 is null`() {
        assertNull(parsePairingLink("orca://pair?code=@@not-base64@@"))
    }

    @Test
    fun `a code of version 1 is null`() {
        assertNull(parsePairingLink(link("""{"v":1,"endpoint":"ws://h:6768","deviceToken":"tok","publicKeyB64":"$hostKeyB64"}""")))
    }

    @Test
    fun `an endpoint that is not a websocket URL is null`() {
        assertNull(parsePairingLink(link("""{"v":2,"endpoint":"http://h:6768","deviceToken":"tok","publicKeyB64":"$hostKeyB64"}""")))
        assertNull(parsePairingLink(link("""{"v":2,"endpoint":"","deviceToken":"tok","publicKeyB64":"$hostKeyB64"}""")))
    }

    @Test
    fun `an endpoint that can pass for another host is null`() {
        val disguised = listOf(
            "ws://192.168.1.5:6768@evil.example",
            "ws://a@192.168.1.5@evil.example",
            "ws://192.168.1.5:6768" + "\\n".repeat(40) + "@evil.example",
            "ws://192.168.1.5 @evil.example",
            "ws://evil.example/" + "a".repeat(3_000),
        )
        disguised.forEach { endpoint ->
            assertNull(
                parsePairingLink(link("""{"v":2,"endpoint":"$endpoint","deviceToken":"tok","publicKeyB64":"$hostKeyB64"}""")),
                endpoint.take(60),
            )
        }
    }

    @Test
    fun `a device token that is blank is null`() {
        assertNull(parsePairingLink(link("""{"v":2,"endpoint":"ws://h:6768","deviceToken":"","publicKeyB64":"$hostKeyB64"}""")))
    }

    @Test
    fun `a public key that is not 32 canonical bytes is null`() {
        val short = Base64.getEncoder().encodeToString(ByteArray(16))
        assertNull(parsePairingLink(link("""{"v":2,"endpoint":"ws://h:6768","deviceToken":"tok","publicKeyB64":"$short"}""")))
        // 32 bytes encoded without padding: not the canonical form Orca pins.
        val unpadded = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32))
        assertNull(parsePairingLink(link("""{"v":2,"endpoint":"ws://h:6768","deviceToken":"tok","publicKeyB64":"$unpadded"}""")))
    }

    @Test
    fun `a code that is not JSON is null`() {
        assertNull(parsePairingLink("orca://pair?code=${encoded("not json")}"))
    }

    @Test
    fun `a code a messaging app URL-encoded still parses`() {
        // Padded base64url, then URL-encoded as a shared link arrives: the padding travels as %3D.
        val json = """{"v":2,"endpoint":"ws://h:6768","deviceToken":"tok","publicKeyB64":"$hostKeyB64","pairedDeviceId":"dev-1"}"""
        val padded = Base64.getUrlEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))
        val code = parsePairingLink("orca://pair?code=" + URLEncoder.encode(padded, "UTF-8"))
        assertNotNull(code)
        assertEquals("dev-1", code!!.pairedDeviceId)
    }

    private fun encoded(json: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray(Charsets.UTF_8))

    private fun link(json: String): String = "orca://pair?code=${encoded(json)}"
}
