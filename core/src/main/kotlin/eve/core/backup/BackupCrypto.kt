package eve.core.backup

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

open class BackupException(msg: String) : Exception(msg)
/** 코드가 틀린 것과 파일이 깨진 것은 구분할 수 없다. */
class BackupUnreadable : BackupException("복구 코드가 틀렸거나 백업이 손상됐어요.")
class BackupTooNew : BackupException("더 새로운 버전에서 만든 백업이에요. 앱을 먼저 업데이트하세요.")

/** 복구 코드에서 만든 키. 폰에는 이것만(키스토어로 잠가) 두고 코드는 남기지 않는다. */
class BackupKey(val secret: ByteArray, val salt: ByteArray, val iterations: Int) {
    fun encode(): String = Base64.getEncoder().let { "$iterations:${it.encodeToString(salt)}:${it.encodeToString(secret)}" }

    companion object {
        fun decode(s: String): BackupKey? = runCatching {
            val (n, salt, secret) = s.split(':')
            BackupKey(Base64.getDecoder().decode(secret), Base64.getDecoder().decode(salt), n.toInt())
        }.getOrNull()
    }
}

/**
 * 백업 암호화. 형식: "EVEB" · 버전(1) · 반복 횟수(4) · 소금(16) · nonce(12) · 암호문(gzip한 JSON).
 * 앞머리 전체를 GCM 추가 인증 데이터로 넣어 바꿔치기를 막는다.
 */
object BackupCrypto {
    const val VERSION = 1
    const val ITERATIONS = 600_000
    const val MAX_PLAIN = 20 * 1024 * 1024
    private val MAGIC = "EVEB".toByteArray(Charsets.US_ASCII)
    private val ITERATION_RANGE = 100_000..2_000_000
    private const val SALT = 16
    private const val NONCE = 12
    private const val HEADER = 4 + 1 + 4 + SALT + NONCE
    /** GCM 인증 값. 이보다 짧게 잘린 암호문은 자바 버전마다 다른 예외를 내서 미리 거른다. */
    private const val TAG = 16

    /** 일부러 느린 계산(폰에서 1초 안팎). 화면 스레드에서 부르지 않는다. */
    fun deriveKey(code: String, salt: ByteArray = randomBytes(SALT), iterations: Int = ITERATIONS): BackupKey {
        val spec = PBEKeySpec(code.toCharArray(), salt, iterations, 256)
        val secret = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return BackupKey(secret, salt, iterations)
    }

    fun seal(key: BackupKey, json: String): ByteArray {
        val header = ByteBuffer.allocate(HEADER).put(MAGIC).put(VERSION.toByte()).putInt(key.iterations)
            .put(key.salt).put(randomBytes(NONCE)).array()
        return header + cipher(Cipher.ENCRYPT_MODE, key, header).doFinal(gzip(json.toByteArray(Charsets.UTF_8)))
    }

    /** 푼 JSON과, 다음 백업에 이어 쓸 수 있는 키. */
    fun open(sealed: ByteArray, code: String): Pair<String, BackupKey> {
        if (sealed.size <= HEADER + TAG || !sealed.copyOf(4).contentEquals(MAGIC)) throw BackupUnreadable()
        if (sealed[4].toInt() != VERSION) throw if (sealed[4] > VERSION) BackupTooNew() else BackupUnreadable()
        val header = sealed.copyOf(HEADER)
        val iterations = ByteBuffer.wrap(header, 5, 4).int
        if (iterations !in ITERATION_RANGE) throw BackupUnreadable()
        val key = deriveKey(code, header.copyOfRange(9, 9 + SALT), iterations)
        val packed = try {
            cipher(Cipher.DECRYPT_MODE, key, header).doFinal(sealed, HEADER, sealed.size - HEADER)
        } catch (e: GeneralSecurityException) {
            throw BackupUnreadable()
        }
        return gunzip(packed) to key
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun cipher(mode: Int, key: BackupKey, header: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key.secret, "AES"), GCMParameterSpec(128, header, HEADER - NONCE, NONCE))
            updateAAD(header)
        }

    private fun gzip(b: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(b) } }.toByteArray()

    private fun gunzip(b: ByteArray): String {
        val out = ByteArrayOutputStream()
        try {
            GZIPInputStream(ByteArrayInputStream(b)).use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > MAX_PLAIN) throw BackupException("백업이 너무 커요.")
                    out.write(buf, 0, n)
                }
            }
        } catch (e: java.io.IOException) {
            throw BackupUnreadable()
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun randomBytes(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }
}
