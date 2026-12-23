package dev.eve.assistant.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val PERMISSIONS = buildList {
    add(Manifest.permission.RECORD_AUDIO)
    add(Manifest.permission.READ_CONTACTS)
    add(Manifest.permission.SEND_SMS)
    add(Manifest.permission.CALL_PHONE)
    add(Manifest.permission.READ_CALENDAR)
    add(Manifest.permission.WRITE_CALENDAR)
    // 안드로이드 12+는 정밀 위치를 대략 위치와 함께 요청해야 대화상자가 정상 동작한다.
    add(Manifest.permission.ACCESS_COARSE_LOCATION)
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

@Composable
fun OnboardingScreen(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("1. 제한된 설정 허용", style = MaterialTheme.typography.titleMedium)
        Text("APK로 직접 설치한 앱은 문자 권한 등이 막혀 있어요. 앱 정보 화면 오른쪽 위 ⋮ 메뉴에서 '제한된 설정 허용'을 눌러 주세요. (메뉴가 없으면 건너뛰어도 돼요)")
        EveButton({ openAppInfo(ctx) }, Modifier.fillMaxWidth()) { Text("앱 정보 열기") }

        Text("2. 권한 허용", style = MaterialTheme.typography.titleMedium)
        Text("마이크, 연락처, 문자, 전화, 위치(와이파이 이름 확인용), 알림 권한이 필요해요.")
        EveButton({ launcher.launch(PERMISSIONS) }, Modifier.fillMaxWidth()) { Text("권한 요청") }

        Text("이름 호출용 추가 설정", style = MaterialTheme.typography.titleMedium)
        Text("• 위치: 앱 정보 → 권한 → 위치 → '항상 허용' (집 와이파이 확인)\n• 전체 화면 알림 허용 (잠금화면 위에 띄우기)\n• 배터리 최적화 제외 (대기가 꺼지지 않게)")
        EveButton({ openAppInfo(ctx) }, Modifier.fillMaxWidth()) { Text("위치 '항상 허용' 설정하러 가기") }
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            EveButton({ openSetting(ctx, Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT) }, Modifier.fillMaxWidth()) {
                Text("전체 화면 알림 허용")
            }
        }
        EveButton({ openSetting(ctx, Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) }, Modifier.fillMaxWidth()) {
            Text("배터리 최적화 제외")
        }

        Text("삼성 절전/진단에 안 막히게 (갤럭시)", style = MaterialTheme.typography.titleMedium)
        Text("One UI는 위 '최적화 제외'만으로는 '디바이스 케어'가 대기를 재울 수 있어요. 아래 두 가지를 해두면 안 꺼져요.\n\n• 배터리 '제한 없음': 앱 정보 → 배터리 → '제한 없음' 선택\n• 자동 차단(Auto Blocker) 예외: 설정 → 보안 및 개인정보 보호 → 자동 차단에서, 켜져 있으면 끄거나 빌레를 예외 앱으로 추가")
        EveButton({ openAppInfo(ctx) }, Modifier.fillMaxWidth()) { Text("앱 정보 → 배터리 '제한 없음' 하러 가기") }

        Text("루틴용 접근성 켜기", style = MaterialTheme.typography.titleMedium)
        Text("'인강 틀어줘'처럼 앱 안 화면까지 데려다주는 루틴에 필요해요. 접근성 → 설치된 앱 → 빌레를 켜 주세요. 회색으로 막혀 있으면 1번 '제한된 설정 허용'을 먼저 하세요.")
        EveButton({ ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, Modifier.fillMaxWidth()) {
            Text("접근성 설정 열기")
        }

        Text("3. 기본 비서로 설정", style = MaterialTheme.typography.titleMedium)
        Text("'디지털 어시스턴트 앱'을 EVE로 바꾸면 전원/홈 버튼을 길게 눌러 EVE를 부를 수 있어요.")
        EveButton({ openAssistantSettings(ctx) }, Modifier.fillMaxWidth()) { Text("기본 어시스턴트 설정 열기") }
    }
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
