package io.lakio.dorsal.domain

// The model's read side (docs/SPEC.md, screens 2 and 3): the dashboard's counters, global and per
// project, and the filters that narrow the fleet. The counters are derived from the snapshot and never
// stored (docs/ARCHITECTURE.md), so a state change needs no recomputation anywhere but here.

/** The dashboard's four counters: running, needs you, done, error (docs/SPEC.md, screen 2). */
data class FleetCounters(val running: Int, val needsYou: Int, val done: Int, val error: Int)

/** The dashboard's filters: a project, null for all of them, and the states to keep, empty for all. */
data class AgentFilter(val projectId: String? = null, val states: Set<AgentState> = emptySet())

/**
 * The agents a filter keeps, in the snapshot's order. A project's agents come through its worktrees:
 * an agent belongs to a worktree, a worktree to a project.
 */
fun FleetSnapshot.agentsMatching(filter: AgentFilter): List<Agent> {
    val projectWorktrees = worktrees.filter { it.projectId == filter.projectId }.mapTo(mutableSetOf()) { it.id }
    return agents.filter { agent ->
        (filter.projectId == null || agent.worktreeId in projectWorktrees) &&
            (filter.states.isEmpty() || agent.state in filter.states)
    }
}

/** The agents the query matches, in the snapshot's order: an empty query keeps the whole fleet.
 * The drawer searches across all projects (docs/SPEC.md, screen 4). */
fun FleetSnapshot.search(query: String): List<Agent> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return agents
    return agents.filter { agent ->
        agent.title.lowercase().contains(needle) ||
            agent.agentType.lowercase().contains(needle) ||
            agent.lastMessage?.lowercase()?.contains(needle) == true
    }
}

/** The counters of the whole fleet, or of one project when [projectId] names one. */
fun FleetSnapshot.counters(projectId: String? = null): FleetCounters {
    val agents = agentsMatching(AgentFilter(projectId = projectId))
    return FleetCounters(
        running = agents.count { it.state == AgentState.RUNNING },
        // "Needs you" is the two states that wait for a person, approval or reply alike (docs/SPEC.md).
        needsYou = agents.count { it.state == AgentState.NEEDS_APPROVAL || it.state == AgentState.NEEDS_REPLY },
        done = agents.count { it.state == AgentState.DONE },
        error = agents.count { it.state == AgentState.ERROR },
    )
}
