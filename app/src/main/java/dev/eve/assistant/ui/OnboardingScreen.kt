package dev.eve.assistant.ui

import android.Manifest
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.widget.VilleWidget
import eve.core.Setup
import eve.core.SetupStep

/** 꼭 필요한 권한과 화면에 보일 이름. */
private val PERMISSIONS: Map<String, String> = buildMap {
    put(Manifest.permission.RECORD_AUDIO, "마이크")
    put(Manifest.permission.READ_CONTACTS, "연락처")
    put(Manifest.permission.SEND_SMS, "문자")
    put(Manifest.permission.CALL_PHONE, "전화")
    put(Manifest.permission.READ_CALENDAR, "캘린더")
    put(Manifest.permission.WRITE_CALENDAR, "캘린더")
    // 안드로이드 12+는 정밀 위치를 대략 위치와 함께 요청해야 대화상자가 정상 동작한다.
    put(Manifest.permission.ACCESS_COARSE_LOCATION, "위치")
    put(Manifest.permission.ACCESS_FINE_LOCATION, "위치")
    if (Build.VERSION.SDK_INT >= 33) put(Manifest.permission.POST_NOTIFICATIONS, "알림")
}

/** 시작 안내. 끝난 단계엔 ✓, 지금 할 단계만 흰 버튼. 설정 앱에 다녀오면 다시 확인한다. */
@Composable
fun OnboardingScreen(app: EveApp, modifier: Modifier = Modifier, onConnectAi: () -> Unit, onStart: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    val missing = remember(tick) { Setup.missing(PERMISSIONS) { granted(ctx, it) } }
    val done = remember(tick) { doneSteps(app, missing.isEmpty()) }
    val next = Setup.next(done)

    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            if (next == null) "준비 끝! 이제 말만 하면 돼요." else "세 가지만 하면 바로 쓸 수 있어요.",
            style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 4.dp),
        )
        if (next == null) EveButton(onStart, Modifier.fillMaxWidth()) { Text("대화 시작하기") }

        StepCard("1", "AI 연결", "쓸 AI 서비스를 고르고 API 키를 넣어요. 키는 폰에 암호화해 둬요.",
            SetupStep.AI in done, next == SetupStep.AI, "AI 연결하기", onConnectAi)
        StepCard("2", "권한 허용",
            if (missing.isEmpty()) "필요한 권한을 모두 허용했어요." else "아직 필요한 권한: ${missing.joinToString(", ")}",
            SetupStep.PERMISSIONS in done, next == SetupStep.PERMISSIONS, "권한 요청",
            onClick = { launcher.launch(PERMISSIONS.keys.toTypedArray()) },
        ) {
            Text("눌러도 창이 안 뜨면 앱 정보 → 권한에서 켜 주세요. 문자 권한이 막혀 있으면 앱 정보 오른쪽 위 ⋮ → '제한된 설정 허용'을 먼저 눌러요.",
                style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
            EveOutlineButton({ openAppInfo(ctx) }, Modifier.fillMaxWidth()) { Text("앱 정보 열기") }
        }
        StepCard("3", "기본 비서로 설정", "'디지털 어시스턴트 앱'을 EVE로 바꾸면 전원/홈 버튼을 길게 눌러 부를 수 있어요.",
            SetupStep.ASSISTANT in done, next == SetupStep.ASSISTANT, "기본 어시스턴트 설정 열기", { openAssistantSettings(ctx) })

        Text("쓰고 싶을 때만", style = MaterialTheme.typography.bodyMedium, color = EveColors.SubText,
            modifier = Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() })
        StepCard(null, "루틴·화면 조작", "접근성 → 설치된 앱 → 빌레를 켜요. 회색으로 막혀 있으면 앱 정보 ⋮ → '제한된 설정 허용'을 먼저 하세요.",
            SetupStep.ACCESSIBILITY in done, false, "접근성 설정 열기", {
                ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            })
        StepCard(null, "홈 화면 위젯", "홈 화면에 빌레를 꺼내 둬요. 누르면 쭉 늘어나며 바로 들어요.",
            remember(tick) { VilleWidget.placed(ctx) }, false, "위젯 꺼내기", { VilleWidget.pin(ctx) })
        StepCard(null, "이름 호출: 위치", "집 와이파이인지 알려면 앱 정보 → 권한 → 위치를 '항상 허용'으로 바꿔요.",
            SetupStep.LOCATION_ALWAYS in done, false, "위치 '항상 허용' 설정하러 가기", { openAppInfo(ctx) })
        if (Build.VERSION.SDK_INT >= 34) StepCard(null, "이름 호출: 전체 화면 알림", "부르면 잠금화면 위에 대화 화면이 떠요.",
            SetupStep.FULL_SCREEN in done, false, "전체 화면 알림 허용", { openSetting(ctx, Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT) })
        StepCard(null, "이름 호출: 배터리", "배터리 최적화에서 빼야 듣기가 꺼지지 않아요.",
            SetupStep.BATTERY in done, false, "배터리 최적화 제외", { openSetting(ctx, Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) }) {
            Text("갤럭시는 두 가지를 더 해 두면 확실해요.\n• 앱 정보 → 배터리 → '제한 없음'\n• 설정 → 보안 및 개인정보 보호 → 자동 차단을 끄거나 빌레를 예외로 추가",
                style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
        }
    }
}

/** 단계 하나. [extra]는 끝나지 않았을 때만 보이는 도움말. */
@Composable
private fun StepCard(
    number: String?, title: String, desc: String, done: Boolean, current: Boolean, button: String, onClick: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    Surface(color = EveColors.Card, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (number != null || done) StepMark(number, done, current)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(desc, style = MaterialTheme.typography.bodyMedium, color = EveColors.SubText)
                }
            }
            if (!done) {
                if (current) EveButton(onClick, Modifier.fillMaxWidth()) { Text(button) }
                else EveOutlineButton(onClick, Modifier.fillMaxWidth()) { Text(button) }
                extra?.invoke()
            }
        }
    }
}

@Composable
private fun StepMark(number: String?, done: Boolean, current: Boolean) {
    val solid = done || current
    Box(
        Modifier.size(24.dp)
            .background(if (solid) EveColors.Text else EveColors.Muted, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (done) Icon(EveIcons.Check, contentDescription = "완료", tint = EveColors.Bg, modifier = Modifier.size(16.dp))
        else Text(number.orEmpty(), style = MaterialTheme.typography.labelMedium, color = if (solid) EveColors.Bg else EveColors.Text)
    }
}

private fun granted(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

private fun doneSteps(app: EveApp, permissions: Boolean): Set<SetupStep> = buildSet {
    if (app.settings.isConfigured) add(SetupStep.AI)
    if (permissions) add(SetupStep.PERMISSIONS)
    if (app.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true) add(SetupStep.ASSISTANT)
    if (EveAccessibilityService.isEnabled(app)) add(SetupStep.ACCESSIBILITY)
    if (granted(app, Manifest.permission.ACCESS_BACKGROUND_LOCATION)) add(SetupStep.LOCATION_ALWAYS)
    if (Build.VERSION.SDK_INT >= 34 && app.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) add(SetupStep.FULL_SCREEN)
    if (app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName)) add(SetupStep.BATTERY)
}

internal fun openAppInfo(ctx: Context) {
    ctx.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

private fun openSetting(ctx: Context, action: String) {
    try {
        ctx.startActivity(Intent(action, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        openAppInfo(ctx)
    }
}

private fun openAssistantSettings(ctx: Context) {
    val candidates = listOf(
        Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
        Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )
    for (i in candidates) {
        try {
            ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: Exception) {
        }
    }
}
