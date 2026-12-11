# 빌레 루틴(시연 녹화) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 한 번 시연한 앱 안 탭 순서를 저장해 두고, 부르는 말로 AI 없이 재생한다.

**Architecture:** 버튼 찾기·건너뛰기·부르는 말 매칭·루틴 도구는 :core 순수 로직(테스트). :app은 접근성 서비스(녹화/재생/오버레이), 저장소, 실행기 연결, 루틴 탭 UI.

**Tech Stack:** Kotlin 2.0.21, kotlinx.serialization, coroutines, Android AccessibilityService, Compose.

**Spec:** `docs/superpowers/specs/2026-12-11-ville-routines-design.md`

## Global Constraints
- minSdk 29, 사이드로드. :core는 안드로이드 의존 없음.
- 루틴 실행에 AI 호출 0회(바로 실행 경로), AI 경로도 `run_routine` 후 추가 호출 없음.
- 녹화·재생 중이 아닐 때 접근성 이벤트는 즉시 버림. 비밀번호 칸은 기록 안 함.
- 대기 8초(0.5초 간격), 스크롤 최대 5회.
- 문구: 성공 `"{루틴 이름} 화면 열었어요"`, 실패 `"{N}단계 '{라벨}'을 못 찾았어요. 다시 녹화해 주세요"`.
- :app은 로컬 빌드 불가 → CI(`.github/workflows/android.yml`)로 확인.

## Review Focus
1. 부르는 말이 다른 루틴의 부르는 말을 포함("강의" vs "인강의")할 때 → 가장 긴 것, 동률이면 AI로. (Task 2 테스트)
2. 루틴 0개이거나 부르는 말이 빈 문자열 → 아무 말에나 걸리면 안 됨. (Task 2 테스트)
3. 녹화한 버튼 글자가 앞뒤 공백/줄바꿈만 다름 → 같은 버튼으로 찾아야 함. (Task 1 테스트)
4. 마지막 단계가 안 보임(다음 단계 없음) → 건너뛰지 말고 실패. (Task 1 테스트)
5. AI가 없는 루틴 이름으로 `run_routine` 호출 → "등록된 루틴 없음" 결과, 크래시 없음. (Task 5에서 처리, 실행기 문자열)

---

### Task 1: 루틴 모델 + 버튼 찾기 (:core)

**Files:**
- Create: `core/src/main/kotlin/eve/core/routine/Routine.kt`, `core/src/main/kotlin/eve/core/routine/NodeFinder.kt`
- Test: `core/src/test/kotlin/eve/core/routine/NodeFinderTest.kt`

**Interfaces:**
- Produces:
  - `enum class MatchLevel { ID_TEXT, TEXT, DESC, ID }`
  - `@Serializable data class RoutineStep(val text: String? = null, val contentDesc: String? = null, val viewId: String? = null, val className: String? = null, val level: MatchLevel, val occurrence: Int = 0)` + `fun RoutineStep.label(): String` (text ?: contentDesc ?: viewId ?: "?")
  - `@Serializable data class Routine(val id: String, val name: String, val triggers: List<String>, val packageName: String, val steps: List<RoutineStep>)`
  - `fun encodeRoutines(list: List<Routine>): String`, `fun decodeRoutines(json: String): List<Routine>` (빈/깨진 문자열 → emptyList)
  - `class UiNode(val text: String?, val contentDesc: String?, val viewId: String?, val className: String?, val clickable: Boolean, val scrollable: Boolean, val isPassword: Boolean, val bounds: IntArray /*l,t,r,b*/, val children: List<UiNode> = emptyList())` — **data class 아님**(참조 동일성으로 식별).
  - `fun normText(s: String?): String?` — trim + 연속 공백 1칸, 빈 문자열이면 null
  - `fun stepFor(root: UiNode, clicked: UiNode): RoutineStep?` — 녹화: clicked에 글자/설명/id가 모두 없으면 자손 중 첫 글자 있는 노드로 대체, 그래도 없으면 null. isPassword면 null. 가장 높은 level 선택, 그 level 후보 중(전위 순회 순서) 인덱스를 occurrence로.
  - `fun findNode(root: UiNode, step: RoutineStep): UiNode?` — 스펙의 재생 규칙.
  - `fun clickTarget(root: UiNode, node: UiNode): UiNode?` — node가 clickable이면 node, 아니면 가장 가까운 clickable 조상, 없으면 null.
  - `sealed interface StepResolution { data class Found(val index: Int, val node: UiNode); data class Skipped(val nextIndex: Int, val node: UiNode); data object Missing }`
  - `fun resolveStep(root: UiNode, steps: List<RoutineStep>, index: Int): StepResolution` — index 단계 찾으면 Found, 아니고 index+1 단계가 있으면서 찾히면 Skipped(index+1), 아니면 Missing.

