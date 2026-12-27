# 빌레 — 주제별 기억 · 로컬 계산기 · 엑시옴 연동 설계

## 의도
빌레가 "점점 나를 알아 가는" 느낌을 주되, 무료 AI 모델 한도를 더 쓰지 않는다.
- 기억: 한 줄 목록 60개 → 주제별 문서 + 앱이 관련 기억만 골라 프롬프트에 넣기.
- 계산: AI가 암산하지 않게 폰 안 계산기로. 단순 계산은 AI 호출 0번.
- 엑시옴(사용자가 운영하는 서버): 무거운 연산·분석·백업을 맡는 **선택적** 보조 장치.
  지금은 불안정하므로 없어도 모든 기능이 돌아가야 하고, 안정화되면 의존도를 단계적으로 올릴 수 있게 한다.

## 목표
- 기억을 주제(사람/습관/취향/프로필/교정/기타)로 나눠 저장, 요청마다 관련된 것만 예산 안에서 주입.
- 기존 `remember`/`forget` 유지, `topic` 인자 추가. 기존 기억 자동 이전.
- `:core`에 수식 계산기. 계산 패턴은 AI 앞에서 가로채 즉시 답, 애매하면 `calculate` 도구.
- `AxiomClient` 인터페이스 + 실제/빈 구현. 기능마다 엑시옴 사용 단계(끄기/보조/주력)를 따로 설정.
- 엑시옴 작업은 대기열(outbox)로 백그라운드 전송, 결과는 폰에 캐시.

## 비목표
- 모델 파인튜닝, 벡터 임베딩 검색.
- 날짜 계산("100일 뒤 무슨 요일") — 다음 단계 후보.
- 엑시옴 서버 쪽 구현(이 레포 범위 밖). 서버 API는 아래 "계약"만 정의.

## 반목표 (돌아가도 이러면 실패)
- 엑시옴이 꺼져 있을 때 대화·루틴·기억·계산 중 하나라도 실패하거나 3초 넘게 멈춤.
- 기억 주입 때문에 AI 요청 횟수가 늘어남(토큰만 소폭 증가는 허용).
- 사용자 동의 없이 대화 원문이나 개인 정보를 서버로 전송.
- 엑시옴 결과가 승인 없이 기억·루틴을 바꿈(보조 단계 기준).
- 잠금 상태에서 기억 노출(기존 `canSeeMemories` 규칙 유지).

## 제약
- 기존 구조 유지: `:core` 순수 JVM 로직 + 테스트, `:app` 안드로이드.
- 무료 모델(Groq 등)은 분당 토큰 한도가 빡빡 → 기억 주입 예산 기본 1,500자.
- 엑시옴 API 키는 빌레 전용·최소 권한, `SecureSettings`와 같은 Keystore 암호화.

---

## 1. 주제별 기억

### 데이터 (:core)
```
enum MemoryTopic { PROFILE, PEOPLE, HABITS, PREFS, CORRECTIONS, MISC }
MemoryItem(id, topic, text, createdAt, updatedAt, source: USER | AXIOM, pinned: Boolean)
MemoryBook(items: List<MemoryItem>, version: Int)   // 직렬화 스키마 버전
```
- 저장: 앱 내부 `memory.json` (EveJson). 주제당 최대 40개, 항목 200자.
- 넘치면 `pinned` 아닌 것 중 `updatedAt`이 가장 오래된 것부터 버림.
- 스키마에 `version`을 둔다 → 나중에 엑시옴이 원본 저장소가 될 때 동기화 기준.

### 이전
- 첫 실행 시 기존 `eve_memory` 항목을 키워드 규칙으로 분류(엄마/아빠/친구/이름 → PEOPLE, 매일/아침/출근 → HABITS, 좋아/싫어 → PREFS, 나머지 MISC).
- 이전 후 기존 prefs는 지우지 않고 `migrated=true` 표시(되돌리기용, 한 버전 뒤 삭제).

### 골라 넣기 (:core `MemorySelector`) — AI 호출 없음
입력: 사용자 말 + 최근 대화 2턴, 전체 기억, 예산(자).
1. PROFILE·CORRECTIONS는 항상 포함(짧고 늘 관련).
2. 나머지는 점수: 사용자 말의 2글자 이상 토큰이 항목에 포함되면 +2, 최근 대화 토큰이면 +1, 같은 주제 단어("엄마" → PEOPLE)면 +1.
3. 점수 순으로 예산까지 채움. 동점은 최근 수정 순.
4. 프롬프트 끝에 한 줄 목차: `그 밖에 기억 있음: 사람 12, 습관 8, 취향 5` → 필요하면 `recall_memory(query)` 도구로 더 찾음(드문 경우만 왕복 +1).

