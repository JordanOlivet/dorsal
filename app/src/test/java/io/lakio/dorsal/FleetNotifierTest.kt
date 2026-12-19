package io.lakio.dorsal

import android.app.Notification
import android.app.NotificationManager
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.data.ProjectDefaults
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.OrcaClient
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.Worktree
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNotificationManager

/**
 * The notifier of docs/SPEC.md "Notifications" on the Robolectric JVM: the group per project, its
 * summary, the per-project switch, the disabled path and the re-anchor a source switch sets. The
 * changes themselves are [io.lakio.dorsal.domain.FleetEvents]' contract, tested there.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class FleetNotifierTest {

    private val app get() = RuntimeEnvironment.getApplication()
    private val shadow get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    private lateinit var settings: SettingsStore

    @Test
    fun `the first real snapshot anchors without posting`() = runTest {
        val client = FakeOrcaClient()
        start(client)

        client.fleet.value = snapshot(agent("a1", AgentState.DONE))
        runCurrent()

        assertTrue("the launch fired the fleet it loaded", shadow.allNotifications.isEmpty())
    }

    @Test
    fun `an agent reaching done posts its notification and the project summary`() = runTest {
        val client = FakeOrcaClient()
        start(client)
        client.fleet.value = snapshot(agent("a1", AgentState.RUNNING))
        runCurrent()

        client.fleet.value = snapshot(agent("a1", AgentState.DONE))
        runCurrent()

        val all = shadow.allNotifications
        assertEquals(2, all.size)
        val event = all.first { it.title() == "Agent a1" }
        val summary = all.first { it.title() == "northwind-api" }
        assertEquals("Finished · northwind-api", event.text())
        assertEquals("1 agent: 1 finished", summary.text())
        assertEquals("p1", event.group)
        assertEquals("p1", summary.group)
        val channel = shadow.notificationChannels.singleOrNull { it.id == "project-p1" }
        assertNotNull("the project has no channel", channel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel!!.importance)
    }

    @Test
    fun `the per-project switch off posts nothing`() = runTest {
        val client = FakeOrcaClient()
        start(client)
        settings.update { it.copy(projectDefaults = mapOf("p1" to ProjectDefaults(notifications = false))) }
        client.fleet.value = snapshot(agent("a1", AgentState.RUNNING))
        runCurrent()

        client.fleet.value = snapshot(agent("a1", AgentState.DONE))
        runCurrent()

        assertTrue("the switch off still posted", shadow.allNotifications.isEmpty())
    }

    @Test
    fun `notifications disabled posts nothing`() = runTest {
        val client = FakeOrcaClient()
        start(client)
        shadow.setNotificationsEnabled(false)
        client.fleet.value = snapshot(agent("a1", AgentState.RUNNING))
        runCurrent()

        client.fleet.value = snapshot(agent("a1", AgentState.DONE))
        runCurrent()

        assertTrue("the disabled notifier still posted", shadow.allNotifications.isEmpty())
    }

    @Test
    fun `a source switch re-anchors without posting the new fleet`() = runTest {
        // The switch swaps the client underneath the repository: the re-anchor follows the client
        // the snapshot carries, not the settings read at delivery (the review's race).
        val first = FakeOrcaClient()
        val second = FakeOrcaClient()
        val source = MutableStateFlow<OrcaClient>(first)
        settings = SettingsStore(File(app.cacheDir, "settings.json"), backgroundScope)
        FleetNotifier(app, FleetRepository(source, backgroundScope), settings, backgroundScope).start()
        runCurrent()

        first.fleet.value = snapshot(agent("a1", AgentState.RUNNING))
        runCurrent()

        source.value = second
        second.fleet.value = snapshot(agent("b1", AgentState.DONE), projectId = "p2", projectName = "atlas-web")
        runCurrent()
        assertTrue("the switch fired the new fleet as changes", shadow.allNotifications.isEmpty())

        // The new fleet's own transitions post from its anchor.
        second.fleet.value = snapshot(agent("b1", AgentState.ERROR), projectId = "p2", projectName = "atlas-web")
        runCurrent()
        assertEquals(2, shadow.allNotifications.size)
    }

    @Test
    fun `the stale cache anchors nothing and the first live fold does`() = runTest {
        val client = FakeOrcaClient()
        start(client)

        // The cache stands in at the launch, marked stale: it is not the live fleet.
        client.fleet.value = snapshot(agent("a1", AgentState.RUNNING), stale = true)
        runCurrent()
        // The first live fold anchors: nothing posts for the fleet it loaded, however old the cache was.
        client.fleet.value = snapshot(agent("a1", AgentState.DONE))
        runCurrent()
        assertTrue("the stale cache fired the live fold as changes", shadow.allNotifications.isEmpty())

        // The live fleet's own transitions post from its anchor.
        client.fleet.value = snapshot(agent("a1", AgentState.ERROR))
        runCurrent()
        assertEquals(2, shadow.allNotifications.size)
    }

    @Test
    fun `an agent moving from approval to reply notifies once`() = runTest {
        val client = FakeOrcaClient()
        start(client)
        client.fleet.value = snapshot(agent("a1", AgentState.RUNNING))
        runCurrent()

        client.fleet.value = snapshot(agent("a1", AgentState.NEEDS_APPROVAL))
        runCurrent()
        assertEquals(2, shadow.allNotifications.size)

        client.fleet.value = snapshot(agent("a1", AgentState.NEEDS_REPLY))
        runCurrent()
        assertEquals("the second needs state notified again", 2, shadow.allNotifications.size)
        assertEquals("Needs your approval · northwind-api", shadow.allNotifications.first { it.title() == "Agent a1" }.text())
    }

    @Test
    fun `a second event of the same agent replaces its notification`() = runTest {
        val client = FakeOrcaClient()
        start(client)
        client.fleet.value = snapshot(agent("a1", AgentState.RUNNING))
        runCurrent()

        client.fleet.value = snapshot(agent("a1", AgentState.DONE))
        runCurrent()
        client.fleet.value = snapshot(agent("a1", AgentState.ERROR))
        runCurrent()

        val all = shadow.allNotifications
        assertEquals("the second event added a notification instead of replacing", 2, all.size)
        assertEquals("Failed · northwind-api", all.first { it.title() == "Agent a1" }.text())
        assertEquals("1 agent: 1 failed", all.first { it.title() == "northwind-api" }.text())
    }

    /** Builds the notifier over the client and starts it, the settings standing for the test's. */
    private fun TestScope.start(client: FakeOrcaClient) {
        settings = SettingsStore(File(app.cacheDir, "settings.json"), backgroundScope)
        val repository = FleetRepository(client, backgroundScope)
        FleetNotifier(app, repository, settings, backgroundScope).start()
        runCurrent()
    }

    private fun snapshot(
        vararg agents: Agent,
        projectId: String = "p1",
        projectName: String = "northwind-api",
        stale: Boolean = false,
    ): FleetSnapshot = FleetSnapshot(
        projects = listOf(Project(projectId, projectName, "owner/$projectName", "main", "#2E7D32", null, pinned = false, hidden = false)),
        worktrees = listOf(Worktree("w1", projectId, "main", "/repos/$projectName", null)),
        agents = agents.toList(),
        stale = stale,
    )

    private fun agent(id: String, state: AgentState): Agent = Agent(
        sessionId = id,
        worktreeId = "w1",
        kind = AgentKind.CHAT,
        agentType = "claude",
        model = null,
        title = "Agent $id",
        state = state,
        updatedAt = 0L,
        lastMessage = null,
    )

    private fun Notification.title(): String? = extras.getString(Notification.EXTRA_TITLE)

    private fun Notification.text(): String? = extras.getString(Notification.EXTRA_TEXT)
}
