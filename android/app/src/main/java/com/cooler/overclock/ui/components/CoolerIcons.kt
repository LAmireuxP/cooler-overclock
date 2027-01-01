package com.cooler.overclock.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Small hand-drawn vector glyphs that the Miuix symbol set does not provide.
 * The Miuix library already has a Bluetooth symbol (`MiuixIcons.Symbol.Bluetooth`),
 * so it is used directly; only the overclock lightning bolt lives here.
 */
object CoolerIcons {
    /** Clean 24dp lightning bolt used by the overclock / freeze cards. */
    val Bolt: ImageVector by lazy {
        ImageVector.Builder(
            name = "CoolerBolt",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(13.2f, 1.8f)
                lineTo(4.2f, 13.4f)
                lineTo(10.4f, 13.4f)
                lineTo(9.3f, 22.2f)
                lineTo(19.8f, 9.4f)
                lineTo(13.4f, 9.4f)
                close()
            }
        }.build()
    }
}
