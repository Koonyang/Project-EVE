# 빌레 AI 화면 조작 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 루틴이 없는 일·매번 달라지는 선택을 AI가 화면(글자 목록, 필요하면 스크린샷)을 보고 한 단계씩 눌러 끝낸다.

**Architecture:** :core `eve.core.screen` 패키지에 화면→글자 변환, 행동 도구·파싱, 위험 판정, 조작 루프(`ScreenAgent`)를 순수 Kotlin으로 두고 테스트. 메인 `Agent`에는 terminal 도구 `operate_screen`만 추가. :app은 기존 `EveAccessibilityService`에 스크린샷·입력·뒤로·좌표 탭을 더하고, `ScreenDevice` 구현과 진행/확인 오버레이, 실행기 연결, 설정 토글.

**Tech Stack:** Kotlin 2.0.21, kotlinx.serialization, coroutines, OkHttp/MockWebServer, Android AccessibilityService.

**Spec:** `docs/superpowers/specs/2026-12-11-ville-screen-agent-design.md`

## Global Constraints
- minSdk 29 유지. 스크린샷은 API 30+에서만(`takeScreenshot`), 29는 글자 방식만.
- :core는 안드로이드 의존 없음. 테스트: `./gradlew :core:test`.
- 한 번 시킬 때 최대 15단계. 같은 화면·같은 행동 3번 연속이면 중단.
- 스크린샷 전환: 글자 있는 클릭 가능 항목(버튼·입력칸) 3개 미만이거나 AI가 `need_screenshot`.
- 이미지: 긴 변 1024px JPEG(base64 data URL). 과거 화면·이미지는 다시 보내지 않음, 최근 행동 5줄만.
- 좌표: 화면 0~1000 정규화.
- 위험 단어: 결제, 구매, 구입, 충전, 송금, 이체, 전송, 보내기, 삭제, 탈퇴, 해지, 구독. 확인 20초 무응답 = 아니오.
- 429: Retry-After(없으면 5초) 기다렸다 1번만 재시도.
- 비밀번호 칸: 내용 미포함, 입력 거부. 화면 내용 로그 출력·저장 금지.
- 문구(정확히):
  - `"15단계 안에 못 끝냈어요. 마지막으로 한 일: {줄}"`
  - `"같은 동작만 반복돼서 멈췄어요"`
  - `"무료 사용량 한도에 걸렸어요. 잠시 후 다시 시켜 주세요"`
  - `"이 모델은 화면 이미지를 못 봐요"`
  - `"이 화면은 글자가 없어 볼 수 없어요(안드로이드 11 이상 필요/보안 화면)"`
  - `"'{글자}' 안 누르고 멈췄어요"`
  - `"화면을 읽을 수 없어요"`
  - `"중지했어요"`
- :app은 로컬 빌드 불가 → CI(`.github/workflows/android.yml`)로 확인.

## Review Focus
1. AI가 도구 없이 글자로만 답함 → 그 글자를 결과로 끝(무한 루프·크래시 없음). (Task 4 테스트 `plainTextEndsLoop`)
2. AI가 없는 번호·범위 밖 좌표를 줌 → 오류를 다음 단계 "최근 행동"에 넣고 계속, 단계 수엔 포함. (Task 4 `badIndexReportedAndContinues`)
3. 이미지 보낸 단계에서 400 → 이미지 불가 문구, 이미지 안 보낸 단계의 400 → 원래 오류 메시지. (Task 4 `imageRejected`, `plain400PassesThrough`)
4. 스크린샷 필요하지만 기기가 못 찍음(API 29/보안 화면) + 읽을 버튼 0개 → 즉시 그 문구로 끝, AI 호출 0회. (Task 4 `noScreenshotNoButtonsStops`)
5. 클릭 불가 글자 노드가 클릭 가능한 조상 둘 사이에 중첩 → 가장 가까운 클릭 가능 조상에만 합쳐짐(중복 없음). (Task 2 `textMergesIntoNearestClickable`)

---

