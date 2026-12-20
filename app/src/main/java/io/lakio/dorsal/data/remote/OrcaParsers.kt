package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.Agent
import io.lakio.dorsal.domain.AgentKind
import io.lakio.dorsal.domain.AgentStates
import io.lakio.dorsal.domain.LinkedPullRequest
import io.lakio.dorsal.domain.OrcaAgentState
import io.lakio.dorsal.domain.Project
import io.lakio.dorsal.domain.RepoIcon
import io.lakio.dorsal.domain.Worktree
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

// Orca's answers into the Dorsal model (docs/PROTOCOL.md section 7): the listings are boundaries, so
// every field is read leniently and the values Dorsal validates are validated here — the badge
// colour and the repository URL the R-1.4 review left to this step. A value that will not parse is
// logged with the repo or agent it came from, never swallowed into a silent default.

private val COLOR = Regex("^#[0-9A-Fa-f]{6}$")
private val OWNER_REPO = Regex("^[^/]+/[^/]+$")

/** The projects of an instance, joined to the main branch each repo's main worktree carries. */
fun parseProjects(repos: JsonArray, mainBranches: Map<String, String>, log: (String) -> Unit): List<Project> =
    repos.map { element ->
        val repo = element.jsonObject
        val id = repo.string("id") ?: ""
        val color = repo.string("badgeColor")?.takeIf { COLOR.matches(it) } ?: run {
            log("repo $id carried no usable badgeColor; the neutral grey stands")
            NEUTRAL_COLOR
        }
        Project(
            id = id,
            name = repo.string("displayName") ?: id,
            ownerRepo = ownerRepoOf(repo),
            mainBranch = mainBranches[id] ?: "",
            color = color,
            icon = parseIcon(repo["repoIcon"]),
            pinned = false,
            // hiddenAt is Orca's project-hidden flag (repo-types.ts); externalWorktreeVisibility is
            // about the worktrees Orca did not create, not the project — reading it as hidden dropped
            // active projects from the dashboard (R-1.6 device run).
            hidden = repo.long("hiddenAt") != null,
        )
    }

// The repo entry carries no default-branch field (live, 2026-12-19): the project's main branch is the
// branch of its main worktree, refs/heads/ stripped.
fun mainBranchesOf(worktrees: JsonArray): Map<String, String> {
    val branches = mutableMapOf<String, String>()
    for (element in worktrees) {
        val worktree = element.jsonObject
        if (worktree.boolean("isMainWorktree") != true) continue
        val repoId = worktree.string("repoId") ?: continue
        val branch = worktree.string("branch")?.removePrefix("refs/heads/") ?: ""
        branches[repoId] = branch
    }
    return branches
}

fun parseWorktrees(worktrees: JsonArray): List<Worktree> =
    worktrees.map { element ->
        val worktree = element.jsonObject
        val id = worktree.string("id") ?: ""
        Worktree(
            id = id,
            // Orca's own projectId is a "repo:" or "github:" label; the repo id is what joins to a project.
            projectId = worktree.string("repoId") ?: "",
            branch = worktree.string("branch")?.removePrefix("refs/heads/") ?: "",
            path = worktree.string("path") ?: "",
            linkedPullRequest = parsePullRequest(worktree["linkedPR"]),
        )
    }

// The agents of an instance, joined to the terminal panes their `paneKey` names: a terminal agent's
// error and stopped states come from its pane's exit, since Orca reports only its four states and
// the seven Dorsal shows are mapped in the one pure function (docs/SPEC.md).
fun parseAgents(
    agents: JsonArray,
    panes: Map<String, TerminalPane> = emptyMap(),
    log: (String) -> Unit,
): List<Agent> =
    agents.map { element ->
        val agent = element.jsonObject
        val sessionId = agent.string("orcaSessionId") ?: ""
        val reported = agent.string("state")?.let { ORCA_STATES[it] } ?: run {
            log("agent $sessionId carried the unknown state '${agent.string("state")}'")
            null
        }
        val terminal = agent.string("kind") == "terminal"
        val paneKey = agent.string("paneKey")
        val pane = if (terminal) paneKey?.let { panes[it] } else null
        if (pane == null && paneKey != null) {
            // The join failed: the agent's writes have no handle to address, and its state keeps
            // what Orca reports. Saying so is the difference between a gap and a silent default.
            log("terminal agent $sessionId names the paneKey '$paneKey', which terminal.list does not carry")
        }
        val evidence = pane?.let { evidenceOf(it.exit) } ?: ExitEvidence.NONE
        Agent(
            sessionId = sessionId,
            worktreeId = agent.string("worktreeId") ?: "",
            kind = if (terminal) AgentKind.TERMINAL else AgentKind.CHAT,
            agentType = agent.string("agent") ?: "",
            model = agent.string("model"),
            title = agent.string("title") ?: "",
            state = AgentStates.dorsalState(
                reported,
                pendingApproval = false,
                endedInError = evidence == ExitEvidence.ERROR,
                interrupted = evidence == ExitEvidence.STOPPED,
            ),
            updatedAt = agent.long("updatedAt") ?: 0L,
            lastMessage = agent.string("lastAssistantMessage"),
        )
    }

private val ORCA_STATES = mapOf(
    "working" to OrcaAgentState.WORKING,
    "blocked" to OrcaAgentState.BLOCKED,
    "waiting" to OrcaAgentState.WAITING,
    "done" to OrcaAgentState.DONE,
)

private const val NEUTRAL_COLOR = "#737373"

// The GitHub owner/repo from the remote identity: the canonical key carries the host, the folder
// repos have none.
private fun ownerRepoOf(repo: JsonObject): String? {
    val canonicalKey = (repo["gitRemoteIdentity"] as? JsonObject)?.string("canonicalKey") ?: return null
    val withoutHost = canonicalKey.removePrefix("github.com/")
    return withoutHost.takeIf { OWNER_REPO.matches(it) }
}

private fun parseIcon(element: JsonElement?): RepoIcon? {
    val icon = element as? JsonObject ?: return null
    val type = icon.string("type") ?: return null
    val src = icon.string("src") ?: return null
    return RepoIcon(type, src)
}

private fun parsePullRequest(element: JsonElement?): LinkedPullRequest? {
    val pullRequest = element as? JsonObject ?: return null
    val number = pullRequest.long("number")?.toInt() ?: return null
    val url = pullRequest.string("url") ?: return null
    return LinkedPullRequest(number, url, pullRequest.string("title") ?: "")
}

// The lenient readers live in JsonReaders.kt, shared with the conversation fold.
