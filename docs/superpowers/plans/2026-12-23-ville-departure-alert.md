# 출발 알림 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 장소가 있는 일정에 대중교통 소요 시간을 구해 나갈 시각을 알리고, 말로 소요 시간 묻기·출발 알림 예약·취소를 지원한다.

**Architecture:** 판단은 전부 core `eve.core.travel`의 순수 함수와 `DepartureEngine`(포트 주입)에 둔다. app은 위치·정확한 알람·알림·저장만 연결하고, 알람이 울릴 때마다 `engine.tick()`을 부른 뒤 다음 시각에 알람을 다시 건다.

**Tech Stack:** Kotlin, OkHttp, kotlinx-serialization(core만), AlarmManager, WorkManager, LocationManager, Compose

**Spec:** `docs/superpowers/specs/2026-12-23-ville-departure-alert-design.md`

## Global Constraints
- 여유 기본 10분, 예고 알림은 나갈 시각 10분 전, 1차 계산은 시작 3시간 전(먼 곳은 더 일찍), 2차는 나갈 시각 20분 전, 근처 기준 700m, 장소 묶음 기준 1km.
- 기능 기본 꺼짐. 하루 한도 기본 10회(설정에서 변경).
- `@Serializable`은 core에만. app에 새 의존성 추가 금지. minSdk 29. 린트 에러·경고 0.
- 현재 위치는 저장·로그 금지. 장소·일정 제목도 로그·엑시옴 금지. 잠금화면에는 "빌레 출발 알림"만.
- 사용자 문구는 한국어. 커밋은 한국어 한 줄 요약(+ 세션의 attribution 줄).
- 푸시 전: `./gradlew :core:test :app:lintDebug :app:assembleDebug -q`

## Review Focus
1. 캘린더 장소가 "스타벅스 강남점, 서울특별시 강남구 …"처럼 이름+주소 → 이름만으로도 찾는다 (Task 1).
2. 알람이 늦게 울려 나갈 시각이 이미 지남 → "14:08에 나가면 돼"가 아니라 늦음 문구 (Task 3).
3. 알림 후 일정 시각·장소가 바뀜 → 옛 예약은 사라지고 새로 계산 (Task 3).
4. 이미 출발해 도착지 근처 → 알림 없음 (Task 3).
5. 한도 초과·네트워크 없음이 반복 → 같은 실패 알림은 한 번만, 재조회로 한도를 태우지 않음 (Task 3).

---

### Task 1: 좌표와 장소 찾기

**Files:** Create `core/src/main/kotlin/eve/core/travel/Places.kt`, `core/src/main/kotlin/eve/core/travel/NaverPlaces.kt` · Test `core/src/test/kotlin/eve/core/travel/PlacesTest.kt`, `NaverPlacesTest.kt`

**Interfaces — Produces:**
```kotlin
@Serializable data class GeoPoint(val lat: Double, val lng: Double)
fun distanceMeters(a: GeoPoint, b: GeoPoint): Double            // 하버사인
data class Place(val name: String, val address: String, val point: GeoPoint)
interface PlaceFinder { suspend fun find(query: String): List<Place> }
sealed interface PlacePick { data class Found(val place: Place); data class Ambiguous(val options: List<Place>); object None }  // 모두 PlacePick
fun pickPlace(query: String, places: List<Place>): PlacePick
fun placeQueries(text: String): List<String>                    // 전체, 첫 쉼표·괄호 앞. 중복 제거
fun isOnlinePlace(text: String): Boolean
suspend fun PlaceFinder.resolve(text: String): PlacePick        // placeQueries 순서로 찾다가 결과가 있는 첫 검색으로 pickPlace
enum class TravelError { KEY, QUOTA, NETWORK, NO_ROUTE, SERVER }
class TravelException(val error: TravelError, message: String) : Exception(message)
class NaverPlaces(http: OkHttpClient, id: String, secret: String, base: String = "https://openapi.naver.com/v1/search") : PlaceFinder
```

