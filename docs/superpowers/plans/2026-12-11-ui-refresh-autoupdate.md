# UI 개편 + 자동업데이트 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 클로드 앱 스타일 UI(지정 색)로 바꾸고, 앱이 GitHub Actions의 새 빌드를 받아 설치 화면까지 띄운다.

**Architecture:** 업데이트 확인·다운로드·압축 해제는 :core `eve.core.update`(OkHttp, MockWebServer 테스트). :app은 테마/아이콘/화면 구조(상단바+서랍+설정 탭), 업데이트 탭·배너·PackageInstaller 설치.

**Tech Stack:** Kotlin, Compose Material3, OkHttp 4.12, java.util.zip, PackageInstaller.

**Spec:** `docs/superpowers/specs/2026-12-11-ui-refresh-autoupdate-design.md`

## Global Constraints
- 색: 배경 `#FAF9F9`, 선/보조 `#D9D8D8`, 내 말풍선 `#EFEEEE`, 포인트 `#A1D1FC`, 글자 `#1F1F1F`, 보조 글자 `#6B6B6B`. 라이트 전용(다크 모드 X, 동적 색 X).
- 아이콘 라이브러리 추가 금지 — `ImageVector`로 직접 그림.
- GitHub: 저장소 `Koonyang/Project-EVE`, 워크플로 파일 `android.yml`, 브랜치 `claude/gifted-lovelace-ybxiqx`, 아티팩트 이름 `eve-debug-apk`. 버전 비교는 `run_number` vs `BuildConfig.VERSION_CODE`.
- 토큰은 암호화 저장, 로그·화면 출력 금지. 확인은 앱 열 때 하루 1번 + 수동 버튼, 백그라운드 확인 없음.
- :app은 로컬 빌드 불가 → CI로 확인.

## Review Focus
1. 토큰 만료/권한 없음(401/403) → "토큰을 확인해 주세요" 류 안내, 크래시 없음. (Task 1 테스트)
2. 아티팩트 만료(expired=true) 또는 없음 → 업데이트 없음 취급이 아니라 "빌드 파일이 만료됨" 안내. (Task 1 테스트)
3. zip 안에 APK가 없음 → 오류 안내. (Task 1 테스트)
4. 성공 빌드가 현재와 같거나 낮은 번호 → 배너 안 뜸. (Task 1 테스트)
5. "출처를 알 수 없는 앱" 미허용 → 설정 화면으로 이동 안내. (Task 4, `canRequestPackageInstalls()` 분기)

---

### Task 1: 업데이트 확인·다운로드 (:core)

**Files:** Create `core/src/main/kotlin/eve/core/update/GitHubUpdater.kt`; Test `core/src/test/kotlin/eve/core/update/GitHubUpdaterTest.kt`

**Interfaces — Produces:**
- `data class UpdateCandidate(val runNumber: Int, val artifactUrl: String)`
- `sealed interface UpdateCheck { data class Available(val c: UpdateCandidate); data object UpToDate; data class Error(val message: String) }`
- `class GitHubUpdater(token: String, apiBase: String = "https://api.github.com", repo: String = "Koonyang/Project-EVE", branch: String = "claude/gifted-lovelace-ybxiqx", workflow: String = "android.yml", artifactName: String = "eve-debug-apk", http: OkHttpClient = default)`
  - `suspend fun check(currentVersion: Int): UpdateCheck` — `GET {apiBase}/repos/{repo}/actions/workflows/{workflow}/runs?branch={branch}&status=success&per_page=1` → 첫 run의 `run_number <= current`면 UpToDate, 아니면 `GET {apiBase}/repos/{repo}/actions/runs/{id}/artifacts` → 이름 일치·`expired=false`인 것의 `archive_download_url`로 Available. 헤더 `Authorization: Bearer {token}`, `Accept: application/vnd.github+json`. 토큰 빈 문자열 → Error("GitHub 토큰을 먼저 입력해 주세요").
  - 오류 문구: 401/403 → `"GitHub 토큰이 만료됐거나 권한이 없어요. Actions 읽기 권한 토큰인지 확인해 주세요"`; 아티팩트 만료/없음 → `"새 빌드 파일이 만료됐거나 없어요. PC로 업데이트해 주세요"`; 네트워크 예외 → `"업데이트 서버에 연결하지 못했어요"`; 기타 HTTP → `"업데이트 확인 실패 (코드)"`.
  - `suspend fun downloadApk(c: UpdateCandidate, dest: File): String?` — null이면 성공. zip 응답을 스트림으로 읽어 첫 `.apk` 엔트리를 dest에 씀. 없으면 `"빌드 파일 안에 APK가 없어요"`. 401/403·네트워크는 위 문구.

