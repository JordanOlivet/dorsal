package io.lakio.dorsal.data.demo

import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.Approval
import io.lakio.dorsal.domain.ApprovalItem
import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ApprovalKind
import io.lakio.dorsal.domain.ApprovalOption
import io.lakio.dorsal.domain.ChangeStatus
import io.lakio.dorsal.domain.ConversationItem
import io.lakio.dorsal.domain.DiffItem
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.LinkedPullRequest
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.OrcaAgentState
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.QuestionItem
import io.lakio.dorsal.domain.Role
import io.lakio.dorsal.domain.ToolCall
import io.lakio.dorsal.domain.ToolStatus
import io.lakio.dorsal.domain.Worktree

// The demo's scripted fleet (docs/SPEC.md "Demo mode"): four credible projects in four languages, four
// agents each, chat and terminal agents in every state, conversations with tool calls, approvals,
// questions and diffs. The script holds what Orca would report — its four states and the signals around
// them — and never a Dorsal state: [io.lakio.dorsal.domain.AgentStates] maps it, so the demo and the
// remote client drive the same mapping and switching between them changes nothing above (R-1.1).
//
// The ids are readable rather than Orca's `uuid::path` shape: the model only asks for a string, and a
// readable id keeps the script and its tests legible. The timestamps are relative to the instant the
// fleet is built, so the dashboard's "time since" is believable whenever the app starts.

// Shared with the demo client, which places the agents' last change from the script's minutes ago.
internal const val MINUTE_MS = 60_000L

/** The demo fleet: its projects, its worktrees and the script of each agent. */
internal data class DemoFleet(
    val projects: List<Project>,
    val worktrees: List<Worktree>,
    val agents: List<AgentScript>,
)

/**
 * What the demo knows about one agent. [reported] is what Orca reports, null until the agent's first
 * report; the three last signals are the ones Dorsal derives a state from, their sources in Orca's
 * payloads being unconfirmed (docs/PROTOCOL.md section 8, R-1.5).
 */
internal data class AgentScript(
    val sessionId: String,
    val worktreeId: String,
    val kind: AgentKind,
    /** The agent CLI running it: "claude", "opencode", "codex". */
    val agentType: String,
    /** Orca reports no model for a terminal agent in `agent.list`, so the demo reports none either. */
    val model: String?,
    val title: String,
    val reported: OrcaAgentState?,
    val pendingApproval: Boolean = false,
    val endedInError: Boolean = false,
    val interrupted: Boolean = false,
    /** How long ago the agent last changed, in minutes. */
    val minutesAgo: Long,
    val lastMessage: String?,
    /** The conversation's items so far. */
    val items: List<ConversationItem>,
    /** The message the agent is writing: its text streams when the conversation opens. */
    val writing: Writing? = null,
)

/** A message being written: [itemId] is the item the pieces grow into. */
internal data class Writing(val itemId: String, val text: String)

