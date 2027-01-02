package dev.eve.assistant.food

import dev.eve.assistant.EveApp
import eve.core.food.FoodAsk
import eve.core.food.FoodData
import eve.core.food.FoodPick
import eve.core.food.FoodRecent
import eve.core.food.FoodText
import eve.core.food.Martestro
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** 오늘 뭐 먹지: 마르테스트로의 추천을 받아 고르고, 권한 메뉴를 적어 둔다. */
class Food(
    private val app: EveApp,
    private val today: () -> LocalDate = LocalDate::now,
    private val load: suspend () -> FoodData? = { Martestro(http).load() },
) {
    suspend fun answer(ask: FoodAsk): String {
        val s = app.settings
        val marts = s.foodMarts.ifEmpty { return FoodText.NO_MART }
        val data = load() ?: return FoodText.FAILED
        val day = today()
        val picks = FoodPick.pick(data, marts, ask, FoodRecent.decode(s.foodRecent, day).keys, day)
        if (picks.isNotEmpty()) s.foodRecent = FoodRecent.add(s.foodRecent, picks.map { it.menu.name }, day)
        return FoodText.write(data, marts, picks, day)
    }

    private companion object { val http by lazy { OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build() } }
}
