package io.lakio.dorsal.data

// The test-side credential vault: the Keystore is not on the JVM, so the tests drive the clients
// with a vault that keeps the secrets in memory (the platform boundary of docs/ARCHITECTURE.md).
class FakeCredentialVault : CredentialVault {

    private val tokens = mutableMapOf<String, String>()
    private val deviceKeys = mutableMapOf<String, ByteArray>()

    /** The tests turn it to watch a pairing or a device key whose vault refuses to seal. */
    var sealFails = false

    override fun putToken(instanceId: String, token: String): Boolean {
        if (sealFails) return false
        tokens[instanceId] = token
        return true
    }

    override fun token(instanceId: String): String? = tokens[instanceId]

    override fun putDeviceKey(instanceId: String, secret: ByteArray): Boolean {
        if (sealFails) return false
        deviceKeys[instanceId] = secret
        return true
    }

    override fun deviceKey(instanceId: String): ByteArray? = deviceKeys[instanceId]

    override fun removeDeviceKey(instanceId: String) {
        deviceKeys.remove(instanceId)
    }

    override fun remove(instanceId: String) {
        tokens.remove(instanceId)
        deviceKeys.remove(instanceId)
    }
}
