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

private const val RECENT = 10
/** AI를 한 번 불러 이어 할 수 있는 동작 수. 무료 모델은 토큰보다 횟수가 모자라서 묶는다. */
private const val MAX_BATCH = 4
/** 묶음 안에서 다음 동작 전에 화면이 자리 잡기를 기다리는 시간. */
private const val BATCH_SETTLE_MS = 500L
private const val STUCK_REPEATS = 3
private const val DEFAULT_RETRY_SEC = 5L

private val SYSTEM = """
너는 안드로이드 폰 화면을 대신 조작하는 도우미야. 사용자의 목표를 이루도록 도구를 호출해.
- 현재 화면은 [번호] 글자 (종류) @x,y 목록으로 주어지고, 이미지가 같이 오면 그것도 화면이야.
- 목록에 있는 건 tap(번호)로, 목록에 없고 이미지에만 보이는 건 tap_xy(0~1000 좌표, label 필수)로 눌러.
- 지금 화면에서 결과를 안 봐도 이어 할 수 있는 동작은 한 번에 최대 ${MAX_BATCH}개까지 할 순서대로 같이 호출해(입력칸 여러 개 채우기, 글자를 넣고 바로 옆 버튼 누르기). 번호는 모두 지금 화면의 번호야.
- 누르면 다른 화면으로 넘어가는 동작은 맨 뒤에 둬. 화면이 바뀌면 남은 동작은 버려져. 다음에 뭘 할지 결과를 봐야 알면 하나만 호출해.
- done과 fail은 다른 도구와 같이 부르지 말고, 화면에서 결과를 확인한 뒤 따로 호출해.
- 광고나 팝업은 닫고, 로딩 중이면 wait.
- 결제·구매처럼 되돌리기 힘든 버튼도 목표에 필요하면 눌러. 확인은 앱이 사용자에게 받아.
- 목표를 끝내면 done, 할 수 없으면 fail. summary와 reason은 사용자에게 할 한국어 한 문장.
""".trimIndent()

private class ImageRejected : Exception()

/** AI가 화면을 보고 조작하는 루프. 한 단계(AI 호출 한 번)에 동작을 [MAX_BATCH]개까지 한다. 메인 대화와 별도로 돈다. */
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
            val calls = reply.toolCalls.orEmpty().take(MAX_BATCH)
            if (calls.isEmpty()) return end(ScreenOutcome.TEXT_REPLY, reply.content?.trim().orEmpty().ifEmpty { SCREEN_EMPTY_REPLY })
            fun report(line: String) {
                note(line)
                onProgress(step, line)
            }
            var root = cap.root
            for ((i, call) in calls.withIndex()) {
                val parsed = ScreenTools.parse(call.function.name, call.function.arguments)
                val action = parsed.getOrNull()
                if (action == null) {
                    report("오류: ${parsed.exceptionOrNull()?.message}")
                    break
                }
                if (action == ScreenAction.NeedScreenshot) {
                    forceImage = true
                    report(action.describe())
                    break
                }
                if (i == 0) when (action) {
                    is ScreenAction.Done -> return end(ScreenOutcome.DONE, action.summary)
                    is ScreenAction.Fail -> return end(ScreenOutcome.AI_FAILED, action.reason)
                    else -> Unit
                }
                // 앞 동작의 결과를 봐야 끝났는지 알 수 있다. 새 화면을 보여 주고 다시 묻는다.
                else if (action is ScreenAction.Done || action is ScreenAction.Fail) break
                val index = when (action) {
                    is ScreenAction.Tap -> action.index
                    is ScreenAction.TypeText -> action.index
                    is ScreenAction.Scroll -> action.index
                    else -> null
                }
                var item = index?.let { view.item(it) }
                if (index != null && item == null) {
                    report("오류: ${index}번 없음")
                    break
                }
                if (i > 0) {
                    sleep(BATCH_SETTLE_MS)
                    val next = device.capture() ?: return end(ScreenOutcome.UNREADABLE, SCREEN_UNREADABLE)
                    val now = describeScreen(next.root, next.appLabel, next.width, next.height)
                    val same = next.appLabel == cap.appLabel && now.sameScreenAs(view)
                    if (item != null) item = now.find(item, view)
                    // 좌표는 그때 본 이미지에서만 맞다.
                    if (!same || action is ScreenAction.TapXY || (index != null && item == null)) {
                        report("화면이 바뀌어 남은 동작은 안 함: ${action.describe()}")
                        break
                    }
                    root = next.root
                }
                if (action is ScreenAction.TypeText && item!!.password) {
                    report("오류: 비밀번호 칸은 입력 안 해요")
                    break
                }
                if (i == 0) {
                    keys.addLast(view.text.hashCode() to calls.joinToString { it.function.name + it.function.arguments })
                    while (keys.size > STUCK_REPEATS) keys.removeFirst()
                    if (keys.size == STUCK_REPEATS && keys.distinct().size == 1) return end(ScreenOutcome.STUCK, SCREEN_STUCK)
                }
                val riskLabel = when (action) {
                    is ScreenAction.Tap -> item!!.fullLabel
                    is ScreenAction.TapXY -> action.label
                    else -> null
                }?.takeIf(::isRisky)
                if (riskLabel != null && !confirmRisk(riskLabel)) return end(ScreenOutcome.DECLINED, screenDeclined(riskLabel))
                val ok = device.perform(action, item)
                if (ok) _trace += TracedAction(action, root, item)
                report(if (ok) action.describe() else "${action.describe()} 실패")
                // 되돌리기 힘든 버튼을 누른 뒤에는 꼭 결과를 보고 정한다.
                if (!ok || riskLabel != null) break
            }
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
