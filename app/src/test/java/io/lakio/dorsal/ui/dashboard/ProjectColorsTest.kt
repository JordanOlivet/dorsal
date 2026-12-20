package io.lakio.dorsal.ui.dashboard

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// The snapshot cache is a file boundary (R-1.6 review): a colour of another length than #RRGGBB
// stands the neutral grey instead of parsing to a wrong one in silence.
@RunWith(RobolectricTestRunner::class)
class ProjectColorsTest {

    @Test
    fun `a six digit hex parses`() {
        assertEquals(Color(0xFF1A2B3C), projectColor("#1A2B3C"))
    }

    @Test
    fun `a hex of another length stands the neutral grey`() {
        assertEquals(Color(0xFF737373), projectColor("#1234567"))
        assertEquals(Color(0xFF737373), projectColor("#1234"))
    }
}
