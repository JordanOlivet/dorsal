package io.lakio.dorsal.protocol.e2ee

import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.GCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter

// The frame sealing and opening of the E2EE v2 wire, ported from mobile-e2ee-v2-framing.ts at
// b57af16 (docs/PROTOCOL.md section 3.3). Every frame after the ready is sealed: a 42-byte header
// — session id, direction, payload kind, counter — under a nonce or an IV derived from the
// session, never random, with a counter running from 0 per direction. The layouts are pinned by
// Orca's nonce vector and the tweetnacl and node crypto vectors in the tests.

enum class E2EEDirection { MOBILE_TO_DESKTOP, DESKTOP_TO_MOBILE }

enum class E2EEPayloadKind { TEXT, BINARY }

enum class E2EECipher { XSALSA20_POLY1305, AES_256_GCM }

private const val FRAME_NONCE_LENGTH = 24
private const val AES_GCM_IV_LENGTH = 12
private const val AES_GCM_TAG_LENGTH = 16
private const val SESSION_ID_LENGTH = 32
private const val FRAME_VERSION = 2
private const val SECRETBOX_OVERHEAD = 16

// The counter is a 64-bit value: Orca carries it as a bigint up to 2^64-1, Kotlin's Long stops at
// 2^63-1, a frame count no connection reaches.
const val FRAME_HEADER_LENGTH = SESSION_ID_LENGTH + 1 + 1 + 8

fun sealFrame(
    payload: ByteArray,
    key: ByteArray,
    sessionId: ByteArray,
    direction: E2EEDirection,
    payloadKind: E2EEPayloadKind,
    counter: Long,
    cipher: E2EECipher
): ByteArray {
    validateFrameInputs(key, sessionId, counter)
    val header = encodeHeader(sessionId, direction, payloadKind, counter)
    return when (cipher) {
        E2EECipher.XSALSA20_POLY1305 -> {
            val nonce = encodeNonce(sessionId, direction, payloadKind, counter)
            nonce + xsalsa20SecretboxSeal(header + payload, nonce, key)
        }
        E2EECipher.AES_256_GCM -> {
            val iv = encodeAesGcmIv(sessionId, direction, payloadKind, counter)
            iv + aes256GcmSeal(payload, iv, key, header)
        }
    }
}

// Null when the frame does not authenticate, when its nonce or IV differs from the derived one, or
// when its header does not match the expected direction, kind and counter.
fun openFrame(
    frame: ByteArray,
    key: ByteArray,
    sessionId: ByteArray,
    direction: E2EEDirection,
    payloadKind: E2EEPayloadKind,
    expectedCounter: Long,
    cipher: E2EECipher
): ByteArray? {
    validateFrameInputs(key, sessionId, expectedCounter)
    val header = encodeHeader(sessionId, direction, payloadKind, expectedCounter)
    return when (cipher) {
        E2EECipher.XSALSA20_POLY1305 -> {
            if (frame.size < FRAME_NONCE_LENGTH + SECRETBOX_OVERHEAD + FRAME_HEADER_LENGTH) return null
            val nonce = encodeNonce(sessionId, direction, payloadKind, expectedCounter)
            if (!constantTimeEquals(frame.copyOfRange(0, FRAME_NONCE_LENGTH), nonce)) return null
            val plaintext =
                xsalsa20SecretboxOpen(frame.copyOfRange(FRAME_NONCE_LENGTH, frame.size), nonce, key)
                    ?: return null
            if (!constantTimeEquals(plaintext.copyOfRange(0, FRAME_HEADER_LENGTH), header)) return null
            plaintext.copyOfRange(FRAME_HEADER_LENGTH, plaintext.size)
        }
        E2EECipher.AES_256_GCM -> {
            if (frame.size < AES_GCM_IV_LENGTH + AES_GCM_TAG_LENGTH) return null
            val iv = encodeAesGcmIv(sessionId, direction, payloadKind, expectedCounter)
            if (!constantTimeEquals(frame.copyOfRange(0, AES_GCM_IV_LENGTH), iv)) return null
            aes256GcmOpen(frame.copyOfRange(AES_GCM_IV_LENGTH, frame.size), iv, key, header)
        }
    }
}

// The AES-256-GCM seal in Orca's layout: the 16-byte tag then the ciphertext, the header as the
// associated data. Java's Cipher produces the tag after the ciphertext; BouncyCastle's GCM writes
// it from doFinal, so the order follows Orca's, not the JCA's.
internal fun aes256GcmSeal(plaintext: ByteArray, iv: ByteArray, key: ByteArray, aad: ByteArray): ByteArray {
    // BouncyCastle 1.78 deprecated the AESEngine and GCMBlockCipher constructors; the static
    // factories are the supported path.
    val cipher = GCMBlockCipher.newInstance(AESEngine.newInstance())
    cipher.init(true, AEADParameters(KeyParameter(key), AES_GCM_TAG_LENGTH * 8, iv, aad))
    // The engine buffers the partial block: doFinal writes the ciphertext tail then the MAC, so
    // the output carries both.
    val out = ByteArray(plaintext.size + AES_GCM_TAG_LENGTH)
    var written = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
    cipher.doFinal(out, written)
    val tag = out.copyOfRange(plaintext.size, plaintext.size + AES_GCM_TAG_LENGTH)
    val ciphertext = out.copyOfRange(0, plaintext.size)
    return tag + ciphertext
}

