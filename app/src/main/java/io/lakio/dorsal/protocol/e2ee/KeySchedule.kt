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

