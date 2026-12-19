package io.lakio.dorsal.ui.dashboard

import androidx.compose.ui.graphics.Color

/** The project's badge colour — Orca's "#RRGGBB" — as a Compose colour with full alpha. The
 * snapshot cache is a file boundary: a colour that will not parse stands the neutral grey the
 * remote parser falls back to (`NEUTRAL_COLOR`), never a crash (R-1.6 review). */
internal fun projectColor(hex: String): Color {
    val rgb = hex.removePrefix("#").toLongOrNull(radix = 16) ?: return Color(0xFF737373)
    return Color(0xFF000000 or rgb)
}