- [ ] **Step 1: 실패 테스트 작성** — `NodeFinderTest`:
  - `stepForPrefersIdText`: 노드(viewId="a:id/tab", text="수강중") → level ID_TEXT, occurrence 0
  - `stepForCountsOccurrence`: text="재생" 노드 3개 중 세 번째(viewId 없음) 클릭 → level TEXT, occurrence 2
  - `stepForUsesChildTextWhenEmpty`: 글자 없는 clickable 부모 클릭, 자식 text="내 강의실" → step.text == "내 강의실"
  - `stepForSkipsPassword`: isPassword=true → null
  - `findNormalizesWhitespace`: step.text="내 강의실", 노드 text=" 내\n강의실 " → 찾음
  - `findUsesOccurrence`: TEXT/occurrence 1 → 두 번째 "재생" 노드(참조 동일 `assertSame`)
  - `findFallsBackToLowerLevel`: step ID_TEXT(viewId="x", text="수강중"), 화면엔 viewId 다르고 text="수강중"만 → 찾음
  - `occurrenceOutOfRangeUsesFirst`: occurrence 5, 후보 1개 → 그 후보
  - `clickTargetClimbsToAncestor`: 비클릭 자식 → clickable 부모 `assertSame`
  - `resolveSkipsPopupStep`: steps=[광고닫기, 내 강의실], 화면엔 "내 강의실"만 → Skipped(1, node)
  - `resolveLastStepMissingIsMissing`: steps=[A], 화면에 없음 → Missing
  - `codecRoundTripAndBadJson`: encode→decode 동일, decode("{") == emptyList()
- [ ] **Step 2:** `./gradlew :core:test --tests 'eve.core.routine.*'` → 컴파일 실패 확인
- [ ] **Step 3:** 위 Interfaces대로 구현
- [ ] **Step 4:** 같은 명령 → PASS
- [ ] **Step 5:** 커밋 `feat(core): 루틴 모델과 버튼 찾기`

### Task 2: 부르는 말 매칭 + 시스템 프롬프트 (:core)

**Files:**
- Create: `core/src/main/kotlin/eve/core/routine/Trigger.kt`
- Modify: `core/src/main/kotlin/eve/core/SystemPrompt.kt`
- Test: `core/src/test/kotlin/eve/core/routine/TriggerTest.kt`

**Interfaces:**
- Consumes: `Routine` (Task 1)
- Produces:
  - `fun matchRoutine(utterance: String, routines: List<Routine>): Routine?` — 공백·문장부호(`\p{P}`, `\p{S}`) 제거, 소문자. 각 루틴의 정리된 부르는 말(빈 것 제외) 중 발화에 포함되는 가장 긴 길이를 그 루틴 점수로. 최고 점수 루틴이 하나면 반환, 동률/없음이면 null.
  - `fun routineSummary(routines: List<Routine>): String` — 비면 "", 아니면 `"등록된 루틴(run_routine으로 실행): 인강(부르는 말: 인강, 강의); …"`
  - `systemPrompt(now, locale, name, routines: String = "")` — routines가 비어 있지 않으면 규칙 목록 끝에 `- $routines` 한 줄 추가.