### 도구 변경
- `remember(fact, topic?)` — topic 없으면 앱이 키워드 규칙으로 분류.
- `forget(fact)` — 그대로.
- `recall_memory(query)` 신규 — 주제/키워드로 최대 10개 반환.
- 시스템 프롬프트: 사용자가 정정하면("아니 그거 말고") CORRECTIONS로 remember.

### 화면
- 설정 → 기억: 주제별 목록, 삭제, 고정(pin), 직접 추가.

## 2. 로컬 계산기

### :core `Calc`
- 사칙연산, 괄호, %, 거듭제곱. `BigDecimal`(소수 10자리, 반올림).
- 한국어 숫자 단위 정규화: `3만 5천원` → 35000, `1.5억` → 150000000.
- 실패 시 null(예외 대신).

### 가로채기 (:core `CalcIntent`)
루틴 매칭처럼 AI 앞에서 검사. 걸리면 즉시 답하고 history에 user/assistant로 기록.
- 순수 수식: `123*45`, `3만/4`
- 나누기: `N원 M명(이서)? 나누(면|기)` → 1인당, 원 단위 올림 표시
- 할인/퍼센트: `N원 M% 할인`, `N의 M%`
- 애매하면(문장 속 숫자가 많고 패턴 불명) 가로채지 않음 → AI로.

### 도구
- `calculate(expr)` — AI가 계산이 필요할 때 호출. 결과 문자열 반환.
- 시스템 프롬프트: "숫자 계산은 암산하지 말고 calculate를 써."

## 3. 엑시옴 연동

### 원칙
- 사용자가 응답을 기다리는 경로에 엑시옴을 넣지 않는다(예외: 아래 "주력" 단계 기능, 타임아웃 필수).
- 엑시옴이 없어도 모든 기능에 로컬 대체가 있다.
- 의존도는 **기능별 단계**로 조절해, 나중에 코드 구조를 바꾸지 않고 올린다.

### 기능별 단계 (`AxiomMode`)
```
OFF      — 엑시옴 안 씀. 로컬만.
ASSIST   — 백그라운드로만 씀. 결과는 제안(사용자 승인 후 반영). 기본값.
PRIMARY  — 엑시옴 결과를 우선 사용. 실패/타임아웃 시 로컬로 즉시 폴백.
```
| 기능 | 로컬 대체 | ASSIST | PRIMARY(안정화 후) |
|---|---|---|---|
| 루틴 제안 | 없음(기존 루틴 정상) | 밤마다 로그 분석 → 후보 카드 | 후보 자동 등록(알림으로 확인) |
| 기억 정리 | 개수 상한 + 오래된 것 삭제 | 중복·충돌 탐지 → 정리 제안 | 엑시옴이 기억 원본, 폰은 캐시 |
| 데이터 질문 | 폰 데이터로 간단 집계 | — | 실시간 집계(타임아웃 4초) |
| 백업 | 폰에만 | 하루 1회 동기화 | 기기 간 실시간 동기화 |

- 단계는 설정 → 엑시옴 화면에서 기능별로 고름. 연결 끊김 시 전부 OFF처럼 동작.
- 데이터 질문의 PRIMARY는 대화 중 호출이므로 `withTimeout(4s)` → 실패 시 "분석 서버가 지금 안 돼서 대략만 말할게" + 로컬 결과.

### 구조 (:core 인터페이스, :app 구현)
```
interface AxiomClient {
  suspend fun health(): AxiomHealth                      // 버전, 지원 기능 목록
  suspend fun submit(job: AxiomJob): JobId
  suspend fun result(id: JobId): AxiomResult?            // 아직이면 null
  suspend fun query(q: AxiomQuery): AxiomAnswer          // PRIMARY 실시간용
}
NoopAxiomClient      — 항상 "지원 안 함". 키 없음/끔일 때.
HttpAxiomClient      — 실제 서버.
CircuitBreaker(AxiomClient) — 연속 3회 실패 시 10분 차단, 이후 1회 시험.
```
- 나머지 코드는 `AxiomClient`만 안다 → 엑시옴 유무·단계를 신경 쓰지 않음.
- `health()`가 돌려주는 지원 기능 목록으로 기능별 단계 선택지를 제한 → 서버에 기능이 추가되면 앱 업데이트 없이 켤 수 있는 여지(선택지는 앱이 아는 기능에 한함).

