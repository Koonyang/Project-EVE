package dev.eve.assistant.voice

import android.content.Context
import eve.core.OpenAiChatClient
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

object ModelStore {
    private const val SPEAKER_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/" +
            "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx"

    fun speakerModel(context: Context) = File(context.filesDir, "speaker.onnx")

    /** 화자 모델이 없으면 내려받는다. onProgress: 0..100. */
    suspend fun ensureSpeakerModel(context: Context, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val target = speakerModel(context)
        if (target.exists() && target.length() > 1_000_000) return@withContext target
        val tmp = File(context.filesDir, "speaker.onnx.part")
        OpenAiChatClient.DEFAULT_HTTP.newCall(Request.Builder().url(SPEAKER_URL).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("모델 다운로드 실패 (${resp.code})")
            val body = resp.body ?: throw IOException("빈 응답")
            val total = body.contentLength()
            body.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done * 100 / total).toInt())
                    }
                }
            }
        }
        if (!tmp.renameTo(target)) throw IOException("모델 저장 실패")
        target
    }
}
