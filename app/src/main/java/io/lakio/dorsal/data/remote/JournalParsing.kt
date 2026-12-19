package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.Approval
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ApprovalItem
import io.lakio.dorsal.domain.ApprovalKind
import io.lakio.dorsal.domain.ApprovalOption
import io.lakio.dorsal.domain.ChangeStatus
import io.lakio.dorsal.domain.ConversationItem
import io.lakio.dorsal.domain.DiffItem
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.QuestionItem
import io.lakio.dorsal.domain.Role
import io.lakio.dorsal.domain.ToolCall
import io.lakio.dorsal.domain.ToolStatus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// Orca's journal items into Dorsal's conversation items (E.7b, docs/PROTOCOL.md section 7): the
// render item carries the body union, and Dorsal renders five of its kinds — message, tool-call,
// diff, approval, question. The status, turn and card bodies are structure, not conversation: they
// are skipped and logged. The shapes are hand-written from the sources (the D.7 decision) and stay
// "not verified" against the live host until a probe records them.

/** One render item as a conversation item, or null for the kinds Dorsal does not render. */
fun parseRenderItem(
    item: JsonObject,
    worktreeId: String,
    agentSessionId: String,
    log: (String) -> Unit = {},
): ConversationItem? {
    val itemId = item.string("itemId") ?: return null
    val at = item.long("observedAt") ?: 0L
    val body = item["body"] as? JsonObject ?: return null
    return when (body.string("kind")) {
        "message" -> parseMessage(itemId, at, body)
        "tool-call" -> parseToolCall(itemId, at, body)
        "diff" -> parseDiff(itemId, at, body, worktreeId)
        "approval" -> parseApproval(itemId, at, body, agentSessionId)
        "question" -> parseQuestion(itemId, at, body)
        else -> {
            log("skipped a journal body of the kind '${body.string("kind")}'")
            null
        }
    }
}

// The message roles Dorsal renders: a tool, reasoning or system row is not a conversation message.
private fun parseMessage(itemId: String, at: Long, body: JsonObject): Message? {
    val role = when (body.string("role")) {
        "user" -> Role.USER
        "assistant" -> Role.ASSISTANT
        else -> return null
    }
    val blocks = body["blocks"] as? JsonArray ?: JsonArray(emptyList())
    val text = blocks.mapNotNull { element ->
        val block = element as? JsonObject ?: return@mapNotNull null
        if (block.string("type") == "text") block.string("text") else null
    }.joinToString("\n")
    return Message(itemId, at, role, text)
}

private fun parseToolCall(itemId: String, at: Long, body: JsonObject): ToolCall {
    val status = when (body.string("state")) {
        "completed" -> ToolStatus.SUCCEEDED
        "failed" -> ToolStatus.FAILED
        "running" -> ToolStatus.RUNNING
        else -> {
            ToolStatus.RUNNING // an unknown state reads as running: the call is still on screen
        }
    }
    val output = (body["output"] as? JsonObject)?.string("head")
    return ToolCall(
        id = itemId,
        at = at,
        name = body.string("name") ?: "tool",
        input = stringifyInput(body["input"]),
        output = output,
        status = status,
    )
}

// The input of a call is what was asked: its command, the path it writes, or the whole call when
// Dorsal knows neither field.
private fun stringifyInput(input: JsonElement?): String = when {
    input == null -> ""
    input is JsonObject ->
        input.string("command") ?: input.string("file_path") ?: input.string("path") ?: input.toString()
    else -> input.toString()
}

private fun parseDiff(itemId: String, at: Long, body: JsonObject, worktreeId: String): DiffItem {
    val patch = (body["patch"] as? JsonObject)?.string("head") ?: ""
    val lines = patch.lines()
    val added = lines.count { it.startsWith("+") && !it.startsWith("+++") }
    val deleted = lines.count { it.startsWith("-") && !it.startsWith("---") }
    val status = when {
        added > 0 && deleted == 0 -> ChangeStatus.ADDED
        deleted > 0 && added == 0 -> ChangeStatus.DELETED
        else -> ChangeStatus.MODIFIED
    }
    // The counts read the patch head Dorsal holds, so a truncated diff undercounts; the Changes
    // screen reads the real numbers from git.status (E.7d).
    return DiffItem(
        id = itemId,
        at = at,
        change = FileChange(
            worktreeId = worktreeId,
            path = body.string("path") ?: "",
            oldPath = null,
            status = status,
            additions = added,
            deletions = deleted,
            patch = patch,
        ),
    )
}

private fun parseApproval(itemId: String, at: Long, body: JsonObject, agentSessionId: String): ApprovalItem {
    val options = parsePromptOptions(body["options"] as? JsonArray)
    val resolved = (body["resolution"] as? JsonObject)?.string("state") == "resolved"
    val selected = (body["resolution"] as? JsonObject)?.string("selectedOptionId")
    val answeredWith = if (resolved) options.firstOrNull { it.id == selected }?.intent else null
    // The kind reads the tool the provider names; an approval it does not name is an OTHER ask.
    val kind = when (body.string("toolName")) {
        "Bash" -> ApprovalKind.SHELL_COMMAND
        "Edit", "Write", "MultiEdit", "NotebookEdit" -> ApprovalKind.FILE_WRITE
        else -> ApprovalKind.OTHER
    }
    return ApprovalItem(
        id = itemId,
        at = at,
        approval = Approval(
            agentSessionId = agentSessionId,
            kind = kind,
            title = body.string("title") ?: "Approval",
            detail = body.string("detail"),
            options = options,
        ),
        answeredWith = answeredWith,
    )
}

// An option without an intent is a stop, not a way to answer: Dorsal offers none for it.
private fun parsePromptOptions(options: JsonArray?): List<ApprovalOption> =
    (options ?: JsonArray(emptyList())).mapNotNull { element ->
        val option = element as? JsonObject ?: return@mapNotNull null
        val id = option.string("id") ?: return@mapNotNull null
        val intent = when (option.string("intent")) {
            "allow_once" -> ApprovalIntent.ALLOW_ONCE
            "allow_always" -> ApprovalIntent.ALLOW_ALWAYS
            "reject_once" -> ApprovalIntent.REJECT_ONCE
            "reject_always" -> ApprovalIntent.REJECT_ALWAYS
            else -> null
        } ?: return@mapNotNull null
        ApprovalOption(id, option.string("label") ?: id, intent)
    }

private fun parseQuestion(itemId: String, at: Long, body: JsonObject): QuestionItem {
    val options = (body["options"] as? JsonArray ?: JsonArray(emptyList())).mapNotNull { element ->
        val option = element as? JsonObject ?: return@mapNotNull null
        val id = option.string("id") ?: return@mapNotNull null
        id to (option.string("label") ?: id)
    }
    val resolution = body["resolution"] as? JsonObject
    val resolved = resolution?.string("state") == "resolved"
    val selected = resolution?.string("selectedOptionId")
    // The answer reads as its option's label; an answer outside the options reads as itself.
    val answeredWith = if (resolved && selected != null) {
        options.firstOrNull { it.first == selected }?.second ?: selected
    } else {
        null
    }
    return QuestionItem(
        id = itemId,
        at = at,
        question = body.string("question") ?: "",
        options = options.map { it.second },
        answeredWith = answeredWith,
    )
}
