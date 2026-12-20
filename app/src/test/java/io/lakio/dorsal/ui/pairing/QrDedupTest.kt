package io.lakio.dorsal.ui.pairing

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// The scan's dedup (R-1.6 review): a repeated QR fires once when its pair held, and fires again
// when it did not — the retry the sheet offers is not dead.
class QrDedupTest {

    @Test
    fun `a distinct text fires and a repeated one is suppressed once it paired`() {
        val dedup = QrDedup()
        assertTrue(dedup.accepted("offer-a"))
        assertTrue(dedup.accepted("offer-b"))
        dedup.settle("offer-b", paired = true)
        assertFalse(dedup.accepted("offer-b"))
    }

    @Test
    fun `a text whose pair failed fires again`() {
        val dedup = QrDedup()
        assertTrue(dedup.accepted("offer-a"))
        dedup.settle("offer-a", paired = false)
        assertTrue(dedup.accepted("offer-a"))
    }
}
