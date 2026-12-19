package io.lakio.dorsal.data.remote

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// The lenient readers of Orca's answers: a field that is absent, null or of another kind reads as
// null, and the callers log what a null costs them (docs/PROTOCOL.md section 5: unknown fields
// ignored). Shared by the listings parsers and the conversation fold.

internal fun JsonObject.string(field: String): String? =
    (this[field] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.boolean(field: String): Boolean? =
    (this[field] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()

internal fun JsonObject.long(field: String): Long? =
    (this[field] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()
