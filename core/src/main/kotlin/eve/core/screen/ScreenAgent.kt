package eve.core.screen

import eve.core.ChatApiException
import eve.core.ChatClient
import eve.core.ChatMessage
import eve.core.routine.UiNode
import kotlinx.coroutines.delay

const val SCREEN_STUCK = "같은 동작만 반복돼서 멈췄어요"
const val SCREEN_RATE_LIMITED = "무료 사용량 한도에 걸렸어요. 잠시 후 다시 시켜 주세요"
const val SCREEN_IMAGE_UNSUPPORTED = "이 모델은 화면 이미지를 못 봐요"
const val SCREEN_NO_SCREENSHOT = "이 화면은 글자가 없어 볼 수 없어요(안드로이드 11 이상 필요/보안 화면)"
const val SCREEN_UNREADABLE = "화면을 읽을 수 없어요"
const val SCREEN_STOPPED = "중지했어요"
const val SCREEN_EMPTY_REPLY = "AI가 아무 답도 하지 않아 멈췄어요"

fun screenMaxSteps(max: Int, last: String) = "${max}단계 안에 못 끝냈어요. 마지막으로 한 일: $last"
fun screenDeclined(label: String) = "'$label' 안 누르고 멈췄어요"

/** 화면 조작이 어떻게 끝났는지. 실패 기록·루틴 저장 판단용. */
enum class ScreenOutcome { DONE, AI_FAILED, STUCK, MAX_STEPS, RATE_LIMITED, IMAGE_UNSUPPORTED, NO_SCREENSHOT, UNREADABLE, DECLINED, TEXT_REPLY }

/** 실제로 성공한 동작 하나와 그때 화면. 루틴으로 저장할 때 쓴다. */
class TracedAction(val action: ScreenAction, val root: UiNode, val item: ScreenItem?)

class ScreenCapture(val root: UiNode, val appLabel: String, val width: Int, val height: Int)

interface ScreenDevice {
    /** 앞에 떠 있는 앱 화면. 없으면 null. */
    suspend fun capture(): ScreenCapture?

    /** 스크린샷 JPEG base64. 불가하면 null. */
    suspend fun screenshotJpegBase64(): String?

    /** 행동 실행 후 화면 바뀜을 최대 3초 기다린다. 실패면 false. Done/Fail/NeedScreenshot은 오지 않음. */
    suspend fun perform(action: ScreenAction, item: ScreenItem?): Boolean
}

private const val RECENT = 5
private const val STUCK_REPEATS = 3
private const val DEFAULT_RETRY_SEC = 5L

private val SYSTEM = """
너는 안드로이드 폰 화면을 대신 조작하는 도우미야. 사용자의 목표를 이루도록 한 번에 도구 하나만 호출해.
- 현재 화면은 [번호] 글자 (종류) @x,y 목록으로 주어지고, 이미지가 같이 오면 그것도 화면이야.
- 목록에 있는 건 tap(번호)로, 목록에 없고 이미지에만 보이는 건 tap_xy(0~1000 좌표, label 필수)로 눌러.
- 광고나 팝업은 닫고, 로딩 중이면 wait.
- 결제·구매처럼 되돌리기 힘든 버튼도 목표에 필요하면 눌러. 확인은 앱이 사용자에게 받아.
- 목표를 끝내면 done, 할 수 없으면 fail. summary와 reason은 사용자에게 할 한국어 한 문장.
""".trimIndent()

private class ImageRejected : Exception()