// Null when the tag does not verify. The input is the tag then the ciphertext, as the seal
// returns it and as Orca's frame carries it after the IV; the JCA wants the ciphertext then the
// tag, and throws AEADBadTagException on a mismatch. The open runs on the JCA because its GCM
// contract is the platform's and unambiguous, while the seal stays on BouncyCastle — the JCA
// exposes no tag.
internal fun aes256GcmOpen(taggedCiphertext: ByteArray, iv: ByteArray, key: ByteArray, aad: ByteArray): ByteArray? {
    if (taggedCiphertext.size < AES_GCM_TAG_LENGTH) return null
    val tag = taggedCiphertext.copyOfRange(0, AES_GCM_TAG_LENGTH)
    val ciphertext = taggedCiphertext.copyOfRange(AES_GCM_TAG_LENGTH, taggedCiphertext.size)
    return try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(AES_GCM_TAG_LENGTH * 8, iv))
        cipher.updateAAD(aad)
        cipher.doFinal(ciphertext + tag)
    } catch (exception: AEADBadTagException) {
        null
    }
}

private fun encodeHeader(
    sessionId: ByteArray,
    direction: E2EEDirection,
    payloadKind: E2EEPayloadKind,
    counter: Long
): ByteArray {
    val header = ByteArray(FRAME_HEADER_LENGTH)
    sessionId.copyInto(header, 0, 0, SESSION_ID_LENGTH)
    header[SESSION_ID_LENGTH] = directionValue(direction).toByte()
    header[SESSION_ID_LENGTH + 1] = payloadKindValue(payloadKind).toByte()
    writeUint64(header, SESSION_ID_LENGTH + 2, counter)
    return header
}

// The XSalsa20 nonce: session id bytes 0..12, the frame version, the direction, the payload kind,
// a zero byte, then the counter — unique per socket without another random draw.
private fun encodeNonce(
    sessionId: ByteArray,
    direction: E2EEDirection,
    payloadKind: E2EEPayloadKind,
    counter: Long
): ByteArray {
    val nonce = ByteArray(FRAME_NONCE_LENGTH)
    sessionId.copyInto(nonce, 0, 0, 12)
    nonce[12] = FRAME_VERSION.toByte()
    nonce[13] = directionValue(direction).toByte()
    nonce[14] = payloadKindValue(payloadKind).toByte()
    nonce[15] = 0
    writeUint64(nonce, 16, counter)
    return nonce
}

// The AES-GCM IV: session id bytes 0 and 1, the frame version, the direction and kind packed into
// one byte, then the counter — every 96-bit IV strictly unique per direction and kind.
private fun encodeAesGcmIv(
    sessionId: ByteArray,
    direction: E2EEDirection,
    payloadKind: E2EEPayloadKind,
    counter: Long
): ByteArray {
    val iv = ByteArray(AES_GCM_IV_LENGTH)
    iv[0] = sessionId[0]
    iv[1] = sessionId[1]
    iv[2] = FRAME_VERSION.toByte()
    iv[3] = ((directionValue(direction) shl 1) or payloadKindValue(payloadKind)).toByte()
    writeUint64(iv, 4, counter)
    return iv
}

private fun directionValue(direction: E2EEDirection): Int =
    if (direction == E2EEDirection.MOBILE_TO_DESKTOP) 0 else 1

private fun payloadKindValue(kind: E2EEPayloadKind): Int = if (kind == E2EEPayloadKind.TEXT) 0 else 1

// The counter is big-endian here as in Orca's writeUint64 (mobile-e2ee-v2-framing.ts): the least
// significant byte lands at the highest offset. Counter 0 writes the same bytes under either
// endianness, so a live host only rejects the mistake from the second frame on.
private fun writeUint64(target: ByteArray, offset: Int, value: Long) {
    for (index in 0..7) {
        target[offset + 7 - index] = (value ushr (8 * index)).toByte()
    }
}

private fun validateFrameInputs(key: ByteArray, sessionId: ByteArray, counter: Long) {
    require(key.size == 32) { "key: expected 32 bytes, got ${key.size}" }
    require(sessionId.size == SESSION_ID_LENGTH) { "session id: expected 32 bytes, got ${sessionId.size}" }
    require(counter >= 0) { "counter must not be negative: $counter" }
}
