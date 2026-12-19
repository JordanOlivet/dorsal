package io.lakio.dorsal.protocol.rpc

import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RpcTest {

    @Test
    fun `a request encodes its id method and params`() {
        val text = encodeRequest("dorsal-0", "repo.list", JsonObject(emptyMap()))
        assertTrue(text.contains("\"repo.list\""))
        assertTrue(text.contains("\"dorsal-0\""))
    }

    @Test
    fun `a response parses with its result and ignores unknown fields`() {
        val response = parseResponse("""{"id":"dorsal-0","ok":true,"result":{"agents":[]},"futureField":42}""")
        assertNotNull(response)
        assertEquals("dorsal-0", response!!.id)
        assertTrue(response.ok)
        assertEquals("[]", response.result!!.get("agents").toString())
    }

    @Test
    fun `an error response carries its code`() {
        val response = parseResponse("""{"id":"dorsal-1","ok":false,"error":{"code":"method_not_found","message":"no"}}""")
        assertNotNull(response)
        assertEquals("method_not_found", response!!.error!!.code)
    }

    @Test
    fun `a malformed response is null`() {
        assertNull(parseResponse("not json"))
    }

    @Test
    fun `the correlator hands out unique ids`() {
        val correlator = RpcCorrelator()
        assertEquals(10, (0 until 10).map { correlator.nextRequestId() }.toSet().size)
    }
}
