package eve.core.screen

import eve.core.EveJson
import eve.core.ToolCatalog
import eve.core.ToolSpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

sealed interface ScreenAction {
    data class Tap(val index: Int) : ScreenAction
    data class TapXY(val x: Int, val y: Int, val label: String) : ScreenAction
    data class TypeText(val index: Int, val text: String) : ScreenAction
    data class Scroll(val index: Int?, val up: Boolean) : ScreenAction
    data object Back : ScreenAction
    data class Wait(val seconds: Int) : ScreenAction
    data object NeedScreenshot : ScreenAction
    data class Done(val summary: String) : ScreenAction
    data class Fail(val reason: String) : ScreenAction
}

/** 최근 행동 목록에 들어갈 한 줄. */
fun ScreenAction.describe(): String = when (this) {
    is ScreenAction.Tap -> "tap $index"
    is ScreenAction.TapXY -> "tap_xy $x,$y '$label'"
    is ScreenAction.TypeText -> "type $index \"$text\""
    is ScreenAction.Scroll -> "scroll ${if (up) "up" else "down"}" + (index?.let { " $it" } ?: "")
    ScreenAction.Back -> "back"
    is ScreenAction.Wait -> "wait $seconds"
    ScreenAction.NeedScreenshot -> "need_screenshot"
    is ScreenAction.Done -> "done"
    is ScreenAction.Fail -> "fail"
}

private val RISKY = listOf("결제", "구매", "구입", "충전", "송금", "이체", "전송", "보내기", "삭제", "탈퇴", "해지", "구독")

/** 되돌리기 힘든 버튼인지. 공백을 무시하고 위험 단어가 들어 있으면 true. */
fun isRisky(label: String): Boolean {
    val s = label.filterNot { it.isWhitespace() }
    return RISKY.any { s.contains(it) }
}

object ScreenTools {
    private fun t(name: String, desc: String, required: List<String> = emptyList(), props: Map<String, Pair<String, String>> = emptyMap()) =
        ToolCatalog.tool(name, desc, required, props)

    val specs: List<ToolSpec> = listOf(
        t("tap", "번호 항목을 누른다", listOf("index"), mapOf("index" to ("integer" to "화면 목록의 번호"))),
        t("tap_xy", "화면 좌표를 누른다(스크린샷을 볼 때)", listOf("x", "y", "label"), mapOf(
            "x" to ("integer" to "가로 0~1000"),
            "y" to ("integer" to "세로 0~1000"),
            "label" to ("string" to "누르는 것의 글자나 모양(필수)"),
        )),
        t("type_text", "입력칸에 글자를 넣는다", listOf("index", "text"), mapOf(
            "index" to ("integer" to "입력칸 번호"),
            "text" to ("string" to "넣을 글자"),
        )),
        t("scroll", "화면을 스크롤한다", listOf("direction"), mapOf(
            "direction" to ("string" to "up 또는 down"),
            "index" to ("integer" to "스크롤 영역 번호(없으면 가장 큰 영역)"),
        )),
        t("back", "뒤로 가기를 누른다"),
        t("wait", "로딩이나 광고를 기다린다", listOf("seconds"), mapOf("seconds" to ("integer" to "1~5초"))),
        t("need_screenshot", "다음 화면을 이미지로 보여 달라고 한다"),
        t("done", "목표를 끝냈다", listOf("summary"), mapOf("summary" to ("string" to "사용자에게 할 한국어 한 문장"))),
        t("fail", "목표를 할 수 없다", listOf("reason"), mapOf("reason" to ("string" to "사용자에게 할 한국어 한 문장"))),
    )

    fun parse(name: String, args: String): Result<ScreenAction> = runCatching {
        val o = try {
            EveJson.parseToJsonElement(args.ifBlank { "{}" }).jsonObject
        } catch (e: Exception) {
            throw IllegalArgumentException("인자 JSON 형식 오류")
        }
        when (name) {
            "tap" -> ScreenAction.Tap(o.int("index"))
            "tap_xy" -> ScreenAction.TapXY(o.coord("x"), o.coord("y"), o.str("label"))
            "type_text" -> ScreenAction.TypeText(o.int("index"), o.str("text"))
            "scroll" -> ScreenAction.Scroll(
                (o["index"] as? JsonPrimitive)?.intOrNull,
                when (o.str("direction").lowercase()) {
                    "up" -> true
                    "down" -> false
                    else -> throw IllegalArgumentException("direction은 up 또는 down")
                },
            )
            "back" -> ScreenAction.Back
            "wait" -> ScreenAction.Wait(o.int("seconds").also { require(it in 1..5) { "seconds는 1~5" } })
            "need_screenshot" -> ScreenAction.NeedScreenshot
            "done" -> ScreenAction.Done(o.str("summary"))
            "fail" -> ScreenAction.Fail(o.str("reason"))
            else -> throw IllegalArgumentException("알 수 없는 도구: $name")
        }
    }

    private fun JsonObject.int(k: String): Int =
        (this[k] as? JsonPrimitive)?.intOrNull ?: throw IllegalArgumentException("$k 누락 또는 정수 아님")

    private fun JsonObject.coord(k: String): Int = int(k).also { require(it in 0..1000) { "$k 범위는 0~1000" } }

    private fun JsonObject.str(k: String): String =
        (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("$k 누락")
}