internal fun demoFleet(now: Long): DemoFleet {
    fun ago(minutes: Long): Long = now - minutes * MINUTE_MS

    val projects = listOf(
        Project(
            id = "northwind-api",
            name = "northwind-api",
            ownerRepo = "harborline/northwind-api",
            mainBranch = "main",
            color = "#2E7D32",
            icon = null,
            pinned = true,
            hidden = false,
        ),
        Project(
            id = "atlas-web",
            name = "atlas-web",
            ownerRepo = "lumenworks/atlas-web",
            mainBranch = "main",
            color = "#1565C0",
            icon = null,
            pinned = false,
            hidden = false,
        ),
        Project(
            id = "quarry-cli",
            name = "quarry-cli",
            ownerRepo = "ferrolab/quarry-cli",
            mainBranch = "main",
            color = "#C62828",
            icon = null,
            pinned = false,
            hidden = false,
        ),
        Project(
            id = "pulse-pipeline",
            name = "pulse-pipeline",
            ownerRepo = "delta-metrics/pulse-pipeline",
            mainBranch = "main",
            color = "#6A1B9A",
            icon = null,
            pinned = false,
            hidden = false,
        ),
    )

    val worktrees = listOf(
        Worktree("nw-main", "northwind-api", "main", "/repos/northwind-api", null),
        Worktree("nw-booking", "northwind-api", "feat/booking-rules", "/repos/northwind-api-booking", linkedPullRequest(128, "Extract the booking rules", "https://github.com/harborline/northwind-api/pull/128")),
        Worktree("nw-tests", "northwind-api", "test/coverage", "/repos/northwind-api-tests", null),
        Worktree("aw-main", "atlas-web", "main", "/repos/atlas-web", null),
        Worktree("aw-dashboard", "atlas-web", "feat/dashboard", "/repos/atlas-web-dashboard", linkedPullRequest(64, "The dashboard layout", "https://github.com/lumenworks/atlas-web/pull/64")),
        Worktree("q-main", "quarry-cli", "main", "/repos/quarry-cli", null),
        Worktree("q-parse", "quarry-cli", "feat/parse-errors", "/repos/quarry-cli-parse", null),
        Worktree("pp-main", "pulse-pipeline", "main", "/repos/pulse-pipeline", null),
        Worktree("pp-window", "pulse-pipeline", "feat/windowing", "/repos/pulse-pipeline-window", null),
    )

    val agents = listOf(
        // northwind-api — the pinned project: one agent working, one blocked on an approval, one
        // waiting for a reply, one done with a diff to review.
        AgentScript(
            sessionId = "nw-a1",
            worktreeId = "nw-main",
            kind = AgentKind.TERMINAL,
            agentType = "claude",
            model = null,
            title = "Refactor the booking service",
            reported = OrcaAgentState.WORKING,
            minutesAgo = 2,
            lastMessage = "Extracting the booking rules into their own class",
            items = listOf(
                user("nw-a1-u1", ago(38), "Refactor the booking service and keep the tests green."),
                tool("nw-a1-t1", ago(36), "Bash", "./gradlew :app:test", "42 tests passed, 0 failed", ToolStatus.SUCCEEDED),
                said("nw-a1-a1", ago(34), "I will read BookingService.kt and its tests first, then extract the rules."),
                tool("nw-a1-t2", ago(30), "Edit", "src/main/kotlin/booking/BookingService.kt", "file updated", ToolStatus.SUCCEEDED),
            ),
            writing = Writing("nw-a1-live", "The rules are out of the service: BookingRules.kt holds the availability check and the cancellation window, and the service keeps its public API."),
        ),
        AgentScript(
            sessionId = "nw-a2",
            worktreeId = "nw-booking",
            kind = AgentKind.CHAT,
            agentType = "claude",
            model = "claude-sonnet-5-5",
            title = "Add the cancellation window",
            reported = OrcaAgentState.BLOCKED,
            pendingApproval = true,
            minutesAgo = 6,
            lastMessage = "I need your permission to run the migration.",
            items = listOf(
                user("nw-a2-u1", ago(25), "Add a cancellation window to the booking rules."),
                said("nw-a2-a1", ago(22), "I will add the window and a migration for the bookings already made."),
                tool("nw-a2-t1", ago(9), "Bash", "./gradlew :app:flywayMigrate", null, ToolStatus.RUNNING),
                approval("nw-a2-ap1", "nw-a2", ago(6), ApprovalKind.SHELL_COMMAND, "Run the Flyway migration", "./gradlew :app:flywayMigrate"),
            ),
        ),
        AgentScript(
            sessionId = "nw-a3",
            worktreeId = "nw-tests",
            kind = AgentKind.TERMINAL,
            agentType = "opencode",
            model = null,
            title = "Raise the coverage of the booking module",
            reported = OrcaAgentState.WAITING,
            minutesAgo = 11,
            lastMessage = "Which threshold do you want: 80% in the build, or tests only?",
            items = listOf(
                user("nw-a3-u1", ago(60), "Raise the coverage of the booking module above 80%."),
                tool("nw-a3-t1", ago(55), "Bash", "./gradlew :app:testCoverageReport", "coverage 71%", ToolStatus.SUCCEEDED),
                said("nw-a3-a1", ago(50), "The module sits at 71%. The tests I would add are the cancellation edge cases."),
                question("nw-a3-q1", ago(11), "Should I raise the threshold to 80% in the build, or only add tests?", listOf("Raise to 80%", "Add tests only")),
            ),
        ),
        AgentScript(
            sessionId = "nw-a4",
            worktreeId = "nw-main",
            kind = AgentKind.CHAT,
            agentType = "codex",
            model = "gpt-5.1-codex",
            title = "Document the booking API",
            reported = OrcaAgentState.DONE,
            minutesAgo = 180,
            lastMessage = "Done — the README documents the three endpoints.",
            items = listOf(
                user("nw-a4-u1", ago(240), "Document the booking API in the README."),
                diff("nw-a4-d1", "nw-main", ago(200), "README.md", ChangeStatus.MODIFIED, 5, 0, README_PATCH),
                said("nw-a4-a1", ago(180), "Done — the README documents the three endpoints and their error codes."),
            ),
        ),

        // atlas-web — one agent working on a pull request, one done, one that failed, one launched and
        // not yet reported.
        AgentScript(
            sessionId = "aw-a1",
            worktreeId = "aw-dashboard",
            kind = AgentKind.CHAT,
            agentType = "claude",
            model = "claude-opus-5-5",
            title = "Build the dashboard layout",
            reported = OrcaAgentState.WORKING,
            minutesAgo = 1,
            lastMessage = "Laying out the grid of project cards.",
            items = listOf(
                user("aw-a1-u1", ago(45), "Build the dashboard layout: a card per project, with its counters."),
                tool("aw-a1-t1", ago(40), "Bash", "npm run build", "built in 4.2s", ToolStatus.SUCCEEDED),
                said("aw-a1-a1", ago(12), "The grid is in place; I am styling the card headers now."),
            ),
            writing = Writing("aw-a1-live", "The cards take the project colour from its badge, and the counters sit under the name so the eye goes to the number that needs you first."),
        ),
        AgentScript(
            sessionId = "aw-a2",
            worktreeId = "aw-main",
            kind = AgentKind.TERMINAL,
            agentType = "claude",
            model = null,
            title = "Fix the flaky login test",
            reported = OrcaAgentState.DONE,
            minutesAgo = 95,
            lastMessage = "The test passes now; the flake was a timing race.",
            items = listOf(
                user("aw-a2-u1", ago(150), "The login test fails once a week. Fix it."),
                tool("aw-a2-t1", ago(140), "Bash", "npm test -- login", "1 failed, 12 passed", ToolStatus.FAILED),
                said("aw-a2-a1", ago(120), "The test asserts before the redirect lands. I will wait for the route instead."),
                diff("aw-a2-d1", "aw-main", ago(100), "src/login.test.ts", ChangeStatus.MODIFIED, 8, 2, LOGIN_TEST_PATCH),
                said("aw-a2-a2", ago(95), "Fixed: the test waits for the route, and it passed ten runs in a row."),
            ),
        ),
        AgentScript(
            sessionId = "aw-a3",
            worktreeId = "aw-main",
            kind = AgentKind.CHAT,
            agentType = "opencode",
            model = "gpt-5",
            title = "Upgrade the dependencies",
            reported = OrcaAgentState.WORKING,
            endedInError = true,
            minutesAgo = 40,
            lastMessage = "The upgrade failed: a peer dependency conflict.",
            items = listOf(
                user("aw-a3-u1", ago(70), "Upgrade the dependencies to their latest versions."),
                tool("aw-a3-t1", ago(50), "Bash", "npm install", "npm ERR while resolving peer dependencies", ToolStatus.FAILED),
                said("aw-a3-a1", ago(40), "The upgrade failed: react-calendar needs React 17 and the app is on 19. I stopped here."),
            ),
        ),
        AgentScript(
            sessionId = "aw-a4",
            worktreeId = "aw-dashboard",
            kind = AgentKind.TERMINAL,
            agentType = "codex",
            model = null,
            title = "Add the export button",
            reported = null,
            minutesAgo = 0,
            lastMessage = null,
            items = listOf(user("aw-a4-u1", ago(0), "Add an export button to the dashboard, CSV.")),
        ),

        // quarry-cli — one blocked without an approval, one working, one the user interrupted, one done.
        AgentScript(
            sessionId = "q-a1",
            worktreeId = "q-parse",
            kind = AgentKind.TERMINAL,
            agentType = "claude",
            model = null,
            title = "Improve the parse errors",
            reported = OrcaAgentState.BLOCKED,
            minutesAgo = 8,
            lastMessage = "Waiting for a reply: which error format do you want?",
            items = listOf(
                user("q-a1-u1", ago(90), "The parse errors are unreadable. Improve them."),
                tool("q-a1-t1", ago(80), "Bash", "cargo test --test parse", "3 failed", ToolStatus.FAILED),
                said("q-a1-a1", ago(8), "I can report the line and the column, or the whole offending span. Which one?"),
            ),
        ),
        AgentScript(
            sessionId = "q-a2",
            worktreeId = "q-main",
            kind = AgentKind.CHAT,
            agentType = "claude",
            model = "claude-sonnet-5-5",
            title = "Add the --json flag",
            reported = OrcaAgentState.WORKING,
            minutesAgo = 3,
            lastMessage = "Writing the JSON writer.",
            items = listOf(
                user("q-a2-u1", ago(30), "Add a --json flag to the quarry CLI."),
                said("q-a2-a1", ago(20), "I will add a serializer behind the flag and keep the text output as the default."),
            ),
            writing = Writing("q-a2-live", "The JSON writer is behind the flag: the text output stays the default, and the schema is documented in the man page."),
        ),
        AgentScript(
            sessionId = "q-a3",
            worktreeId = "q-main",
            kind = AgentKind.TERMINAL,
            agentType = "opencode",
            model = null,
            title = "Bench the parser",
            reported = OrcaAgentState.WORKING,
            interrupted = true,
            minutesAgo = 120,
            lastMessage = "Interrupted by the user.",
            items = listOf(
                user("q-a3-u1", ago(180), "Benchmark the parser on the sample corpus."),
                tool("q-a3-t1", ago(150), "Bash", "cargo bench --bench parse", null, ToolStatus.RUNNING),
                said("q-a3-a1", ago(120), "The benchmark is running; I will report the throughput."),
            ),
        ),
        AgentScript(
            sessionId = "q-a4",
            worktreeId = "q-parse",
            kind = AgentKind.CHAT,
            agentType = "codex",
            model = "gpt-5.1-codex",
            title = "Write the changelog",
            reported = OrcaAgentState.DONE,
            minutesAgo = 300,
            lastMessage = "The changelog is written for 0.4.0.",
            items = listOf(
                user("q-a4-u1", ago(360), "Write the changelog for 0.4.0."),
                diff("q-a4-d1", "q-parse", ago(320), "CHANGELOG.md", ChangeStatus.MODIFIED, 24, 1, CHANGELOG_PATCH),
                said("q-a4-a1", ago(300), "The changelog is written: the parse errors, the --json flag and the faster lexer."),
            ),
        ),

        // pulse-pipeline — one working, one done, one waiting for a reply, one launched and not yet
        // reported.
        AgentScript(
            sessionId = "pp-a1",
            worktreeId = "pp-window",
            kind = AgentKind.CHAT,
            agentType = "claude",
            model = "claude-opus-5-5",
            title = "Add the tumbling window",
            reported = OrcaAgentState.WORKING,
            minutesAgo = 4,
            lastMessage = "Implementing the window aggregation.",
            items = listOf(
                user("pp-a1-u1", ago(55), "Add a tumbling window to the aggregation stage."),
                tool("pp-a1-t1", ago(50), "Bash", "pytest tests/windowing", "6 passed", ToolStatus.SUCCEEDED),
                said("pp-a1-a1", ago(20), "The window closes on the minute boundary; I am writing the aggregation now."),
            ),
            writing = Writing("pp-a1-live", "The tumbling window closes on the minute boundary and emits the partial aggregates, so the late events land in the next window instead of being dropped."),
        ),
        AgentScript(
            sessionId = "pp-a2",
            worktreeId = "pp-main",
            kind = AgentKind.TERMINAL,
            agentType = "claude",
            model = null,
            title = "Speed up the ingestion",
            reported = OrcaAgentState.DONE,
            minutesAgo = 150,
            lastMessage = "Ingestion is three times faster.",
            items = listOf(
                user("pp-a2-u1", ago(220), "Ingestion is slow. Speed it up."),
                tool("pp-a2-t1", ago(200), "Bash", "python -m pulse.bench --ingest", "1200 events/s", ToolStatus.SUCCEEDED),
                said("pp-a2-a1", ago(180), "The batch size was one event per round trip. I will batch by 500."),
                diff("pp-a2-d1", "pp-main", ago(160), "pulse/ingest.py", ChangeStatus.MODIFIED, 31, 12, INGEST_PATCH),
                said("pp-a2-a2", ago(150), "Done: 3400 events/s, three times the before."),
            ),
        ),
        AgentScript(
            sessionId = "pp-a3",
            worktreeId = "pp-main",
            kind = AgentKind.CHAT,
            agentType = "opencode",
            model = "gpt-5",
            title = "Add a retry policy",
            reported = OrcaAgentState.WAITING,
            minutesAgo = 20,
            lastMessage = "Which backoff do you want: fixed, or exponential?",
            items = listOf(
                user("pp-a3-u1", ago(65), "Add a retry policy to the connector."),
                tool("pp-a3-t1", ago(60), "Bash", "pytest tests/connector", "14 passed", ToolStatus.SUCCEEDED),
                said("pp-a3-a1", ago(20), "The connector fails on a transient error. Which backoff do you want: fixed, or exponential?"),
            ),
        ),
        AgentScript(
            sessionId = "pp-a4",
            worktreeId = "pp-window",
            kind = AgentKind.CHAT,
            agentType = "codex",
            model = "gpt-5.1-codex",
            title = "Lint the pipeline",
            reported = null,
            minutesAgo = 0,
            lastMessage = null,
            items = listOf(user("pp-a4-u1", ago(0), "Lint the pipeline and fix what ruff reports.")),
        ),
    )

    return DemoFleet(projects = projects, worktrees = worktrees, agents = agents)
}

