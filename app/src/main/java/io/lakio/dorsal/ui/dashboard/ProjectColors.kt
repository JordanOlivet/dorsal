package io.lakio.dorsal.ui.dashboard

import androidx.compose.ui.graphics.Color

/** The project's badge colour — Orca's "#RRGGBB" — as a Compose colour with full alpha. */
internal fun projectColor(hex: String): Color {
    val rgb = hex.removePrefix("#").toLong(radix = 16)
    return Color(0xFF000000 or rgb)
}
