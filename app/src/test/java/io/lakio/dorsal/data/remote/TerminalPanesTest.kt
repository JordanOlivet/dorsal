package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.AgentState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// The terminal side of the listings (docs/PROTOCOL.md section 7): the pane join on the paneKey, the
// handle `terminal.send` addresses, and the exit evidence the error and stopped states read. The
// shapes are Orca's at the pinned clone 092d7bf2 and the live host of 2026-12-20 (Orca 1.4.314),
// where no row of eight carried an exitCause.
class TerminalPanesTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun array(text: String) = json.parseToJsonElement(text).jsonArray

    private fun obj(text: String): JsonObject = json.parseToJsonElement(text).jsonObject

    @Test
    fun `a pane joins its agent by the tabId and leafId of the paneKey`() {
        // The live join of 2026-12-20: the agent row and the pane row of one terminal agent.
        val terminals = array(
            """[{"handle":"term_fe6920ad","ptyId":"1c57::repo@@f1f6","worktreeId":"1c57::repo",
                "tabId":"94dd1467-f07a-4655-98da-9a7fb6041870",
                "leafId":"3e3d72c9-5336-471e-b582-95e4ac6e2fca","connected":true,"writable":true,
                "verdict":"live"}]"""
        )
        val panes = parseTerminalPanes(terminals)
        val pane = panes["94dd1467-f07a-4655-98da-9a7fb6041870:3e3d72c9-5336-471e-b582-95e4ac6e2fca"]
        assertEquals("term_fe6920ad", pane?.handle)
        assertEquals(TerminalExit.Absent, pane?.exit)
    }

    @Test
    fun `a row with no handle or no pane half is no pane at all`() {
        val terminals = array(
            """[{"handle":"term_live","tabId":"t1","leafId":"l1"},
                {"handle":null,"tabId":"t2","leafId":"l2"},
                {"handle":"term_unplaced","tabId":"t3"},
                {"handle":"term_unplaced2","leafId":"l4"}]"""
        )
        val panes = parseTerminalPanes(terminals)
        assertEquals(setOf("t1:l1"), panes.keys)
        assertEquals("term_live", panes["t1:l1"]?.handle)
    }

    @Test
    fun `Orca's four exit kinds read as they are and an unrecognised one stays unknown`() {
        assertEquals(TerminalExit.DeliberateStop, parseExitCause(obj("""{"kind":"operator_close"}""")))
        assertEquals(TerminalExit.Signalled, parseExitCause(obj("""{"kind":"signaled","signal":2}""")))
        assertEquals(TerminalExit.Exited(3), parseExitCause(obj("""{"kind":"exited","exitCode":3}""")))
        assertEquals(TerminalExit.Exited(0), parseExitCause(obj("""{"kind":"exited","exitCode":0}""")))
        assertEquals(
            TerminalExit.Unknown("host_lost"),
            parseExitCause(obj("""{"kind":"unknown","reason":"host_lost"}"""))
        )
        assertEquals(
            TerminalExit.Unknown("an exited pane carried no exit code"),
            parseExitCause(obj("""{"kind":"exited"}"""))
        )
        val unrecognised = parseExitCause(obj("""{"kind":"teleported"}"""))
        assertTrue(unrecognised is TerminalExit.Unknown)
        assertEquals(TerminalExit.Absent, parseExitCause(null))
    }

    @Test
    fun `only a proven cause narrows a state, and a clean exit narrows nothing`() {
        assertEquals(ExitEvidence.STOPPED, evidenceOf(TerminalExit.DeliberateStop))
        assertEquals(ExitEvidence.STOPPED, evidenceOf(TerminalExit.Signalled))
        assertEquals(ExitEvidence.ERROR, evidenceOf(TerminalExit.Exited(1)))
        assertEquals(ExitEvidence.NONE, evidenceOf(TerminalExit.Exited(0)))
        assertEquals(ExitEvidence.NONE, evidenceOf(TerminalExit.Unknown("host_lost")))
        assertEquals(ExitEvidence.NONE, evidenceOf(TerminalExit.Absent))
    }

    @Test
    fun `a terminal agent takes its error and stopped states from its pane`() {
        val logs = mutableListOf<String>()
        val agents = array(
            """[{"orcaSessionId":"s1","kind":"terminal","agent":"claude","state":"working",
                "worktreeId":"w1","paneKey":"t1:l1"},
               {"orcaSessionId":"s2","kind":"terminal","agent":"claude","state":"working",
                "worktreeId":"w1","paneKey":"t2:l2"},
               {"orcaSessionId":"s3","kind":"chat","agent":"codex","state":"working","worktreeId":"w1"}]"""
        )
        val terminals = array(
            """[{"handle":"term_1","tabId":"t1","leafId":"l1","connected":false,"writable":false,
                "exitCause":{"kind":"exited","exitCode":1}},
               {"handle":"term_2","tabId":"t2","leafId":"l2","connected":false,"writable":false,
                "exitCause":{"kind":"operator_close"}}]"""
        )
        val parsed = parseAgents(agents, parseTerminalPanes(terminals), logs::add)
        assertEquals(AgentState.ERROR, parsed[0].state)
        assertEquals(AgentState.STOPPED, parsed[1].state)
        // A chat agent has no pane to read, and its reported state stands.
        assertEquals(AgentState.RUNNING, parsed[2].state)
        assertTrue(logs.isEmpty())
    }

    @Test
    fun `a terminal agent whose paneKey joins no pane logs and keeps the state Orca reports`() {
        val logs = mutableListOf<String>()
        val agents = array(
            """[{"orcaSessionId":"s1","kind":"terminal","agent":"claude","state":"working",
                "worktreeId":"w1","paneKey":"t9:l9"}]"""
        )
        val parsed = parseAgents(agents, log = logs::add)
        assertEquals(AgentState.RUNNING, parsed[0].state)
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("s1"))
        assertTrue(logs.single().contains("t9:l9"))
    }

    @Test
    fun `an agent the host has not named carries no session id, and none is invented`() {
        // AgentConversationRow: orcaSessionId is null on a terminal agent the host has not named
        // yet, which no command can address by id (docs/SPEC.md, the pending state).
        val agents = array(
            """[{"orcaSessionId":null,"kind":"terminal","agent":"claude","state":"working",
                "worktreeId":"w1","paneKey":"t1:l1"}]"""
        )
        val parsed = parseAgents(agents, log = { })
        assertEquals("", parsed[0].sessionId)
        assertNull(parsed[0].model)
    }
}