private fun user(id: String, at: Long, text: String): Message = Message(id, at, Role.USER, text)

private fun said(id: String, at: Long, text: String): Message = Message(id, at, Role.ASSISTANT, text)

private fun tool(id: String, at: Long, name: String, input: String, output: String?, status: ToolStatus): ToolCall =
    ToolCall(id, at, name, input, output, status)

private fun approval(id: String, sessionId: String, at: Long, kind: ApprovalKind, title: String, detail: String): ApprovalItem =
    ApprovalItem(
        id = id,
        at = at,
        approval = Approval(
            agentSessionId = sessionId,
            kind = kind,
            title = title,
            detail = detail,
            options = listOf(
                ApprovalOption("$id-allow-once", "Allow once", ApprovalIntent.ALLOW_ONCE),
                ApprovalOption("$id-allow-always", "Always allow", ApprovalIntent.ALLOW_ALWAYS),
                ApprovalOption("$id-reject", "Reject", ApprovalIntent.REJECT_ONCE),
                ApprovalOption("$id-reject-always", "Always reject", ApprovalIntent.REJECT_ALWAYS),
            ),
        ),
        answeredWith = null,
    )

private fun question(id: String, at: Long, question: String, options: List<String>): QuestionItem =
    QuestionItem(id, at, question, options, answeredWith = null)

