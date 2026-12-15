# 빌레 주제별 기억 · 로컬 계산기 · 엑시옴 연동 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 기억을 주제별로 저장해 관련된 것만 프롬프트에 넣고, 계산은 폰에서 하며, 엑시옴 서버를 없어도 되는 보조 장치로 붙인다.

**Architecture:** 판단 로직(계산, 기억 선택, 엑시옴 클라이언트·서킷 브레이커·폴백, outbox, 제안)은 전부 `:core` 순수 JVM + JUnit 테스트. `:app`은 파일 저장소, WorkManager 동기화 작업, 설정·제안 UI만 맡는다. 엑시옴은 `AxiomClient` 인터페이스 뒤에 숨기고 기능별 `AxiomMode`로 의존도를 조절한다.

**Tech Stack:** Kotlin 2.0.21, kotlinx-serialization 1.7.3, coroutines 1.9.0, OkHttp 4.12.0(+MockWebServer), JUnit 5, Jetpack Compose, `androidx.work:work-runtime-ktx:2.10.0`(신규).

**Spec:** `docs/superpowers/specs/2026-12-15-ville-memory-calc-axiom-design.md`

## Global Constraints
- 구조: `:core` 순수 JVM 로직 + 테스트, `:app` 안드로이드. 새 판단 로직은 `:core`에.
- 기억: 주제당 최대 40개, 항목 200자, 주입 예산 기본 1,500자. PROFILE·CORRECTIONS 항상 포함.
- 기억 스키마 `version = 1`. 저장 파일 `memory.json`(앱 내부).
- 엑시옴 기본 단계 ASSIST. PRIMARY 실시간 호출 타임아웃 4초. 서킷 브레이커: 연속 3회 실패 → 10분 차단 → 1회 시험.
- HTTP 타임아웃: connect 5초, read 10초, call 15초.
- outbox 최대 500개 / 2,000,000바이트. 사용 로그 30일 보관. 무시한 제안 30일 재표시 금지.
- 동기화 작업: 6시간 주기, 와이파이(UNMETERED) + 충전 중. 백업은 하루 1회.
- 사용 로그에 대화 원문·연락처 이름·전화번호·문자 내용 금지. 로그 수집 기본 꺼짐.
- 잠금 상태에서 기억 노출 금지(기존 `canSeeMemories` 유지, `recall_memory`도 동일).
- 엑시옴 키는 Keystore 암호화(`SecureSettings.encrypt`) 저장.
- 엑시옴 요청 본문에 `schema` 정수 포함(현재 1). 응답의 모르는 필드는 무시.
- 앱 빌드는 이 컨테이너에 Android SDK가 없어 CI(`.github/workflows/android.yml`)에서 확인. `:core`는 로컬 `./gradlew :core:test`.

## Review Focus
1. **엑시옴 서버가 응답 없이 매달림** → 대화가 멈추면 안 됨. HTTP 타임아웃 + PRIMARY 4초 폴백 + 브레이커. (Task 7, 8 테스트)
2. **계산 오탐** — "3시 30분 알람", "엄마한테 2만원 보냈다고 문자", "2명이 5시에 만나" → 가로채지 않고 AI로. (Task 2 테스트)
3. **조사 붙은 말로 기억 찾기** — "엄마한테 문자해" → "엄마는 연락처에 '어머니'" 항목이 골라져야 함. (Task 4 테스트)
4. **손상된 파일** — `memory.json`/outbox/제안 JSON이 깨져도 앱이 죽지 않고, 기억 파일은 `.bad`로 보존 후 빈 상태(또는 이전 prefs 이전)로 시작. (Task 3, 9 테스트 + Task 5 저장소)
5. **서버 응답 형식이 다름/스키마 다름** — 파싱 실패는 예외 없이 "결과 없음"으로 처리, 제안이 안 생길 뿐. (Task 8, 10 테스트)

---

## File Structure
```
core/src/main/kotlin/eve/core/
  calc/Calc.kt            수식 계산 + 한국어 숫자 정규화
  calc/CalcIntent.kt      AI 앞 가로채기 패턴
  memory/MemoryBook.kt    MemoryTopic, MemoryItem, MemoryBook, 추가/삭제/고정/검색/분류/이전/직렬화
  memory/MemorySelector.kt 관련 기억 고르기 + 프롬프트 블록
  axiom/Axiom.kt          AxiomFeature, AxiomMode, 모델, AxiomClient, NoopAxiomClient, AxiomUnavailable, effectiveMode, withAxiom
  axiom/CircuitBreaker.kt
  axiom/HttpAxiomClient.kt
  axiom/Outbox.kt         OutboxItem, Outbox
  axiom/UsageLog.kt       UsageEvent, usageEventFor, LoggingExecutor, prune
  axiom/Suggestions.kt    Suggestion, SuggestionBook, 결과 파싱
  Tools.kt, SystemPrompt.kt, Agent.kt, Memory.kt(수정/정리)
app/src/main/java/dev/eve/assistant/
  data/MemoryStore.kt     (재작성) memory.json + prefs 이전
  axiom/AxiomRepository.kt 파일 저장(outbox, 결과, 로그, 제안, 대기 작업 id) + 클라이언트 생성
  axiom/AxiomSyncWorker.kt WorkManager 작업
  data/SecureSettings.kt  (수정) 엑시옴 주소·키·단계·로그 토글
  ui/ChatController.kt, ui/SettingsScreen.kt, ui/SettingsHost.kt, ui/ChatScreen.kt, exec/AndroidActionExecutor.kt (수정)
```

---

### Task 1: 로컬 계산기 `Calc`