### Task 1: 응답 코드와 이미지 메시지 (:core ChatClient)

**Files:**
- Modify: `core/src/main/kotlin/eve/core/ChatModels.kt` (ChatMessage)
- Modify: `core/src/main/kotlin/eve/core/ChatClient.kt`
- Test: `core/src/test/kotlin/eve/core/OpenAiChatClientTest.kt`

**Interfaces:**
- Produces:
  - `ChatMessage`에 `@Transient val imageJpegBase64: String? = null` (직렬화 안 됨).
  - `class ChatApiException(val userMessage: String, cause: Throwable? = null, val code: Int? = null, val retryAfterSec: Long? = null)` — 모든 HTTP 오류에서 code 채움, 429는 `Retry-After` 헤더(정수 초) 파싱.

- [ ] **Step 1: 실패 테스트**
  - `imageMessageSentAsParts`: messages=[ChatMessage("user","화면", imageJpegBase64="QUJD")] → 요청 JSON의 `messages[0].content`가 배열, `[0]={"type":"text","text":"화면"}`, `[1].type=="image_url"`, `[1].image_url.url=="data:image/jpeg;base64,QUJD"`.
  - `plainMessageStaysString`: 이미지 없는 메시지 content는 문자열 그대로.
  - `rateLimitCarriesCodeAndRetryAfter`: 429 + 헤더 `Retry-After: 7` → 예외 `code==429`, `retryAfterSec==7L`.
  - `badRequestCarriesCode`: 400 → `code==400`.
- [ ] **Step 2:** `./gradlew :core:test --tests '*OpenAiChatClientTest*'` → FAIL.
- [ ] **Step 3: 구현.** 요청 본문은 `ChatRequest`를 `JsonObject`로 인코딩한 뒤, 같은 순번 메시지에 이미지가 있으면 `content`를 위 배열로 바꿔 끼운다(다른 필드 보존, 기존 직렬화 호환).
- [ ] **Step 4:** 같은 명령 → PASS, `./gradlew :core:test` 전체 PASS.
- [ ] **Step 5:** 커밋 `feat(core): 이미지 메시지와 오류 코드`.

### Task 2: 화면 → 번호 목록 (:core)

**Files:**
- Create: `core/src/main/kotlin/eve/core/screen/ScreenView.kt`
- Test: `core/src/test/kotlin/eve/core/screen/ScreenViewTest.kt`

**Interfaces:**
- Consumes: `eve.core.routine.UiNode`, `normText`.
- Produces:
  ```kotlin
  enum class ItemKind { BUTTON, INPUT, SCROLL, TEXT }
  class ScreenItem(val index: Int, val label: String, val kind: ItemKind, val password: Boolean, val cx: Int, val cy: Int, val node: UiNode)
  class ScreenView(val items: List<ScreenItem>, val text: String, val needsImage: Boolean) { fun item(i: Int): ScreenItem? }
  fun describeScreen(root: UiNode, appLabel: String, width: Int, height: Int): ScreenView
  ```

규칙:
- 트리 순서로 훑음. 너비·높이 0 이하 노드 제외.
- 클릭 가능 노드 → 항목 하나. label = 자기 text/contentDesc + 클릭 불가 후손들의 글자(클릭 가능 후손에서 멈춤), 공백 하나로 이어 최대 60자. className에 `EditText` 포함이면 INPUT, 아니면 BUTTON.
- 클릭 가능 조상이 없는 글자 노드 → TEXT 항목.
- scrollable 노드 → SCROLL 항목(label `"스크롤 영역"`).
- password면 label `"(비밀번호 칸)"`, 내용 미포함.
- 번호는 1부터. cx, cy = 중심점 × 1000 / width(height), 0~1000으로 자름.
- text: 첫 줄 `"앱: {appLabel}"`, 다음 줄부터 항목마다 `"[{i}] {label} ({버튼|입력칸|스크롤|글자}) @{cx},{cy}"`.
- needsImage: label이 비어 있지 않은 BUTTON+INPUT 수 < 3.

