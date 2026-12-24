package dev.eve.assistant.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.eve.assistant.EveApp

/** 설정 메뉴. 인덱스가 settingsTab 값. -1 = 메뉴 목록. */
const val SETTINGS_MENU = -1
const val SETTINGS_ONBOARDING = 4
private data class MenuItem(val title: String, val desc: String)
private val MENU = listOf(
    MenuItem("기본 설정", "답변 읽기, 목소리, 오프라인 음성, AI 화면 조작"),
    MenuItem("프리셋", "AI 서비스, 서버 주소, 모델, API 키"),
    MenuItem("호출", "비서 이름, 듣는 상황, 집 와이파이, 호출 감도"),
    MenuItem("보안", "목소리 등록·인증, 말투 암호, 잠금 규칙"),
    MenuItem("시작", "처음 쓰는 방법과 권한"),
    MenuItem("업데이트", "새 버전 확인"),
    MenuItem("기억", "빌레가 기억하는 나에 대한 것 보기·지우기"),
    MenuItem("엑시옴", "분석 서버 연결, 기능별 사용 단계, 사용 기록"),
    MenuItem("통화 후 할 일", "통화 내용에서 생일·약속·이동을 찾아 제안"),
    MenuItem("알림·화면 인식", "문자 광고 차단, 일정 캘린더 등록 제안"),
    MenuItem("캘린더", "권한, 빌레가 일정을 넣을 기본 캘린더"),
    MenuItem("웹 검색", "Tavily 검색 키, 빌레가 직접 찾아 읽기"),
    MenuItem("출발 알림", "대중교통으로 나갈 시각 알려주기"),
    MenuItem("부재중 비상 안내", "부모님 전화를 여러 번 못 받으면 비상연락처를 문자로 안내"),
)

/** 상단 ← 제목 줄. */
@Composable
fun SubTopBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(EveIcons.Back, contentDescription = "뒤로") }
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
fun SettingsHost(app: EveApp, tab: Int, onTab: (Int) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val inMenu = tab !in MENU.indices
    val toMenu = { onTab(SETTINGS_MENU) }
    BackHandler(enabled = !inMenu, onBack = toMenu)
    Column(modifier) {
        if (inMenu) {
            SubTopBar("설정", onBack)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MENU.forEachIndexed { i, m ->
                    Surface(
                        color = EveColors.Card,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().clickable { onTab(i) },
                    ) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            Text(m.title, style = MaterialTheme.typography.titleSmall)
                            Text(m.desc, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
                        }
                    }
                }
            }
            return@Column
        }
        SubTopBar(MENU[tab].title, toMenu)
        val content = Modifier.weight(1f).padding(16.dp)
        when (tab) {
            0 -> BasicSettings(app.settings, onSaved = toMenu, modifier = content)
            1 -> PresetSettings(app.settings, onSaved = toMenu, modifier = content)
            2 -> WakeSettings(app.settings, onSaved = toMenu, modifier = content)
            3 -> SecuritySettings(app.settings, onSaved = toMenu, modifier = content)
            SETTINGS_ONBOARDING -> OnboardingScreen(content)
            6 -> MemorySettings(app.controller.memory, app.controller.talks, app.settings, content)
            7 -> AxiomSettings(app, content)
            8 -> CallSettings(app, content)
            9 -> AwareSettings(app, content)
            10 -> CalendarSettings(app, content)
            11 -> WebSearchSettings(app.settings, content)
            12 -> DepartureSettings(app, content)
            13 -> MissedRelaySettings(app, content)
            else -> UpdateScreen(app, content)
        }
    }
}
