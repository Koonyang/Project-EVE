package dev.eve.assistant.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Typography
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 흑 6 : 백 3 : 회 1. 바탕·버튼은 검정 계열 그라데이션, 글자는 흰색, 선·보조 글자는 회색.
 * 하늘색(Accent)은 보내기·듣는 중처럼 극소수 포인트에만.
 */
object EveColors {
    val Bg = Color(0xFF0E0E10)
    val BgTop = Color(0xFF1B1B1E)
    val Line = Color(0xFF34343A)
    val Card = Color(0xFF1C1C20)
    val UserBubble = Color(0xFF26262B)
    val AccentSoft = Card
    val Accent = Color(0xFFA1D1FC)
    val Text = Color(0xFFF3F3F3)
    val SubText = Color(0xFF9A9AA0)
    val Error = Color(0xFFE5675A)
    val ButtonTop = Color(0xFF3A3A40)
    val ButtonBottom = Color(0xFF151518)
}

/** 화면 바탕: 위는 은은한 차콜, 아래로 갈수록 거의 검정. */
val EveBgBrush = Brush.verticalGradient(listOf(EveColors.BgTop, EveColors.Bg, EveColors.Bg))

private val buttonBrush = Brush.verticalGradient(listOf(EveColors.ButtonTop, EveColors.ButtonBottom))

/** 기본 버튼: 검정 계열 그라데이션 + 얇은 회색 테두리 + 흰 글자. */
@Composable
fun EveButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .background(buttonBrush, shape)
            .border(1.dp, EveColors.Line, shape),
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = EveColors.Text,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = EveColors.Text,
        ),
        content = content,
    )
}

private val scheme = darkColorScheme(
    primary = EveColors.Text,
    onPrimary = EveColors.Bg,
    primaryContainer = EveColors.Card,
    onPrimaryContainer = EveColors.Text,
    secondary = EveColors.SubText,
    secondaryContainer = EveColors.UserBubble,
    onSecondaryContainer = EveColors.Text,
    background = EveColors.Bg,
    onBackground = EveColors.Text,
    surface = EveColors.Bg,
    onSurface = EveColors.Text,
    surfaceVariant = EveColors.UserBubble,
    onSurfaceVariant = EveColors.SubText,
    surfaceContainer = EveColors.Card,
    surfaceContainerLow = EveColors.Bg,
    surfaceContainerHigh = EveColors.Card,
    surfaceContainerHighest = EveColors.UserBubble,
    outline = EveColors.Line,
    outlineVariant = EveColors.Line,
    error = EveColors.Error,
    errorContainer = EveColors.Card,
)

private val type = Typography(
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
)

/** 다크 전용 고정 색. */
@Composable
fun EveTheme(content: @Composable () -> Unit) {
    // 투명 Surface 위에선 기본 글자색이 검정이 돼 안 보인다: 앱 전체 기본 글자색을 흰색으로.
    MaterialTheme(colorScheme = scheme, typography = type) {
        CompositionLocalProvider(LocalContentColor provides EveColors.Text, content = content)
    }
}