- [ ] **Step 1: 실패 테스트**
  - `textMergesIntoNearestClickable`: 클릭가능 A > 클릭가능 B > 글자 "이어보기" → B label "이어보기", A label에 "이어보기" 없음.
  - `passwordHidden`: password 노드 text="1234" → text에 "1234" 없음, label "(비밀번호 칸)".
  - `zeroSizeExcluded`: bounds [0,0,0,0] 노드 항목 없음.
  - `coordsNormalized`: width=1080,height=2400, bounds [0,0,540,1200] → cx=250, cy=250.
  - `editTextIsInput`, `orphanTextIsText`, `scrollableListed`.
  - `needsImageBelowThree`: 글자 버튼 2개 → true, 3개 → false.
  - `formatLine`: 첫 항목 줄이 `"[1] 출석체크 (버튼) @500,500"`.
- [ ] **Step 2:** `./gradlew :core:test --tests '*ScreenViewTest*'` → FAIL.
- [ ] **Step 3:** 구현.
- [ ] **Step 4:** PASS.
- [ ] **Step 5:** 커밋 `feat(core): 화면 번호 목록`.

### Task 3: 화면 행동 도구 + 위험 판정 (:core)

**Files:**
- Create: `core/src/main/kotlin/eve/core/screen/ScreenActions.kt`
- Test: `core/src/test/kotlin/eve/core/screen/ScreenActionsTest.kt`

**Interfaces:**
- Consumes: `ToolSpec`, `FunctionSpec`, `EveJson`.
- Produces:
  ```kotlin
  sealed interface ScreenAction {
      data class Tap(val index: Int) : ScreenAction
      data class TapXY(val x: Int, val y: Int, val label: String) : ScreenAction
      data class TypeText(val index: Int, val text: String) : ScreenAction
      data class Scroll(val index: Int?, val up: Boolean) : ScreenAction
      data object Back : ScreenAction
      data class Wait(val seconds: Int) : ScreenAction
      data object NeedScreenshot : ScreenAction
      data class Done(val summary: String) : ScreenAction
      data class Fail(val reason: String) : ScreenAction
  }
  object ScreenTools { val specs: List<ToolSpec>; fun parse(name: String, args: String): Result<ScreenAction> }
  fun ScreenAction.describe(): String   // 최근 행동 한 줄용, 예: "tap 3", "type 2 \"수학\"", "back"
  fun isRisky(label: String): Boolean
  ```
- 도구 이름: `tap(index)`, `tap_xy(x, y, label)`, `type_text(index, text)`, `scroll(direction, index?)`, `back()`, `wait(seconds)`, `need_screenshot()`, `done(summary)`, `fail(reason)`. 설명은 한국어 한 줄. tap_xy의 label 설명: "누르는 것의 글자나 모양(필수)".

- [ ] **Step 1: 실패 테스트**
  - `parsesEachTool`: 9개 각각 대표 인자 → 해당 타입.
  - `tapXYRangeChecked`: x=1001 → failure. `tapXYNeedsLabel`: label 빈칸 → failure.
  - `waitRange`: 0, 6 → failure; 3 → Wait(3).
  - `scrollDirection`: "up"→up=true, "down"→false, "left"→failure.
  - `riskyWords`: isRisky("결제하기")·isRisky(" 구매 ")·isRisky("메시지 보내기") true; isRisky("출석체크")·isRisky("보상 받기") false.
  - `specsNames`: specs 이름 집합이 위 9개와 같음.
- [ ] **Step 2:** `./gradlew :core:test --tests '*ScreenActionsTest*'` → FAIL.
- [ ] **Step 3:** 구현. isRisky는 공백 제거 후 단어 포함 여부.
- [ ] **Step 4:** PASS.
- [ ] **Step 5:** 커밋 `feat(core): 화면 행동 도구와 위험 판정`.

### Task 4: 조작 루프 ScreenAgent (:core)

