package io.lakio.dorsal.data

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The vault's wall against the Keystore (the R-1.5 deep review): a vault that cannot reach the
// Keystore answers no credential, never an exception — the connection loop would retry it forever.
// The JVM has no AndroidKeyStore, so every read here stands on that wall. Robolectric because the
// vault logs through android.util.Log.
@RunWith(RobolectricTestRunner::class)
class AndroidCredentialVaultTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `a vault whose keystore is unreadable answers null, never throws`() {
        val file = File(temp.root, "vault.json")
        // A sealed entry the JVM's vault can never open: the Keystore stands unreachable here.
        file.writeText("""{"dev-1":{"tokenB64":"bm90LWEtcmVhbC1zZWFsZWQ="}}""")
        val vault = AndroidCredentialVault(file, scope)
        assertNull(vault.token("dev-1"))
    }

    @Test
    fun `a vault that cannot seal answers false and saves nothing`() {
        val vault = AndroidCredentialVault(File(temp.root, "vault.json"), scope)
        assertFalse(vault.putToken("dev-1", "tok"))
        assertNull(vault.token("dev-1"))
    }
}