- [ ] **Step 1: 실패하는 테스트 작성**
  - `distance`: (37.4979,127.0276)–(37.5547,126.9707) 이 7,500~8,500m.
  - `pickExactName`: "강남역" + ["강남역"(A), "강남역 스타벅스"(5km 밖)] → Found(강남역). 이름 비교는 공백·대소문자 무시. 정확히 같은 이름이 2개고 1km 넘게 떨어지면 Ambiguous.
  - `pickCluster`: 이름은 다르지만 모두 서로 1km 안 → Found(첫 결과). `pickFar`: 1km 밖 섞임 → Ambiguous. 빈 목록 → None. 정확한 이름이 아니어도 결과가 하나뿐이면 Found.
  - `queries`: "스타벅스 강남점, 서울특별시 강남구" → ["스타벅스 강남점, 서울특별시 강남구","스타벅스 강남점"]; "강남역" → ["강남역"].
  - `resolveFallsBackToName`: 가짜 finder가 전체 문자열엔 빈 목록, 이름엔 1개 → Found. (Review Focus 1)
  - `online`: "https://meet.google.com/x", "Zoom", "줌", "온라인", "화상회의", "Microsoft Teams 모임" → true; "줌바댄스 학원", "강남역" → false.
  - `NaverPlacesTest`(MockWebServer): 헤더·`local.json?query=…&display=5`; `mapx="1270276210"`,`mapy="374979526"` → lng 127.027621, lat 37.4979526; `"127.02"`처럼 이미 도 단위도 허용; 한국 범위(위도 33–39, 경도 124–132) 밖 항목은 버림; `<b>` 제거; roadAddress 우선, 없으면 address; 401→KEY, 429→QUOTA, 연결 끊김→NETWORK, 500→SERVER.
- [ ] **Step 2:** `./gradlew :core:test --tests 'eve.core.travel.*'` → 컴파일 실패 확인
- [ ] **Step 3:** 구현. 좌표는 절댓값이 1000보다 크면 1e7로 나눈다. HTTP는 `eve.core.web`의 `await()`·`stripTags`·`WEB_UA`를 쓰고 `Dispatchers.IO`에서 돈다.
- [ ] **Step 4:** 같은 명령 → PASS
- [ ] **Step 5:** 커밋 `출발 알림: core 장소 찾기와 거리`

### Task 2: TMAP 경로 조회

**Files:** Create `core/src/main/kotlin/eve/core/travel/Transit.kt`, `TmapTransit.kt` · Test `core/src/test/kotlin/eve/core/travel/TmapTransitTest.kt`

**Interfaces — Consumes:** `GeoPoint`, `TravelException`. **Produces:**
```kotlin
@Serializable data class TransitRoute(val minutes: Int, val transfers: Int, val lines: List<String>)
interface TransitRouter { suspend fun route(from: GeoPoint, to: GeoPoint, departAt: Long? = null): TransitRoute }
class TmapTransit(http: OkHttpClient, key: String, base: String = "https://apis.openapi.sk.com", zone: ZoneId = ZoneId.systemDefault()) : TransitRouter
```

- [ ] **Step 1: 실패하는 테스트 작성** (MockWebServer)
  - 요청: `POST /transit/routes`, 헤더 `appKey`, JSON `startX`=경도 `startY`=위도 `endX` `endY`(문자열), `count`=1, `lang`=0, `format`="json". `departAt`이 있으면 `searchDttm`="yyyyMMddHHmm", 없으면 필드 없음.
  - 응답 `{"metaData":{"plan":{"itineraries":[{"totalTime":2510,"transferCount":1,"legs":[{"mode":"WALK"},{"mode":"SUBWAY","route":"수도권2호선"},{"mode":"BUS","route":"간선:146"}]}]}}}` → `TransitRoute(42, 1, ["수도권2호선","간선:146"])`(초→분 올림, WALK 제외). 모르는 필드는 무시.
  - `{"result":{"status":14,"message":"…"}}` 또는 빈 itineraries → NO_ROUTE. 401/403→KEY, 429→QUOTA, 5xx·깨진 JSON→SERVER, 연결 끊김→NETWORK.
  - 예외 메시지에 좌표와 키가 없다.
- [ ] **Step 2:** 실패 확인 → **Step 3:** 구현 → **Step 4:** `./gradlew :core:test --tests 'eve.core.travel.TmapTransitTest'` PASS
- [ ] **Step 5:** 커밋 `출발 알림: core TMAP 대중교통 조회`

