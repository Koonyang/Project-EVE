package eve.core.tools

import eve.core.calendar.parseWhen
import java.time.ZoneOffset
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** 도구 인자 꺼내기. 틀리면 AI가 읽고 고칠 수 있는 말로 IllegalArgumentException을 던진다. */

internal const val WHEN_DESC = "YYYY-MM-DD(종일) 또는 YYYY-MM-DDTHH:mm"

internal fun bad(message: String): Nothing = throw IllegalArgumentException(message)

internal fun JsonObject.optInt(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.int(k: String): Int = optInt(k) ?: bad("$k 누락 또는 정수 아님")

internal fun JsonObject.optStr(k: String): String? =
    (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

/** true/false. 글자로 "true"를 보내는 모델도 있다. */
internal fun JsonObject.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.content.equals("true", ignoreCase = true)

internal fun JsonObject.str(k: String): String = optStr(k) ?: bad("$k 누락")

internal fun JsonObject.date(k: String): String =
    str(k).also { require(it.length == 10 && parseWhen(it, ZoneOffset.UTC) != null) { "$k 형식 오류(YYYY-MM-DD)" } }

/** 날짜 또는 날짜와 시각. */
internal fun JsonObject.whenStr(k: String): String =
    str(k).also { require(parseWhen(it, ZoneOffset.UTC) != null) { "$k 형식 오류(YYYY-MM-DD 또는 YYYY-MM-DDTHH:mm)" } }

internal fun JsonObject.optWhen(k: String): String? = optStr(k)?.let { whenStr(k) }

/** 날짜만 있는 값은 받지 않는다. */
internal fun JsonObject.clock(k: String): String =
    whenStr(k).also { require(it.length > 10) { "$k 형식 오류(YYYY-MM-DDTHH:mm)" } }

internal fun JsonObject.optClock(k: String): String? = optStr(k)?.let { clock(k) }
