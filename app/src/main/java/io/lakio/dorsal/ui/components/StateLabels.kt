package io.lakio.dorsal.ui.components

import io.lakio.dorsal.domain.AgentState

/** The state's label, the way every screen says it: a state is never told by colour alone
 * (docs/SPEC.md "Accessibility"). */
internal fun stateLabel(state: AgentState): String = when (state) {
    AgentState.PENDING -> "Pending"
    AgentState.RUNNING -> "Running"
    AgentState.NEEDS_APPROVAL -> "Needs approval"
    AgentState.NEEDS_REPLY -> "Needs reply"
    AgentState.DONE -> "Done"
    AgentState.ERROR -> "Error"
    AgentState.STOPPED -> "Stopped"
}
