package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.ApprovalIntent
import io.lakio.dorsal.domain.ConversationItem
import io.lakio.dorsal.domain.DiffItem
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.Role
import io.lakio.dorsal.domain.ToolCall
import io.lakio.dorsal.domain.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// The journal parse (E.7b): the hand-written shapes of docs/PROTOCOL.md section 7 (the D.7
// decision), one test per rendered variant, the skipped ones and the bounded payloads.

class JournalParsingTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val logs = mutableListOf<String>()

    private fun parse(bodyText: String): ConversationItem? =
        parseRenderItem(json.parseToJsonElement(bodyText).jsonObject, "wt-1", "s1") { logs += it }

    @Test
    fun `a user and an assistant message become messages`() {
        val user = parse(
            """{"itemId":"i1","revision":1,"sequence":1,"observedAt":1000,"body":{"kind":"message","role":"user","blocks":[{"type":"text","text":"Fix the tests"}]}}"""
        )
        assertEquals(Message("i1", 1000L, Role.USER, "Fix the tests"), user)
        val assistant = parse(
            """{"itemId":"i2","revision":1,"sequence":1,"observedAt":1000,"body":{"kind":"message","role":"assistant","blocks":[{"type":"text","text":"On it."},{"type":"text","text":"Done."}]}}"""
        )
        assertEquals(Message("i2", 1000L, Role.ASSISTANT, "On it.\nDone."), assistant)
    }

    @Test
    fun `a tool call carries its name, input, output and state`() {
        val call = parse(
            """{"itemId":"i3","revision":3,"sequence":3,"observedAt":3000,"body":{"kind":"tool-call","name":"Bash","input":{"command":"uv run pytest"},"state":"completed","output":{"head":"4 passed","byteLength":8,"digest":"d","truncated":false}}}"""
        ) as ToolCall
        assertEquals("i3", call.id)
        assertEquals(3000L, call.at)
        assertEquals("Bash", call.name)
        assertEquals("uv run pytest", call.input)
        assertEquals("4 passed", call.output)
        assertEquals(ToolStatus.SUCCEEDED, call.status)
    }

    @Test
    fun `a running tool call has no output yet`() {
        val call = parse(
            """{"itemId":"i3","revision":1,"sequence":1,"observedAt":1,"body":{"kind":"tool-call","name":"Edit","input":{"file_path":"a.kt"},"state":"running"}}"""
        ) as ToolCall
        assertNull(call.output)
        assertEquals(ToolStatus.RUNNING, call.status)
        assertEquals("a.kt", call.input)
    }

    @Test
    fun `a diff becomes a diff item of the agent's worktree`() {
        val diff = parse(
            """{"itemId":"i4","revision":1,"sequence":1,"observedAt":9,"body":{"kind":"diff","path":"src/a.kt","patch":{"head":"@@ -1 +1 @@\n-old\n+new","byteLength":20,"digest":"d","truncated":false}}}"""
        ) as DiffItem
        assertEquals("wt-1", diff.change.worktreeId)
        assertEquals("src/a.kt", diff.change.path)
        assertEquals(1, diff.change.additions)
        assertEquals(1, diff.change.deletions)
        assertTrue(diff.change.patch.startsWith("@@"))
    }

    @Test
    fun `an approval carries its options and its pending state`() {
        val approval = parse(
            """{"itemId":"i5","revision":1,"sequence":1,"observedAt":5,"body":{"kind":"approval","title":"Run pytest","detail":"uv run pytest","toolName":"Bash","options":[{"id":"o1","label":"Allow once","intent":"allow_once"},{"id":"o2","label":"Reject","intent":"reject_once"}],"resolution":{"state":"pending","selectedOptionId":null,"resolvedBy":null,"resolvedAt":null}}}"""
        )
        val item = approval!!
        assertEquals("Run pytest", (item as io.lakio.dorsal.domain.ApprovalItem).approval.title)
        assertEquals(2, item.approval.options.size)
        assertEquals(ApprovalIntent.ALLOW_ONCE, item.approval.options[0].intent)
        assertNull(item.answeredWith)
    }

    @Test
    fun `a resolved approval answers with the intent of its option`() {
        val item = parse(
            """{"itemId":"i5","revision":2,"sequence":1,"observedAt":5,"body":{"kind":"approval","title":"Run","options":[{"id":"o1","label":"Allow once","intent":"allow_once"},{"id":"o2","label":"Reject","intent":"reject_once"}],"resolution":{"state":"resolved","selectedOptionId":"o2","resolvedBy":"dev","resolvedAt":9}}}"""
        ) as io.lakio.dorsal.domain.ApprovalItem
        assertEquals(ApprovalIntent.REJECT_ONCE, item.answeredWith)
    }

    @Test
    fun `a question carries its options and answers with the chosen label`() {
        val pending = parse(
            """{"itemId":"i6","revision":1,"sequence":1,"observedAt":6,"body":{"kind":"question","question":"Which branch?","options":[{"id":"q1","label":"main"},{"id":"q2","label":"dev"}],"resolution":{"state":"pending","selectedOptionId":null,"resolvedBy":null,"resolvedAt":null}}}"""
        ) as io.lakio.dorsal.domain.QuestionItem
        assertEquals(listOf("main", "dev"), pending.options)
        assertNull(pending.answeredWith)
        val answered = parse(
            """{"itemId":"i6","revision":2,"sequence":1,"observedAt":6,"body":{"kind":"question","question":"Which branch?","options":[{"id":"q1","label":"main"},{"id":"q2","label":"dev"}],"resolution":{"state":"resolved","selectedOptionId":"q2","resolvedBy":"dev","resolvedAt":9}}}"""
        ) as io.lakio.dorsal.domain.QuestionItem
        assertEquals("dev", answered.answeredWith)
    }

    @Test
    fun `the status, turn and unknown bodies are skipped`() {
        assertNull(parse("""{"itemId":"i7","revision":1,"sequence":1,"observedAt":7,"body":{"kind":"status","text":"compacting"}}"""))
        assertNull(parse("""{"itemId":"i8","revision":1,"sequence":1,"observedAt":8,"body":{"kind":"turn","state":"running"}}"""))
        assertNull(parse("""{"itemId":"i9","revision":1,"sequence":1,"observedAt":9,"body":{"kind":"something-new"}}"""))
        assertTrue(logs.isNotEmpty())
    }
}
