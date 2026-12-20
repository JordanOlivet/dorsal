package io.lakio.dorsal.ui.dashboard

import android.util.Log
import androidx.compose.ui.graphics.Color

/** The project's badge colour — Orca's "#RRGGBB" — as a Compose colour with full alpha. The
 * snapshot cache is a file boundary: a colour that will not parse stands the neutral grey the
 * remote parser falls back to, logged, never a crash and never silent (R-1.6 review). */
internal fun projectColor(hex: String): Color {
    val rgb = hex.removePrefix("#").takeIf { it.length == 6 }?.toLongOrNull(radix = 16)
    if (rgb == null) {
        Log.w(TAG, "the project colour $hex is not #RRGGBB; the neutral grey stands")
    }
    return Color(0xFF000000 or (rgb ?: NEUTRAL_RGB))
}

private const val TAG = "ProjectColors"
private const val NEUTRAL_RGB = 0x737373L