- [ ] **Step 1: 실패 테스트** — `TriggerTest`:
  - `matchesContained`: "인강 틀어줘" + 루틴(triggers=["인강"]) → 그 루틴
  - `ignoresSpacesAndPunct`: "인 강, 틀어줘!" → 매칭
  - `longestTriggerWins`: 루틴A["강의"], 루틴B["인강의"], "인강의 틀어" → B
  - `tieGoesToAi`: A["인강"], B["인강"] → null
  - `blankTriggerNeverMatches`: triggers=["", " "] → null
  - `emptyListNull`
  - `summaryEmptyWhenNoRoutines`, `promptIncludesSummary`: systemPrompt(..., routines="등록된 루틴…")에 해당 문자열 포함
- [ ] **Step 2:** `./gradlew :core:test --tests 'eve.core.routine.TriggerTest'` → 실패
- [ ] **Step 3:** 구현
- [ ] **Step 4:** PASS
- [ ] **Step 5:** 커밋 `feat(core): 루틴 부르는 말 매칭`

### Task 3: `run_routine` 도구 + 끝내는 도구 (:core)

**Files:**
- Modify: `core/src/main/kotlin/eve/core/Tools.kt`, `core/src/main/kotlin/eve/core/Agent.kt`
- Test: `core/src/test/kotlin/eve/core/RoutineToolTest.kt`

**Interfaces:**
- Produces:
  - `Action.RunRoutine(val name: String)`; ToolCatalog에 `tool("run_routine", "등록된 루틴을 실행한다. 시스템 프롬프트의 루틴 목록에 있는 이름만", listOf("name"), mapOf("name" to ("string" to "루틴 이름")))`; ToolParser `"run_routine" -> Action.RunRoutine(o.str("name"))`
  - `Agent(..., routines: String = "", terminalTools: Set<String> = setOf("run_routine"))` — routines는 systemPrompt로 전달. 한 응답의 도구 호출들을 모두 실행한 뒤, 그중 terminalTools에 속한 호출이 있었으면 history에 `ChatMessage("assistant", 마지막 terminal 결과)` 추가 후 그 결과를 반환(모델 추가 호출 없음).
  - LockPolicy 변경 없음 — `RunRoutine`은 기존 `else` 분기로 OpenApp과 같게 판정됨을 테스트로 고정.

- [ ] **Step 1: 실패 테스트** — `RoutineToolTest`:
  - `parsesRunRoutine`: `ToolParser.parse("run_routine", """{"name":"인강"}""")` == `Action.RunRoutine("인강")`
  - `catalogHasRunRoutine`: specs에 이름 "run_routine"
  - `agentStopsAfterRunRoutine`: FakeClient(toolCall run_routine) 하나만, executor는 "인강 화면 열었어요" 반환 → out == 그 문자열, client.calls == 1, history 마지막 role == "assistant"
  - `lockPolicyRunRoutineLikeOpen`: unlocked→ALLOW, voiceOnly→REQUIRE_UNLOCK, voice+style→CONFIRM, noVoice→REQUIRE_UNLOCK
  - (AgentTest의 FakeClient/toolCall 헬퍼는 이 파일에 복사)
- [ ] **Step 2:** `./gradlew :core:test` → 새 테스트 실패
- [ ] **Step 3:** 구현
- [ ] **Step 4:** `./gradlew :core:test` → 전부 PASS(기존 104개 포함)
- [ ] **Step 5:** 커밋 `feat(core): run_routine 도구, 실행 후 루프 종료`

### Task 4: 접근성 서비스 — 스냅샷·녹화·재생 (:app)

