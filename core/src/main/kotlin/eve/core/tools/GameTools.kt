package eve.core.tools

import eve.core.Action

internal val gameTools = listOf<Tool<*>>(
    tool<Action.GenshinStatus>(
        "genshin_status", "게임 원신의 지금 레진, 오늘 일일 의뢰(일퀘)를 했는지, 물질 변환기를 언제 쓸 수 있는지 본다",
        lock = LockRule.OWNER_VOICE,
    ) { Action.GenshinStatus },
    tool<Action.SilverStatus>(
        "silver_energy", "게임 실버 팰리스의 기력(에너지)이 지금 얼마인지, 언제 꽉 차는지 본다",
        lock = LockRule.OWNER_VOICE,
    ) { Action.SilverStatus },
    tool<Action.SetSilverEnergy>(
        "set_silver_energy", "게임 실버 팰리스의 남은 기력(에너지)을 사용자가 말한 값으로 고쳐 적는다. 사용자가 숫자를 말했을 때만",
        number("energy", "남은 기력"),
        lock = LockRule.OWNER_VOICE,
    ) { Action.SetSilverEnergy(int("energy").also { if (it !in 0..999) bad("energy는 0~999") }) },
)
