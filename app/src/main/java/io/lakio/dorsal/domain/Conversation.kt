package io.lakio.dorsal.domain

// The conversation of an agent (docs/SPEC.md "Two kinds of agents"): the journal items a chat agent
// streams, and the transcript entries a terminal agent's own files hold, rendered the same way.

/** One item of an agent's conversation. */
sealed interface ConversationItem {
    val id: String

    /** Epoch millis of the item. The drawer groups conversations on the last activity the fleet
     * holds for them — the hour an opened conversation showed, the agent's own clock where none is
     * (R-2.9). The conversation screen shows no per-entry hour: a terminal item's `at` is the
     * agent's last change standing in for the transcript's missing clock, and the screen says so
     * once above the list (R-2.9). */
    val at: Long
}

enum class Role { USER, ASSISTANT }

/** A message of the conversation. Its text grows while the agent streams it. */
data class Message(
    override val id: String,
    override val at: Long,
    val role: Role,
    val text: String,
) : ConversationItem

enum class ToolStatus { RUNNING, SUCCEEDED, FAILED }

/** A tool call and its output, in a collapsible card (docs/SPEC.md, screen 6). */
data class ToolCall(
    override val id: String,
    override val at: Long,
    /** The tool's name as Orca reports it: "Bash", "Edit" (the spike's fixture). */
    val name: String,
    /** What was asked: the command, the path written. */
    val input: String,
    /** Its output; null while the call runs. */
    val output: String?,
    val status: ToolStatus,
) : ConversationItem

/** A diff the agent produced, shown in the conversation as well as in the Changes screen. */
data class DiffItem(
    override val id: String,
    override val at: Long,
    val change: FileChange,
) : ConversationItem

/** The ask of an approval: a shell command, a file write (docs/PROTOCOL.md section 7). */
data class Approval(
    val agentSessionId: String,
    val kind: ApprovalKind,
    /** What is asked, in one line: "Run the test suite". */
    val title: String,
    /** The detail: the command itself, the path written. */
    val detail: String?,
    val options: List<ApprovalOption>,
)

enum class ApprovalKind { SHELL_COMMAND, FILE_WRITE, OTHER }

/** One way to answer, carrying the intent Orca's `respondToApproval` takes. */
data class ApprovalOption(val id: String, val label: String, val intent: ApprovalIntent)

enum class ApprovalIntent { ALLOW_ONCE, ALLOW_ALWAYS, REJECT_ONCE, REJECT_ALWAYS }

/** An approval in the conversation; [answeredWith] is null while it waits for the user. */
data class ApprovalItem(
    /** The item's id in the conversation: what `OrcaClient.respondToApproval` addresses. */
    override val id: String,
    override val at: Long,
    val approval: Approval,
    val answeredWith: ApprovalIntent?,
) : ConversationItem

/** A question the agent asks, with its options; [answeredWith] is null while it waits. */
data class QuestionItem(
    override val id: String,
    override val at: Long,
    val question: String,
    val options: List<String>,
    val answeredWith: String?,
) : ConversationItem

/**
 * What a conversation emits: the whole conversation at opening, then one item at a time. A streamed
 * message arrives piece by piece under its own id, so the view model replaces the item it holds.
 */
sealed interface ConversationEvent {
    data class Snapshot(val items: List<ConversationItem>) : ConversationEvent
    data class Item(val item: ConversationItem) : ConversationEvent

    /** An item the host took away, by its id: a compaction tombstone (docs/PROTOCOL.md section 7). */
    data class Removed(val itemId: String) : ConversationEvent
}
