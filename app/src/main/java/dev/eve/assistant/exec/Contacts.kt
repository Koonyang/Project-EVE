package dev.eve.assistant.exec

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import eve.core.SimilarContacts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 연락처 조회. */
class Contacts(private val context: Context) {
    suspend fun find(name: String): String = withContext(Dispatchers.IO) {
        val cols = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        val found = linkedSetOf<String>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, cols,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$name%"),
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
        )?.use { c ->
            while (c.moveToNext() && found.size < 5) {
                found += "${c.getString(0)}: ${c.getString(1).filter { it.isDigit() || it == '+' }}"
            }
        }
        if (found.isEmpty()) SimilarContacts.notFound(name, allNames()) else found.joinToString("\n")
    }

    private fun allNames(): List<String> {
        val col = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
        return context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(col), null, null, null)
            ?.use { c -> generateSequence { if (c.moveToNext()) c.getString(0).orEmpty() else null }.toList() }.orEmpty()
    }

    /** 번호에 해당하는 연락처 이름이 있으면 "이름 (번호)" 형태로. */
    suspend fun describe(number: String): String = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext number
        }
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        val name = try {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (e: Exception) {
            null
        }
        if (name == null) number else "$name ($number)"
    }

    /** 번호가 즐겨찾기(별표) 연락처인지. */
    suspend fun isFavorite(number: String): Boolean = withContext(Dispatchers.IO) {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return@withContext false
        }
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        try {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.STARRED), null, null, null)
                ?.use { c -> generateSequence { if (c.moveToNext()) c.getInt(0) else null }.any { it == 1 } } ?: false
        } catch (e: Exception) {
            false
        }
    }
}
