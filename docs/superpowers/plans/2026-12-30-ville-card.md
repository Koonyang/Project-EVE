# 빌레 카드 계획

설계: `docs/superpowers/specs/2026-12-30-ville-card-design.md`

1. `core/card/CardDeck` — 순서·교체·종류별 시간. 테스트 `CardDeckTest`.
2. `app/card/` — `VilleFaceArt`(얼굴 그림, `VilleFace`와 같이 씀), `CardWindow`(그리기), `VilleCards`(언제 무엇을 띄울지), `VilleNotices`(알림+카드+소리). 소리는 `tools/sound/gen_ville_chime.py`가 만든 `res/raw/ville_chime.wav`.
3. 알림 만드는 곳을 모두 `VilleNotices`로. 앱 밖에서 뜨는 토스트는 `VilleCards.result`로.
4. 확인: `WakeBubble`·`AwareBubble`·`ScreenOverlay.confirm`을 카드로, 무응답 1분.
5. 화면 조작·녹화·캡처 중 `VilleCards.held`.
6. 테스트 `VilleCardsTest`: 잠금, 대기, 6초, 알림 지움, 꺼 둔 종류, 접근성 꺼짐, 0.5초 방지. 전체 검증, README.