- [ ] Step 1: 테스트(MockWebServer, `apiBase = server.url("/").toString().trimEnd('/')`):
  - `availableWhenNewer`: runs `{"workflow_runs":[{"id":9,"run_number":60}]}`, artifacts `{"artifacts":[{"name":"eve-debug-apk","expired":false,"archive_download_url":"URL"}]}`, current 55 → Available(60, "URL"); 첫 요청 path에 `status=success`, 헤더 `Authorization == "Bearer t"`
  - `upToDateWhenSameOrOlder`: run_number 55, current 55 → UpToDate (요청 1번만)
  - `blankTokenError`
  - `unauthorizedMessage`: 401 → Error 문구 일치
  - `expiredArtifactMessage`: expired=true → Error 만료 문구
  - `downloadExtractsApk`: zip(엔트리 `app-debug.apk` 바이트 "APK") → dest 내용 "APK", 반환 null
  - `downloadNoApk`: zip(엔트리 `readme.txt`) → "빌드 파일 안에 APK가 없어요"
- [ ] Step 2: `./gradlew -q :core:test --tests 'eve.core.update.*'` → 실패
- [ ] Step 3: 구현(IO는 `Dispatchers.IO`)
- [ ] Step 4: `./gradlew -q :core:test` → PASS
- [ ] Step 5: 커밋 `feat(core): GitHub Actions 빌드 업데이트 확인·다운로드`

### Task 2: 테마·아이콘·채팅 화면·확인 카드 (:app)

**Files:** Modify `ui/Theme.kt`, `ui/ChatScreen.kt`, `ui/ConfirmCard.kt`; Create `ui/EveIcons.kt`

**Interfaces — Produces:**
- `object EveColors { val Bg; val Line; val UserBubble; val Accent; val Text; val SubText; val Error = Color(0xFFC0392B) }` (값은 Global Constraints)
- `EveTheme`: 위 색으로 고정 `lightColorScheme(primary=Accent, onPrimary=Text, background=Bg, surface=Bg, surfaceVariant=Line, outline=Line, onSurface=Text, onSurfaceVariant=SubText, error=Error)`.
- `object EveIcons { val Menu; val Settings; val Mic; val Stop; val ArrowUp; val Back; val Plus }` — 24dp `ImageVector` (선 굵기 1.8~2, 둥근 끝).
- `ChatScreen(controller, modifier, listening, onMic)` 시그니처 유지:
  - 메시지: 사용자 = 오른쪽, `UserBubble` 배경 20dp 라운드, 최대폭 300dp; 빌레 = 말풍선 없이 왼쪽 본문(16sp, 줄간 1.4); 오류 = `Error` 색 글자 + 앞에 "⚠ ".
  - 빈 화면: 가운데 "무엇을 도와줄까요?" + 보조 글자 예시 한 줄.
  - 바쁨: 빌레 자리에 점 3개 깜빡임(또는 `SubText` "생각 중…").
  - 입력창: 흰색 카드(24dp 라운드, 1dp `Line` 테두리, 그림자 없음), 안에 투명 TextField(placeholder `"빌레에게 말하기…"`/듣는 중 `"듣는 중…"`), 오른쪽 아래에 마이크 아이콘 버튼(듣는 중이면 Stop, Accent 원 배경) + 원형 40dp 보내기 버튼(Accent 배경, ArrowUp; 비활성 시 `Line` 배경).
- `ConfirmCard`: 흰 카드 + 1dp `Line` 테두리, 제목 굵게, "취소" TextButton(SubText) + "실행" Button(Accent).

- [ ] Step 1: 구현
- [ ] Step 2: 커밋 `feat(app): 새 테마·아이콘·채팅 화면`

### Task 3: 화면 구조 — 상단바·서랍·설정 탭 (:app)

**Files:** Modify `MainActivity.kt`, `ui/RoutineScreen.kt`, `wake/HandsFreeActivity.kt`, `assist/EveSession.kt`; Create `ui/SettingsHost.kt`

