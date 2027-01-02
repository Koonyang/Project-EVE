package eve.core.eval

import eve.core.Action
import eve.core.ActionExecutor
import eve.core.ContactSearch
import eve.core.DeviceOp
import eve.core.QuickReply
import eve.core.calc.Calc
import eve.core.life.LifeBook
import eve.core.life.LifeDesk
import eve.core.life.LifeEntry
import eve.core.life.LifeKind
import eve.core.life.PayKind
import eve.core.life.SpendCategory
import eve.core.perk.Perk
import eve.core.perk.PerkBook
import eve.core.perk.PerkDesk
import eve.core.perk.PerkKind
import eve.core.routine.Routine
import eve.core.routine.noRoutine
import eve.core.routine.noRoutineToChange
import eve.core.routine.routineNamed
import java.time.ZonedDateTime

/** 아무것도 실행하지 않고 그럴듯한 결과를 돌려주며, 무엇을 시켰는지 적어 둔다. */
class FakePhone : ActionExecutor {
    val actions = mutableListOf<Action>()
    private var life = LifeBook(listOf(
        LifeEntry("a", "2026-11-20", -3, LifeKind.SPEND, "점심", 8000.0, "원", SpendCategory.FOOD),
        LifeEntry("b", "2026-12-20", -2, LifeKind.SPEND, "커피", 4500.0, "원", SpendCategory.FOOD),
        LifeEntry("c", "2026-12-24", -1, LifeKind.SPEND, "택시", 12000.0, "원", SpendCategory.TRANSPORT),
        LifeEntry("f", "2026-12-25", -6, LifeKind.SPEND, "한빛상회", 7700.0, "원", SpendCategory.OTHER, "한빛상회", PayKind.CARD),
        LifeEntry("d", "2026-12-01", -5, LifeKind.MEASURE, "몸무게", 71.0, "kg"),
        LifeEntry("e", "2026-12-22", -4, LifeKind.MEASURE, "몸무게", 70.0, "kg"),
    ))

    private var perks = PerkBook(listOf(
        Perk("p1", PerkKind.MEMBERSHIP, "KT 멤버십", "천 원당 100원 할인", listOf("GS25"), app = "KT 멤버십", code = eve.core.perk.Barcode("CODE_128", "1234567890123456")),
        Perk("p2", PerkKind.CARD, "신한카드", "5% 할인", listOf("편의점"), note = "전월 실적 30만 원"),
        Perk("p3", PerkKind.COUPON, "배민 쿠폰", "3천 원 할인", listOf("배달의민족"), "2026-12-26"),
    ))

