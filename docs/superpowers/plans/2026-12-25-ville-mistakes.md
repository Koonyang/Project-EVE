# 틀린 답 모음 구현 계획

**Goal:** 틀린 답을 버튼과 고치는 말로 폰에 모아 복사한다.
**Architecture:** 뽑기·보관·복사 글은 `core/feedback/Mistakes.kt`(순수 함수), `app`은 암호화 파일·버튼·설정 화면만.
**Spec:** docs/superpowers/specs/2026-12-25-ville-mistakes-design.md

## Review Focus
1. 고치는 말을 여러 번 함 → 한 번만 저장, 처음 고친 말 유지 (Task 1)
2. 직전이 오류 메시지 → 그 앞의 진짜 답을 저장 (Task 2)
3. 잠금 중 남의 말 → 자동 저장 안 함 (Task 2)
4. 저장 파일이 깨짐 → 빈 목록 (Task 1)
5. 아주 긴 도구 결과 → 잘라서 저장 (Task 1)

### Task 1: core
Files: `core/src/main/kotlin/eve/core/feedback/Mistakes.kt`, 테스트 `MistakesTest.kt`
Produces: `Mistake`, `MistakeBook`, `Mistakes.capture(history, at, model, note, version): Mistake?`, `toggle`, `addAuto(book, m, fix)`, `remove`, `format(items, zone)`, `encode`, `decode`
- [x] 실패하는 테스트 → 구현 → 통과

### Task 2: app
Files: `data/MistakeStore.kt`, `data/TalkFile.kt`(파일 이름 인자), `ChatController.kt`, `ChatScreen.kt`, `EveIcons.kt`, `ui/MistakesScreen.kt`, `SettingsHost.kt`, README, `docs/eval.md`, 테스트 `ChatControllerTest`·`ScreensTest`
- [x] 실패하는 테스트 → 구현 → CLAUDE.md의 전체 검증 → 커밋·푸시
