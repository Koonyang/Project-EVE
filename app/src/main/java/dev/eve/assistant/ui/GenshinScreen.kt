package dev.eve.assistant.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.eve.assistant.EveApp
import dev.eve.assistant.game.Genshin
import dev.eve.assistant.game.HOYOLAB_URL
import eve.core.game.GenshinText
import eve.core.game.HoyoCookie
import eve.core.game.HoyoResult
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 원신: HoYoLAB 연결, 지금 값, 일퀘·변환기 알림. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GenshinSettings(app: EveApp, modifier: Modifier = Modifier) {
    val g = app.genshin
    val s = app.settings
    val book by g.book.collectAsState()
    val scope = rememberCoroutineScope()
    var signingIn by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var daily by remember { mutableStateOf(s.genshinDaily) }
    var hour by remember { mutableIntStateOf(s.genshinDailyHour) }
    var transformer by remember { mutableStateOf(s.genshinTransformer) }

    if (signingIn) {
        HoyoLogin(modifier, onCancel = { signingIn = false }) { cookies ->
            signingIn = false
            msg = "연결하는 중…"
            app.scope.launch { msg = g.connect(cookies) ?: "연결했어요" } // 화면을 나가도 끝까지
        }
        return
    }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (book.login == null) {
            Text("HoYoLAB에 로그인하면 레진·일퀘·변환기를 가져와 아침 브리핑 맨 위에 보여주고, 아래 두 가지를 알려줘요.")
            Text("• 비밀번호는 저장하지 않아요. 메모를 보는 데 필요한 로그인 표만 암호화해 폰에 두고 HoYoLAB에만 보내요. 백업과 AI에는 안 넣어요.\n" +
                "• 보기만 해요. 출석이나 설정은 건드리지 않아요.\n" +
                "• 공식으로 공개된 기능이 아니라 HoYoLAB이 안에서 쓰는 주소를 써요. 언제든 막힐 수 있고, 약관상 괜찮은지는 확인하지 못했어요.\n" +
                "• 구글 로그인은 앱 안의 창에서 막혀요. HoYoverse 이메일과 비밀번호로 로그인해 주세요.",
                style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
            EveButton({ msg = ""; signingIn = true }, Modifier.fillMaxWidth()) { Text("HoYoLAB 로그인") }
        } else {
            Text(GenshinText.status(book, System.currentTimeMillis(), ZoneId.systemDefault()))
            if (book.lost) EveButton({ msg = ""; signingIn = true }, Modifier.fillMaxWidth()) { Text("다시 로그인") }
            EveOutlineButton({
                msg = "확인하는 중…"
                scope.launch { msg = g.look().let { if (it == null || it is HoyoResult.Ok) "" else GenshinText.why(it) } }
            }, Modifier.fillMaxWidth()) { Text("지금 확인") }
            EveOutlineButton({ scope.launch { g.disconnect(); msg = "연결을 끊고 저장한 것을 지웠어요" } }, Modifier.fillMaxWidth()) { Text("연결 끊기") }
        }
        if (msg.isNotEmpty()) Text(msg, style = MaterialTheme.typography.bodySmall)
        ToggleRow("일퀘 알림", "매일 정한 시각에 확인해서 덜 했거나 추가 보상을 안 받았을 때만 알려줘요.", daily) { daily = it; s.genshinDaily = it; g.reschedule() }
        if (daily) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (18..23).forEach { h -> FilterChip(selected = hour == h, onClick = { hour = h; s.genshinDailyHour = h; g.reschedule() }, label = { Text("${h}시") }) }
        }
        ToggleRow("변환기 알림", "쿨타임이 끝나면 한 번 알려줘요. 밤 12시~5시에 끝나면 아침 브리핑에 보여주고, 브리핑을 안 쓰면 8시에 알려줘요.", transformer) { transformer = it; s.genshinTransformer = it; g.reschedule() }
    }
}

/** HoYoLAB을 그대로 연다. 로그인되면 [onDone]에 쿠키를 넘기고, 창이 남긴 로그인은 지운다. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HoyoLogin(modifier: Modifier, onCancel: () -> Unit, onDone: (String) -> Unit) {
    val context = LocalContext.current
    val web = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true) // 로그인 창이 다른 주소의 틀 안에 뜬다
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.scheme != "https"
            }
            loadUrl(HOYOLAB_URL)
        }
    }
    DisposableEffect(Unit) { onDispose { web.stopLoading(); web.destroy(); Genshin.forgetWebLogin() } }
    BackHandler { if (web.canGoBack()) web.goBack() else onCancel() }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            val cookies = CookieManager.getInstance().getCookie(HOYOLAB_URL)
            if (HoyoCookie.pick(cookies) != null) { onDone(cookies); break }
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("로그인하면 저절로 연결돼요. 로그인 창이 안 보이면 오른쪽 위 사람 모양을 누르세요.", style = MaterialTheme.typography.bodySmall)
        EveOutlineButton(onCancel) { Text("그만두기") }
        AndroidView(factory = { web }, modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds())
    }
}
