package eve.core.tools

import eve.core.Action
import eve.core.gauge.CountOp
import eve.core.gauge.Direction
import eve.core.gauge.GaugeKind

internal val gaugeTools = listOf<Tool<*>>(
    tool<Action.FindDirection>(
        "compass", "폰의 나침반으로 방위를 재서 그 방향이 어느 쪽인지 알려 주고 바늘 화면을 연다. 동서남북이나 지금 보는 방향을 물을 때. 장소로 가는 길은 아니다",
        optText("to", "찾을 방향: 북, 북동, 동, 남동, 남, 남서, 서, 북서(기본 북)"),
        lock = LockRule.ANYONE,
    ) { Action.FindDirection(optStr("to")?.let { Direction.of(it) ?: bad("to는 동서남북") } ?: Direction.N) },
    tool<Action.Count>(
        "counter", "계수기(숫자 세기)를 올리거나 내리거나 지금 값을 본다. 사람 수나 횟수를 셀 때. 돈·운동 기록은 log_entry",
        text("op", "add|set|reset|show"),
        optNumber("amount", "add면 더할 수(빼려면 음수, 기본 1), set이면 맞출 수"),
        lock = LockRule.ANYONE,
    ) {
        val op = str("op").let { o -> CountOp.entries.firstOrNull { it.wire == o } ?: bad("op는 add|set|reset|show") }
        Action.Count(op, if (op == CountOp.SET) int("amount") else optInt("amount") ?: 1)
    },
    tool<Action.OpenGauge>(
        "open_gauge", "빌레의 측정 화면을 연다. 수평이 맞는지, 작은 물건 길이를 화면에 대고 재기, 눌러서 세기",
        text("kind", "level(수평기)|ruler(자)|counter(계수기)|compass(나침반)"),
        lock = LockRule.APP,
        confirm = { a, _ -> "도구 열기" to a.kind.label },
    ) { Action.OpenGauge(str("kind").let { k -> GaugeKind.entries.firstOrNull { it.wire == k } ?: bad("kind는 level|ruler|counter|compass") }) },
)
