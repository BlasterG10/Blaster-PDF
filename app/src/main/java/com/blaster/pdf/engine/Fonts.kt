package com.blaster.pdf.engine

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset

enum class FontSource { USER, SYSTEM, BUNDLED }

data class FontEntry(
    val file: File,
    val family: String,
    val style: String,
    val fullName: String,
    val psName: String,
    val source: FontSource,
) {
    val bold: Boolean get() = isBoldName("$style $psName")
    val italic: Boolean get() = isItalicName("$style $psName")
    val label: String get() = fullName.ifBlank { "$family $style" }.trim()
}

fun isBoldName(s: String): Boolean {
    val l = s.lowercase()
    return listOf("bold", "black", "heavy", "semibold", "demi", "extrabold", "negrita").any { l.contains(it) }
}

fun isItalicName(s: String): Boolean {
    val l = s.lowercase()
    return l.contains("italic") || l.contains("oblique") || l.contains("cursiva") || l.contains("kursiv")
}

fun normName(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

/** Normaliza el nombre de familia: "TimesNewRomanPSMT" -> "timesnewroman". */
fun normFamily(s: String): String {
    var n = normName(s)
    for (suf in listOf("psmt", "mt", "ps", "std", "lt")) {
        if (n.length > suf.length + 3 && n.endsWith(suf)) {
            n = n.removeSuffix(suf)
            break
        }
    }
    return n
}

/** Lee los nombres de una fuente TrueType/OpenType (tabla 'name'). */
object TtfNames {
    data class Names(val family: String, val style: String, val full: String, val ps: String)

    fun read(file: File): Names? = try {
        RandomAccessFile(file, "r").use { raf -> readAt(raf, 0L) }
    } catch (_: Throwable) {
        null
    }

    private fun readAt(raf: RandomAccessFile, base: Long): Names? {
        raf.seek(base)
        val tag = raf.readInt()
        if (tag == 0x74746366) { // 'ttcf' -> primera fuente de la colección
            raf.readInt()
            val num = raf.readInt()
            if (num <= 0) return null
            val first = raf.readInt().toLong() and 0xFFFFFFFFL
            return readAt(raf, first)
        }
        if (tag != 0x00010000 && tag != 0x4F54544F && tag != 0x74727565) return null
        val numTables = raf.readUnsignedShort()
        raf.skipBytes(6)
        var nameOff = -1L
        for (i in 0 until numTables) {
            val t = raf.readInt()
            raf.readInt()
            val off = raf.readInt().toLong() and 0xFFFFFFFFL
            raf.readInt()
            if (t == 0x6E616D65) nameOff = off // 'name'
        }
        if (nameOff < 0) return null
        raf.seek(nameOff)
        raf.readUnsignedShort()
        val count = raf.readUnsignedShort()
        val strOff = raf.readUnsignedShort()
        val found = HashMap<Int, Pair<Int, String>>() // nameID -> (prioridad, valor)
        val recs = ArrayList<IntArray>()
        for (i in 0 until count) {
            recs += IntArray(6) { raf.readUnsignedShort() }
        }
        for (r in recs) {
            val (platform, encoding, lang, nameId, len, off) = r.toList()
            if (nameId !in listOf(1, 2, 4, 6, 16, 17)) continue
            val prio = when {
                platform == 3 && lang == 0x409 -> 3
                platform == 3 -> 2
                platform == 1 && lang == 0 -> 1
                else -> 0
            }
            if (prio == 0) continue
            val prev = found[nameId]
            if (prev != null && prev.first >= prio) continue
            if (len <= 0 || len > 1024) continue
            val bytes = ByteArray(len)
            raf.seek(nameOff + strOff + off)
            raf.readFully(bytes)
            val s = if (platform == 3) String(bytes, Charsets.UTF_16BE) else String(bytes, Charset.forName("ISO-8859-1"))
            if (encoding >= 0) found[nameId] = prio to s.trim()
        }
        val family = found[16]?.second ?: found[1]?.second ?: return null
        val style = found[17]?.second ?: found[2]?.second ?: "Regular"
        return Names(family, style, found[4]?.second ?: "$family $style", found[6]?.second ?: "")
    }

    private operator fun <T> List<T>.component6(): T = this[5]
}

/**
 * Encuentra la fuente adecuada para escribir texto con la misma apariencia que el original.
 * Orden: fuentes del usuario -> fuentes del sistema -> fuentes incluidas (gemelas métricas).
 */
class FontResolver(private val ctx: Context) {
    private val bundledDir = File(ctx.filesDir, "fonts/bundled")
    val userDir = File(ctx.filesDir, "fonts/user")
    @Volatile private var index: List<FontEntry>? = null
    private val typefaces = HashMap<String, Typeface?>()

    companion object {
        val BUNDLED = listOf(
            "LiberationSans-Regular.ttf", "LiberationSans-Bold.ttf", "LiberationSans-Italic.ttf", "LiberationSans-BoldItalic.ttf",
            "LiberationSerif-Regular.ttf", "LiberationSerif-Bold.ttf", "LiberationSerif-Italic.ttf", "LiberationSerif-BoldItalic.ttf",
            "LiberationMono-Regular.ttf", "LiberationMono-Bold.ttf",
            "Carlito-Regular.ttf", "Carlito-Bold.ttf", "Carlito-Italic.ttf", "Carlito-BoldItalic.ttf",
            "Caladea-Regular.ttf", "Caladea-Bold.ttf",
        )

        /** Familias comerciales -> gemela métrica incluida. */
        private val ALIASES: Map<String, String> = buildMap {
            listOf(
                "arial", "helvetica", "helveticaneue", "arimo", "liberationsans", "arialmt", "helv",
                "verdana", "tahoma", "segoeui", "trebuchetms", "calibrilight", "frutiger", "univers",
                "opensans", "roboto", "lato", "inter", "dejavusans", "nimbussans", "nimbussansl", "swiss",
            ).forEach { put(it, "Liberation Sans") }
            listOf(
                "times", "timesnewroman", "timesroman", "tinos", "liberationserif", "georgia", "garamond",
                "bookantiqua", "palatino", "palatinolinotype", "minionpro", "minion", "centuryschoolbook",
                "nimbusroman", "nimbusromno9l", "dejavuserif", "cambriamath", "bookmanoldstyle",
            ).forEach { put(it, "Liberation Serif") }
            listOf(
                "courier", "couriernew", "cousine", "liberationmono", "consolas", "lucidaconsole",
                "nimbusmono", "dejavusansmono", "monaco", "menlo",
            ).forEach { put(it, "Liberation Mono") }
            listOf("calibri", "carlito").forEach { put(it, "Carlito") }
            listOf("cambria", "caladea").forEach { put(it, "Caladea") }
        }
    }

    /** Copia las fuentes incluidas desde assets (una sola vez). */
    private fun ensureBundled() {
        bundledDir.mkdirs()
        for (name in BUNDLED) {
            val f = File(bundledDir, name)
            if (f.exists() && f.length() > 0) continue
            ctx.assets.open("fonts/$name").use { input -> f.outputStream().use { input.copyTo(it) } }
        }
    }

    @Synchronized
    fun entries(): List<FontEntry> {
        index?.let { return it }
        ensureBundled()
        userDir.mkdirs()
        val list = ArrayList<FontEntry>()
        fun scan(dir: File, src: FontSource) {
            val files = dir.listFiles() ?: return
            for (f in files.sortedBy { it.name }) {
                val n = f.name.lowercase()
                if (!(n.endsWith(".ttf") || n.endsWith(".otf") || n.endsWith(".ttc"))) continue
                val names = TtfNames.read(f) ?: continue
                list += FontEntry(f, names.family, names.style, names.full, names.ps, src)
            }
        }
        scan(userDir, FontSource.USER)
        scan(File("/system/fonts"), FontSource.SYSTEM)
        scan(bundledDir, FontSource.BUNDLED)
        index = list
        return list
    }

    fun invalidate() {
        index = null
    }

    /** Familias que el usuario puede elegir al agregar texto. */
    fun choosableFamilies(): List<String> {
        val all = entries()
        val user = all.filter { it.source == FontSource.USER }.map { it.family }.distinct().sorted()
        val bundled = listOf("Liberation Sans", "Liberation Serif", "Liberation Mono", "Carlito", "Caladea")
        val system = all.filter { it.source == FontSource.SYSTEM }.map { it.family }
            .filter { it in listOf("Roboto", "Noto Serif", "Noto Sans", "Droid Sans", "Droid Serif", "Droid Sans Mono", "Cutive Mono", "Coming Soon", "Dancing Script", "Carrois Gothic SC") }
            .distinct()
        return (user + bundled + system).distinct()
    }

    fun byFamily(family: String, bold: Boolean, italic: Boolean): FontEntry? {
        val f = normFamily(family)
        val cands = entries().filter { normFamily(it.family) == f || normName(it.family) == normName(family) }
        if (cands.isEmpty()) return null
        return cands.firstOrNull { it.bold == bold && it.italic == italic }
            ?: cands.firstOrNull { it.bold == bold }
            ?: cands.firstOrNull { !it.bold && !it.italic }
            ?: cands.first()
    }

    data class Match(val entry: FontEntry, val exact: Boolean)

    /** Busca la mejor fuente para un objeto de texto del PDF. */
    fun find(o: PObj): Match? {
        val clean = o.cleanFontName.ifBlank { o.family }
        val all = entries()
        val n = normName(clean)
        if (n.isNotEmpty()) {
            val exact = all.filter { normName(it.psName) == n || normName(it.fullName) == n }
                .minByOrNull { it.source.ordinal }
            if (exact != null) return Match(exact, true)
        }
        val bold = o.weight >= 600 || isBoldName(clean) || (o.flags and 262144) != 0
        val italic = o.italicAngle != 0 || isItalicName(clean) || (o.flags and 64) != 0
        val famRaw = clean.split('-', ',', '_').first().ifBlank { o.family }
        val fam = normFamily(stripStyleWords(famRaw))
        val famAlt = normFamily(stripStyleWords(o.family))
        for (key in listOf(fam, famAlt).filter { it.isNotEmpty() }.distinct()) {
            val sameFamily = all.filter { normFamily(it.family) == key && it.source != FontSource.BUNDLED }
            if (sameFamily.isNotEmpty()) {
                val best = sameFamily.firstOrNull { it.bold == bold && it.italic == italic }
                if (best != null) return Match(best, true)
            }
        }
        for (key in listOf(fam, famAlt).filter { it.isNotEmpty() }.distinct()) {
            val alias = ALIASES[key] ?: ALIASES.entries.firstOrNull { key.startsWith(it.key) && it.key.length >= 4 }?.value
            if (alias != null) byFamily(alias, bold, italic)?.let { return Match(it, alias.replace(" ", "").lowercase() == key) }
        }
        val lower = (clean + " " + o.family).lowercase()
        val generic = when {
            (o.flags and 1) != 0 || listOf("mono", "courier", "consol", "code").any { lower.contains(it) } -> "Liberation Mono"
            (o.flags and 2) != 0 || listOf("serif", "times", "roman", "book", "garamond", "georgia", "antiqua").any { lower.contains(it) } && !lower.contains("sans") -> "Liberation Serif"
            else -> "Liberation Sans"
        }
        return byFamily(generic, bold, italic)?.let { Match(it, false) }
    }

    private fun stripStyleWords(s: String): String {
        var r = s
        for (w in listOf("Bold", "Italic", "Oblique", "Regular", "Semibold", "SemiBold", "Black", "Light", "Medium", "Book", "Roman")) {
            if (r.length > w.length + 2) r = r.replace(w, "")
        }
        return r
    }

    fun typeface(file: File): Typeface? = synchronized(typefaces) {
        typefaces.getOrPut(file.absolutePath) {
            try { Typeface.createFromFile(file) } catch (_: Throwable) { null }
        }
    }

    /** Letras de [text] que la fuente NO puede dibujar. */
    fun missingChars(file: File, text: String): Set<Char> {
        val tf = typeface(file) ?: return text.filter { !it.isWhitespace() }.toSet()
        val paint = Paint().apply { typeface = tf }
        return text.filter { !it.isWhitespace() && !paint.hasGlyph(it.toString()) }.toSet()
    }

    /** Importa archivos de fuente elegidos por el usuario. Devuelve cuántas se importaron. */
    fun importFonts(uris: List<Uri>): Int {
        userDir.mkdirs()
        var ok = 0
        for (u in uris) {
            try {
                val name = queryName(u) ?: "fuente_${System.currentTimeMillis()}.ttf"
                val safe = name.replace(Regex("[^A-Za-z0-9._ -]"), "_")
                val dest = File(userDir, safe)
                ctx.contentResolver.openInputStream(u)?.use { input -> dest.outputStream().use { input.copyTo(it) } }
                if (TtfNames.read(dest) != null) ok++ else dest.delete()
            } catch (_: Throwable) {
            }
        }
        invalidate()
        return ok
    }

    fun deleteUserFont(e: FontEntry) {
        if (e.source == FontSource.USER) e.file.delete()
        invalidate()
    }

    private fun queryName(u: Uri): String? {
        ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return u.lastPathSegment?.substringAfterLast('/')
    }
}
