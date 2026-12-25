# AI 평가

모델이나 프롬프트를 바꾸기 전후에 점수를 재서 비교한다. 진짜 AI를 부르므로 API 사용량이 든다
(문제마다 1~4번 호출). 문자·전화 같은 동작은 흉내만 내고 실제로 하지 않는다.

```
EVE_EVAL_URL=https://api.openai.com/v1 EVE_EVAL_KEY=키 EVE_EVAL_MODEL=gpt-4.1-mini ./gradlew -q :core:eval
```

| 변수 | 뜻 |
|---|---|
| `EVE_EVAL_URL` / `EVE_EVAL_KEY` | OpenAI 호환 서버 주소와 키 |
| `EVE_EVAL_MODEL` | 모델 이름. 쉼표로 여럿 넣으면 동시에 비교 |
| `EVE_EVAL_ONLY` | 이름에 이 글자가 든 문제만. 쉼표로 여럿. 예: `일정,기억/저장` |
| `EVE_EVAL_REPEAT` | 같은 문제를 몇 번씩 풀지(기본 1). 가끔 틀리는 문제를 볼 때 |
| `EVE_EVAL_PARALLEL` | 동시에 푸는 문제 수(기본 4). 한도에 자주 걸리면 1 |
| `EVE_EVAL_EFFORT` | 생각 강도 `low`·`medium`·`high` |

보고서는 `core/build/reports/eval/모델.md`. AI는 같은 문제도 매번 조금 다르게 풀므로 1~2문제 차이는 우연일 수 있다.

문제는 `core/src/test/kotlin/eve/core/eval/EvalCases.kt`에 있다. 실제로 쓰다가 틀린 말이 있으면 그 말을 그대로 문제로 추가한다. 앱의 설정 > 틀린 답 모음에서 복사해 오면 된다.

무료 Gemini는 모델마다 1분 15번, 하루 500번(한국 시간 오후 4~5시에 초기화)까지다. 전체 한 바퀴가 130번쯤이고, 앱과 같은 키면 앱 몫까지 쓴다. 하루에 전체는 한 번, 나머지는 `EVE_EVAL_ONLY`로 일부만 돌린다.
