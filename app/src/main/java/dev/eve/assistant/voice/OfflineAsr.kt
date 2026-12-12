package dev.eve.assistant.voice

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import eve.core.OpenAiChatClient
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream

/**
 * 기기 내 음성 인식: SenseVoice(한국어 포함, int8). 앱이 직접 녹음한 걸 그대로 인식하므로
 * 구글 인식기처럼 넘긴 녹음을 무시하거나 마이크를 늦게 열어 첫마디를 자르는 일이 없다.
 * 모델(다운로드 약 165MB, 설치 후 약 240MB)은 설정에서 받는다. 메모리엔 호출된 대화 동안만 올린다.
 * 2025-09-09 판은 한국어에 중국어가 섞여 나와 2024-07-17 판을 쓴다.
 */
object OfflineAsr {
    private const val NAME = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17"
    private const val URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$NAME.tar.bz2"
    private val FILES = listOf("model.int8.onnx", "tokens.txt")

    private fun dir(context: Context) = File(context.filesDir, "sensevoice")

    fun isInstalled(context: Context) = FILES.all { File(dir(context), it).let { f -> f.exists() && f.length() > 0 } }

    fun delete(context: Context) {
        release()
        dir(context).deleteRecursively()
    }

    /** 받아서 풀기. onProgress: 0..100(다운로드 기준). */
    suspend fun install(context: Context, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        if (isInstalled(context)) return@withContext
        val target = dir(context)
        val tmpDir = File(context.filesDir, "sensevoice.part").apply { deleteRecursively(); mkdirs() }
        val archive = File(context.cacheDir, "$NAME.tar.bz2")
        try {
            OpenAiChatClient.DEFAULT_HTTP.newCall(Request.Builder().url(URL).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("음성 인식 모델 다운로드 실패 (${resp.code})")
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
            if (!FILES.all { File(tmpDir, it).exists() }) throw IOException("음성 인식 모델 파일이 빠져 있어요")
            target.deleteRecursively()
            if (!tmpDir.renameTo(target)) throw IOException("음성 인식 모델 저장 실패")
        } finally {
            archive.delete()
            tmpDir.deleteRecursively()
        }
    }

    @Volatile private var recognizer: OfflineRecognizer? = null

    @Synchronized
    private fun engine(context: Context): OfflineRecognizer = recognizer ?: run {
        val d = dir(context).absolutePath
        OfflineRecognizer(
            config = OfflineRecognizerConfig(
                modelConfig = OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = "$d/model.int8.onnx",
                        language = "ko",
                        useInverseTextNormalization = true,
                    ),
                    tokens = "$d/tokens.txt",
                    numThreads = 2,
                ),
            ),
        ).also { recognizer = it }
    }

    /** 모델을 미리 불러 둔다(설치돼 있을 때만). */
    suspend fun warmUp(context: Context) {
        if (!isInstalled(context)) return
        withContext(Dispatchers.Default) { runCatching { engine(context) } }
    }

    /** 16kHz 모노 PCM을 글자로. 못 알아들으면 null. 무거우니 메인 스레드 밖에서 돌린다. */
    suspend fun recognize(context: Context, pcm: ShortArray): String? = withContext(Dispatchers.Default) {
        // 인식 도중 release()로 모델이 내려가지 않게 같은 잠금 안에서 돈다.
        runCatching { synchronized(this@OfflineAsr) {
            val r = engine(context)
            val stream = r.createStream()
            try {
                stream.acceptWaveform(pcm.toUnitFloats(), SAMPLE_RATE)
                r.decode(stream)
                r.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        } }.onFailure { Log.w("OfflineAsr", "recognize failed", it) }
            .getOrNull()
            ?.takeIf { t -> t.any { it.isLetterOrDigit() } }
    }

    /** 모델을 메모리에서 내린다. 인식·로딩 중이면 끝날 때까지 기다리니 메인 스레드에서 부르지 말 것. */
    @Synchronized
    fun release() {
        recognizer?.release()
        recognizer = null
    }
}
