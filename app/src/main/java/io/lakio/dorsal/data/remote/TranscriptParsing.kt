package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.ConversationItem
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.Role
import io.lakio.dorsal.domain.ToolCall
import io.lakio.dorsal.domain.ToolStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

// A terminal agent's transcript (docs/SPEC.md "Two kinds of agents"): `agent.read` answers the
// entries Orca reads from the agent's own files, and Dorsal shows them as a conversation, read-only.
//
// Three things the answer does not carry shape the parsing, all three seen on the live host of
// 2026-12-20: an entry has no id and no timestamp, `state` is absent more often than present, and a
// message may carry empty text with its tools. So the position is the identity a re-read can hold,
// the caller's timestamp stands in for the entry's, and a message with no text of its own renders
// as its tool calls alone.

/**
 * The entries of an [agent.read][docs/PROTOCOL.md] answer, as the conversation's items.
 *
 * [at] stands in for the timestamp the entries do not carry: the agent's own last change, since a
 * transcript read has no per-entry time to read. [sessionId] names the items, which the re-reads
 * replace whole — a terminal conversation emits snapshots, never single items, so a position is a
 * stable identity for as long as the screen holds it.
 */
fun parseTranscript(
    result: JsonObject,
    sessionId: String,
    at: Long,
    log: (String) -> Unit,
): List<ConversationItem> {
    val source = result.string("source")
    if (source != null && source != "transcript") {
        log("agent.read answered the source '$source' for $sessionId; Dorsal reads a transcript")
    }
    if (result.boolean("limited") == true) {
        // Content was omitted or an entry was shortened: the conversation on screen is a part of the
        // agent's history, and the screen cannot say which part.
        log("agent.read for $sessionId was limited; the transcript on screen is partial")
    }
    val entries = result["entries"] as? JsonArray ?: return emptyList()
    val items = mutableListOf<ConversationItem>()
    entries.forEachIndexed { index, element ->
        val entry = element as? JsonObject ?: return@forEachIndexed
        val id = "$sessionId:$index"
        when (entry.string("kind")) {
            "message" -> items.addAll(messageOf(id, at, entry))
            "tool" -> items.add(toolOf(id, at, entry))
            "approval",
            "question",
            "error" -> items.add(
                Message(id, at, Role.ASSISTANT, entry.string("text") ?: "")
            )
            else -> log("transcript entry $index of $sessionId carried the unknown kind '${entry.string("kind")}'")
        }
    }
    return items
}

// A message and the tool calls it made: Orca folds the calls into the one entry, and Dorsal shows
// each as its own card. A message with no text of its own renders as its calls alone.
private fun messageOf(id: String, at: Long, entry: JsonObject): List<ConversationItem> {
    val items = mutableListOf<ConversationItem>()
    val text = entry.string("text")
    if (!text.isNullOrBlank()) {
        val role = if (entry.string("role") == "user") Role.USER else Role.ASSISTANT
        items.add(Message(id, at, role, text))
    }
    val tools = entry["tools"] as? JsonArray ?: return items
    tools.forEachIndexed { toolIndex, tool ->
        val call = tool as? JsonObject ?: return@forEachIndexed
        items.add(toolOf("$id:$toolIndex", at, call))
    }
    return items
}

// One tool call. The transcript carries the name and, often, no state at all: an unknown or absent
// state reads as running, the call still on screen, as the journal's parser reads it.
private fun toolOf(id: String, at: Long, entry: JsonObject): ToolCall {
    val status = when (entry.string("state")) {
        "completed" -> ToolStatus.SUCCEEDED
        "failed" -> ToolStatus.FAILED
        else -> ToolStatus.RUNNING
    }
    return ToolCall(
        id = id,
        at = at,
        name = entry.string("name") ?: "tool",
        // The transcript carries no input and no output: the call's command and its result are the
        // terminal's own, which Dorsal's MVP does not render (docs/SPEC.md, out of scope).
        input = "",
        output = null,
        status = status,
    )
}
