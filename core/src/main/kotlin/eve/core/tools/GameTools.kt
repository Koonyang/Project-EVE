package eve.core.tools

import eve.core.Action

internal val gameTools = listOf<Tool<*>>(
    tool<Action.GenshinStatus>(
        "genshin_status", "게임 원신의 지금 레진, 오늘 일일 의뢰(일퀘)를 했는지, 물질 변환기를 언제 쓸 수 있는지 본다",
        lock = LockRule.OWNER_VOICE,
    ) { Action.GenshinStatus },
    tool<Action.SilverStatus>(
        "silver_energy", "게임 실버 팰리스의 기력(에너지)과 자유 일정표가 지금 얼마인지, 언제 꽉 차는지 본다",
        lock = LockRule.OWNER_VOICE,
    ) { Action.SilverStatus },
    tool<Action.SetSilverEnergy>(
        "set_silver_energy", "게임 실버 팰리스의 남은 기력(에너지)이나 자유 일정표를 사용자가 말한 값으로 고쳐 적는다. 사용자가 숫자를 말했을 때만, 말한 것만 넣는다",
        optNumber("energy", "남은 기력. 무엇인지 말하지 않았으면 이것"),
        optNumber("free", "남은 자유 일정표"),
        lock = LockRule.OWNER_VOICE,
    ) {
        val energy = optInt("energy"); val free = optInt("free")
        if (energy == null && free == null) bad("energy나 free 중 하나는 있어야 함")
        if (listOfNotNull(energy, free).any { it !in 0..999 }) bad("값은 0~999")
        Action.SetSilverEnergy(energy, free)
    },
)