**Files:**
- Create: `core/src/main/kotlin/eve/core/calc/Calc.kt`
- Test: `core/src/test/kotlin/eve/core/calc/CalcTest.kt`

**Interfaces:**
- Produces: `object Calc { fun eval(expr: String): BigDecimal?; fun normalizeKoreanNumbers(s: String): String; fun format(v: BigDecimal): String }`

- [ ] **Step 1: Write the failing test**
```kotlin
class CalcTest {
    @Test fun arithmetic() {
        assertEquals("14", Calc.format(Calc.eval("2+3*4")!!))
        assertEquals("20", Calc.format(Calc.eval("(2+3)*4")!!))
        assertEquals("1,024", Calc.format(Calc.eval("2^10")!!))
        assertEquals("0.3333333333", Calc.format(Calc.eval("1/3")!!))
        assertEquals("6", Calc.format(Calc.eval("12×3÷6")!!))
        assertEquals("-5", Calc.format(Calc.eval("-2-3")!!))
    }
    @Test fun percentIsDivideBy100() = assertEquals("15", Calc.format(Calc.eval("150*10%")!!))
    @Test fun invalidReturnsNull() {
        assertNull(Calc.eval("1/0")); assertNull(Calc.eval("2+")); assertNull(Calc.eval("abc")); assertNull(Calc.eval(""))
    }
    @Test fun koreanUnits() {
        assertEquals("35000", Calc.normalizeKoreanNumbers("3만 5천원"))
        assertEquals("150000000", Calc.normalizeKoreanNumbers("1.5억"))
        assertEquals("12000/4", Calc.normalizeKoreanNumbers("1만2천원/4"))
        assertEquals("30000 4명", Calc.normalizeKoreanNumbers("3만원 4명"))
        assertEquals("1500", Calc.normalizeKoreanNumbers("1,500원"))
    }
}
```
- [ ] **Step 2:** `./gradlew :core:test --tests 'eve.core.calc.CalcTest'` → FAIL(미정의).
- [ ] **Step 3: Implement** `Calc.eval`: 재귀 하강 파서(`+ - * / × ÷ x ^ % ( )`, 단항 `-`), `BigDecimal` 나눗셈 `scale 10, HALF_UP`, 0 나누기·문법 오류는 null. `%`는 후위 연산자로 값/100. `format`: `stripTrailingZeros`, 정수부 천 단위 쉼표, 지수 표기 금지(`toPlainString`). `normalizeKoreanNumbers`: 숫자(소수 허용)+단위(천=1e3, 만=1e4, 억=1e8, 조=1e12)의 연속 묶음을 합산해 정수 숫자로 바꾸고, 숫자 사이 쉼표와 숫자 바로 뒤 `원`을 제거한다. 그 밖의 글자는 그대로.
- [ ] **Step 4:** 같은 명령 → PASS.
- [ ] **Step 5:** `git add core/src/*/kotlin/eve/core/calc && git commit -m "core: 로컬 계산기 Calc"`

### Task 2: 계산 가로채기 + `calculate` 도구

**Files:**
- Create: `core/src/main/kotlin/eve/core/calc/CalcIntent.kt`
- Modify: `core/src/main/kotlin/eve/core/Tools.kt`, `core/src/main/kotlin/eve/core/SystemPrompt.kt`, `app/src/main/java/dev/eve/assistant/ui/ChatController.kt`, `app/src/main/java/dev/eve/assistant/exec/AndroidActionExecutor.kt`
- Test: `core/src/test/kotlin/eve/core/calc/CalcIntentTest.kt`, `core/src/test/kotlin/eve/core/ToolsTest.kt`

**Interfaces:**
- Consumes: `Calc` (Task 1)
- Produces: `fun matchCalc(utterance: String): String?` (답 문장 또는 null), `Action.Calculate(val expr: String)`, 도구 이름 `calculate`(인자 `expr`).

- [ ] **Step 1: Write the failing test**
```kotlin
class CalcIntentTest {
    @Test fun pureExpression() {
        assertEquals("1,234 나와요.", matchCalc("1000+234"))
        assertEquals("7,500 나와요.", matchCalc("3만/4는 얼마야?"))
    }
    @Test fun split() {
        assertEquals("한 명당 8,334원이에요.", matchCalc("2만 5천원 3명이서 나누면"))   // 원 단위 올림
        assertEquals("한 명당 7,500원이에요.", matchCalc("3만원 4명 엔빵"))
    }
    @Test fun discount() = assertEquals("할인하면 42,500원이에요.", matchCalc("5만원 15% 할인하면?"))
    @Test fun percentOf() = assertEquals("4,500 나와요.", matchCalc("3만의 15%"))
    @Test fun notIntercepted() {
        listOf("3시 30분 알람", "엄마한테 2만원 보냈다고 문자", "2명이 5시에 만나", "오늘 날씨", "1+1 행사 뭐 있어", "")
            .forEach { assertNull(matchCalc(it), it) }
    }
    @Test fun calculateTool() =
        assertEquals(Action.Calculate("3*4"), ToolParser.parse("calculate", """{"expr":"3*4"}""").getOrThrow())
}
```
- [ ] **Step 2:** `./gradlew :core:test --tests 'eve.core.calc.CalcIntentTest'` → FAIL.
- [ ] **Step 3: Implement** `matchCalc`: 입력을 `Calc.normalizeKoreanNumbers` 후 패턴 순서대로 검사.
  - 나누기: `^(\d+)\s*(\d+)\s*명(이서|이|에서)?\s*(나누|엔빵|n빵|더치)` → `ceil(a/b)` → `"한 명당 ${format}원이에요."`
  - 할인: `^(\d+)\s*(\d+(?:\.\d+)?)\s*%\s*할인` → `a*(100-p)/100` → `"할인하면 ${format}원이에요."`
  - 퍼센트: `^(\d+)\s*(의|에서)\s*(\d+(?:\.\d+)?)\s*%` → `"${format} 나와요."`
  - 순수 수식: 끝의 `(은|는)?\s*(얼마|몇)?\s*(야|예요|에요|지|이야)?\s*\??` 제거 후 `^[0-9+\-*/×÷x().%^ ]+$`이고 연산자 1개 이상 → `"${format} 나와요."`. 그 외 null.
  - `Tools.kt`: `Action.Calculate`, 도구 `calculate`("수식을 정확히 계산한다. 숫자 계산은 암산하지 말고 이것을 써", 필수 `expr`), 파서 분기.
  - `SystemPrompt.kt` 도구 규칙에 한 줄: `- 숫자 계산은 암산하지 말고 calculate를 써.`
  - `AndroidActionExecutor`: `is Action.Calculate -> Calc.eval(Calc.normalizeKoreanNumbers(action.expr))?.let(Calc::format) ?: "계산할 수 없는 식: ${action.expr}"`.
  - `ChatController.send`: `matchRoutine` 바로 뒤에 `matchCalc(t)?.let { reply -> history += user/assistant; add(reply); onReply?.invoke(reply); return }` (설정 미완료여도 동작).
