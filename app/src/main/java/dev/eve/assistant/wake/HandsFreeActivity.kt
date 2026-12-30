package dev.eve.assistant.wake

import android.app.KeyguardManager
import android.app.NotificationManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import dev.eve.assistant.EveApp
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.ui.ChatScreen
import dev.eve.assistant.ui.ConfirmCard
import dev.eve.assistant.ui.EveTheme
import dev.eve.assistant.voice.VoiceHelper
import eve.core.ConfirmRequest
import eve.core.SecurityContext
import eve.core.Unlocker
import eve.core.parseYesNo
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

private const val TOUCH_WAIT_MS = 40_000L

/** 이름으로 불렸을 때 잠금화면 위에 뜨는 손 안 대는 대화 화면. */
class HandsFreeActivity : ComponentActivity() {
    private lateinit var voice: VoiceHelper
    private val app get() = application as EveApp
    private var idle = 0
    private var started = false

    private val unlocker = Unlocker {
        withContext(Dispatchers.Main) {
            val km = getSystemService(KeyguardManager::class.java)
            if (!km.isKeyguardLocked) return@withContext true
            voice.say("잠금을 풀어 주세요.")
            val ok = suspendCancellableCoroutine { cont ->
                km.requestDismissKeyguard(this@HandsFreeActivity, object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() { if (cont.isActive) cont.resume(true) }
                    override fun onDismissError() { if (cont.isActive) cont.resume(false) }
                    override fun onDismissCancelled() { if (cont.isActive) cont.resume(false) }
                })
            }
            ok
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        getSystemService(NotificationManager::class.java).cancel(WakeNotices.ALERT_ID)

        val controller = app.controller
        controller.handsFreeActive = true
        voice = VoiceHelper(this, controller, handsFree = true)
        controller.unlocker = unlocker
        voice.onIdle = {
            idle++
            if (idle >= 2) finish() else voice.startListening()
        }
        lifecycleScope.launch {
            controller.gate.pending.collect { req -> if (req != null) confirmByVoice(req, retry = true) }
        }
        lifecycleScope.launch {
            controller.messages.collect { if (it.lastOrNull()?.fromUser == true) idle = 0 }
        }

        setContent {
            EveTheme {
                Surface(Modifier.fillMaxSize()) {
                    val mic by voice.mic.collectAsState()
                    Column(Modifier.safeDrawingPadding().padding(16.dp)) {
                        Text(app.settings.assistantName, style = MaterialTheme.typography.titleLarge)
                        ConfirmCard(controller.gate, Modifier.padding(vertical = 8.dp))
                        dev.eve.assistant.ui.CalendarCards(app, Modifier.padding(bottom = 8.dp))
                        ChatScreen(controller, Modifier.weight(1f), mic, voice::toggleMic)
                    }
                }
            }
        }
    }

    private fun confirmByVoice(req: ConfirmRequest, retry: Boolean) {
        voice.ask("${req.title}. ${req.detail.replace('\n', ' ')}. 실행할까?") { answer ->
            val yn = answer?.let(::parseYesNo)
            when {
                app.controller.gate.pending.value != req -> Unit
                yn != null -> app.controller.gate.answer(yn)
                retry -> confirmByVoice(req, retry = false)
                // 목소리로는 못 들었지만 화면의 버튼은 누를 수 있으니 조금 더 기다린다.
                else -> lifecycleScope.launch {
                    delay(TOUCH_WAIT_MS)
                    if (app.controller.gate.pending.value == req) {
                        VilleCards.result(this@HandsFreeActivity, VilleCards.NO_ANSWER)
                        app.controller.gate.answer(false)
                    }
                }
            }
        }
    }

    // 잠금 해제 화면(bouncer)이 위에 떠도 멈추지 않도록 onStart/onStop 기준으로 관리.
    override fun onStart() {
        super.onStart()
        voice.attach()
        app.gate.setUiVisible(true)
        if (!started) {
            started = true
            voice.startListening()
        }
    }

    override fun onStop() {
        app.gate.setUiVisible(false)
        voice.detach()
        super.onStop()
        if (!isChangingConfigurations) finish()
    }

    override fun onDestroy() {
        val c = app.controller
        c.cancelCurrent()
        c.handsFreeActive = false
        if (c.unlocker === unlocker) c.unlocker = null
        c.security = SecurityContext()
        voice.shutdown()
        WakeService.resume(this)
        super.onDestroy()
    }
}
