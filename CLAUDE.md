# EVE (빌레)

OpenAI 호환 클라우드 AI를 안드로이드 기본 비서로 쓰는 개인용 앱. 사용자 문서는 README.md.

## 구조
- `core/` — 순수 Kotlin/JVM(안드로이드 의존 없음). 판단 로직·AI 호출·도구·직렬화 모델. 테스트도 되도록 여기 (`core/src/test`, JUnit5 + kotlin.test, MockWebServer).
- `app/` — 안드로이드(Compose) 셸: 서비스·UI·실행기. 패키지 `dev.eve.assistant`. 안드로이드에 붙는 흐름(대화·읽기·이름 호출·화면)은 `app/src/test`에 Robolectric + JUnit4로 테스트한다. 앱은 `TestApp`, 기다릴 땐 `waitUntil`.
- `app/wake/`: `WakeService`(언제 들을지) → `WakeListener`(호출어) → `WakeConversation`(목소리 대화). 폰 상황은 `WakeSignals`, 알림은 `WakeNotices`, 마이크 나눠 쓰기는 `MicShare`.
- `app/widget/`: 홈 위젯. `VilleWidget`(1x1 위성) → `VilleBarActivity`(위젯 자리에 겹치는 투명 창) → `VilleBar`(그리기). `BarPanel`은 4x2 안의 내용. 모양 계산은 `core/widget/StretchBar`, 도구 결과 → 카드는 `core/card/BarCards`(보여 줄 만한 결과를 내는 도구를 만들면 여기에도. 게이지·날씨 그림이 붙는 줄은 `BriefRows`가 글에서 뽑고 `RowMark`가 그리므로, 브리핑·게임 글 모양을 바꾸면 같이 고친다).
- 루틴 정한 시각: `core/routine/RoutineTime`(물을 때인지·글) + `app/routine/RoutineTimer`(잠금을 풀 때 카드). 묻지 않고 실행하지 않는다.
- 아침 브리핑: `core/brief/`(글·때·날씨) + `app/brief/MorningBrief`(재료 모으기·띄우기). 항목을 늘리면 `BriefPart`에 넣는다.
- 내릴 역 깨우기: `core/ride/`의 `RideTracker`(언제 깨울지) + `StationCounter`(흔들림으로 역 세기) + `app/ride/RideService`. 역 세기는 깨우는 때를 앞당기는 데만 쓴다. 늦게 깨우는 쪽으로 바꾸지 않는다. 가는 동안의 위치는 저장·전송하지 않는다.
- 잠들면 끄기: `core/doze/Doze`(언제 줄이고 끌지) + `app/doze/DozeWatch`. 터치는 했는지만 알고 위치는 받지 않는다.
- 도구(나침반·수평기·계수기·자): `core/gauge/`(계산·답) + `app/gauge/GaugeActivity`(화면)·`Sensors` + `app/exec/GaugeHandler`. 센서는 화면이 보이거나 물었을 때만 켠다.
- 원신: `core/game/`(`HoyoLab` 조회, `Genshin` 셈·알림·글) + `app/game/Genshin`(저장·예약·카드). HoYoLAB 쿠키는 다른 주소·AI·백업·기록으로 보내지 않고, 조회만 한다. 못 읽은 값을 0이나 "안 함"으로 치지 않는다.
- 실버 팰리스: `core/game/Silver`(셈·숫자 고르기·한 판) + `app/game/Silver`(`SilverWatch`가 게임이 앞일 때만 찍고 ML Kit으로 읽음). 찍은 사진은 저장·전송하지 않는다.
- 메뉴 추천: `core/food/`(받기·고르기·글) + `app/food/Food`. 할인·순위 계산은 마르테스트로 저장소(`scripts/build_ville.js` → `data/ville.json`)에서 하고 여기서는 고르기만 한다. 파일 모양을 바꾸면 `version`을 올리고 양쪽을 같이 고친다.
- 비교 레포트: `core/compare/`의 `CompareResearch`(검색 → 읽기 → 뽑기) → `FactCheck`(원문에 없는 값 버리기) → `CompareWriter`(결론·문단). `app/compare/CompareReports`가 뒤에서 돌리고 알린다. AI가 준 값은 `FactCheck`를 거치지 않고 레포트에 넣지 않는다.
- AI 도구 추가: ① `core/Action.kt`에 동작 한 줄 ② `core/tools/XxxTools.kt`에 정의(설명·인자·잠금 규칙·확인 문구·사용 기록) ③ `app/exec/XxxHandler.kt`에 실행. 새 묶음·단독 정의만 `ToolCatalog.tools`에도 넣는다. 빠뜨리면 `ToolCatalogTest`나 컴파일이 잡는다.
- 배터리 절전: `core/power/Nap`(언제 묻고 자고 깰지) + `app/power/BatteryNap`. 스스로 마이크를 켜거나 화면·알림을 읽는 기능을 만들면 `nap.asleep`일 때 쉬게 한다.
- AI 없이 하는 명령: `QuickCommand`. 문장 전체가 맞을 때만 잡고, 모양을 늘리면 `QuickReply`가 답을 만들 수 있는지 `QuickCommandTest`로 확인한다.
- 답을 앱이 만드는 곳: `QuickReply`(알람·타이머·기기·앱 열기 하나만 시키면 AI를 다시 안 부르고 답함. 실행 결과 글은 `QuickReply.Result`에서만 만든다), `ClaimCheck`(도구 없이 "했어요"라고 하면 한 번 다시 시킴). 애매하면 AI에 넘기는 쪽으로 둔다. 찾기만 하는 도구를 새로 만들면 `ClaimCheck.LOOKUPS`에도 넣는다.
- 이름으로 찾는 도구가 못 찾으면 "없음"만 돌려주지 말고 `Near`로 가진 것을 보여 줘 AI가 뜻으로 고르게 한다. 지우거나 고치는 도구면 `Near.askFirst`를 쓰고 `GuessGuard.target`에도 넣는다. 줄임말을 규칙이나 프롬프트 예문으로 하나씩 늘리지 않는다.
- 알림과 앱 밖에서 뜨는 말은 모두 `app/card/`를 거친다: 알림은 `VilleNotices.builder`+`post`(종류는 `VilleChannel`에 추가), 결과 한 줄은 `VilleCards.result`(토스트 대신). 손짓을 보내거나 화면을 찍는 코드는 `VilleCards.held`로 감싼다.
- 앱에서 AI를 부를 때는 `SecureSettings.chatClient()`·`lightClient()`만 쓴다. 평소 모델 → 예비 모델 → 예비 서비스(다른 회사) 순서를 여기서 맞춘다.
- AI 평가: 프롬프트·도구 설명·모델을 바꾸면 `./gradlew -q :core:eval`로 전후 점수 비교(`docs/eval.md`, API 키 필요). 도구를 새로 만들면 `EvalCases.kt`에 문제도 추가(안 하면 테스트 실패).
- `docs/superpowers/{specs,plans}` — 기능별 설계·계획. 해당 기능을 손댈 때만 그 파일을 읽는다(전부 읽지 말 것).