/** AI가 화면을 보고 한 단계씩 조작하는 루프. 메인 대화와 별도로 돈다. */
class ScreenAgent(
    private val client: ChatClient,
    private val device: ScreenDevice,
    private val confirmRisk: suspend (label: String) -> Boolean,
    private val onProgress: (step: Int, line: String) -> Unit = { _, _ -> },
    private val maxSteps: Int = 15,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    /** 마지막 run에서 성공한 동작들(wait 포함). */
    val trace: List<TracedAction> get() = _trace
    private val _trace = mutableListOf<TracedAction>()

    /** 마지막 run이 어떻게 끝났는지. 취소되면 null. */
    var outcome: ScreenOutcome? = null
        private set

    /** 마지막 run이 done으로 끝났는지. */
    val finished: Boolean get() = outcome == ScreenOutcome.DONE

    private fun end(o: ScreenOutcome, text: String): String { outcome = o; return text }

    suspend fun run(goal: String): String {
        _trace.clear()
        outcome = null
        val recent = ArrayDeque<String>()
        val keys = ArrayDeque<Pair<Int, String>>()
        var forceImage = false
        fun note(line: String) {
            recent.addLast(line)
            while (recent.size > RECENT) recent.removeFirst()
        }
        for (step in 1..maxSteps) {
            val cap = device.capture() ?: return end(ScreenOutcome.UNREADABLE, SCREEN_UNREADABLE)
            val view = describeScreen(cap.root, cap.appLabel, cap.width, cap.height)
            var image: String? = null
            if (view.needsImage || forceImage) {
                image = device.screenshotJpegBase64()
                val hasButtons = view.items.any { (it.kind == ItemKind.BUTTON || it.kind == ItemKind.INPUT) && it.label.isNotBlank() }
                // AI가 이미지를 달라고 했는데 못 찍으면 계속 같은 요청을 반복하므로 멈춘다(무료 한도 보호).
                if (image == null && (forceImage || !hasButtons)) return end(ScreenOutcome.NO_SCREENSHOT, SCREEN_NO_SCREENSHOT)
            }
            forceImage = false
            val user = "목표: $goal\n최근 행동:\n${recent.joinToString("\n").ifEmpty { "(없음)" }}\n현재 화면:\n${view.text}"
            val msgs = listOf(ChatMessage("system", SYSTEM), ChatMessage("user", user, imageJpegBase64 = image))
            val reply = try {
                ask(msgs, image != null) ?: return end(ScreenOutcome.RATE_LIMITED, SCREEN_RATE_LIMITED)
            } catch (e: ImageRejected) {
                return end(ScreenOutcome.IMAGE_UNSUPPORTED, SCREEN_IMAGE_UNSUPPORTED)
            }
            val call = reply.toolCalls?.firstOrNull() ?: return end(ScreenOutcome.TEXT_REPLY, reply.content?.trim().orEmpty().ifEmpty { SCREEN_EMPTY_REPLY })
            val parsed = ScreenTools.parse(call.function.name, call.function.arguments)
            val action = parsed.getOrNull()
            if (action == null) {
                note("오류: ${parsed.exceptionOrNull()?.message}")
                onProgress(step, recent.last())
                continue
            }
            when (action) {
                is ScreenAction.Done -> return end(ScreenOutcome.DONE, action.summary)
                is ScreenAction.Fail -> return end(ScreenOutcome.AI_FAILED, action.reason)
                ScreenAction.NeedScreenshot -> {
                    forceImage = true
                    note(action.describe())
                    onProgress(step, recent.last())
                    continue
                }
                else -> Unit
            }
            val index = when (action) {
                is ScreenAction.Tap -> action.index
                is ScreenAction.TypeText -> action.index
                is ScreenAction.Scroll -> action.index
                else -> null
            }
            val item = index?.let { view.item(it) }
            if (index != null && item == null) {
                note("오류: ${index}번 없음")
                onProgress(step, recent.last())
                continue
            }
            if (action is ScreenAction.TypeText && item!!.password) {
                note("오류: 비밀번호 칸은 입력 안 해요")
                onProgress(step, recent.last())
                continue
            }
            val key = view.text.hashCode() to action.describe()
            keys.addLast(key)
            while (keys.size > STUCK_REPEATS) keys.removeFirst()
            if (keys.size == STUCK_REPEATS && keys.all { it == key }) return end(ScreenOutcome.STUCK, SCREEN_STUCK)
            val riskLabel = when (action) {
                is ScreenAction.Tap -> item!!.fullLabel
                is ScreenAction.TapXY -> action.label
                else -> null
            }
            if (riskLabel != null && isRisky(riskLabel) && !confirmRisk(riskLabel)) return end(ScreenOutcome.DECLINED, screenDeclined(riskLabel))
            val ok = device.perform(action, item)
            if (ok) _trace += TracedAction(action, cap.root, item)
            note(if (ok) action.describe() else "${action.describe()} 실패")
            onProgress(step, recent.last())
        }
        return end(ScreenOutcome.MAX_STEPS, screenMaxSteps(maxSteps, recent.lastOrNull() ?: "(없음)"))
    }

    /** 429면 한 번 기다렸다 재시도. 두 번째도 429면 null. 이미지 보낸 요청의 400은 이미지 불가로. */
    private suspend fun ask(msgs: List<ChatMessage>, withImage: Boolean): ChatMessage? {
        repeat(2) { attempt ->
            try {
                return client.complete(msgs, ScreenTools.specs)
            } catch (e: ChatApiException) {
                when {
                    e.code == 429 && attempt == 0 -> sleep((e.retryAfterSec ?: DEFAULT_RETRY_SEC).coerceAtMost(60) * 1000)
                    e.code == 429 -> return null
                    e.code == 400 && withImage -> throw ImageRejected()
                    else -> throw e
                }
            }
        }
        return null
    }
}
