package dev.eve.assistant.data

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 큰 글을 암호화한다. 첫 줄은 키스토어로 잠근 새 키, 나머지는 그 키로 암호화한 글이다.
 * 키스토어는 큰 데이터를 느리게 처리해서 키만 맡긴다.
 */
internal fun SecureSettings.sealLong(text: String): String {
    val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
    val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
    return seal(b64(key)) + "\n" + b64(iv + cipher(Cipher.ENCRYPT_MODE, key, iv).doFinal(text.toByteArray()))
}

/** 깨졌으면 던진다. */
internal fun SecureSettings.unsealLong(stored: String): String {
    val (sealedKey, body) = stored.split('\n', limit = 2)
    val key = Base64.decode(unseal(sealedKey)!!, Base64.NO_WRAP)
    val bytes = Base64.decode(body, Base64.NO_WRAP)
    return String(cipher(Cipher.DECRYPT_MODE, key, bytes.copyOf(12)).doFinal(bytes, 12, bytes.size - 12))
}

private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
private fun cipher(mode: Int, key: ByteArray, iv: ByteArray) =
    Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }
