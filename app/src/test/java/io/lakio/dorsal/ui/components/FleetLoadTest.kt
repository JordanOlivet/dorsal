package io.lakio.dorsal.ui.components

import io.lakio.dorsal.domain.Connection
import io.lakio.dorsal.domain.ConnectionState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The fold the screens read before their first data (R-1.6, N.6): loading until the fleet arrives,
 * the error when the host failed and nothing loaded, the fleet itself otherwise. */
class FleetLoadTest {

    @Test
    fun `the first snapshot received ends the loading`() {
        assertEquals(FleetLoad(loading = false, error = null), fleetLoad(true, Connection(ConnectionState.CONNECTING)))
    }

    @Test
    fun `connecting without data loads`() {
        assertEquals(FleetLoad(loading = true, error = null), fleetLoad(false, Connection(ConnectionState.CONNECTING)))
        assertEquals(FleetLoad(loading = true, error = null), fleetLoad(false, Connection(ConnectionState.RECONNECTING)))
    }

    @Test
    fun `a failed host without data is the error`() {
        assertEquals(FleetLoad(loading = false, error = "host down"), fleetLoad(false, Connection(ConnectionState.FAILED, "host down")))
    }

    @Test
    fun `a failed host without a reason says so`() {
        assertEquals(
            FleetLoad(loading = false, error = "the host could not be reached"),
            fleetLoad(false, Connection(ConnectionState.FAILED)),
        )
    }

    @Test
    fun `a failed host with data stands the fleet it holds`() {
        assertEquals(FleetLoad(loading = false, error = null), fleetLoad(true, Connection(ConnectionState.FAILED, "host down")))
    }
}