### 대기열 (outbox)
- `axiom_outbox.json`: 작업(로그 업로드, 백업, 분석 요청) 최대 500개 / 2MB, 넘치면 오래된 로그부터 삭제.
- WorkManager 주기 작업(6시간, 와이파이+충전 조건) → submit, 결과 폴링, 실패 시 지수 백오프.
- 결과는 `axiom_results.json`에 캐시. 앱은 캐시만 읽음.

### 사용 로그 (루틴 제안용)
- 기록: 시각, 실행한 도구 이름, 대상 앱 패키지, 루틴 이름. **대화 원문·연락처·문자 내용은 기록 안 함.**
- 로그 수집 자체를 설정에서 켜고 끔(기본 꺼짐, 엑시옴 켤 때 함께 안내).
- 폰에 최근 30일만 보관.

### 결과 반영
- ASSIST 결과는 `Suggestion(kind, payload, reason)`로 저장 → 채팅 화면 상단 카드 "이런 루틴 만들까요?" [만들기/무시].
- 무시한 제안은 같은 내용 30일간 다시 안 띄움.
- 엑시옴이 만든 기억은 `source=AXIOM`으로 표시 → 사용자가 구분·일괄 삭제 가능.

### 서버 계약 (엑시옴 = MCP 서버, Streamable HTTP)
초기 REST 안(`/v1/*`)은 폐기. 엑시옴 엔진은 MCP 서버라 `McpAxiomClient`가 한 엔드포인트(예: `https://…/mcp`)에 JSON-RPC를 POST한다. 응답은 JSON·SSE 둘 다 읽고, `Mcp-Session-Id`가 만료(404)되면 한 번 다시 연결.
```
health()   → initialize + notifications/initialized + tools/list   (version = serverInfo.version)
submit()   → tools/call submit_batch { tool_name: kind, arguments: payload }  → task_id
result()   → get_task_status → completed면 get_task_result 후 acknowledge_task / 못 찾음 = gone
query()    → tools/call <kind> (payload = 인자)
backup()   → upload_dataset eve_memory_backup.csv (memory_json 한 칸 CSV)
deleteAll()→ delete_dataset eve_memory_backup.csv (없으면 성공)
```
- 기능은 툴 목록으로 정한다: backup = upload_dataset+delete_dataset, data_query = 데이터 조회 툴 중 하나, routine_suggest·memory_tidy = 같은 이름의 툴 + submit_batch(엔진 `EveAssist.java`. 형식은 엔진의 `docs/MCP_TOOL_CATALOG.md`).
- 인증: `Authorization: Bearer <빌레 전용 키>`. 툴 오류(isError)·잘못된 인자는 AxiomRejected, 네트워크·5xx·형식 오류는 AxiomUnavailable.

### 설정 화면
- 엑시옴: 주소, 키, 연결 테스트, 상태(연결됨/끊김/차단 중), 마지막 동기화 시각.
- 기능별 단계, 사용 로그 수집 토글, "서버에 있는 내 데이터 지우기".

## 테스트 (:core)
- `MemorySelector`: 예산 준수, PROFILE/CORRECTIONS 항상 포함, 점수 순서, 빈 기억.
- 분류/이전: 키워드 규칙, 중복 제거, 상한 초과 시 삭제 순서.
- `Calc`/`CalcIntent`: 단위 정규화, 나누기 올림, 퍼센트, 애매한 문장 미가로채기, 0으로 나누기.
- `CircuitBreaker`: 연속 실패 차단, 시간 경과 후 시험, 성공 시 복구.
- 단계 폴백: PRIMARY + 타임아웃/예외 → 로컬 결과, Noop 클라이언트로 전 기능 동작.

## 구현 순서
1. 로컬 계산기(독립, 효과 즉시).
2. 주제별 기억 + 이전 + 골라 넣기.
3. AxiomClient 뼈대(Noop + 서킷 브레이커) + 설정 화면.
4. 사용 로그 + outbox + 루틴 제안(ASSIST).
5. 기억 백업·정리 제안. PRIMARY는 엑시옴 안정화 확인 후 기능별로 켬.

## 미정
- 엑시옴 실제 API 형식(위 계약은 제안안).
- 기억 주입 예산 기본값(1,500자) — 사용 모델 한도 보고 조정.
- 주제 분류 키워드 목록 세부.
