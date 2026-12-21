package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.ChangeStatus
import io.lakio.dorsal.domain.ConnectionState
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The git writes of the remote client (R-2.5): the changes flow over the live shapes the probe of
// 2026-12-20 recorded — entries with added/removed and their area, git.diff answering the two
// contents the patch is built from — and the commit's stage-then-commit-then-push. Driven against
// the in-process fake Orca server with the shared harness. Robolectric because the client logs
// through android.util.Log.
@RunWith(RobolectricTestRunner::class)
class RemoteOrcaClientGitWritesTest {

    @get:Rule
    val logs = RecordedLogsRule()

    @Test
    fun `the changes flow reads git status and git diff per file`() {
        // The live shapes of 2026-12-20, sanitized in the fixture: the entries carry their counts
        // under added/removed and their staging area, and git.diff answers the two contents the
        // patch is built from (R-2.5). The fake answers one result per method, so the test reads
        // the params the client sent beside the answer.
        val (server, client, scope) = harness(loadRecordings())
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val changes = withTimeout(TIMEOUT_MS) { client.changes("w1").first() }
                assertEquals(2, changes.size)
                assertEquals("src/a.kt", changes[0].path)
                assertEquals(ChangeStatus.MODIFIED, changes[0].status)
                assertEquals(2, changes[0].additions)
                assertEquals(1, changes[0].deletions)
                assertEquals("@@ -1,3 +1,3 @@\n one\n-two\n+TWO\n three\n", changes[0].patch)
                assertEquals("src/new.txt", changes[1].path)
                assertEquals(ChangeStatus.ADDED, changes[1].status)
                assertEquals(3, changes[1].additions)
                assertEquals(0, changes[1].deletions)
                val params = checkNotNull(server.lastParams("git.diff"))
                assertEquals("w1", params["worktree"]?.jsonPrimitive?.content)
                assertEquals("src/new.txt", params["filePath"]?.jsonPrimitive?.content)
                assertEquals("false", params["staged"]?.jsonPrimitive?.content)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a staged rename reads its diff with the old path and staged true`() {
        val recordings = loadRecordings() + mapOf(
            "git.status" to gitStatusWith(
                JsonObject(
                    mapOf(
                        "path" to JsonPrimitive("src/b.kt"),
                        "status" to JsonPrimitive("renamed"),
                        "area" to JsonPrimitive("staged"),
                        "oldPath" to JsonPrimitive("src/a.kt"),
                        "added" to JsonPrimitive(1),
                        "removed" to JsonPrimitive(1),
                    )
                )
            ),
            "git.diff" to textDiff("one\n", "two\n"),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val changes = withTimeout(TIMEOUT_MS) { client.changes("w1").first() }
                assertEquals(ChangeStatus.RENAMED, changes.single().status)
                assertEquals("src/a.kt", changes.single().oldPath)
                val params = checkNotNull(server.lastParams("git.diff"))
                assertEquals("src/b.kt", params["filePath"]?.jsonPrimitive?.content)
                assertEquals("true", params["staged"]?.jsonPrimitive?.content)
                assertEquals("src/a.kt", params["oldPath"]?.jsonPrimitive?.content)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a copied status reads as copied`() {
        val recordings = loadRecordings() + mapOf(
            "git.status" to gitStatusWith(
                JsonObject(
                    mapOf(
                        "path" to JsonPrimitive("src/copy.kt"),
                        "status" to JsonPrimitive("copied"),
                        "area" to JsonPrimitive("unstaged"),
                        "oldPath" to JsonPrimitive("src/original.kt"),
                        "added" to JsonPrimitive(4),
                    )
                )
            ),
            "git.diff" to textDiff("one\n", "two\n"),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val changes = withTimeout(TIMEOUT_MS) { client.changes("w1").first() }
                assertEquals(ChangeStatus.COPIED, changes.single().status)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a binary diff leaves the file listed without a patch`() {
        val recordings = loadRecordings() + mapOf(
            "git.status" to gitStatusWith(
                JsonObject(
                    mapOf(
                        "path" to JsonPrimitive("logo.png"),
                        "status" to JsonPrimitive("modified"),
                        "area" to JsonPrimitive("unstaged"),
                    )
                )
            ),
            "git.diff" to JsonObject(
                mapOf(
                    "kind" to JsonPrimitive("binary"),
                    "originalContent" to JsonPrimitive("iVBORw0KGgo="),
                    "modifiedContent" to JsonPrimitive("iVBORw0KGgoAAA="),
                    "isImage" to JsonPrimitive(true),
                    "mimeType" to JsonPrimitive("image/png"),
                )
            ),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val changes = withTimeout(TIMEOUT_MS) { client.changes("w1").first() }
                assertEquals(1, changes.size)
                assertEquals("", changes.single().patch)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a refused diff leaves the file listed without a patch and the flow survives`() {
        // The fake refuses an unrecorded method, which is the RPC error the containment reads:
        // one file's diff failing must not end the list, and both files must still be asked for.
        val (server, client, scope) = harness(loadRecordings() - "git.diff")
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val changes = withTimeout(TIMEOUT_MS) { client.changes("w1").first() }
                assertEquals(2, changes.size)
                assertEquals("", changes[0].patch)
                assertEquals("", changes[1].patch)
                assertEquals(2, server.requestCount("git.diff"))
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a status the host could not read still lists its entries`() {
        val recordings = loadRecordings() + mapOf(
            "git.status" to JsonObject(
                mapOf(
                    "entries" to JsonArray(
                        listOf(
                            JsonObject(
                                mapOf(
                                    "path" to JsonPrimitive("src/a.kt"),
                                    "status" to JsonPrimitive("modified"),
                                    "area" to JsonPrimitive("unstaged"),
                                    "added" to JsonPrimitive(1),
                                    "removed" to JsonPrimitive(0),
                                )
                            )
                        )
                    ),
                    "conflictOperation" to JsonPrimitive("unknown"),
                    "readError" to JsonPrimitive("fatal: not a git repository"),
                )
            ),
            "git.diff" to textDiff("one\n", "two\n"),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val changes = withTimeout(TIMEOUT_MS) { client.changes("w1").first() }
                // readError is the host's own failure reading status: its entries are not a clean
                // tree, and the file it lists is read as any other.
                assertEquals(1, changes.size)
                assertEquals("src/a.kt", changes.single().path)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `an unknown diff kind leaves the file listed without a patch`() {
        val recordings = loadRecordings() + mapOf(
            "git.status" to gitStatusWith(
                JsonObject(
                    mapOf(
                        "path" to JsonPrimitive("src/a.kt"),
                        "status" to JsonPrimitive("modified"),
                        "area" to JsonPrimitive("unstaged"),
                    )
                )
            ),
            "git.diff" to JsonObject(mapOf("kind" to JsonPrimitive("weird"))),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val changes = withTimeout(TIMEOUT_MS) { client.changes("w1").first() }
                assertEquals(1, changes.size)
                assertEquals("", changes.single().patch)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `a text diff without one of its contents reads the missing side as empty`() {
        val recordings = loadRecordings() + mapOf(
            "git.status" to gitStatusWith(
                JsonObject(
                    mapOf(
                        "path" to JsonPrimitive("src/a.kt"),
                        "status" to JsonPrimitive("modified"),
                        "area" to JsonPrimitive("unstaged"),
                    )
                )
            ),
            "git.diff" to JsonObject(
                mapOf(
                    "kind" to JsonPrimitive("text"),
                    "originalContent" to JsonPrimitive("one\n"),
                )
            ),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                val changes = withTimeout(TIMEOUT_MS) { client.changes("w1").first() }
                assertEquals("@@ -1 +0,0 @@\n-one\n", changes.single().patch)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    @Test
    fun `the commit stages the changed files, commits and pushes`() {
        val recordings = loadRecordings() + mapOf(
            "git.status" to gitStatusWith(
                JsonObject(mapOf("path" to JsonPrimitive("src/a.kt"), "status" to JsonPrimitive("modified")))
            ),
            "git.stage" to JsonObject(emptyMap()),
            "git.commit" to JsonObject(emptyMap()),
            "git.push" to JsonObject(emptyMap()),
        )
        val (server, client, scope) = harness(recordings)
        try {
            val collected = scope.launch { client.snapshot.collect {} }
            runBlocking {
                withTimeout(TIMEOUT_MS) { client.connection.first { it.state == ConnectionState.CONNECTED } }
                client.commitAndPush("w1", "the message")
                assertEquals(1, server.requestCount("git.stage"))
                assertEquals(1, server.requestCount("git.commit"))
                assertEquals(1, server.requestCount("git.push"))
                assertEquals("the message", server.lastParams("git.commit")?.get("message")?.jsonPrimitive?.content)
            }
            collected.cancel()
        } finally {
            scope.cancel()
            server.stop()
        }
    }

    // One git.status answer carrying the given entries, and one text git.diff answer carrying the
    // two contents: the live shapes of R-2.5, for the tests that script their own worktree.
    private fun gitStatusWith(vararg entries: JsonObject): JsonObject =
        JsonObject(
            mapOf(
                "entries" to JsonArray(entries.toList()),
                "conflictOperation" to JsonPrimitive("unknown"),
            )
        )

    private fun textDiff(original: String, modified: String): JsonObject =
        JsonObject(
            mapOf(
                "kind" to JsonPrimitive("text"),
                "originalContent" to JsonPrimitive(original),
                "modifiedContent" to JsonPrimitive(modified),
                "originalIsBinary" to JsonPrimitive(false),
                "modifiedIsBinary" to JsonPrimitive(false),
            )
        )
}
