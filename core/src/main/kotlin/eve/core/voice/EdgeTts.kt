package eve.core.voice

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * Edge 브라우저 '소리내어 읽기'가 쓰는 MS 뉴럴 음성(무료, 키 없음).
 * 공식 API가 아니라 막힐 수 있다 — 실패하면 호출자가 다른 엔진으로 넘어간다.
 * 프로토콜은 파이썬 edge-tts 7.4.2를 따랐다.
 */
object EdgeTts {
    const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val CHROMIUM_FULL = "143.0.3650.75"
    private const val CHROMIUM_MAJOR = "143"
    private const val GEC_VERSION = "2-$CHROMIUM_FULL"
    private const val WSS =
        "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken=$TRUSTED_CLIENT_TOKEN"
    private const val WIN_EPOCH = 11644473600L

    /** 서버 시각과 폰 시각 차이(403이 오면 Date 헤더로 보정). */
    @Volatile var clockSkewSeconds = 0L

    /** "ko-KR-SunHiNeural" → 서비스가 받는 긴 이름. */
    fun voiceName(short: String): String {
        val m = Regex("^([a-z]{2,})-([A-Z]{2,})-(.+Neural)$").matchEntire(short) ?: return short
        val (lang, region, name) = m.destructured
        return "Microsoft Server Speech Text to Speech Voice ($lang-$region, $name)"
    }

    fun escapeXml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    fun ssml(text: String, voice: String, ratePercent: Int = 0): String {
        val rate = if (ratePercent >= 0) "+$ratePercent%" else "$ratePercent%"
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>" +
            "<voice name='${voiceName(voice)}'>" +
            "<prosody pitch='+0Hz' rate='$rate' volume='+0%'>" +
            escapeXml(text) +
            "</prosody></voice></speak>"
    }

    private fun jsDate(nowMs: Long): String =
        SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(nowMs))

    fun configMessage(nowMs: Long): String =
        "X-Timestamp:${jsDate(nowMs)}\r\n" +
            "Content-Type:application/json; charset=utf-8\r\n" +
            "Path:speech.config\r\n\r\n" +
            "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{" +
            "\"sentenceBoundaryEnabled\":\"true\",\"wordBoundaryEnabled\":\"false\"}," +
            "\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n"

    fun ssmlMessage(requestId: String, nowMs: Long, ssml: String): String =
        "X-RequestId:$requestId\r\n" +
            "Content-Type:application/ssml+xml\r\n" +
            "X-Timestamp:${jsDate(nowMs)}Z\r\n" + // Z는 Edge 버그를 그대로 따라함
            "Path:ssml\r\n\r\n" + ssml

    /** 텍스트 프레임의 Path 헤더. */
    fun textPath(msg: String): String? {
        val head = msg.substringBefore("\r\n\r\n")
        return head.split("\r\n").firstOrNull { it.startsWith("Path:") }?.removePrefix("Path:")?.trim()
    }

    /** 바이너리 프레임: 앞 2바이트 = 헤더 길이(빅엔디언). 오디오면 본문, 아니면 null. */
    fun binaryAudio(frame: ByteArray): ByteArray? {
        if (frame.size < 2) return null
        val headerLen = ((frame[0].toInt() and 0xFF) shl 8) or (frame[1].toInt() and 0xFF)
        if (headerLen + 2 > frame.size) return null
        val header = String(frame, 2, headerLen, Charsets.UTF_8)
        if (header.lines().none { it.trim() == "Path:audio" }) return null
        return frame.copyOfRange(2 + headerLen, frame.size)
    }

    fun secMsGec(unixSeconds: Long = System.currentTimeMillis() / 1000 + clockSkewSeconds): String {
        var t = unixSeconds + WIN_EPOCH
        t -= t % 300
        val data = "${t * 10_000_000L}$TRUSTED_CLIENT_TOKEN".toByteArray(Charsets.US_ASCII)
        return GecToken.of(data)
    }

    private fun connectId() = UUID.randomUUID().toString().replace("-", "")

    private fun muid(): String {
        val b = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        return b.joinToString("") { "%02X".format(it) }
    }

    /** text를 mp3(24kHz)로 합성. 실패 시 IOException. */
    suspend fun synthesize(
        http: OkHttpClient,
        text: String,
        voice: String,
        ratePercent: Int = 0,
        timeoutMs: Long = 15_000,
    ): ByteArray = try {
        synthOnce(http, text, voice, ratePercent, timeoutMs)
    } catch (e: SkewException) {
        clockSkewSeconds += e.skew
        synthOnce(http, text, voice, ratePercent, timeoutMs)
    }

    private class SkewException(val skew: Long) : IOException("clock skew")

    private suspend fun synthOnce(
        http: OkHttpClient, text: String, voice: String, ratePercent: Int, timeoutMs: Long,
    ): ByteArray = withTimeout(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            val url = "$WSS&ConnectionId=${connectId()}&Sec-MS-GEC=${secMsGec()}&Sec-MS-GEC-Version=$GEC_VERSION"
            val req = Request.Builder().url(url)
                .header("Pragma", "no-cache")
                .header("Cache-Control", "no-cache")
                .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                        "Chrome/$CHROMIUM_MAJOR.0.0.0 Safari/537.36 Edg/$CHROMIUM_MAJOR.0.0.0",
                )
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "muid=${muid()};")
                .build()
            val audio = ByteArrayOutputStream()
            val ws = http.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val now = System.currentTimeMillis()
                    webSocket.send(configMessage(now))
                    webSocket.send(ssmlMessage(connectId(), now, ssml(text, voice, ratePercent)))
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (textPath(text) == "turn.end") {
                        webSocket.close(1000, null)
                        if (cont.isActive) {
                            if (audio.size() > 0) cont.resume(audio.toByteArray())
                            else cont.resumeWithException(IOException("Edge TTS: 오디오 없음"))
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    binaryAudio(bytes.toByteArray())?.let { audio.write(it) }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!cont.isActive) return
                    val serverMs = response?.takeIf { it.code == 403 }?.headers?.getDate("Date")?.time
                    if (serverMs != null) {
                        cont.resumeWithException(SkewException((serverMs - System.currentTimeMillis()) / 1000 - clockSkewSeconds))
                    } else {
                        cont.resumeWithException(IOException("Edge TTS 실패: ${response?.code ?: t.message}", t))
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (cont.isActive) cont.resumeWithException(IOException("Edge TTS: 연결 종료($code)"))
                }
            })
            cont.invokeOnCancellation { ws.cancel() }
        }
    }
}