private fun diff(id: String, worktreeId: String, at: Long, path: String, status: ChangeStatus, additions: Int, deletions: Int, patch: String): DiffItem =
    DiffItem(id, at, FileChange(worktreeId, path, null, status, additions, deletions, patch))

private fun linkedPullRequest(number: Int, title: String, url: String): LinkedPullRequest =
    LinkedPullRequest(number, url, title)

// The diffs the agents produced: short unified patches, the Changes screen parsing them at R-1.4.
// Every patch carries its "---/+++/@@" header: parseDiff opens a hunk on "@@" and would read a
// header-less patch as nothing at all. An empty context line carries its space — a bare empty
// line is not a line of a unified diff (R-2.5's review).
private val README_PATCH = """
    |--- a/README.md
    |+++ b/README.md
    |@@ -1,1 +1,6 @@
    | # Booking API
    |+## Endpoints
    |+
    |+- `GET /bookings` lists the bookings of a customer.
    |+- `POST /bookings` books a slot; it answers 409 when the slot is taken.
    |+- `DELETE /bookings/{id}` cancels inside the window, and 422 outside it.
""".trimMargin()

private val LOGIN_TEST_PATCH = """
    |--- a/src/login.test.ts
    |+++ b/src/login.test.ts
    |@@ -12,8 +12,14 @@ describe("login", () => {
    |-    expect(router.current).toBe("/dashboard");
    |+    await waitForRoute("/dashboard");
    |+async function waitForRoute(path: string) {
    |+    await page.waitForURL(`**${'$'}{path}`);
    |+}
""".trimMargin()

private val CHANGELOG_PATCH = """
    |--- a/CHANGELOG.md
    |+++ b/CHANGELOG.md
    |@@ -1,6 +1,29 @@
    |+## 0.4.0
    |+
    |+### Added
    |+
    |+- The --json flag on every command.
    |+
    |+### Fixed
    |+
    |+- The parse errors name the line and the column.
""".trimMargin()

private val INGEST_PATCH = """
    |--- a/pulse/ingest.py
    |+++ b/pulse/ingest.py
    |@@ -20,12 +20,31 @@ def ingest(events):
    |-    for event in events:
    |-        store.write(event)
    |+    for batch in batched(events, 500):
    |+        store.write_many(batch)
    |+
    |+def batched(events, size):
    |+    for index in range(0, len(events), size):
    |+        yield events[index:index + size]
""".trimMargin()
