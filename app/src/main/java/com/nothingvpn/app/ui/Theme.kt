package com.nothingvpn.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.nothingvpn.app.R

// Nothing Font 1 by Dmitriy Sychiov (OFL 1.1), Latin + Cyrillic
val NothingFont = FontFamily(
    Font(R.font.nothing_font, FontWeight.Normal)
)

val NothingBlack = Color(0xFF000000)
val NothingWhite = Color(0xFFFFFFFF)
val NothingGray = Color(0xFF9A9A9A)
val NothingDarkGray = Color(0xFF1A1A1A)
val NothingMidGray = Color(0xFF2A2A2A)
val NothingRed = Color(0xFFD71921)
val NothingRedDim = Color(0xFF5A1215)

private val scheme = darkColorScheme(
    primary = NothingRed,
    onPrimary = NothingWhite,
    background = NothingBlack,
    onBackground = NothingWhite,
    surface = NothingDarkGray,
    onSurface = NothingWhite,
    secondary = NothingGray,
    outline = NothingMidGray
)

@Composable
fun NothingVpnTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = scheme,
        content = content
    )
}