    override suspend fun execute(action: Action): String {
        actions += action
        return when (action) {
            is Action.SetAlarm -> QuickReply.Result.alarm(action)
            is Action.SetTimer -> QuickReply.Result.timer(action)
            is Action.FindContact -> ContactSearch.find(action.name, CONTACTS)
            is Action.SendSms -> "문자 전송함: ${action.to}"
            is Action.Call -> "전화 거는 중: ${action.to}"
            is Action.DeviceControl -> when (action.op) {
                DeviceOp.VOLUME_UP, DeviceOp.VOLUME_DOWN, DeviceOp.VOLUME_SET, DeviceOp.VOLUME_MUTE -> QuickReply.Result.volume(action.stream, action.value ?: 0)
                else -> QuickReply.Result.device(action.op)
            }
            is Action.OpenApp -> QuickReply.Result.opened(action.name)
            is Action.SearchInApp -> "${action.app}에서 '${action.query}' 검색 결과를 엶"
            is Action.OpenUrl -> "열었음: ${action.url}"
            is Action.Interpret -> "${action.language ?: "영어"} 통역 화면을 열었어요"
            is Action.RunRoutine -> if (routineNamed(action.name, ROUTINES) != null) "원신 출석 화면 열었어요" else noRoutine(action.name, ROUTINES)
            is Action.ScheduleRoutine -> routineNamed(action.name, ROUTINES)?.let { eve.core.routine.RoutineTimes.set(it.copy(time = action.time)) }
                ?: noRoutineToChange(action.name, ROUTINES)
            is Action.OperateScreen -> "주문 내역 화면을 열었어요"
            is Action.LookAtScreen -> "화면 글자:\n배송 안내\n택배가 12월 27일 도착 예정입니다"
            is Action.Remember -> "기억함: ${action.fact}"
            is Action.RecallMemory -> "- 겨울에 제주도로 여행 가고 싶어 함\n- 커피를 좋아함"
            is Action.Forget -> "지움: 커피를 좋아함"
            is Action.Life -> LifeDesk.run(life, action, EVAL_NOW.toLocalDate(), actions.size.toLong()) { "e${actions.size}" }.also { o -> o.book?.let { life = it } }.reply
            is Action.Perks -> PerkDesk.run(perks, action, EVAL_NOW.toLocalDate(), actions.size.toLong()) { "p${actions.size}" }.also { o -> o.book?.let { perks = it } }.reply
            is Action.ShowBarcode -> when (val s = eve.core.perk.BarcodeDesk.show(perks, action.target, EVAL_NOW.toLocalDate())) {
                is eve.core.perk.BarcodeShow.No -> s.why
                is eve.core.perk.BarcodeShow.Code -> "${PerkDesk.line(s.perk, EVAL_NOW.toLocalDate())}. 바코드 띄웠어요."
                is eve.core.perk.BarcodeShow.InApp -> "앱을 열었어요."
            }
            is Action.SaveBarcode -> "${action.name} 바코드 저장했어요."
            is Action.CompareBarcode -> eve.core.perk.BarcodeDesk.compare(perks, action.target, listOf(eve.core.perk.Barcode("CODE_128", "9999000011112222")), false, EVAL_NOW.toLocalDate())
            is Action.CalendarList -> listOf(
                Triple("2026-12-25", "$DINNER", "12월 25일(금) 19:00~21:00 저녁 약속"),
                Triple("2026-12-26", DENTIST, "12월 26일(토) 10:00~11:00 치과"),
                Triple("2026-12-26", MEETING, "12월 26일(토) 15:00~16:00 팀 회의 (매주 반복)"),
            ).filter { it.first in action.from..action.to }.joinToString("\n") { "[${it.second}] ${it.third}" }.ifEmpty { "일정 없음" }
            is Action.SuggestMeal -> "오늘 할인으로 고른 메뉴\n두부김치 · 주재료값 한 끼 약 1,980원 · 이마트24 두부, 김치 할인\n떡볶이 · 탑마트 떡, 어묵 할인\n참고: 이마트24 가격은 1+1 같은 행사대로 여러 개 샀을 때 기준"
            Action.SilverStatus -> "기력 96/240 · 내일 1:30에 꽉 참"
            is Action.SetSilverEnergy -> "실버 팰리스 기력을 고침\n기력 ${action.energy}/240 · 내일 9:00에 꽉 참"
            Action.GenshinStatus -> "레진 200/200 · 꽉 참\n일퀘 2/4 함\n변환기 2일쯤 뒤"
            Action.DailyBrief -> "12월 25일 금요일 · 3~9° · 오후에 비, 우산 챙기세요\n일정  19:00 저녁 약속\n혜택  배민 쿠폰 내일까지\n지출  어제 12,000원 · 이번 달 24,200원"
            is Action.CalendarAdd -> "추가함: ${action.title} ${action.start}"
            is Action.CalendarUpdate -> "고침"
            is Action.CalendarDelete -> "지움"
            is Action.WebSearch -> "1. ${action.query} 정리 (2026-12-25)\n맑고 낮 최고 5도. 반도체 수출 증가.\nhttps://example.com/a"
            is Action.ReadPage -> "지역 도서관이 새로 문을 열었다. 평일 9시부터 22시까지 운영한다."
            is Action.TravelTime -> "강남역까지 대중교통 42분. 16:10에 나가면 됨"
            is Action.DepartureAlert -> "예약함: ${action.to} ${action.arriveBy}까지"
            is Action.DepartureCancel -> "껐음: ${action.to}"
            is Action.TicketWatchStart -> "감시 시작함: ${action.from}→${action.to} ${action.date} ${action.start}~${action.end}. 지금은 자리 없음. 5분마다 확인하고 자리가 나면 알람을 울려"
            is Action.TicketWatchList -> "동서울→속초 12월 26일 18:00~20:00"
            is Action.TicketWatchStop -> "껐음: 동서울→속초 12월 26일 18:00~20:00"
            is Action.CompareReport -> "${action.a}, ${action.b} 비교를 시작했어요. 찾아보고 알려줄게요."
            is Action.FindDirection -> eve.core.gauge.Compass.answer(45.0, action.to, trueNorth = true, sure = true)
            is Action.Count -> eve.core.gauge.Counter.answer(eve.core.gauge.Counter.next(7, action.op, action.amount))
            is Action.OpenGauge -> eve.core.gauge.GaugeText.opened(action.kind)
            is Action.RideWake -> "${action.to}까지 12정거장, 30분쯤(수도권2호선). 한 정거장 전에 깨울게"
            Action.RideStop -> "내릴 곳에서 깨우기를 껐어"
            Action.RideLeft -> "강남역까지 4정거장"
            Action.LastWatched -> "1/3 1:21에 껐어요. 앱 유튜브, 멈춘 곳 '우주 다큐' 1:02:05.\n마지막으로 만진 때 0:40, 보던 것 '우주 다큐' 21:05. 잠든 건 그 뒤예요."
            is Action.NearbyPlace -> "튼튼약국 210m, 걸어서 3분"
            is Action.Calculate -> Calc.eval(Calc.normalizeKoreanNumbers(action.expr))?.let(Calc::format) ?: "계산할 수 없는 식"
        }
    }

    companion object {
        private val ROUTINES = listOf(Routine("r", "원신 출석", listOf("출석체크", "원신 출석"), "genshin", emptyList()))
        private val CONTACTS = listOf("어머니" to "01011112222", "김민수" to "01033334444", "박민수(회사)" to "01055556666", "최서율" to "01077778888", "정과장" to "01099990000")
        private fun ref(id: Int, at: String) = "$id@${ZonedDateTime.parse("$at+09:00[Asia/Seoul]").toInstant().toEpochMilli()}"
        val DINNER = ref(11, "2026-12-25T19:00")
        val DENTIST = ref(12, "2026-12-26T10:00")
        val MEETING = ref(13, "2026-12-26T15:00")
    }
}
