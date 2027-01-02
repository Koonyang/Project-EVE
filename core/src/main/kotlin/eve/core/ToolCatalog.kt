package eve.core

import eve.core.tools.LockRule
import eve.core.tools.Tool
import eve.core.tools.appTools
import eve.core.tools.calendarTools
import eve.core.tools.deviceControl
import eve.core.tools.gameTools
import eve.core.tools.gaugeTools
import eve.core.tools.interpret
import eve.core.tools.lifeTools
import eve.core.tools.lookAtScreen
import eve.core.tools.memoryTools
import eve.core.tools.operateScreen
import eve.core.tools.perkTools
import eve.core.tools.phoneTools
import eve.core.tools.runRoutine
import eve.core.tools.scheduleRoutine
import eve.core.tools.str
import eve.core.tools.suggestMeal
import eve.core.tools.text
import eve.core.tools.ticketTools
import eve.core.tools.tool
import eve.core.tools.travelTools
import eve.core.tools.webTools
import kotlinx.serialization.json.jsonObject

object ToolCatalog {
    private val calculate = tool<Action.Calculate>(
        "calculate", "수식을 정확히 계산한다. 숫자 계산은 암산하지 말고 이것을 쓴다",
        text("expr", "계산할 식. 예: 35000/3, 50000*0.85, 3만+2천"),
        lock = LockRule.ANYONE,
    ) { Action.Calculate(str("expr")) }

    private val dailyBrief = tool<Action.DailyBrief>(
        "daily_brief", "오늘의 브리핑: 날씨, 남은 일정, 곧 끝나는 혜택, 지출을 한 번에 모아 준다. '오늘 브리핑 해 줘', '오늘 뭐 있는지 정리해 줘'처럼 하루를 통째로 물을 때만. 하나만 물으면 그 도구를 쓴다",
        lock = LockRule.OWNER_VOICE,
    ) { Action.DailyBrief }

    private val lastWatched = tool<Action.LastWatched>(
        "last_watched", "영상을 보다 잠들어서 빌레가 끈 기록: 언제 껐는지, 무엇을 어디까지 봤는지. '어젯밤에 어디까지 봤지?'처럼 물을 때",
        lock = LockRule.OWNER_VOICE,
    ) { Action.LastWatched }

    /** AI에 보내는 순서 그대로. */
    internal val tools: List<Tool<*>> = phoneTools + appTools + operateScreen + memoryTools + lifeTools + perkTools +
        calculate + lookAtScreen + deviceControl + calendarTools + webTools + travelTools + ticketTools + dailyBrief + lastWatched + suggestMeal + gameTools + gaugeTools + interpret + runRoutine + scheduleRoutine

    private val byName = tools.associateBy { it.name }
    private val byType = tools.associateBy { it.type }

    val specs: List<ToolSpec> = tools.map { it.spec }

    internal fun byName(name: String): Tool<*>? = byName[name]

    fun of(action: Action): Tool<*> = byType[action.javaClass] ?: error("ToolCatalog에 없는 동작: ${action.javaClass.simpleName}")
}

object ToolParser {
    fun parse(name: String, argumentsJson: String): Result<Action> = runCatching {
        val o = try {
            EveJson.parseToJsonElement(argumentsJson.ifBlank { "{}" }).jsonObject
        } catch (e: Exception) {
            throw IllegalArgumentException("인자 JSON 형식 오류")
        }
        val tool = ToolCatalog.byName(name) ?: throw IllegalArgumentException("알 수 없는 도구: $name")
        tool.parse(o)
    }
}
