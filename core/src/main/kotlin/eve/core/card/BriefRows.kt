package eve.core.card

/** 브리핑과 게임 상태 글([eve.core.brief.BriefText], [eve.core.game.GenshinText], [eve.core.game.SilverText])을 그림으로 그릴 줄로 나눈다. 모르는 줄은 글 그대로 둔다. */
internal object BriefRows {
    private val GAUGE = Regex("^(?:(?:원신|실버 팰리스) )?(레진|기력) (\\d+)/(\\d+) · (.+)$")
    private val DAILY = Regex("^일퀘 (\\d+)/(\\d+) 함(?:, (.+))?$")
    private val SEEN = Regex("^.+에 본 값 기준$")
    private val DAY = Regex("^(\\d+월 \\d+일 .요일)(?: · (\\S+°) · (.+))?$")
    private val SECTION = Regex("^(일정|혜택|지출) {2}(.+)$")
    private val EVENT = Regex("^(종일|진행 중|\\d+:\\d\\d) (.+?)(?: \\((\\d+:\\d\\d 출발)\\))?$")
    private val PERK = Regex("^(.+) (오늘까지|내일까지|(?:\\d+년 )?\\d+월 \\d+일까지)$")
    private val SPENT = Regex("^(어제|이번 달) (.+)$")

    fun of(lines: List<String>): List<BarRow> {
        val rows = mutableListOf<BarRow>()
        var section: BarMark? = null
        for (line in lines) {
            val start = SECTION.find(line)?.destructured
            if (start != null) {
                section = when (start.component1()) { "일정" -> BarMark.EVENT; "혜택" -> BarMark.PERK; else -> BarMark.SPEND }
                val made = item(section, start.component2())
                rows += listOf(made.first().copy(mark = section)) + made.drop(1)
            } else if (section != null && line.startsWith('\u3000')) rows += item(section, line.trim())
            else {
                val last = rows.lastOrNull()
                if (SEEN.matches(line) && last?.share != null) rows[rows.lastIndex] = last.copy(note = listOfNotNull(last.note, line).joinToString(" · "))
                else rows += gauge(line) ?: day(line) ?: BarRow(line)
            }
        }
        return rows
    }

    private fun gauge(line: String): BarRow? {
        DAILY.find(line)?.destructured?.let { (n, max, more) -> return BarRow("일퀘", "$n/$max", share(n, max), more.ifEmpty { null }) }
        val (what, n, max, full) = GAUGE.find(line)?.destructured ?: return null
        val genshin = what == "레진"
        return BarRow(if (genshin) "원신 레진" else "실버 팰리스 기력", "$n/$max", share(n, max), full, if (genshin) BarMark.GENSHIN else BarMark.SILVER)
    }

    private fun share(n: String, max: String) = (n.toFloat() / max.toFloat().coerceAtLeast(1f)).coerceAtMost(1f)

    private fun day(line: String): BarRow? {
        val (day, degrees, sky) = DAY.find(line)?.destructured ?: return null
        if (degrees.isEmpty()) return BarRow(day)
        val mark = when {
            "눈" in sky -> BarMark.SNOW
            sky.substringBefore(',').endsWith("비") -> BarMark.RAIN
            sky == "안개" -> BarMark.FOG
            sky == "흐림" -> BarMark.CLOUD
            sky == "구름 조금" -> BarMark.PARTLY
            else -> BarMark.SUN
        }
        return BarRow(degrees, day, note = sky, mark = mark)
    }

    private fun item(section: BarMark, text: String): List<BarRow> = when (section) {
        BarMark.EVENT -> listOf(EVENT.find(text)?.destructured?.let { (time, title, go) -> BarRow(title, time, note = go.ifEmpty { null }) } ?: BarRow(text))
        BarMark.PERK -> listOf(PERK.find(text)?.destructured?.let { (name, until) -> BarRow(name, until) } ?: BarRow(text))
        else -> text.split(" · ").map { s -> SPENT.find(s)?.destructured?.let { (label, sum) -> BarRow(label, sum) } ?: BarRow(s) }
    }
}
