package eve.core.tools

import eve.core.Action
import eve.core.FunctionSpec
import eve.core.ToolSpec
import eve.core.axiom.UsageEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** 폰이 잠겼을 때의 규칙([eve.core.decide]). 잠금이 풀려 있으면 [CONTACT]만 확인을 받고 나머지는 바로 한다. */
enum class LockRule {
    /** 누가 말해도 한다(알람, 계산, 검색). */
    ANYONE,
    /** 본인 목소리면 한다(기억, 캘린더). */
    OWNER_VOICE,
    /** 늘 잠금을 풀어야 한다(화면 읽기, 통역). */
    UNLOCK,
    /** 잠금 규칙을 켰고 본인 목소리면 한다(연락처 찾기). */
    LOOKUP,
    /** 문자·전화. 즐겨찾기 연락처인지, 말투가 맞는지까지 본다. */
    CONTACT,
    /** 그 밖의 앱 동작. 말투까지 맞아야 확인을 받고 한다. */
    APP,
}

/** 도구 하나의 모든 것. 새 도구는 정의 하나를 만들고 [eve.core.ToolCatalog] 목록에 넣는다. */
class Tool<A : Action>(
    val type: Class<A>,
    val spec: ToolSpec,
    val lock: LockRule,
    private val usage: ((A, UsageEvent) -> UsageEvent)?,
    private val confirm: (A, who: String) -> Pair<String, String>,
    val parse: JsonObject.() -> A,
) {
    val name: String get() = spec.function.name

    /** 사용 기록 한 줄. 기록하지 않는 도구면 null. */
    fun usageOf(action: Action, at: Long): UsageEvent? = usage?.invoke(type.cast(action), UsageEvent(at, name))

    /** 확인 창의 제목과 내용. who: 문자·전화 상대(그 밖에는 빈 문자열). */
    fun confirmText(action: Action, who: String): Pair<String, String> = confirm(type.cast(action), who)
}

/** 인자 하나. */
class Param(val name: String, val type: String, val desc: String, val required: Boolean)

internal fun text(name: String, desc: String) = Param(name, "string", desc, true)
internal fun optText(name: String, desc: String) = Param(name, "string", desc, false)
internal fun number(name: String, desc: String) = Param(name, "integer", desc, true)
internal fun optNumber(name: String, desc: String) = Param(name, "integer", desc, false)
internal fun optNumbers(name: String, desc: String) = Param(name, "array", desc, false)

internal fun flag(name: String, desc: String) = Param(name, "boolean", desc, false)

/** usage를 넣은 도구만 사용 기록에 남는다. 대화 원문·번호·검색어·주소는 넣지 말 것. */
internal inline fun <reified A : Action> tool(
    name: String,
    desc: String,
    vararg params: Param,
    lock: LockRule,
    noinline usage: ((A, UsageEvent) -> UsageEvent)? = null,
    noinline confirm: (A, String) -> Pair<String, String> = { a, _ -> "실행" to a.toString() },
    noinline parse: JsonObject.() -> A,
) = Tool(A::class.java, toolSpec(name, desc, *params), lock, usage, confirm, parse)

/** 도구 이름만 기록한다. */
internal val nameOnly: (Action, UsageEvent) -> UsageEvent = { _, e -> e }

fun toolSpec(name: String, desc: String, vararg params: Param) = ToolSpec(function = FunctionSpec(name, desc, buildJsonObject {
    put("type", "object")
    putJsonObject("properties") {
        params.forEach { p ->
            putJsonObject(p.name) {
                put("type", p.type)
                put("description", p.desc)
                if (p.type == "array") putJsonObject("items") { put("type", "integer") }
            }
        }
    }
    putJsonArray("required") { params.filter { it.required }.forEach { add(JsonPrimitive(it.name)) } }
}))
