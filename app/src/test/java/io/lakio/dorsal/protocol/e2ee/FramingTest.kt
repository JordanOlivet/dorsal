package io.lakio.dorsal.protocol.e2ee

import org.bouncycastle.util.encoders.Hex
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class FramingTest {

    private val payload = "e2ee-auth".toByteArray(Charsets.UTF_8)
    private val key = ByteArray(32) { 7 }
    private val sessionId = ByteArray(32) { 8 }

    // Orca's fixed nonce layout (mobile-e2ee-v2-framing.test.ts): session id bytes 0..12, the
    // frame version, the direction, the payload kind, a zero byte, then the counter.
    @Test
    fun `the xsalsa20 nonce follows the fixed layout`() {
        val frame = sealFrame(
            payload, key, sessionId,
            E2EEDirection.MOBILE_TO_DESKTOP, E2EEPayloadKind.TEXT, 0, E2EECipher.XSALSA20_POLY1305
        )
        assertEquals(
            "080808080808080808080808020000000000000000000000",
            Hex.toHexString(frame.copyOfRange(0, 24))
        )
    }

    private data class SecretboxVector(
        val keyHex: String,
        val nonceHex: String,
        val messageHex: String,
        val boxHex: String
    )

    // tweetnacl's secretbox vectors, generated 2026-12-19 (the library Orca seals with).
    @Test
    fun `the secretbox matches the tweetnacl vectors`() {
        val vectors = listOf(
            SecretboxVector(
                "000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f",
                "000102030405060708090a0b0c0d0e0f1011121314151617",
                "653232652d61757468",
                "8a0251aec3bc01e8cb1575cf6876cc263bcd0a2aeaabd764d3"
            ),
            SecretboxVector(
                "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff",
                "ffffffffffffffffffffffffffffffffffffffffffffffff",
                "",
                "5b4ea42da447bfb8280fb01a1c3a179f"
            ),
            SecretboxVector(
                "4242424242424242424242424242424242424242424242424242424242424242",
                "2122232425262728292a2b2c2d2e2f303132333435363738",
                "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff00112233",
                "72bfa89f03451d91b390c8a5ab3bf98fc44eeaebb9c467e0c559309db9f766c95b956cd3a9444ebbf7479198b931f1430640ea1c"
            )
        )
        vectors.forEach { vector ->
            val box = xsalsa20SecretboxSeal(
                Hex.decode(vector.messageHex),
                Hex.decode(vector.nonceHex),
                Hex.decode(vector.keyHex)
            )
            assertArrayEquals(Hex.decode(vector.boxHex), box, "secretbox of ${vector.messageHex}")
        }
    }

    @Test
    fun `the secretbox opens its own seal and rejects a tampered box`() {
        val nonce = ByteArray(24) { it.toByte() }
        val box = xsalsa20SecretboxSeal(payload, nonce, key)
        assertArrayEquals(payload, xsalsa20SecretboxOpen(box, nonce, key))
        val tampered = box.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0x01).toByte()
        assertNull(xsalsa20SecretboxOpen(tampered, nonce, key))
    }

    private data class GcmVector(
        val keyHex: String,
        val ivHex: String,
        val aadHex: String,
        val plaintextHex: String,
        val tagAndCiphertextHex: String
    )

    // node crypto's AES-256-GCM vectors in Orca's frame layout (the desktop primitives seal with):
    // the frame is the IV then the tag then the ciphertext; the seal here returns tag then
    // ciphertext, so the vectors drop their first 12 bytes.
    @Test
    fun `the AES-GCM seal matches the node vectors`() {
        val vectors = listOf(
            GcmVector(
                "808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f",
                "505152535455565758595a5b",
                "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1d1e1f20212223242526",
                "616263",
                "82d617c1dc63ab17dc2e834491aa3a0fd3e7f5"
            ),
            GcmVector(
                "0000000000000000000000000000000000000000000000000000000000000000",
                "000000000000000000000000",
                "",
                "",
                "530f8afbc74536b9a963b4f1c4cb738b"
            ),
            GcmVector(
                "22232425262728292a2b2c2d2e2f303132333435363738393a3b3c3d3e3f2021",
                "606162636465666768696a6b",
                "feedface00",
                "0102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f20",
                "4584bf5bd91fb5d14fa291174c3f05011d0fc7a799211393aea3f9b4f32c44a1b6a9c5dbb7e48367f2851ee76fc95f2f"
            )
        )
        vectors.forEach { vector ->
            val sealed = aes256GcmSeal(
                Hex.decode(vector.plaintextHex),
                Hex.decode(vector.ivHex),
                Hex.decode(vector.keyHex),
                Hex.decode(vector.aadHex)
            )
            assertArrayEquals(
                Hex.decode(vector.tagAndCiphertextHex),
                sealed,
                "GCM seal of ${vector.plaintextHex}"
            )
            assertArrayEquals(
                Hex.decode(vector.plaintextHex),
                aes256GcmOpen(sealed, Hex.decode(vector.ivHex), Hex.decode(vector.keyHex), Hex.decode(vector.aadHex))
            )
        }
    }

    @Test
    fun `frames round-trip over both ciphers`() {
        val cases = listOf(
            Triple(E2EEDirection.MOBILE_TO_DESKTOP, E2EEPayloadKind.TEXT, 0L),
            Triple(E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.BINARY, 7L)
        )
        for (cipher in E2EECipher.entries) {
            for ((direction, kind, counter) in cases) {
                val frame = sealFrame(payload, key, sessionId, direction, kind, counter, cipher)
                assertArrayEquals(
                    payload,
                    openFrame(frame, key, sessionId, direction, kind, counter, cipher),
                    "$cipher $direction $counter"
                )
            }
        }
    }

    // The rejections of Orca's framing test: replay, gap, reflection, kind confusion, cross-session
    // and tampering all fail to open.
    @Test
    fun `frames reject replay, gap, reflection, kind confusion, cross-session and tampering`() {
        for (cipher in E2EECipher.entries) {
            val frame = sealFrame(
                payload, key, sessionId,
                E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.BINARY, 7, cipher
            )
            val crossSession = ByteArray(32) { 9 }
            assertNull(openFrame(frame, key, sessionId, E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.BINARY, 6, cipher), "$cipher replay")
            assertNull(openFrame(frame, key, sessionId, E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.BINARY, 8, cipher), "$cipher gap")
            assertNull(openFrame(frame, key, sessionId, E2EEDirection.MOBILE_TO_DESKTOP, E2EEPayloadKind.BINARY, 7, cipher), "$cipher reflection")
            assertNull(openFrame(frame, key, sessionId, E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.TEXT, 7, cipher), "$cipher kind confusion")
            assertNull(openFrame(frame, key, crossSession, E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.BINARY, 7, cipher), "$cipher cross-session")
            for (index in listOf(0, 12, frame.size - 1)) {
                val tampered = frame.copyOf()
                tampered[index] = (tampered[index].toInt() xor 0x01).toByte()
                assertNull(
                    openFrame(tampered, key, sessionId, E2EEDirection.DESKTOP_TO_MOBILE, E2EEPayloadKind.BINARY, 7, cipher),
                    "$cipher tamper at $index"
                )
            }
        }
    }

    @Test
    fun `a negative counter is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            sealFrame(
                payload, key, sessionId,
                E2EEDirection.MOBILE_TO_DESKTOP, E2EEPayloadKind.TEXT, -1, E2EECipher.XSALSA20_POLY1305
            )
        }
    }
}
