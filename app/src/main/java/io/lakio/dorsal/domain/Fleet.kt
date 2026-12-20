package io.lakio.dorsal.domain

import kotlinx.serialization.Serializable

// The Dorsal model (docs/ARCHITECTURE.md "Data model", docs/SPEC.md "The Orca model, as Dorsal shows
// it"): an instance holds projects, a project holds worktrees, a worktree holds agents, an agent holds
// a conversation. Pure Kotlin, no Android import (ADR-006, guarded by LayerImportsTest). The fields
// follow the shapes Orca answers with, pinned by app/src/test/resources/spike/exchanges.jsonl, so
// switching from the demo to a paired Orca changes nothing above this layer.

/** A paired Orca host. Several can be saved; one is active at a time. */
@Serializable
data class Instance(
    val id: String,
    val name: String,
    /** The WebSocket endpoint, `ws://host:6768` on a LAN or a tailnet (docs/PROTOCOL.md). */
    val endpoint: String,
    /** The host's pinned public key, base64: the handshake validates it (docs/PROTOCOL.md). */
    val hostKey: String,
    /** The device id Orca named when the device registered its key; null until the pairing. */
    val deviceId: String?,
    val lastSeen: Long?,
)

/** A repo of an instance, with its badge colour and icon (Orca's `repo.list` entry). */
@Serializable
data class Project(
    val id: String,
    val name: String,
    /** The GitHub `owner/repo`; null for a folder Orca opened rather than a clone it made. */
    val ownerRepo: String?,
    val mainBranch: String,
    /** Orca's `badgeColor`, "#RRGGBB": the project's colour, reused by badges and notifications. */
    val color: String,
    /** Orca's `repoIcon`; null for a repo Orca has no icon for, which the UI covers with the colour. */
    val icon: RepoIcon?,
    // The two last are Dorsal-side preferences stored per instance (docs/ARCHITECTURE.md): pinned
    // projects come first in the selector, and hidden is Orca's "archive" — removing a project is not
    // open to mobile clients (docs/SPEC.md, screen 10).
    val pinned: Boolean,
    val hidden: Boolean,
)

/** Orca's `repoIcon`: an image the host serves. */
@Serializable
data class RepoIcon(val type: String, val src: String)

/** A worktree of a project, on its branch; carries its linked pull request when there is one. */
@Serializable
data class Worktree(
    val id: String,
    val projectId: String,
    val branch: String,
    val path: String,
    val linkedPullRequest: LinkedPullRequest?,
)

/** The pull request a worktree is linked to (Orca's `linkedPR`). */
@Serializable
data class LinkedPullRequest(val number: Int, val url: String, val title: String)

/** A chat agent has a structured conversation; a terminal agent has a transcript (docs/SPEC.md). */
enum class AgentKind { CHAT, TERMINAL }

/** Dorsal's agent states: Orca's four, plus the three Dorsal derives (docs/SPEC.md). */
enum class AgentState { PENDING, RUNNING, NEEDS_APPROVAL, NEEDS_REPLY, DONE, ERROR, STOPPED }

/**
 * Orca's four agent states, at the names Orca reports in `agent.list`. The live spike saw `working` and
 * `done` only; `blocked` and `waiting` come from docs/SPEC.md and docs/PROTOCOL.md.
 */
enum class OrcaAgentState { WORKING, BLOCKED, WAITING, DONE }

/** An agent of a worktree. Its [state] is Dorsal's, mapped by [AgentStates.dorsalState]. */
@Serializable
data class Agent(
    /** Orca's `orcaSessionId`: what the protocol addresses the agent by. */
    val sessionId: String,
    val worktreeId: String,
    val kind: AgentKind,
    /** The agent CLI running it — "claude", "opencode", "codex" — Orca's `agent` field. */
    val agentType: String,
    /** The model it runs; Orca reports none for a terminal agent in `agent.list`. */
    val model: String?,
    val title: String,
    val state: AgentState,
    /** Epoch millis of the last change, for the dashboard's "time since". */
    val updatedAt: Long,
    /** Orca's `lastAssistantMessage`: the dashboard's last message. */
    val lastMessage: String?,
)

/** The whole fleet at an instant: what the repository folds the events into (docs/ARCHITECTURE.md).
 * [stale] marks the fleet the snapshot cache stands in at the launch, or the last one a dropped
 * connection left: it is not the live fleet until the next fold (E.8). */
@Serializable
data class FleetSnapshot(
    val projects: List<Project>,
    val worktrees: List<Worktree>,
    val agents: List<Agent>,
    val stale: Boolean = false,
)

/** A file a worktree changed, with its unified diff (Orca's `git.status` and `git.diff`). */
data class FileChange(
    val worktreeId: String,
    val path: String,
    /** The previous path, for a rename. */
    val oldPath: String?,
    val status: ChangeStatus,
    val additions: Int,
    val deletions: Int,
    /** The diff as text; parsing it into lines and hunks is R-1.4's, with the Changes screen. */
    val patch: String,
)

/** The file statuses git.status answers, copied among them (R-2.5, git-status-types.ts). */
enum class ChangeStatus { ADDED, MODIFIED, DELETED, RENAMED, COPIED }
