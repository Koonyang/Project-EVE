package dev.eve.assistant

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone

/** 최서율 한 명만 있는 연락처. */
class FakeContacts : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, cols: Array<String>?, where: String?, args: Array<String>?, sort: String?): Cursor {
        val row = mapOf(Phone.DISPLAY_NAME to "최서율", Phone.NUMBER to "010-1111-2222")
        val out = MatrixCursor(cols!!)
        if (args == null || args[0].trim('%') in row.getValue(Phone.DISPLAY_NAME)) out.addRow(cols.map { row[it] })
        return out
    }
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}
