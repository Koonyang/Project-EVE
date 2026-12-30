package dev.eve.assistant.wake

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.card.VilleCards
import dev.eve.assistant.voice.Enrollment
import dev.eve.assistant.voice.ModelStore
import dev.eve.assistant.voice.OfflineAsr
import dev.eve.assistant.voice.ReplyReader
import dev.eve.assistant.voice.Speaker
import dev.eve.assistant.voice.SpeakerEngine
import dev.eve.assistant.voice.SpeechInput
import dev.eve.assistant.voice.speakAndWait
import dev.eve.assistant.voice.toUnitFloats
import eve.core.ConfirmRequest
import eve.core.SecurityContext
import eve.core.parseYesNo
import eve.core.voice.Heard
import eve.core.voice.SpeakerVerifier
import eve.core.voice.Utterance
import eve.core.voice.VoiceGate
import eve.core.voice.afterName
import eve.core.voice.doUntil
import eve.core.voice.wantsQuiet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val MAX_TURNS = 5

/** 이름을 부른 뒤의 대화 한 번. onStop: 말풍선을 눌러 끝낼 때. */
internal class WakeConversation(private val context: Context, private val onStop: () -> Unit) {
    private val app = context.applicationContext as EveApp

    /**
     * 화면을 띄우지 않고 목소리로만 대화한다. 호출되면 진동만 하고 바로 듣는다("빌레, 불 켜줘"도, "빌레" … "불 켜줘"도 됨).
     * 답변 뒤 4초 안에 더 말하면 이어서 대화. 답을 읽는 중에 이름을 부르면 멈추고 바로 듣는다.
     */
    suspend fun run(hit: Hit, wakeMic: WakeMic, locked: Boolean) = coroutineScope {
        val s = app.settings
        val c = app.controller
        val speaker = Speaker(context, s)
        val input = SpeechInput(context)
        val bubble = WakeBubble { onStop() }
        // 호출 때 연 마이크를 대화 내내 열어 둔다. 마이크를 새로 여는 동안 한 첫마디가 잘리지 않게.
        val mic = LiveMic(wakeMic)
        val bargeIn = BargeIn(context, s.wakeThreshold)
        // 녹음을 넘겨 인식할 수 있는지 미리 알아 둔다(시스템 인식기 확인은 최대 2초라 나중에 하면 늦다).
        val pcmCapable = async { OfflineAsr.isInstalled(context) || input.canRecognizeOnDevice() }
        val savedReply = c.onReply
        c.onReply = null
        val savedDraft = c.onDraft
        val reader = ReplyReader(speaker, force = true)
        c.onDraft = reader::draft
        c.handsFreeActive = true
        app.gate.setUiVisible(true)
        // 문자·전화 같은 확인은 목소리로 묻고 답을 듣는다.
        val confirmJob = launch {
            c.gate.pending.collect { req -> if (req != null) confirmByVoice(req, speaker, input, bubble, hit.gate, mic, pcmCapable.await()) }
        }
        try {
            bubble.show("${s.assistantName} 듣는 중…")
            c.warmUp()
            val verified = async(Dispatchers.Default) { OwnerVoice.matches(context, hit.clip, s.speakerThreshold) }
            // 인식 모델은 호출될 때만 올린다. 불러오는 데 시간이 걸리니 녹음하는 동안 미리.
            launch { OfflineAsr.warmUp(context) }
            // 호출은 진동(onWake)으로만 알린다. 이름에 이어 말하든 잠깐 쉬고 말하든 열어 둔 마이크로 한 번에 받는다
            // (약 5.8초 안에 말을 시작해야 함). 호출어가 잡히기까지 시간차 동안 말한 앞부분은 hit.clip에 있으니
            // 이어 붙인다(앞에 붙은 이름은 withoutName이 뗀다).
            val pcm = captureUtterance(mic, hit.gate, waitChunks = 72)
            var heard = pcm?.let { recognizePcm(input, hit.clip + it) }?.withoutName(s.assistantName)
            if (pcm != null && (heard == null || heard.text.length < 2)) {
                // 말은 했는데 못 알아들은 경우: 한 번 더 듣는다.
                speaker.speakAndWait("다시 말씀해 주세요.")
                bubble.show("${s.assistantName} 듣는 중…")
                heard = hear(input, hit.gate, waitChunks = 62, speaker, mic, pcmCapable.await())?.withoutName(s.assistantName)
            }
            c.security = SecurityContext(locked = locked, voiceVerified = verified.await(), rulesEnabled = s.lockRulesEnabled)
            var first = true
            for (turn in 0 until MAX_TURNS) {
                if (heard == null || heard.text.length < 2) {
                    if (first) speaker.speakAndWait("잘 못 알아들었어요.")
                    break
                }
                first = false
                bubble.show("“${heard.text}”")
                val before = c.messages.value.size
                c.send(heard)
                c.busy.first { !it }
                val reply = c.messages.value.drop(before).lastOrNull { !it.fromUser }?.text ?: break
                bubble.show(reply)
                // 답에 자기 이름이 나오면 제 목소리에 멈출 수 있어 그때는 듣지 않는다.
                val clip = if (s.bargeInEnabled && s.assistantName !in reply && !mic.closed && pcmCapable.await()) {
                    doUntil({ bargeIn.listen(mic) }) { reader.finishAndWait(reply) }
                } else {
                    reader.finishAndWait(reply)
                    null
                }
                if (clip != null) {
                    vibrate()
                    bubble.show("${s.assistantName} 듣는 중…")
                    heard = hearInterruption(input, hit.gate, clip, mic, s.assistantName)
                        ?: hear(input, hit.gate, waitChunks = 50, speaker, mic, pcmCapable.await())?.withoutName(s.assistantName)
                    if (heard != null && wantsQuiet(heard.text)) break
                    continue
                }
                bubble.show("더 말씀하세요…")
                heard = hear(input, hit.gate, waitChunks = 50, speaker, mic, pcmCapable.await())?.withoutName(s.assistantName)
            }
        } finally {
            confirmJob.cancel()
            bargeIn.close()
            pcmCapable.cancel()
            mic.close()
            bubble.hide()
            input.stop()
            speaker.shutdown()
            if (c.busy.value) c.cancelCurrent()
            app.gate.setUiVisible(false)
            c.onDraft = savedDraft
            if (c.onReply == null) c.onReply = savedReply
            c.handsFreeActive = false
            c.security = SecurityContext()
        }
    }

