package com.speakly.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val SpeaklyColors = lightColorScheme(
    primary = Color(0xFF2F6F62),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3EDE5),
    onPrimaryContainer = Color(0xFF0E3B32),
    secondary = Color(0xFFB26A3C),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE2CC),
    onSecondaryContainer = Color(0xFF4A2410),
    tertiary = Color(0xFF5B6B8C),
    background = Color(0xFFF8F5EF),
    onBackground = Color(0xFF1F2A27),
    surface = Color(0xFFFFFDF9),
    onSurface = Color(0xFF1F2A27),
    surfaceVariant = Color(0xFFEDE8DF),
    onSurfaceVariant = Color(0xFF4C5753),
    outline = Color(0xFFB9B3A8),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B)
)

private val SpeaklyTypography = Typography(
    headlineMedium = TextStyle(fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 34.sp),
    titleLarge = TextStyle(fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 24.sp),
    bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 23.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 18.sp)
)

private val SpeaklyShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp)
)

@Composable
fun SpeaklyTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SpeaklyColors,
        typography = SpeaklyTypography,
        shapes = SpeaklyShapes,
        content = content
    )
}
