package eve.core.voice

import eve.core.stripWakeName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/**
 * [work]를 하는 동안 [watch]가 무언가 잡으면 [work]를 취소하고 그것을 돌려준다. [work]가 먼저 끝나면 null.
 * [watch]가 null을 주거나 실패하면(마이크가 닫힘, 모델 오류) 없는 셈 치고 [work]를 끝까지 한다.
 */
suspend fun <T : Any> doUntil(watch: suspend () -> T?, work: suspend () -> Unit): T? = coroutineScope {
    val working = launch { work() }
    val watching = async {
        try {
            watch()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
    val caught = select<T?> {
        working.onJoin { null }
        watching.onAwait { it }
    }
    if (caught == null) working.join() else working.cancel()
    watching.cancel()
    caught
}

/**
 * 빌레가 말하는 중에 끼어든 말에서 마지막으로 이름을 부른 뒤만 남긴다. 앞부분은 빌레 자신의 목소리가 섞인 것이다.
 * 이름이 안 들리면 null, 이름만 부르고 말이 없으면 [Heard.text]가 빈 글이다.
 */
fun Heard.afterName(name: String): Heard? {
    fun cut(s: String): String? = s.lastIndexOf(name).takeIf { it >= 0 }?.let { stripWakeName(s.substring(it), name) }
    val said = cut(text) ?: return null
    return Heard(said, others.mapNotNull(::cut).filter { it.isNotEmpty() && it != said }.distinct())
}

private val HUSH = Regex("(이제|알았어|알겠어|됐어|응|어|좀|야)*(그만|그만해|그만하자|그만말해|됐어|멈춰|스톱|조용|조용히|조용히해|시끄러워|쉿)(줘|봐|라|요|좀)*")

/** 말을 끊고 한 말이 "그만"뿐인지. "알람 그만"처럼 다른 일을 시키는 말은 아니다. */
fun wantsQuiet(text: String): Boolean = HUSH.matches(text.filter { it.isLetterOrDigit() })
