package io.lakio.dorsal.data.remote

import java.security.MessageDigest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The mutation envelope Orca's structured writes carry (docs/PROTOCOL.md section 7): the session,
// the caller-minted operation id, the fence the conversation last saw and the fingerprint of the
// payload — a replay of the same id and fingerprint answers with the recorded outcome, a changed
// payload under one id conflicts. The fingerprint is the sha256 hex of the canonical JSON of the
// method, the session and the fields; the canonicalization matches JavaScript's JSON.stringify for
// the values Dorsal sends (sorted keys, compact, no undefined). Hand-written from the sources (the
// D.7 decision), "not verified" against the live host until a probe records it.

/** The canonical JSON of a value: sorted object keys, compact, JS string escaping. */
internal fun canonicalize(value: JsonElement?): String = when {
    value == null || value is JsonNull -> "null"
    value is JsonArray -> value.joinToString(",", "[", "]") { canonicalize(it) }
    value is JsonObject -> value.entries
        .sortedBy { it.key }
        .joinToString(",", "{", "}") { (key, entry) -> "\"${escape(key)}\":${canonicalize(entry)}" }
    value is JsonPrimitive -> if (value.isString) "\"${escape(value.content)}\"" else value.content
    else -> "null"
}

// The escapes JavaScript applies in JSON.stringify: the quote, the backslash and the control
// characters. The values Dorsal sends carry none of the rest.
private fun escape(text: String): String = buildString {
    for (char in text) {
        when {
            char == '"' -> append("\\\"")
            char == '\\' -> append("\\\\")
            char == '\n' -> append("\\n")
            char == '\r' -> append("\\r")
            char == '\t' -> append("\\t")
            char < ' ' -> append("\\u%04x".format(char.code))
            else -> append(char)
        }
    }
}

/** The payload fingerprint: the sha256 hex of the canonical JSON of the method, the session and the fields. */
internal fun payloadFingerprint(fingerprintMethod: String, sessionId: String, fields: JsonObject): String {
    val canonical = canonicalize(
        JsonObject(
            mapOf(
                "method" to JsonPrimitive(fingerprintMethod),
                "sessionId" to JsonPrimitive(sessionId),
                "fields" to fields,
            )
        )
    )
    val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

/** The params of one structured write: the envelope, then the fields beside it. */
internal fun mutationParams(
    fingerprintMethod: String,
    sessionId: String,
    clientOperationId: String,
    expectedRuntimeFence: Int?,
    fields: JsonObject,
): JsonObject = JsonObject(
    buildMap {
        put(
            "envelope",
            JsonObject(
                mapOf(
                    "sessionId" to JsonPrimitive(sessionId),
                    "clientOperationId" to JsonPrimitive(clientOperationId),
                    "expectedRuntimeFence" to (expectedRuntimeFence?.let { JsonPrimitive(it) } ?: JsonNull),
                    "payloadFingerprint" to JsonPrimitive(payloadFingerprint(fingerprintMethod, sessionId, fields)),
                )
            )
        )
        putAll(fields)
    }
)
