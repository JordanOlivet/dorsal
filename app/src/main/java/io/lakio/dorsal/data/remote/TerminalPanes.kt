package io.lakio.dorsal.data.remote

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

// The terminal side of the fleet (docs/PROTOCOL.md section 7). `terminal.list` answers the panes the
// host holds, and an agent's `paneKey` joins an agent to its pane: Orca writes it as
// "${tabId}:${leafId}" (makePaneKey, stable-pane-id.ts) and a pane row carries both halves, so the
// join is on those two fields and on nothing else — `agentIdentity` is the CLI's name, not a session
// id, and `orcaSessionId` is null on a terminal agent the host has not named yet.
//
// The pane carries the handle `terminal.send` addresses ("term_...", terminal-handle-prefix.ts) and
// the exit evidence Dorsal's error and stopped states read (terminal-exit-cause.ts).

/** What a terminal pane's exit says about its agent, from Orca's `exitCause`. */
sealed interface TerminalExit {

    /** Teardown requested through Orca — a close, a stop, a worktree removal. Not a failure. */
    data object DeliberateStop : TerminalExit

    /** The host reported a signal: the agent did not choose to stop. */
    data object Signalled : TerminalExit

    /** The process ended on its own and the host vouched for its status. */
    data class Exited(val code: Int) : TerminalExit

    /** Nothing here is provable. Orca's rule is never to narrow this by guessing. */
    data class Unknown(val reason: String) : TerminalExit

    /** The host answered no cause: the field is absent on the hosts that predate it, and on the
     * one of 2026-12-20 (Orca 1.4.314), where no row of eight carried it. */
    data object Absent : TerminalExit
}

/** A pane of a `terminal.list` answer, joined to an agent by the `paneKey` its row carries. */
data class TerminalPane(
    /** The handle `terminal.send` addresses. */
    val handle: String,
    val exit: TerminalExit,
)

/** What a pane's exit says of the agent's state beyond what Orca reports. */
enum class ExitEvidence { ERROR, STOPPED, NONE }

// The panes by the session of the agent row that names them: a terminal write addresses the handle
// of the agent's pane, and the agent rows are the only place the two listings meet.
fun panesOfSessions(
    agents: JsonArray,
    panes: Map<String, TerminalPane>,
): Map<String, TerminalPane> {
    val bySession = mutableMapOf<String, TerminalPane>()
    for (element in agents) {
        val agent = element as? JsonObject ?: continue
        val sessionId = agent.string("orcaSessionId") ?: continue
        val paneKey = agent.string("paneKey") ?: continue
        panes[paneKey]?.let { bySession[sessionId] = it }
    }
    return bySession
}

// The panes by the `paneKey` an agent row carries, so the fold joins an agent to its pane. A row
// with no handle reads as no pane: one Dorsal cannot write to is worse than one it does not know.
fun parseTerminalPanes(terminals: JsonArray): Map<String, TerminalPane> {
    val panes = mutableMapOf<String, TerminalPane>()
    for (element in terminals) {
        val terminal = element as? JsonObject ?: continue
        val handle = terminal.string("handle") ?: continue
        val tabId = terminal.string("tabId")
        val leafId = terminal.string("leafId")
        if (tabId == null || leafId == null) continue
        panes["$tabId:$leafId"] = TerminalPane(
            handle = handle,
            exit = parseExitCause(terminal["exitCause"] as? JsonObject),
        )
    }
    return panes
}

// Orca's four kinds, read as they are: an unrecognised kind or a missing exit code is unknown, never
// narrowed (terminal-exit-cause.ts: "Nothing here is provable. Never narrow this by guessing.").
fun parseExitCause(cause: JsonObject?): TerminalExit = when (cause?.string("kind")) {
    "operator_close" -> TerminalExit.DeliberateStop
    "signaled" -> TerminalExit.Signalled
    "exited" -> cause.long("exitCode")?.toInt()?.let { TerminalExit.Exited(it) }
        ?: TerminalExit.Unknown("an exited pane carried no exit code")
    "unknown" -> TerminalExit.Unknown(cause.string("reason") ?: "an unexplained cause")
    null -> TerminalExit.Absent
    else -> TerminalExit.Unknown("the cause kind '${cause.string("kind")}' is not one Dorsal knows")
}

// The state a pane's exit proves. A clean exit proves nothing beyond the done Orca already reports;
// an unknown or absent cause narrows nothing, and the caller logs what it cost.
fun evidenceOf(exit: TerminalExit): ExitEvidence = when (exit) {
    is TerminalExit.Exited -> if (exit.code == 0) ExitEvidence.NONE else ExitEvidence.ERROR
    TerminalExit.DeliberateStop,
    TerminalExit.Signalled -> ExitEvidence.STOPPED
    is TerminalExit.Unknown,
    TerminalExit.Absent -> ExitEvidence.NONE
}
