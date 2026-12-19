package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.ConversationItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// The fold of one conversation (E.7b): the subscribe frames into ConversationEvents, and the state
// the writes address — the items held by id and the revision of each, for the write targets
// (respondToApproval and respondToQuestion name an item and its revision, docs/PROTOCOL.md
// section 7). Pure: the client feeds it frames, the parsers read the bodies. The shapes are
// hand-written from the sources (the D.7 decision) and stay "not verified" against the live host.

private val JSON = Json { ignoreUnknownKeys = true }

class ConversationFold(private val log: (String) -> Unit = {}) {

    private val itemsById = LinkedHashMap<String, ConversationItem>()
    private val revisionById = mutableMapOf<String, Int>()

    /** True once the host ended the stream: the conversation flow completes. */
    var ended: Boolean = false
        private set

    /** The items held so far, in arrival order. */
    val items: List<ConversationItem> get() = itemsById.values.toList()

    /** The revision of each held item, for the write targets (E.7c). */
    val revisions: Map<String, Int> get() = revisionById

    /** One frame as its events: a snapshot or reset replaces, a batch upserts and removes, an end
     *  ends, an error frame fails the fold with the host's words. */
    fun apply(frameText: String, agentSessionId: String, worktreeId: String): List<ConversationEvent> {
        val frame = runCatching { JSON.parseToJsonElement(frameText).jsonObject }.getOrNull()
            ?: throw OrcaRemoteException("a conversation frame does not parse")
        return when (frame.string("type")) {
            "snapshot", "reset" -> replacePage(frame, agentSessionId, worktreeId)
            "batch" -> applyBatch(frame, agentSessionId, worktreeId)
            "end" -> {
                ended = true
                emptyList()
            }
            "error" -> throw OrcaRemoteException(
                frame["error"]?.jsonObject?.string("message") ?: "the host ended the conversation stream"
            )
            else -> {
                log("skipped a conversation frame of the unknown type '${frame.string("type")}'")
                emptyList()
            }
        }
    }

    private fun replacePage(frame: JsonObject, agentSessionId: String, worktreeId: String): List<ConversationEvent> {
        itemsById.clear()
        revisionById.clear()
        upsertAll(frame["page"]?.jsonObject?.get("items"), agentSessionId, worktreeId)
        return listOf(ConversationEvent.Snapshot(itemsById.values.toList()))
    }

    private fun applyBatch(frame: JsonObject, agentSessionId: String, worktreeId: String): List<ConversationEvent> {
        val batch = frame["batch"]?.jsonObject ?: return emptyList()
        val events = mutableListOf<ConversationEvent>()
        for (item in upsertAll(batch["items"], agentSessionId, worktreeId)) {
            events += ConversationEvent.Item(item)
        }
        val removed = batch["removedItemIds"] as? JsonArray ?: JsonArray(emptyList())
        for (element in removed) {
            val id = element.jsonPrimitive.content
            if (itemsById.remove(id) != null) {
                revisionById.remove(id)
                events += ConversationEvent.Removed(id)
            }
        }
        return events
    }

    // The items of a page or a batch, parsed and held by id: a batch publishes the current state of
    // its rows, not deltas, so an upsert converges (docs/PROTOCOL.md section 7).
    private fun upsertAll(
        elements: JsonElement?,
        agentSessionId: String,
        worktreeId: String,
    ): List<ConversationItem> {
        val parsed = mutableListOf<ConversationItem>()
        for (element in elements as? JsonArray ?: JsonArray(emptyList())) {
            val item = element as? JsonObject ?: continue
            val conversationItem = parseRenderItem(item, worktreeId, agentSessionId, log) ?: continue
            itemsById[conversationItem.id] = conversationItem
            item.long("revision")?.let { revisionById[conversationItem.id] = it.toInt() }
            parsed += conversationItem
        }
        return parsed
    }
}
