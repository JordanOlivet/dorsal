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

    private data class FrameVector(val cipher: E2EECipher, val counter: Long, val frameHex: String)

    // Frame-level vectors from Orca's own framing module (mobile-e2ee-v2-framing.ts at b57af163,
    // identical at v1.4.313) with Orca's node GCM primitives, generated 2026-12-19: the fixed
    // key and session id of this class, the payload "e2ee-auth", mobile-to-desktop text frames.
    // The counter is a uint64 big-endian in the IV, the nonce and the AAD header; at counter 0
    // every endianness writes zeros, so only these counters pin the layout. They cross byte
    // boundaries (1, 255, 256, 65535) to catch a half-swapped counter too.
    @Test
    fun `the frames match Orca's vectors at every counter`() {
        val vectors = listOf(
            FrameVector(E2EECipher.XSALSA20_POLY1305, 0,
                "0808080808080808080808080200000000000000000000005cad72a7586d2ad6ec3e02ef17fe0d0b" +
                    "b622f598ce340e5fa236bdf9710f0b18a10a48c820025881e8bffef2de58f5dfac36e4425a79acee615b" +
                    "435cbf057226ee264e"),
            FrameVector(E2EECipher.XSALSA20_POLY1305, 1,
                "08080808080808080808080802000000000000000000000109d6630af62063e18a4f3cfcf65474f0bc0f4b0794" +
                    "fd8289faec9a9a0b781c6ba817def256d927138ef75063837ab63915131c0f512ff54bc7f6472e5607936" +
                    "464a8e2"),
            FrameVector(E2EECipher.XSALSA20_POLY1305, 255,
                "0808080808080808080808080200000000000000000000ff7ff45f63d85d7fdbc5e392d19cba56cd2a8bc6b767" +
                    "efa9f2ab6e9cfb6988463d737c833eceefa769752d91187df069a0c4d017b9eb9724ef074bb26a9b52989" +
                    "4ed93ba"),
            FrameVector(E2EECipher.XSALSA20_POLY1305, 256,
                "0808080808080808080808080200000000000000000001003391e7462c390477a24e9afde571f86b67976419b1f" +
                    "0a0bbf9ad68b148c303656c6eb14c9ee9e29ff7b2b212b668561274ab912fefb03ff3d3d1f99c9e6008a03" +
                    "ecc52"),
            FrameVector(E2EECipher.XSALSA20_POLY1305, 65535,
                "08080808080808080808080802000000000000000000ffffe180484b86aad006cfad82f33343e8767eb99de6f5e" +
                    "5ca4110aeb229cbbb1838d4298dbf706995732ed1137d5abfc4294525c819239dcce503bbe3bd166cf57a" +
                    "33d18e"),
            FrameVector(E2EECipher.AES_256_GCM, 0,
                "080802000000000000000000f86799f46512f47af41aee0ba64d30797f0474a5192996ecf8"),
            FrameVector(E2EECipher.AES_256_GCM, 1,
                "08080200000000000000000174b74f650cdb1e0c99d5fb8d2d8bba757cd4ef4571bf63cbdb"),
            FrameVector(E2EECipher.AES_256_GCM, 255,
                "0808020000000000000000ffd59afae563522ceee6dfef47c3eb536f30f6da301b51ad67ed"),
            FrameVector(E2EECipher.AES_256_GCM, 256,
                "080802000000000000000100ade78c5a5622bc1f24fc895b5af03a05950fc8642c7c64fbe7"),
            FrameVector(E2EECipher.AES_256_GCM, 65535,
                "08080200000000000000ffffa99002cf823afeea9575917878ba4641db1b6b7fc26a710295")
        )
        for (vector in vectors) {
            val label = "${vector.cipher} counter ${vector.counter}"
            val sealed = sealFrame(
                payload, key, sessionId,
                E2EEDirection.MOBILE_TO_DESKTOP, E2EEPayloadKind.TEXT, vector.counter, vector.cipher
            )
            assertArrayEquals(Hex.decode(vector.frameHex), sealed, "seal $label")
            assertArrayEquals(
                payload,
                openFrame(
                    Hex.decode(vector.frameHex), key, sessionId,
                    E2EEDirection.MOBILE_TO_DESKTOP, E2EEPayloadKind.TEXT, vector.counter, vector.cipher
                ),
                "open $label"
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
