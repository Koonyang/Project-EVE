package dev.eve.assistant.voice

import android.content.Context
import java.io.File
import org.json.JSONArray

/** 등록한 호출어 템플릿·화자 특징 저장(filesDir JSON). */
object Enrollment {
    private fun wakeFile(c: Context) = File(c.filesDir, "wake_templates.json")
    private fun speakerFile(c: Context) = File(c.filesDir, "speaker_embedding.json")

    fun saveWake(context: Context, templates: List<FloatArray>) =
        wakeFile(context).writeText(JSONArray(templates.map { toJson(it) }).toString())

    fun loadWake(context: Context): List<FloatArray> {
        val f = wakeFile(context)
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        return List(arr.length()) { fromJson(arr.getJSONArray(it)) }
    }

    fun saveSpeaker(context: Context, emb: FloatArray) = speakerFile(context).writeText(toJson(emb).toString())

    fun loadSpeaker(context: Context): FloatArray? {
        val f = speakerFile(context)
        return if (f.exists()) fromJson(JSONArray(f.readText())) else null
    }

    fun isComplete(context: Context) = loadWake(context).isNotEmpty() && loadSpeaker(context) != null &&
        ModelStore.speakerModel(context).exists()

    private fun toJson(v: FloatArray) = JSONArray().apply { v.forEach { put(it.toDouble()) } }
    private fun fromJson(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }
}
