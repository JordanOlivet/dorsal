package io.lakio.dorsal.data

import java.io.File
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The pairing flow (E.10): the saved instance, the sealed token and the switched source, or the
// reason a link could not be paired. Robolectric because the stores log through android.util.Log.

@RunWith(RobolectricTestRunner::class)
class PairingTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val vault = FakeCredentialVault()

    // The stores read the rule's folder: lazy, so they build once the test runs and the folder exists.
    private val instances by lazy { InstanceStore(File(temp.root, "instances.json"), scope) }
    private val settings by lazy { SettingsStore(File(temp.root, "settings.json"), scope) }
    private val pairing by lazy { Pairing(vault, instances, settings) }

    private val hostKeyB64 = Base64.getEncoder().encodeToString(ByteArray(32) { it.toByte() })

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `a valid link saves the instance, seals the token and switches the source`() {
        val outcome = pairing.pair(
            link("""{"v":2,"endpoint":"ws://100.64.0.5:6768","deviceToken":"tok","publicKeyB64":"$hostKeyB64","pairedDeviceId":"dev-1"}""")
        )
        val paired = outcome as PairOutcome.Paired
        assertEquals("dev-1", paired.instance.id)
        assertEquals("Orca at 100.64.0.5", paired.instance.name)
        assertEquals("ws://100.64.0.5:6768", paired.instance.endpoint)
        assertEquals(hostKeyB64, paired.instance.hostKey)
        assertEquals("dev-1", paired.instance.deviceId)
        assertEquals("tok", vault.token("dev-1"))
        assertEquals(listOf("dev-1"), instances.instances.value.map { it.id })
        assertEquals("dev-1", settings.settings.value.activeSource)
        assertTrue("pairing is a way past the welcome", settings.settings.value.demoAccepted)
    }

    @Test
    fun `an offer without a paired device id names the instance by its endpoint`() {
        val outcome = pairing.pair(
            link("""{"v":2,"endpoint":"wss://orca.lan:6768","deviceToken":"tok","publicKeyB64":"$hostKeyB64"}""")
        ) as PairOutcome.Paired
        assertEquals("wss://orca.lan:6768", outcome.instance.id)
        assertNull(outcome.instance.deviceId)
        assertEquals("tok", vault.token("wss://orca.lan:6768"))
    }

    @Test
    fun `a link that will not parse leaves everything untouched`() {
        val outcome = pairing.pair("orca://pair?code=@@not-base64@@")
        assertTrue(outcome is PairOutcome.NotPaired)
        assertEquals(emptyList<String>(), instances.instances.value.map { it.id })
        assertNull(settings.settings.value.activeSource)
        assertNull(vault.token("dev-1"))
    }

    @Test
    fun `a preview names the instance and saves nothing`() {
        val preview = pairing.preview(
            link("""{"v":2,"endpoint":"ws://100.64.0.5:6768","deviceToken":"tok","publicKeyB64":"$hostKeyB64","pairedDeviceId":"dev-1"}""")
        )
        assertEquals("Orca at 100.64.0.5", preview?.name)
        assertEquals("ws://100.64.0.5:6768", preview?.endpoint)
        assertEquals(emptyList<String>(), instances.instances.value.map { it.id })
        assertNull(settings.settings.value.activeSource)
        assertNull(vault.token("dev-1"))
    }

    @Test
    fun `a vault that cannot seal leaves the pairing unpaired`() {
        vault.sealFails = true
        val outcome = pairing.pair(
            link("""{"v":2,"endpoint":"ws://100.64.0.5:6768","deviceToken":"tok","publicKeyB64":"$hostKeyB64","pairedDeviceId":"dev-1"}""")
        )
        assertTrue(outcome is PairOutcome.NotPaired)
        assertEquals(emptyList<String>(), instances.instances.value.map { it.id })
        assertNull(settings.settings.value.activeSource)
    }

    private fun link(json: String): String =
        "orca://pair?code=${Base64.getUrlEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))}"
}