- [ ] **Step 4:** `./gradlew :core:test` → 전체 PASS(기존 ToolsTest가 도구 수를 세면 갱신).
- [ ] **Step 5:** commit `"계산 가로채기와 calculate 도구"`

### Task 3: `MemoryBook` 데이터·분류·이전·직렬화

**Files:**
- Create: `core/src/main/kotlin/eve/core/memory/MemoryBook.kt`
- Test: `core/src/test/kotlin/eve/core/memory/MemoryBookTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Serializable enum class MemoryTopic(val label: String) { PROFILE("프로필"), PEOPLE("사람"), HABITS("습관"), PREFS("취향"), CORRECTIONS("교정"), MISC("기타") }
@Serializable enum class MemorySource { USER, AXIOM }
@Serializable data class MemoryItem(val id: String, val topic: MemoryTopic, val text: String, val createdAt: Long, val updatedAt: Long, val source: MemorySource = MemorySource.USER, val pinned: Boolean = false)
@Serializable data class MemoryBook(val items: List<MemoryItem> = emptyList(), val version: Int = 1)
object Memories {
  const val MAX_PER_TOPIC = 40; const val MAX_LEN = 200
  fun add(book: MemoryBook, text: String, topic: MemoryTopic?, now: Long, source: MemorySource = MemorySource.USER, id: () -> String = { UUID.randomUUID().toString() }): MemoryBook
  fun remove(book: MemoryBook, query: String): Pair<MemoryBook, List<MemoryItem>>
  fun removeIds(book: MemoryBook, ids: Set<String>): MemoryBook
  fun setPinned(book: MemoryBook, id: String, pinned: Boolean): MemoryBook
  fun recall(book: MemoryBook, query: String, limit: Int = 10): List<MemoryItem>
  fun classify(text: String): MemoryTopic
  fun migrate(oldLines: List<String>, now: Long): MemoryBook
  fun encode(book: MemoryBook): String
  fun decode(json: String): MemoryBook?   // 깨졌거나 version>1이면 null
}
```
- [ ] **Step 1: Write the failing test** — 다음 테스트들:
  - `addTrimsDedupesAcrossTopics`: 같은 문장(대소문자·앞뒤 공백 무시)을 다른 topic으로 추가하면 항목 1개, topic·updatedAt 갱신, createdAt 유지.
  - `addCapsPerTopicDroppingOldestUnpinned`: PEOPLE에 고정 1개 + 45개 추가 → PEOPLE 40개, 고정 항목 남음, 가장 오래된 비고정부터 사라짐. 다른 주제는 영향 없음.
  - `addTruncatesTo200AndIgnoresBlank`.
  - `removeBySubstringBothWays`: 기존 `MemoryList.remove`와 같은 규칙(`it.contains(q) || q.contains(it)`, 대소문자 무시).
  - `classifyKeywords`: `"엄마는 연락처에 어머니"`→PEOPLE, `"매일 아침 7시에 출근"`→HABITS, `"민트초코 싫어함"`→PREFS, `"사용자 이름은 수현"`→PROFILE, `"보리는 고양이"`→MISC.
  - `recallMatchesTextOrTopicLabel`: `recall(book,"사람")`은 PEOPLE 전부(최대 10), `recall(book,"커피")`는 텍스트 포함 항목.
  - `migrateKeepsOrderAsTimestamps`: 이전된 항목 수 = 입력 수(빈 줄 제외), 입력 순서대로 updatedAt 증가.
  - `decodeCorruptOrFutureVersionIsNull`: `decode("{")`==null, `decode("""{"items":[],"version":2}""")`==null, `decode(encode(book))==book`.
- [ ] **Step 2:** `./gradlew :core:test --tests 'eve.core.memory.MemoryBookTest'` → FAIL.
- [ ] **Step 3: Implement.** 분류 키워드(위에서부터 첫 매치):
  - PROFILE: `이름은, 내 이름, 호칭, 나이, 생일, 직업, 직장, 학교, 사는 곳, 말투`
  - PEOPLE: `엄마, 아빠, 어머니, 아버지, 누나, 언니, 형, 오빠, 동생, 친구, 남친, 여친, 남자친구, 여자친구, 아내, 남편, 와이프, 할머니, 할아버지, 선생님, 팀장, 동료`
  - HABITS: `매일, 아침, 저녁, 밤에, 출근, 퇴근, 주말, 평일, 항상, 보통, 시에`
  - PREFS: `좋아, 싫어, 선호, 즐겨, 취향, 안 먹, 못 먹`
  - 그 외 MISC. (CORRECTIONS는 모델이 topic으로 명시할 때만.)
  - `encode/decode`는 `EveJson` 사용, `decode`는 `runCatching` + version 검사.
