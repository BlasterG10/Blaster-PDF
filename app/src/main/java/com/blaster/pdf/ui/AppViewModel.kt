package com.blaster.pdf.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.blaster.pdf.engine.Block
import com.blaster.pdf.engine.FontEntry
import com.blaster.pdf.engine.FontPlan
import com.blaster.pdf.engine.FontResolver
import com.blaster.pdf.engine.PasswordException
import com.blaster.pdf.engine.PdfDoc
import com.blaster.pdf.engine.REF_W
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class Screen { HOME, EDITOR, PAGES, FONTS }
enum class Mode { VIEW, EDIT, ADD_TEXT, PLACE_IMAGE, HIGHLIGHT }

data class Recent(val uri: String, val name: String, val time: Long)

/** Edición en línea (directamente sobre la página, como en Word). */
class InlineEdit(val page: Int, val block: Block, tapRef: Offset?, val isNew: Boolean = false) {
    var value by mutableStateOf(TextFieldValue(block.text, TextRange(block.text.length)))
    var pendingTap: Offset? = tapRef
    var plan by mutableStateOf<FontPlan?>(null)
    var baseTypeface by mutableStateOf<Typeface?>(null)
    var sizePt by mutableFloatStateOf(block.first.effSize)
    var color by mutableStateOf<Long?>(null)
    var forcedFamily by mutableStateOf<String?>(null)
    /** Desplazamiento en coordenadas de referencia (arrastre). */
    var offset by mutableStateOf(Offset.Zero)
    /** Área ocupada por el cuadro de texto (coordenadas de referencia). */
    var fieldRect by mutableStateOf(android.graphics.RectF())

    val changed: Boolean
        get() = if (isNew) value.text.isNotBlank() else value.text != block.text || kotlin.math.abs(sizePt - block.first.effSize) > 0.05f ||
            color != null || offset != Offset.Zero || forcedFamily != null
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()
    val fonts = FontResolver(app)
    private val prefs = app.getSharedPreferences("blasterpdf", 0)
    private val workDir = File(app.cacheDir, "work").apply { mkdirs() }

    var screen by mutableStateOf(Screen.HOME)
    var doc by mutableStateOf<PdfDoc?>(null)
        private set
    var docName by mutableStateOf("")
    var sourceUri by mutableStateOf<Uri?>(null)
    var pageCount by mutableIntStateOf(0)
    var docVersion by mutableIntStateOf(0)
    val pageVersions = mutableStateMapOf<Int, Int>()
    var mode by mutableStateOf(Mode.VIEW)
    var busy by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var dirty by mutableStateOf(false)
    var canUndo by mutableStateOf(false)
    var canRedo by mutableStateOf(false)
    val blocks = mutableStateMapOf<Int, List<Block>>()
    var selected by mutableStateOf<Pair<Int, Block>?>(null)
    var editing by mutableStateOf<Pair<Int, Block>?>(null)
    var inline by mutableStateOf<InlineEdit?>(null)
    var addTextAt by mutableStateOf<Triple<Int, Float, Float>?>(null)
    var pendingImage by mutableStateOf<Bitmap?>(null)
    var searchResults by mutableStateOf<Map<Int, List<RectF>>>(emptyMap())
    var searchQuery by mutableStateOf("")
    var passwordFor by mutableStateOf<(suspend (String) -> Unit)?>(null)
    var jumpTo by mutableStateOf<Int?>(null)
    val recents = mutableStateListOf<Recent>()
    var fontsReady by mutableStateOf(false)

    init {
        loadRecents()
    }

    fun toast(s: String) {
        message = s
    }

