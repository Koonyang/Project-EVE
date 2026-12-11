# EVE 1단계 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 제미나이 자리를 대체하는 안드로이드 기본 어시스턴트 앱. OpenAI 호환 API의 tool calling으로 알람·타이머·연락처·문자·전화·앱 실행.

**Architecture:** 순수 Kotlin/JVM `:core` 모듈(모델, API 클라이언트, 도구 파싱, 에이전트 루프, 앱 매칭)은 로컬에서 테스트. 안드로이드 `:app` 모듈(UI, VoiceInteractionService, 실제 실행기)은 SDK가 있는 GitHub Actions에서만 빌드. `settings.gradle.kts`는 SDK가 있을 때만 `:app`을 포함.

**Tech Stack:** Kotlin 2.0.21, Gradle 8.14.3(wrapper), kotlinx.serialization, kotlinx.coroutines, OkHttp 4 + MockWebServer, JUnit 5; 앱: AGP 8.7.x, Jetpack Compose(BOM), minSdk 29, target/compileSdk 35, JDK 17.

**Spec:** `docs/superpowers/specs/2026-12-11-eve-assistant-design.md`

## Global Constraints
- minSdk 29, 패키지명 `dev.eve.assistant`(app), `eve.core`(core).
- 문자 전송·전화 걸기는 사용자 확인 없이 절대 실행 금지.
- 에이전트 도구 루프 최대 5회.
- API 키는 Android Keystore(AES/GCM)로 암호화 후 저장. 평문 로그 금지.
- 대화는 세션 메모리에만, 디스크 저장 금지.
- UI 문구·시스템 프롬프트 한국어.

## Review Focus
1. AI가 깨진 JSON 인자/없는 도구 이름을 보냄 → 크래시 없이 오류 문자열을 tool 결과로 AI에 돌려줌 (Task 2, 4 테스트).
2. 같은 이름 연락처 여러 명 → `find_contact`가 후보 목록 반환, 확인 카드에 이름+번호 표시 (Task 2 프롬프트 지시, Task 6 수동 확인).
3. API 401/네트워크 오류/비JSON 응답 → 사용자에게 읽을 수 있는 오류 메시지, 크래시 없음 (Task 3 테스트).
4. Base URL 끝 슬래시 유무 (`https://api.openai.com/v1` vs `.../v1/`) → 동일하게 `/chat/completions`로 정규화 (Task 3 테스트).
5. 도구 루프가 5회 넘게 이어짐 → 중단하고 "작업이 너무 길어져 중단했어요." 반환 (Task 4 테스트).

---

