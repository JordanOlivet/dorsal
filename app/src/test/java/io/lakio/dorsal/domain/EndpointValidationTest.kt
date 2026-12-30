package io.lakio.dorsal.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/**
 * The endpoint format the settings' editor validates with (docs/PROTOCOL.md): the addresses Orca
 * pairs and Dorsal dials, and the near-misses the boundary must refuse.
 */
class EndpointValidationTest {

    @ParameterizedTest
    @MethodSource("endpoints")
    fun `the endpoint format admits what Dorsal dials and refuses the rest`(
        endpoint: String,
        expected: Boolean,
    ) {
        assertEquals(expected, isValidEndpoint(endpoint))
    }

    private companion object {

        @JvmStatic
        fun endpoints(): List<Arguments> =
            listOf(
                // The addresses Orca pairs on: a LAN or tailnet ws://, a TLS wss://, with or without
                // an explicit port.
                arguments("ws://100.64.0.5:6768", expected = true),
                arguments("wss://100.64.0.5:6768", expected = true),
                arguments("wss://orca.example.com", expected = true),
                // A scheme that is not WebSocket, an address with no scheme, a host-less URI, a
                // non-numeric port and text that will not parse: all refused.
                arguments("http://100.64.0.5:6768", expected = false),
                arguments("100.64.0.5:6768", expected = false),
                arguments("ws://", expected = false),
                arguments("ws://host:abc", expected = false),
                arguments("not an endpoint", expected = false),
                arguments("", expected = false),
                // A host in front of the real one, and an address no dialog can hold.
                arguments("ws://100.64.0.5:6768@evil.example", expected = false),
                arguments("ws://evil.example/" + "a".repeat(300), expected = false),
                // Accents and direction marks can draw over the host or reorder it on screen.
                arguments("ws://evil.example/a\u0301\u202E", expected = false),
            )

        private fun arguments(endpoint: String, expected: Boolean): Arguments =
            Arguments.of(endpoint, expected)
    }
}
