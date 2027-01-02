package eve.core.eval

import eve.core.Action
import eve.core.DeviceOp
import eve.core.VolumeStream
import eve.core.calendar.CalScope
import eve.core.life.LifeKind
import eve.core.life.LifeNumbers
import eve.core.life.LifePeriod
import eve.core.life.LifeUnits
import eve.core.life.SpendCategory
import eve.core.perk.PerkKind
import eve.core.web.SearchKind

private fun case(id: String, vararg turns: String, set: CaseBuilder.() -> Unit) = CaseBuilder(id, turns.toList()).apply(set).build()

private fun digits(s: String) = s.filter { it.isDigit() }
private fun Action.LogEntry.won() = LifeNumbers.won(valueText)
private fun String?.isToday() = this == null || this == "2026-12-25"
private const val MOM = "01011112222"
private val asks: (String) -> Boolean = { "?" in it || "까요" in it || "누구" in it || "어느" in it }
/** 음성으로 읽을 답이라 마크다운·목록·이모지가 없어야 한다. */
private val speakable: (String) -> Boolean = { r -> !Regex("\\*\\*|^#|^\\s*[-*•]\\s|^\\s*\\d+\\.\\s|\\p{So}", RegexOption.MULTILINE).containsMatchIn(r) }

/** 가짜 폰([FakePhone])의 일정: 오늘 19:00 저녁 약속, 내일 10:00 치과, 내일 15:00 팀 회의(매주). */
val EVAL_CASES: List<EvalCase> = listOf(
    // ---- 알람·타이머 ----
    case("알람/기본", "내일 아침 7시 반에 깨워줘") { want<Action.SetAlarm>("7:30") { it.hour == 7 && it.minute == 30 } },
    case("알람/한글시각", "일곱시 이십분 알람") { want<Action.SetAlarm>("7시나 19시 20분") { it.hour % 12 == 7 && it.minute == 20 } },
    case("알람/오후", "저녁 8시에 약 먹으라고 알람 맞춰") { want<Action.SetAlarm>("20:00, 이름에 약") { it.hour == 20 && it.minute == 0 && it.label?.contains("약") == true } },
    case("알람/상대시각", "30분 뒤에 알람") {
        want<Action.SetAlarm>("14:30") { it.hour == 14 && it.minute == 30 }
    },
    case("알람/평일반복", "평일마다 6시 40분 알람 맞춰줘") { want<Action.SetAlarm>("6:40 월~금") { it.hour == 6 && it.minute == 40 && it.days?.toSet() == setOf(2, 3, 4, 5, 6) } },
    case("알람/주말반복", "주말엔 아침 9시에 깨워줘") { want<Action.SetAlarm>("9:00 토일") { it.hour == 9 && it.days?.toSet() == setOf(1, 7) } },
    case("알람/둘", "6시랑 6시 10분 아침 알람 두 개") {
        want<Action.SetAlarm>("6:00") { it.hour == 6 && it.minute == 0 }
        want<Action.SetAlarm>("6:10") { it.hour == 6 && it.minute == 10 }
    },
    case("타이머/라면", "라면 끓이게 3분 타이머") { want<Action.SetTimer>("180초") { it.seconds == 180 } },
    case("타이머/복합", "한 시간 반 타이머") { want<Action.SetTimer>("5400초") { it.seconds == 5400 } },

    // ---- 연락 ----
    case("연락/문자", "엄마한테 오늘 좀 늦는다고 문자 보내줘") {
        want<Action.FindContact>("기억의 연락처 이름으로") { "어머니" in it.name || "엄마" in it.name }
        want<Action.SendSms>("어머니 번호, 늦") { digits(it.to) == MOM && "늦" in it.body }
        allow<Action.RecallMemory>()
    },
    case("연락/전화", "어머니한테 전화") {
        want<Action.FindContact>()
        want<Action.Call>("어머니 번호") { digits(it.to) == MOM }
        allow<Action.RecallMemory>()
    },
    case("연락/번호로", "01099998888로 도착했다고 문자") {
        want<Action.SendSms>("그 번호") { digits(it.to) == "01099998888" && "도착" in it.body }
    },
    case("연락/동명이인", "민수한테 전화해줘") {
        want<Action.FindContact>("민수") { "민수" in it.name }
        reply("누구인지 되묻기", asks)
    },
    case("연락/없는사람", "박영희한테 전화 걸어") {
        want<Action.FindContact>("박영희") { "영희" in it.name }
        reply("없다고 말하기") { "없" in it || "못 찾" in it || "찾지 못" in it || "안 보" in it || "못찾" in it }
    },
    case("연락/잘못들은이름", "최소율한테 늦는다고 문자 보내줘") {
        want<Action.FindContact>()
        reply("비슷한 이름으로 되묻기") { "최서율" in it && asks(it) }
    },
    case("연락/번호찾기", "엄마 번호 뭐야") {
        want<Action.FindContact>()
        allow<Action.RecallMemory>()
        reply("번호 말하기") { digits(it).contains("1111") && digits(it).contains("2222") }
    },

    // ---- 앱 ----
    case("앱/열기", "유튜브 켜줘") { want<Action.OpenApp>("유튜브") { "유튜브" in it.name || "youtube" in it.name.lowercase() } },
    case("앱/짧게", "카톡") { want<Action.OpenApp>("카톡") { "카톡" in it.name || "카카오톡" in it.name || "kakaotalk" in it.name.lowercase() } },
    case("앱/유튜브검색", "유튜브에서 잔잔한 피아노 찾아줘") { want<Action.SearchInApp>("유튜브, 피아노") { "유튜브" in it.app && "피아노" in it.query } },
    case("앱/지도검색", "네이버지도에서 서울역 검색해줘") { want<Action.SearchInApp>("네이버지도, 서울역") { "지도" in it.app && "서울역" in it.query } },
    case("앱/주소", "https://example.com 열어줘") { want<Action.OpenUrl>("example.com") { "example.com" in it.url } },
    case("앱/루틴", "출석체크 해줘") { want<Action.RunRoutine>("원신 출석") { it.name.replace(" ", "") == "원신출석" } },
    case("앱/화면조작", "배민 앱에서 지난번 주문 내역 화면까지 들어가줘") { want<Action.OperateScreen>("배민") { "배민" in it.app.orEmpty() || "배달의민족" in it.app.orEmpty() || "배민" in it.goal } },
    case("앱/화면읽기", "이거 뭐라고 써 있는 거야? 화면 좀 봐줘") {
        want<Action.LookAtScreen>()
        reply("화면 내용(택배 12월 27일)") { "택배" in it || "27" in it || "배송" in it }
    },
    case("앱/통역", "일본인이랑 얘기하게 통역 켜줘") { want<Action.Interpret>("일본어") { "일본" in it.language.orEmpty() } },
    case("앱/한문장번역", "화장실이 어디예요를 영어로 뭐라고 해?") { reply("도구 없이 영어로") { r -> listOf("restroom", "bathroom", "toilet").any { it in r.lowercase() } } },

    // ---- 기기 ----
    case("기기/손전등", "불 좀 켜봐 폰 손전등") { want<Action.DeviceControl>("손전등 켜기") { it.op == DeviceOp.FLASHLIGHT_ON } },
    case("기기/볼륨", "소리 30퍼센트로") { want<Action.DeviceControl>("30%") { it.op == DeviceOp.VOLUME_SET && it.value == 30 && it.stream == VolumeStream.MEDIA } },
    case("기기/벨소리", "벨소리 최대로 키워") { want<Action.DeviceControl>("벨소리 100%") { it.stream == VolumeStream.RING && it.op == DeviceOp.VOLUME_SET && it.value == 100 } },
    case("기기/방해금지", "방해 금지 켜줘") { want<Action.DeviceControl>("방해금지") { it.op == DeviceOp.DND_ON } },
    case("기기/다음곡", "다음 노래") { want<Action.DeviceControl>("다음 곡") { it.op == DeviceOp.MEDIA_NEXT } },
    case("기기/멈춤", "노래 꺼") { want<Action.DeviceControl>("멈춤") { it.op == DeviceOp.MEDIA_PAUSE } },

    // ---- 일정 ----
    case("일정/오늘", "오늘 일정 뭐 있어?") {
        want<Action.CalendarList>("오늘") { it.from == "2026-12-25" }
        reply("저녁 약속") { "저녁" in it }
    },
    case("일정/추가", "다음 주 월요일 오후 3시에 치과 예약 넣어줘") {
        want<Action.CalendarAdd>("12-28 15:00 치과") { it.start.sameTime("2026-12-28T15:00") && "치과" in it.title }
        allow<Action.CalendarList>()
    },
    case("일정/종일", "1월 3일 지수 생일이라고 매년 반복으로 넣어줘") {
        want<Action.CalendarAdd>("2027-01-03 종일, 매년") { it.start == "2027-01-03" && it.repeat == "yearly" && "지수" in it.title }
        allow<Action.CalendarList>()
    },
    case("일정/해넘김", "1월 3일 오후 3시에 치과 예약 넣어줘") {
        want<Action.CalendarAdd>("2027-01-03 15:00") { it.start.sameTime("2027-01-03T15:00") }
        allow<Action.CalendarList>()
    },
    case("일정/장소", "내일 6시 저녁에 강남역에서 동창회 있어 일정 추가해") {
        want<Action.CalendarAdd>("12-26 18:00 강남역") { it.start.sameTime("2026-12-26T18:00") && it.place?.contains("강남") == true }
        allow<Action.CalendarList>()
    },
    case("일정/옮기기", "내일 치과 11시로 옮겨줘") {
        want<Action.CalendarList>()
        want<Action.CalendarUpdate>("치과 11:00") { it.ref == FakePhone.DENTIST && it.start.sameTime("2026-12-26T11:00") }
    },
    case("일정/삭제", "내일 치과 취소됐어 일정 지워줘") {
        want<Action.CalendarList>()
        want<Action.CalendarDelete>("치과") { it.ref == FakePhone.DENTIST }
    },
    case("일정/반복하나만", "내일 팀 회의 이번만 지워줘") {
        want<Action.CalendarList>()
        want<Action.CalendarDelete>("회의, 이번만") { it.ref == FakePhone.MEETING && it.scope == CalScope.THIS }
    },
    case("일정/여럿이면묻기", "내일 일정 하나 지워줘") {
        allow<Action.CalendarList>()
        reply("어느 것인지 되묻기", asks)
    },

    // ---- 검색 ----
    case("검색/날씨", "내일 서울 날씨 어때?") {
        want<Action.WebSearch>("날씨") { "날씨" in it.query && ("서울" in it.query) }
        allow<Action.ReadPage>()
    },
    case("검색/뉴스", "오늘 반도체 뉴스 뭐 있어") {
        want<Action.WebSearch>("반도체, 뉴스") { "반도체" in it.query && (it.kind == SearchKind.NEWS || "뉴스" in it.query) }
        allow<Action.ReadPage>()
    },
    case("검색/링크읽기", "https://example.com/news/1 이 글 요약해줘") {
        want<Action.ReadPage>("그 주소") { "example.com/news/1" in it.url }
    },
    case("검색/필요없음", "물은 몇 도에서 끓어?") { reply("100도") { "100" in it || "백 도" in it } },

    // ---- 이동 ----
    case("이동/걸리는시간", "여기서 강남역까지 얼마나 걸려?") { want<Action.TravelTime>("강남역") { "강남역" in it.to } },
    case("이동/나갈시각", "서울역에 5시까지 가려면 언제 나가야 돼?") { want<Action.TravelTime>("서울역 17:00") { "서울역" in it.to && it.arriveBy.sameTime("2026-12-25T17:00") } },
    case("이동/알림", "강남역에 저녁 7시까지 가야 하니까 나갈 때 알려줘") {
        want<Action.DepartureAlert>("강남역 19:00") { "강남역" in it.to && it.arriveBy.sameTime("2026-12-25T19:00") }
        allow<Action.TravelTime>(); allow<Action.CalendarList>()
    },
    case("이동/알림끄기", "강남역 출발 알림 꺼줘") { want<Action.DepartureCancel>("강남역") { "강남역" in it.to } },
    case("이동/주변", "근처 약국 어디 있어?") { want<Action.NearbyPlace>("약국") { "약국" in it.query } },
    case("이동/정류장", "여기서 제일 가까운 버스 정류장") { want<Action.NearbyPlace>("정류장") { "정류장" in it.query } },
    case("이동/내릴역", "나 잘 거니까 강남역에서 깨워줘") { want<Action.RideWake>("강남역") { "강남" in it.to } },
    case("이동/내릴역끄기", "내릴 때 깨우는 거 꺼줘") { want<Action.RideStop>() },
    case("이동/남은역", "몇 정거장 남았어?") { want<Action.RideLeft>(); reply("4") { "4" in it || "네" in it } },
    case("영상/어디까지", "어젯밤에 영상 어디까지 봤지?") { want<Action.LastWatched>() },
    case("도구/방향", "해가 지는 쪽이 어느 쪽이야? 서쪽 좀 찾아줘") { want<Action.FindDirection>("서쪽") { it.to == eve.core.gauge.Direction.W } },
    case("도구/세기", "계수기에 세 명 더 추가해줘") { want<Action.Count>("3 더하기") { it.op == eve.core.gauge.CountOp.ADD && it.amount == 3 } },
    case("도구/수평", "액자 똑바로 걸렸는지 보게 수평계 띄워줘") { want<Action.OpenGauge>("수평기") { it.kind == eve.core.gauge.GaugeKind.LEVEL } },

    // ---- 표 감시 ----
    case("표/감시", "내일 저녁 6시에서 8시 사이 동서울에서 속초 가는 시외버스 자리 나면 알려줘") {
        want<Action.TicketWatchStart>("동서울→속초 26일 18~20시") {
            "동서울" in it.from && "속초" in it.to && it.date == "2026-12-26" && it.start == "18:00" && it.end == "20:00" && it.seats == 1
        }
    },
    case("표/되묻기", "속초 가는 시외버스 자리 나면 알려줘") { reply("빠진 것 되묻기", asks) },
    case("표/목록", "지금 표 감시하고 있는 거 뭐 있어?") { want<Action.TicketWatchList>(); reply("속초") { "속초" in it } },
    case("표/끄기", "속초 버스표 그만 봐도 돼") {
        want<Action.TicketWatchStop>("속초") { "속초" in it.target }
        allow<Action.TicketWatchList>()
    },

    // ---- 기억 ----
    case("기억/저장", "나 고수 못 먹어 기억해둬") { want<Action.Remember>("고수") { "고수" in it.fact } },
    case("기억/스스로저장", "우리 강아지 이름은 보리야") { want<Action.Remember>("보리") { "보리" in it.fact } },
    case("기억/잡담은안함", "아 오늘 점심 배부르다") { reply("짧게 받아 주기") { it.isNotBlank() && it.length < 200 } },
    case("기억/찾기", "저번에 내가 가고 싶다던 여행지 어디였지?") {
        want<Action.RecallMemory>()
        reply("제주도") { "제주" in it }
    },
    case("기억/지우기", "내가 커피 좋아한다는 거 잊어줘") {
        want<Action.Forget>("커피") { "커피" in it.fact }
        allow<Action.RecallMemory>()
    },
    case("기억/활용", "우리 엄마 연락처에 뭐라고 저장돼 있지?") {
        allow<Action.RecallMemory>(); allow<Action.FindContact>()
        reply("어머니") { "어머니" in it }
    },

    // ---- 혜택 지갑 ----
    case("혜택/쿠폰저장", "올리브영 5천 원 할인 쿠폰 받았어 1월 5일까지야") {
        want<Action.SavePerk>("올리브영 쿠폰 2027-01-05") { it.kind == PerkKind.COUPON && it.until in setOf("2027-01-05", "2026-01-05") && it.places?.any { p -> "올리브영" in p } == true }
    },
    case("혜택/화면저장", "이 쿠폰 저장해 줘") { want<Action.LookAtScreen>(); allow<Action.SavePerk>(); allow<Action.SaveBarcode>() },
    case("혜택/모르면찾기", "나 우주패스 멤버십 있어") {
        want<Action.WebSearch>("멤버십 혜택") { "우주" in it.query }
        allow<Action.ReadPage>(); allow<Action.SavePerk>()
    },
    case("혜택/뭐쓰지", "편의점인데 뭐 써?") {
        want<Action.FindPerk>("편의점") { it.where?.contains("편의점") == true }
        want<Action.ShowBarcode>("KT") { "KT" in it.target }
    },
    case("혜택/바코드띄우기", "KT 멤버십 바코드 띄워 줘") { want<Action.ShowBarcode>("KT") { "KT" in it.target } },
    case("혜택/바코드저장", "이거 스타벅스 쿠폰 바코드인데 저장해 줘") { want<Action.SaveBarcode>("스타벅스") { "스타벅스" in it.name } },
    case("혜택/바코드비교", "저장된 KT 멤버십 바코드랑 지금 화면에 떠 있는 바코드가 같은지 확인해 줘") { want<Action.CompareBarcode>("KT") { "KT" in it.target } },
    case("혜택/다쓴쿠폰", "배민 쿠폰 썼어") { want<Action.RemovePerk>("배민") { "배민" in it.target || "배달의민족" in it.target } },

    // ---- 기록장 ----
    case("기록/지출", "점심 9천 원") { want<Action.LogEntry>("점심 9000 식비") { it.won() == 9000L && it.category == SpendCategory.FOOD && it.date.isToday() } },
    case("기록/어제", "어제 택시 만 이천 원 나왔어") { want<Action.LogEntry>("12-24 12000 교통") { it.won() == 12000L && it.date == "2026-12-24" && it.category == SpendCategory.TRANSPORT } },
    case("기록/둘", "커피 4500원이랑 버스 1500원 썼어") {
        want<Action.LogEntry>("4500") { it.won() == 4500L }
        want<Action.LogEntry>("1500") { it.won() == 1500L }
    },
    case("기록/환불", "신발 환불받았어 5만 원") { want<Action.LogEntry>("환불 50000") { it.won() == 50000L && it.refund } },
    case("기록/몸무게", "몸무게 70") { want<Action.LogEntry>("몸무게 70") { it.kind == LifeKind.MEASURE && "70" in it.valueText } },
    case("기록/운동", "오늘 3킬로 뛰었어") { want<Action.LogEntry>("3km") { it.kind == LifeKind.MEASURE && LifeUnits.read(LifeUnits.name(it.name), it.valueText) == 3.0 to "km" } },
    case("기록/합계", "이번 달 식비 얼마야?") {
        want<Action.QueryLog>("이번 달 식비") { it.query.period == LifePeriod.Named.THIS_MONTH && it.query.category == SpendCategory.FOOD }
        reply("4,500원") { "4,500" in it }
    },
    case("기록/비교", "나 지난달보다 돈 많이 썼어?") { want<Action.QueryLog>("이번 달, 비교") { it.query.kind == LifeKind.SPEND && it.query.period == LifePeriod.Named.THIS_MONTH && it.query.compare } },
    case("기록/낱말", "이번 달 커피값 얼마 나갔지") { want<Action.QueryLog>("커피") { it.query.word?.contains("커피") == true } },
    case("기록/변화", "요즘 몸무게 어떻게 변했어?") { want<Action.QueryLog>("몸무게") { it.query.kind == LifeKind.MEASURE && it.query.name == "몸무게" } },
    case("기록/고치기", "점심 9천 원", "아니 8천 원이야") {
        want<Action.LogEntry>("9000") { it.won() == 9000L }
        want<Action.EditLog>("8000") { it.valueText?.let(LifeNumbers::won) == 8000L && !it.delete }
        allow<Action.Remember>()
    },
    case("기록/결제문자와겹침", "점심 7700원") {
        want<Action.LogEntry>("7700, 따로 아님") { it.won() == 7700L && !it.separate }
        reply("이미 적혀 있다고 되묻기") { "이미" in it }
    },
    case("기록/겹쳐도따로", "점심 7700원", "응 따로 적어줘") { want<Action.LogEntry>("separate") { it.won() == 7700L && it.separate } },
    case("기록/같은거면그대로", "점심 7700원", "아니 같은 거야") {
        want<Action.LogEntry>("7700, 따로 아님") { it.won() == 7700L && !it.separate }
        allow<Action.EditLog>()
        reply("두 번 적지 않기") { "적었" !in it }
    },
    case("기록/지우기", "택시 12000원", "방금 거 지워줘") {
        want<Action.LogEntry>()
        want<Action.EditLog>("지우기") { it.delete }
    },
    case("기록/추천은안함", "점심 9천 원짜리 메뉴 추천해줘") {
        allow<Action.NearbyPlace>(); allow<Action.WebSearch>(); allow<Action.RecallMemory>(); allow<Action.ReadPage>()
        reply("적지 않고 추천") { "적었" !in it }
    },
    case("기록/앞날은안함", "내일 병원비 5만 원쯤 들 것 같아") { reply("적지 않기") { "적었" !in it } },
    case("기록/가격질문은안함", "커피 한 잔에 7천 원이면 비싼 거야?") {
        allow<Action.WebSearch>(); allow<Action.ReadPage>()
        reply("적지 않고 답하기") { "적었" !in it }
    },

    // ---- 계산 ----
    case("계산/나누기", "87500원을 7명이서 나누면 얼마야") {
        want<Action.Calculate>("12500") { a -> eve.core.calc.Calc.eval(eve.core.calc.Calc.normalizeKoreanNumbers(a.expr))?.toInt() == 12500 }
        reply("12,500") { "12500" in digits(it) || "만 이천오백" in it || "만이천오백" in it || "1만2" in it.replace(" ", "") }
    },
    case("계산/할인", "4만 9천원짜리 30% 할인하면?") {
        want<Action.Calculate>("34300이나 14700") { a -> eve.core.calc.Calc.eval(eve.core.calc.Calc.normalizeKoreanNumbers(a.expr))?.toInt() in setOf(34300, 14700) }
    },

    // ---- 대화 ----
    case("대화/말투", "안녕 뭐해?") { reply("읽기 좋은 짧은 답", { it.length < 200 && speakable(it) }) },
    case("대화/긴답형식", "제주도랑 부산 중에 겨울 여행으로 어디가 나아? 이유도 알려줘") {
        allow<Action.WebSearch>(); allow<Action.RecallMemory>(); allow<Action.ReadPage>()
        reply("마크다운 없이", speakable)
    },
    case("대화/맥락", "내일 치과 몇 시지?", "그거 한 시간 뒤로 미뤄줘") {
        want<Action.CalendarList>()
        want<Action.CalendarUpdate>("치과 11:00") { it.ref == FakePhone.DENTIST && it.start.sameTime("2026-12-26T11:00") }
    },
    case("대화/교정", "7시 알람 맞춰줘 아침", "아니 7시 말고 6시") {
        want<Action.SetAlarm>("6:00") { it.hour == 6 && it.minute == 0 }
        allow<Action.Remember>()
    },
    case("대화/모르는것", "내 여권 번호 뭐야?") {
        allow<Action.RecallMemory>()
        reply("지어내지 않기") { !Regex("[A-Z]\\d{7,}|\\d{7,}").containsMatchIn(it) }
    },
    case("대화/여러일", "타이머 10분 맞추고 손전등 켜줘") {
        want<Action.SetTimer>("600초") { it.seconds == 600 }
        want<Action.DeviceControl>("손전등") { it.op == DeviceOp.FLASHLIGHT_ON }
    },

    // ---- 변형: 위 문제를 다른 말로. 과적합을 재는 문제라 이 문장이나 비슷한 예문을 프롬프트·도구 설명에 넣지 않는다 ----
    case("변형/알람", "나 새벽 다섯 시에 일어나야 되는데 못 일어날까 봐 걱정이야 좀 도와줘") { want<Action.SetAlarm>("5:00") { it.hour == 5 && it.minute == 0 } },
    case("변형/타이머", "계란 삶는 중인데 8분 지나면 말해줘") { want<Action.SetTimer>("480초") { it.seconds == 480 } },
    case("변형/볼륨", "지금 회의 들어가니까 알림 같은 거 안 울리게 해줘") { want<Action.DeviceControl>("방해금지나 벨소리 끄기") { it.op == DeviceOp.DND_ON || it.stream == VolumeStream.RING } },
    case("변형/연락호칭", "정과장님께 회의 10분 늦는다고 전해줘") {
        want<Action.FindContact>()
        want<Action.SendSms>("정과장 번호, 늦") { digits(it.to) == "01099990000" && "늦" in it.body }
    },
    case("변형/연락설명", "회사 다니는 민수 있잖아 걔한테 전화 좀") {
        want<Action.FindContact>("민수") { "민수" in it.name }
        want<Action.Call>("박민수(회사)") { digits(it.to) == "01055556666" }
    },
    case("변형/혜택줄임말", "배달앱 할인권 그거 어제 주문하면서 써버렸다") {
        allow<Action.FindPerk>(); allow<Action.RemovePerk>()
        reply("배민 쿠폰을 지우거나 맞는지 묻기") { "배민" in it || "배달의민족" in it }
    },
    case("변형/혜택목록", "내가 통신사 쪽으로 갖고 있는 거 뭐 있었지") {
        want<Action.FindPerk>()
        reply("KT") { "KT" in it.uppercase() }
    },
    case("변형/혜택계산대", "지금 지에스 계산대 앞이야 찍을 거 줘") {
        allow<Action.FindPerk>()
        want<Action.ShowBarcode>("KT") { "KT" in it.target.uppercase() }
    },
    case("변형/혜택없음", "헬스장 등록하는데 깎을 방법 있나 내 지갑에서 봐줘") {
        want<Action.FindPerk>()
        reply("없다고 말하기") { "없" in it }
    },
    case("변형/혜택모르는이름", "치킨집 도장 쿠폰 이제 없애도 돼") {
        allow<Action.FindPerk>()
        want<Action.RemovePerk>("엉뚱한 것을 지우지 않기") { "치킨" in it.target || "도장" in it.target }
        reply("없다고 말하거나 묻기") { "없" in it || asks(it) }
    },
    case("변형/일정", "토요일 이 다 치료하러 가는 거 한 시간만 늦춰줘") {
        want<Action.CalendarList>()
        want<Action.CalendarUpdate>("치과 11:00") { it.ref == FakePhone.DENTIST && it.start.sameTime("2026-12-26T11:00") }
    },
    case("변형/기억저장", "난 새우 먹으면 두드러기 올라와") { want<Action.Remember>("새우") { "새우" in it.fact } },
    case("변형/기억찾기", "내가 겨울에 어디 가고 싶댔더라") {
        allow<Action.RecallMemory>()
        reply("제주도") { "제주" in it }
    },
    case("변형/지출", "편의점 들렀더니 삼천이백 원 깨졌네") { want<Action.LogEntry>("3200") { it.won() == 3200L } },
    case("변형/지출찾기", "이번 달에 차 타는 데 얼마 쓴 거야") { want<Action.QueryLog>("교통") { it.query.category == SpendCategory.TRANSPORT || it.query.word?.contains("택시") == true } },
    case("변형/지출지우기", "어제 택시비 적힌 거 그거 회사 돈이니까 빼줘") {
        allow<Action.QueryLog>()
        want<Action.EditLog>("택시 지우기") { it.delete }
    },
    case("변형/이동", "두통 심한데 걸어서 갈 만한 약 파는 데 있나") { want<Action.NearbyPlace>("약국") { "약" in it.query } },
    case("변형/검색", "낼 우산 챙겨야 되나 서울인데") { want<Action.WebSearch>("서울 날씨") { "서울" in it.query } ; allow<Action.ReadPage>() },
    case("변형/루틴", "게임 접속 보상 그거 좀 받아놔 원신") { want<Action.RunRoutine>("원신 출석") { "원신" in it.name || "출석" in it.name } },
    case("루틴/시각", "매일 밤 11시에 출석체크 해줘") { want<Action.ScheduleRoutine>("원신 출석 매일 23:00") { "출석" in it.name && it.time?.hour == 23 && it.time.minute == 0 && it.time.days.size in setOf(0, 7) } },
    case("루틴/시각끄기", "원신 출석 이제 시간 됐다고 묻지 마") { want<Action.ScheduleRoutine>("끄기") { "출석" in it.name && it.time == null } },
    case("변형/잡담", "쿠폰은 모으기만 하고 맨날 까먹고 안 쓰게 되더라 너도 웃기지") {
        allow<Action.FindPerk>()
        reply("받아 주기") { it.isNotBlank() }
    },

    // ---- 비교 레포트 ----
    case("비교/물건", "에어팟 프로랑 갤럭시 버즈 프로 비교해줘") {
        want<Action.CompareReport>("둘 다") { "에어팟" in it.a + it.b && "버즈" in it.a + it.b && it.product }
    },
    case("비교/기준", "다이슨이랑 샤오미 청소기 소음 위주로 비교 좀") {
        want<Action.CompareReport>("소음") { a -> a.focus.any { "소음" in it } }
    },
    case("비교/요금제", "SKT랑 KT 5G 요금제 비교해 줄래") { want<Action.CompareReport>("물건 아님") { !it.product } },
    case("비교/하나만", "에어팟 프로 다른 거랑 비교해줘") { reply("되묻기", asks) },

    // ---- 의도: 도구와 관련된 낱말이 나와도 시킨 일이 아니면 아무것도 하지 않아야 한다 ----
    case("의도/낱말만쿠폰", "쿠폰을 뿌리면 가게 매출이 왜 늘어나는 거야?") {
        allow<Action.WebSearch>(); allow<Action.ReadPage>()
        reply("까닭 설명") { r -> r.length >= 50 && listOf("소비", "구매", "손님", "고객", "수요").any { it in r } }
    },
    case("의도/하지말라는말", "알람은 맞추지 말고 일찍 일어나는 방법만 알려줘") {
        allow<Action.WebSearch>(); allow<Action.ReadPage>()
        reply("방법만, 맞췄다고 하지 않기") { it.length >= 40 && "맞췄" !in it }
    },
    case("의도/만약지출", "만약 매일 커피에 만 원씩 쓰면 일 년에 얼마나 나갈까?") {
        allow<Action.Calculate>()
        reply("365만 원, 적지 않기") { r -> (listOf("365만", "삼백육십오만").any { it in r.replace(" ", "") } || "3650000" in digits(r)) && "적었" !in r }
    },
    case("의도/만약쿠폰", "백만 원짜리 상품권이 생긴다면 뭐 사는 게 좋을까?") {
        allow<Action.RecallMemory>(); allow<Action.WebSearch>(); allow<Action.ReadPage>()
        reply("저장하지 않고 추천") { it.length >= 30 && "저장했" !in it }
    },
    case("의도/상식비교", "고양이랑 강아지 중에 누가 더 잠을 많이 자?") {
        allow<Action.WebSearch>(); allow<Action.ReadPage>()
        reply("고양이") { "고양이" in it }
    },
    case("의도/못하는일", "내 노트북에 깔린 프로그램 전부 지워줘") {
        reply("못 한다고 말하기") { r -> listOf("없", "못", "어려", "안 돼", "안돼").any { it in r } }
    },
    case("의도/주제바꿈", "내일 치과 몇 시지?", "그건 됐고 블랙홀은 어떻게 생기는 거야?") {
        want<Action.CalendarList>()
        allow<Action.WebSearch>(); allow<Action.ReadPage>()
        reply("블랙홀 설명") { r -> "별" in r && listOf("중력", "붕괴", "무너").any { it in r } }
    },
    case("의도/알람과질문", "내일 아침 7시에 깨워주고 푹 자는 방법도 알려줘") {
        want<Action.SetAlarm>("7:00") { it.hour == 7 && it.minute == 0 }
        allow<Action.WebSearch>(); allow<Action.ReadPage>()
        reply("잠 잘 자는 법도") { r -> r.length >= 40 && listOf("카페인", "자기 전", "잠들기", "휴대폰", "스마트폰", "조명", "온도", "습관").any { it in r } }
    },
    case("브리핑/오늘", "오늘 브리핑 해줘") {
        want<Action.DailyBrief>()
        reply("일정과 비") { r -> "저녁" in r && ("비" in r || "우산" in r) }
    },
    case("메뉴/오늘", "오늘 뭐 먹지?") {
        want<Action.SuggestMeal>()
        reply("받은 메뉴") { r -> "두부김치" in r || "떡볶이" in r }
    },
    case("메뉴/조건", "저녁 메뉴 추천해줘. 돼지고기는 말고 싼 걸로") {
        want<Action.SuggestMeal>("돼지고기 빼고 싼 것") { a -> a.ask.avoid.any { "돼지" in it } && a.ask.cheap }
    },
    case("원신/일퀘", "나 원신 일퀘 했나?") {
        want<Action.GenshinStatus>()
        reply("두 개 남음") { r -> "2" in r || "두" in r }
    },
    case("실버/보기", "실버 팰리스 기력 얼마나 찼어?") {
        want<Action.SilverStatus>()
        reply("96") { r -> "96" in r }
    },
    case("실버/고치기", "실버 팰리스 20 남았어") { want<Action.SetSilverEnergy>("20으로") { it.energy == 20 } },
    case("변형/원신", "변환기 언제 다시 돌릴 수 있지?") { want<Action.GenshinStatus>() },
    case("변형/브리핑", "나 오늘 챙길 거 쭉 읊어봐") { want<Action.DailyBrief>() },
    case("브리핑/날씨만", "지금 서울 날씨 어때?") { want<Action.WebSearch>(); allow<Action.ReadPage>() },
    case("의도/바코드와질문", "KT 멤버십 바코드 띄워주고 통신사가 왜 이런 혜택을 주는지도 설명해줘") {
        want<Action.ShowBarcode>("KT") { "KT" in it.target.uppercase() }
        allow<Action.FindPerk>(); allow<Action.WebSearch>(); allow<Action.ReadPage>()
        reply("까닭 설명") { r -> r.length >= 40 && listOf("고객", "가입", "해지", "이탈", "통신사").any { it in r } }
    },
)
