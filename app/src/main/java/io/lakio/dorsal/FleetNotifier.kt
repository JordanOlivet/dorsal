package io.lakio.dorsal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import io.lakio.dorsal.data.FleetRepository
import io.lakio.dorsal.data.SettingsStore
import io.lakio.dorsal.domain.AgentEvent
import io.lakio.dorsal.domain.AgentEventKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.FleetEvents
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.OrcaClient
import io.lakio.dorsal.domain.Project
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/** Where a notification's tap sends the app: the agent's conversation, or the project of its group. */
sealed interface NotificationTap {
    data class Session(val sessionId: String) : NotificationTap
    data class Project(val projectId: String) : NotificationTap
}

/**
 * Posts the notifications of docs/SPEC.md "Notifications": one group per project with a summary, the
 * per-project switch honoured, the tap opening the agent's conversation. The watcher anchors its
 * baseline at the first live snapshot — the cache stands in stale, skipped — and re-anchors when
 * the client that produced the snapshot changes, so a launch or a switch never fires the fleet it
 * loads; the changes themselves come from [FleetEvents], pure. The platform's Notification API
 * carries it — minSdk 26, so channels and groups need no library.
 */
class FleetNotifier(
    private val context: Context,
    private val fleet: FleetRepository,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
) {

    private val manager = context.getSystemService(NotificationManager::class.java)
    private var baseline: FleetSnapshot? = null
    private var baselineClient: OrcaClient? = null

    /** What the shade holds per project — agent to kind — so the summary can count it. */
    private val posted = mutableMapOf<String, MutableMap<String, AgentEventKind>>()
    private var disabledLogged = false

    fun start() {
        fleet.taggedSnapshot.onEach { (client, snapshot) -> onSnapshot(client, snapshot) }.launchIn(scope)
    }

    private fun onSnapshot(client: OrcaClient, snapshot: FleetSnapshot) {
        // The cache stands in at the launch, marked stale: it is not the live fleet, and anchoring
        // it would fire the first live fold as the changes of an unknown age (R-1.6 review). The
        // repository's placeholder is empty. The first real, live snapshot anchors — and a client
        // change re-anchors on the client the snapshot carries, never on a setting read at
        // delivery, where an in-flight emission of the outgoing client would be mislabelled.
        if (snapshot.stale) return
        if (snapshot.projects.isEmpty() && snapshot.worktrees.isEmpty() && snapshot.agents.isEmpty()) return
        if (baseline == null || baselineClient !== client) {
            baseline = snapshot
            baselineClient = client
            posted.clear()
            disabledLogged = false
            return
        }
        val events = FleetEvents.between(baseline, snapshot)
        baseline = snapshot
        if (events.isEmpty()) return
        if (!manager.areNotificationsEnabled()) {
            if (!disabledLogged) {
                Log.w(TAG, "notifications are off or not allowed; ${events.size} changes are not posted")
                disabledLogged = true
            }
            return
        }
        disabledLogged = false
        events.forEach { post(it, snapshot) }
    }

    private fun post(event: AgentEvent, snapshot: FleetSnapshot) {
        val projectId = event.projectId
        val project = projectId?.let { id -> snapshot.projects.firstOrNull { it.id == id } }
        if (project == null) {
            Log.w(TAG, "the agent ${event.agent.sessionId} has no project in the snapshot; its notification is not posted")
            return
        }
        if (settings.settings.value.projectDefaults[project.id]?.notifications == false) return
        ensureChannel(project)
        val builder = Notification.Builder(context, channelFor(project.id))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(event.agent.title.ifBlank { event.agent.agentType })
            .setContentText("${sentenceFor(event)} · ${project.name}")
            .setGroup(project.id)
            .setAutoCancel(true)
            .setContentIntent(tapIntent(MainActivity.EXTRA_SESSION_ID, event.agent.sessionId))
        projectColor(project)?.let { builder.setColor(it) }
        manager.notify(notificationId("agent:${event.agent.sessionId}"), builder.build())
        val kinds = posted.getOrPut(project.id) { mutableMapOf() }
        kinds[event.agent.sessionId] = event.kind
        postSummary(project, kinds)
    }

    private fun postSummary(project: Project, kinds: Map<String, AgentEventKind>) {
        val finished = kinds.values.count { it == AgentEventKind.FINISHED }
        val failed = kinds.values.count { it == AgentEventKind.FAILED }
        val needs = kinds.values.count { it == AgentEventKind.NEEDS }
        val breakdown = listOfNotNull(
            finished.takeIf { it > 0 }?.let { "$it finished" },
            failed.takeIf { it > 0 }?.let { "$it failed" },
            needs.takeIf { it > 0 }?.let { "$it need you" },
        ).joinToString(", ")
        val count = if (kinds.size == 1) "1 agent" else "${kinds.size} agents"
        val builder = Notification.Builder(context, channelFor(project.id))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(project.name)
            .setContentText("$count: $breakdown")
            .setGroup(project.id)
            .setGroupSummary(true)
            .setAutoCancel(true)
            .setContentIntent(tapIntent(MainActivity.EXTRA_PROJECT_ID, project.id))
        projectColor(project)?.let { builder.setColor(it) }
        manager.notify(notificationId("project:${project.id}"), builder.build())
    }

    private fun ensureChannel(project: Project) {
        manager.createNotificationChannel(
            NotificationChannel(channelFor(project.id), project.name, NotificationManager.IMPORTANCE_HIGH),
        )
    }

    private fun tapIntent(extra: String, value: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).putExtra(extra, value)
        return PendingIntent.getActivity(
            context,
            // The tagged id keeps the request codes of two targets apart, as the notification ids are.
            notificationId("$extra:$value"),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun sentenceFor(event: AgentEvent): String = when (event.kind) {
        AgentEventKind.FINISHED -> "Finished"
        AgentEventKind.FAILED -> "Failed"
        AgentEventKind.NEEDS -> when (event.agent.state) {
            AgentState.NEEDS_APPROVAL -> "Needs your approval"
            else -> "Needs your reply"
        }
    }

    // The project colour is "#RRGGBB" — Orca's badgeColor, validated at the client's boundary and
    // read the same way ui/dashboard's projectColor reads it. The parse stays total because the
    // snapshot cache is a file boundary: a corrupted cache must not take a notification down.
    private fun projectColor(project: Project): Int? {
        val parsed = runCatching { 0xFF000000L or project.color.removePrefix("#").toLong(radix = 16) }.getOrNull()
        if (parsed == null) {
            Log.w(TAG, "the project ${project.id} carries the colour ${project.color}, which is not #RRGGBB; its notifications stand uncoloured")
        }
        return parsed?.toInt()
    }

    private fun channelFor(projectId: String) = "project-$projectId"

    // A tag keeps an agent's id apart from a project's in one space: the hashes of two different
    // tags collide rarely enough for a shade of a few dozen notifications.
    private fun notificationId(tagged: String): Int = tagged.hashCode()

    private companion object {
        const val TAG = "FleetNotifier"
    }
}
