package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentState
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FleetSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// The terminal side of the client, tested alone: the conversation is a flow over a fleet the test
// holds, and the read is a lambda the test answers. No server, no Android (the log is a parameter).
@OptIn(ExperimentalCoroutinesApi::class)
class RemoteTerminalTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun fleet(updatedAt: Long) = FleetSnapshot(
        projects = emptyList(),
        worktrees = emptyList(),
        agents = listOf(
            Agent("s1", "w1", AgentKind.TERMINAL, "claude", null, "t", AgentState.RUNNING, updatedAt, null),
        ),
    )

    private val answer = json.parseToJsonElement(
        """{"source":"transcript","entries":[{"kind":"message","role":"assistant","text":"done"}]}"""
    ).jsonObject

    @Test
    fun `a transcript read that fails leaves the conversation alive for the next movement`() =
        runTest(UnconfinedTestDispatcher()) {
            val fleet = MutableStateFlow<FleetSnapshot?>(fleet(1L))
            var reads = 0
            val emitted = mutableListOf<ConversationEvent>()
            val logs = mutableListOf<String>()
            val collector = launch {
                terminalConversation(
                    "s1",
                    fleet,
                    call = { _, _ ->
                        reads++
                        if (reads == 1) throw OrcaRemoteException("the host never answered agent.read")
                        answer
                    },
                    log = logs::add,
                ).collect { emitted += it }
            }

            // The first read failed and was absorbed: the conversation lives, the log says what
            // failed, and the next movement of the agent's row reads it again.
            assertEquals(0, emitted.size)
            assertEquals(1, logs.size)
            assertTrue(logs.single().contains("s1"))

            fleet.value = fleet(2L)

            assertEquals(1, emitted.size)
            val items = (emitted.single() as ConversationEvent.Snapshot).items
            assertEquals(1, items.size)
            assertEquals(2L, items.single().at)
            collector.cancel()
        }

    @Test
    fun `an unchanged agent row is not read twice`() = runTest(UnconfinedTestDispatcher()) {
        val fleet = MutableStateFlow<FleetSnapshot?>(fleet(1L))
        var reads = 0
        val emitted = mutableListOf<ConversationEvent>()
        val collector = launch {
            terminalConversation(
                "s1",
                fleet,
                call = { _, _ ->
                    reads++
                    answer
                },
                log = { },
            ).collect { emitted += it }
        }
        assertEquals(1, reads)
        // The same fleet answered again: the row did not move, so the transcript is not re-read.
        fleet.value = fleet(1L)
        assertEquals(1, reads)
        assertEquals(1, emitted.size)
        collector.cancel()
    }
}
