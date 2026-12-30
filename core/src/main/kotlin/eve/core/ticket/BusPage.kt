package eve.core.ticket

import eve.core.EveJson
import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive

/** 시간표 한 줄. seats가 null이면 남은 자리를 못 읽은 것이다(매진은 0). */
data class BusRow(val time: String, val seats: Int?)

/** 한 번 확인한 결과. 못 본 것을 "자리 없음"으로 넘기지 않으려고 나눈다. */
sealed interface BusCheck {
    /** from/to: 사이트에 적힌 터미널 이름. */
    data class Seen(val from: String, val to: String, val rows: List<BusRow>) : BusCheck
    /** 터미널 이름을 하나로 못 정했다. */
    data class WhichTerminal(val spoken: String, val names: List<String>) : BusCheck
    data object Blocked : BusCheck
    data class Failed(val why: String) : BusCheck
}

/** 버스타고 모바일 화면에서 사람이 하듯 터미널·날짜를 고르고 조회한 뒤 시간표를 읽는다. */
object BusPage {
    const val URL = "https://m.bustago.or.kr:444/"
    const val READY = "!!(document.querySelector('#s_area')&&window.jQuery&&document.readyState==='complete')"
    const val RESULT = "window.__villeOut||null"

    fun script(from: String, to: String, date: LocalDate): String =
        "(function(FROM,TO,DAY){$BODY})(${JsonPrimitive(from)},${JsonPrimitive(to)},'$date')"

    // 목록을 열면 새 목록이 오기 전까지 지난 목록이 잠깐 보인다. __old는 그것을 읽지 않으려는 표시다.
    private const val BODY = """
if(window.__villeOut!==undefined)return; window.__villeOut=null;
var out={step:'start',rows:[],names:[],notice:''};
var q=function(s){return document.querySelector(s)}, all=function(s){return [].slice.call(document.querySelectorAll(s))};
var seen=function(e){return !!e&&e.getClientRects().length>0}, txt=function(e){return e?(e.textContent||'').replace(/\s+/g,' ').trim():''};
var norm=function(s){return s.replace(/[^0-9A-Za-z가-힣]/g,'').toLowerCase()};
var sleep=function(ms){return new Promise(function(r){setTimeout(r,ms)})};
var notice=function(){var b=q('#id_div_layer_popup_btn_one_ok'); if(seen(b)){out.notice=txt(b.closest('.layerPop')).slice(0,300); b.click(); return true} return false};
var until=async function(f,ms){var end=Date.now()+ms; while(Date.now()<end){notice(); var v=f(); if(v)return v; await sleep(200)} return null};
var items=function(){return all('#detailsLisContent li[onclick*=selectTerminal]')};
var fresh=function(){var l=items().filter(function(e){return seen(e)&&!e.__old}); return l.length?l:null};
var pick=async function(button,want,step){
 out.step=step; var l=await until(fresh,1500);
 if(!l){items().forEach(function(e){e.__old=true}); q(button).click(); l=await until(fresh,8000)||items().filter(seen)}
 if(!l||!l.length)throw 'list';
 await sleep(400); l=fresh()||l;
 var name=function(e){return txt(e.querySelector('[name=terminal]'))}, w=norm(want);
 var hit=l.filter(function(e){return norm(name(e))===w}); if(!hit.length)hit=l.filter(function(e){return norm(name(e)).indexOf(w)>=0});
 if(hit.length!==1){out.asked=want; out.names=l.map(name); throw 'name'}
 var got=name(hit[0]); items().forEach(function(e){e.__old=true}); hit[0].click();
 if(!await until(function(){return norm(txt(q(button)))===norm(got)},5000))throw 'select';
 await sleep(400); return got};
(async function(){
 try{
  items().forEach(function(e){e.__old=true}); await until(function(){return false},600);
  var a=await pick('#s_area',FROM,'from'), z=await pick('#e_area',TO,'to');
  out.step='date'; var day=function(){return txt(q('#departure_day a.day')).indexOf(DAY)===0}, v=DAY.replace(/-/g,'');
  if(!day()){
   var b=function(){return all('#departure_day button[value="'+v+'"],#departure_day li[value="'+v+'"]').filter(seen)[0]};
   if(!b())q('#departure_day a.day').click();
   var e=await until(b,3000); if(!e)throw 'day';
   e.click(); if(!await until(day,3000))throw 'day'}
  await sleep(400); out.step='search'; out.notice=''; q('#bus_allocate').click();
  var rows=function(){var r=all('.allocateList li').filter(seen); return r.length?r:null};
  var r=await until(function(){return rows()||(out.notice&&!seen(q('#list'))?[]:null)},10000)||[];
  await sleep(500); r=rows()||r;
  out.listed=seen(q('#list')); out.from=txt(q('#dep_terminal')); out.to=txt(q('#arr_terminal'));
  out.day=(q('#days')||document.body).getAttribute('aria-label')||'';
  out.rows=r.map(function(e){var b=e.querySelector('button[aria-label]'); return {time:txt(e.querySelector('.time h1')),seat:txt(e.querySelector('.seat')),label:b?b.getAttribute('aria-label'):''}});
  if(out.listed&&(norm(out.from)!==norm(a)||norm(out.to)!==norm(z)))throw 'route';
  out.step='done';
 }catch(x){out.error=String(x)}
 window.__villeOut=JSON.stringify(out);
})();"""

