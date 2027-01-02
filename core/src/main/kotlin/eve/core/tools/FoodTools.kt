package eve.core.tools

import eve.core.Action
import eve.core.food.FoodAsk
import kotlinx.serialization.json.JsonObject

private fun JsonObject.words(k: String) = optStr(k).orEmpty().split(',', '/').map { it.trim() }.filter { it.isNotEmpty() }

internal val suggestMeal = tool<Action.SuggestMeal>(
    "suggest_meal", "집에서 해 먹을 메뉴를 사용자가 장 보는 마트의 오늘 할인 재료로 골라 준다. '오늘 뭐 먹지', '저녁 메뉴 추천해 줘'처럼 먹을 것을 골라 달라고 할 때 쓰고, " +
        "'고기 말고', '더 싼 거', '다른 거'라고 하면 앞의 조건에 더해 다시 부른다. 외식이나 식당 찾기에는 쓰지 않는다. 결과에 없는 메뉴나 가격을 보태지 않는다",
    optText("avoid", "뺄 재료, 쉼표로. 지금 말한 것과 기억에 있는 알레르기·못 먹는 것·싫어하는 것을 모두 재료 이름으로 풀어 쓴다. 예: 고기면 돼지고기,소고기,닭고기,오리고기,햄,소시지,베이컨"),
    optText("want", "이 중 하나는 들어가야 하는 재료나 종류, 쉼표로. 사용자가 말했을 때만. 예: 국물이면 국,찌개,탕"),
    flag("cheap", "싼 것부터면 true"),
    flag("easy", "재료가 적고 간단한 것만이면 true"),
    lock = LockRule.OWNER_VOICE,
) { Action.SuggestMeal(FoodAsk(words("avoid"), words("want"), bool("cheap"), bool("easy"))) }
