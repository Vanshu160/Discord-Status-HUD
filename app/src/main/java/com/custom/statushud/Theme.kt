package com.custom.statushud

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** StatusHUD palette: deep HUD dark, blurple accents, neon-green live indicator. */
object Dc {
    val bg = Color(0xFF0B0E14)
    val card = Color(0xFF141923)
    val cardHigh = Color(0xFF1C2331)
    val popout = Color(0xFF10141D)
    val field = Color(0xFF0F131B)
    val divider = Color(0xFF252D3D)
    val text = Color(0xFFE8ECF4)
    val muted = Color(0xFFA3ACBF)
    val faint = Color(0xFF7A8499)
    val blurple = Color(0xFF5865F2)
    val link = Color(0xFF00A8FC)
    val button = Color(0xFF2A3142)
    val neon = Color(0xFF00E676)
    val online = Color(0xFF00E676)
    val idle = Color(0xFFFFB300)
    val dnd = Color(0xFFFF5252)
    val offline = Color(0xFF5C6578)

    fun statusColor(status: String): Color = when (status) {
        "online" -> online
        "idle" -> idle
        "dnd" -> dnd
        else -> offline
    }
}

@Composable
fun RpcTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Dc.blurple,
            onPrimary = Color.White,
            primaryContainer = Color(0xFF2F3896),
            onPrimaryContainer = Color.White,
            secondaryContainer = Color(0xFF263049),
            onSecondaryContainer = Dc.text,
            background = Dc.bg,
            onBackground = Dc.text,
            surface = Dc.bg,
            onSurface = Dc.text,
            onSurfaceVariant = Dc.muted,
            surfaceContainerLowest = Dc.bg,
            surfaceContainerLow = Dc.card,
            surfaceContainer = Dc.card,
            surfaceContainerHigh = Dc.cardHigh,
            surfaceContainerHighest = Dc.cardHigh,
            outline = Color(0xFF4A5369),
            outlineVariant = Dc.divider,
            error = Dc.dnd,
        ),
        content = content,
    )
}
