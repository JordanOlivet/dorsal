package io.lakio.dorsal.data.remote

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// The mutation envelope (E.7c): the canonicalization and the fingerprint, pinned by the vectors
// computed from the Orca sources' algorithm (the D.7 decision: hand-written, "not verified"
// against the live host until a probe records it).

class MutationEnvelopeTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `the canonical form sorts the keys and stays compact`() {
        val value = json.parseToJsonElement("""{"b":1,"a":{"d":true,"c":"x"}}""").jsonObject
        assertEquals("""{"a":{"c":"x","d":true},"b":1}""", canonicalize(value))
    }

    @Test
    fun `the canonical form escapes as JavaScript does`() {
        val value = json.parseToJsonElement("""{"t":"a\"b\\c\nd"}""").jsonObject
        assertEquals("""{"t":"a\"b\\c\nd"}""", canonicalize(value))
    }

    @Test
    fun `the send fingerprint matches the vector`() {
        val fields = json.parseToJsonElement(
            """{"body":{"kind":"message","role":"user","blocks":[{"type":"text","text":"hi"}]}}"""
        ).jsonObject
        assertEquals(
            "cb444eff2ae3eacf6af762bce389426e3052dd4a8d9e993ca4665d26c20ec132",
            payloadFingerprint("agentSession.send", "s1", fields),
        )
    }

    @Test
    fun `the cancel fingerprint of empty fields matches the vector`() {
        assertEquals(
            "f5028fc7bfa54130a4caa7b3f24c18b02121d1a7e31b1fe5522a53f137f19107",
            payloadFingerprint("agentSession.cancel", "s1", JsonObject(emptyMap())),
        )
    }

    @Test
    fun `the params carry the envelope beside the fields`() {
        val fields = JsonObject(mapOf("itemId" to JsonPrimitive("i1")))
        val params = mutationParams("agentSession.cancel", "s1", "op-1", 7, fields)
        val envelope = checkNotNull(params["envelope"]).jsonObject
        assertEquals("s1", envelope["sessionId"]?.let { (it as JsonPrimitive).content })
        assertEquals("op-1", envelope["clientOperationId"]?.let { (it as JsonPrimitive).content })
        assertEquals("7", envelope["expectedRuntimeFence"]?.let { (it as JsonPrimitive).content })
        assertTrue((envelope["payloadFingerprint"]?.let { (it as JsonPrimitive).content })?.matches(FINGERPRINT) == true)
        assertEquals("i1", params["itemId"]?.let { (it as JsonPrimitive).content })
    }

    @Test
    fun `a null fence travels as JSON null`() {
        val params = mutationParams("agentSession.cancel", "s1", "op-1", null, JsonObject(emptyMap()))
        val envelope = checkNotNull(params["envelope"]).jsonObject
        assertTrue(envelope["expectedRuntimeFence"] is kotlinx.serialization.json.JsonNull)
    }

    private companion object {
        val FINGERPRINT = Regex("^[0-9a-f]{64}$")
    }
}
