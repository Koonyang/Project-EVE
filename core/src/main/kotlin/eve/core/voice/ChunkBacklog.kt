package eve.core.voice

/**
 * 조용한 동안 특징 모델을 돌리지 않으려고 소리만 쌓아 두는 곳. 최근 [keep]청크만 남긴다.
 * 말소리가 나면 [drain]으로 밀린 청크를 꺼낸다. 각 청크 앞에는 바로 앞 소리 [context]샘플이 붙어 있어,
 * 청크마다 바로 처리한 것과 결과가 같다.
 */
class ChunkBacklog(private val keep: Int, private val context: Int) {
    private val pending = ArrayDeque<FloatArray>()
    private var prev = FloatArray(context)

    /** [chunk]는 [context]샘플 이상이어야 한다. 내용을 복사하므로 버퍼를 다시 써도 된다. */
    fun add(chunk: ShortArray) {
        val input = FloatArray(context + chunk.size)
        prev.copyInto(input)
        for (i in chunk.indices) input[context + i] = chunk[i].toFloat()
        prev = input.copyOfRange(chunk.size, input.size)
        pending.addLast(input)
        if (pending.size > keep) pending.removeFirst()
    }

    fun drain(): List<FloatArray> = pending.toList().also { pending.clear() }

    fun reset() {
        pending.clear()
        prev = FloatArray(context)
    }
}
