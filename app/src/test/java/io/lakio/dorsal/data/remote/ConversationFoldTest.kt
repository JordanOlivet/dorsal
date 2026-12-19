package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.ConversationEvent
import io.lakio.dorsal.domain.Message
import io.lakio.dorsal.domain.Role
import io.lakio.dorsal.domain.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// The fold (E.7b): the hand-written subscribe frames of docs/PROTOCOL.md section 7 (the D.7
// decision) — snapshot, batch, reset, end and the error frame — into ConversationEvents.

class ConversationFoldTest {

    private val fold = ConversationFold()

    private fun apply(frame: String): List<ConversationEvent> =
        fold.apply(frame, "s1", "wt-1")

    @Test
    fun `a snapshot replaces the conversation`() {
        val events = apply(
            """{"type":"snapshot","sessionId":"s1","fence":3,"page":{"sessionId":"s1","epoch":"e1","direction":"tail","items":[{"itemId":"i1","revision":1,"sequence":1,"observedAt":1000,"body":{"kind":"message","role":"user","blocks":[{"type":"text","text":"Fix the tests"}]}},{"itemId":"i2","revision":1,"sequence":2,"observedAt":2000,"body":{"kind":"message","role":"assistant","blocks":[{"type":"text","text":"On it."}]}}],"window":{"oldest":null,"newest":null,"nextCursor":{}},"hasOlder":false,"hasNewer":false}}"""
        )
        assertEquals(1, events.size)
        val snapshot = events[0] as ConversationEvent.Snapshot
        assertEquals(
            listOf(Message("i1", 1000L, Role.USER, "Fix the tests"), Message("i2", 2000L, Role.ASSISTANT, "On it.")),
            snapshot.items,
        )
        assertEquals(1, fold.revisions["i1"])
    }

    @Test
    fun `a batch upserts its items and removes the tombstoned ones`() {
        apply(
            """{"type":"snapshot","sessionId":"s1","fence":3,"page":{"sessionId":"s1","epoch":"e1","direction":"tail","items":[{"itemId":"i1","revision":1,"sequence":1,"observedAt":1000,"body":{"kind":"message","role":"user","blocks":[{"type":"text","text":"One"}]}},{"itemId":"i2","revision":1,"sequence":2,"observedAt":2000,"body":{"kind":"message","role":"user","blocks":[{"type":"text","text":"Two"}]}}],"window":{"oldest":null,"newest":null,"nextCursor":{}},"hasOlder":false,"hasNewer":false}}"""
        )
        val events = apply(
            """{"type":"batch","sessionId":"s1","batch":{"cursor":{},"items":[{"itemId":"i2","revision":2,"sequence":2,"observedAt":2500,"body":{"kind":"message","role":"assistant","blocks":[{"type":"text","text":"Two, revised"}]}}],"removedItemIds":["i1"],"submissions":[]}}"""
        )
        assertEquals(2, events.size)
        val updated = events[0] as ConversationEvent.Item
        assertEquals(Message("i2", 2500L, Role.ASSISTANT, "Two, revised"), updated.item)
        assertEquals(ConversationEvent.Removed("i1"), events[1])
        assertEquals(2, fold.revisions["i2"])
        assertEquals(1, fold.items.size) // i1 gone, i2 revised, nothing else
    }

    @Test
    fun `a reset replaces the conversation like a snapshot`() {
        apply(
            """{"type":"snapshot","sessionId":"s1","fence":1,"page":{"sessionId":"s1","epoch":"e1","direction":"tail","items":[{"itemId":"i1","revision":1,"sequence":1,"observedAt":1,"body":{"kind":"message","role":"user","blocks":[{"type":"text","text":"Old"}]}}],"window":{"oldest":null,"newest":null,"nextCursor":{}},"hasOlder":false,"hasNewer":false}}"""
        )
        val events = apply(
            """{"type":"reset","sessionId":"s1","reset":"journal_gap","fence":2,"page":{"sessionId":"s1","epoch":"e1","direction":"tail","items":[{"itemId":"i3","revision":1,"sequence":1,"observedAt":2,"body":{"kind":"tool-call","name":"Bash","input":{"command":"ls"},"state":"running"}}],"window":{"oldest":null,"newest":null,"nextCursor":{}},"hasOlder":false,"hasNewer":false}}"""
        )
        val snapshot = events[0] as ConversationEvent.Snapshot
        assertEquals(1, snapshot.items.size)
        assertEquals("Bash", (snapshot.items[0] as ToolCall).name)
    }

    @Test
    fun `a reset forgets the question options of the items it no longer holds`() {
        apply(
            """{"type":"snapshot","sessionId":"s1","fence":1,"page":{"sessionId":"s1","epoch":"e1","direction":"tail","items":[{"itemId":"q1","revision":1,"sequence":1,"observedAt":1,"body":{"kind":"question","question":"Which branch?","options":[{"id":"opt-main","label":"main"},{"id":"opt-dev","label":"dev"}],"resolution":{"state":"pending","selectedOptionId":null,"resolvedBy":null,"resolvedAt":null}}}],"window":{"oldest":null,"newest":null,"nextCursor":{}},"hasOlder":false,"hasNewer":false}}"""
        )
        assertEquals("opt-main", fold.questionOptionId("q1", "main"))
        apply(
            """{"type":"reset","sessionId":"s1","reset":"journal_gap","fence":2,"page":{"sessionId":"s1","epoch":"e1","direction":"tail","items":[],"window":{"oldest":null,"newest":null,"nextCursor":{}},"hasOlder":false,"hasNewer":false}}"""
        )
        // The item is gone: the answer packs as free text, never the stale option id.
        assertEquals("main", fold.questionOptionId("q1", "main"))
    }

    @Test
    fun `a batch removal forgets the question options of the item it removes`() {
        apply(
            """{"type":"snapshot","sessionId":"s1","fence":1,"page":{"sessionId":"s1","epoch":"e1","direction":"tail","items":[{"itemId":"q9","revision":1,"sequence":1,"observedAt":1,"body":{"kind":"question","question":"Which branch?","options":[{"id":"opt-main","label":"main"},{"id":"opt-dev","label":"dev"}],"resolution":{"state":"pending","selectedOptionId":null,"resolvedBy":null,"resolvedAt":null}}}],"window":{"oldest":null,"newest":null,"nextCursor":{}},"hasOlder":false,"hasNewer":false}}"""
        )
        assertEquals("opt-main", fold.questionOptionId("q9", "main"))
        apply(
            """{"type":"batch","sessionId":"s1","batch":{"cursor":{},"items":[],"removedItemIds":["q9"],"submissions":[]}}"""
        )
        assertEquals("main", fold.questionOptionId("q9", "main"))
    }

    @Test
    fun `an end frame ends the fold`() {
        assertFalse(fold.ended)
        apply("""{"type":"end"}""")
        assertTrue(fold.ended)
    }

    @Test
    fun `an error frame fails the fold with the host's words`() {
        val error = assertThrows(OrcaRemoteException::class.java) {
            apply("""{"type":"error","error":{"code":"agent_session_not_found","message":"no such session"}}""")
        }
        assertTrue(error.message!!.contains("no such session"))
    }
}
