package io.lakio.dorsal.data

import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.protocol.pairing.PairCode
import io.lakio.dorsal.protocol.pairing.parsePairingLink
import java.net.URI

/** What a pairing answers with: the instance it saved, or the reason the link could not be paired. */
sealed interface PairOutcome {
    data class Paired(val instance: Instance) : PairOutcome
    data class NotPaired(val reason: String) : PairOutcome
}

/**
 * The pairing of a scanned or pasted link (docs/PROTOCOL.md section 2, R-1.5 E.10): the offer is
 * parsed at its boundary, the instance stands saved, the token sealed under the vault's key, and
 * the source switched to it — pairing is a way past the welcome (docs/SPEC.md, screen 1). A link
 * that will not parse leaves everything untouched and answers why.
 *
 * The ticket exchange and the device-key registration Orca's app performs after the first
 * connection wait for a probe of their own (the journal notes it): the token pairs and connects
 * until then, and the vault's device-key path stands ready for it.
 */
class Pairing(
    private val vault: CredentialVault,
    private val instances: InstanceStore,
    private val settings: SettingsStore,
) {
    /** The instance [link] would pair, saved nowhere: what a confirmation shows. Null for no offer. */
    fun preview(link: String): Instance? = parsePairingLink(link)?.let { instanceOf(it) }

    fun pair(link: String): PairOutcome {
        val code = parsePairingLink(link) ?: return PairOutcome.NotPaired("the link is not an Orca pairing offer")
        val instance = instanceOf(code)
        // A token that will not seal leaves nothing behind: pairing on a vault that refused is a
        // paired instance that can never authenticate.
        if (!vault.putToken(instance.id, code.deviceToken)) {
            return PairOutcome.NotPaired("the vault refused to seal the token; the instance stands unpaired")
        }
        instances.upsert(instance)
        settings.update { it.copy(activeSource = instance.id, demoAccepted = true) }
        return PairOutcome.Paired(instance)
    }

    private fun instanceOf(code: PairCode) = Instance(
        id = code.pairedDeviceId ?: code.endpoint,
        name = nameOf(code.endpoint),
        endpoint = code.endpoint,
        hostKey = code.publicKeyB64,
        deviceId = code.pairedDeviceId,
        lastSeen = null,
    )

    // The instance's name reads the endpoint's host: "Orca at 100.64.0.5". The parser let no
    // endpoint through without one.
    private fun nameOf(endpoint: String): String = "Orca at ${URI(endpoint).host}"
}
