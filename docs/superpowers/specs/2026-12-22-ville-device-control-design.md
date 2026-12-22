# 빌레 기기 설정 직접 제어 (짧은 설계)

## 의도
손전등·볼륨·방해 금지·미디어 조작을 화면 조작 없이 빠르고 확실하게 처리한다.

## 목표 / 비목표
- 목표: 도구 `device_control(action, value?)` 하나로 아래 동작.
  - `flashlight_on/off` — CameraManager.setTorchMode (권한 불필요)
  - `volume_up/down/set/mute` — 기본 미디어 볼륨, "벨소리"면 벨소리 볼륨(`stream` 인자). `set`은 0~100%
  - `dnd_on/off` — NotificationManager.setInterruptionFilter. 방해 금지 접근 권한이 없으면 안내 문구 반환 + 설정 화면 열기
  - `media_play/pause/next/previous` — AudioManager.dispatchMediaKeyEvent
- 비목표: 밝기·와이파이 등 기타 설정, 루틴 단계로 쓰기(나중에 별도).

## 제약
- 되돌릴 수 있는 동작 → ConfirmGate 없이 즉시 실행.
- 인자 해석·퍼센트↔볼륨 단계 변환은 core 순수 함수 + 테스트. app은 안드로이드 API 연결만.
- 결과는 짧은 문장("손전등 켬", "미디어 볼륨 40%")으로 AI에 돌려준다.

## 접근 방식
- 채택: 전용 도구 + 안드로이드 API 직접 호출 — 빠르고 확실함.
- 기각: 화면 조작(operate_screen)으로 처리 — 느리고 기기마다 깨짐. 설정 화면만 열기 — 사용자가 직접 해야 함.

## 빌더 재량
- 도구 스키마 세부(enum 이름), 볼륨 up/down 단계 크기, 손전등 사용 불가 기기 처리 문구.
