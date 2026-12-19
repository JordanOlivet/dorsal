package io.lakio.dorsal.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/**
 * The mapping of docs/SPEC.md "The Orca model, as Dorsal shows it": Orca reports four states, Dorsal
 * shows seven, and the three beyond them come from what Orca reports alongside them. The table covers
 * every Orca state, the pending-approval signal on each of them, and the two derived signals.
 */
class AgentStatesTest {

    @ParameterizedTest
    @MethodSource("mappings")
    fun `what Orca reports becomes the state Dorsal shows`(
        reported: OrcaAgentState?,
        pendingApproval: Boolean,
        endedInError: Boolean,
        interrupted: Boolean,
        expected: AgentState,
    ) {
        val actual = AgentStates.dorsalState(reported, pendingApproval, endedInError, interrupted)

        assertEquals(expected, actual)
    }

    private companion object {

        @JvmStatic
        fun mappings(): List<Arguments> =
            listOf(
                // An agent that has not reported to Orca yet is pending: a terminal agent has no session
                // id until its first report (docs/SPEC.md).
                arguments(null, expected = AgentState.PENDING),
                // Orca's four states, mapped.
                arguments(OrcaAgentState.WORKING, expected = AgentState.RUNNING),
                arguments(OrcaAgentState.BLOCKED, expected = AgentState.NEEDS_REPLY),
                arguments(OrcaAgentState.WAITING, expected = AgentState.NEEDS_REPLY),
                arguments(OrcaAgentState.DONE, expected = AgentState.DONE),
                // A pending approval item turns "needs a person" into "awaiting approval"; the other
                // states keep theirs (docs/SPEC.md).
                arguments(OrcaAgentState.BLOCKED, pendingApproval = true, expected = AgentState.NEEDS_APPROVAL),
                arguments(OrcaAgentState.WAITING, pendingApproval = true, expected = AgentState.NEEDS_APPROVAL),
                arguments(OrcaAgentState.WORKING, pendingApproval = true, expected = AgentState.RUNNING),
                arguments(OrcaAgentState.DONE, pendingApproval = true, expected = AgentState.DONE),
                // An agent that has not reported yet can still be stopped or fail.
                arguments(null, interrupted = true, expected = AgentState.STOPPED),
                arguments(null, endedInError = true, expected = AgentState.ERROR),
                // An agent the user interrupted is stopped, whatever Orca reported before; a terminal
                // that exited with an error, or a chat turn that ended in one, is an error.
                arguments(OrcaAgentState.WORKING, interrupted = true, expected = AgentState.STOPPED),
                arguments(OrcaAgentState.DONE, interrupted = true, expected = AgentState.STOPPED),
                arguments(OrcaAgentState.WORKING, endedInError = true, expected = AgentState.ERROR),
                arguments(OrcaAgentState.BLOCKED, endedInError = true, expected = AgentState.ERROR),
                arguments(OrcaAgentState.DONE, endedInError = true, expected = AgentState.ERROR),
                // Interrupting wins over the error: the user stopped it.
                arguments(OrcaAgentState.WORKING, endedInError = true, interrupted = true, expected = AgentState.STOPPED),
            )

        private fun arguments(
            reported: OrcaAgentState?,
            pendingApproval: Boolean = false,
            endedInError: Boolean = false,
            interrupted: Boolean = false,
            expected: AgentState,
        ): Arguments = Arguments.of(reported, pendingApproval, endedInError, interrupted, expected)
    }
}