**Files:**
- Create: `core/src/main/kotlin/eve/core/screen/ScreenAgent.kt`
- Test: `core/src/test/kotlin/eve/core/screen/ScreenAgentTest.kt`

**Interfaces:**
- Consumes: Task 1 `ChatApiException(code, retryAfterSec)`, `ChatMessage.imageJpegBase64`; Task 2 `describeScreen`, `ScreenView`; Task 3 `ScreenTools`, `ScreenAction`, `isRisky`, `describe()`.
- Produces:
  ```kotlin
  class ScreenCapture(val root: UiNode, val appLabel: String, val width: Int, val height: Int)
  interface ScreenDevice {
      suspend fun capture(): ScreenCapture?          // 앞 화면, 없으면 null
      suspend fun screenshotJpegBase64(): String?    // 불가하면 null
      /** 행동 실행 후 화면 바뀜을 최대 3초 기다린다. 실패면 false. Done/Fail/NeedScreenshot은 오지 않음. */
      suspend fun perform(action: ScreenAction, item: ScreenItem?): Boolean
  }
  class ScreenAgent(
      client: ChatClient, device: ScreenDevice,
      confirmRisk: suspend (label: String) -> Boolean,
      onProgress: (step: Int, line: String) -> Unit = { _, _ -> },
      maxSteps: Int = 15,
      sleep: suspend (Long) -> Unit = { delay(it) },
  ) { suspend fun run(goal: String): String }
  ```
  문구 상수는 Global Constraints 그대로 `const val`로(`SCREEN_MAX_STEPS`, `SCREEN_STUCK`, `SCREEN_RATE_LIMITED`, `SCREEN_IMAGE_UNSUPPORTED`, `SCREEN_NO_SCREENSHOT`, `SCREEN_DECLINED`, `SCREEN_UNREADABLE`, `SCREEN_STOPPED`).

동작 (단계마다):
1. `capture()` null → `SCREEN_UNREADABLE`.
2. `describeScreen`. 이미지 필요(needsImage 또는 직전 행동이 NeedScreenshot)면 `screenshotJpegBase64()`; null이고 BUTTON/INPUT 항목 0개면 `SCREEN_NO_SCREENSHOT`, null인데 항목 있으면 이미지 없이 진행.
3. 메시지 2개: system(역할·규칙: 행동은 한 번에 도구 하나, 위험한 것도 필요하면 누르되 확인은 앱이 받음, 못 하겠으면 fail, 끝나면 done에 사용자에게 할 한국어 한 문장) + user(`"목표: {goal}\n최근 행동:\n{최대 5줄}\n현재 화면:\n{view.text}"`, 이미지 첨부).
4. `client.complete(msgs, ScreenTools.specs)`. ChatApiException code 429 → `sleep((retryAfterSec ?: 5) * 1000)` 후 1번 재시도, 또 429면 `SCREEN_RATE_LIMITED`. code 400이고 이번에 이미지를 보냈으면 `SCREEN_IMAGE_UNSUPPORTED`. 그 외 예외는 그대로 던짐.
5. 도구 호출 없음 → content(비면 "완료했어요") 반환. 있으면 첫 호출만 파싱. 실패 → 최근 행동에 `"오류: {msg}"`.
6. Done → summary, Fail → reason 반환. NeedScreenshot → 다음 단계 이미지 강제.
7. Tap/TypeText/Scroll(index 있음)은 `view.item(index)` 필요, 없으면 `"오류: {i}번 없음"`. TypeText 대상 password면 `"오류: 비밀번호 칸은 입력 안 해요"`.
8. 위험 판정: Tap은 item.label, TapXY는 label. `isRisky`면 `confirmRisk(label)`; false면 `"'{label}' 안 누르고 멈췄어요"`.
9. `perform`; false면 최근 행동에 `"{describe} 실패"`, true면 `describe()`. `onProgress(step, 그 줄)`.
10. 반복 감지: (view.text.hashCode(), describe()) 가 3번 연속 같으면 `SCREEN_STUCK`.
11. maxSteps 소진 → `"15단계 안에 못 끝냈어요. 마지막으로 한 일: {마지막 줄}"` (숫자는 maxSteps).

