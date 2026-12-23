package eve.core.interpret

import eve.core.ChatApiException
import java.io.IOException

enum class Side { ME, OTHER }
enum class Phase { IDLE, PREPARING, LISTENING, TRANSLATING, SPEAKING }
enum class InterpretError { NOT_HEARD, CANNOT_LISTEN, NETWORK, QUOTA, FAILED }

/**
 * 통역 화면의 차례. [job]은 새로 시작하거나 멈출 때마다 늘어나고, 옛 번호로 온 결과는 무시한다
 * (멈춘 뒤 늦게 온 번역이 화면에 끼어들지 않게).
 */
data class InterpretState(
    val other: InterpretLang,
    val speakOn: Boolean = true,
    val phase: Phase = Phase.IDLE,
    val side: Side = Side.ME,
    val job: Int = 0,
    val source: String = "",
    val turns: List<Turn> = emptyList(),
    val error: InterpretError? = null,
    /** 고치는 중인 내 말의 자리. */
    val editing: Int? = null,
) {
    val from: InterpretLang get() = if (side == Side.ME) InterpretLang.KO else other
    val to: InterpretLang get() = if (side == Side.ME) other else InterpretLang.KO

    /** 번역할 때 참고할 앞의 대화. */
    val context: List<Turn> get() = editing?.let { turns.take(it) } ?: turns

    fun tap(who: Side): InterpretState =
        if (phase == Phase.IDLE) next(Phase.PREPARING, who) else next(Phase.IDLE, side)

    fun ready(job: Int) = on(job, Phase.PREPARING) { copy(phase = Phase.LISTENING) }

    // 준비됐다는 신호 없이 결과부터 주는 인식기도 있다.
    fun heard(job: Int, text: String) =
        on(job, Phase.PREPARING, Phase.LISTENING) { copy(phase = Phase.TRANSLATING, source = text) }

    fun translated(job: Int, text: String) = on(job, Phase.TRANSLATING) {
        val turn = Turn(from, source, text)
        copy(
            phase = if (speakOn) Phase.SPEAKING else Phase.IDLE,
            turns = editing?.let { i -> turns.toMutableList().also { it[i] = turn } } ?: (turns + turn),
            editing = null,
        )
    }

    fun spoken(job: Int) = on(job, Phase.SPEAKING) { copy(phase = Phase.IDLE) }

    /** 인식 실패. 결과를 준 뒤에 온 오류는 진행 중인 번역·읽기를 망치지 않게 무시한다. */
    fun misheard(job: Int, e: InterpretError) =
        on(job, Phase.PREPARING, Phase.LISTENING) { copy(phase = Phase.IDLE, error = e) }

    /** 번역 실패. */
    fun fail(job: Int, e: InterpretError) =
        on(job, Phase.TRANSLATING) { copy(phase = Phase.IDLE, error = e, editing = null) }

    /** 내 마지막 말을 고쳐 다시 번역한다. */
    fun edit(text: String): InterpretState {
        val i = turns.indexOfLast { it.from == InterpretLang.KO }
        val t = text.trim()
        if (i < 0 || t.isEmpty()) return this
        return next(Phase.TRANSLATING, Side.ME).copy(source = t, editing = i)
    }

    fun switchTo(lang: InterpretLang) = next(Phase.IDLE, Side.ME).copy(other = lang, turns = emptyList())

    private fun next(phase: Phase, side: Side) =
        copy(phase = phase, side = side, job = job + 1, source = "", error = null, editing = null)

    private inline fun on(job: Int, vararg phases: Phase, change: InterpretState.() -> InterpretState) =
        if (job == this.job && phase in phases) change() else this
}

/** SpeechRecognizer.ERROR_* 값(인식기가 없으면 -1) → 화면에 보일 오류. */
fun recognizerFailure(error: Int): InterpretError = when (error) {
    1, 2 -> InterpretError.NETWORK
    // 권한 없음, 언어 미지원·모델 없음, 인식기 없음: 다시 눌러도 안 된다.
    -1, 9, 12, 13 -> InterpretError.CANNOT_LISTEN
    else -> InterpretError.NOT_HEARD
}

fun translateFailure(e: Throwable): InterpretError = when {
    e is ChatApiException && e.code == 429 -> InterpretError.QUOTA
    e is IOException || e.cause is IOException -> InterpretError.NETWORK
    else -> InterpretError.FAILED
}
