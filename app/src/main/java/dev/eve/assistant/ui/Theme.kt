package dev.eve.assistant.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Typography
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
 * 흑 6 : 백 3 : 회 1. 바탕은 순흑, 그 위에 그래파이트 면을 한 겹.
 * 흰색은 '사용자의 말'과 '누르는 것'에만: 내 말풍선, 주 버튼, 보내기. 그래서 화면에서 흰 덩어리가 곧 행동이다.
 * 회색은 선과 보조 글자뿐. 하늘색(Accent)은 빌레의 상징: 보내기·듣는 중에만.
 */
object EveColors {
    val Bg = Color(0xFF000000)
    val BgTop = Color(0xFF161616)
    val Line = Color(0xFF2A2A2A)
    /** 입력칸·꺼진 스위치·선택 칸의 테두리. 바탕과 3:1을 넘어야 눈에 띈다. */
    val ControlLine = Color(0xFF6E6E6E)
    val Card = Color(0xFF121212)
    /** 사용자 말풍선: 흰 면 + 검은 글자. */
    val UserBubble = Color(0xFFF5F5F2)
    val OnUserBubble = Color(0xFF000000)
    val AccentSoft = Card
    /** 빌레의 상징색. 보내기·듣는 중 같은 극소수 포인트와, 비교 레포트에서 오른쪽 대상을 가리킬 때만. */
    val Accent = Color(0xFFA1D1FC)
    val Text = Color(0xFFF5F5F2)
    val SubText = Color(0xFF8A8A8A)
    val Error = Color(0xFFE0675A)
    val Muted = Color(0xFF1E1E1E)
}

/** 화면 바탕: 순흑 위로 위쪽에서만 아주 옅은 빛이 떨어진다. */
val EveBgBrush = Brush.verticalGradient(
    0f to EveColors.BgTop,
    0.35f to Color(0xFF050505),
    1f to EveColors.Bg,
)

/** 주 버튼: 흰 면 + 검은 글자. 화면의 흰 30%를 담당. */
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
        modifier = modifier.alpha(if (enabled) 1f else 0.4f),
        enabled = enabled,
        shape = shape,
        colors = ButtonDefaults.buttonColors(
            containerColor = EveColors.Text,
            contentColor = EveColors.Bg,
            disabledContainerColor = EveColors.Text,
            disabledContentColor = EveColors.Bg,
        ),
        content = content,
    )
}

/** 보조 버튼: 검은 면 + 얇은 흰 테두리. */
@Composable
fun EveOutlineButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(shape)
            .border(1.dp, EveColors.Text.copy(alpha = 0.55f), shape),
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
    secondaryContainer = EveColors.Muted,
    onSecondaryContainer = EveColors.Text,
    background = EveColors.Bg,
    onBackground = EveColors.Text,
    surface = EveColors.Bg,
    onSurface = EveColors.Text,
    surfaceVariant = EveColors.Muted,
    onSurfaceVariant = EveColors.SubText,
    surfaceContainer = EveColors.Card,
    surfaceContainerLow = EveColors.Bg,
    surfaceContainerHigh = EveColors.Card,
    surfaceContainerHighest = EveColors.Muted,
    outline = EveColors.ControlLine,
    outlineVariant = EveColors.Line,
    error = EveColors.Error,
    errorContainer = EveColors.Card,
)

/** 큰 글자는 가늘고 촘촘하게, 작은 글자는 단단하게: 대비로 고급감을 낸다. */
private val type = Typography(
    displaySmall = TextStyle(fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.8).sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 25.sp, letterSpacing = (-0.1).sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.4).sp),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleSmall = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    labelLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
)

/** 다크 전용 고정 색. */
@Composable
fun EveTheme(content: @Composable () -> Unit) {
    // 투명 Surface 위에선 기본 글자색이 검정이 돼 안 보인다: 앱 전체 기본 글자색을 흰색으로.
    MaterialTheme(colorScheme = scheme, typography = type) {
        CompositionLocalProvider(LocalContentColor provides EveColors.Text, content = content)
    }
}