- [ ] **Step 1: 실패 테스트** (FakeClient는 응답 큐 + 받은 messages 기록, FakeDevice는 고정/순차 capture, 스크린샷 값, perform 기록)
  - `tapThenDone`: tap(1) → done("출석했어요") → 반환 "출석했어요", perform에 Tap(1) 1번, client 호출 2번.
  - `plainTextEndsLoop`: 도구 없이 "했어요" → "했어요".
  - `badIndexReportedAndContinues`: tap(99) → done → 두 번째 요청 user 메시지에 "99번 없음".
  - `riskyDeclinedStops`: 항목 "결제하기", tap → confirmRisk false → "'결제하기' 안 누르고 멈췄어요", perform 0번.
  - `riskyConfirmedTaps`: confirmRisk true → perform 1번.
  - `passwordTypeRefused`: type_text(비밀번호 칸) → perform 0번, 다음 요청에 "비밀번호 칸은 입력 안 해요".
  - `maxSteps`: 항상 wait(1)(화면 계속 바뀌게 capture 순차) → maxSteps=3에서 "3단계 안에 못 끝냈어요. 마지막으로 한 일: wait 1".
  - `stuckDetected`: 같은 화면에서 tap(1) 3번 → `SCREEN_STUCK`.
  - `retry429Once`: 첫 호출 429(retryAfter 2) → sleep(2000) 기록, 두 번째 성공. `rateLimitedTwice`: 429 두 번 → `SCREEN_RATE_LIMITED`.
  - `screenshotWhenFewButtons`: 버튼 1개 화면 → 요청 user 메시지 imageJpegBase64 == 기기 값.
  - `needScreenshotForcesImage`: 버튼 5개 화면, need_screenshot → 다음 요청에 이미지.
  - `noScreenshotNoButtonsStops`: 버튼 0개, 스크린샷 null → `SCREEN_NO_SCREENSHOT`, client 호출 0번.
  - `imageRejected`: 이미지 보낸 단계 400 → `SCREEN_IMAGE_UNSUPPORTED`. `plain400PassesThrough`: 이미지 없이 400 → ChatApiException 그대로.
  - `historyKeepsLastFive`: 7번 행동 뒤 요청에 최근 줄 5개만, 이전 이미지 없음(메시지 2개뿐).
- [ ] **Step 2:** `./gradlew :core:test --tests '*ScreenAgentTest*'` → FAIL.
- [ ] **Step 3:** 구현.
- [ ] **Step 4:** PASS.
- [ ] **Step 5:** 커밋 `feat(core): AI 화면 조작 루프`.

### Task 5: operate_screen 도구 (:core 메인 Agent)

**Files:**
- Modify: `core/src/main/kotlin/eve/core/Tools.kt`, `Agent.kt`, `SystemPrompt.kt`, `LockPolicy.kt`(변경 필요 시만)
- Test: `core/src/test/kotlin/eve/core/ScreenToolTest.kt`, `ToolsTest.kt`(이름 집합 갱신)

**Interfaces:**
- Produces:
  - `Action.OperateScreen(val goal: String, val app: String?)`, 도구 `operate_screen(goal, app?)` 설명 "앱 화면을 보면서 눌러서 일을 처리한다(출석체크, 이어보기 등). 루틴이 있으면 run_routine 우선".
  - `Agent(..., screenAgent: Boolean = false)`: false면 `ToolCatalog.specs`에서 operate_screen 제외해 전달. 기본 terminalTools에 `"operate_screen"` 추가.
  - `systemPrompt(..., screenAgent: Boolean = false)`: true면 규칙 줄 `"- 앱 안에서 직접 눌러야 하는 일은 operate_screen을 써. 등록된 루틴이 맞으면 run_routine을 먼저 써."`.
  - 잠금 판정은 `decide` 기존 규칙(OpenApp과 같은 취급) 그대로, 실행기에서 루틴처럼 잠금이면 잠금 해제 요청(Task 7).

