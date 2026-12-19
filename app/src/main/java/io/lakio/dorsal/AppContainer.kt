package io.lakio.dorsal

import android.content.Context
import android.util.Log
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.data.demo.DemoOrcaClient
import io.lakio.dorsal.domain.OrcaClient
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * The manual injection container (ADR-004): one instance per process, built by [DorsalApplication].
 * It holds the client's scope — whose handler keeps one failed coroutine from taking the app down
 * (R-1.3's review) — the settings, the demo client and the repository the view models read.
 *
 * The source switch lives here too: the settings name the source, and the paired one arrives with
 * R-1.5, so until then the demo is the only client the container can build.
 */
class AppContainer(context: Context) {

    val scope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error ->
            Log.e(TAG, "a background coroutine failed", error)
        },
    )

    val settings: SettingsStore = SettingsStore(File(context.filesDir, SETTINGS_FILE), scope)

    val orcaClient: OrcaClient = DemoOrcaClient(scope)

    val fleet: FleetRepository = FleetRepository(orcaClient, scope)

    private companion object {
        const val TAG = "AppContainer"
        const val SETTINGS_FILE = "settings.json"
    }
}