## 규칙 (과거 실수에서 나옴)
- 새 로직은 가능하면 `core`에 순수 함수로 두고 테스트를 붙인다. `app`은 안드로이드 API 연결만.
- `@Serializable` 모델은 `core`에만. `app`에는 kotlinx-serialization 플러그인이 없다.
- `build.gradle.kts`: configuration cache가 켜져 있다. 작업(Task) 안에서 스크립트 함수·`uri()`·`project` 참조 금지. 스크립트에서 `java.xxx` 패키지는 `java` 확장과 겹치니 import로 쓴다.
- sherpa-onnx AAR은 `:app:downloadSherpa`가 SHA-256 검증 후 `app/libs/`에 받는다. 버전 올리면 체크섬도 같이 바꾼다.
- 서명 키·`app/signing.properties`·`local.properties`는 커밋 금지.
- 앱 자동 업데이트(`GitHubUpdater`)는 GitHub Releases의 최신 빌드(태그 `build-실행번호`)를 받는다. CI의 `release` 작업이 `main`에서만 올린다. 기본 브랜치 이름이나 태그 모양을 바꾸면 둘 다 바꾼다.
- 폰에 까는 건 release 빌드(R8, 이름은 안 바꿈). JNI·리플렉션으로 이름을 찾는 라이브러리를 새로 넣으면 `app/proguard-rules.pro`에 keep을 넣고 `tools/check-release-apk.py`에도 추가한다. CI 아티팩트 이름 `eve-debug-apk`는 Releases로 바꾸기 전 버전의 업데이터가 찾으므로 바꾸지 않는다.
- 린트 예외는 `app/lint.xml`에 이유와 함께. 에러·경고 0 유지.

## 검증 (푸시 전 필수)
GitHub Actions는 분량 제한으로 막힐 수 있다 → 로컬 검증이 기준이다.
```
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleRelease -q && python3 tools/check-release-apk.py
```
- 앱 모듈은 `local.properties`(sdk.dir) 또는 `ANDROID_HOME`이 있을 때만 포함된다. 클라우드 환경 `project-eve`의 설정 스크립트가 `/opt/android-sdk` 설치와 `local.properties` 생성을 해 준다.
- 클라우드에서 Maven Central이 멀쩡한 파일을 404·429로 답해 "Could not find …"가 나면, 저장소 설정은 두고 구글 공식 미러(`https://maven-central.storage-download.googleapis.com/maven2`)를 앞에 넣는 임시 init 스크립트를 `./gradlew -I`로 붙인다. Robolectric 이미지는 `~/.m2`에 직접 받아 SHA-512를 확인한다.
- 특정 테스트만: `./gradlew :core:test --tests 'eve.core.XxxTest'`, 앱은 `:app:testDebugUnitTest --tests '*XxxTest'`
- 린트 결과: `app/build/reports/lint-results-debug.xml` (에러·경고 0 유지)
- CI 결과: `gh api "repos/koonyang/project-eve/actions/runs?per_page=5" --jq '.workflow_runs[]|"\(.conclusion) \(.head_commit.message|split("\n")[0])"'`

## 커밋
한국어 한 줄 요약. 접두어는 필요할 때만(`fix:`, `ci:`, `build:`, `docs:`, `진단:`), 기능은 `영역: 무엇을` 형태(예: `통화 후 할 일: …`).