- [ ] **Step 1: 실패 테스트**
  - `parsesOperateScreen`: `{"goal":"출석체크","app":"원신"}` → OperateScreen("출석체크","원신"); app 없음 → null; goal 없음 → failure.
  - `operateScreenIsTerminal`: FakeClient(toolCall operate_screen) 1개, executor "출석했어요" → 결과 그 문자열, client.calls==1.
  - `hiddenWhenDisabled`: screenAgent=false → client가 받은 tools에 operate_screen 없음; true → 있음.
  - `promptMentionsWhenEnabled`.
  - ToolsTest 이름 집합에 `operate_screen` 추가.
- [ ] **Step 2:** `./gradlew :core:test` → FAIL.
- [ ] **Step 3:** 구현.
- [ ] **Step 4:** `./gradlew :core:test` 전체 PASS.
- [ ] **Step 5:** 커밋 `feat(core): operate_screen 도구`.

### Task 6: 접근성 서비스 확장 + 오버레이 + ScreenDevice 구현 (:app)

**Files:**
- Modify: `app/src/main/java/dev/eve/assistant/access/EveAccessibilityService.kt`
- Modify: `app/src/main/res/xml/accessibility_service.xml` (`android:canTakeScreenshot="true"` 추가)
- Create: `app/src/main/java/dev/eve/assistant/access/ScreenOverlay.kt`
- Create: `app/src/main/java/dev/eve/assistant/access/AndroidScreenDevice.kt`

**Interfaces:**
- Consumes: Task 4 `ScreenDevice`, `ScreenCapture`, `ScreenAction`, `ScreenItem`; 기존 `snapshotOf`, `click`, `tap`.
- Produces (서비스에 추가):
  - `fun foregroundSnapshot(): Pair<Snapshot, String>?` — 활성 앱 창(빌레 자기 패키지·시스템 UI 제외) 스냅샷과 패키지명.
  - `suspend fun screenshotJpegBase64(): String?` — API<30이면 null. `takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, cb)`를 suspendCancellableCoroutine로, `Bitmap.wrapHardwareBuffer` → 긴 변 1024 축소 → JPEG 70 → Base64.NO_WRAP. 실패 콜백 → null.
  - `fun tapAt(xNorm: Int, yNorm: Int): Boolean` — 화면 크기(WindowManager currentWindowMetrics / displayMetrics) 기준 좌표 탭.
  - `fun setText(snap: Snapshot, node: UiNode, text: String): Boolean` — ACTION_SET_TEXT(password면 false).
  - `fun scroll(snap: Snapshot, node: UiNode?, up: Boolean): Boolean` — node 없으면 가장 넓은 scrollable.
  - `fun back(): Boolean` — `performGlobalAction(GLOBAL_ACTION_BACK)`.
  - `fun showScreenOverlay(onStop: () -> Unit): ScreenOverlay`.
- `ScreenOverlay`(RecordOverlay와 같은 `TYPE_ACCESSIBILITY_OVERLAY` 방식, 화면 아래쪽 가운데): `setProgress(step: Int, max: Int, line: String)` → "빌레 조작 중 · {step}/{max} · {line}", "■ 중지" 버튼; `suspend fun confirm(label: String): Boolean` → 같은 창에 "'{label}' 누를까요?" + [예][아니오], 20초 무응답 false; `hide()`.
- `AndroidScreenDevice(svc: EveAccessibilityService, appLabel: (String) -> String)`: capture = foregroundSnapshot을 ScreenCapture로(마지막 Snapshot을 들고 있다가 perform에서 ScreenItem.node로 클릭). perform: Tap→`click`(화면 안 바뀌면 `tap` 재시도, RoutinePlayer와 같은 signature 비교), TapXY→`tapAt`, TypeText→`setText`, Scroll→`scroll`, Back→`back`, Wait→delay(seconds); 이후 0.5초 간격 최대 3초 화면 바뀜 대기(Wait 제외). signature 함수는 RoutinePlayer에서 꺼내 공용(`access/Signature.kt`)으로.

