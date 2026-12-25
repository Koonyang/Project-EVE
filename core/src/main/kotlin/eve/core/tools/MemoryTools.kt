package eve.core.tools

import eve.core.Action
import eve.core.memory.MemoryTopic

internal val memoryTools = listOf<Tool<*>>(
    tool<Action.Remember>(
        "remember", "사용자에 대해 오래 기억할 정보를 저장한다(이름, 관계, 취향, 습관 등)",
        text("fact", "기억할 내용 한 문장. 예: 사용자 이름은 수현, 엄마는 연락처에 '어머니'로 저장됨"),
        optText("topic", "profile|people|habits|prefs|corrections|misc 중 하나. 사용자가 네 실수를 고쳐 주면 corrections"),
        lock = LockRule.OWNER_VOICE,
    ) {
        Action.Remember(str("fact"), optStr("topic")?.let { t -> MemoryTopic.entries.firstOrNull { it.name.equals(t, ignoreCase = true) } })
    },
    tool<Action.RecallMemory>(
        "recall_memory", "프롬프트에 없는 기억과 지난 대화 요약을 주제나 낱말로 찾는다",
        text("query", "찾을 낱말 또는 주제(사람, 습관, 취향, 프로필, 교정, 기타)"),
        lock = LockRule.OWNER_VOICE,
    ) { Action.RecallMemory(str("query")) },
    tool<Action.Forget>(
        "forget", "저장된 기억과 그 내용이 든 지난 대화 요약을 지운다",
        text("fact", "지울 기억에 들어 있는 낱말이나 문장"),
        lock = LockRule.OWNER_VOICE,
    ) { Action.Forget(str("fact")) },
)
