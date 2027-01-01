package eve.core.perk

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.Result
import com.google.zxing.ResultMetadataType
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import kotlinx.serialization.Serializable

/** 바코드 하나. [format]은 ZXing의 이름(CODE_128, QR_CODE…). 번호는 AI나 로그로 보내지 않는다. */
@Serializable
data class Barcode(val format: String, val text: String) {
    /** 실수로 로그나 답에 섞여도 번호가 드러나지 않게. */
    override fun toString() = "Barcode($format)"

    val flat: Boolean get() = runCatching { BarcodeFormat.valueOf(format) }.getOrNull() in FLAT

    /** 바코드 아래에 적을 번호. 네 자리씩 띄운다. 글이 길거나 QR이면 null. */
    val label: String? get() = text.filter { it.code in 32..126 }
        .takeIf { flat && it.isNotEmpty() }?.let { t -> if (t.all(Char::isDigit)) t.chunked(4).joinToString(" ") else t }

    companion object {
        internal val FLAT = setOf(
            BarcodeFormat.CODE_128, BarcodeFormat.CODE_39, BarcodeFormat.CODE_93, BarcodeFormat.CODABAR,
            BarcodeFormat.ITF, BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E,
        )
    }
}

/** 그릴 바코드. dark[y * width + x]가 검은 칸. 막대 바코드는 height가 1. */
class BarcodeGrid(val width: Int, val height: Int, val dark: BooleanArray)

object Barcodes {
    private val FORMATS = Barcode.FLAT + setOf(BarcodeFormat.QR_CODE, BarcodeFormat.PDF_417, BarcodeFormat.AZTEC)
    /** GS1-128의 구분 문자. ZXing이 읽을 때와 그릴 때 다른 글자를 쓴다. */
    private const val FNC1 = '\u00f1'
    private const val MAX_TEXT = 1000

    /**
     * 그림(ARGB)에서 바코드를 찾는다. 여러 개면 계산대에서 주로 찍는 막대 바코드부터, 인터넷 주소가 든 QR은 맨 뒤.
     * 다시 그렸을 때 같은 값으로 읽히지 않는 것은 버린다.
     */
    fun read(argb: IntArray, width: Int, height: Int): Barcode? = readAll(argb, width, height).firstOrNull()

    /** [read]와 같은 순서로 모두. */
    fun readAll(argb: IntArray, width: Int, height: Int): List<Barcode> = find(RGBLuminanceSource(width, height, argb))
        .mapNotNull { r -> toBarcode(r)?.let { it to size(r) } }
        .filter { (b, _) -> survives(b) }
        .sortedWith(compareBy<Pair<Barcode, Float>> { (b, _) -> rank(b) }.thenByDescending { it.second })
        .map { it.first }

    /** 손으로 친 번호. 검사 숫자까지 맞는 13자리는 EAN, 나머지는 CODE 128. */
    fun typed(input: String): Barcode? {
        val t = input.filterNot { it.isWhitespace() || it == '-' }
        if (t.length !in 4..80 || t.any { it.code !in 33..126 }) return null
        return Barcode(if (t.length == 13 && t.all(Char::isDigit) && eanOk(t)) "EAN_13" else "CODE_128", t).takeIf(::survives)
    }

    /** 가장자리 여백 없이 칸 단위로. 그릴 수 없으면 null. */
    fun grid(b: Barcode): BarcodeGrid? = runCatching {
        val m = MultiFormatWriter().encode(b.text, BarcodeFormat.valueOf(b.format), 1, 1,
            mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.CHARACTER_SET to "UTF-8"))
        val h = if (b.flat) 1 else m.height
        BarcodeGrid(m.width, h, BooleanArray(m.width * h) { m[it % m.width, it / m.width] })
    }.getOrNull()

    private fun hints(gs1: Boolean) = buildMap<DecodeHintType, Any> {
        put(DecodeHintType.POSSIBLE_FORMATS, FORMATS.toList())
        put(DecodeHintType.TRY_HARDER, true)
        if (gs1) put(DecodeHintType.ASSUME_GS1, true)
    }

    private fun find(source: LuminanceSource, gs1: Boolean = false): List<Result> {
        val reader = MultiFormatReader().apply { setHints(hints(gs1)) }
        // MultiFormatReader.decode는 힌트를 지우므로 넘겨줄 때도 같이 준다.
        fun scan(s: LuminanceSource) = runCatching {
            GenericMultipleBarcodeReader(reader).decodeMultiple(BinaryBitmap(HybridBinarizer(s)), hints(gs1)).toList()
        }.getOrDefault(emptyList())
        val found = scan(source).ifEmpty { scan(source.invert()) } // 어두운 화면의 흰 바코드
        if (gs1 || found.none { it.resultMetadata?.get(ResultMetadataType.SYMBOLOGY_IDENTIFIER) == "]C1" }) return found
        return find(source, gs1 = true).ifEmpty { found }
    }

    private fun toBarcode(r: Result): Barcode? {
        val gs1 = r.barcodeFormat == BarcodeFormat.CODE_128 && r.text.startsWith("]C1")
        val text = if (gs1) FNC1 + r.text.removePrefix("]C1").replace('\u001d', FNC1) else r.text
        return Barcode(r.barcodeFormat.name, text).takeIf { text.isNotEmpty() && text.length <= MAX_TEXT }
    }

    private fun size(r: Result): Float {
        val p = r.resultPoints.orEmpty().filterNotNull()
        if (p.isEmpty()) return 0f
        return (p.maxOf { it.x } - p.minOf { it.x }) + (p.maxOf { it.y } - p.minOf { it.y })
    }

    private fun rank(b: Barcode) = when {
        b.flat -> 0
        Regex("^(https?://|www\\.)", RegexOption.IGNORE_CASE).containsMatchIn(b.text) -> 2
        else -> 1
    }

    /** 그려서 다시 읽어 본다. 계산대에서 다른 번호로 찍히는 일이 없게. */
    private fun survives(b: Barcode): Boolean {
        val g = grid(b) ?: return false
        val k = 4
        val pad = 12 * k
        val rows = if (b.flat) 40 * k else g.height * k
        val w = g.width * k + pad * 2
        val h = rows + pad * 2
        val px = IntArray(w * h) { i ->
            val x = (i % w - pad).floorDiv(k)
            val y = if (b.flat) (if (i / w - pad in 0 until rows) 0 else -1) else (i / w - pad).floorDiv(k)
            if (x in 0 until g.width && y in 0 until g.height && g.dark[y * g.width + x]) 0xFF000000.toInt() else -1
        }
        val again = find(RGBLuminanceSource(w, h, px)).mapNotNull(::toBarcode)
        // UPC-A는 0으로 시작하는 EAN-13과 막대가 똑같다.
        return again.any { it.text == b.text || (b.format == "EAN_13" && it.format == "UPC_A" && "0${it.text}" == b.text) }
    }

    private fun eanOk(t: String): Boolean {
        val sum = t.dropLast(1).mapIndexed { i, c -> (c - '0') * if (i % 2 == 0) 1 else 3 }.sum()
        return (10 - sum % 10) % 10 == t.last() - '0'
    }
}