    @Serializable
    private data class Raw(
        val step: String = "", val error: String? = null, val asked: String = "", val names: List<String> = emptyList(),
        val notice: String = "", val listed: Boolean = false, val from: String = "", val to: String = "", val day: String = "",
        val rows: List<RawRow> = emptyList(),
    )
    @Serializable
    private data class RawRow(val time: String = "", val seat: String = "", val label: String = "")

    private val DAY = Regex("(\\d{4})년\\s*(\\d{1,2})월\\s*(\\d{1,2})일")
    private val TIME = Regex("^([01]?\\d|2[0-3]):([0-5]\\d)$")
    private val SEATS = Regex("(\\d+)\\s*석")
    private val SOLD_OUT = Regex("매진|마감")

    private val STEPS = mapOf("from" to "출발지 고르기", "to" to "도착지 고르기", "date" to "날짜 고르기", "search" to "조회")

    /** [RESULT]가 준 값을 읽는다. 고른 날짜와 화면에 나온 날짜가 다르면 믿지 않는다. */
    fun read(result: String?, date: LocalDate): BusCheck {
        val raw = runCatching {
            EveJson.decodeFromString(Raw.serializer(), EveJson.parseToJsonElement(result!!).jsonPrimitive.content)
        }.getOrNull() ?: return BusCheck.Failed("조회가 제때 끝나지 않음")
        if (raw.error == "name") return BusCheck.WhichTerminal(raw.asked, raw.names)
        if (raw.error != null || raw.step != "done") return BusCheck.Failed("${STEPS[raw.step] ?: "화면 열기"}에서 막힘")
        if (!raw.listed) return BusCheck.Failed(raw.notice.ifBlank { "시간표가 안 뜸" }.take(80))
        val shown = DAY.find(raw.day)?.destructured?.let { (y, m, d) -> LocalDate.of(y.toInt(), m.toInt(), d.toInt()) }
        if (shown != date) return BusCheck.Failed("다른 날짜가 조회됨")
        val rows = raw.rows.mapNotNull { r ->
            val t = TIME.find(r.time) ?: return@mapNotNull null
            BusRow(t.groupValues[1].padStart(2, '0') + ":" + t.groupValues[2], seats(r.seat) ?: seats(r.label))
        }
        if (raw.rows.isNotEmpty() && rows.none { it.seats != null }) return BusCheck.Failed("남은 자리를 못 읽음")
        return BusCheck.Seen(raw.from, raw.to, rows)
    }

    private fun seats(s: String): Int? = SEATS.find(s)?.groupValues?.get(1)?.toIntOrNull() ?: 0.takeIf { SOLD_OUT.containsMatchIn(s) }
}