/** Sec-MS-GEC v2 토큰("<CS64 16hex>-<SHA256 64hex>"). edge-tts drm.py를 그대로 옮김. */
internal object GecToken {
    private val SHA_INITIAL = intArrayOf(
        0x6A09E667, 0xBB67AE85.toInt(), 0x3C6EF372, 0xA54FF53A.toInt(),
        0x510E527F, 0x9B05688C.toInt(), 0x1F83D9AB, 0x5BE0CD19,
    )
    private val SHA_STATE = intArrayOf(
        0xFD9FBEA2.toInt(), 0x91243CE7.toInt(), 0xBE499094.toInt(), 0xCD2E1E0A.toInt(),
        0x6C006F49, 0x04BD35AB, 0xFEB0A7E4.toInt(), 0x03EFFBD2,
    )
    private val SHA_SCHEDULE = longArrayOf(
        0xEB24BF9E, 0x1558691F, 0xA0C09EE2, 0x0CFA32BA, 0xA622EE8C, 0xD1DD9491, 0xC0DD25A0,
        0xF9E70AB6, 0xF0C31573, 0x7058CE4E, 0x7188E606, 0x00E5AB33, 0xD258B060, 0x72766564,
    ).map { it.toInt() }.toIntArray()
    private val K = longArrayOf(
        0x428A2F98, 0x71374491, 0xB5C0FBCF, 0xE9B5DBA5, 0x3956C25B, 0x59F111F1, 0x923F82A4, 0xAB1C5ED5,
        0xD807AA98, 0x12835B01, 0x243185BE, 0x550C7DC3, 0x72BE5D74, 0x80DEB1FE, 0x9BDC06A7, 0xC19BF174,
        0xE49B69C1, 0xEFBE4786, 0x0FC19DC6, 0x240CA1CC, 0x2DE92C6F, 0x4A7484AA, 0x5CB0A9DC, 0x76F988DA,
        0x983E5152, 0xA831C66D, 0xB00327C8, 0xBF597FC7, 0xC6E00BF3, 0xD5A79147, 0x06CA6351, 0x14292967,
        0x27B70A85, 0x2E1B2138, 0x4D2C6DFC, 0x53380D13, 0x650A7354, 0x766A0ABB, 0x81C2C92E, 0x92722C85,
        0xA2BFE8A1, 0xA81A664B, 0xC24B8B70, 0xC76C51A3, 0xD192E819, 0xD6990624, 0xF40E3585, 0x106AA070,
        0x19A4C116, 0x1E376C08, 0x2748774C, 0x34B0BCB5, 0x391C0CB3, 0x4ED8AA4A, 0x5B9CCA4F, 0x682E6FF3,
        0x748F82EE, 0x78A5636F, 0x84C87814, 0x8CC70208, 0x90BEFFFA, 0xA4506CEB, 0xBEF9A3F7, 0xC67178F2,
    ).map { it.toInt() }.toIntArray()
    private const val ADJ = 0xC9DC06A7.toInt()
    private val K_BLOCK = K.copyOf().also { it[14] = ADJ }
    private const val SIGMA0_ADJ = 0x059C0B80
    private const val SIGMA1_ADJ = 0x000B92C0
    private val CS64_COEF = longArrayOf(
        0xE82E91B1, 0x44DE24C6, 0x3BEB65BC, 0xC89C5933, 0x8D1EC211, 0x314EF5D5, 0xE92491B1,
        0xF0A5B9D5, 0x06064CF3, 0xDA79FA60, 0xBED20560, 0x89F9C9F8, 0x35FA38C6, 0xCB49E3C6,
    ).map { it.toInt() }.toIntArray()
    private val CS64_OFF = longArrayOf(
        0xB32700D0, 0x88DFF51D, 0x29514038, 0xB328CBDF, 0xD405B4D5, 0x26E55F3C, 0x607801C6,
        0x82B2C1FB, 0xFA51A3DA, 0x207CC464, 0x3C3C74F3, 0xD2D14B61, 0xBB04A2C1, 0xC5626167,
    ).map { it.toInt() }.toIntArray()
    private const val CS64_FACTOR = 0x82893933.toInt()
    private const val CS64_ADJ0 = 0xF2F90B1A.toInt()
    private const val CS64_ADJ1 = 0x0B1A0000

