package io.lakio.dorsal.protocol.e2ee

import java.security.SecureRandom
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters

// The Ed25519 device key Dorsal registers with its host (docs/PROTOCOL.md section 2, R-2.4). The
// secret is the 32-byte seed `deviceProof` signs with — what the vault seals and what
// `authWithDeviceKey` reads back — and the public key is what the host stores on the fork its
// registration names. The pair never travels together: the host verifies the proof against the
// public key it holds, and a connection presents that proof's signature, never the secret.

private const val ED25519_SEED_BYTES = 32

/** An Ed25519 pair: the public key the host stores, the seed the client signs with. */
data class DeviceKeyPair(val publicKey: ByteArray, val secretKey: ByteArray)

fun generateDeviceKeyPair(): DeviceKeyPair {
    val seed = ByteArray(ED25519_SEED_BYTES).also { SecureRandom().nextBytes(it) }
    val publicKey = Ed25519PrivateKeyParameters(seed).generatePublicKey().encoded
    return DeviceKeyPair(publicKey, seed)
}
