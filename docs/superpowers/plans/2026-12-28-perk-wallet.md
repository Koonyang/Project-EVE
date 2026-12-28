# 혜택 지갑 구현 계획

**Goal:** 저장한 혜택을 결제 전에 알려준다.
**Architecture:** 판단은 `core/perk`(순수 함수), `app`은 암호화 파일·말풍선·알림·화면만.
**Spec:** docs/superpowers/specs/2026-12-28-perk-wallet-design.md

## Review Focus
1. "쿠팡"과 "쿠팡이츠", "이마트"와 "이마트24"를 섞지 않는다 (Task 1)
2. 주문 내역의 "재주문하기"나 완료 화면에는 안 뜬다 (Task 1)
3. "전월 30만 원 이상"을 최소 결제 금액으로 읽지 않는다 (Task 1)
4. 만료 당일 이른 아침에 예약이 헛돌지 않는다 (Task 1)
5. 화면 인식이 켜져 있어도 주문 화면이 AI로 안 간다 (Task 3)

### Task 1: core 판단
Files: `core/perk/{Perk,PerkPlaces,PerkDesk,PerkAlerts,Checkout}.kt`, 테스트 `perk/PerkTest.kt`
Produces: `Perk`, `PerkBook(encode/decode)`, `Benefit.parse(text)`, `PerkPlaces.matches(perk, where, broad)`, `PerkDesk.run/usable/make/put/remove/missed`, `PerkAlerts.due/next/mark`, `Checkout.read(texts): Order?`, `Checkout.bubble(book, where, order, today)`
- [x] 실패하는 테스트 → 구현 → 통과

### Task 2: 도구·프롬프트·백업
Files: `Action.kt`, `tools/PerkTools.kt`, `ToolCatalog.kt`, `ClaimCheck.kt`, `SystemPrompt.kt`, `BackupData.kt`, `EvalCases.kt`, `FakePhone.kt`
- [x] 실패하는 테스트 → 구현 → 통과

### Task 3: app
Files: `data/PerkStore.kt`, `exec/PerkHandler.kt`, `aware/PerkNotices.kt`, `ScreenWatcher.kt`, `AwareBubble.kt`, `PayLog.kt`, `EveApp.kt`, `PhoneData.kt`, `BackupRepository.kt`, `ui/PerkScreen.kt`, `SettingsHost.kt`, README, 테스트 `PerkFlowTest`·`ScreensTest`
- [x] 실패하는 테스트 → 구현 → CLAUDE.md의 전체 검증 → 커밋·푸시
