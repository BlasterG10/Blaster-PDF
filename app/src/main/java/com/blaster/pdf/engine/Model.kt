package com.blaster.pdf.engine

import android.graphics.RectF
import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Ancho de referencia (en "px" virtuales) para las coordenadas de dispositivo. */
const val REF_W = 1000

/** Un objeto de la página tal como lo describe PDFium. */
data class PObj(
    val index: Int,
    val type: Int,
    /** Rectángulo en coordenadas de referencia (ancho = REF_W). */
    val rect: RectF,
    /** Rectángulo en coordenadas de página: left, bottom, right, top (puntos). */
    val pageRect: RectF,
    val matrix: FloatArray,
    val text: String = "",
    val fontKey: String = "",
    val fontName: String = "",
    val family: String = "",
    val flags: Int = 0,
    val weight: Int = 400,
    val italicAngle: Int = 0,
    val embedded: Boolean = false,
    val size: Float = 0f,
    val argb: Long = 0xFF000000,
    val renderMode: Int = 0,
) {
    val scale: Float get() = sqrt(abs(matrix[0] * matrix[3] - matrix[1] * matrix[2])).takeIf { it > 0 } ?: 1f
    val effSize: Float get() = size * scale
    val isRotated: Boolean get() = abs(matrix[1]) > 0.01f || abs(matrix[2]) > 0.01f
    val cleanFontName: String get() = cleanFont(fontName)
}

fun cleanFont(name: String): String {
    val plus = name.indexOf('+')
    return if (plus in 1..7) name.substring(plus + 1) else name
}

/** Un bloque editable: una línea de texto (uno o varios objetos) o una imagen. */
data class Block(
    val id: Int,
    val objs: List<PObj>,
    val rect: RectF,
    val text: String,
) {
    val first: PObj get() = objs.first()
    val isText: Boolean get() = first.type == PdfNative.OBJ_TEXT
    val isImage: Boolean get() = first.type == PdfNative.OBJ_IMAGE
    val indices: IntArray get() = objs.map { it.index }.toIntArray()
    val hasUnicode: Boolean get() = text.isNotBlank()
}

fun parseObjects(json: String): List<PObj> {
    val arr = JSONArray(json)
    val out = ArrayList<PObj>(arr.length())
    for (k in 0 until arr.length()) {
        val o = arr.getJSONObject(k)
        val r = o.getJSONArray("r")
        val pr = o.getJSONArray("pr")
        val m = o.getJSONArray("m")
        out += PObj(
            index = o.getInt("i"),
            type = o.getInt("t"),
            rect = RectF(r.getDouble(0).toFloat(), r.getDouble(1).toFloat(), r.getDouble(2).toFloat(), r.getDouble(3).toFloat()),
            pageRect = RectF(pr.getDouble(0).toFloat(), pr.getDouble(1).toFloat(), pr.getDouble(2).toFloat(), pr.getDouble(3).toFloat()),
            matrix = FloatArray(6) { m.getDouble(it).toFloat() },
            text = o.optString("txt", ""),
            fontKey = o.optString("fk", ""),
            fontName = o.optString("fn", ""),
            family = o.optString("fam", ""),
            flags = o.optDouble("fl", 0.0).toInt(),
            weight = o.optDouble("w", 400.0).toInt(),
            italicAngle = o.optDouble("it", 0.0).toInt(),
            embedded = o.optDouble("emb", 0.0) > 0.5,
            size = o.optDouble("sz", 0.0).toFloat(),
            argb = o.optDouble("col", 4278190080.0).toLong(),
            renderMode = o.optDouble("rm", 0.0).toInt(),
        )
    }
    return out
}

/** Junta los objetos de texto que forman una misma línea. */
fun groupBlocks(objs: List<PObj>): List<Block> {
    val out = ArrayList<Block>()
    var cur = ArrayList<PObj>()

    fun flush() {
        val visible = cur.filter { it.text.isNotBlank() || it.text.isEmpty() }
        if (cur.isNotEmpty() && visible.isNotEmpty()) {
            val sb = StringBuilder()
            var prev: PObj? = null
            for (o in cur) {
                if (prev != null) {
                    val gap = o.pageRect.left - prev.pageRect.right
                    if (gap > 0.18f * o.effSize && !sb.endsWith(" ") && !o.text.startsWith(" ")) sb.append(' ')
                }
                sb.append(o.text)
                prev = o
            }
            val rect = RectF(cur[0].rect)
            cur.drop(1).forEach { rect.union(it.rect) }
            out += Block(out.size, cur.toList(), rect, sb.toString().trimEnd())
        }
        cur = ArrayList()
    }

    for (o in objs) {
        when (o.type) {
            PdfNative.OBJ_TEXT -> {
                if (o.renderMode == 3) continue // texto invisible (capa OCR)
                val last = cur.lastOrNull()
                if (last != null && sameLine(last, o)) cur += o else {
                    flush()
                    cur += o
                }
            }
            PdfNative.OBJ_IMAGE -> {
                flush()
                if (o.rect.width() > 4 && o.rect.height() > 4) out += Block(out.size, listOf(o), RectF(o.rect), "")
            }
            else -> flush()
        }
    }
    flush()
    return out
}

private fun sameLine(a: PObj, b: PObj): Boolean {
    if (a.isRotated || b.isRotated) return false
    if (a.fontKey != b.fontKey) return false
    val s = max(a.effSize, b.effSize)
    if (s <= 0f) return false
    if (abs(a.effSize - b.effSize) > 0.05f * s) return false
    if (abs(a.matrix[5] - b.matrix[5]) > 0.25f * s) return false
    val gap = b.pageRect.left - a.pageRect.right
    return gap > -0.3f * s && gap < 1.2f * s && b.pageRect.left > min(a.pageRect.left, a.pageRect.right) - 0.1f * s
}
