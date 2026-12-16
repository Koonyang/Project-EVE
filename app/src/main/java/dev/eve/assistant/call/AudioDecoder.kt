package dev.eve.assistant.call

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/**
 * 녹음 파일을 16kHz 모노 PCM으로 메모리에만 푼다. 디스크에 중간 파일을 남기지 않는다.
 * maxSec까지만 읽는다. 실패하면 null.
 */
object AudioDecoder {
    const val RATE = 16000

    fun decode(context: Context, uri: Uri, maxSec: Int): ShortArray? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()
            var srcRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            val out = ShortGrow(maxSec * RATE)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var pos = 0.0 // 리샘플 위치(원본 프레임 단위)
            var srcIndex = 0L
            var prev = 0f
            while (!out.full) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = ex.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, ex.sampleTime, 0); ex.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    srcRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (o >= 0) {
                    val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val step = srcRate.toDouble() / RATE
                    while (buf.remaining() >= channels * (if (floatPcm) 4 else 2) && !out.full) {
                        var sum = 0f
                        repeat(channels) { sum += if (floatPcm) buf.float * 32767f else buf.short.toFloat() }
                        val cur = sum / channels
                        // 선형 보간 리샘플: 원본 [srcIndex-1, srcIndex] 사이에 놓이는 출력 표본을 만든다.
                        while (pos <= srcIndex && !out.full) {
                            val t = (pos - (srcIndex - 1)).toFloat().coerceIn(0f, 1f)
                            out.add((prev + (cur - prev) * t).toInt().coerceIn(-32768, 32767).toShort())
                            pos += step
                        }
                        prev = cur; srcIndex++
                    }
                    buf.clear()
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return out.toArray().takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            android.util.Log.w("AudioDecoder", "decode failed: ${e.javaClass.simpleName}")
            return null
        } finally {
            runCatching { codec?.stop() }; runCatching { codec?.release() }; runCatching { ex.release() }
        }
    }

    private class ShortGrow(private val cap: Int) {
        private var a = ShortArray(RATE * 60)
        private var n = 0
        val full get() = n >= cap
        fun add(s: Short) {
            if (n == a.size) { val b = a.copyOf(minOf(a.size * 2, cap)); a.fill(0); a = b }
            a[n++] = s
        }
        fun toArray(): ShortArray = a.copyOf(n).also { a.fill(0) }
    }
}