    /** 말 한마디를 받는다. [waitChunks](80ms 단위) 안에 말이 시작되지 않으면 null, 말이 끝나면 녹음을 돌려준다. */
    private suspend fun captureUtterance(mic: LiveMic, gate: VoiceGate, waitChunks: Int): ShortArray? {
        val u = Utterance(waitChunks, gate::isLoud)
        while (currentCoroutineContext().isActive) {
            if (u.feed(mic.read() ?: break) != Utterance.State.LISTENING) break
        }
        return u.pcm()
    }

    /**
     * 말을 끊고 한 말. "빌레, 그만"처럼 이어서 한 말의 앞부분은 [clip]에 있어 붙여서 인식하고, 우리 목소리가 섞인 앞은 떼어 낸다.
     * 이름만 부르고 쉬었으면 null.
     */
    private suspend fun hearInterruption(input: SpeechInput, gate: VoiceGate, clip: ShortArray, mic: LiveMic, name: String): Heard? {
        val pcm = captureUtterance(mic, gate, waitChunks = 25) ?: return null
        val said = recognizePcm(input, clip + pcm)?.afterName(name) ?: recognizePcm(input, pcm)?.withoutName(name)
        return said?.takeIf { it.text.length >= 2 }
    }

    private fun vibrate() {
        context.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    /** 목소리로 두 번 묻고, 그동안 카드의 버튼도 받는다. 끝내 답이 없으면 1분을 채우고 취소한다. */
    private suspend fun confirmByVoice(
        req: ConfirmRequest, speaker: Speaker, input: SpeechInput, bubble: WakeBubble, gate: VoiceGate,
        mic: LiveMic, pcmCapable: Boolean,
    ) = coroutineScope {
        // 잠긴 화면에서는 아무나 누를 수 있으니 버튼을 두지 않는다.
        val touch = EveAccessibilityService.instance != null && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val answers = app.controller.gate
        VilleCards.confirm(VilleCards.confirmCard(req.title, req.detail, touch) { if (stillAsking(req)) answers.answer(it) })
        val asking = launch {
            val left = SystemClock.elapsedRealtime() + VilleCards.CONFIRM_MS
            repeat(2) {
                speaker.speakAndWait("${req.title}. ${req.detail.replace('\n', ' ')}. 실행할까?")
                val yn = hear(input, gate, waitChunks = 62, speaker, mic, pcmCapable)?.let { parseYesNo(it.text) }
                if (yn != null) { answers.answer(yn); return@launch }
            }
            if (touch) delay(left - SystemClock.elapsedRealtime())
            bubble.show(VilleCards.NO_ANSWER)
            answers.answer(false)
        }
        try {
            answers.pending.first { it != req }
        } finally {
            asking.cancel()
            VilleCards.confirm(null)
        }
    }

    /**
     * 못 알아들었을 때·답변 뒤 다음 한 마디를 듣는다. 녹음을 넘겨 인식할 수 있으면 열어 둔 마이크로 말이 끝나자마자
     * 받는다(마이크를 새로 열지 않아 첫마디가 안 잘린다). 안 되면 인식기가 직접 듣고, 준비되면 짧게 진동한다.
     */
    private suspend fun hear(
        input: SpeechInput, gate: VoiceGate, waitChunks: Int, speaker: Speaker, mic: LiveMic, pcmCapable: Boolean,
    ): Heard? {
        if (pcmCapable && !mic.closed) {
            repeat(2) { attempt ->
                // 말하는 동안 들어온 소리(우리 목소리)는 버리고, 스피커 끝자락 80ms도 건너뛴다.
                mic.drain()
                mic.read() ?: return null
                val pcm = captureUtterance(mic, gate, waitChunks) ?: return null
                recognizePcm(input, pcm)?.let { return it }
                // 말은 했는데 못 알아들은 경우: 한 번 더 묻는다.
                if (attempt == 0) speaker.speakAndWait("다시 말씀해 주세요.")
            }
            return null
        }
        // 인식기가 직접 마이크를 열어야 하니 우리 마이크는 닫는다.
        mic.close()
        return input.listenOnce(onReady = ::vibrate)
    }

    /** 이미 녹음한 말을 인식: 받아 둔 기기 내 인식기가 있으면 그걸로, 없으면 시스템 인식기에 넘긴다. */
    private suspend fun recognizePcm(input: SpeechInput, pcm: ShortArray): Heard? =
        if (OfflineAsr.isInstalled(context)) OfflineAsr.recognize(context, pcm)?.let { Heard(it) } else input.recognize(pcm)

    private fun stillAsking(req: ConfirmRequest) = app.controller.gate.pending.value == req
}

/** 등록해 둔 주인 목소리인지. 등록 안 했거나 확인에 실패하면 false. */
internal object OwnerVoice {
    fun matches(context: Context, clip: ShortArray, threshold: Float): Boolean {
        val enrolled = Enrollment.loadSpeaker(context) ?: return false
        return runCatching {
            SpeakerEngine(ModelStore.speakerModel(context)).use { eng ->
                eng.embed(clip.toUnitFloats())?.let { SpeakerVerifier(enrolled, threshold).verify(it) } ?: false
            }
        }.getOrDefault(false)
    }
}
