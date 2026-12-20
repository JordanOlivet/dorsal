package io.lakio.dorsal.data.remote

import io.lakio.dorsal.domain.ModelOption
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

// The `agentSession.modelCatalog` result union (docs/PROTOCOL.md section 7), read into the models
// the launch offers. The settled branch — an origin of "probe" or "live-session" — maps its rows;
// every other branch (an "unknown" origin, an unavailable answer, a listing still running) yields
// no models, and the caller logs what the host answered. The rows are read at the boundary: one
// without an id cannot be selected and is skipped, one without a label shows its id. The union's
// flags (listingInProgress, waitExpired) do not block a read: a provisional row is a model the
// host listed, and the waiting read settles it.
internal fun parseModelCatalog(result: JsonObject): List<ModelOption> {
    val origin = result.string("origin")
    if (origin != "probe" && origin != "live-session") return emptyList()
    val rows = result["models"] as? JsonArray ?: return emptyList()
    return rows.mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        val id = row.string("id") ?: return@mapNotNull null
        ModelOption(id, row.string("label") ?: id)
    }
}

// What the host answered for a catalog that lists no model, for the log: the unavailable reason,
// the origin, or the flags a provisional answer carries — a fallback never hides its failure.
internal fun describeCatalog(result: JsonObject): String {
    result["unavailable"]?.jsonObject?.string("reason")?.let { return "unavailable $it" }
    val origin = result.string("origin") ?: return "no origin"
    val flags = buildList {
        if (result.boolean("listingInProgress") == true) add("listing in progress")
        if (result.boolean("waitExpired") == true) add("wait expired")
    }
    return if (flags.isEmpty()) "origin $origin" else "origin $origin, ${flags.joinToString(" and ")}"
}