**Interfaces — Produces:**
- MainActivity: `ModalNavigationDrawer` + 화면 상태 `enum class Screen { Chat, Settings, Routine }` (rememberSaveable). 미설정이면 시작은 Settings(시작하기 탭).
  - 상단바(Chat): 왼쪽 ☰(서랍 열기), 가운데 assistantName, 오른쪽 ⚙(Settings). 배경 Bg, 구분선 없음.
  - 서랍(`ModalDrawerSheet`, 배경 Bg): "＋ 새 대화"(controller.reset, 닫기), 구분 제목 "루틴", 루틴 이름 목록(누르면 편집 = `RoutineDraft.draft = r` + Screen.Routine), "＋ 새 루틴", 접근성 꺼짐이면 작은 경고 줄.
  - Screen.Routine: 상단 ← + "루틴", 본문 `RoutineScreen`(편집기만 보이도록 — 목록은 서랍이 대신). 편집 저장/나가기 시 Chat으로.
- `SettingsHost(app, initialTab: Int, onBack: () -> Unit)`: 상단 ← + "설정", 세그먼트 탭(`SingleChoiceSegmentedButtonRow`) `설정 | 시작하기 | 목소리 | 업데이트`, 탭별 기존 `SettingsScreen`/`OnboardingScreen`/`EnrollScreen`/Task 4 `UpdateScreen`. 설정 저장 시 onBack.
- `RoutineScreen`: 공개 함수 `RoutineEditorScreen(repo, onDone: () -> Unit)` 추가, 기존 목록용 `RoutineScreen` 제거. `RoutineDraft`는 `internal object`로 바꿔 MainActivity에서 접근. 테스트(▶) 버튼은 편집기 상단으로 이동.
- HandsFreeActivity / EveSession: `EveTheme` 새 색 적용, 제목 줄 스타일(이름 + 닫기 아이콘), 나머지 구조 유지.

- [ ] Step 1: 구현
- [ ] Step 2: 커밋 `feat(app): 상단바·서랍·설정 탭 구조`

### Task 4: 업데이트 탭·배너·설치 (:app)

**Files:** Create `update/AppUpdater.kt`, `update/InstallReceiver.kt`, `ui/UpdateScreen.kt`; Modify `data/SecureSettings.kt`, `MainActivity.kt`, `AndroidManifest.xml`, `app/build.gradle.kts`, `README.md`

**Interfaces:**
- Consumes: `GitHubUpdater, UpdateCheck, UpdateCandidate` (Task 1)
- Produces:
  - SecureSettings: `var githubToken: String` (암호화, apiKey와 같은 방식), `var lastUpdateCheck: Long`.
  - `buildFeatures { buildConfig = true }`.
  - `class AppUpdater(ctx: Context, settings: SecureSettings) { val state: StateFlow<UpdateUi>; suspend fun check(manual: Boolean); suspend fun install() }`
    - `sealed interface UpdateUi { Idle; Checking; UpToDate; Available(runNumber); Downloading; Error(msg) }`
    - `check(manual=false)`는 `now - lastUpdateCheck < 24h`면 건너뜀; 수행 시 lastUpdateCheck 갱신.
    - `install()`: `packageManager.canRequestPackageInstalls()`가 false면 Error("'출처를 알 수 없는 앱 설치'를 허용해 주세요") + `Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES`(package URI) 열기. 아니면 `cacheDir/update.apk`로 다운로드 → `PackageInstaller` 세션(MODE_FULL_INSTALL) write/commit, 상태 PendingIntent → `InstallReceiver`.
  - `InstallReceiver`(exported=false): `STATUS_PENDING_USER_ACTION`이면 `EXTRA_INTENT`를 NEW_TASK로 시작; 실패 상태면 토스트 `"설치가 막혔어요. 삼성 자동 차단이 켜져 있으면 끄거나 PC로 업데이트해 주세요"`.
  - Manifest: `REQUEST_INSTALL_PACKAGES`, receiver 등록.
  - `EveApp.updater by lazy`.
  - MainActivity.onResume: 토큰 있으면 `check(manual=false)`. Chat 화면 상단바 아래 배너: Available이면 Accent 연한 배경 줄 "새 버전 있어요 · 설치"(누르면 install), Downloading이면 "받는 중…".
  - `UpdateScreen(app)`: 현재 버전 `0.2.N (N)`, 토큰 입력(Password 표시, 저장 버튼), 토큰 만드는 법 3줄 안내(Fine-grained → Only Project-EVE → Actions: Read-only), "지금 확인" 버튼, 상태 텍스트, Available이면 "설치" 버튼.
  - README: 자동업데이트 설정 절차(토큰, 출처를 알 수 없는 앱, 자동 차단).

- [ ] Step 1: 구현
- [ ] Step 2: 푸시 → CI 성공 + 아티팩트 확인
- [ ] Step 3: 커밋 `feat(app): 앱 내 자동업데이트`