    private fun rotr(x: Int, n: Int) = Integer.rotateRight(x, n)
    private fun rol16(x: Int) = Integer.rotateLeft(x, 16)
    private fun s0(v: Int) = rotr(v, 7) xor rotr(v, 18) xor (v ushr 3)
    private fun s1(v: Int) = rotr(v, 17) xor rotr(v, 19) xor (v ushr 10)

    private fun expand(w: IntArray, first: Int) {
        for (i in first until 64) w[i] = s1(w[i - 2]) + w[i - 7] + s0(w[i - 15]) + w[i - 16]
    }

    private fun rounds(state: IntArray, w: IntArray, first: Int): IntArray {
        var (a, b, c, d) = state
        var e = state[4]; var f = state[5]; var g = state[6]; var h = state[7]
        val k = if (first == 14) K_BLOCK else K
        for (i in first until 64) {
            val t1 = h + (rotr(e, 6) xor rotr(e, 11) xor rotr(e, 25)) + (g xor (e and (f xor g))) + k[i] + w[i]
            val t2 = (rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22)) + ((a and b) or (c and (a or b)))
            h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
        }
        return intArrayOf(a, b, c, d, e, f, g, h)
    }

    private fun be(data: ByteArray, from: Int, len: Int): Int {
        var v = 0
        for (i in 0 until len) v = (v shl 8) or (data[from + i].toInt() and 0xFF)
        return v
    }

    private fun shaInit(d: ByteArray): IntArray {
        val w = IntArray(64)
        w[14] = be(d, 0, 3)
        w[15] = be(d, 3, 4)
        for (i in 16 until 30) {
            var v = SHA_SCHEDULE[i - 16]
            if (i - 2 >= 14) v += if (i == 16) s1(w[i - 2]) xor SIGMA1_ADJ else s1(w[i - 2])
            if (i - 7 >= 14) v += w[i - 7]
            if (i - 15 >= 14) v += if (i == 29) s0(w[i - 15]) xor SIGMA0_ADJ else s0(w[i - 15])
            w[i] = v
        }
        w[30] = s1(w[28]) + w[23] + s0(w[15]) + w[14] + ADJ - K[14]
        expand(w, 31)
        val r = rounds(SHA_STATE, w, 14)
        return IntArray(8) { SHA_INITIAL[it] + r[it] }
    }

    private fun sha(data: ByteArray): ByteArray {
        val length = 57 + data.size
        val zeros = Math.floorMod(55 - length, 64)
        val padded = ByteArray(data.size - 7 + 1 + zeros + 8)
        System.arraycopy(data, 7, padded, 0, data.size - 7)
        padded[data.size - 7] = 0x80.toByte()
        val bits = length.toLong() * 8
        for (i in 0 until 8) padded[padded.size - 1 - i] = (bits ushr (8 * i)).toByte()
        var state = shaInit(data.copyOfRange(0, 7))
        var off = 0
        while (off < padded.size) {
            val w = IntArray(64)
            for (i in 0 until 16) w[i] = be(padded, off + i * 4, 4)
            expand(w, 16)
            val r = rounds(state, w, 0)
            state = IntArray(8) { state[it] + r[it] }
            off += 64
        }
        val out = ByteArray(32)
        for (i in 0 until 8) for (j in 0 until 4) out[i * 4 + j] = (state[i] ushr (24 - 8 * j)).toByte()
        return out
    }

    private fun le(b: ByteArray, from: Int): Int =
        (b[from].toInt() and 0xFF) or ((b[from + 1].toInt() and 0xFF) shl 8) or
            ((b[from + 2].toInt() and 0xFF) shl 16) or ((b[from + 3].toInt() and 0xFF) shl 24)

    private fun cs64(data: ByteArray, digest: ByteArray): Pair<Int, Int> {
        val keyA = le(digest, 0) or 1
        val keyB = le(digest, 4) or 1
        val factors = intArrayOf(keyA * CS64_FACTOR, keyB * CS64_FACTOR)
        val terms = ArrayList<Int>()
        val offsets = ArrayList<Int>()
        for (i in CS64_COEF.indices) { terms += CS64_COEF[i] * factors[i % 2]; offsets += CS64_OFF[i] }
        // b"\x00" + data, 4바이트 LE 워드, 짝수 개가 되도록 0 패딩
        val src = byteArrayOf(0) + data
        val padded = src + ByteArray(Math.floorMod(-src.size, 4))
        val words = ArrayList<Int>()
        for (i in padded.indices step 4) words += le(padded, i)
        if (words.size % 2 == 1) words += 0
        for ((i, word) in words.withIndex()) {
            var term = word * (if (i % 2 == 0) keyA else keyB)
            var offset = rol16(word) * (if (i % 2 == 0) 0xEF0569FB.toInt() else 0xC31713DB.toInt())
            if (i == 0) { term += CS64_ADJ0 * factors[0]; offset += CS64_ADJ1 }
            terms += term; offsets += offset
        }
        var swapAcc = 0; var swapLast = 0; var state = 0; var acc = 0
        var i = 0
        while (i < terms.size) {
            val x = terms[i]; val y = terms[i + 1]
            var t = rol16(offsets[i] + x)
            var q = t * 0x76F50F34
            swapAcc += rol16(q) * 0xC3EFEA97.toInt() + q
            t = rol16(offsets[i + 1] + y)
            q = t * 0x1881CE3C
            swapLast = rol16(q) * 0x35BD1EC9 + q
            swapAcc += swapLast
            state = state * keyA + x
            state = rol16(state) * 0xCF98B111.toInt()
            state = rol16(state) * 0x87085B9F.toInt()
            state = rol16(state) * 0x12CEB96D
            state = rol16(state) * 0x257E1D83
            acc += state
            t = state * keyB + y
            t = rol16(t) * 0xA27416F5.toInt()
            t = rol16(t) * 0xD38396FF.toInt()
            state = rol16(rol16(t) * 0x7C932B89) * 0xBFA49F69.toInt()
            acc += state
            i += 2
        }
        return (swapLast xor state) to (swapAcc xor acc)
    }

    fun of(data: ByteArray): String {
        val digest = sha(data)
        val (c0, c1) = cs64(data, digest)
        val csBytes = ByteArray(8)
        for (j in 0 until 4) { csBytes[j] = (c0 ushr (8 * j)).toByte(); csBytes[4 + j] = (c1 ushr (8 * j)).toByte() }
        fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it) }
        return "${hex(csBytes)}-${hex(digest)}"
    }
}
