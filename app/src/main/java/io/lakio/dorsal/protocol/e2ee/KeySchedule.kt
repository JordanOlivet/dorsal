package io.lakio.dorsal.protocol.e2ee

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters

data class SessionKeys(
    val mobileToDesktopKey: ByteArray,
    val desktopToMobileKey: ByteArray,
    val sessionId: ByteArray,
    val transcriptHash: ByteArray
)

private val SALT_LABEL = "orca-mobile-e2ee/v2/salt\u0000".toByteArray(Charsets.UTF_8)
private val INFO_LABEL = "orca-mobile-e2ee/v2/session\u0000".toByteArray(Charsets.UTF_8)
private val ZERO_32 = ByteArray(32)
private val SALSA20_SIGMA = "expand 32-byte k".toByteArray(Charsets.UTF_8)
private const val SALSA20_ROUNDS = 20

// Ported from paired-e2ee-v2-key-schedule.ts at b57af16: HKDF-SHA256 over the shared secret,
// salted with the two nonces and bound to the transcript hash; the 96 bytes split into the
// mobile-to-desktop key, the desktop-to-mobile key and the session id. Pinned by the Orca vector.
fun deriveSessionKeys(
    sharedSecret: ByteArray,
    transcript: ByteArray,
    clientNonce: ByteArray,
    desktopNonce: ByteArray
): SessionKeys {
    require(sharedSecret.size == 32) { "shared secret: expected 32 bytes, got ${sharedSecret.size}" }
    require(clientNonce.size == 32) { "client nonce: expected 32 bytes, got ${clientNonce.size}" }
    require(desktopNonce.size == 32) { "desktop nonce: expected 32 bytes, got ${desktopNonce.size}" }

    val transcriptHash = sha256(transcript)
    val salt = sha256(SALT_LABEL + clientNonce + desktopNonce)
    val info = INFO_LABEL + transcriptHash
    val expanded = ByteArray(96)
    val hkdf = HKDFBytesGenerator(SHA256Digest())
    hkdf.init(HKDFParameters(sharedSecret, salt, info))
    hkdf.generateBytes(expanded, 0, 96)
    return SessionKeys(
        mobileToDesktopKey = expanded.copyOfRange(0, 32),
        desktopToMobileKey = expanded.copyOfRange(32, 64),
        sessionId = expanded.copyOfRange(64, 96),
        transcriptHash = transcriptHash
    )
}

// NaCl box.before as Orca calls it (node/e2ee-crypto.ts: tweetnacl's box.before(peerPublicKey,
// ourSecretKey)): X25519, then HSalsa20 of the result with a zero input (docs/PROTOCOL.md
// section 3.2). The test vectors come from tweetnacl, the library Orca uses.
fun boxBeforeSharedSecret(clientSecretKey: ByteArray, peerPublicKey: ByteArray): ByteArray {
    require(clientSecretKey.size == 32) { "client secret key: expected 32 bytes, got ${clientSecretKey.size}" }
    require(peerPublicKey.size == 32) { "peer public key: expected 32 bytes, got ${peerPublicKey.size}" }
    val agreement = X25519Agreement()
    agreement.init(X25519PrivateKeyParameters(clientSecretKey))
    val sharedSecret = ByteArray(32)
    agreement.calculateAgreement(X25519PublicKeyParameters(peerPublicKey), sharedSecret, 0)
    return hsalsa20(ZERO_32, sharedSecret)
}

internal fun sha256(data: ByteArray): ByteArray {
    val digest = SHA256Digest()
    digest.update(data, 0, data.size)
    val out = ByteArray(digest.digestSize)
    digest.doFinal(out, 0)
    return out
}

// The Salsa20 core in its HSalsa20 hash mode, ported from tweetnacl's core() (nacl.js). The state
// is [sigma0 | key 0..3 | sigma1 | input 0..3 | sigma2 | key 4..7 | sigma3], 20 rounds; then the
// original state is added back, the constant and input words are subtracted out, and words
// 0, 5, 10, 15, 6, 7, 8, 9 form the 32-byte output. BouncyCastle has no HSalsa20, hence the port.
internal fun hsalsa20(input: ByteArray, key: ByteArray): ByteArray {
    require(input.size == 32) { "input: expected 32 bytes, got ${input.size}" }
    require(key.size == 32) { "key: expected 32 bytes, got ${key.size}" }

    val words = IntArray(16)
    words[0] = load32(SALSA20_SIGMA, 0)
    for (i in 0..3) words[1 + i] = load32(key, 4 * i)
    words[5] = load32(SALSA20_SIGMA, 4)
    for (i in 0..3) words[6 + i] = load32(input, 4 * i)
    words[10] = load32(SALSA20_SIGMA, 8)
    for (i in 0..3) words[11 + i] = load32(key, 16 + 4 * i)
    words[15] = load32(SALSA20_SIGMA, 12)

    val original = words.copyOf()
    val round = IntArray(16)
    val t = IntArray(4)
    repeat(SALSA20_ROUNDS) {
        for (j in 0..3) {
            for (m in 0..3) t[m] = words[(5 * j + 4 * m) % 16]
            t[1] = t[1] xor Integer.rotateLeft(t[0] + t[3], 7)
            t[2] = t[2] xor Integer.rotateLeft(t[1] + t[0], 9)
            t[3] = t[3] xor Integer.rotateLeft(t[2] + t[1], 13)
            t[0] = t[0] xor Integer.rotateLeft(t[3] + t[2], 18)
            for (m in 0..3) round[4 * j + (j + m) % 4] = t[m]
        }
        round.copyInto(words)
    }

    for (i in 0..15) words[i] += original[i]
    for (i in 0..3) {
        words[5 * i] -= load32(SALSA20_SIGMA, 4 * i)
        words[6 + i] -= load32(input, 4 * i)
    }
    val out = ByteArray(32)
    for (i in 0..3) {
        store32(out, 4 * i, words[5 * i])
        store32(out, 16 + 4 * i, words[6 + i])
    }
    return out
}

private fun load32(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xff) or
        ((bytes[offset + 1].toInt() and 0xff) shl 8) or
        ((bytes[offset + 2].toInt() and 0xff) shl 16) or
        ((bytes[offset + 3].toInt() and 0xff) shl 24)

private fun store32(bytes: ByteArray, offset: Int, value: Int) {
    bytes[offset] = value.toByte()
    bytes[offset + 1] = (value ushr 8).toByte()
    bytes[offset + 2] = (value ushr 16).toByte()
    bytes[offset + 3] = (value ushr 24).toByte()
}
