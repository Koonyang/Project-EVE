# 지난 대화 기억 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: superpowers:executing-plans. 체크박스로 진행을 표시한다.

**Goal:** 기억을 더 많이 보내고, 지난 대화 요약을 폰에 보관해 새 대화에서도 이어 말한다.

**Architecture:** 보관 규칙과 요약 요청은 `Talks`(순수 함수), 대화 진행·3분 타이머·경쟁 처리는 `TalkKeeper`(core, 저장소·AI·시계 주입). `app`은 암호화 파일과 화면만 연결한다.

**Tech Stack:** Kotlin, coroutines, kotlinx-serialization(core만), Compose

**Spec:** docs/superpowers/specs/2026-12-24-ville-conversation-memory-design.md

## Global Constraints
- 기억 6,000자 / 유휴 3분 / 최근 5개 / 요약 200자 / 90일 / 300개 / 기본 켜짐
- 원문·도구 결과 저장 금지, 저장은 `SecureSettings.seal`
- 요약 실패는 조용히 넘어가고 재시도 없음

## Review Focus
1. 요약을 만드는 사이 "잊어"·모두 지우기·끄기 → 늦게 온 요약을 버린다 (Task 2)
2. 같은 대화 요약 둘이 겹쳐 순서가 뒤집힘 → 최신만 남긴다 (Task 2)
3. 40개를 넘겨 앞부분이 잘린 긴 대화 → 이전 요약을 함께 넘겨 이어 고친다 (Task 2)
4. "매운 거 못 먹음 잊어"인데 요약 문장이 조금 다름 → 낱말로 맞춰 지운다 (Task 1)
5. 저장 파일이 깨지거나 복호화 실패 → 빈 목록으로 시작 (Task 2)

### Task 1: 보관 규칙과 기억 한도
Files: `core/.../memory/Talks.kt`, `MemorySelector.kt`, 테스트 `TalksTest.kt`, `MemorySelectorTest.kt`

Produces: `TalkSummary(id, startedAt, endedAt, text)`, `TalkBook(items, version)`, `Talks.upsert/prune/forget/removeIds/recall/promptBlock/transcript/request/parse/encode/decode`
- [x] 실패하는 테스트 → 구현 → `./gradlew :core:test` 통과 → 커밋

### Task 2: 대화 추적
Files: `core/.../memory/TalkKeeper.kt`, 테스트 `TalkKeeperTest.kt`

Produces: `TalkStore { read(); write() }`, `TalkKeeper.heard(trusted)/answered(history)/end()/forget(texts)/removeIds/clear/promptBlock/recall`, `book: StateFlow<TalkBook>`
- [x] 실패하는 테스트(Review Focus 1·2·3·5 포함) → 구현 → 통과 → 커밋

### Task 3: 앱 연결
Files: `SecureSettings.kt`, `data/TalkFile.kt`, `ChatController.kt`, `AndroidActionExecutor.kt`, `SettingsScreen.kt`, `Tools.kt`, `SystemPrompt.kt`, `README.md`
- [x] 연결 → `./gradlew :core:test :app:lintDebug :app:assembleDebug -q` 통과, 린트 0 → 커밋·푸시
