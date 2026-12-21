package io.lakio.dorsal.ui.settings

import io.lakio.dorsal.FakeOrcaClient
import io.lakio.dorsal.data.FakeCredentialVault
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.data.InstanceStore
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.data.ThemeModeSetting
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.Instance
import io.lakio.dorsal.domain.Project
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
import org.junit.Assert.assertNotNull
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
    private val fake = FakeOrcaClient()
    private val fleet by lazy { FleetRepository(fake, scope) }
    private val backgroundChanges = mutableListOf<Boolean>()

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
    fun `editing the endpoint moves the instance trimmed and keeps its pinned key`() {
        val vm = subscribe()
        instances.upsert(instance("dev-1"))

        val reason = vm.updateEndpoint("dev-1", "  wss://100.64.0.9:6768 ")

        assertNull(reason)
        val edited = vm.state.value.instances.single()
        assertEquals("wss://100.64.0.9:6768", edited.endpoint)
        assertEquals("key", edited.hostKey)
        assertNull(edited.deviceId)
    }

    @Test
    fun `an endpoint that will not parse is refused and the store stands`() {
        val vm = subscribe()
        instances.upsert(instance("dev-1"))

        val reason = vm.updateEndpoint("dev-1", "http://100.64.0.9:6768")

        assertNotNull(reason)
        assertEquals("ws://100.64.0.5:6768", instances.instances.value.single().endpoint)
    }

    @Test
    fun `editing a gone instance is refused with its reason`() {
        val vm = subscribe()

        val reason = vm.updateEndpoint("nope", "ws://100.64.0.9:6768")

        assertNotNull(reason)
        assertEquals(emptyList<String>(), instances.instances.value.map { it.id })
    }

    @Test
    fun `removing an instance clears its credential`() {
        val vm = subscribe()
        vault.putToken("dev-1", "tok")
        instances.upsert(instance("dev-1"))

        vm.removeInstance("dev-1")

        assertNull(vault.token("dev-1"))
    }

    @Test
    fun `the background switch moves the setting and calls the control`() {
        val vm = subscribe()

        vm.setBackgroundConnection(true)

        assertEquals(true, vm.state.value.settings.backgroundConnection)
        assertEquals(listOf(true), backgroundChanges)
    }

    @Test
    fun `the project switch moves the project's notification setting`() {
        val vm = subscribe()

        vm.setProjectNotifications("p1", false)

        assertEquals(false, vm.state.value.settings.projectDefaults["p1"]?.notifications)
    }

    @Test
    fun `the state carries the fleet's projects for the notification switches`() {
        val vm = subscribe()

        fake.fleet.value = FleetSnapshot(
            projects = listOf(Project("p1", "northwind-api", "harborline/northwind-api", "main", "#2E7D32", null, false, false)),
            worktrees = emptyList(),
            agents = emptyList(),
        )

        assertEquals(listOf("p1"), vm.state.value.projects.map { it.id })
    }

    /** The view model with a collector keeping its state folded. */
    private fun subscribe(): SettingsViewModel {
        val vm = SettingsViewModel(vault, settings, instances, fleet) { backgroundChanges += it }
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
