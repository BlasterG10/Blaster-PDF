package com.blaster.pdf.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.RectF
import android.util.SizeF
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Hilo único para PDFium. */
val PdfThread = Executors.newSingleThreadExecutor { r -> Thread(r, "pdfium").apply { isDaemon = true } }
    .asCoroutineDispatcher()

class PasswordException : Exception("Este PDF tiene contraseña")
class OpenException(code: Int) : Exception("No se pudo abrir el PDF (error $code)")

/** Cómo se va a escribir un texto editado. */
sealed class FontPlan {
    abstract val label: String
    abstract val exactLook: Boolean

    /** Se usa la fuente que trae el PDF (aspecto idéntico). */
    data class Original(val name: String) : FontPlan() {
        override val label get() = "Fuente original: $name"
        override val exactLook get() = true
    }

    /** La fuente que trae el PDF es completa: se vuelve a incrustar. */
    data class Extracted(val name: String, val fontKey: String, val data: ByteArray) : FontPlan() {
        override val label get() = "Fuente original (completa): $name"
        override val exactLook get() = true
    }

    /** Fuente desde archivo: la misma fuente (exact) o una gemela métrica. */
    data class FromFile(val entry: FontEntry, val exact: Boolean, val forPdfName: String, val missingFromOriginal: Set<Char>) : FontPlan() {
        override val label get() = if (exact) "Misma fuente desde ${sourceName(entry.source)}: ${entry.label}" else "Fuente gemela: ${entry.label} (en lugar de $forPdfName)"
        override val exactLook get() = exact
    }
}

fun sourceName(s: FontSource) = when (s) {
    FontSource.USER -> "tus fuentes"
    FontSource.SYSTEM -> "el sistema"
    FontSource.BUNDLED -> "la app"
}

