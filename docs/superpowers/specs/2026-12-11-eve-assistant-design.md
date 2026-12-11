# EVE — 제미나이 대체 AI 비서 (1단계) 설계

## 목적
안드로이드 기본 디지털 어시스턴트(전원/홈 길게 누르기) 자리를 제미나이 대신, 사용자가 고른 클라우드 AI(OpenAI 호환 API)로 대체. AI가 폰 기능을 직접 실행. 본인 전용 APK(스토어 배포 없음).

## 목표 / 비목표 / 실패 조건
- 목표: 기본 비서 등록, 음성·텍스트 입력, AI 도구 호출로 알람·타이머·문자·전화·앱 실행·연락처 검색.
- 비목표(1단계): 화면 자동 조작(접근성, 2단계), iOS, 온디바이스 모델, 스토어 배포.
- 실패 조건: 엉뚱한 사람에게 문자/전화가 가는 것 → 문자 전송·전화 걸기는 실행 전 확인 카드 필수.

## 접근법
1. **(채택) 네이티브 Kotlin + 기능별 Intent/API 직접 연결** — 안정적, 기능은 하나씩 추가.
2. 1 + 접근성 화면 조작 — 범위 넓지만 불안정. 2단계로 미룸.
3. Flutter 등 크로스플랫폼 — 어시스턴트 등록은 어차피 네이티브 필요, iOS 교체 불가라 이점 없음. 기각.

## 설계
- **언어/UI**: Kotlin, Jetpack Compose, minSdk 29, targetSdk 최신. (내 판단)
- **어시스턴트 등록**: `VoiceInteractionService` + `VoiceInteractionSessionService` + `RecognitionService` 스텁. 호출 시 하단 시트 형태 오버레이 세션 UI. 앱 단독 실행 시엔 같은 채팅 화면 + 설정.
- **입력/출력**: 안드로이드 `SpeechRecognizer`(한국어)로 음성→텍스트, 텍스트 입력도 지원. 응답은 화면 표시 + `TextToSpeech`(설정에서 끄기 가능). (내 판단)
- **AI 연결**: OpenAI 호환 `/chat/completions` + `tools`(function calling). 설정: Base URL, API 키, 모델명. 프리셋(OpenAI, OpenRouter, Groq 등) 제공. 키는 Android Keystore로 암호화 저장. HTTP는 OkHttp + kotlinx.serialization. (내 판단)
- **도구(1단계)**:
  - `set_alarm(hour, minute, label?, days?)` — `AlarmClock.ACTION_SET_ALARM`, SKIP_UI
  - `set_timer(seconds, label?)` — `AlarmClock.ACTION_SET_TIMER`
  - `find_contact(name)` — ContactsContract 검색, 후보 반환
  - `send_sms(to, body)` — 확인 카드 후 `SmsManager`
  - `call(to)` — 확인 카드 후 `ACTION_CALL`
  - `open_app(name)` — 설치 앱 라벨 퍼지 매칭 후 launch intent
  - `search_in_app(app, query)` — 앱별 검색 딥링크(유튜브, 네이버, 구글, 플레이스토어, 네이버지도, 카카오맵)로 검색 결과 화면 바로 열기
  - `open_url(url)` — http(s)/앱 스킴 URL을 ACTION_VIEW로 열기
  - 도구 실행 결과는 다시 AI에 넘겨 최종 응답 생성 (루프 최대 5회).
- **권한**: RECORD_AUDIO, SEND_SMS, CALL_PHONE, READ_CONTACTS, SET_ALARM, QUERY_ALL_PACKAGES. 첫 실행 시 안내 화면에서 요청 + "기본 비서로 설정" 바로가기.
- **대화**: 세션 내 대화 기억(메모리), 영구 저장은 안 함. 시스템 프롬프트에 현재 시각·로케일 포함.

## 빌드/배포
- 이 개발 환경은 Android SDK 다운로드(dl.google.com)가 막혀 있어 로컬 빌드 불가 → **GitHub Actions에서 APK 빌드**, 결과물을 Actions 아티팩트로 다운로드. 디버그 서명 APK.
- 로직(도구 파싱, API 요청/응답 직렬화, 앱 이름 매칭)은 JVM 단위 테스트로 검증.

## 빌더 재량
- 화면 디자인 세부, 패키지 구조, 프리셋 목록, 에러 메시지 문구.
