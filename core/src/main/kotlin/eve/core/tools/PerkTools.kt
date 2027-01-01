package eve.core.tools

import eve.core.Action
import eve.core.life.LifeNumbers
import eve.core.perk.PerkKind

internal val perkTools = listOf<Tool<*>>(
    tool<Action.SavePerk>(
        "save_perk", "사용자가 가진 쿠폰·멤버십·카드·포인트의 혜택을 혜택 지갑에 저장하거나 고친다. 쓸 곳이나 혜택이 다르면 한 건씩 여러 번 부른다",
        optText("kind", "coupon|membership|card|point. 새로 저장할 때 필수"),
        optText("name", "짧은 이름. 예: 신한 딥드림 카드, KT 멤버십, 올리브영 쿠폰. 새로 저장할 때 필수"),
        optText("benefit", "혜택을 짧은 말로. 예: 10% 할인 최대 5천 원, 천 원당 100원 할인, 2만 원 이상 3천 원 할인. 모르면 지어내지 말 것. 새로 저장할 때 필수"),
        optText("places", "쓸 수 있는 가게·앱·업종을 쉼표로. 예: GS25, 배달의민족, 편의점. 어디서나 되면 '어디서나'"),
        optText("until", "마지막 날 YYYY-MM-DD"),
        optText("note", "전월 실적, 월 한도처럼 따로 확인할 조건"),
        optText("app", "쓸 때 여는 앱 이름"),
        optText("target", "이미 저장한 것을 고칠 때만 그 이름"),
        flag("from_web", "웹에서 찾은 내용이면 true"),
        flag("confirmed", "웹에서 찾은 내용을 보여 주고 사용자가 맞다고 했을 때만 true"),
        lock = LockRule.OWNER_VOICE,
    ) {
        val target = optStr("target")
        if (target == null) { str("kind"); str("name"); str("benefit") }
        Action.SavePerk(
            optStr("kind")?.let { PerkKind.of(it) ?: bad("kind는 coupon, membership, card, point 중 하나") },
            optStr("name"), optStr("benefit"), optStr("places")?.split(',', '、')?.map { it.trim() }?.filter { it.isNotEmpty() },
            optStr("until")?.let { date("until") }, optStr("note"), optStr("app"), target, bool("from_web"), bool("confirmed"),
        )
    },
    tool<Action.FindPerk>(
        "find_perk", "결제할 때 쓸 수 있는 저장된 혜택을 이득이 큰 순서로 찾는다. 가진 쿠폰·혜택을 모두 물을 때도 쓴다",
        optText("where", "가게·앱·업종. 예: GS25, 편의점, 배달의민족. 전부 보려면 생략"),
        optText("amount", "결제할 금액을 말한 그대로. 예: 2만 원"),
        lock = LockRule.OWNER_VOICE,
    ) {
        Action.FindPerk(optStr("where"), said("amount")?.let { LifeNumbers.won(it) ?: bad("금액 '$it'을(를) 읽을 수 없음") })
    },
    tool<Action.RemovePerk>(
        "remove_perk", "다 쓴 쿠폰이나 없어진 혜택을 혜택 지갑에서 지운다",
        text("target", "지울 혜택의 이름. 예: 배민 쿠폰. 이름 없이 '방금 거'라고만 했을 때만 '마지막'"),
        lock = LockRule.OWNER_VOICE,
    ) { Action.RemovePerk(str("target")) },
    tool<Action.ShowBarcode>(
        "show_barcode", "저장한 멤버십·쿠폰의 바코드를 계산대에서 찍을 수 있게 화면에 크게 띄운다",
        text("target", "혜택 이름. 예: KT 멤버십"),
        lock = LockRule.UNLOCK, usage = nameOnly,
    ) { Action.ShowBarcode(str("target")) },
    tool<Action.SaveBarcode>(
        "save_barcode", "지금 화면에 보이는 바코드나 QR을 폰 안에서 읽어 혜택 지갑에 저장한다. 번호는 너에게 보이지 않는다",
        text("name", "무슨 바코드인지 짧은 이름. 예: KT 멤버십, 스타벅스 쿠폰. 이미 저장한 혜택이면 그 이름 그대로. 짐작할 수 없으면 물어볼 것"),
        optText("kind", "coupon|membership|card|point"),
        lock = LockRule.UNLOCK, usage = nameOnly,
    ) { Action.SaveBarcode(str("name"), optStr("kind")?.let { PerkKind.of(it) ?: bad("kind는 coupon, membership, card, point 중 하나") }) },
    tool<Action.CompareBarcode>(
        "compare_barcode", "혜택 지갑에 저장한 바코드·QR이 지금 화면에 보이는 것과 같은지 폰 안에서 견줘 같음/다름만 알려 준다. 번호는 너에게 보이지 않는다",
        text("target", "저장한 혜택 이름. 예: KT 멤버십"),
        lock = LockRule.UNLOCK, usage = nameOnly,
    ) { Action.CompareBarcode(str("target")) },
)