- [ ] **Step 4:** PASS 확인.
- [ ] **Step 5:** commit `"core: 주제별 기억 MemoryBook"`

### Task 4: `MemorySelector`

**Files:**
- Create: `core/src/main/kotlin/eve/core/memory/MemorySelector.kt`
- Test: `core/src/test/kotlin/eve/core/memory/MemorySelectorTest.kt`

**Interfaces:**
- Consumes: Task 3 타입.
- Produces: `data class MemorySelection(val items: List<MemoryItem>, val more: Map<MemoryTopic, Int>)`, `fun selectMemories(book: MemoryBook, utterance: String, recent: List<String> = emptyList(), budget: Int = 1500): MemorySelection`, `fun MemorySelection.toPrompt(): String` (빈 선택+more 없음이면 `""`).

- [ ] **Step 1: Write the failing test**
  - `alwaysIncludesProfileAndCorrections`: 관련 없는 말("안녕")에도 PROFILE·CORRECTIONS 항목 포함, PEOPLE 항목 제외, `more[PEOPLE]==개수`.
  - `particleUtteranceMatchesItem`: 항목 `"엄마는 연락처에 '어머니'로 저장됨"`(PEOPLE), 말 `"엄마한테 늦는다고 문자해"` → 포함.
  - `recentTurnsScoreLower`: 말에 걸린 항목이 최근 대화에만 걸린 항목보다 앞.
  - `topicWordBonus`: 말 `"동생 생일 언제야"`, 항목 `"동생 생일은 3월 2일"`(PEOPLE)과 `"생일 케이크는 초코"`(PREFS) → 둘 다 포함되고 PEOPLE 항목이 앞.
  - `respectsBudget`: 각 50자 항목 100개, budget 1500 → `items.sumOf { it.text.length + 3 } <= 1500`.
  - `promptFormat`: `toPrompt()` ==
    ```
    사용자에 대해 기억하는 것:
    - 사용자 이름은 수현
    그 밖에 기억 있음: 사람 2, 습관 1 (필요하면 recall_memory)
    ```
    (more가 비면 마지막 줄 생략, 순서는 MemoryTopic 선언 순.)
- [ ] **Step 2:** FAIL 확인.
- [ ] **Step 3: Implement** 점수 규칙:
  - 항목 토큰 = 공백·문장부호로 나눈 뒤 끝의 조사(`은 는 이 가 을 를 의 에 에게 한테 도 로 으로 와 과 랑`, 긴 것부터) 제거, 2글자 이상만.
  - 말에 토큰이 포함되면 +2(항목당 최대 1회), 최근 대화에 포함되면 +1, 말에 항목 주제의 Task 3 키워드가 있으면 +1.
  - 항상 주제 먼저 `updatedAt` 내림차순으로 예산까지, 이어서 점수>0 항목을 (점수 desc, updatedAt desc)로 예산까지. 길이 = `text.length + 3`.
  - `more` = 선택 안 된 항목의 주제별 개수(0 제외).
- [ ] **Step 4:** PASS.
- [ ] **Step 5:** commit `"core: 관련 기억 고르기"`

### Task 5: 기억 연결 (도구, 프롬프트, 저장소, 설정 화면)

**Files:**
- Modify: `core/src/main/kotlin/eve/core/Tools.kt`, `SystemPrompt.kt`, `Agent.kt`, `Memory.kt`(MemoryList 삭제, trimHistory 유지)
- Modify: `app/.../data/MemoryStore.kt`(재작성), `exec/AndroidActionExecutor.kt`, `ui/ChatController.kt`, `ui/SettingsScreen.kt`(`MemorySettings`)
- Test: `core/src/test/kotlin/eve/core/MemoryTest.kt`(갱신), `AgentTest.kt`(필요 시)

**Interfaces:**
- Consumes: Task 3, 4.
- Produces: `Action.Remember(val fact: String, val topic: MemoryTopic? = null)`, `Action.RecallMemory(val query: String)`, `systemPrompt(..., memoryBlock: String = "")`(기존 `memories` 파라미터 대체), `Agent(..., memoryBlock: String = "")`. 앱: `MemoryStore.book: StateFlow<MemoryBook>`, `add(text, topic, source)`, `remove(query): List<MemoryItem>`, `removeIds(ids)`, `setPinned(id, pinned)`, `recall(query)`.

- [ ] **Step 1: Write the failing test** (MemoryTest 갱신)
  - `parsesRememberWithTopic`: `{"fact":"엄마 생일 5월","topic":"people"}` → `Remember("엄마 생일 5월", MemoryTopic.PEOPLE)`; topic 없음 → `topic=null`; 모르는 topic 문자열 → `topic=null`(실패 아님).
  - `parsesRecall`: `recall_memory {"query":"엄마"}` → `RecallMemory("엄마")`.
  - `promptIncludesMemoryBlockAndCorrectionRule`: `systemPrompt(now, KOREA, memoryBlock = "사용자에 대해 기억하는 것:\n- X")`가 블록을 포함하고, `"교정"`·`"recall_memory"` 안내 문구 포함.
  - 기존 `MemoryList` 테스트 삭제.
