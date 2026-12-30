package com.localmind.app.core.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Restrained One UI Technical geometry:
 * - Console / log blocks stay crisp (10.dp)
 * - Dialogs, bubbles & composer feel comfortable (18.dp)
 * - Grouped section cards use restrained One UI rounding (20.dp)
 */
val LocalMindShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(20.dp),
)
