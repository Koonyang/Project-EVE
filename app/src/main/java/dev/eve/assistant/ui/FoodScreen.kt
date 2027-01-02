package dev.eve.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.eve.assistant.EveApp
import eve.core.food.FoodMart

/** 오늘 뭐 먹지: 장 보는 마트 고르기. */
@Composable
fun FoodSettings(app: EveApp, modifier: Modifier = Modifier) {
    var marts by remember { mutableStateOf(app.settings.foodMarts) }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("\"오늘 뭐 먹지?\"라고 물으면 고른 마트의 오늘 할인 재료로 메뉴를 골라요. 위치나 대화는 마르테스트로에 보내지 않아요.")
        Text("장 보는 마트", style = MaterialTheme.typography.titleSmall)
        FoodMart.entries.forEach { m ->
            ToggleRow(m.label, if (m.bundle) "가격은 1+1 같은 행사대로 샀을 때 기준이에요." else "전단 할인", m in marts) { on ->
                marts = if (on) marts + m else marts - m
                app.settings.foodMarts = marts
            }
        }
        Text("못 먹는 음식은 \"나 새우 못 먹어, 기억해\"처럼 말해 두세요. 재료표가 완전하지 않을 수 있으니 알레르기가 있으면 만들기 전에 꼭 확인하세요.", style = MaterialTheme.typography.bodySmall, color = EveColors.SubText)
    }
}
