package io.lakio.dorsal

import android.util.Log
import io.lakio.dorsal.data.AndroidCredentialVault
import io.lakio.dorsal.data.CredentialVault
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.data.InstanceStore
import io.lakio.dorsal.data.Pairing
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.data.SnapshotCache
import io.lakio.dorsal.data.demo.DemoOrcaClient
import io.lakio.dorsal.data.remote.RemoteOrcaClient
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.domain.OrcaClient
import java.io.File
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

/**
 * The manual injection container (ADR-004): one instance per process, built by [DorsalApplication].
 * It holds the client's scope — whose handler keeps one failed coroutine from taking the app down
 * (R-1.3's review) — the settings, the instance store, the credential vault and the client the
 * repository folds.
 *
 * The source switch lives here (E.9): the settings name the source — the demo, or a saved instance
 * — and the repository folds the client the name picks. A remote client is built once per instance
 * and endpoint; when the source moves away, the repository stops folding it and its connection
 * ends with the snapshot collection.
 */
class AppContainer(
    private val filesDir: File,
    vault: CredentialVault? = null,
) {

    val scope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error ->
            Log.e(TAG, "a background coroutine failed", error)
        },
    )

    val settings: SettingsStore = SettingsStore(File(filesDir, SETTINGS_FILE), scope)

    val instances: InstanceStore = InstanceStore(File(filesDir, INSTANCES_FILE), scope)

    /** The credential vault: public so the settings can clear an instance's secrets with it. */
    val credentials: CredentialVault = vault ?: AndroidCredentialVault(File(filesDir, VAULT_FILE), scope)

    /** The pairing of a scanned or pasted link (E.10), shared by the welcome and the settings. */
    val pairing: Pairing = Pairing(credentials, instances, settings)

    private val demo: OrcaClient = DemoOrcaClient(scope)

    // The remote clients, by instance and endpoint: a re-pairing that moves the endpoint builds a
    // new one, the old client's connection ending when the repository stops folding it.
    private val remoteClients = mutableMapOf<String, RemoteOrcaClient>()

    /** The client the repository folds: the demo, or the paired instance the settings name. */
    val orcaClient: StateFlow<OrcaClient> = combine(settings.settings, instances.instances) { appSettings, saved ->
        val sourceId = appSettings.activeSource
        if (sourceId == null) {
            demo
        } else {
            saved.singleOrNull { it.id == sourceId }?.let { remoteFor(it) } ?: run {
                Log.w(TAG, "the settings name the instance $sourceId, which is gone; the demo stands")
                demo
            }
        }
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, demo)

    val fleet: FleetRepository = FleetRepository(orcaClient, scope)

    private fun remoteFor(instance: Instance): RemoteOrcaClient {
        val key = "${instance.id}@${instance.endpoint}"
        return remoteClients.getOrPut(key) {
            RemoteOrcaClient(
                instance,
                credentials,
                scope,
                SnapshotCache(cacheFileFor(instance.id), scope),
                // The fork's device id stands on the instance, so the next connection signs in with
                // the key and not with the token row (R-2.4). The cache keys on the id and the
                // endpoint, both untouched by it, so the same client stands and no connection drops.
                onDeviceKeyRegistered = { deviceId -> applyDeviceKey(instance.id, deviceId) },
            )
        }
    }

    /**
     * The device id a registration named, read fresh off the stored instance: the client was built
     * with a copy of it, and a rename or a removal that landed while the connection lived must not
     * be overwritten by that copy — nor must a removed instance come back with a key and no token.
     */
    internal fun applyDeviceKey(instanceId: String, deviceId: String) {
        val current = instances.instances.value.singleOrNull { it.id == instanceId }
        if (current == null) {
            Log.w(TAG, "a registration named the device $deviceId for $instanceId, which is gone; nothing stands for it")
            return
        }
        instances.upsert(current.copy(deviceId = deviceId))
    }

    // An instance named by its endpoint carries slashes and colons: the cache file keeps only the
    // safe characters, so the path always stands under the private files. Two ids differing only
    // in the sanitized characters would share one cache — endpoints and device ids do not.
    internal fun cacheFileFor(instanceId: String): File =
        File(filesDir, "snapshot-" + instanceId.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".json")

    private companion object {
        const val TAG = "AppContainer"
        const val SETTINGS_FILE = "settings.json"
        const val INSTANCES_FILE = "instances.json"
        const val VAULT_FILE = "vault.bin"
    }
}
