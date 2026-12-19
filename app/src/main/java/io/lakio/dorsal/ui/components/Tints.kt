package io.lakio.dorsal.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * The tint a semantic colour takes in the theme on screen: the light scheme reads the mid tone, the
 * dark scheme the brighter one, so the label beside it keeps its contrast in both (docs/SPEC.md
 * "Accessibility": a state is never told by colour alone, and a mid tone on a dark surface falls
 * under the contrast the light surface gives the same colour). The check reads the scheme the
 * screens actually draw into, so a forced dark theme on a light system counts as dark.
 */
@Composable
fun themeTint(light: Color, dark: Color): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) dark else light
