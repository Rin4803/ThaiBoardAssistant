package com.thaiboard.assistant.vision

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class PieceTemplate(
    val pieceCode: String,       // e.g. "wP", "bK", "wC", "bH"
    val fgVec: FloatArray,       // 256-dim L2-normalized background difference vector
    val edgeVec: FloatArray,     // 256-dim L2-normalized edge magnitude vector
    val fgMeanRgb: FloatArray,   // [R, G, B] 0..255
    val fgRatio: Float,
    val centerEdgeRatio: Float
)

class PieceTemplateStore(context: Context) {

    private val dir = File(context.filesDir, "piece_templates").apply { mkdirs() }

    fun loadTemplates(profileId: String): List<PieceTemplate> {
        val file = File(dir, "$profileId.json")
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            val out = ArrayList<PieceTemplate>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val fgArr = o.getJSONArray("fgVec")
                val edgeArr = o.getJSONArray("edgeVec")
                val rgbArr = o.getJSONArray("fgMeanRgb")
                val fgVec = FloatArray(fgArr.length()) { fgArr.getDouble(it).toFloat() }
                val edgeVec = FloatArray(edgeArr.length()) { edgeArr.getDouble(it).toFloat() }
                val rgb = FloatArray(3) { rgbArr.getDouble(it).toFloat() }
                out.add(
                    PieceTemplate(
                        pieceCode = o.getString("pieceCode"),
                        fgVec = fgVec,
                        edgeVec = edgeVec,
                        fgMeanRgb = rgb,
                        fgRatio = o.optDouble("fgRatio", 0.25).toFloat(),
                        centerEdgeRatio = o.optDouble("centerEdgeRatio", 1.0).toFloat()
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveTemplates(profileId: String, templates: List<PieceTemplate>) {
        val arr = JSONArray()
        for (t in templates) {
            val o = JSONObject()
            o.put("pieceCode", t.pieceCode)
            o.put("fgRatio", t.fgRatio.toDouble())
            o.put("centerEdgeRatio", t.centerEdgeRatio.toDouble())
            o.put("fgMeanRgb", JSONArray().apply {
                t.fgMeanRgb.forEach { put(it.toDouble()) }
            })
            o.put("fgVec", JSONArray().apply {
                t.fgVec.forEach { put(it.toDouble()) }
            })
            o.put("edgeVec", JSONArray().apply {
                t.edgeVec.forEach { put(it.toDouble()) }
            })
            arr.put(o)
        }
        File(dir, "$profileId.json").writeText(arr.toString())
    }

    fun appendTemplate(profileId: String, template: PieceTemplate, maxPerPieceCode: Int = 6): Int {
        val existing = loadTemplates(profileId).toMutableList()
        val sameCode = existing.filter { it.pieceCode == template.pieceCode }
        if (sameCode.size >= maxPerPieceCode) {
            val firstIdx = existing.indexOfFirst { it.pieceCode == template.pieceCode }
            if (firstIdx >= 0) existing.removeAt(firstIdx)
        }
        existing.add(template)
        saveTemplates(profileId, existing)
        return existing.size
    }

    fun clearTemplates(profileId: String) {
        val file = File(dir, "$profileId.json")
        if (file.exists()) file.delete()
    }
}
