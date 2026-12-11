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

private val PERMISSIONS = arrayOf(
    Manifest.permission.RECORD_AUDIO,
    Manifest.permission.READ_CONTACTS,
    Manifest.permission.SEND_SMS,
    Manifest.permission.CALL_PHONE,
)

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
        Button({ openAppInfo(ctx) }, Modifier.fillMaxWidth()) { Text("앱 정보 열기") }

        Text("2. 권한 허용", style = MaterialTheme.typography.titleMedium)
        Text("마이크, 연락처, 문자, 전화 권한이 필요해요.")
        Button({ launcher.launch(PERMISSIONS) }, Modifier.fillMaxWidth()) { Text("권한 요청") }

        Text("3. 기본 비서로 설정", style = MaterialTheme.typography.titleMedium)
        Text("'디지털 어시스턴트 앱'을 EVE로 바꾸면 전원/홈 버튼을 길게 눌러 EVE를 부를 수 있어요.")
        Button({ openAssistantSettings(ctx) }, Modifier.fillMaxWidth()) { Text("기본 어시스턴트 설정 열기") }
    }
}

private fun openAppInfo(ctx: Context) {
    ctx.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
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
