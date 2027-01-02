# 아침 브리핑 1단계 — 카드

설계: `docs/superpowers/specs/2027-01-01-ville-morning-brief-design.md`. 게임은 다음 단계라 이 단계에는 줄이 없다.

- [x] `core/brief/OpenMeteo`: 좌표를 소수 둘째 자리로 줄여 묻고 `Weather`로 읽는다. 실패하면 null.
- [x] `core/brief/Brief`: `BriefTime.due`(5~12시, 하루 한 번), `BriefText.write`(날씨·일정·혜택·지출 → 제목과 줄, 읽을 말), `briefPerks`.
- [x] `PerkAlerts.markShown`: 브리핑에 보인 것만 10시 알림을 끝낸 것으로 한다.
- [x] 도구 `daily_brief`, `ClaimCheck.LOOKUPS`, `BarCards`, 평가 문제.
- [x] `app/brief/MorningBrief`: 재료 모으기(하나가 늦거나 실패해도 나머지), 잠금 풀 때 카드, 접근성이 꺼져 있으면 8시 알림, [읽어 줘].
- [x] 설정 화면(기본 꺼짐, 항목별), 백업(`AutoFeature.BRIEF`, 형식 6), README.
- [x] 전체 검증 후 푸시.

## 놓치기 쉬운 것
- 보여 줄 게 하나도 없으면 띄우지 않고, 본 것으로 치지도 않는다.
- 날씨가 늦으면 날씨만 빼고 띄운다.
- 잠금을 연달아 풀어도 한 장만.
- 알림 종류를 꺼 두었으면 혜택의 10시 알림을 건너뛰지 않는다.
- 캘린더 여러 개에 같은 일정이 있으면 한 번만, 끝난 일정은 뺀다.
