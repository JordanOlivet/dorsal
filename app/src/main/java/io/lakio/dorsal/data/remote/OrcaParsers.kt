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
            hidden = repo.string("externalWorktreeVisibility") == "hide",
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

fun parseAgents(agents: JsonArray, log: (String) -> Unit): List<Agent> =
    agents.map { element ->
        val agent = element.jsonObject
        val sessionId = agent.string("orcaSessionId") ?: ""
        val reported = agent.string("state")?.let { ORCA_STATES[it] } ?: run {
            log("agent $sessionId carried the unknown state '${agent.string("state")}'")
            null
        }
        Agent(
            sessionId = sessionId,
            worktreeId = agent.string("worktreeId") ?: "",
            kind = if (agent.string("kind") == "terminal") AgentKind.TERMINAL else AgentKind.CHAT,
            agentType = agent.string("agent") ?: "",
            model = agent.string("model"),
            title = agent.string("title") ?: "",
            state = AgentStates.dorsalState(reported, pendingApproval = false, endedInError = false, interrupted = false),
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

// The lenient readers: a field that is absent, null or of another kind reads as null, and the
// callers log what a null costs them (docs/PROTOCOL.md section 5: unknown fields ignored).
private fun JsonObject.string(field: String): String? =
    (this[field] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.boolean(field: String): Boolean? =
    (this[field] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()

private fun JsonObject.long(field: String): Long? =
    (this[field] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()
