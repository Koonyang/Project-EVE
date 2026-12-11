package dev.eve.assistant.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.eve.assistant.EveApp

private val TABS = listOf("설정", "시작하기", "목소리", "업데이트")

/** 상단 ← 제목 줄. */
@Composable
fun SubTopBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(EveIcons.Back, contentDescription = "뒤로") }
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsHost(app: EveApp, tab: Int, onTab: (Int) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        SubTopBar("설정", onBack)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            TABS.forEachIndexed { i, label ->
                SegmentedButton(
                    selected = tab == i,
                    onClick = { onTab(i) },
                    shape = SegmentedButtonDefaults.itemShape(i, TABS.size),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = EveColors.AccentSoft,
                        activeContentColor = EveColors.Text,
                        activeBorderColor = EveColors.Line,
                        inactiveContainerColor = EveColors.Bg,
                        inactiveContentColor = EveColors.SubText,
                        inactiveBorderColor = EveColors.Line,
                    ),
                    icon = {},
                ) { Text(label, style = MaterialTheme.typography.bodyMedium, maxLines = 1) }
            }
        }
        val content = Modifier.weight(1f).padding(16.dp)
        when (tab) {
            0 -> SettingsScreen(app.settings, onSaved = onBack, modifier = content)
            1 -> OnboardingScreen(content)
            2 -> EnrollScreen(app.settings, content)
            else -> UpdateScreen(app, content)
        }
    }
}
