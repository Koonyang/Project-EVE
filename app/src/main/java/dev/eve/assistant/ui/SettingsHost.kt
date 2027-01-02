package dev.eve.assistant.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.eve.assistant.EveApp

/** 설정 메뉴. 항목의 id가 settingsTab 값(순서와 무관). -1 = 메뉴 목록. */
const val SETTINGS_MENU = -1
const val SETTINGS_ONBOARDING = 4
internal data class MenuItem(val id: Int, val icon: ImageVector, val title: String, val desc: String)
internal data class MenuGroup(val title: String, val items: List<MenuItem>)
internal val MENU = listOf(
    MenuGroup("음성·호출", listOf(
        MenuItem(0, EveIcons.Speaker, "기본 설정", "답변 읽기, 목소리, 음성 인식, AI 화면 조작"),
        MenuItem(2, EveIcons.Mic, "호출", "비서 이름, 듣는 상황, 호출 감도"),
        MenuItem(3, EveIcons.Shield, "보안", "목소리 등록·인증, 말투 암호, 잠금 규칙"),
    )),
    MenuGroup("AI", listOf(
        MenuItem(1, EveIcons.Sparkle, "프리셋", "AI 서비스, 모델, API 키"),
        MenuItem(6, EveIcons.Memory, "기억", "나에 대해 기억하는 것 보기·지우기"),
        MenuItem(15, EveIcons.Chart, "생활 기록", "지출·몸무게·운동 보기와 고치기, 결제 문자 자동 기록"),
        MenuItem(16, EveIcons.Ticket, "혜택 지갑", "쿠폰·멤버십·카드 혜택, 주문 화면에서 알려주기"),
        MenuItem(11, EveIcons.Search, "웹 검색", "Tavily 검색 키"),
        MenuItem(18, EveIcons.Compare, "비교 레포트", "두 가지를 조사해 비교한 것 보기·지우기"),
        MenuItem(14, EveIcons.ThumbDown, "틀린 답 모음", "틀렸다고 누르거나 고쳐 말한 답 보기·복사"),
        MenuItem(7, EveIcons.Server, "엑시옴", "분석 서버 연결, 사용 단계·기록"),
    )),
    MenuGroup("전화·알림", listOf(
        MenuItem(8, EveIcons.Phone, "통화 후 할 일", "통화에서 생일·약속·이동 찾아 제안"),
        MenuItem(13, EveIcons.Alert, "부재중 비상 안내", "여러 번 못 받으면 비상연락처 문자 안내"),
        MenuItem(9, EveIcons.Bell, "알림·화면 인식", "문자 광고 차단, 일정 등록 제안"),
    )),
    MenuGroup("일정·이동", listOf(
        MenuItem(19, EveIcons.Sun, "아침 브리핑", "게임·날씨·일정·혜택·지출을 아침에 카드 한 장으로"),
        MenuItem(22, EveIcons.Bowl, "오늘 뭐 먹지", "장 보는 마트의 할인 재료로 메뉴 추천"),
        MenuItem(20, EveIcons.Star, "원신", "레진·일퀘·변환기, HoYoLAB 연결"),
        MenuItem(21, EveIcons.Palace, "실버 팰리스", "게임 화면에서 기력 읽기"),
        MenuItem(10, EveIcons.Calendar, "캘린더", "권한, 일정을 넣을 기본 캘린더"),
        MenuItem(12, EveIcons.Bus, "출발 알림", "대중교통으로 나갈 시각 알려주기"),
        MenuItem(25, EveIcons.Arrive, "내릴 역 깨우기", "대중교통에서 자도 내릴 곳에서 깨우기"),
        MenuItem(17, EveIcons.Train, "표 조회 시험", "시외버스·KTX 조회가 되는지 확인(시험용)"),
    )),
    MenuGroup("앱", listOf(
        MenuItem(23, EveIcons.Battery, "배터리 절전", "배터리가 적으면 절전 모드를 묻고 빌레도 자기"),
        MenuItem(24, EveIcons.Moon, "잠들면 끄기", "영상 보다 잠들면 소리를 줄이고 화면 끄기"),
        MenuItem(26, EveIcons.Ruler, "도구", "나침반, 수평기, 계수기, 자"),
        MenuItem(SETTINGS_ONBOARDING, EveIcons.Flag, "시작하기", "처음 쓰는 방법과 권한"),
        MenuItem(5, EveIcons.Download, "업데이트", "새 버전 확인"),
    )),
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
    val current = MENU.firstNotNullOfOrNull { g -> g.items.find { it.id == tab } }
    val edits = remember(tab) { Edits() }
    var asking by remember(tab) { mutableStateOf(false) }
    // 시작 안내에서 들어온 화면은 시작 안내로 돌아간다.
    var returnTo by rememberSaveable { mutableIntStateOf(SETTINGS_MENU) }
    val leave = { val to = returnTo; returnTo = SETTINGS_MENU; onTab(to) }
    val toMenu = { if (edits.dirty) asking = true else leave() }
    if (asking) LeaveDialog(onLeave = leave, onStay = { asking = false })
    BackHandler(enabled = current != null, onBack = toMenu)
    Column(modifier) {
        if (current == null) {
            SubTopBar("설정", onBack)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                MENU.forEach { MenuGroupCard(it, onTab) }
            }
            return@Column
        }
        SubTopBar(current.title, toMenu)
        val content = Modifier.weight(1f).padding(16.dp)
        CompositionLocalProvider(LocalEdits provides edits) { when (tab) {
            0 -> BasicSettings(app.settings, content)
            1 -> PresetSettings(app.settings, content)
            2 -> WakeSettings(app.settings, content)
            3 -> SecuritySettings(app.settings, content)
            SETTINGS_ONBOARDING -> OnboardingScreen(
                app, content, onStart = onBack,
                onConnectAi = { returnTo = SETTINGS_ONBOARDING; onTab(1) },
            )
            6 -> MemorySettings(app.controller.memory, app.controller.talks, app.settings, content)
            7 -> AxiomSettings(app, content)
            8 -> CallSettings(app, content)
            9 -> AwareSettings(app, content)
            10 -> CalendarSettings(app, content)
            11 -> WebSearchSettings(app.settings, content)
            12 -> DepartureSettings(app, content)
            13 -> MissedRelaySettings(app, content)
            15 -> LifeLogScreen(app, content)
            16 -> PerkScreen(app, content)
            17 -> TicketProbeScreen(app, content)
            18 -> CompareScreen(app, content)
            19 -> BriefSettings(app, content)
            20 -> GenshinSettings(app, content)
            21 -> SilverSettings(app, content)
            22 -> FoodSettings(app, content)
            23 -> BatterySettings(app, content)
            24 -> DozeSettings(app, content)
            25 -> RideSettings(app, content)
            26 -> GaugeMenu(content)
            14 -> MistakesScreen(app.controller.mistakes, content)
            else -> UpdateScreen(app, content)
        } }
    }
}

/** 묶음 제목 + 항목들을 한 카드에. */
@Composable
private fun MenuGroupCard(group: MenuGroup, onTab: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            group.title,
            style = MaterialTheme.typography.bodyMedium,
            color = EveColors.SubText,
            modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() },
        )
        Surface(color = EveColors.Card, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column {
                group.items.forEachIndexed { i, m ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 52.dp), color = EveColors.Line)
                    Row(
                        Modifier.fillMaxWidth().clickable { onTab(m.id) }.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(m.icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f)) {
                            Text(m.title, style = MaterialTheme.typography.titleSmall)
                            Text(m.desc, style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
                        }
                    }
                }
            }
        }
    }
}
