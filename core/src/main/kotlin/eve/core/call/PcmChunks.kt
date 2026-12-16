package eve.core.call

/**
 * 긴 통화 PCM을 인식기가 다룰 만한 조각으로 나눈다. 목표 길이 근처에서 가장 조용한 곳을 자른다.
 * 반환: [start, end) 범위 목록.
 */
object PcmChunks {
    fun split(pcm: ShortArray, sampleRate: Int = 16000, minSec: Int = 15, maxSec: Int = 25): List<IntRange> {
        val out = mutableListOf<IntRange>()
        val min = minSec * sampleRate
        val max = maxSec * sampleRate
        val frame = sampleRate / 10
        var start = 0
        while (start < pcm.size) {
            if (pcm.size - start <= max) { out += start until pcm.size; break }
            var best = start + max
            var bestEnergy = Long.MAX_VALUE
            var p = start + min
            while (p + frame <= start + max) {
                var e = 0L
                for (i in p until p + frame) e += kotlin.math.abs(pcm[i].toInt())
                if (e < bestEnergy) { bestEnergy = e; best = p + frame / 2 }
                p += frame
            }
            out += start until best
            start = best
        }
        return out
    }
}