> 응답 필드와 오류 형식은 공식 문서로 확인하지 못했다. 키가 생기면 실제 응답 하나로 이 테스트 데이터를 맞춘다.

### Task 3: 출발 판단 엔진

**Files:** Create `core/src/main/kotlin/eve/core/travel/DepartureBook.kt`(모델·순수 함수), `DepartureEngine.kt`, `DepartureText.kt` · Test `DepartureBookTest.kt`, `DepartureEngineTest.kt`, `DepartureTextTest.kt`

**Interfaces — Consumes:** Task 1·2, `CalEvent`, `CalEvent.ref`. **Produces:**
```kotlin
@Serializable enum class TripStage { PLANNED, FIRST_DONE, FINAL, WARNED, DONE }
@Serializable data class Trip(val key: String, val title: String?, val placeText: String, val arriveAt: Long,
    val voice: Boolean = false, val placeName: String? = null, val to: GeoPoint? = null,
    val leadMs: Long = 3 * 3600_000L, val route: TransitRoute? = null, val stale: Boolean = false,
    val stage: TripStage = TripStage.PLANNED, val retryAt: Long? = null)
@Serializable data class DepartureBook(val trips: List<Trip> = emptyList(), val quotaDay: String = "", val quotaUsed: Int = 0)

fun DepartureBook.used(day: String): Int
fun DepartureBook.spend(day: String): DepartureBook
fun DepartureBook.mergeCalendar(events: List<CalEvent>, now: Long): DepartureBook
fun DepartureBook.mute(key: String): DepartureBook                       // stage = DONE
fun leadFor(meters: Double): Long                                       // max(3시간, meters/40km/h + 1시간)
fun leaveAt(t: Trip, bufferMin: Int): Long?                             // route 없으면 null
fun nextAt(t: Trip, bufferMin: Int): Long?                              // 다음에 할 일이 있는 시각, 없으면 null

enum class NoticeKind { SOON, GO, LATE, FAILED, UNKNOWN_PLACE }
data class DepartureNotice(val key: String, val kind: NoticeKind, val title: String, val text: String, val to: GeoPoint?, val placeName: String?)

interface DeparturePorts {
    val zone: ZoneId; val bufferMin: Int; val dailyLimit: Int
    suspend fun events(from: Long, to: Long): List<CalEvent>?           // 권한 없음·오류 null
    suspend fun location(): GeoPoint?
    val places: PlaceFinder; val router: TransitRouter
    fun load(): DepartureBook; fun save(b: DepartureBook)
    fun notify(n: DepartureNotice)
}
class DepartureEngine(ports: DeparturePorts, now: () -> Long = System::currentTimeMillis) {
    suspend fun tick(): Long?                                           // 할 일을 모두 처리하고 다음에 깨울 시각
    suspend fun travelTime(to: String, arriveBy: Long?): String
    suspend fun reserve(to: String, arriveBy: Long): String
    suspend fun cancel(to: String): String
    suspend fun mute(key: String)
}
```

**규칙**
- 모든 공개 메서드는 하나의 `Mutex` 안에서 돈다.
- `tick`: 앞으로 24시간 일정을 읽어 `mergeCalendar` → 장소·`leadMs`가 없는 Trip은 장소를 찾고 위치로 `leadFor` 계산 → 시각이 된 Trip을 처리. `events()`가 null이면 기존 예약을 유지한다.
- `mergeCalendar`: 종일·장소 없음·온라인·이미 시작한 일정은 제외. `key`=`CalEvent.ref`. 같은 key라도 제목 외에 `placeText`가 바뀌면 새 Trip으로 교체. 캘린더에서 사라진 일정은 제거. `voice` Trip은 건드리지 않음. 모든 Trip은 `arriveAt` 이후 제거.
- 단계: PLANNED —(arriveAt−leadMs) 1차 조회→ FIRST_DONE —(leaveAt−20분) 2차 조회→ FINAL —(leaveAt−10분) SOON→ WARNED —(leaveAt) GO→ DONE. 1차 직후 이미 2차 시각이 지났으면 2차를 생략하고 바로 FINAL.
- FINAL에서 이미 leaveAt−10분이 지났으면 SOON을 건너뛴다. 알릴 때 now > leaveAt+2분이면 GO 대신 LATE.
- 조회 때마다 `spend`. `used >= dailyLimit`면 조회하지 않고 QUOTA로 본다. 1차 실패 → FAILED 알림 한 번 후 DONE. 단 NETWORK는 `retryAt`=10분 뒤로 1회만 재시도하고, 또 실패하면 FAILED. 2차 실패 → 1차 값 유지, `stale=true`, FINAL.
- 위치를 못 얻으면 조회 실패와 같게 다룬다("현재 위치를 못 잡았어"). 단, 조회 횟수는 쓰지 않는다.
- 장소가 애매하거나 없으면 UNKNOWN_PLACE 한 번 알리고 DONE. 장소 검색의 NETWORK 오류는 다음 tick에 다시.
- 조회·알림 직전 위치가 도착지 700m 이내면 알림 없이 DONE. 알림 직전 위치를 못 얻으면 그냥 알린다.
- `departAt`은 1차에 `arriveAt−1시간`(leadMs가 3시간보다 길면 `arriveAt−leadMs+1시간`), 2차에 1차 기준 leaveAt을 넘긴다.

