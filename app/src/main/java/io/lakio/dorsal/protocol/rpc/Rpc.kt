package io.lakio.dorsal.protocol.rpc

import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

// The RPC envelope as Dorsal speaks it (docs/PROTOCOL.md section 4): a request carries a unique id,
// the method and its params; a response reuses the id with ok, a result or an error. Responses are
// parsed leniently — unknown fields are ignored, the rule of section 5 — while a malformed response
// is null, never a crash.

private val LENIENT_JSON = Json { ignoreUnknownKeys = true }

@Serializable
data class RpcRequest(val id: String, val method: String, val params: JsonObject = JsonObject(emptyMap()))

@Serializable
data class RpcError(val code: String, val message: String, val data: JsonObject? = null)

@Serializable
data class RpcResponse(
    val id: String,
    val ok: Boolean,
    val result: JsonObject? = null,
    val error: RpcError? = null,
    val streaming: Boolean = false
)

fun encodeRequest(id: String, method: String, params: JsonObject): String =
    LENIENT_JSON.encodeToString(RpcRequest(id, method, params))

fun parseResponse(text: String): RpcResponse? =
    runCatching { LENIENT_JSON.decodeFromString<RpcResponse>(text) }.getOrNull()

// Request ids are unique per connection: the correlator hands them out and the runner matches each
// response back to the waiter holding its id. The counter is atomic: in the remote client (R-1.5)
// several threads will ask for ids at once, and a duplicated id would pair a response with the
// wrong waiter.
class RpcCorrelator {
    private val issued = AtomicLong()

    fun nextRequestId(): String = "dorsal-${issued.getAndIncrement()}"
}
