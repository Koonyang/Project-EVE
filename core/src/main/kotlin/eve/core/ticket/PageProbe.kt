package eve.core.ticket

import eve.core.EveJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.jsonPrimitive

/** 예매 페이지를 열어 본 순간의 모습. 표 감시를 만들기 전 폰 시험용이며, 시험이 끝나면 지운다. */
@Serializable
data class PageShot(
    val url: String = "",
    val title: String = "",
    val text: String = "",
    val html: String = "",
    /** 화면 밖에서 연 창이면 hidden일 수 있다. */
    val visibility: String = "",
    val userAgent: String = "",
    val forms: List<String> = emptyList(),
    val requests: List<String> = emptyList(),
)

enum class ProbeVerdict(val label: String) {
    OK("화면 열림"), BLOCKED("막힘"), EMPTY("빈 화면"), FAILED("못 엶")
}

object PageProbe {
    /** 스타일·그림은 표보다 훨씬 커서 뺀다. 비밀번호·이름·연락처처럼 사람이 적는 칸은 값을 담지 않는다. */
    const val JS = """(function(){
var cut=function(s,n){return String(s||'').slice(0,n)};
var forms=[].slice.call(document.forms).slice(0,20).map(function(f){
 return cut(f.method,10)+' '+cut(f.getAttribute('action'),300)+' '+[].slice.call(f.elements).slice(0,80).map(function(e){
  var shown=e.type==='hidden'||e.tagName==='SELECT';
  return (e.name||e.id||'?')+(shown?'='+cut(e.value,80):'('+e.type+')')}).join('&')});
var req=performance.getEntriesByType('resource').filter(function(r){
 return r.initiatorType==='xmlhttprequest'||r.initiatorType==='fetch'||r.initiatorType==='iframe'}).map(function(r){return cut(r.name,300)}).slice(-80);
var doc=document.documentElement.cloneNode(true);
[].slice.call(doc.querySelectorAll('style,svg,link,noscript')).forEach(function(e){e.remove()});
[].slice.call(doc.querySelectorAll('script')).forEach(function(e){if(e.text.length>20000)e.remove()});
return JSON.stringify({url:location.href,title:document.title,text:cut(document.body&&document.body.innerText,60000),
 html:cut(doc.outerHTML,1500000),visibility:document.visibilityState,userAgent:navigator.userAgent,forms:forms,requests:req})})()"""

    /** evaluateJavascript가 준 값(문자열을 한 번 더 감싼 JSON)을 푼다. */
    fun parse(raw: String?): PageShot? = runCatching {
        EveJson.decodeFromString(PageShot.serializer(), EveJson.parseToJsonElement(raw!!).jsonPrimitive.content)
    }.getOrNull()

    private val BLOCK = Regex("request blocked|access denied|forbidden|captcha|보안\\s?문자|비정상적인 (접근|접속)|접(근|속)이 (차단|제한)|자동화된", RegexOption.IGNORE_CASE)
    private const val SHORT = 1500
    private const val EMPTY = 30

    /** 긴 화면에 섞인 안내 문구를 막힌 것으로 보지 않도록, 문구는 짧은 화면에서만 본다. */
    fun judge(shot: PageShot?, status: Int?, error: String?): ProbeVerdict = when {
        status == 403 || status == 429 -> ProbeVerdict.BLOCKED
        shot != null && shot.text.length < SHORT && BLOCK.containsMatchIn(shot.title + "\n" + shot.text) -> ProbeVerdict.BLOCKED
        error != null || shot == null || (status != null && status >= 400) -> ProbeVerdict.FAILED
        shot.text.trim().length < EMPTY -> ProbeVerdict.EMPTY
        else -> ProbeVerdict.OK
    }

    private val SESSION = Regex("(jsessionid|sessionid|session_id|token|_csrf)(=|%3D)[^\"'&?\\s<>;]+", RegexOption.IGNORE_CASE)
    private val PHONE = Regex("01[016789][- ]?\\d{3,4}[- ]?\\d{4}")

    /** 접속 표와 전화번호를 가린다. */
    fun scrub(s: String): String = s.replace(SESSION, "$1=…").replace(PHONE, "010-****-****")

    fun summary(label: String, at: String, shot: PageShot?, verdict: ProbeVerdict): String =
        "$at $label: ${verdict.label}" + (shot?.let { " · 글 ${it.text.length}자" } ?: "")

    fun entry(label: String, at: String, shot: PageShot?, status: Int?, error: String?): String = scrub(buildString {
        appendLine("######## " + summary(label, at, shot, judge(shot, status, error)))
        appendLine("상태: ${status ?: "-"} 오류: ${error ?: "-"}")
        if (shot == null) return@buildString
        appendLine("주소: ${shot.url}")
        appendLine("제목: ${shot.title}")
        appendLine("보임: ${shot.visibility}")
        appendLine("브라우저: ${shot.userAgent}")
        appendLine("== 입력 양식")
        shot.forms.forEach(::appendLine)
        appendLine("== 불러온 주소")
        shot.requests.forEach(::appendLine)
        appendLine("== 글")
        appendLine(shot.text)
        appendLine("== HTML")
        appendLine(shot.html)
    })
}