**문구** (`HH:mm`, zone 적용. 시각은 분 단위로 내림)
- SOON: title "14:08에 나가면 돼", text "강남역 15:00 약속 · 42분 · 수도권2호선". GO: title "지금 나가면 돼".
- LATE: 늦는 분 `n = ceil((now + 소요 − arriveAt)/분)`; n>0 → "지금 나가도 n분 늦어", 아니면 "지금 바로 나가야 해".
- stale이면 text 끝에 " · 이전 계산 기준".
- FAILED: title "출발 시각을 못 구했어", text "강남역 15:00 약속 · {이유}". 이유: KEY "TMAP 키를 확인해 줘", QUOTA "오늘 길찾기 조회를 다 썼어", NETWORK "인터넷 연결이 안 됐어", NO_ROUTE "대중교통 경로가 없어", SERVER "길찾기 서버 오류".
- UNKNOWN_PLACE: title "'본사'가 어딘지 모르겠어", text "정확한 장소를 알려줘".
- `travelTime`: "강남역까지 대중교통 42분, 환승 1번(수도권2호선 → 간선:146)". `arriveBy`가 있으면 ". 15:00까지 가려면 14:08에 출발(여유 10분)". 남은 횟수 ≤2면 " · 오늘 조회 2번 남음". 애매하면 "장소가 여러 곳이야. 어디인지 물어볼 것: A(주소) / B(주소)"(최대 3개), 없으면 "장소를 못 찾았어: …". 700m 이내면 "이미 근처야(약 300m)".
- `reserve`: 성공 "15:00까지 강남역, 나갈 때 알려줄게". 지난 시각이면 "이미 지난 시각이야". 장소 확정 뒤에만 저장. key=`voice:<epochMs>:<장소 이름>`. 같은 key면 교체.
- `cancel`: 진행 중인 Trip 중 `placeName`·`placeText`·`title`에 낱말이 들어간 것. 1개 → DONE, "강남역 출발 알림을 껐어"; 여러 개 → 목록으로 되묻기; 0개 → "그런 출발 알림이 없어".

