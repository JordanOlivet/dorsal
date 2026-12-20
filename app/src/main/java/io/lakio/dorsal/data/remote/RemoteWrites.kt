package io.lakio.dorsal.data.remote

import android.util.Log
import io.lakio.dorsal.domain.ChangeStatus
import io.lakio.dorsal.domain.FileChange
import io.lakio.dorsal.domain.FleetSnapshot
import io.lakio.dorsal.domain.buildPatch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The git and project side of the remote writes (docs/PROTOCOL.md section 7): the changes a
// worktree shows, the discards, the commit and the push, the merge, and the project writes. The
// agent writes stay on the client: they read the conversation folds and the terminal panes.
internal class RemoteWrites(
    private val host: RemoteConnection,
    private val fleet: () -> FleetSnapshot?,
) {

    // The changes of a worktree (E.7d, R-2.5): git.status reads the files with their line counts
    // (added/removed, under includeLineStats), git.diff the two contents of each file, and
    // buildPatch makes the patch text the screen parses. A status the host could not read says so
    // in readError, and its entries are not a clean tree; a file whose diff fails stays listed
    // without a patch, logged — one unreadable file must not end the list.
    fun changes(worktreeId: String): Flow<List<FileChange>> = flow {
        val status = host.call("git.status", worktreeParams(worktreeId, lineStats = true))
        status.string("readError")?.let {
            Log.w(TAG, "git.status for $worktreeId could not be read: $it; its entries are not a clean tree")
        }
        val entries = statusEntries(status, worktreeId)
        emit(
            entries.mapNotNull { entry ->
                val path = entry.string("path") ?: return@mapNotNull null
                FileChange(
                    worktreeId = worktreeId,
                    path = path,
                    oldPath = entry.string("oldPath"),
                    status = changeStatus(entry.string("status"), path),
                    additions = entry.long("added")?.toInt() ?: 0,
                    deletions = entry.long("removed")?.toInt() ?: 0,
                    patch = diffOf(worktreeId, entry),
                )
            }
        )
    }

    // The discards (E.7d): git.discard takes one file, so the worktree's changes go one by one.
    suspend fun discardChanges(worktreeId: String) {
        for (path in changedPaths(worktreeId)) {
            host.call("git.discard", fileParams(worktreeId, path))
        }
    }

    // The commit and push (E.7d): Orca's commit takes the staged set, so the changed files are
    // staged first, then committed, then pushed.
    suspend fun commitAndPush(worktreeId: String, message: String) {
        for (path in changedPaths(worktreeId)) {
            host.call("git.stage", fileParams(worktreeId, path))
        }
        host.call("git.commit", JsonObject(mapOf("worktree" to JsonPrimitive(worktreeId), "message" to JsonPrimitive(message))))
        host.call("git.push", worktreeParams(worktreeId))
    }

    // The merge (E.7d): the worktree's linked pull request, merged by its number in its project.
    // The merge method is the squash the phone flow uses; it stays "not verified" (D.7).
    suspend fun mergePullRequest(worktreeId: String) {
        val snapshot = fleet() ?: throw OrcaRemoteException("the fleet is not folded yet")
        val worktree = snapshot.worktrees.singleOrNull { it.id == worktreeId }
            ?: throw OrcaRemoteException("the worktree $worktreeId is not in the fleet")
        val pullRequest = worktree.linkedPullRequest
            ?: throw OrcaRemoteException("the worktree $worktreeId carries no pull request")
        host.call(
            "github.mergePR",
            JsonObject(
                mapOf(
                    "repo" to JsonPrimitive(worktree.projectId),
                    "prNumber" to JsonPrimitive(pullRequest.number),
                    "method" to JsonPrimitive("squash"),
                )
            )
        )
    }

    // The clone (E.7d): the host names its default parent, the clone lands there, and the answer
    // names the repo. The parent's shape stays "not verified" (D.7).
    suspend fun cloneProject(url: String): String {
        val places = host.call("repo.defaultCreateParent")
        val destination = places.string("defaultParent")
            ?: throw OrcaRemoteException("the host named no default clone parent")
        val result = host.call("repo.clone", JsonObject(mapOf("url" to JsonPrimitive(url), "destination" to JsonPrimitive(destination))))
        return repoIdOf(result, "repo.clone")
    }

    // The folder opening (E.7d): the host's own add, its answer naming the repo.
    suspend fun addProjectFolder(path: String): String {
        val result = host.call("repo.add", JsonObject(mapOf("path" to JsonPrimitive(path))))
        return repoIdOf(result, "repo.add")
    }

    // The project writes (E.7d): repo.update carries the display name, the base ref and the
    // visibility, and the hide reads as Orca's archive (docs/SPEC.md, screen 10).
    suspend fun renameProject(projectId: String, name: String) {
        host.call("repo.update", repoUpdate(projectId, JsonObject(mapOf("displayName" to JsonPrimitive(name)))))
    }

    suspend fun setProjectHidden(projectId: String, hidden: Boolean) {
        // hiddenAt is Orca's project-hidden flag (repo-types.ts: when the user hid the project from
        // the sidebar); hiding stamps it with now, showing clears it to null. externalWorktreeVisibility
        // is a different thing — whether worktrees Orca did not create show — and using it here and in
        // parseProjects dropped active projects from the dashboard (R-1.6 device run).
        val hiddenAt = if (hidden) JsonPrimitive(System.currentTimeMillis()) else JsonNull
        host.call(
            "repo.update",
            repoUpdate(projectId, JsonObject(mapOf("hiddenAt" to hiddenAt)))
        )
    }

    suspend fun setProjectBaseBranch(projectId: String, branch: String) {
        host.call("repo.update", repoUpdate(projectId, JsonObject(mapOf("worktreeBaseRef" to JsonPrimitive(branch)))))
    }

    private fun repoUpdate(projectId: String, updates: JsonObject): JsonObject =
        JsonObject(mapOf("repo" to JsonPrimitive(projectId), "updates" to updates))

    private fun repoIdOf(result: JsonObject, method: String): String =
        (result["repo"] as? JsonObject)?.string("id") ?: result.string("id")
            ?: throw OrcaRemoteException("$method named no repo")

    private fun worktreeParams(worktreeId: String, lineStats: Boolean = false): JsonObject =
        JsonObject(
            buildMap {
                put("worktree", JsonPrimitive(worktreeId))
                if (lineStats) put("includeLineStats", JsonPrimitive(true))
            }
        )

    private fun fileParams(worktreeId: String, path: String): JsonObject =
        JsonObject(mapOf("worktree" to JsonPrimitive(worktreeId), "filePath" to JsonPrimitive(path)))

    // The files git.status lists (R-2.5: the container is entries, probed live on 2026-12-20),
    // logged when the answer carries none — a host that answers differently reads as no changes.
    private suspend fun changedPaths(worktreeId: String): List<String> =
        statusEntries(host.call("git.status", worktreeParams(worktreeId)), worktreeId)
            .mapNotNull { it.string("path") }

    private fun statusEntries(status: JsonObject, worktreeId: String): List<JsonObject> {
        val entries = status["entries"] as? JsonArray
        if (entries == null) {
            Log.w(TAG, "git.status for $worktreeId carried no entries array; the worktree reads as unchanged")
            return emptyList()
        }
        return entries.mapNotNull { it as? JsonObject }
    }

    // The patch of one file (R-2.5): git.diff answers no patch but the two contents of a text
    // file — the entry's staging area picks the side, and a staged rename carries its old path —
    // and buildPatch makes the text the screen parses. A binary file or a refused diff leaves the
    // patch empty, logged with what the host answered.
    private suspend fun diffOf(worktreeId: String, entry: JsonObject): String {
        val path = entry.string("path") ?: return ""
        val staged = entry.string("area") == "staged"
        val params = buildMap {
            put("worktree", JsonPrimitive(worktreeId))
            put("filePath", JsonPrimitive(path))
            put("staged", JsonPrimitive(staged))
            if (staged) entry.string("oldPath")?.let { put("oldPath", JsonPrimitive(it)) }
        }
        val diff = try {
            host.call("git.diff", JsonObject(params))
        } catch (error: OrcaRemoteException) {
            Log.w(TAG, "the diff of $path in $worktreeId could not be read; its patch stays empty", error)
            return ""
        }
        return when (val kind = diff.string("kind")) {
            "text" -> {
                val original = diff.string("originalContent")
                val modified = diff.string("modifiedContent")
                if (original == null || modified == null) {
                    Log.w(TAG, "the text diff of $path in $worktreeId carried no content; the missing side reads as empty")
                }
                buildPatch(original ?: "", modified ?: "")
            }
            "binary" -> {
                Log.w(TAG, "the diff of $path in $worktreeId is binary; no text patch")
                ""
            }
            else -> {
                Log.w(TAG, "the diff of $path in $worktreeId carried the unknown kind '$kind'; no text patch")
                ""
            }
        }
    }

    private fun changeStatus(status: String?, path: String): ChangeStatus = when (status) {
        "added", "untracked" -> ChangeStatus.ADDED
        "deleted" -> ChangeStatus.DELETED
        "renamed" -> ChangeStatus.RENAMED
        "copied" -> ChangeStatus.COPIED
        "modified" -> ChangeStatus.MODIFIED
        else -> {
            Log.w(TAG, "the file $path carried the unknown status '$status'; it reads as modified")
            ChangeStatus.MODIFIED
        }
    }

    private companion object {
        const val TAG = "RemoteWrites"
    }
}
