package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.FleetSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The terminal side of the remote client (R-2.2), kept out of RemoteOrcaClient so each file holds
// one reason to change: what a terminal agent's conversation reads, and what its writes carry.
// Everything here is pure of the connection's state — the client hands over its fleet, its panes
// and its call — so the shapes are read and tested on their own.
//
// The three things the protocol does not carry shape all of it: a terminal agent has no structured
// session and no subscription carries its transcript, its transcript entries have no id and no
// timestamp, and its write addresses the handle of its pane rather than a session id.

/** The transcript entries one read asks for: Orca's own maximum (agent-conversation-contracts.ts). */
internal const val TRANSCRIPT_LIMIT = 100

/**
 * The conversation of a terminal agent: the transcript Orca reads from the agent's own files,
 * re-read on the fleet's movement. No subscription carries it — `agentSession.subscribeStatus`
 * stays silent for terminal agents (docs/PROTOCOL.md section 8) — so the agent's own row in the
 * snapshot is the only signal there is, and the read repeats when that row changes.
 *
 * Each read replaces the whole conversation: the entries carry no id of their own, so the position
 * in the answer is the identity a re-read can hold, and the agent's last change stands in for the
 * timestamp the entries do not carry.
 */
internal fun terminalConversation(
    agentSessionId: String,
    fleet: StateFlow<FleetSnapshot?>,
    call: suspend (String, JsonObject) -> JsonObject,
    log: (String) -> Unit,
): Flow<ConversationEvent> = flow {
    var seen: Agent? = null
    // The StateFlow answers the fleet it holds at once, so the first read needs no signal; the
    // reads that follow wait for the agent's own row to change.
    fleet.collect { snapshot ->
        val agent = snapshot?.agents?.singleOrNull { it.sessionId == agentSessionId }
        if (agent == seen) return@collect
        val result = try {
            call(
                "agent.read",
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive(agentSessionId),
                        "limit" to JsonPrimitive(TRANSCRIPT_LIMIT),
                    )
                ),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: OrcaRemoteException) {
            // A read that failed leaves the conversation on what it holds, and the next movement of
            // the agent's row reads it again. A transcript has no subscription to replay — the chat
            // conversation survives a reconnect because its subscription is — so one blip must not
            // end the screen: `seen` stays where it was, and this agent is read once more.
            log("the transcript of $agentSessionId could not be read; the next fleet movement retries")
            return@collect
        }
        seen = agent
        val items = parseTranscript(result, agentSessionId, agent?.updatedAt ?: 0L, log)
        emit(ConversationEvent.Snapshot(items))
    }
}

/** The kind of an agent the fleet holds, null when the fleet holds no such agent. */
internal fun kindOf(fleet: FleetSnapshot?, agentSessionId: String): AgentKind? =
    fleet?.agents?.singleOrNull { it.sessionId == agentSessionId }?.kind

/**
 * The params of a terminal write: the handle of the agent's pane, who drives, and the fields.
 * `terminal.send` takes the handle, not the session id, and carries no mutation envelope — the
 * chat writes do. The client names itself the way Orca's own clients do, and the host claims an
 * input floor for a mobile actor (terminal-send-input-sequence.ts).
 */
internal fun terminalSendParams(
    handle: String,
    clientId: String,
    fields: JsonObject,
): JsonObject = JsonObject(
    fields + mapOf(
        "terminal" to JsonPrimitive(handle),
        "client" to JsonObject(mapOf("id" to JsonPrimitive(clientId), "type" to JsonPrimitive("mobile"))),
    )
)

/**
 * The refusal a terminal write's answer carries, null when the host accepted it. A refusal arrives
 * inside an ok result as {send:{accepted:false, refusedReason}}, the pattern the chat refusals
 * already carry, so a client that catches only the RPC errors would miss it.
 */
internal fun terminalRefusal(result: JsonObject): String? {
    val send = result["send"] as? JsonObject
    if (send?.boolean("accepted") == true) return null
    return send?.string("refusedReason") ?: "terminal.send named no verdict"
}

/**
 * The launch params: the agent, the target it lands on, the surface the screen offered and the
 * prompt it carries. The surface is what the host opens — without it the launch runs on the host's
 * own default, so a terminal asked for from Dorsal would come up as a chat
 * (agent-launch-intent.ts). The target is the caller's: a launch creates a worktree, the relaunch
 * of a terminal agent whose terminal ended names the one that already exists (R-2.11), and the
 * relaunch carries no prompt — it opens the agent.
 */
internal fun launchParams(
    target: JsonObject,
    agentType: String,
    kind: AgentKind,
    prompt: String? = null,
    model: String? = null,
): JsonObject = JsonObject(
    buildMap {
        put("agent", JsonPrimitive(agentType))
        put("target", target)
        put("surface", JsonPrimitive(if (kind == AgentKind.TERMINAL) "terminal" else "chat"))
        prompt?.takeIf { it.isNotBlank() }?.let {
            put(
                "prompt",
                JsonObject(mapOf("text" to JsonPrimitive(it), "delivery" to JsonPrimitive("submit")))
            )
        }
        model?.let { put("sessionOptions", JsonObject(mapOf("model" to JsonPrimitive(it)))) }
    }
)

/** The launch target of a worktree that already exists: what the relaunch of a terminal agent
 *  whose terminal ended names (R-2.11). */
internal fun existingWorktreeTarget(worktreeId: String): JsonObject = JsonObject(
    mapOf("kind" to JsonPrimitive("existing"), "worktree" to JsonPrimitive(worktreeId))
)