- [ ] **Step 1: 실패하는 테스트 작성** — 가짜 포트(고정 시계, 호출 횟수 기록)로:
  - `happyPath`: 15:00 일정, 42분, 여유 10분 → `tick()`이 12:00을 돌려줌; 12:00 조회 후 13:48; 13:48 조회 후 13:58; SOON 후 14:08; GO 후 null. 조회는 정확히 2번, 알림은 SOON·GO 순.
  - `farPlaceEarlier`: 325km → `leadFor` ≈ 9.1시간; 가까운 곳은 정확히 3시간.
  - `addedLate`: 시작 45분 전에 생긴 일정, 소요 42분 → 조회 1번, LATE "지금 바로 나가야 해". 시작 30분 전이면 "지금 나가도 12분 늦어".
  - `lateAlarm`: 14:08 알람이 14:20에 울림 → LATE, "지금 나가도 2분 늦어". (Review Focus 2)
  - `placeChanged` / `timeChanged` / `deleted`: 옛 Trip 알림 없음, 바뀐 것은 새로 조회. (3)
  - `alreadyNear`: SOON 시점에 300m → 알림 없음, DONE. (4)
  - `secondFails`: 2차 QUOTA → SOON 문구에 "이전 계산 기준".
  - `networkRetryOnce`: NETWORK 두 번 → 조회 2번, FAILED 1번, 이후 tick 5번에도 추가 조회·알림 없음. (5)
  - `quotaBlocks`: used=10 → 라우터 호출 0회. 날짜가 바뀌면 다시 가능.
  - `ambiguousAskedOnce`, `noLocation`, `permissionLostKeepsTrips`, `mutedStaysMuted`(mute 후 tick에 같은 일정이 있어도 알림 없음), `allDayAndOnlineSkipped`, `voiceTripSurvivesMerge`.
  - `bookRoundTrip`: 직렬화 왕복이 같다. 현재 위치를 담는 필드가 모델에 없다.
  - 문구 표의 각 문장을 `DepartureTextTest`에서 그대로 비교.
- [ ] **Step 2:** 실패 확인 → **Step 3:** 구현 → **Step 4:** `./gradlew :core:test --tests 'eve.core.travel.*'` PASS
- [ ] **Step 5:** 커밋 `출발 알림: core 계산 시점·알림 판단 엔진`

### Task 4: 도구와 잠금 규칙

**Files:** Modify `core/src/main/kotlin/eve/core/Tools.kt`, `axiom/UsageLog.kt`, `SystemPrompt.kt`; `app/.../exec/AndroidActionExecutor.kt` · Test `ToolsTest.kt`, `LockPolicyTest.kt`, `axiom/UsageLogTest.kt`

**Interfaces — Produces:**
```kotlin
data class TravelTime(val to: String, val arriveBy: String?) : Action       // travel_time(to, arrive_by?)
data class DepartureAlert(val to: String, val arriveBy: String) : Action    // departure_alert(to, arrive_by)
data class DepartureCancel(val to: String) : Action                         // departure_cancel(to)
```

- [ ] **Step 1: 실패하는 테스트 작성**
  - 세 도구 파싱. `arrive_by`는 `YYYY-MM-DDTHH:mm`만 허용(날짜만 주면 실패), `departure_alert`에서 없으면 실패.
  - 잠금: 세 동작 모두 목소리 인증 실패 → REQUIRE_UNLOCK, 목소리+말투 → CONFIRM, 잠금 아님 → ALLOW(`OpenApp`과 같음).
  - `usageEventFor`는 세 동작 모두 null.
- [ ] **Step 2:** 실패 확인
- [ ] **Step 3:** 구현. `decide`는 기본 가지로 떨어지므로 고치지 않는다. 시스템 프롬프트 도구 규칙에 한 줄: "대중교통으로 얼마나 걸리는지, 언제 나가야 하는지는 travel_time을 쓰고, 나갈 때 알려 달라고 하면 departure_alert를 써. 장소가 여러 곳이라는 결과가 오면 짐작하지 말고 물어봐." 실행기의 `when`은 컴파일되도록 세 동작을 임시로 "아직 준비 중"으로 두고 Task 5에서 연결한다. `describeForConfirm`에 "길찾기"/"출발 알림"/"출발 알림 끄기" 제목과 장소를 넣는다.
- [ ] **Step 4:** `./gradlew :core:test :app:assembleDebug -q` 성공
- [ ] **Step 5:** 커밋 `출발 알림: 말로 묻기·예약·취소 도구`

### Task 5: 안드로이드 연결과 설정 화면

**Files:** Create `app/src/main/java/dev/eve/assistant/travel/DepartureAlerts.kt`(포트 구현·알람·수신기·WorkManager), `DepartureNotices.kt`, `DepartureStore.kt`, `app/.../ui/DepartureSettingsScreen.kt` · Modify `EveApp.kt`, `data/SecureSettings.kt`, `exec/AndroidActionExecutor.kt`, `ui/SettingsHost.kt`, `AndroidManifest.xml`, `README.md`