**Files:**
- Create: `app/src/main/java/dev/eve/assistant/access/EveAccessibilityService.kt`, `access/Snapshot.kt`, `access/RoutinePlayer.kt`, `access/RecordOverlay.kt`, `app/src/main/res/xml/accessibility_service.xml`
- Modify: `app/src/main/AndroidManifest.xml`, `app/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes: `UiNode, RoutineStep, Routine, stepFor, resolveStep, clickTarget, StepResolution` (Task 1)
- Produces:
  - `class Snapshot(val root: UiNode, val infos: Map<UiNode, AccessibilityNodeInfo>)` (IdentityHashMap 기반), `fun snapshotOf(root: AccessibilityNodeInfo): Snapshot`. `viewIdResourceName`, `isPassword`, `boundsInScreen` 사용.
  - `EveAccessibilityService`: `companion object { @Volatile var instance: EveAccessibilityService?; fun isEnabled(ctx: Context): Boolean }` (Settings.Secure ENABLED_ACCESSIBILITY_SERVICES에 컴포넌트 포함 여부)
    - `fun startRecording(packageName: String, onFinish: (List<RoutineStep>?) -> Unit)` — 앱을 `FLAG_ACTIVITY_NEW_TASK|FLAG_ACTIVITY_CLEAR_TASK`로 실행, 오버레이 표시. `TYPE_VIEW_CLICKED` 중 `event.packageName == packageName`만: `snapshotOf(rootInActiveWindow)`에서 `event.source`와 `equals`인 info의 UiNode를 찾아 `stepFor` → null이고 source.isPassword면 토스트 "비밀번호 칸은 녹화 안 해요". 완료=단계 리스트, 취소=null로 onFinish 후 오버레이 제거, `MainActivity`를 `FLAG_ACTIVITY_REORDER_TO_FRONT|NEW_TASK`로 앞으로.
    - `fun currentSnapshot(packageName: String): Snapshot?` — 활성 창 패키지가 일치할 때만.
    - 녹화 중이 아닐 때 `onAccessibilityEvent`는 바로 return.
  - `RecordOverlay(service)`: `TYPE_ACCESSIBILITY_OVERLAY` 창, 일반 View(Button 2개 "■ 완료", "✕ 취소", 단계 수 표시 TextView). 화면 위쪽 가운데.
  - `sealed interface PlayResult { data object Ok; data class Failed(val step: Int /*1부터*/, val label: String); data object ServiceOff; data object AppMissing }`
  - `class RoutinePlayer(ctx: Context) { suspend fun play(r: Routine): PlayResult }` — 앱을 CLEAR_TASK로 실행 → 단계 i마다 0.5초 간격 최대 8초 `resolveStep` 폴링; Missing으로 끝나면 스크롤 가능한 첫 노드에 `ACTION_SCROLL_FORWARD`(매번 0.5초 대기 후 재확인) 최대 5회; 여전히 Missing이면 Failed(i+1, steps[i].label()). Found/Skipped면 `clickTarget` info에 `ACTION_CLICK`, 없으면 bounds 중앙을 `dispatchGesture` 탭(50ms). 클릭 후 0.5초 대기, 다음 인덱스(Skipped면 nextIndex+1).
  - accessibility_service.xml: `accessibilityEventTypes="typeViewClicked|typeWindowStateChanged|typeWindowContentChanged"`, `accessibilityFlags="flagReportViewIds|flagRetrieveInteractiveWindows|flagIncludeNotImportantViews"`, `canRetrieveWindowContent="true"`, `canPerformGestures="true"`, `notificationTimeout="100"`, `description="@string/access_desc"` (`"빌레 루틴을 녹화하고 재생할 때만 화면 버튼을 읽고 누릅니다."`).
  - Manifest: `<service android:name=".access.EveAccessibilityService" android:exported="false" android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">` + intent-filter `android.accessibilityservice.AccessibilityService` + meta-data `android.accessibilityservice`.

- [ ] **Step 1:** 위 파일 구현(로컬 :app 빌드 불가)
- [ ] **Step 2:** 커밋 후 푸시, CI `:app:assembleDebug` 성공 확인 (`gh api repos/Koonyang/Project-EVE/actions/runs?branch=claude/gifted-lovelace-ybxiqx&per_page=1`)
- [ ] **Step 3:** 커밋 메시지 `feat(app): 루틴 녹화·재생 접근성 서비스`

### Task 5: 저장소 + 실행기 + 바로 실행 경로 (:app)

**Files:**
- Create: `app/src/main/java/dev/eve/assistant/routine/RoutineRepository.kt`
- Modify: `EveApp.kt`, `exec/AndroidActionExecutor.kt`, `ui/ChatController.kt`

