package eve.core.backup

import java.security.SecureRandom

/** 백업을 여는 복구 코드. Crockford Base32 24자(120비트). 서버에도 폰에도 저장하지 않는다. */
object RecoveryCode {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val LENGTH = 24

    fun generate(random: SecureRandom = SecureRandom()): String =
        String(CharArray(LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })

    /** 읽기 쉽게 4자씩 끊는다. */
    fun format(code: String): String = code.chunked(4).joinToString("-")

    /** 공백·하이픈·대소문자는 무시하고 헷갈리는 글자는 바로잡는다. 표에 없는 글자가 남으면 null. */
    fun clean(input: String): String? {
        val s = input.filterNot { it.isWhitespace() || it == '-' }.uppercase()
            .replace('O', '0').replace('I', '1').replace('L', '1')
        return s.takeIf { t -> t.all { it in ALPHABET } }
    }

    /** 길이까지 맞는 코드만. */
    fun parse(input: String): String? = clean(input)?.takeIf { it.length == LENGTH }

    /** 코드를 정말 적어 뒀는지 마지막 4자로 확인한다. */
    fun endsWith(code: String, typed: String): Boolean = clean(typed)?.let { it.length == 4 && code.endsWith(it) } == true
}
