package io.lakio.dorsal.data.remote

import android.util.Log
import io.lakio.dorsal.data.CredentialVault
import io.lakio.dorsal.protocol.e2ee.DeviceKeyPair
import io.lakio.dorsal.protocol.e2ee.deviceProof
import io.lakio.dorsal.protocol.e2ee.generateDeviceKeyPair
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The migration of a paired instance from its pairing token to its own device key (R-2.4,
// docs/PROTOCOL.md section 2). Orca's client registers an Ed25519 key on the connection that signed
// in with the token and authenticates by it from the next on: the registration forks a key-only
// device row and answers its id, which becomes the instance's. The token stays in the vault as the
// recovery path — a host without the device-key capability keeps Dorsal on it, and a key the host
// rejects falls back to it (the user's word, D.1 and D.3).
//
// The proof binds to this connection's transcript hash (device-key-proof.ts), so the migration runs
// on a token connection only and never on a socket that signed in with a key: on one the host does
// not fork again, and answers bad_proof when the public key differs.

private const val TAG = "CredentialMigration"
private const val DEVICE_KEY_CAPABILITY = "pairing.device-key.v1"
private const val REGISTER_METHOD = "pairing.registerDeviceKey"

// The label the host shows in its device list beside the user's phone (the user's word, D.5); the
// host sanitizes it to 64 characters (device-key-proof.ts, sanitizeDeviceLabel).
internal const val DEVICE_KEY_LABEL = "Dorsal"

class CredentialMigration(
    private val vault: CredentialVault,
    private val instanceId: String,
    private val onDeviceKeyRegistered: (String) -> Unit,
) {
    /**
     * One registration attempt on a live token connection: the device id the host named, or null
     * when the migration did not stand and the instance keeps its pairing token. It never throws —
     * a refused registration is the token's business, not the connection's — except on a cancellation,
     * which ends the session.
     */
    suspend fun register(
        call: suspend (method: String, params: JsonObject) -> JsonObject,
        transcriptHash: ByteArray,
        hostCapabilities: List<String>,
    ): String? {
        if (vault.deviceKey(instanceId) != null) return null
        if (DEVICE_KEY_CAPABILITY !in hostCapabilities) {
            Log.i(TAG, "the host does not advertise $DEVICE_KEY_CAPABILITY; $instanceId keeps its pairing token")
            return null
        }
        val pair = generateDeviceKeyPair()
        val result = try {
            call(REGISTER_METHOD, registerParams(pair, transcriptHash))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            Log.w(TAG, "the host refused the device-key registration; $instanceId keeps its pairing token", error)
            return null
        }
        val deviceId = result.string("deviceId")?.takeIf { it.isNotEmpty() }
        if (deviceId == null) {
            Log.w(TAG, "the registration answered no device id; $instanceId keeps its pairing token: $result")
            return null
        }
        // The host holds the key now. Sealing it is what makes Dorsal the holder: a seal that fails
        // leaves a fork row the user can revoke in Orca, and the token stands until then.
        if (!vault.putDeviceKey(instanceId, pair.secretKey)) {
            Log.w(
                TAG,
                "the host registered a device key $instanceId could not seal; the token stands, and the " +
                    "next connection registers another"
            )
            return null
        }
        onDeviceKeyRegistered(deviceId)
        Log.i(TAG, "the device key is registered on $deviceId; $instanceId signs in with it from the next connection")
        return deviceId
    }

    // The registration params (device-key-registration-contract.ts): the public key the host stores,
    // the proof over this connection's transcript hash, and the label. No mutation envelope — these
    // are pairing methods, not session writes (docs/PROTOCOL.md section 4).
    private fun registerParams(pair: DeviceKeyPair, transcriptHash: ByteArray) =
        JsonObject(
            mapOf(
                "devicePublicKeyB64" to JsonPrimitive(Base64.getEncoder().encodeToString(pair.publicKey)),
                "deviceProofB64" to JsonPrimitive(
                    Base64.getEncoder().encodeToString(deviceProof(transcriptHash, pair.secretKey, "register"))
                ),
                "deviceLabel" to JsonPrimitive(DEVICE_KEY_LABEL),
            )
        )
}