- [ ] **Step 2:** FAIL.
- [ ] **Step 3: Implement**
  - `remember` 도구에 `topic`(string, "profile|people|habits|prefs|corrections|misc 중 하나. 사용자가 빌레의 실수를 고쳐 주면 corrections") 추가, 파싱은 `MemoryTopic.entries.firstOrNull { it.name.equals(s, true) }`.
  - `recall_memory` 도구("프롬프트에 없는 기억을 주제나 낱말로 찾는다", 필수 `query`).
  - 시스템 프롬프트 기억 섹션에 두 줄 추가: `- 사용자가 '아니 그거 말고'처럼 네 실수를 고쳐 주면 그 내용을 topic=corrections로 remember 해.` / `- 목록에 없는 기억이 필요하면 recall_memory로 찾아.` 끝부분은 `memoryBlock`이 비지 않으면 `"\n\n" + memoryBlock`.
  - `MemoryStore`: 파일 `memory.json`. 로드 순서: 파일 있음 → `decode`, null이면 파일을 `memory.json.bad`로 이름 바꾸고 아래로. 파일 없음 → 기존 prefs `eve_memory`의 `items`가 있으면 `Memories.migrate` 후 저장하고 prefs에 `migrated=true`(삭제는 안 함). 쓰기는 `.tmp` 후 rename(RoutineRepository와 같은 방식).
  - `AndroidActionExecutor`: Remember → `add(fact, topic ?: Memories.classify(fact), USER)`; RecallMemory → 잠금이면 `"잠금 상태라 기억을 볼 수 없음"`, 아니면 결과를 `"[주제] 내용"` 줄로, 없으면 `"'$query' 관련 기억 없음"`.
  - `ChatController`: `memoryBlock = if (canSeeMemories()) selectMemories(memory.book.value, t, history.takeLast(4).filter { it.role != "system" }.mapNotNull { it.content }).toPrompt() else ""`.
  - `MemorySettings`: 주제별 묶음 목록(주제 제목 + 개수), 항목마다 고정 토글·삭제, `source=AXIOM`은 "엑시옴" 작은 표시, 상단에 직접 추가 입력칸(주제 자동 분류), "엑시옴이 만든 기억 모두 지우기" 버튼(해당 항목 있을 때만).
- [ ] **Step 4:** `./gradlew :core:test` PASS. 앱 컴파일은 CI(푸시 후 android.yml) 확인.
- [ ] **Step 5:** commit `"기억을 주제별 저장·선택 주입으로 전환"`

### Task 6: 엑시옴 핵심 타입 + Noop + 폴백

**Files:**
- Create: `core/src/main/kotlin/eve/core/axiom/Axiom.kt`
- Test: `core/src/test/kotlin/eve/core/axiom/AxiomTest.kt`

**Interfaces:**
- Produces:
```kotlin
enum class AxiomFeature(val wire: String) { ROUTINE_SUGGEST("routine_suggest"), MEMORY_TIDY("memory_tidy"), DATA_QUERY("data_query"), BACKUP("backup") }
@Serializable enum class AxiomMode { OFF, ASSIST, PRIMARY }
@Serializable data class AxiomHealth(val version: String, val features: Set<String>)
@Serializable data class AxiomJob(val kind: String, val schema: Int = 1, val payload: JsonElement)
@Serializable data class AxiomResult(val status: String, val result: JsonElement? = null)   // status: pending|running|done|failed
@Serializable data class AxiomQuery(val kind: String, val schema: Int = 1, val payload: JsonElement)
class AxiomUnavailable(msg: String, cause: Throwable? = null) : Exception(msg, cause)
interface AxiomClient {
  suspend fun health(): AxiomHealth
  suspend fun submit(job: AxiomJob): String
  suspend fun result(id: String): AxiomResult?        // done이 아니면 null, failed는 AxiomResult(status="failed")
  suspend fun query(q: AxiomQuery): JsonElement
  suspend fun backup(memoryJson: String)
  suspend fun deleteAll()
}
object NoopAxiomClient : AxiomClient   // health → AxiomHealth("none", emptySet()), 나머지 throw AxiomUnavailable("엑시옴 꺼짐")
fun effectiveMode(chosen: AxiomMode, health: AxiomHealth?, feature: AxiomFeature): AxiomMode
suspend fun <T> withAxiom(mode: AxiomMode, timeoutMs: Long = 4000, remote: suspend () -> T, local: suspend () -> T): T
```
- [ ] **Step 1: Write the failing test** (`runTest`)
  - `effectiveModeOffWhenUnsupportedOrNoHealth`: health null → OFF; features에 wire 없음 → OFF; 있으면 chosen 그대로.
  - `withAxiomOffAndAssistUseLocal`: OFF/ASSIST에서 remote 호출 횟수 0.
  - `withAxiomPrimaryFallsBackOnError`: remote가 `AxiomUnavailable` → local 값.
  - `withAxiomPrimaryFallsBackOnTimeout`: remote가 `delay(10_000)` → 가상 시간 4초 뒤 local 값.
  - `withAxiomPropagatesOuterCancellation`: 바깥 job 취소 시 CancellationException 전파(local로 삼키지 않음).
  - `noopHealthEmptyAndCallsThrow`.
- [ ] **Step 2:** FAIL.
- [ ] **Step 3: Implement.** `withAxiom`의 PRIMARY: `try { withTimeout(timeoutMs) { remote() } } catch (e: TimeoutCancellationException) { local() } catch (e: CancellationException) { throw e } catch (e: Exception) { local() }`.
- [ ] **Step 4:** PASS.
- [ ] **Step 5:** commit `"core: 엑시옴 클라이언트 계약과 폴백"`

