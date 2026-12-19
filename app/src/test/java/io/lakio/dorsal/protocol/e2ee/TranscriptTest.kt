package io.lakio.dorsal.protocol.e2ee

import org.bouncycastle.util.encoders.Hex
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

// The transcript is pinned by Orca's own vector (MOBILE_E2EE_V2_VECTOR in
// mobile-e2ee-v2-fixtures.ts at b57af16): the fixture's hello and ready must encode to 1347 bytes
// hashing to ca6385…; the key-schedule test then derives the keys from that transcript. The direct
// variant — the one Dorsal speaks — is pinned by the hash Orca's own encoder produces on the same
// fixture with a direct context, generated 2026-12-19.
class TranscriptTest {

    @Test
    fun `the relay fixture transcript matches the Orca vector length`() {
        assertEquals(1347, encodeTranscript(e2EEFixtureHandshake()).size)
    }

    @Test
    fun `the relay fixture transcript hashes to the Orca vector hash`() {
        val transcript = encodeTranscript(e2EEFixtureHandshake())
        assertEquals(
            "ca6385f8bbf64a223fdd59587bfb67e2373891ce9e6d85ab41df8b7a20a168e3",
            Hex.toHexString(sha256(transcript))
        )
    }

    @Test
    fun `the direct variant writes the relay host id empty in both context blocks`() {
        val direct = e2EEFixtureHandshake(
            context = fixtureRelayContextWire.copy(transport = "direct", relayHostId = null)
        )
        // The relay host id is 16 bytes per context block, and "direct" is one byte longer than
        // "relay": 1347 - 2 * 16 + 2. The field is written empty, not dropped (encodeMobileE2EEV2Transcript),
        // and the hash from Orca's encoder pins the bytes the length alone could not.
        val transcript = encodeTranscript(direct)
        assertEquals(1347 - 2 * 16 + 2, transcript.size)
        assertEquals(
            "b0cf65b2713fc68c10ba23264a16ad56a5bf38df976f9a2920eec3acd7477f86",
            Hex.toHexString(sha256(transcript))
        )
    }
}
