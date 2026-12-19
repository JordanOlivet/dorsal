package io.lakio.dorsal.domain

/**
 * Maps what Orca reports to the state Dorsal shows (docs/SPEC.md "The Orca model, as Dorsal shows it").
 *
 * Orca reports four states; the mission listed seven. The three beyond them come from what Orca reports
 * alongside them, and their exact sources are unconfirmed: docs/PROTOCOL.md section 8 leaves a terminal
 * agent's error and stopped states to R-1.5. The function takes them as named signals, so the mapping
 * stays one pure function that both clients — the demo and the remote one — drive the same way.
 *
 * Precedence: an interruption wins, then an error, then the absence of a report (pending), then the
 * reported state. A pending approval item only turns "needs a person" into "awaiting approval": a
 * working agent stays running, and a done agent stays done.
 */
object AgentStates {

    fun dorsalState(
        reported: OrcaAgentState?,
        pendingApproval: Boolean,
        endedInError: Boolean,
        interrupted: Boolean,
    ): AgentState = when {
        interrupted -> AgentState.STOPPED
        endedInError -> AgentState.ERROR
        reported == null -> AgentState.PENDING
        else ->
            when (reported) {
                OrcaAgentState.WORKING -> AgentState.RUNNING
                OrcaAgentState.BLOCKED,
                OrcaAgentState.WAITING ->
                    if (pendingApproval) AgentState.NEEDS_APPROVAL else AgentState.NEEDS_REPLY
                OrcaAgentState.DONE -> AgentState.DONE
            }
    }
}
