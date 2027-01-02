# 오늘 뭐 먹지 계획

**Spec:** `docs/superpowers/specs/2027-01-02-ville-food-design.md` · 이 세션에서 바로 실행.

- [x] **1. 마르테스트로 데이터**: `scripts/build_ville.js`의 `buildVille(L, today)` → `data/ville.json`. `build.js`가 부르고 워크플로가 커밋. 후식·기타와 아직 시작 안 한 할인 제외, 마트당 150개. 재료 오인식(새우깔·오리온·우삼겹·새우치킨·컵떡볶이) 수정. 확인: `node test/test.js`.
- [x] **2. core/food**: `FoodMart`, `FoodData.parse`, `FoodPick.pick(data, marts, ask, recent, today)`, `FoodText`, `MartestroClient`. 확인: `FoodTest`.
- [x] **3. 도구**: `Action.FoodPick` + `suggest_meal`, `ClaimCheck.LOOKUPS`, `BarCards`(링크), `EvalCases`·`FakePhone`.
- [x] **4. app**: `app/food/Food.kt`, 설정 화면(22), 백업 칸, 카드 누르면 열기. 확인: Robolectric.
- [x] **5. 검증**: CLAUDE.md의 푸시 전 검증 전체, README·CLAUDE.md.

**눈여겨볼 것:** 마트를 하나도 안 고름 / 조건에 맞는 메뉴 없음 / 파일 모양이 바뀜 / 인터넷 끊김 / 최근 메뉴만 남음.