- [ ] **Step 1:** 구현.
- [ ] **Step 2:** `./gradlew :core:test` PASS(회귀 없음), 푸시 후 CI 빌드 성공 확인.
- [ ] **Step 3:** 커밋 `feat(app): 화면 조작용 접근성 기능과 오버레이`.

### Task 7: 실행기·대화 연결·설정 (:app)

**Files:**
- Modify: `app/src/main/java/dev/eve/assistant/exec/AndroidActionExecutor.kt`
- Modify: `app/src/main/java/dev/eve/assistant/ui/ChatController.kt`
- Modify: `app/src/main/java/dev/eve/assistant/data/SecureSettings.kt`, `ui/SettingsScreen.kt`
- Modify: `app/src/main/java/dev/eve/assistant/assist/EveSession.kt`, `MainActivity.kt` (재열림 시 중단)
- Modify: `README.md` (테스트 체크리스트)

**Interfaces:**
- Consumes: Task 4 `ScreenAgent`, Task 5 `Action.OperateScreen`, `Agent(screenAgent=)`, Task 6 서비스 함수·`AndroidScreenDevice`·`ScreenOverlay`.
- Produces:
  - `SecureSettings.screenAgentEnabled: Boolean` (키 `"screen_agent"`, 기본 true). 설정 탭에 스위치 "AI 화면 조작" + 보조 글 "루틴이 없을 때 AI가 화면을 보고 대신 눌러요. 화면 내용이 AI 서버로 전송돼요."
  - 실행기 생성자에 `screenClient: () -> ChatClient?` 추가.
  - `ChatController.stopScreen()` — 진행 중 화면 조작 취소. EveSession.onShow와 MainActivity.onResume(이전에 조작이 시작된 경우만)에서 호출.

실행기 `OperateScreen` 처리 (runRoutine과 같은 골격):
1. 서비스 null → `"접근성 권한이 꺼져 있어요. 빌레 앱 루틴 탭에서 켜 주세요"`. 클라이언트 null → `"설정에서 AI 서버를 먼저 입력해 주세요"`.
2. 잠금이면 unlocker 요청, 실패 → NEED_UNLOCK.
3. `onLaunched()`(대화창 닫기). app 있으면 `matchApp`으로 찾아 `launchFresh` 후 1.5초 대기, 못 찾으면 `"앱이 설치되어 있지 않아요"`.
4. 오버레이 띄우고 `ScreenAgent(client, device, confirmRisk = { overlay.confirm(it) }, onProgress = { s, l -> overlay.setProgress(s, 15, l) })`를 별도 Job으로 실행; 중지 버튼·stopScreen → 그 Job 취소 → 결과 `SCREEN_STOPPED`. ChatApiException은 userMessage를 결과로.
5. finally 오버레이 숨김. 결과를 토스트 + `onRoutineResult`(음성)로 알리고 반환.

ChatController: Agent 생성 시 `screenAgent = settings.screenAgentEnabled && EveAccessibilityService.isEnabled(appContext)`, executor의 `screenClient = { if (settings.isConfigured) OpenAiChatClient(settings.baseUrl, settings.apiKey, settings.model) else null }`.

- [ ] **Step 1:** 구현.
- [ ] **Step 2:** `./gradlew :core:test` PASS, 푸시 후 CI 성공 확인.
- [ ] **Step 3:** README 체크리스트 추가: 접근성 켜기 → "해커스에서 이어보기 눌러줘"(글자 방식, 오버레이 진행 표시) → 게임 "출석체크 해줘"(안드 11+, 스크린샷 방식) → 상점 화면에서 "구매 눌러줘" → 확인 오버레이·아니오 시 멈춤 → 진행 중 ■ 중지 → 설정에서 끄면 AI가 operate_screen을 안 씀.
- [ ] **Step 4:** 커밋 `feat(app): AI 화면 조작 연결과 설정`.