### Task 7: `CircuitBreaker`

**Files:**
- Create: `core/src/main/kotlin/eve/core/axiom/CircuitBreaker.kt`
- Test: `core/src/test/kotlin/eve/core/axiom/CircuitBreakerTest.kt`

**Interfaces:**
- Consumes: `AxiomClient`, `AxiomUnavailable` (Task 6)
- Produces: `class CircuitBreaker(private val delegate: AxiomClient, private val clock: () -> Long, private val maxFailures: Int = 3, private val coolDownMs: Long = 600_000) : AxiomClient { enum class State { CLOSED, OPEN, HALF_OPEN }; val state: State; val lastSuccessAt: Long? }`

- [ ] **Step 1: Write the failing test**
  - `opensAfterThreeFailures`: 실패하는 가짜 delegate로 3번 호출 → OPEN, 4번째는 delegate 호출 없이 `AxiomUnavailable`.
  - `halfOpenAfterCooldownAllowsOneTrial`: 시계 +600_000 → 1회 위임; 실패면 다시 OPEN(쿨다운 재시작), 성공이면 CLOSED + 실패 수 0 + `lastSuccessAt` 갱신.
  - `successResetsCount`: 실패 2 → 성공 → 실패 2 → 여전히 CLOSED.
  - `cancellationIsNotAFailure`: delegate가 `CancellationException` → 전파되고 실패 수 증가 없음.
- [ ] **Step 2:** FAIL. **Step 3:** 모든 메서드를 `guard { delegate.x() }`로 감싸 구현, `@Synchronized` 상태 갱신. **Step 4:** PASS.
- [ ] **Step 5:** commit `"core: 엑시옴 서킷 브레이커"`

### Task 8: `HttpAxiomClient`

**Files:**
- Create: `core/src/main/kotlin/eve/core/axiom/HttpAxiomClient.kt`
- Test: `core/src/test/kotlin/eve/core/axiom/HttpAxiomClientTest.kt` (MockWebServer)

**Interfaces:**
- Consumes: Task 6 타입.
- Produces: `class HttpAxiomClient(baseUrl: String, apiKey: String, http: OkHttpClient = defaultHttp()) : AxiomClient`, `fun defaultHttp(): OkHttpClient` (connect 5s, read 10s, call 15s).

엔드포인트(스펙 계약 + 삭제):
`GET /v1/health`, `POST /v1/jobs`→`{"id"}`, `GET /v1/jobs/{id}`→`AxiomResult`, `POST /v1/query`→`{"answer"}`, `PUT /v1/backup/memory`(본문 MemoryBook JSON), `DELETE /v1/data`.

- [ ] **Step 1: Write the failing test**
  - `sendsBearerAndSchema`: submit 요청의 `Authorization == "Bearer k"`, 본문 JSON `schema == 1`, `kind` 일치; 응답 `{"id":"j1","extra":1}` → `"j1"`(모르는 필드 무시).
  - `resultPendingIsNullDoneReturns`: `{"status":"running"}` → null; `{"status":"done","result":{"a":1}}` → status done, result 일치.
  - `non2xxThrowsUnavailable`: 500, 401, 404 → `AxiomUnavailable`.
  - `malformedBodyThrowsUnavailable`: `"<html>"` → `AxiomUnavailable`.
  - `slowServerTimesOut`: `setBodyDelay(30, SECONDS)` + 테스트용 read 1초 클라이언트 → `AxiomUnavailable`.
  - `baseUrlTrailingSlashOk`: `"http://h/"`와 `"http://h"` 모두 `/v1/health`로.
- [ ] **Step 2:** FAIL. **Step 3:** `withContext(Dispatchers.IO)`에서 OkHttp 동기 호출, `IOException`·직렬화 예외·non-2xx를 `AxiomUnavailable`로 변환. **Step 4:** PASS.
- [ ] **Step 5:** commit `"core: 엑시옴 HTTP 클라이언트"`

### Task 9: outbox + 사용 로그

**Files:**
- Create: `core/src/main/kotlin/eve/core/axiom/Outbox.kt`, `core/src/main/kotlin/eve/core/axiom/UsageLog.kt`
- Test: `core/src/test/kotlin/eve/core/axiom/OutboxTest.kt`, `UsageLogTest.kt`

**Interfaces:**
- Produces:
```kotlin
@Serializable data class OutboxItem(val id: String, val kind: String, val createdAt: Long, val payload: String)
object Outbox { const val MAX_ITEMS = 500; const val MAX_BYTES = 2_000_000
  fun enqueue(list: List<OutboxItem>, item: OutboxItem): List<OutboxItem>
  fun encode(list: List<OutboxItem>): String; fun decode(json: String): List<OutboxItem>  // 깨지면 emptyList()
}
@Serializable data class UsageEvent(val at: Long, val tool: String, val app: String? = null, val routine: String? = null)
fun usageEventFor(action: Action, at: Long): UsageEvent?
fun pruneUsage(events: List<UsageEvent>, now: Long, days: Int = 30): List<UsageEvent>
class LoggingExecutor(private val inner: ActionExecutor, private val enabled: () -> Boolean, private val sink: (UsageEvent) -> Unit, private val clock: () -> Long = System::currentTimeMillis) : ActionExecutor
```
- [ ] **Step 1: Write the failing test**
  - `enqueueDropsOldestUsageLogsFirst`: 500개 가득(usage_log 300 + backup 200) + 1개 추가 → 크기 500, 가장 오래된 usage_log가 빠지고 backup은 그대로. usage_log가 없으면 가장 오래된 아무거나.
  - `enqueueRespectsByteCap`: payload 합이 2,000,000 넘지 않음.
  - `decodeCorruptIsEmpty`.
  - `usageEventNoPersonalData`: `SendSms("010-1234","몰래")` → `UsageEvent(at,"send_sms")`(app/routine null, 번호·본문 없음); `Call`, `FindContact`도 tool만; `OpenApp("유튜브")` → app="유튜브"; `RunRoutine("인강")` → routine="인강"; `SearchInApp("네이버","맛집")` → app="네이버"(query 없음); `Remember`, `Forget`, `RecallMemory`, `Calculate` → null.
  - `pruneKeeps30Days`.
  - `loggingExecutorRespectsToggleAndPassesResult`: enabled=false면 sink 호출 0; true면 1; 반환값은 inner 결과 그대로; inner가 예외면 기록 없이 전파.