**Interfaces:**
- Consumes: Task 1–4 전부
- Produces:
  - `class RoutineRepository(ctx: Context) { val routines: StateFlow<List<Routine>>; fun save(r: Routine); fun delete(id: String) }` — `filesDir/routines.json`, `encodeRoutines/decodeRoutines`, 쓰기는 임시파일 후 rename.
  - `EveApp.routines by lazy { RoutineRepository(this) }`; ChatController 생성자에 `routines: RoutineRepository` 추가.
  - 실행기 `Action.RunRoutine`:
    1. 이름 비교(공백 제거·소문자)로 루틴 찾기, 없으면 `"등록된 루틴 없음: {name}"`.
    2. 가드 통과 후 keyguard 잠김이면 `unlockerProvider()?.unlock()`; false/null이면 `NEED_UNLOCK`.
    3. `onLaunched()` 호출 → `RoutinePlayer.play`.
    4. Ok→`"{name} 화면 열었어요"`, Failed→실패 문구 + 실패 알림(채널 `"routine"`, 제목 "루틴 실패"), ServiceOff→`"접근성 권한이 꺼져 있어요. 빌레 앱 루틴 탭에서 켜 주세요"`, AppMissing→`"앱이 설치되어 있지 않아요"`. 결과는 메인 스레드 토스트로도 표시.
    - describeForConfirm에 `is Action.RunRoutine -> "루틴 실행" to action.name`.
  - ChatController.send: 설정 확인 **이전에** `matchRoutine(t, routines.routines.value)`가 있으면 AI 없이 `executor.execute(Action.RunRoutine(r.name))`를 같은 job/busy 흐름에서 실행, `add(out)`, `onReply`. history에는 user/assistant 두 메시지를 추가(다음 AI 대화 맥락용). 없으면 기존 흐름 + `Agent(..., routines = routineSummary(list))`.

- [ ] **Step 1:** 구현
- [ ] **Step 2:** 푸시, CI 성공 확인
- [ ] **Step 3:** 커밋 `feat(app): 루틴 저장소와 실행 연결`

### Task 6: 루틴 탭 UI + 시작하기 안내 + README (:app)

**Files:**
- Create: `app/src/main/java/dev/eve/assistant/ui/RoutineScreen.kt`
- Modify: `MainActivity.kt`, `ui/OnboardingScreen.kt`, `README.md`

**Interfaces:**
- Consumes: `RoutineRepository`, `EveAccessibilityService.startRecording/isEnabled`, `RoutinePlayer`
- Produces:
  - 탭 순서 `채팅, 루틴, 설정, 시작하기, 목소리`(미설정 시 시작 탭 인덱스 3). 설정 저장 후 이동 인덱스 0 유지.
  - `RoutineScreen(repo, modifier)`: 접근성 꺼짐이면 상단 안내 + `Settings.ACTION_ACCESSIBILITY_SETTINGS` 버튼(앱 정보 "제한된 설정 허용" 먼저라는 설명 포함). 목록 카드(이름, 앱 라벨, 부르는 말, ▶ 테스트=`RoutinePlayer.play` 후 결과 토스트, ✎ 편집). "+ 새 루틴" → 입력(이름, 부르는 말 쉼표 구분, 시작 앱 드롭다운: 런처 앱 목록) → "녹화 시작". 녹화 완료 콜백 단계가 비어 있지 않으면 편집 화면으로.
  - 편집 화면: 단계 목록 `"{n}. {label}"`, ✎=text/contentDesc 수정 다이얼로그(인라인 카드 가능), 🗑 삭제, [다시 녹화], [저장], [루틴 삭제].
  - Onboarding: "3. 루틴용 접근성 켜기" 섹션 + 버튼.
  - README: 루틴 사용법, 접근성/제한된 설정 안내, 잠금 시 동작.

- [ ] **Step 1:** 구현
- [ ] **Step 2:** 푸시, CI 성공 + APK 아티팩트 확인
- [ ] **Step 3:** 커밋 `feat(app): 루틴 탭과 안내`