### Task 1: Gradle 스캐폴딩 + CI + 채팅 모델

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/wrapper/*`, `gradlew`, `gradlew.bat`, `.gitignore`
- Create: `core/build.gradle.kts`, `core/src/main/kotlin/eve/core/ChatModels.kt`
- Create: `.github/workflows/android.yml`
- Test: `core/src/test/kotlin/eve/core/ChatModelsTest.kt`

**Interfaces:**
- Produces (`ChatModels.kt`, 모두 `@Serializable`, OpenAI 필드명은 `@SerialName`으로 snake_case):
  - `data class ChatMessage(role: String, content: String? = null, toolCalls: List<ToolCall>? = null /*tool_calls*/, toolCallId: String? = null /*tool_call_id*/)`
  - `data class ToolCall(id: String, type: String = "function", function: FunctionCall)`; `data class FunctionCall(name: String, arguments: String)`
  - `data class ToolSpec(type: String = "function", function: FunctionSpec)`; `data class FunctionSpec(name: String, description: String, parameters: JsonObject)`
  - `data class ChatRequest(model: String, messages: List<ChatMessage>, tools: List<ToolSpec>? = null)`; `data class ChatResponse(choices: List<Choice>)`; `data class Choice(message: ChatMessage)`
  - `val EveJson: Json` (`ignoreUnknownKeys = true`, `explicitNulls = false`, `encodeDefaults = true`)

- [ ] **Step 1:** `settings.gradle.kts`: `include(":core")`; `:app`은 `System.getenv("ANDROID_HOME") != null || file("local.properties").exists()`일 때만 include. 플러그인 버전은 루트 `build.gradle.kts`에 `apply false`로 선언. `gradle wrapper --gradle-version 8.14.3` 실행.
- [ ] **Step 2: 실패 테스트** `ChatModelsTest`:
  - `parsesToolCallResponse`: `{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"set_alarm","arguments":"{\"hour\":7,\"minute\":0}"}}]}}],"usage":{}}` → `choices[0].message.toolCalls!![0].function.name == "set_alarm"`, id `"c1"`.
  - `encodesToolResultMessage`: `ChatMessage(role="tool", content="ok", toolCallId="c1")` 인코딩 결과에 `"tool_call_id":"c1"` 포함, `"tool_calls"` 미포함.
- [ ] **Step 3:** `./gradlew :core:test` → FAIL(미정의).
- [ ] **Step 4:** `ChatModels.kt` 구현.
- [ ] **Step 5:** `./gradlew :core:test` → PASS.
- [ ] **Step 6:** `.github/workflows/android.yml`: push/workflow_dispatch, ubuntu-latest, `actions/setup-java@v4`(temurin 17), `android-actions/setup-android@v3`, `./gradlew :core:test :app:assembleDebug`, `actions/upload-artifact@v4`로 `app/build/outputs/apk/debug/*.apk`를 `eve-debug-apk` 이름으로 업로드. (`:app`은 Task 6에서 생기므로 그 전엔 `:app:assembleDebug`를 `if [ -d app ]` 조건으로 감쌈.)
- [ ] **Step 7:** 커밋 `build: gradle 스캐폴딩, CI, 채팅 모델`.

### Task 2: 도구 카탈로그 + 파서

**Files:**
- Create: `core/src/main/kotlin/eve/core/Tools.kt`
- Test: `core/src/test/kotlin/eve/core/ToolsTest.kt`

**Interfaces:**
- Produces:
  - `sealed interface Action` — `SetAlarm(hour: Int, minute: Int, label: String?, days: List<Int>?)` (days: 1=일..7=토, `Calendar` 규약), `SetTimer(seconds: Int, label: String?)`, `FindContact(name: String)`, `SendSms(to: String, body: String)`, `Call(to: String)`, `OpenApp(name: String)`, `SearchInApp(app: String, query: String)`, `OpenUrl(url: String)`
  - `object ToolCatalog { val specs: List<ToolSpec> }` — 도구명 `set_alarm`, `set_timer`, `find_contact`, `send_sms`, `call`, `open_app`, `search_in_app`, `open_url`. `send_sms`/`call`의 `to` 설명: "전화번호. 이름만 알면 먼저 find_contact로 번호를 찾을 것".
  - `object ToolParser { fun parse(name: String, argumentsJson: String): Result<Action> }`

- [ ] **Step 1: 실패 테스트**
  - `parsesSetAlarm`: `parse("set_alarm", """{"hour":7,"minute":30,"label":"기상"}""")` → `SetAlarm(7,30,"기상",null)`
  - `rejectsOutOfRangeAlarm`: hour 24 → `isFailure`
  - `rejectsNonPositiveTimer`: seconds 0 → `isFailure`
  - `parsesSendSms`: → `SendSms("01012345678","늦어")`
  - `failsOnMalformedJson`: `parse("call", "{to:")` → `isFailure`, 예외 없음
  - `failsOnUnknownTool`: `parse("delete_all", "{}")` → `isFailure`, 메시지에 `"알 수 없는 도구"` 포함
  - `parsesSearchInApp`: `parse("search_in_app", """{"app":"유튜브","query":"밤수록"}""")` → `SearchInApp("유튜브","밤수록")`
  - `rejectsNonUrl`: `parse("open_url", """{"url":"그냥 글자"}""")` → `isFailure` (`scheme://` 형식 필요)
  - `catalogHasEightTools`: `ToolCatalog.specs.map{it.function.name}.toSet()` == 위 8개
- [ ] **Step 2:** `./gradlew :core:test --tests '*ToolsTest'` → FAIL.
- [ ] **Step 3:** 구현. 파싱은 `EveJson.parseToJsonElement` 후 필드 추출, 범위 검증(hour 0–23, minute 0–59, seconds > 0, 문자열 비어있지 않음).
- [ ] **Step 4:** 테스트 → PASS.
- [ ] **Step 5:** 커밋 `feat(core): 도구 카탈로그와 파서`.

### Task 3: OpenAI 호환 클라이언트

**Files:**
- Create: `core/src/main/kotlin/eve/core/ChatClient.kt`
- Test: `core/src/test/kotlin/eve/core/OpenAiChatClientTest.kt`

**Interfaces:**
- Produces:
  - `interface ChatClient { suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage }`
  - `class OpenAiChatClient(baseUrl: String, apiKey: String, model: String, http: OkHttpClient = OkHttpClient()) : ChatClient`
  - `class ChatApiException(val userMessage: String, cause: Throwable? = null) : Exception(userMessage)`
  - `fun normalizeBaseUrl(url: String): String` — 공백·끝 `/` 제거.

- [ ] **Step 1: 실패 테스트** (MockWebServer):
  - `sendsAuthAndModel`: 요청 경로 `/v1/chat/completions`, 헤더 `Authorization: Bearer k`, 바디에 `"model":"m"`·`"tools"` 포함, 응답 메시지 content 반환.
  - `trailingSlashNormalized`: baseUrl `server.url("/v1/").toString()` → 경로 `/v1/chat/completions`.
  - `unauthorizedGivesFriendlyError`: 401 → `ChatApiException`, `userMessage`에 `"API 키"` 포함.
  - `serverErrorGivesFriendlyError`: 500 → `ChatApiException`, `userMessage`에 `"500"` 포함.
  - `nonJsonGivesFriendlyError`: 200 + `"<html>"` → `ChatApiException`.
  - `networkFailureGivesFriendlyError`: 서버 종료 후 호출 → `ChatApiException`, `userMessage`에 `"네트워크"` 포함.
- [ ] **Step 2:** 테스트 → FAIL.
- [ ] **Step 3:** 구현. OkHttp 호출은 `Dispatchers.IO`에서. `tools`가 비면 필드 생략. 키는 예외 메시지·로그에 넣지 않음.
- [ ] **Step 4:** 테스트 → PASS.
- [ ] **Step 5:** 커밋 `feat(core): OpenAI 호환 채팅 클라이언트`.

### Task 4: 에이전트 루프 + 시스템 프롬프트

**Files:**
- Create: `core/src/main/kotlin/eve/core/Agent.kt`, `core/src/main/kotlin/eve/core/SystemPrompt.kt`
- Test: `core/src/test/kotlin/eve/core/AgentTest.kt`

**Interfaces:**
- Consumes: `ChatClient`, `ToolCatalog`, `ToolParser`, `Action`
- Produces:
  - `fun interface ActionExecutor { suspend fun execute(action: Action): String }` — 결과 문자열은 AI에 tool 결과로 전달.
  - `class Agent(client: ChatClient, executor: ActionExecutor, maxSteps: Int = 5)` / `suspend fun run(history: MutableList<ChatMessage>, userText: String): String` — history에 user/assistant/tool 메시지를 append, 최종 assistant 텍스트 반환. history가 비어 있으면 맨 앞에 system 메시지 삽입.
  - `fun systemPrompt(now: ZonedDateTime, locale: Locale): String` — 현재 시각(ISO), 요일, 로케일 포함; "한국어로 짧게 답할 것", "문자/전화 대상이 이름이면 find_contact로 먼저 번호 확인, 후보가 여럿이면 사용자에게 물을 것" 지시 포함.
  - 상수 `const val TOO_MANY_STEPS = "작업이 너무 길어져 중단했어요."`

- [ ] **Step 1: 실패 테스트** (가짜 `ChatClient`가 응답 큐를 순서대로 반환):
  - `plainAnswer`: 응답 content "안녕" → `run` == "안녕", history에 system·user·assistant 순서.
  - `executesToolThenAnswers`: 1차 tool_call `set_alarm {"hour":7,"minute":0}`, 2차 content "7시 알람 맞췄어" → executor가 `SetAlarm(7,0,null,null)` 1회 수신, history에 `role="tool", toolCallId=<id>` 메시지 존재, 반환 "7시 알람 맞췄어".
  - `badArgsReportedToModel`: 1차 tool_call `set_alarm "{bad"`, 2차 "다시 말해줘" → executor 호출 0회, tool 메시지 content가 `"오류"`로 시작.
  - `stopsAfterMaxSteps`: 항상 tool_call 반환 → `run` == `TOO_MANY_STEPS`, client 호출 5회.
  - `promptContainsTime`: `systemPrompt(2026-12-11T09:05+09:00[Asia/Seoul], Locale.KOREA)`에 `"2026-12-11"` 포함.
- [ ] **Step 2:** 테스트 → FAIL.
- [ ] **Step 3:** 구현. 한 응답에 tool_call이 여럿이면 순서대로 모두 실행. executor 예외는 `"오류: ${e.message}"`로 tool 결과화.
- [ ] **Step 4:** 테스트 → PASS.
- [ ] **Step 5:** 커밋 `feat(core): 에이전트 도구 루프`.

### Task 5: 앱 이름 매칭 + 검색 딥링크 + 프리셋

**Files:**
- Create: `core/src/main/kotlin/eve/core/AppMatcher.kt`, `core/src/main/kotlin/eve/core/SearchLinks.kt`, `core/src/main/kotlin/eve/core/Presets.kt`
- Test: `core/src/test/kotlin/eve/core/AppMatcherTest.kt`, `core/src/test/kotlin/eve/core/SearchLinksTest.kt`

**Interfaces:**
- Produces:
  - `data class AppEntry(label: String, packageName: String)`; `fun matchApp(query: String, apps: List<AppEntry>): AppEntry?`
  - `fun searchUrl(app: String, query: String): String?` — 앱 이름 별칭(대소문자·공백 무시) → URL, query는 UTF-8 URL 인코딩: 유튜브/youtube → `https://www.youtube.com/results?search_query=Q`, 네이버/naver → `https://m.search.naver.com/search.naver?query=Q`, 구글/google → `https://www.google.com/search?q=Q`, 플레이스토어/play store → `market://search?q=Q`, 네이버지도 → `nmap://search?query=Q&appname=dev.eve.assistant`, 카카오맵 → `kakaomap://search?q=Q`. 모르는 앱 → null.
  - `data class ProviderPreset(name: String, baseUrl: String, defaultModel: String)`; `val PRESETS: List<ProviderPreset>` — OpenAI(`https://api.openai.com/v1`), OpenRouter(`https://openrouter.ai/api/v1`), Groq(`https://api.groq.com/openai/v1`), 직접 입력. 모델 기본값은 구현 시점 최신으로.

- [ ] **Step 1: 실패 테스트** (apps: 카카오톡/com.kakao.talk, 카카오맵/net.daum.android.map, YouTube/com.google.android.youtube, 설정/com.android.settings):
  - `exact`: "카카오톡" → 카카오톡
  - `ignoresCaseAndSpaces`: "you tube" → YouTube
  - `prefix`: "카카오" → null 아님 (모호하면 라벨 짧은 쪽 우선 = 카카오톡, 길이 같으면 목록 순)
  - `typoTolerance`: "youtbe" → YouTube (편집거리 ≤ 2)
  - `noMatch`: "넷플릭스" → null
  - `SearchLinksTest.youtube`: `searchUrl("유튜브","밤수록")` == `"https://www.youtube.com/results?search_query=%EB%B0%A4%EC%88%98%EB%A1%9D"`
  - `SearchLinksTest.aliasCaseInsensitive`: `searchUrl("YouTube","a b")` 가 `search_query=a+b`로 끝남
  - `SearchLinksTest.unknown`: `searchUrl("넷플릭스","x")` == null
- [ ] **Step 2:** 테스트 → FAIL.
- [ ] **Step 3:** 구현. 정규화(소문자, 공백 제거) 후 우선순위: 정확 일치 > 접두 > 포함 > 편집거리 ≤ 2(최소값).
- [ ] **Step 4:** 테스트 → PASS.
- [ ] **Step 5:** 커밋 `feat(core): 앱 이름 매칭, 공급자 프리셋`.

### Task 6: 안드로이드 앱 — 설정, 채팅 화면, 실행기, 확인 카드

**Files:**
- Create: `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`
- Create: `app/src/main/java/dev/eve/assistant/` 아래 `EveApp.kt`, `MainActivity.kt`, `data/SecureSettings.kt`, `exec/AndroidActionExecutor.kt`, `exec/ConfirmGate.kt`, `ui/ChatViewModel.kt`, `ui/ChatScreen.kt`, `ui/SettingsScreen.kt`, `ui/OnboardingScreen.kt`, `ui/ConfirmDialog.kt`

**Interfaces:**
- Consumes: `Agent`, `OpenAiChatClient`, `ActionExecutor`, `Action`, `matchApp`, `PRESETS`, `systemPrompt`
- Produces:
  - `class SecureSettings(context)` — `baseUrl`, `model`, `apiKey`(Keystore AES/GCM 암호화, 키 alias `eve_api_key`), `ttsEnabled: Boolean`; SharedPreferences `eve_settings`.
  - `class ConfirmGate { val pending: StateFlow<ConfirmRequest?>; suspend fun ask(title: String, detail: String): Boolean; fun answer(ok: Boolean) }`
  - `class AndroidActionExecutor(context, gate: ConfirmGate) : ActionExecutor` — SetAlarm/SetTimer: `AlarmClock` 인텐트 + `EXTRA_SKIP_UI`; FindContact: `ContactsContract` 이름 LIKE 검색, 최대 5명 "이름: 번호" 줄바꿈 반환; SendSms: `gate.ask("문자 보내기", "$to\n$body")` 후 `SmsManager.sendMultipartTextMessage`; Call: `gate.ask("전화 걸기", to)` 후 `ACTION_CALL`; OpenApp: 런처 앱 목록 → `matchApp` → `getLaunchIntentForPackage`. SearchInApp: `searchUrl` → null이면 `"지원하지 않는 앱"` 반환, 아니면 ACTION_VIEW. OpenUrl: ACTION_VIEW, 처리할 앱 없으면 `"열 수 있는 앱 없음"`. 거절 시 `"사용자가 취소함"`, 권한 없음 시 `"권한 없음: <권한명>"`.
  - `class ChatViewModel(app)` — `messages: StateFlow<List<UiMessage>>`, `send(text: String)`, `busy: StateFlow<Boolean>`; `ChatApiException.userMessage`를 채팅에 표시.

- [ ] **Step 1:** `app/build.gradle.kts`(Compose, minSdk 29, compileSdk 35, `implementation(project(":core"))`), 매니페스트 권한: RECORD_AUDIO, SEND_SMS, CALL_PHONE, READ_CONTACTS, com.android.alarm.permission.SET_ALARM, QUERY_ALL_PACKAGES, INTERNET.
- [ ] **Step 2:** 위 클래스 구현. OnboardingScreen: 런타임 권한 요청 버튼 + `Settings.ACTION_VOICE_INPUT_SETTINGS` 열기 버튼 + "제한된 설정 허용" 안내 문구. SettingsScreen: 프리셋 드롭다운, Base URL, 모델, API 키(마스킹), TTS 토글. ChatScreen: 메시지 목록, 입력창, 전송 버튼, 확인 다이얼로그(`gate.pending` 구독).
- [ ] **Step 3:** 커밋·푸시 후 CI 확인: `gh api repos/koonyang/project-eve/actions/runs?branch=claude/gifted-lovelace-ybxiqx&per_page=1` → `conclusion == "success"`, 아티팩트 `eve-debug-apk` 존재.
- [ ] **Step 4:** 커밋 `feat(app): 채팅 화면, 설정, 실행기, 확인 카드`.

### Task 7: 기본 어시스턴트 등록 + 음성 입력/출력

**Files:**
- Create: `app/src/main/java/dev/eve/assistant/assist/EveInteractionService.kt`, `assist/EveSessionService.kt`, `assist/EveSession.kt`, `assist/EveRecognitionService.kt`, `voice/SpeechInput.kt`, `voice/Speaker.kt`
- Create: `app/src/main/res/xml/interaction_service.xml`, `app/src/main/res/xml/recognition_service.xml`
- Modify: `app/src/main/AndroidManifest.xml`, `ui/ChatScreen.kt`(마이크 버튼), `ui/ChatViewModel.kt`(TTS 연동)

**Interfaces:**
- Consumes: `ChatViewModel`의 로직 — 세션에서도 재사용하도록 `ChatController(context)`로 추출(`messages`, `busy`, `send`, `gate`), Activity의 ViewModel과 세션이 공용.
- Produces:
  - `EveInteractionService : VoiceInteractionService` (`BIND_VOICE_INTERACTION` 권한, `android.voice_interaction` 메타데이터 → `interaction_service.xml`: `sessionService`, `recognitionService`, `settingsActivity=MainActivity`, `supportsAssist=true`, `supportsLaunchVoiceAssistFromKeyguard=false`)
  - `EveSession : VoiceInteractionSession` — `onCreateContentView`에서 `ComposeView`(하단 시트 스타일 채팅 UI, 세션 lifecycle owner 직접 구현), `onShow`에 즉시 음성 인식 시작.
  - `EveRecognitionService : RecognitionService` — 빈 스텁(등록 요건).
  - `class SpeechInput(context) { fun listen(onResult: (String) -> Unit, onError: (String) -> Unit); fun stop() }` — `SpeechRecognizer`, `EXTRA_LANGUAGE="ko-KR"`.
  - `class Speaker(context) { fun speak(text: String); fun shutdown() }` — `TextToSpeech`, `Locale.KOREAN`, `ttsEnabled`일 때만.
- [ ] **Step 1:** 구현 + 매니페스트 등록.
- [ ] **Step 2:** 푸시 → CI 성공·아티팩트 확인(Task 6 Step 3과 동일 명령).
- [ ] **Step 3:** 커밋 `feat(app): 기본 어시스턴트 등록, 음성 입출력`.
- [ ] **Step 4: 사용자 실기기 확인 체크리스트** (README에 기록): 설치 → 제한된 설정 허용 → 권한 허용 → 기본 디지털 어시스턴트를 EVE로 → 전원 길게 → "내일 7시 알람" / "5분 타이머" / "엄마한테 늦는다고 문자" (확인 카드 표시) / "유튜브 열어" / "유튜브 켜서 밤수록 검색해줘" / 잘못된 API 키로 오류 메시지 확인.
