package io.lakio.dorsal

import android.util.Log
import io.lakio.dorsal.data.FakeCredentialVault
import io.lakio.dorsal.data.demo.DemoOrcaClient
import io.lakio.dorsal.data.remote.RemoteOrcaClient
import io.lakio.dorsal.domain.Instance
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

// The source switch (E.9): the container folds the client the settings name — the demo, or the
// saved instance — and falls back to the demo when the named instance is gone. Robolectric because
// the container logs through android.util.Log.

@RunWith(RobolectricTestRunner::class)
class AppContainerTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `the source switch swaps the client the container folds`() {
        val container = AppContainer(temp.root, FakeCredentialVault())
        try {
            runBlocking {
                withTimeout(TIMEOUT_MS) {
                    assertTrue("the demo should stand first", container.orcaClient.value is DemoOrcaClient)
                }
                container.instances.upsert(instance("inst-1"))
                container.settings.update { it.copy(activeSource = "inst-1") }
                withTimeout(TIMEOUT_MS) {
                    assertTrue("the named instance should build a remote client", container.orcaClient.first { it is RemoteOrcaClient } is RemoteOrcaClient)
                }
                container.settings.update { it.copy(activeSource = null) }
                withTimeout(TIMEOUT_MS) {
                    assertTrue("the demo should stand again", container.orcaClient.first { it is DemoOrcaClient } is DemoOrcaClient)
                }
            }
        } finally {
            container.scope.cancel()
        }
    }

    @Test
    fun `the instance the settings name but that is gone falls back to the demo`() {
        val container = AppContainer(temp.root, FakeCredentialVault())
        try {
            runBlocking {
                container.instances.upsert(instance("inst-1"))
                container.settings.update { it.copy(activeSource = "inst-1") }
                withTimeout(TIMEOUT_MS) {
                    container.orcaClient.first { it is RemoteOrcaClient }
                }
                container.instances.remove("inst-1")
                withTimeout(TIMEOUT_MS) {
                    assertTrue("the gone instance should fall back to the demo", container.orcaClient.first { it is DemoOrcaClient } is DemoOrcaClient)
                }
            }
        } finally {
            container.scope.cancel()
        }
    }

    @Test
    fun `the cache file of an endpoint-named instance stays under the files dir`() {
        val container = AppContainer(temp.root, FakeCredentialVault())
        try {
            // An instance paired without a device id stands by its endpoint: slashes and colons
            // would carve the path into folders that do not exist.
            val file = container.cacheFileFor("ws://100.64.0.5:6768")
            assertEquals(temp.root, file.parentFile)
            assertEquals("snapshot-ws___100.64.0.5_6768.json", file.name)
        } finally {
            container.scope.cancel()
        }
    }

    // R-2.4: the device id a registration names lands on the stored instance, read fresh — a rename
    // that landed while the connection lived survives it, and a removed instance does not come back.
    @Test
    fun `the device key's id lands on the stored instance, not on the copy the client holds`() {
        val container = AppContainer(temp.root, FakeCredentialVault())
        try {
            container.instances.upsert(instance("inst-1"))
            container.instances.upsert(instance("inst-1").copy(name = "Renamed"))
            container.applyDeviceKey("inst-1", "fork-1")
            val stored = container.instances.instances.value.single { it.id == "inst-1" }
            assertEquals("a rename that landed during the connection survives", "Renamed", stored.name)
            assertEquals("fork-1", stored.deviceId)

            container.instances.remove("inst-1")
            container.applyDeviceKey("inst-1", "fork-2")
            assertTrue(
                "an instance removed during the connection must not come back with a key",
                container.instances.instances.value.none { it.id == "inst-1" }
            )
            assertTrue(
                "the registration that named a gone instance was not logged",
                ShadowLog.getLogs().any { it.type == Log.WARN && it.msg.contains("a registration named") }
            )
        } finally {
            container.scope.cancel()
        }
    }

    private fun instance(id: String) = Instance(id, "Desk", "ws://127.0.0.1:9/", "key", null, null)

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
