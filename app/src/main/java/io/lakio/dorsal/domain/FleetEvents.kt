package io.lakio.dorsal.domain

// The pure core of the notifications (docs/SPEC.md "Notifications", docs/ARCHITECTURE.md "Data
// flow"): the changes between two snapshots that Dorsal tells the user about. The watcher that holds
// the baseline — the first snapshot of a session and the re-anchor a source switch sets — lives on
// the Android side; this function reads only the two snapshots it is given, so the no-burst property
// is tested here (R-1.6, N.1).

/** What Dorsal tells the user about: an agent finished, failed, or needs them. */
enum class AgentEventKind { FINISHED, FAILED, NEEDS }

/** One notified change: the agent, what happened to it, and the project it belongs to. */
data class AgentEvent(
    val kind: AgentEventKind,
    val agent: Agent,
    /** The project of the agent's worktree; null when the worktree is gone from the snapshot. */
    val projectId: String?,
)

object FleetEvents {

    /**
     * The notified changes between two snapshots: every agent whose state reached a notified kind it
     * did not hold before. The two "needs you" states are one kind, so an agent moving from one to
     * the other does not notify twice — one notification already told the user. A null [previous] is
     * the baseline (the first snapshot, or a source switch's re-anchor) and notifies nothing, so a
     * launch never fires the fleet it loads.
     */
    fun between(previous: FleetSnapshot?, current: FleetSnapshot): List<AgentEvent> {
        if (previous == null) return emptyList()
        val before = previous.agents.associate { it.sessionId to it.state }
        return current.agents.mapNotNull { agent ->
            val kind = notifiedKind(before[agent.sessionId], agent.state) ?: return@mapNotNull null
            AgentEvent(kind, agent, current.worktrees.firstOrNull { it.id == agent.worktreeId }?.projectId)
        }
    }

    private fun notifiedKind(before: AgentState?, after: AgentState): AgentEventKind? {
        val now = targetKind(after) ?: return null
        return if (before == null || targetKind(before) != now) now else null
    }

    private fun targetKind(state: AgentState): AgentEventKind? = when (state) {
        AgentState.DONE -> AgentEventKind.FINISHED
        AgentState.ERROR -> AgentEventKind.FAILED
        AgentState.NEEDS_APPROVAL, AgentState.NEEDS_REPLY -> AgentEventKind.NEEDS
        AgentState.PENDING, AgentState.RUNNING, AgentState.STOPPED -> null
    }
}