- [ ] **Step 2:** FAIL. **Step 3:** 구현. **Step 4:** PASS.
- [ ] **Step 5:** commit `"core: 엑시옴 outbox와 사용 로그"`

### Task 10: 제안(Suggestion) + 결과 파싱

**Files:**
- Create: `core/src/main/kotlin/eve/core/axiom/Suggestions.kt`
- Test: `core/src/test/kotlin/eve/core/axiom/SuggestionsTest.kt`

**Interfaces:**
- Consumes: `MemoryTopic`(Task 3), `JsonElement`.
- Produces:
```kotlin
@Serializable sealed interface SuggestionBody {
  @Serializable @SerialName("routine") data class NewRoutine(val name: String, val triggers: List<String>, val packageName: String?) : SuggestionBody
  @Serializable @SerialName("memory_merge") data class MemoryMerge(val removeIds: List<String>, val text: String, val topic: MemoryTopic) : SuggestionBody
}
@Serializable data class Suggestion(val id: String, val title: String, val reason: String, val body: SuggestionBody, val createdAt: Long) { val key: String }  // key = body 종류 + title 공백제거 소문자
@Serializable data class SuggestionBook(val active: List<Suggestion> = emptyList(), val dismissed: Map<String, Long> = emptyMap())
object Suggestions { const val SNOOZE_MS = 30L * 24 * 3600 * 1000
  fun offer(book: SuggestionBook, s: Suggestion, now: Long): SuggestionBook
  fun dismiss(book: SuggestionBook, id: String, now: Long): SuggestionBook
  fun accept(book: SuggestionBook, id: String): Pair<SuggestionBook, Suggestion?>
  fun parseRoutineResult(result: JsonElement?, now: Long): List<Suggestion>
  fun parseMemoryTidyResult(result: JsonElement?, now: Long): List<Suggestion>
  fun encode(book: SuggestionBook): String; fun decode(json: String): SuggestionBook   // 깨지면 빈 book
}
```
서버 결과 형식:
- routine_suggest: `{"suggestions":[{"name":"출근 준비","triggers":["출근"],"packageName":"com.x","reason":"평일 7:10마다 실행"}]}` → title = `"'${name}' 루틴 만들까요?"`
- memory_tidy: `{"merges":[{"removeIds":["a","b"],"text":"...","topic":"people","reason":"겹침"}]}` → title = `"기억 정리: ${text}"`

- [ ] **Step 1: Write the failing test**
  - `offerSkipsDuplicateAndSnoozed`: 같은 key 활성 중이면 무시; dismiss 후 29일째 offer → 무시, 31일째 → 추가.
  - `acceptRemovesFromActive`.
  - `parseRoutineResultValid`: 위 예시 → 1개, body NewRoutine 값 일치.
  - `parseIgnoresMalformed`: `null`, `{"x":1}`, `{"suggestions":"no"}`, 항목에 name 없음, merges의 모르는 topic → 해당 항목만 제외, 예외 없음.
  - `decodeCorruptIsEmpty`.
- [ ] **Step 2:** FAIL. **Step 3:** 파싱은 `runCatching`으로 항목별 처리. **Step 4:** PASS.
- [ ] **Step 5:** commit `"core: 엑시옴 제안 모델"`

### Task 11: 앱 — 엑시옴 설정·저장소·동기화 작업

**Files:**
- Modify: `app/build.gradle.kts`(`implementation("androidx.work:work-runtime-ktx:2.10.0")`), `data/SecureSettings.kt`, `ui/SettingsHost.kt`, `ui/SettingsScreen.kt`, `ui/ChatController.kt`, `EveApp.kt`
- Create: `app/.../axiom/AxiomRepository.kt`, `app/.../axiom/AxiomSyncWorker.kt`

**Interfaces:**
- Consumes: Task 6–10 전부, `MemoryStore`(Task 5).
- Produces:
  - `SecureSettings`: `axiomUrl: String`, `axiomKey: String`(암호화), `axiomMode(f: AxiomFeature): AxiomMode`(기본 ASSIST), `setAxiomMode(f, m)`, `usageLogEnabled: Boolean`(기본 false), `val axiomConfigured get() = axiomUrl.isNotBlank() && axiomKey.isNotBlank()`.
  - `AxiomRepository(context, settings)`: `client: AxiomClient`(미설정이면 `NoopAxiomClient`, 아니면 `CircuitBreaker(HttpAxiomClient(...), System::currentTimeMillis)`; 설정 바뀌면 새로 만듦), `appendUsage(e: UsageEvent)`, `suggestions: StateFlow<SuggestionBook>`, `dismiss(id)`, `accept(id): Suggestion?`, `lastSyncAt: Long?`, `lastBackupAt: Long?`, `pendingJobs: Map<String, AxiomFeature>`. 파일: `axiom_outbox.json`, `axiom_usage.json`, `axiom_suggestions.json`, `axiom_state.json`(pendingJobs, lastSyncAt, lastBackupAt). 모두 깨지면 빈 값.
  - `AxiomSyncWorker : CoroutineWorker`, `fun scheduleAxiomSync(context)`: `PeriodicWorkRequest` 6시간, `NetworkType.UNMETERED` + `setRequiresCharging(true)`, 지수 백오프, `enqueueUniquePeriodicWork("axiom_sync", UPDATE, ...)`. 엑시옴 미설정이면 `cancelUniqueWork`.