    // ---------------- recientes ----------------
    private fun loadRecents() {
        recents.clear()
        val arr = JSONArray(prefs.getString("recents", "[]"))
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            recents += Recent(o.getString("u"), o.getString("n"), o.getLong("t"))
        }
    }

    private fun saveRecents() {
        val arr = JSONArray()
        recents.take(30).forEach { arr.put(JSONObject().put("u", it.uri).put("n", it.name).put("t", it.time)) }
        prefs.edit().putString("recents", arr.toString()).apply()
    }

    private fun addRecent(uri: Uri, name: String) {
        recents.removeAll { it.uri == uri.toString() }
        recents.add(0, Recent(uri.toString(), name, System.currentTimeMillis()))
        saveRecents()
    }

    fun removeRecent(r: Recent) {
        recents.remove(r)
        saveRecents()
    }

    // ---------------- abrir ----------------
    private fun displayName(uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { return it }
            }
        } catch (_: Throwable) {
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "documento.pdf"
    }

    private suspend fun copyToWork(uri: Uri, name: String): File = withContext(Dispatchers.IO) {
        val f = File(workDir, "src_${System.currentTimeMillis()}_${name.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
        ctx.contentResolver.openInputStream(uri)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
        f
    }

    fun openUri(uri: Uri, persist: Boolean = true) {
        viewModelScope.launch {
            busy = "Abriendo…"
            try {
                if (persist) {
                    try {
                        ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    } catch (_: Throwable) {
                        try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Throwable) {}
                    }
                }
                val name = displayName(uri)
                val file = copyToWork(uri, name)
                openFile(file, name, uri, null)
            } catch (t: Throwable) {
                toast("No se pudo abrir: ${t.message}")
            } finally {
                busy = null
            }
        }
    }

    private suspend fun openFile(file: File, name: String, uri: Uri?, password: String?) {
        try {
            val d = PdfDoc.open(ctx, fonts, file, password)
            doc?.close()
            doc = d
            docName = name
            sourceUri = uri
            dirty = uri == null
            if (uri != null) addRecent(uri, name)
            resetView()
            screen = Screen.EDITOR
            fontsReady = false
            viewModelScope.launch {
                withContext(Dispatchers.Default) { fonts.entries() }
                d.prepareFonts()
                fontsReady = true
            }
        } catch (_: PasswordException) {
            passwordFor = { pw -> openFile(file, name, uri, pw) }
            if (password != null) toast("Contraseña incorrecta")
        }
    }

    private fun resetView() {
        val d = doc ?: return
        pageCount = d.pageCount
        docVersion++
        pageVersions.clear()
        blocks.clear()
        selected = null
        editing = null
        searchResults = emptyMap()
        mode = Mode.VIEW
        canUndo = d.canUndo
        canRedo = d.canRedo
    }

    fun closeDoc() {
        inline = null
        viewModelScope.launch {
            doc?.close()
            doc = null
            screen = Screen.HOME
        }
    }

    fun openFromRecent(r: Recent) = openUri(Uri.parse(r.uri), persist = false)

    fun createFromImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            busy = "Creando PDF…"
            try {
                val bitmaps = withContext(Dispatchers.IO) { uris.mapNotNull { decodeBitmap(it, 2000) } }
                val out = File(workDir, "imagenes_${System.currentTimeMillis()}.pdf")
                if (PdfDoc.createFromImages(ctx, bitmaps, out)) openFile(out, "Imágenes.pdf", null, null)
                else toast("No se pudo crear el PDF")
            } finally {
                busy = null
            }
        }
    }

    fun createBlank() {
        viewModelScope.launch {
            val out = File(workDir, "nuevo_${System.currentTimeMillis()}.pdf")
            if (PdfDoc.createBlank(out)) openFile(out, "Documento nuevo.pdf", null, null)
        }
    }

    fun decodeBitmap(uri: Uri, maxSide: Int): Bitmap? = try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (opts.outWidth / sample > maxSide || opts.outHeight / sample > maxSide) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bmp = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o2) }
        bmp?.let { if (it.config != Bitmap.Config.ARGB_8888) it.copy(Bitmap.Config.ARGB_8888, false) else it }
    } catch (_: Throwable) {
        null
    }

    // ---------------- render ----------------
    suspend fun render(i: Int, widthPx: Int): Bitmap? = doc?.render(i, widthPx)

    fun loadBlocks(i: Int) {
        val d = doc ?: return
        viewModelScope.launch { blocks[i] = d.blocks(i) }
    }

    private fun pageChanged(i: Int) {
        pageVersions[i] = (pageVersions[i] ?: 0) + 1
        blocks.remove(i)
        if (mode != Mode.VIEW) loadBlocks(i)
        dirty = true
        canUndo = doc?.canUndo == true
        canRedo = doc?.canRedo == true
    }

    private fun structureChanged() {
        dirty = true
        resetView()
    }

    fun setEditMode(m: Mode) {
        commitInline()
        mode = m
        selected = null
        if (m != Mode.VIEW) blocks.clear()
    }

    // ---------------- edición ----------------
    suspend fun planFont(page: Int, b: Block, text: String, forced: FontEntry?): FontPlan? = doc?.planFont(page, b, text, forced)

    fun applyEdit(page: Int, b: Block, text: String, plan: FontPlan, size: Float?, argb: Long?) {
        val d = doc ?: return
        viewModelScope.launch {
            busy = "Aplicando…"
            val ok = try { d.replaceText(page, b, text, plan, size, argb) } finally { busy = null }
            if (!ok) toast("No se pudo cambiar el texto")
            editing = null
            pageChanged(page)
        }
    }

    // ---------------- edición en línea ----------------
    fun startInline(page: Int, b: Block, tapRef: Offset?) {
        commitInline()
        val d = doc ?: return
        val e = InlineEdit(page, b, tapRef)
        selected = null
        inline = e
        viewModelScope.launch { e.baseTypeface = d.displayTypeface(page, b) }
    }

    /** Empieza a escribir texto nuevo en el punto tocado (en la página, sin ventanas). */
    fun startNewText(page: Int, xRef: Float, yRef: Float) {
        commitInline()
        val d = doc ?: return
        val size = 14f
        val fontRef = size * REF_W / d.sizes[page].width
        val rect = RectF(xRef, yRef - fontRef, xRef + fontRef * 4, yRef)
        val fake = com.blaster.pdf.engine.PObj(
            index = -1, type = com.blaster.pdf.engine.PdfNative.OBJ_TEXT, rect = rect,
            pageRect = RectF(0f, 0f, 0f, 0f), matrix = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f), size = size,
        )
        val e = InlineEdit(page, Block(-1, listOf(fake), rect, ""), null, isNew = true)
        e.forcedFamily = "Liberation Sans"
        selected = null
        inline = e
        viewModelScope.launch { e.baseTypeface = familyEntry("Liberation Sans", false, false)?.let { fonts.typeface(it.file) } }
    }

    fun setNewTextFamily(e: InlineEdit, family: String) {
        e.forcedFamily = family
        viewModelScope.launch { e.baseTypeface = familyEntry(family, false, false)?.let { fonts.typeface(it.file) } }
    }

    fun typefaceFor(e: InlineEdit): Typeface? {
        val p = e.plan
        return (if (p != null) doc?.typefaceFor(p) else null) ?: e.baseTypeface
    }

    suspend fun refreshPlan(e: InlineEdit) {
        if (e.isNew) return
        val forced = e.forcedFamily?.let {
            val o = e.block.first
            familyEntry(it, o.weight >= 600 || com.blaster.pdf.engine.isBoldName(o.fontName), o.italicAngle != 0 || com.blaster.pdf.engine.isItalicName(o.fontName))
        }
        e.plan = planFont(e.page, e.block, e.value.text, forced)
    }

    fun commitInline() {
        if (inline == null) return
        viewModelScope.launch { commitInlineNow() }
    }

    /** Aplica la edición en línea pendiente (si la hay) y espera a que termine. */
    suspend fun commitInlineNow() {
        val e = inline ?: return
        inline = null
        if (!e.changed) return
        val d = doc ?: return
        busy = "Aplicando…"
        if (e.isNew) {
            try {
                val r = e.block.rect
                val ok = d.addText(
                    e.page, r.left + e.offset.x, r.bottom + e.offset.y, e.value.text,
                    e.forcedFamily ?: "Liberation Sans", false, false, e.sizePt, e.color ?: 0xFF000000L,
                )
                if (!ok) toast("No se pudo agregar el texto")
            } finally {
                busy = null
            }
            pageChanged(e.page)
            return
        }
        try {
            refreshPlan(e)
            val plan = e.plan ?: return
            val newSize = if (kotlin.math.abs(e.sizePt - e.block.first.effSize) > 0.05f) e.sizePt else null
            val ok = if (e.value.text.isBlank()) d.deleteBlocks(e.page, listOf(e.block))
            else d.replaceText(e.page, e.block, e.value.text, plan, newSize, e.color, e.offset.x, e.offset.y)
            if (!ok) toast("No se pudo cambiar el texto")
        } finally {
            busy = null
        }
        pageChanged(e.page)
    }

    fun cancelInline() {
        inline = null
    }

    fun deleteInline() {
        val e = inline ?: return
        inline = null
        deleteBlock(e.page, e.block)
    }

    fun deleteBlock(page: Int, b: Block) {
        val d = doc ?: return
        viewModelScope.launch {
            if (!d.deleteBlocks(page, listOf(b))) toast("No se pudo eliminar")
            editing = null
            selected = null
            pageChanged(page)
        }
    }

    fun moveBlock(page: Int, b: Block, dx: Float, dy: Float) {
        val d = doc ?: return
        viewModelScope.launch {
            d.moveBlock(page, b, dx, dy)
            selected = null
            pageChanged(page)
        }
    }

    fun scaleBlock(page: Int, b: Block, f: Float) {
        val d = doc ?: return
        viewModelScope.launch {
            d.scaleBlock(page, b, f)
            selected = null
            pageChanged(page)
        }
    }

    fun addText(page: Int, x: Float, y: Float, text: String, family: String, bold: Boolean, italic: Boolean, size: Float, argb: Long) {
        val d = doc ?: return
        viewModelScope.launch {
            if (!d.addText(page, x, y, text, family, bold, italic, size, argb)) toast("No se pudo agregar el texto")
            addTextAt = null
            pageChanged(page)
        }
    }

    fun placeImage(page: Int, x: Float, y: Float) {
        val d = doc ?: return
        val bmp = pendingImage ?: return
        viewModelScope.launch {
            val w = REF_W * 0.35f
            val h = w * bmp.height / bmp.width
            val r = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
            if (!d.insertImage(page, bmp, r)) toast("No se pudo insertar la imagen")
            pendingImage = null
            mode = Mode.EDIT
            pageChanged(page)
            toast("Listo. Mantén presionado y arrastra para moverla.")
        }
    }

    fun highlight(page: Int, b: Block) {
        val d = doc ?: return
        viewModelScope.launch {
            val r = RectF(b.rect.left - 2, b.rect.top - 2, b.rect.right + 2, b.rect.bottom + 2)
            d.highlight(page, r, 0x66FFEB3B)
            pageChanged(page)
        }
    }

    fun undo() {
        val d = doc ?: return
        viewModelScope.launch {
            if (inline != null) { inline = null; return@launch }
            if (d.undo()) structureChanged()
        }
    }

    fun redo() {
        val d = doc ?: return
        viewModelScope.launch { if (d.redo()) structureChanged() }
    }

    fun search(q: String) {
        val d = doc ?: return
        searchQuery = q
        if (q.isBlank()) {
            searchResults = emptyMap()
            return
        }
        viewModelScope.launch {
            busy = "Buscando…"
            searchResults = try { d.search(q) } finally { busy = null }
            val first = searchResults.keys.firstOrNull()
            if (first == null) toast("No se encontró \"$q\"") else {
                jumpTo = first
                toast("${searchResults.values.sumOf { it.size }} resultados en ${searchResults.size} páginas")
            }
        }
    }

    fun watermark(text: String, size: Float, argb: Long, angle: Float) {
        val d = doc ?: return
        viewModelScope.launch {
            busy = "Agregando marca de agua…"
            try { d.watermark(text, size, argb, angle) } finally { busy = null }
            structureChanged()
        }
    }

    // ---------------- páginas ----------------
    fun rotatePages(sel: List<Int>, delta: Int) = pageOp { it.rotatePages(sel, delta) }
    fun deletePages(sel: List<Int>) {
        if (sel.size >= pageCount) {
            toast("No puedes borrar todas las páginas")
            return
        }
        pageOp { it.deletePages(sel) }
    }
    fun movePage(from: Int, to: Int) = pageOp { it.movePage(from, to) }
    fun insertBlank(at: Int) = pageOp { it.insertBlank(at) }
    fun duplicatePage(i: Int) = pageOp { it.duplicatePage(i) }

    private fun pageOp(block: suspend (PdfDoc) -> Unit) {
        val d = doc ?: return
        viewModelScope.launch {
            busy = "Procesando…"
            try { block(d) } finally { busy = null }
            structureChanged()
        }
    }

    fun mergePdf(uri: Uri) {
        val d = doc ?: return
        viewModelScope.launch {
            busy = "Uniendo…"
            try {
                val name = displayName(uri)
                val f = copyToWork(uri, name)
                suspend fun go(pw: String?) {
                    try {
                        if (d.importFrom(f, pw, d.pageCount)) {
                            structureChanged()
                            toast("Se agregó \"$name\" al final")
                        } else toast("No se pudo unir")
                    } catch (_: PasswordException) {
                        passwordFor = { p -> go(p) }
                    }
                }
                go(null)
            } finally {
                busy = null
            }
        }
    }

    // ---------------- guardar / exportar ----------------
    private suspend fun writeTo(uri: Uri, file: File) = withContext(Dispatchers.IO) {
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } }
    }

    fun save(onNeedSaveAs: () -> Unit) {
        val d = doc ?: return
        val uri = sourceUri
        viewModelScope.launch {
            commitInlineNow()
            if (uri == null) {
                onNeedSaveAs()
                return@launch
            }
            busy = "Guardando…"
            try {
                val tmp = File(workDir, "save_${System.currentTimeMillis()}.pdf")
                if (!d.saveTo(tmp)) throw IllegalStateException("error al generar el PDF")
                writeTo(uri, tmp)
                tmp.delete()
                dirty = false
                toast("Guardado")
            } catch (t: Throwable) {
                toast("No se pudo guardar aquí. Usa \"Guardar como\".")
                onNeedSaveAs()
            } finally {
                busy = null
            }
        }
    }

    fun saveAs(uri: Uri) {
        val d = doc ?: return
        viewModelScope.launch {
            commitInlineNow()
            busy = "Guardando…"
            try {
                val tmp = File(workDir, "save_${System.currentTimeMillis()}.pdf")
                if (!d.saveTo(tmp)) throw IllegalStateException()
                writeTo(uri, tmp)
                tmp.delete()
                try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } catch (_: Throwable) {}
                sourceUri = uri
                docName = displayName(uri)
                addRecent(uri, docName)
                dirty = false
                toast("Guardado como $docName")
            } catch (t: Throwable) {
                toast("No se pudo guardar")
            } finally {
                busy = null
            }
        }
    }

    fun shareIntent(onReady: (Intent) -> Unit) {
        val d = doc ?: return
        viewModelScope.launch {
            commitInlineNow()
            busy = "Preparando…"
            try {
                val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
                val f = File(dir, docName.ifBlank { "documento.pdf" }.let { if (it.endsWith(".pdf", true)) it else "$it.pdf" })
                if (d.saveTo(f)) {
                    val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                    val i = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, u)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    onReady(Intent.createChooser(i, "Compartir PDF"))
                }
            } finally {
                busy = null
            }
        }
    }

    fun exportPageImage(page: Int, uri: Uri) {
        val d = doc ?: return
        viewModelScope.launch {
            busy = "Exportando…"
            try {
                val bmp = d.render(page, 2000) ?: throw IllegalStateException()
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.openOutputStream(uri, "wt")!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
                toast("Página ${page + 1} exportada")
            } catch (_: Throwable) {
                toast("No se pudo exportar")
            } finally {
                busy = null
            }
        }
    }

    fun extractPages(sel: List<Int>, uri: Uri) {
        val d = doc ?: return
        viewModelScope.launch {
            busy = "Extrayendo…"
            try {
                val tmp = File(workDir, "extract_${System.currentTimeMillis()}.pdf")
                if (!d.extractPages(sel, tmp)) throw IllegalStateException()
                writeTo(uri, tmp)
                toast("${sel.size} páginas guardadas en un PDF nuevo")
            } catch (_: Throwable) {
                toast("No se pudo extraer")
            } finally {
                busy = null
            }
        }
    }

    fun split(every: Int, treeUri: Uri) {
        val d = doc ?: return
        viewModelScope.launch {
            busy = "Dividiendo…"
            try {
                val dir = File(workDir, "split_${System.currentTimeMillis()}").apply { mkdirs() }
                val base = docName.removeSuffix(".pdf").removeSuffix(".PDF").ifBlank { "documento" }
                val files = d.split(every, dir, base)
                withContext(Dispatchers.IO) {
                    val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                    for (f in files) {
                        val child = DocumentsContract.createDocument(ctx.contentResolver, parent, "application/pdf", f.name) ?: continue
                        ctx.contentResolver.openOutputStream(child, "wt")!!.use { out -> f.inputStream().use { it.copyTo(out) } }
                    }
                }
                toast("Se crearon ${files.size} archivos")
            } catch (_: Throwable) {
                toast("No se pudo dividir")
            } finally {
                busy = null
            }
        }
    }

    // ---------------- fuentes ----------------
    suspend fun docFonts(): List<PdfDoc.DocFont> = doc?.fontsUsed().orEmpty()

    suspend fun familyEntry(family: String, bold: Boolean, italic: Boolean): FontEntry? =
        withContext(Dispatchers.Default) { fonts.byFamily(family, bold, italic) }

    suspend fun choosableFamilies(): List<String> = withContext(Dispatchers.Default) { fonts.choosableFamilies() }

    var fontsVersion by mutableIntStateOf(0)

    fun importFonts(uris: List<Uri>) {
        viewModelScope.launch {
            busy = "Importando fuentes…"
            val n = try { withContext(Dispatchers.IO) { fonts.importFonts(uris) } } finally { busy = null }
            fontsVersion++
            toast(if (n > 0) "$n fuentes agregadas" else "No se pudo leer ninguna fuente (.ttf / .otf)")
        }
    }

    fun deleteFont(e: FontEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            fonts.deleteUserFont(e)
            fontsVersion++
        }
    }

    override fun onCleared() {
        val d = doc
        if (d != null) viewModelScope.launch { d.close() }
        super.onCleared()
    }
}
