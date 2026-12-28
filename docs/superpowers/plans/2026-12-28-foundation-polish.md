# 기초·UI·아이콘 다듬기 계획

**설계:** `docs/superpowers/specs/2026-12-28-foundation-polish-design.md`
**방식:** 이 세션에서 1→5 차례로. 과제마다 실패하는 테스트 → 구현 → 통과 → 커밋. 마지막에 CLAUDE.md의 전체 검증 후 푸시.

## 지킬 것
- 새 로직은 `core` 순수 함수 + 테스트. 아이콘 라이브러리 추가 금지. 흑백 톤·배치 유지. 린트 0.

## 놓치기 쉬운 것 (해당 과제에서 테스트)
- 찾아보기만 하다 실패한 차례는 지금처럼 깨끗이 되돌린다 (1)
- 도구 실행 중에 멈추면 짝 없는 호출이 다음 요청을 망치지 않는다 (1)
- 새 대화를 누른 뒤 늦게 온 취소가 옛 기록을 되살리지 않는다 (1)
- 글자 칸을 바꿨다가 원래대로 되돌리면 나갈 때 묻지 않는다 (2)
- 목소리 등록 없이 이름 호출을 켜는 경우의 안내가 그대로 뜬다 (2)

## 과제
- [ ] **1. 한 일 기억하기 + 중지**: `core/Unfinished.kt`(+테스트), `ChatController.stop()`, `ChatScreen` 보내기↔■, `ChatControllerTest`
- [ ] **2. 설정 저장**: 스위치류 즉시 저장, 글자 칸만 [저장], 나갈 때 확인(`UnsavedGuard`). `SettingsScreen`·`SettingsHost`·`DepartureSettings`·`AxiomSettings`·`WebSearch`·`Update`
- [ ] **3. 시작 안내**: `core/Onboarding.kt`에 단계 순서·다음 할 일 판단, `OnboardingScreen`은 상태 읽기와 그리기
- [ ] **4. 아이콘**: `EveIcons` 다시 그리기, 새 메뉴 아이콘 3개, 메뉴 아이콘 중복 금지 테스트, 테두리 대비
- [ ] **5. 캐릭터**: `docs/icon-preview.html` 런처 심볼 수정 후 다시 굽기, `ui/VilleFace.kt`, 빈 대화 화면
