package dev.eve.assistant.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object EveColors {
    val Bg = Color(0xFFFAF9F9)
    val Line = Color(0xFFD9D8D8)
    val UserBubble = Color(0xFFEFEEEE)
    val Accent = Color(0xFFA1D1FC)
    val AccentSoft = Color(0xFFE3F1FE)
    val Card = Color(0xFFFFFFFF)
    val Text = Color(0xFF1F1F1F)
    val SubText = Color(0xFF6B6B6B)
    val Error = Color(0xFFC0392B)
}

private val scheme = lightColorScheme(
    primary = EveColors.Accent,
    onPrimary = EveColors.Text,
    primaryContainer = EveColors.AccentSoft,
    onPrimaryContainer = EveColors.Text,
    secondary = EveColors.SubText,
    secondaryContainer = EveColors.AccentSoft,
    onSecondaryContainer = EveColors.Text,
    background = EveColors.Bg,
    onBackground = EveColors.Text,
    surface = EveColors.Bg,
    onSurface = EveColors.Text,
    surfaceVariant = EveColors.UserBubble,
    onSurfaceVariant = EveColors.SubText,
    surfaceContainer = EveColors.Bg,
    surfaceContainerLow = EveColors.Bg,
    surfaceContainerHigh = EveColors.Card,
    outline = EveColors.Line,
    outlineVariant = EveColors.Line,
    error = EveColors.Error,
    errorContainer = Color(0xFFFBE9E7),
)

private val type = Typography(
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
)

/** 라이트 전용 고정 색. */
@Composable
fun EveTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = type, content = content)
}