`doWork()` 순서(어느 단계든 `AxiomUnavailable`이면 `Result.retry()`, 그 외 예외는 `Result.success()`로 끝내 무한 재시도 방지):
1. `health()` → 각 기능 `effectiveMode`.
2. ROUTINE_SUGGEST ≠ OFF이고 로그 있음 → 30일 이내 로그로 `AxiomJob("routine_suggest", payload={"events":[...]})`를 outbox에 넣음.
3. MEMORY_TIDY ≠ OFF → `AxiomJob("memory_tidy", payload={"items":[id,topic,text]})`(잠금 여부 무관, 백그라운드).
4. BACKUP ≠ OFF이고 `lastBackupAt`이 24시간 지남 → `backup(Memories.encode(book))`, 성공 시 기록.
5. outbox 항목 순서대로 `submit` → 성공한 것만 outbox에서 제거, job id를 pendingJobs에 기록.
6. pendingJobs마다 `result(id)`: null이면 유지, failed면 제거, done이면 해당 parse 함수 → `Suggestions.offer` 후 제거.
7. `lastSyncAt` 갱신.
- 사용 로그 연결: `ChatController`에서 executor를 `LoggingExecutor(executor, { settings.usageLogEnabled && settings.axiomConfigured }, axiom::appendUsage)`로 감쌈(`runDirect` 경로 포함).
- 설정 메뉴에 `MenuItem("엑시옴", "분석 서버 연결, 기능별 사용 단계, 사용 기록")` 추가(인덱스 7) → `AxiomSettings` 화면: 주소·키 입력/저장, "연결 테스트"(health 결과 또는 오류 문구), 상태 줄(`연결됨`/`끊김`/`잠시 차단됨(브레이커 OPEN)` + 마지막 동기화 시각), 기능 4개 각각 끄기/보조/주력 선택(서버가 지원 안 하면 비활성 + "서버 미지원"), 사용 기록 토글(설명: "어떤 기능을 언제 썼는지만 보내요. 대화 내용·연락처·문자는 안 보내요"), "서버에 있는 내 데이터 지우기"(확인 대화상자 → `deleteAll()`).
- [ ] **Step 1:** 구현 후 `./gradlew :core:test` PASS(회귀 없음).
- [ ] **Step 2:** 푸시 후 CI `android.yml` 빌드 PASS 확인(`gh api repos/koonyang/project-eve/actions/runs?branch=claude/gifted-lovelace-ybxiqx&per_page=1`).
- [ ] **Step 3: 수동 확인 목록**(기기): 엑시옴 미설정 상태에서 대화·루틴·계산·기억 모두 정상; 잘못된 주소 입력 후 연결 테스트 → 오류 문구, 앱 정상.
- [ ] **Step 4:** commit `"앱: 엑시옴 설정과 백그라운드 동기화"`

### Task 12: 앱 — 제안 카드

**Files:**
- Modify: `ui/ChatScreen.kt`, `ui/ChatController.kt`, `ui/RoutineScreen.kt`(미리 채운 새 루틴 열기), `data/MemoryStore.kt`

**Interfaces:**
- Consumes: `AxiomRepository.suggestions/accept/dismiss`(Task 11), `SuggestionBody`(Task 10), `MemoryStore.removeIds/add`(Task 5).
- Produces: `MemoryStore.applyMerge(m: SuggestionBody.MemoryMerge)` = `removeIds(m.removeIds)` 후 `add(m.text, m.topic, AXIOM)`.

- [ ] **Step 1:** 채팅 화면 상단에 활성 제안 첫 번째를 카드로: 제목, 이유(작은 글씨), [만들기|정리하기] / [무시].
  - NewRoutine 수락 → 루틴 탭으로 이동, 새 루틴 편집 화면을 name·triggers·packageName 미리 채워 열기(녹화는 사용자가). 패키지가 설치돼 있지 않으면 앱 선택 비워 둠.
  - MemoryMerge 수락 → `applyMerge`. 지울 id 중 이미 없는 것은 무시.
  - 무시 → `dismiss`.
  - 잠금 상태에서는 카드 숨김.
- [ ] **Step 2:** `./gradlew :core:test` PASS, CI 빌드 PASS.
- [ ] **Step 3:** commit `"앱: 엑시옴 제안 카드"`

---

## 범위 밖 / 후속
- DATA_QUERY 실시간 기능: 폰에 집계할 로컬 데이터 소스가 아직 없어 이번엔 `withAxiom` 폴백 경로(Task 6)와 설정 선택지만 둠. 데이터 소스(예: 지출 기록)가 생기면 `withAxiom(PRIMARY, 4000, remote = { client.query(...) }, local = { 로컬 집계 })`로 연결.
- 백업 복원(`GET /v1/backup/memory`)과 PRIMARY 단계의 "엑시옴이 기억 원본" 동기화: 엑시옴 안정화 후. `MemoryBook.version`과 `MemoryItem.updatedAt`이 병합 기준.
