package io.lakio.dorsal.protocol.e2ee

import org.bouncycastle.util.encoders.Hex
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class KeyScheduleTest {

    // Orca's vector (MOBILE_E2EE_V2_VECTOR in mobile-e2ee-v2-fixtures.ts at b57af16), fed the
    // fixture's shared secret the same way Orca's own key-schedule test feeds it.
    @Test
    fun `the session keys match the Orca vector`() {
        val keys = deriveSessionKeys(
            sharedSecret = repeatedByte(5),
            transcript = encodeTranscript(e2EEFixtureHandshake()),
            clientNonce = repeatedByte(2),
            desktopNonce = repeatedByte(4)
        )
        assertEquals(
            "df17ff534df77fd3a30999f4e6200c8fcedefbb15d369301ca62c3cdfea9559a",
            Hex.toHexString(keys.mobileToDesktopKey)
        )
        assertEquals(
            "71365fcf8212a6d63caf909ee28de3c8f689682ef298a374136055e0ab1cde4a",
            Hex.toHexString(keys.desktopToMobileKey)
        )
        assertEquals(
            "339ae1f2bdff63481857d2813c2f19dd1f5aa4824705d5e5daeb25dae7b9196e",
            Hex.toHexString(keys.sessionId)
        )
        assertEquals(
            "ca6385f8bbf64a223fdd59587bfb67e2373891ce9e6d85ab41df8b7a20a168e3",
            Hex.toHexString(keys.transcriptHash)
        )
    }

    // box.before vectors from tweetnacl, the library Orca uses for the shared secret
    // (node/e2ee-crypto.ts); generated 2026-12-19, the public keys deriving from the secret keys.
    @Test
    fun `box before matches the tweetnacl vectors`() {
        val vectors = listOf(
            Triple(
                "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20",
                "07a37cbc142093c8b755dc1b10e86cb426374ad16aa853ed0bdfc0b2b86d1c7c",
                "a641a8adcb6be5279fc73a2d67fe53ceedb160577add8310c7bdd9f7dbe48796"
            ),
            Triple(
                "030a11181f262d343b424950575e656c737a81888f969da4abb2b9c0c7ced5dc",
                "bb50ff9e82a574cfbf820e97f60fb9c143ec7415cf514f8cfd98eff59e059614",
                "a03303a8ac836ee8604a2decd9e512d8a014b8d37ed6fe77f5f84d5cc237ec59"
            ),
            Triple(
                "4242424242424242424242424242424242424242424242424242424242424242",
                "132c442be010fbd57e72603328aa76e71fccc1503aae219327d14d9c9993f472",
                "c9ed377782fd6b50b3d329926dd1b12baaa2742029723f41a0032df7127f8020"
            )
        )
        vectors.forEach { (secretHex, publicHex, sharedHex) ->
            assertArrayEquals(
                Hex.decode(sharedHex),
                boxBeforeSharedSecret(Hex.decode(secretHex), Hex.decode(publicHex)),
                "box.before of $secretHex"
            )
        }
    }
}
