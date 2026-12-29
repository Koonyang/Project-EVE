package eve.core.perk

/** 쓸 곳 맞춰 보기. "편의점" 혜택은 GS25에서도 되고, GS25 혜택은 CU에서 안 된다. */
object PerkPlaces {
    private class Brand(val name: String, val group: String, val pattern: Regex)
    private class Tags(val brands: Set<String>, val groups: Set<String>)

    private val GROUPS = mapOf(
        "편의점" to "편의점", "카페" to "카페|커피", "배달" to "배달", "마트" to "마트|슈퍼|장보기", "영화" to "영화|극장",
        "빵집" to "빵집|베이커리|제과", "패스트푸드" to "패스트푸드|햄버거", "주유" to "주유", "쇼핑" to "온라인\\s*쇼핑|쇼핑몰|쇼핑",
        "화장품" to "화장품|드럭스토어", "대중교통" to "대중교통|버스|지하철", "택시" to "택시", "서점" to "서점|책방",
        "숙박" to "숙박|호텔|숙소", "외식" to "외식|패밀리\\s*레스토랑", "통신" to "통신\\s*(?:비|요금)", "병원" to "병원|의원", "약국" to "약국",
    ).mapValues { (_, w) -> Regex(w) }

    /** 앞에 있는 이름부터 찾고, 찾은 글자는 지운다. "쿠팡이츠"를 "쿠팡"으로 또 읽지 않게 긴 이름을 앞에 둔다. */
    private val BRANDS = listOf(
        "편의점" to "GS25=GS\\s?25|지에스\\s?25;CU=#CU#|씨유;세븐일레븐=세븐일레븐|7-?ELEVEN;이마트24=이마트\\s?24|EMART\\s?24;미니스톱=미니스톱",
        "배달" to "쿠팡이츠=쿠팡\\s?이츠|COUPANG\\s?EATS;배달의민족=배달의\\s?민족|배민|우아한형제;요기요=요기요;땡겨요=땡겨요",
        "카페" to "스타벅스=스타벅스|STARBUCKS;투썸플레이스=투썸;이디야=이디야;메가커피=메가\\s?(?:MGC\\s?)?커피|메가엠지씨;컴포즈커피=컴포즈;빽다방=빽다방;할리스=할리스;폴바셋=폴\\s?바셋;커피빈=커피빈;공차=공차",
        "마트" to "이마트=이마트|EMART;홈플러스=홈플러스;롯데마트=롯데\\s?마트;코스트코=코스트코;하나로마트=하나로\\s?마트;GS더프레시=GS\\s?더\\s?프레시",
        "영화" to "CGV=#CGV#|씨지브이;롯데시네마=롯데\\s?시네마;메가박스=메가\\s?박스",
        "빵집" to "파리바게뜨=파리\\s?바게[뜨트];뚜레쥬르=뚜레\\s?쥬르;던킨=던킨;배스킨라빈스=배스킨|베스킨",
        "패스트푸드" to "맥도날드=맥도날드;롯데리아=롯데리아;버거킹=버거킹;맘스터치=맘스\\s?터치;KFC=#KFC#;써브웨이=[써서]브웨이",
        "외식" to "빕스=빕스|#VIPS#;아웃백=아웃백;애슐리=애슐리",
        "주유" to "SK에너지=SK\\s?에너지|SK\\s?주유소;GS칼텍스=GS\\s?칼텍스;에쓰오일=에쓰오일|S-OIL;현대오일뱅크=오일뱅크",
        "화장품" to "올리브영=올리브\\s?영|OLIVE\\s?YOUNG",
        "택시" to "카카오T=카카오\\s?(?:T#|택시);우버=우버|#UBER#",
        "서점" to "교보문고=교보문고;영풍문고=영풍문고;예스24=예스\\s?24|YES\\s?24;알라딘=알라딘",
        "숙박" to "야놀자=야놀자;여기어때=여기어때;아고다=아고다|AGODA",
        "쇼핑" to "쿠팡=쿠팡|COUPANG;11번가=11번가;G마켓=G\\s?마켓|지마켓|GMARKET;옥션=옥션;무신사=무신사|MUSINSA;SSG닷컴=#SSG#|쓱닷컴;컬리=컬리|KURLY;29CM=29\\s?CM;" +
            "오늘의집=오늘의\\s?집;에이블리=에이블리;지그재그=지그재그;알리익스프레스=알리\\s?익스프레스|ALIEXPRESS;테무=테무|#TEMU#;네이버쇼핑=네이버\\s?(?:쇼핑|플러스\\s?스토어);롯데온=롯데\\s?온;다이소=다이소",
    ).flatMap { (group, list) ->
        list.split(';').map { one ->
            val (name, words) = one.split('=')
            // #은 영어 낱말의 끝이라는 표시. CU가 CUP에 걸리지 않게 한다.
            val w = words.replace(Regex("(^|\\|)#"), "$1(?<![A-Za-z])").replace("#", "(?![A-Za-z])")
            Brand(name, group, Regex(w, RegexOption.IGNORE_CASE))
        }
    }

    private fun tags(text: String): Tags {
        var t = text
        val found = BRANDS.filter { b -> b.pattern.containsMatchIn(t).also { if (it) t = t.replace(b.pattern, " ") } }
        val groups = GROUPS.filterValues { it.containsMatchIn(t) }.keys
        return Tags(found.mapTo(HashSet()) { it.name }, groups + found.map { it.group })
    }

    /** 글에 나온 가게·앱의 대표 이름. "배민"과 "배달의민족"이 같다는 것을 알 때 쓴다. */
    internal fun brands(text: String): Set<String> = tags(text).brands

    private fun norm(s: String) = s.filterNot { it.isWhitespace() }.lowercase()

    /**
     * [where]에서 쓸 수 있는지. broad는 사람이 물었을 때: "편의점"이라고만 해도 GS25 혜택을 보여 준다.
     * 가게나 앱 이름으로 맞춰 볼 때는 끈다.
     */
    fun matches(perk: Perk, where: String, broad: Boolean): Boolean {
        val at = perk.usedAt
        if (at.isEmpty()) return true
        val w = tags(where)
        return at.any { place ->
            val p = tags(place)
            when {
                p.brands.isNotEmpty() && w.brands.isNotEmpty() -> p.brands.any { it in w.brands }
                p.brands.isNotEmpty() -> broad && p.groups.any { it in w.groups }
                p.groups.isNotEmpty() -> p.groups.any { it in w.groups }
                else -> norm(place).let { a -> val b = norm(where); a.length >= 2 && a in b || broad && b.length >= 2 && b in a }
            }
        }
    }
}
