package io.lakio.dorsal.ui.settings

import io.lakio.dorsal.data.FakeCredentialVault
import io.lakio.dorsal.data.InstanceStore
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.data.ThemeModeSetting
import io.lakio.dorsal.domain.Instance
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The settings' view model (E.9, E.10): the theme, the source switch and the instances. Robolectric
// because the stores log through android.util.Log; the main dispatcher is the test's, so the view
// model's scope runs inline.
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SettingsViewModelTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var job: Job? = null

    // The stores read the rule's folder: lazy, so they build once the test runs and the folder exists.
    private val settings by lazy { SettingsStore(File(folder.root, "settings.json"), scope) }
    private val instances by lazy { InstanceStore(File(folder.root, "instances.json"), scope) }
    private val vault = FakeCredentialVault()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        job?.cancel()
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `the theme mode is written and read back`() {
        val vm = subscribe()

        vm.setThemeMode(ThemeModeSetting.DARK)

        assertEquals(ThemeModeSetting.DARK, vm.state.value.settings.themeMode)
        assertEquals(ThemeModeSetting.DARK, settings.settings.value.themeMode)
    }

    @Test
    fun `the source switches to an instance and back to the demo`() {
        val vm = subscribe()

        vm.setSource("dev-1")
        assertEquals("dev-1", vm.state.value.settings.activeSource)

        vm.setSource(null)
        assertNull(vm.state.value.settings.activeSource)
    }

    @Test
    fun `removing the active instance switches the source back to the demo`() {
        val vm = subscribe()
        instances.upsert(instance("dev-1"))
        settings.update { it.copy(activeSource = "dev-1") }

        vm.removeInstance("dev-1")

        assertNull(vm.state.value.settings.activeSource)
        assertEquals(emptyList<String>(), vm.state.value.instances.map { it.id })
    }

    @Test
    fun `removing an idle instance leaves the source alone`() {
        val vm = subscribe()
        instances.upsert(instance("dev-1"))
        settings.update { it.copy(activeSource = "dev-2") }

        vm.removeInstance("dev-1")

        assertEquals("dev-2", vm.state.value.settings.activeSource)
    }

    @Test
    fun `renaming an instance keeps its other fields`() {
        val vm = subscribe()
        instances.upsert(instance("dev-1"))

        vm.renameInstance("dev-1", "Home Orca")

        val renamed = vm.state.value.instances.single()
        assertEquals("Home Orca", renamed.name)
        assertEquals("ws://100.64.0.5:6768", renamed.endpoint)
    }

    @Test
    fun `removing an instance clears its credential`() {
        val vm = subscribe()
        vault.putToken("dev-1", "tok")
        instances.upsert(instance("dev-1"))

        vm.removeInstance("dev-1")

        assertNull(vault.token("dev-1"))
    }

    /** The view model with a collector keeping its state folded. */
    private fun subscribe(): SettingsViewModel {
        val vm = SettingsViewModel(vault, settings, instances)
        job = scope.launch { vm.state.collect { } }
        return vm
    }

    private fun instance(id: String) = Instance(
        id = id,
        name = "Orca at 100.64.0.5",
        endpoint = "ws://100.64.0.5:6768",
        hostKey = "key",
        deviceId = null,
        lastSeen = null,
    )
}