class PdfDoc private constructor(
    private val ctx: Context,
    val fonts: FontResolver,
    private var handle: Long,
    private val password: String?,
) {
    private val pages = LinkedHashMap<Int, Long>(16, 0.75f, true)
    private val loadedFonts = HashMap<String, Long>()
    private val undoFiles = ArrayList<File>()
    private val redoFiles = ArrayList<File>()
    private val undoDir = File(ctx.cacheDir, "undo").apply { mkdirs() }
    private var seen: HashMap<String, MutableSet<Char>>? = null
    private val extractedOk = HashMap<String, ByteArray?>()

    var pageCount: Int = 0
        private set
    var sizes: List<SizeF> = emptyList()
        private set

    val canUndo get() = undoFiles.isNotEmpty()
    val canRedo get() = redoFiles.isNotEmpty()

    companion object {
        suspend fun open(ctx: Context, fonts: FontResolver, file: File, password: String?): PdfDoc = withContext(PdfThread) {
            PdfNative // inicializa la librería
            val h = PdfNative.nOpen(file.absolutePath, password)
            if (h == 0L) {
                val err = PdfNative.nLastError()
                if (err == PdfNative.ERR_PASSWORD) throw PasswordException()
                throw OpenException(err)
            }
            PdfDoc(ctx, fonts, h, password).also { it.refreshInfo() }
        }

        /** Crea un PDF con una imagen por página. */
        suspend fun createFromImages(ctx: Context, bitmaps: List<Bitmap>, out: File): Boolean = withContext(PdfThread) {
            PdfNative
            val doc = PdfNative.nCreate()
            if (doc == 0L) return@withContext false
            try {
                bitmaps.forEachIndexed { i, bmp ->
                    val w = 595f
                    val h = w * bmp.height / bmp.width
                    PdfNative.nNewPage(doc, i, w, h)
                    val page = PdfNative.nLoadPage(doc, i)
                    PdfNative.nInsertImage(doc, page, bmp, 0f, 0f, w, h)
                    PdfNative.nClosePage(page)
                }
                PdfNative.nSave(doc, out.absolutePath)
            } finally {
                PdfNative.nClose(doc)
            }
        }

        /** Crea un PDF en blanco de una página A4. */
        suspend fun createBlank(out: File): Boolean = withContext(PdfThread) {
            PdfNative
            val doc = PdfNative.nCreate()
            PdfNative.nNewPage(doc, 0, 595f, 842f)
            val ok = PdfNative.nSave(doc, out.absolutePath)
            PdfNative.nClose(doc)
            ok
        }
    }

    private fun refreshInfo() {
        pageCount = PdfNative.nPageCount(handle)
        sizes = (0 until pageCount).map {
            val s = PdfNative.nPageSize(handle, it)
            SizeF(max(1f, s[0]), max(1f, s[1]))
        }
    }

    private fun page(i: Int): Long {
        pages[i]?.let { return it }
        val p = PdfNative.nLoadPage(handle, i)
        pages[i] = p
        while (pages.size > 12) {
            val eldest = pages.entries.first()
            PdfNative.nClosePage(eldest.value)
            pages.remove(eldest.key)
        }
        return p
    }

    private fun closePages() {
        pages.values.forEach { PdfNative.nClosePage(it) }
        pages.clear()
    }

    private fun closeFonts() {
        // Las fuentes cargadas pertenecen al documento; solo olvidamos los identificadores.
        loadedFonts.clear()
    }

    fun refHeight(i: Int): Int = (REF_W * sizes[i].height / sizes[i].width).roundToInt().coerceAtLeast(1)

    suspend fun close() = withContext(PdfThread) {
        closePages()
        closeFonts()
        if (handle != 0L) PdfNative.nClose(handle)
        handle = 0
        undoFiles.forEach { it.delete() }
        redoFiles.forEach { it.delete() }
    }

    // ---------------- lectura ----------------
    suspend fun render(i: Int, widthPx: Int): Bitmap? = withContext(PdfThread) {
        if (handle == 0L || i !in 0 until pageCount) return@withContext null
        val w = widthPx.coerceIn(16, 4096)
        val h = (w * sizes[i].height / sizes[i].width).roundToInt().coerceIn(16, 8192)
        val bmp = try { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) } catch (_: OutOfMemoryError) { return@withContext null }
        if (!PdfNative.nRender(page(i), bmp)) return@withContext null
        bmp
    }

    suspend fun blocks(i: Int): List<Block> = withContext(PdfThread) {
        if (handle == 0L || i !in 0 until pageCount) return@withContext emptyList()
        groupBlocks(parseObjects(PdfNative.nObjects(page(i), REF_W, refHeight(i))))
    }

    suspend fun search(query: String, matchCase: Boolean = false): Map<Int, List<RectF>> = withContext(PdfThread) {
        val out = LinkedHashMap<Int, List<RectF>>()
        for (i in 0 until pageCount) {
            val arr = PdfNative.nSearch(page(i), query, matchCase, REF_W, refHeight(i))
            if (arr.isNotEmpty()) out[i] = (arr.indices step 4).map { RectF(arr[it], arr[it + 1], arr[it + 2], arr[it + 3]) }
        }
        out
    }

    suspend fun pageText(i: Int): String = withContext(PdfThread) { PdfNative.nPageText(page(i)) }

    /** Convierte un punto de referencia (0..REF_W) a coordenadas de página. */
    suspend fun toPage(i: Int, x: Float, y: Float): FloatArray = withContext(PdfThread) {
        PdfNative.nDeviceToPage(page(i), REF_W, refHeight(i), x, y)
    }

    // ---------------- fuentes ----------------
    /** Letras que existen en cada fuente del documento (sirve para saber qué glifos tiene el subconjunto). */
    private fun ensureSeen(): Map<String, Set<Char>> {
        seen?.let { return it }
        val map = HashMap<String, MutableSet<Char>>()
        for (i in 0 until pageCount) {
            val p = page(i)
            for (o in parseObjects(PdfNative.nObjects(p, 10, 10))) {
                if (o.type != PdfNative.OBJ_TEXT || o.fontKey.isEmpty()) continue
                map.getOrPut(o.fontKey) { HashSet() }.addAll(o.text.toList())
            }
        }
        seen = map
        return map
    }

    data class DocFont(val name: String, val embedded: Boolean, val chars: Int, val replacement: String, val exact: Boolean)

    /** Lista de fuentes que usa el documento y con qué se reemplazarían si faltan letras. */
    suspend fun fontsUsed(): List<DocFont> = withContext(PdfThread) {
        val firstObj = LinkedHashMap<String, PObj>()
        for (i in 0 until pageCount) {
            for (o in parseObjects(PdfNative.nObjects(page(i), 10, 10))) {
                if (o.type == PdfNative.OBJ_TEXT && o.fontKey.isNotEmpty()) firstObj.putIfAbsent(o.fontKey, o)
            }
        }
        val seenMap = ensureSeen()
        firstObj.map { (key, o) ->
            val m = fonts.find(o)
            DocFont(
                o.cleanFontName.ifBlank { o.family.ifBlank { "(sin nombre)" } }, o.embedded,
                seenMap[key]?.size ?: 0, m?.entry?.label ?: "—", m?.exact == true,
            )
        }.distinctBy { it.name + it.embedded }
    }

    suspend fun prepareFonts() = withContext(PdfThread) { ensureSeen(); Unit }

    private fun extractedFontCovering(page: Int, o: PObj, text: String): ByteArray? {
        val cached = extractedOk[o.fontKey]
        val data = if (extractedOk.containsKey(o.fontKey)) cached else {
            val d = PdfNative.nFontData(page(page), o.index)
            val ok = d != null && d.size > 12 && isSfnt(d)
            extractedOk[o.fontKey] = if (ok) d else null
            if (ok) d else null
        } ?: return null
        val f = File(ctx.cacheDir, "fx_${o.fontKey.hashCode()}.ttf")
        if (!f.exists()) f.writeBytes(data)
        return if (fonts.missingChars(f, text).isEmpty()) data else null
    }

    private fun isSfnt(d: ByteArray): Boolean {
        val tag = ((d[0].toInt() and 0xFF) shl 24) or ((d[1].toInt() and 0xFF) shl 16) or ((d[2].toInt() and 0xFF) shl 8) or (d[3].toInt() and 0xFF)
        return tag == 0x00010000 || tag == 0x74727565 // TrueType ('true')
    }

    /** Decide con qué fuente se escribe [text] para el bloque [b] de la página [pageIdx]. */
    suspend fun planFont(pageIdx: Int, b: Block, text: String, forced: FontEntry? = null): FontPlan = withContext(PdfThread) {
        val o = b.first
        val name = o.cleanFontName.ifBlank { o.family.ifBlank { "desconocida" } }
        if (forced != null) return@withContext FontPlan.FromFile(forced, false, name, emptySet())
        val needed = text.filter { it != '\n' && it != '\r' }.toSet()
        if (!o.embedded) {
            // Fuente estándar no incrustada: el visor usa su propia versión, se conserva tal cual.
            return@withContext FontPlan.Original(name)
        }
        val seenChars = ensureSeen()[o.fontKey] ?: emptySet()
        val missing = needed - seenChars
        if (missing.isEmpty()) return@withContext FontPlan.Original(name)
        extractedFontCovering(pageIdx, o, text)?.let { return@withContext FontPlan.Extracted(name, o.fontKey, it) }
        val m = fonts.find(o) ?: fonts.byFamily("Liberation Sans", false, false)?.let { FontResolver.Match(it, false) }
            ?: return@withContext FontPlan.Original(name)
        FontPlan.FromFile(m.entry, m.exact, name, missing)
    }

    private val displayTf = HashMap<String, Typeface?>()

    /**
     * Tipo de letra para MOSTRAR el texto mientras se edita en la página.
     * Primero la fuente que trae el PDF (si Android la puede leer), si no la misma fuente
     * o su gemela desde archivo.
     */
    suspend fun displayTypeface(pageIdx: Int, b: Block): Typeface? = withContext(PdfThread) {
        val o = b.first
        if (displayTf.containsKey(o.fontKey)) return@withContext displayTf[o.fontKey]
        var tf: Typeface? = null
        try {
            val data = PdfNative.nFontData(page(pageIdx), o.index)
            if (data != null && data.size > 12) {
                val f = File(ctx.cacheDir, "disp_${o.fontKey.hashCode()}.otf")
                if (!f.exists()) f.writeBytes(data)
                val cand = try { Typeface.createFromFile(f) } catch (_: Throwable) { null }
                if (cand != null) {
                    val paint = Paint().apply { typeface = cand }
                    val chars = b.text.filter { !it.isWhitespace() }
                    if (chars.isNotEmpty() && chars.all { paint.hasGlyph(it.toString()) }) tf = cand
                }
            }
        } catch (_: Throwable) {
        }
        if (tf == null) tf = fonts.find(o)?.let { fonts.typeface(it.entry.file) }
        displayTf[o.fontKey] = tf
        tf
    }

    fun typefaceFor(plan: FontPlan): Typeface? = when (plan) {
        is FontPlan.FromFile -> fonts.typeface(plan.entry.file)
        else -> null
    }

    private fun fontHandle(plan: FontPlan): Long = when (plan) {
        is FontPlan.Original -> 0L
        is FontPlan.Extracted -> loadedFonts.getOrPut("x:" + plan.fontKey) { PdfNative.nLoadFont(handle, plan.data, false) }
        is FontPlan.FromFile -> loadedFonts.getOrPut("f:" + plan.entry.file.absolutePath) {
            PdfNative.nLoadFont(handle, plan.entry.file.readBytes(), false)
        }
    }

    // ---------------- deshacer ----------------
    private fun snapshot() {
        val f = File(undoDir, "u_${System.nanoTime()}.pdf")
        if (PdfNative.nSave(handle, f.absolutePath)) {
            undoFiles += f
            while (undoFiles.size > 25) undoFiles.removeAt(0).delete()
            redoFiles.forEach { it.delete() }
            redoFiles.clear()
        }
    }

    private fun reopen(from: File) {
        closePages()
        closeFonts()
        PdfNative.nClose(handle)
        handle = PdfNative.nOpen(from.absolutePath, password)
        extractedOk.clear()
        refreshInfo()
    }

    suspend fun undo(): Boolean = withContext(PdfThread) {
        val f = undoFiles.removeLastOrNull() ?: return@withContext false
        val cur = File(undoDir, "r_${System.nanoTime()}.pdf")
        if (PdfNative.nSave(handle, cur.absolutePath)) redoFiles += cur
        reopen(f)
        f.delete()
        seen = null
        true
    }

    suspend fun redo(): Boolean = withContext(PdfThread) {
        val f = redoFiles.removeLastOrNull() ?: return@withContext false
        val cur = File(undoDir, "u_${System.nanoTime()}.pdf")
        if (PdfNative.nSave(handle, cur.absolutePath)) undoFiles += cur
        reopen(f)
        f.delete()
        seen = null
        true
    }

    // ---------------- edición ----------------
    suspend fun replaceText(
        pageIdx: Int, b: Block, text: String, plan: FontPlan, newSize: Float?, argb: Long?,
        dxRef: Float = 0f, dyRef: Float = 0f,
    ): Boolean =
        withContext(PdfThread) {
            val p = page(pageIdx)
            var dx = 0f
            var dy = 0f
            if (dxRef != 0f || dyRef != 0f) {
                val a = PdfNative.nDeviceToPage(p, REF_W, refHeight(pageIdx), b.rect.left, b.rect.top)
                val c = PdfNative.nDeviceToPage(p, REF_W, refHeight(pageIdx), b.rect.left + dxRef, b.rect.top + dyRef)
                dx = c[0] - a[0]
                dy = c[1] - a[1]
            }
            snapshot()
            val lines = text.replace("\r", "").split('\n').toTypedArray()
            val font = fontHandle(plan)
            val rawSize = if (newSize != null && newSize > 0) newSize / b.first.scale else 0f
            val ok = PdfNative.nReplaceText(handle, p, b.indices, lines, font, rawSize, argb ?: 0L, 1.2f, dx, dy)
            if (ok && plan !is FontPlan.Original) seen = null
            ok
        }

    suspend fun deleteBlocks(pageIdx: Int, blocks: List<Block>): Boolean = withContext(PdfThread) {
        snapshot()
        PdfNative.nRemoveObjects(page(pageIdx), blocks.flatMap { it.objs.map { o -> o.index } }.toIntArray())
    }

    /** Mueve un bloque. dx, dy en coordenadas de referencia. */
    suspend fun moveBlock(pageIdx: Int, b: Block, dxRef: Float, dyRef: Float): Boolean = withContext(PdfThread) {
        val p = page(pageIdx)
        val a = PdfNative.nDeviceToPage(p, REF_W, refHeight(pageIdx), b.rect.left, b.rect.top)
        val c = PdfNative.nDeviceToPage(p, REF_W, refHeight(pageIdx), b.rect.left + dxRef, b.rect.top + dyRef)
        snapshot()
        PdfNative.nTransformObjects(p, b.indices, 1.0, 0.0, 0.0, 1.0, (c[0] - a[0]).toDouble(), (c[1] - a[1]).toDouble())
    }

    /** Escala un bloque (imagen o texto) alrededor de su centro. */
    suspend fun scaleBlock(pageIdx: Int, b: Block, factor: Float): Boolean = withContext(PdfThread) {
        val r = b.first.pageRect
        val cx = (r.left + r.right) / 2.0
        val cy = (r.top + r.bottom) / 2.0
        val s = factor.toDouble()
        snapshot()
        PdfNative.nTransformObjects(page(pageIdx), b.indices, s, 0.0, 0.0, s, cx - s * cx, cy - s * cy)
    }

    /** Agrega texto nuevo. x,y = punto de referencia donde empieza la línea base. */
    suspend fun addText(pageIdx: Int, xRef: Float, yRef: Float, text: String, family: String, bold: Boolean, italic: Boolean, sizePt: Float, argb: Long): Boolean =
        withContext(PdfThread) {
            val entry = fonts.byFamily(family, bold, italic) ?: fonts.byFamily("Liberation Sans", bold, italic) ?: return@withContext false
            val font = loadedFonts.getOrPut("f:" + entry.file.absolutePath) { PdfNative.nLoadFont(handle, entry.file.readBytes(), false) }
            if (font == 0L) return@withContext false
            val p = page(pageIdx)
            val pt = PdfNative.nDeviceToPage(p, REF_W, refHeight(pageIdx), xRef, yRef)
            snapshot()
            PdfNative.nAddText(handle, p, font, sizePt, text.replace("\r", "").split('\n').toTypedArray(), pt[0], pt[1], argb, 0f, 1.2f)
        }

    /** Inserta una imagen (o firma). Rectángulo en coordenadas de referencia. */
    suspend fun insertImage(pageIdx: Int, bmp: Bitmap, ref: RectF): Boolean = withContext(PdfThread) {
        val p = page(pageIdx)
        val a = PdfNative.nDeviceToPage(p, REF_W, refHeight(pageIdx), ref.left, ref.bottom)
        val c = PdfNative.nDeviceToPage(p, REF_W, refHeight(pageIdx), ref.right, ref.top)
        val x = minOf(a[0], c[0])
        val y = minOf(a[1], c[1])
        val w = kotlin.math.abs(c[0] - a[0])
        val h = kotlin.math.abs(c[1] - a[1])
        snapshot()
        PdfNative.nInsertImage(handle, p, bmp, x, y, w, h)
    }

    /** Resalta un área con un rectángulo semitransparente (marcador). */
    suspend fun highlight(pageIdx: Int, ref: RectF, argb: Int): Boolean = withContext(PdfThread) {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(argb) }
        val p = page(pageIdx)
        val a = PdfNative.nDeviceToPage(p, REF_W, refHeight(pageIdx), ref.left, ref.bottom)
        val c = PdfNative.nDeviceToPage(p, REF_W, refHeight(pageIdx), ref.right, ref.top)
        snapshot()
        PdfNative.nInsertImage(handle, p, bmp, minOf(a[0], c[0]), minOf(a[1], c[1]), kotlin.math.abs(c[0] - a[0]), kotlin.math.abs(c[1] - a[1]))
    }

    /** Marca de agua de texto en todas las páginas. */
    suspend fun watermark(text: String, sizePt: Float, argb: Long, angle: Float, pagesSel: List<Int>? = null): Boolean = withContext(PdfThread) {
        val entry = fonts.byFamily("Liberation Sans", true, false) ?: return@withContext false
        val font = loadedFonts.getOrPut("f:" + entry.file.absolutePath) { PdfNative.nLoadFont(handle, entry.file.readBytes(), false) }
        val tf = fonts.typeface(entry.file)
        val paint = android.graphics.Paint().apply { typeface = tf; textSize = sizePt }
        val tw = paint.measureText(text)
        snapshot()
        var ok = true
        for (i in pagesSel ?: (0 until pageCount).toList()) {
            val wh = PdfNative.nPageWH(page(i))
            val rad = Math.toRadians(angle.toDouble())
            val cx = wh[0] / 2f
            val cy = wh[1] / 2f
            val x = (cx - (tw / 2f) * cos(rad) + (sizePt * 0.35f) * sin(rad)).toFloat()
            val y = (cy - (tw / 2f) * sin(rad) - (sizePt * 0.35f) * cos(rad)).toFloat()
            ok = PdfNative.nAddText(handle, page(i), font, sizePt, arrayOf(text), x, y, argb, angle, 1.2f) && ok
        }
        ok
    }

    // ---------------- páginas ----------------
    suspend fun rotatePages(indices: List<Int>, delta: Int) = withContext(PdfThread) {
        snapshot()
        for (i in indices) {
            val p = page(i)
            PdfNative.nSetRotation(p, PdfNative.nGetRotation(p) + delta)
        }
        // Re-guardar para que se apliquen los cambios en los tamaños.
        closePages()
        refreshInfo()
    }

    suspend fun deletePages(indices: List<Int>) = withContext(PdfThread) {
        if (indices.size >= pageCount) return@withContext
        snapshot()
        closePages()
        for (i in indices.sortedDescending()) PdfNative.nDeletePage(handle, i)
        refreshInfo()
        seen = null
    }

    suspend fun movePage(from: Int, to: Int) = withContext(PdfThread) {
        if (from == to || to !in 0 until pageCount) return@withContext
        snapshot()
        closePages()
        PdfNative.nMovePages(handle, intArrayOf(from), to)
        refreshInfo()
    }

    suspend fun insertBlank(at: Int) = withContext(PdfThread) {
        snapshot()
        closePages()
        val ref = sizes.getOrNull((at - 1).coerceAtLeast(0)) ?: SizeF(595f, 842f)
        PdfNative.nNewPage(handle, at, ref.width, ref.height)
        refreshInfo()
    }

    suspend fun duplicatePage(i: Int) = withContext(PdfThread) {
        snapshot()
        closePages()
        PdfNative.nImportPages(handle, handle, "${i + 1}", i + 1)
        refreshInfo()
    }

    /** Une otro PDF a este documento, en la posición [at]. */
    suspend fun importFrom(file: File, pw: String?, at: Int): Boolean = withContext(PdfThread) {
        val src = PdfNative.nOpen(file.absolutePath, pw)
        if (src == 0L) {
            if (PdfNative.nLastError() == PdfNative.ERR_PASSWORD) throw PasswordException()
            return@withContext false
        }
        snapshot()
        closePages()
        val ok = PdfNative.nImportPages(handle, src, null, at)
        PdfNative.nClose(src)
        refreshInfo()
        seen = null
        ok
    }

    /** Guarda las páginas elegidas como un PDF nuevo. */
    suspend fun extractPages(indices: List<Int>, out: File): Boolean = withContext(PdfThread) {
        val dst = PdfNative.nCreate()
        val range = indices.sorted().joinToString(",") { "${it + 1}" }
        val ok = PdfNative.nImportPages(dst, handle, range, 0) && PdfNative.nSave(dst, out.absolutePath)
        PdfNative.nClose(dst)
        ok
    }

    /** Divide el PDF cada [every] páginas. */
    suspend fun split(every: Int, dir: File, baseName: String): List<File> = withContext(PdfThread) {
        val out = ArrayList<File>()
        var start = 0
        var n = 1
        while (start < pageCount) {
            val end = minOf(pageCount, start + every)
            val dst = PdfNative.nCreate()
            PdfNative.nImportPages(dst, handle, "${start + 1}-$end", 0)
            val f = File(dir, "${baseName}_parte$n.pdf")
            if (PdfNative.nSave(dst, f.absolutePath)) out += f
            PdfNative.nClose(dst)
            start = end
            n++
        }
        out
    }

    suspend fun saveTo(out: File): Boolean = withContext(PdfThread) { PdfNative.nSave(handle, out.absolutePath) }
}
