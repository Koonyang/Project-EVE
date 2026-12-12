package dev.eve.assistant.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import eve.core.OpenAiChatClient
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/**
 * 오프라인 음성: Supertonic 3(한국어 포함 31개 언어, 기기 안에서 합성). 모델 약 145MB는 설정에서 받는다.
 * 화자 0~4 여성, 5~9 남성.
 */
object OfflineVoice {
    private const val NAME = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
    private const val URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$NAME.tar.bz2"
    private val FILES = listOf(
        "duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx",
        "vocoder.int8.onnx", "tts.json", "unicode_indexer.bin", "voice.bin",
    )
    const val FEMALE_SID = 0
    const val MALE_SID = 6

    private fun dir(context: Context) = File(context.filesDir, "supertonic")

    fun isInstalled(context: Context) = FILES.all { File(dir(context), it).let { f -> f.exists() && f.length() > 0 } }

    fun delete(context: Context) {
        release()
        dir(context).deleteRecursively()
    }

    /** 받아서 풀기. onProgress: 0..100(다운로드 기준). */
    suspend fun install(context: Context, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        if (isInstalled(context)) return@withContext
        val target = dir(context)
        val tmpDir = File(context.filesDir, "supertonic.part").apply { deleteRecursively(); mkdirs() }
        val archive = File(context.cacheDir, "$NAME.tar.bz2")
        try {
            OpenAiChatClient.DEFAULT_HTTP.newCall(Request.Builder().url(URL).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("음성 모델 다운로드 실패 (${resp.code})")
                val body = resp.body ?: throw IOException("빈 응답")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    archive.outputStream().use { out ->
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
            TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered())).use { tar ->
                while (true) {
                    val e = tar.nextEntry ?: break
                    val name = e.name.substringAfterLast('/')
                    if (e.isDirectory || name !in FILES) continue
                    File(tmpDir, name).outputStream().use { tar.copyTo(it) }
                }
            }
            if (!FILES.all { File(tmpDir, it).exists() }) throw IOException("음성 모델 파일이 빠져 있어요")
            target.deleteRecursively()
            if (!tmpDir.renameTo(target)) throw IOException("음성 모델 저장 실패")
        } finally {
            archive.delete()
            tmpDir.deleteRecursively()
        }
    }

    @Volatile private var tts: OfflineTts? = null

    @Synchronized
    private fun engine(context: Context): OfflineTts = tts ?: run {
        val d = dir(context).absolutePath
        OfflineTts(
            config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        durationPredictor = "$d/duration_predictor.int8.onnx",
                        textEncoder = "$d/text_encoder.int8.onnx",
                        vectorEstimator = "$d/vector_estimator.int8.onnx",
                        vocoder = "$d/vocoder.int8.onnx",
                        ttsJson = "$d/tts.json",
                        unicodeIndexer = "$d/unicode_indexer.bin",
                        voiceStyle = "$d/voice.bin",
                    ),
                    numThreads = 2,
                ),
            ),
        ).also { tts = it }
    }

    fun sampleRate(context: Context) = engine(context).sampleRate()

    /**
     * 합성하면서 조각마다 onSamples로 넘긴다. onSamples가 false를 돌려주면 멈춘다.
     * 무거운 작업이니 IO/Default 스레드에서 부를 것.
     */
    fun generate(context: Context, text: String, male: Boolean, onSamples: (FloatArray) -> Boolean) {
        val cfg = GenerationConfig(
            sid = if (male) MALE_SID else FEMALE_SID,
            speed = 1.05f,
            numSteps = 8,
            extra = mapOf("lang" to "ko"),
        )
        engine(context).generateWithConfigAndCallback(text, cfg) { if (onSamples(it)) 1 else 0 }
    }

    @Synchronized
    fun release() {
        tts?.release()
        tts = null
    }
}
