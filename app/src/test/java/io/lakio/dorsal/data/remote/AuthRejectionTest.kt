package io.lakio.dorsal.data.remote

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// The rule table the connection acts on (docs/PROTOCOL.md section 3.4, the user's word D.3): a key
// the host refuses costs Dorsal that key and nothing else, a device it revoked or never admitted ends
// the instance, and a host whose registry failed is retried with the credential it has.
class AuthRejectionTest {

    @Test
    fun `a revoked or unknown device ends the instance on either credential`() {
        for (code in listOf("device_revoked", "unauthorized")) {
            assertEquals(AuthRejection.Fatal(code), classifyAuthRejection(code, deviceKeyUsed = true))
            assertEquals(AuthRejection.Fatal(code), classifyAuthRejection(code, deviceKeyUsed = false))
        }
    }

    @Test
    fun `a registry the host could not read is retried on either credential`() {
        assertEquals(
            AuthRejection.Retry("registry_unavailable"),
            classifyAuthRejection("registry_unavailable", deviceKeyUsed = true)
        )
        assertEquals(
            AuthRejection.Retry("registry_unavailable"),
            classifyAuthRejection("registry_unavailable", deviceKeyUsed = false)
        )
    }

    @Test
    fun `a key the host refuses falls back to the pairing token`() {
        assertEquals(AuthRejection.Fallback("bad_auth"), classifyAuthRejection("bad_auth", deviceKeyUsed = true))
        assertEquals(AuthRejection.Fallback("bad_proof"), classifyAuthRejection("bad_proof", deviceKeyUsed = true))
    }

    @Test
    fun `a refused pairing token ends the instance, and an unseen code follows its credential`() {
        assertEquals(AuthRejection.Fatal("bad_auth"), classifyAuthRejection("bad_auth", deviceKeyUsed = false))
        // A code Dorsal has not seen is read by the credential that carried it: a key falls back, a
        // token ends. Nothing is narrowed by guessing, as the project reads an unknown cause.
        assertEquals(AuthRejection.Fallback("something_new"), classifyAuthRejection("something_new", deviceKeyUsed = true))
        assertEquals(AuthRejection.Fatal("something_new"), classifyAuthRejection("something_new", deviceKeyUsed = false))
    }
}
