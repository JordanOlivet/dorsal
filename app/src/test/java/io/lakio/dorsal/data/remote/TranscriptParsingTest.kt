package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.ConversationItem
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.Role
import io.lakio.dorsal.domain.ToolCall
import io.lakio.dorsal.domain.ToolStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// The transcript of a terminal agent (docs/SPEC.md "Two kinds of agents"), read from the answer
// Orca gives on the live host of 2026-12-20: no entry carries an id or a timestamp, `state` is
// often absent, and a message can carry empty text with its tools.
class TranscriptParsingTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun answer(text: String) = json.parseToJsonElement(text).jsonObject

    @Test
    fun `the recorded exchange of the live host reads as its messages`() {
        // The answer `orca agent read` gave on 2026-12-20, its text kept as the host sent it.
        val result = answer(
            """{"orcaSessionId":"s1","kind":"terminal","agent":"claude","source":"transcript",
                "entries":[{"kind":"message","role":"assistant","text":"","tools":[{"name":"Bash"}]},
                           {"kind":"message","role":"assistant","text":"The suite is green."}],
                "limited":true}"""
        )
        val logs = mutableListOf<String>()
        val items = parseTranscript(result, "s1", 42L, logs::add)
        // The first entry has no text of its own: it renders as its tool call alone.
        assertEquals(2, items.size)
        val call = items[0] as ToolCall
        assertEquals("s1:0:0", call.id)
        assertEquals("Bash", call.name)
        assertEquals("", call.input)
        assertEquals(null, call.output)
        assertEquals(ToolStatus.RUNNING, call.status)
        val message = items[1] as Message
        assertEquals("s1:1", message.id)
        assertEquals(Role.ASSISTANT, message.role)
        assertEquals("The suite is green.", message.text)
        assertEquals(42L, message.at)
        assertTrue(logs.any { it.contains("limited") })
    }

    @Test
    fun `a user message keeps its role and a tool entry keeps its state`() {
        val result = answer(
            """{"source":"transcript","entries":[
                {"kind":"message","role":"user","text":"Fix the tests"},
                {"kind":"tool","name":"Edit","state":"completed"},
                {"kind":"tool","name":"Bash","state":"failed"}]}"""
        )
        val items = parseTranscript(result, "s1", 7L) { }
        assertEquals(Role.USER, (items[0] as Message).role)
        assertEquals(ToolStatus.SUCCEEDED, (items[1] as ToolCall).status)
        assertEquals(ToolStatus.FAILED, (items[2] as ToolCall).status)
        assertEquals("s1:1", items[1].id)
    }

    @Test
    fun `a prompt and an error read as the text the transcript carries`() {
        // The quick replies answer these with text sent to the terminal; the state of the agent
        // says which one waits, so the entry needs no option of its own (docs/SPEC.md, screen 6).
        val result = answer(
            """{"source":"transcript","entries":[
                {"kind":"approval","text":"Run the test suite?","pending":true},
                {"kind":"question","text":"Which branch?","pending":false},
                {"kind":"error","text":"the agent exited with code 1"}]}"""
        )
        val items = parseTranscript(result, "s1", 7L) { }
        assertEquals(3, items.size)
        assertTrue(items.all { it is Message })
        assertEquals("Run the test suite?", (items[0] as Message).text)
        assertEquals("the agent exited with code 1", (items[2] as Message).text)
    }

    @Test
    fun `an unknown kind logs and is skipped, and a chat source says so`() {
        val result = answer(
            """{"source":"chat","entries":[
                {"kind":"message","role":"assistant","text":"kept"},
                {"kind":"turn","text":"structure, not conversation"}]}"""
        )
        val logs = mutableListOf<String>()
        val items = parseTranscript(result, "s1", 7L, logs::add)
        assertEquals(1, items.size)
        assertEquals("kept", (items[0] as Message).text)
        assertEquals(2, logs.size)
        assertTrue(logs.any { it.contains("chat") })
        assertTrue(logs.any { it.contains("turn") })
    }

    @Test
    fun `an answer with no entries array is an empty conversation`() {
        val items = parseTranscript(answer("""{"source":"transcript"}"""), "s1", 7L) { }
        assertEquals(emptyList<ConversationItem>(), items)
    }
}
