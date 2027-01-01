package dev.eve.assistant.widget

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.unit.sp
import dev.eve.assistant.R
import dev.eve.assistant.ui.EveColors

/** 빌레의 검은 화면에 뜨는 글씨. 획이 고른 터미널풍 글꼴(Orbit, OFL)이고, 없는 글자는 폰의 글꼴로 나온다. 원본은 띄어쓰기가 너무 넓어 빈칸 너비만 글자의 0.3배로 줄였다. */
private val orbit = FontFamily(Font(R.font.orbit))

/** 글씨에도 눈처럼 하늘빛이 옅게 번진다. 굵기가 하나뿐이라 억지로 굵게 만들지 않고 크기로 구분한다. */
private fun lit(size: Float, line: Float, glow: Boolean = true) = TextStyle(
    fontFamily = orbit, fontSize = size.sp, lineHeight = line.sp, letterSpacing = (-0.3).sp, fontSynthesis = FontSynthesis.None,
    shadow = if (glow) Shadow(EveColors.Accent.copy(alpha = 0.55f), Offset.Zero, 14f) else null,
)

@Composable
internal fun ScreenType(content: @Composable () -> Unit) = MaterialTheme(
    typography = MaterialTheme.typography.copy(
        bodyMedium = lit(15f, 21f), titleSmall = lit(16f, 22f), titleLarge = lit(25f, 32f),
        labelLarge = lit(15f, 20f, glow = false), // 밝은 버튼 위에서는 빛이 때처럼 보인다
    ),
    content = content,
)