**Interfaces — Consumes:** `DepartureEngine`, `DeparturePorts`, `NaverPlaces`, `TmapTransit`. **Produces:** `EveApp.departures: DepartureAlerts` — `suspend fun run(a: Action): String`, `fun wake()`(tick 후 알람 재설정), `fun setEnabled(on: Boolean)`; 설정값 `departureEnabled`(기본 false), `departureBufferMin`(10), `tmapKey`(암호화), `tmapDailyLimit`(10).

- [ ] **Step 1:** 설정값과 `DepartureStore`(`CalendarJournalStore`와 같은 암호화·임시 파일 교체 방식, `departures.enc`).
- [ ] **Step 2:** 포트 구현. 위치는 `ACCESS_FINE`/`COARSE` 확인 후 5분 안의 마지막 위치, 없으면 새로 받기(10초 제한; API 30+ `getCurrentLocation`, 29는 `requestSingleUpdate`). 결과는 메모리에만. 네이버 키가 없으면 "설정 > 웹 검색에서 네이버 키를 넣어 줘", TMAP 키가 없으면 "설정 > 출발 알림에서 TMAP 키를 넣어 줘"를 `run`이 바로 돌려준다. `departure_alert`는 기능이 꺼져 있으면 "설정 > 출발 알림을 먼저 켜 줘".
- [ ] **Step 3:** 깨우기. 매니페스트에 `USE_EXACT_ALARM`, `SCHEDULE_EXACT_ALARM`(maxSdkVersion 32), `RECEIVE_BOOT_COMPLETED`. `DepartureReceiver`(exported=false)가 자체 알람과 [이번엔 끄기]를, `DepartureBootReceiver`가 `BOOT_COMPLETED`·`MY_PACKAGE_REPLACED`·`TIME_SET`·`TIMEZONE_CHANGED`를 받는다. `goAsync` + 25초 제한 + `finally { finish() }`. 알람은 `canScheduleExactAlarms()`면 `setExactAndAllowWhileIdle`, 아니면 `setAndAllowWhileIdle`. 시간 제한에 걸리거나 예외가 나면 10분 뒤로 다시 건다. 캘린더 변경은 `CallWatch`와 같은 content-uri 트리거(`CalendarContract.CONTENT_URI`), 누락 대비 6시간 주기 작업.
- [ ] **Step 4:** 알림. 채널 "출발 알림" IMPORTANCE_HIGH, `VISIBILITY_PRIVATE`, 공개판은 제목 "빌레 출발 알림"만. 같은 key는 같은 알림을 갱신. SOON·GO·LATE에 [길찾기](`nmap://route/public?dlat=&dlng=&dname=&appname=dev.eve.assistant`, 처리할 앱이 없으면 `https://map.naver.com/p/search/<이름>`)와 [이번엔 끄기].
- [ ] **Step 5:** 설정 화면(`MENU` 끝에 "출발 알림" / "대중교통으로 나갈 시각 알려주기", 인덱스 12). 안내문 "현재 위치와 목적지는 TMAP으로, 일정의 장소 이름은 네이버로 보내요. 위치는 저장하지 않아요."; TMAP 키, 하루 한도, 여유 시간(0–60분), 켜기 스위치. 켤 때 캘린더·위치·알림 권한을 요청하고, 백그라운드 위치가 없으면 '항상 허용' 안내와 설정 열기 버튼을 보인다. 키가 하나라도 없으면 켜지 않고 이유를 보인다. 끄면 알람·작업·알림·저장 파일을 모두 지운다.
- [ ] **Step 6:** 실행기의 임시 문구를 `departures.run(action)`으로 바꾸고, `EveApp.onCreate`에서 켜져 있으면 `wake()`.
- [ ] **Step 7:** README에 설정 순서와 실기기 체크리스트 추가: 소요 시간 묻기 / 1시간 뒤 약속 추가 후 예고·정각 알림 / 폰 잠금 상태에서 알림과 내용 숨김 / [이번엔 끄기] / 일정 시각 변경 후 재계산 / 재부팅 후 알림 / 비행기 모드 문구.
- [ ] **Step 8:** `./gradlew :core:test :app:lintDebug :app:assembleDebug -q` 성공, `app/build/reports/lint-results-debug.xml`에 에러·경고 0
- [ ] **Step 9:** 커밋 `출발 알림: 위치·알람·알림 연결과 설정 화면`, 푸시
