package eve.core

data class AppEntry(val label: String, val packageName: String)

private fun norm(s: String) = s.lowercase().filterNot { it.isWhitespace() || it == '-' || it == '.' || it == '_' }

/**
 * 한글로 부르는 이름 ↔ 폰에 영어로 깔린 라벨. 같은 줄은 같은 앱.
 * 라벨이 영어(YouTube)인데 사용자는 한글(유튜브)로 말해서 못 찾던 문제를 막는다.
 */
private val ALIASES: List<Set<String>> = listOf(
    setOf("유튜브", "유투브", "youtube"),
    setOf("유튜브뮤직", "유투브뮤직", "youtubemusic"),
    setOf("카카오톡", "카톡", "kakaotalk"),
    setOf("인스타그램", "인스타", "instagram"),
    setOf("페이스북", "facebook"),
    setOf("넷플릭스", "netflix"),
    setOf("크롬", "chrome"),
    setOf("지메일", "gmail"),
    setOf("구글", "google"),
    setOf("구글지도", "구글맵", "maps", "googlemaps"),
    setOf("플레이스토어", "playstore", "googleplay", "구글플레이"),
    setOf("디스코드", "discord"),
    setOf("텔레그램", "telegram"),
    setOf("왓츠앱", "whatsapp"),
    setOf("트위터", "엑스", "twitter", "x"),
    setOf("스포티파이", "spotify"),
    setOf("틱톡", "tiktok"),
    setOf("쿠팡", "coupang"),
    setOf("배달의민족", "배민", "baemin"),
    setOf("토스", "toss"),
    setOf("당근", "당근마켓", "daangn"),
    setOf("스팀", "steam"),
    setOf("트위치", "twitch"),
    setOf("치지직", "chzzk"),
    setOf("웨이브", "wavve"),
    setOf("티빙", "tving"),
    setOf("왓챠", "watcha"),
    setOf("멜론", "melon"),
    setOf("지니", "genie"),
    setOf("네이버", "naver"),
    setOf("카카오맵", "kakaomap"),
    setOf("네이버지도", "navermap"),
    setOf("티맵", "tmap"),
    setOf("카메라", "camera"),
    setOf("갤러리", "gallery", "사진", "photos", "googlephotos", "구글포토"),
    setOf("캘린더", "달력", "calendar"),
    setOf("시계", "clock"),
    setOf("계산기", "calculator"),
    setOf("설정", "settings"),
    setOf("메시지", "문자", "messages"),
    setOf("전화", "phone"),
    setOf("연락처", "contacts"),
    setOf("파일", "내파일", "files", "myfiles"),
    setOf("챗지피티", "chatgpt"),
    setOf("클로드", "claude"),
).map { set -> set.map(::norm).toSet() }

/** query의 별칭들(자기 자신 포함). 오타는 별칭 비교가 아닌 마지막 편집거리 단계에서 본다. */
private fun aliasesOf(q: String): Set<String> = (ALIASES.firstOrNull { q in it } ?: emptySet()) + q

/** 이름이나 별칭이 똑같은 앱. 없거나 여럿이면 null. AI를 거치지 않고 열 때 쓴다. */
fun exactApp(query: String, apps: List<AppEntry>): AppEntry? {
    val qs = aliasesOf(norm(query))
    return apps.filter { norm(it.label) in qs }.singleOrNull()
}

/**
 * 정확 일치 > 접두 > 포함 > 패키지명 조각 > 편집거리 ≤ 2. 별칭(유튜브↔YouTube)도 같은 규칙으로 본다.
 * 같은 등급이면 라벨이 짧은 쪽, 그다음 목록 순.
 */
fun matchApp(query: String, apps: List<AppEntry>): AppEntry? {
    val q = norm(query)
    if (q.isEmpty()) return null
    val qs = aliasesOf(q)
    val normed = apps.map { it to norm(it.label) }
    fun best(pred: (String) -> Boolean) =
        normed.filter { pred(it.second) }.minByOrNull { it.second.length }?.first
    return best { it in qs }
        ?: best { l -> qs.any { l.startsWith(it) } }
        ?: best { l -> qs.any { it.length >= 2 && l.contains(it) } }
        ?: apps.firstOrNull { a ->
            val segs = a.packageName.lowercase().split('.')
            qs.any { it.length >= 3 && it.all { c -> c in 'a'..'z' || c in '0'..'9' } && it in segs }
        }
        ?: normed.map { it to qs.minOf { a -> editDistance(a, it.second) } }
            .filter { it.second <= 2 }
            .minByOrNull { it.second }?.first?.first
}

/**
 * 앱을 못 찾았을 때 AI에게 돌려줄 결과. 설치된 앱 이름을 같이 줘서
 * 사용자가 한글로 부른 이름(림버스 컴퍼니)을 영어 라벨(Limbus Company)로 스스로 다시 고르게 한다.
 */
fun appNotFound(query: String, apps: List<AppEntry>): String {
    val labels = apps.map { it.label.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    return "'$query'와 이름이 같은 앱을 못 찾음. 설치된 앱: ${labels.joinToString(", ")}. " +
        "이 중 같은 앱(한글/영어 표기 차이, 음성 인식 오타 포함)이 있으면 그 이름으로 바로 다시 호출할 것. " +
        "정말 없을 때만 사용자에게 설치돼 있지 않다고 말할 것"
}

internal fun editDistance(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val cur = IntArray(b.length + 1)
        cur[0] = i
        for (j in 1..b.length) {
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        prev = cur
    }
    return prev[b.length]
}
