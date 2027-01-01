package eve.core.compare

import eve.core.ChatClient
import eve.core.ChatMessage
import eve.core.ToolSpec
import eve.core.web.SearchHit
import eve.core.web.SearchKind
import eve.core.web.WebSearch

internal class FakeSearch(private val answer: (String) -> List<SearchHit>) : WebSearch {
    val queries: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    override suspend fun search(query: String, kind: SearchKind): List<SearchHit> { queries += query; return answer(query) }
}

/** [answer]는 보낸 글 전체와 몇 번째 호출인지(0부터)를 받는다. */
internal class FakeClient(private val answer: (String, Int) -> String?) : ChatClient {
    val sent = mutableListOf<String>()
    val tools = mutableListOf<List<ToolSpec>>()
    override suspend fun complete(messages: List<ChatMessage>, tools: List<ToolSpec>): ChatMessage {
        val all = messages.joinToString("\n") { it.content.orEmpty() }
        val n = synchronized(sent) { sent += all; this.tools += tools; sent.size - 1 }
        return ChatMessage("assistant", answer(all, n))
    }
}
