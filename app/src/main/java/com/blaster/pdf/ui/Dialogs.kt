package com.blaster.pdf.ui

import android.graphics.Bitmap
import android.graphics.Paint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blaster.pdf.engine.Block
import com.blaster.pdf.engine.FontPlan
import com.blaster.pdf.engine.PdfDoc
import com.blaster.pdf.engine.isBoldName
import com.blaster.pdf.engine.isItalicName
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val INK_COLORS = listOf(
    0xFF000000L to "Negro", 0xFF1A3D8FL to "Azul", 0xFFC62828L to "Rojo",
    0xFF2E7D32L to "Verde", 0xFF757575L to "Gris", 0xFFFFFFFFL to "Blanco",
)

@Composable
private fun ColorRow(selected: Long?, allowOriginal: Boolean, onPick: (Long?) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (allowOriginal) {
            Box(
                Modifier.size(30.dp).border(if (selected == null) 3.dp else 1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    .clickable { onPick(null) },
                contentAlignment = Alignment.Center,
            ) { Text("orig", fontSize = 9.sp) }
        }
        for ((c, _) in INK_COLORS) {
            Box(
                Modifier.size(30.dp).background(Color(c.toInt()), CircleShape)
                    .border(if (selected == c) 3.dp else 1.dp, if (selected == c) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape)
                    .clickable { onPick(c) },
            )
        }
    }
}

@Composable
private fun FamilyPicker(families: List<String>, current: String?, autoLabel: String?, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Fuente: " + (current ?: autoLabel ?: "Liberation Sans"), maxLines = 1)
        }
        DropdownMenu(open, { open = false }, modifier = Modifier.heightIn(max = 360.dp)) {
            if (autoLabel != null) DropdownMenuItem(text = { Text(autoLabel, fontWeight = FontWeight.SemiBold) }, onClick = { open = false; onPick(null) })
            families.forEach { f -> DropdownMenuItem(text = { Text(f) }, onClick = { open = false; onPick(f) }) }
        }
    }
}

/** Editar un bloque de texto existente, conservando la fuente original cuando se puede. */
@Composable
fun EditTextDialog(vm: AppViewModel, page: Int, block: Block) {
    val first = block.first
    var text by remember(block) { mutableStateOf(block.text) }
    val origSize = (first.effSize * 10).roundToInt() / 10f
    var sizeStr by remember(block) { mutableStateOf(origSize.toString()) }
    var color by remember(block) { mutableStateOf<Long?>(null) }
    var forcedFamily by remember(block) { mutableStateOf<String?>(null) }
    var plan by remember(block) { mutableStateOf<FontPlan?>(null) }
    var families by remember { mutableStateOf(emptyList<String>()) }
    val bold = first.weight >= 600 || isBoldName(first.fontName)
    val italic = first.italicAngle != 0 || isItalicName(first.fontName)

    LaunchedEffect(Unit) { families = vm.choosableFamilies() }
    LaunchedEffect(text, forcedFamily, vm.fontsReady) {
        delay(200)
        val forced = forcedFamily?.let { vm.familyEntry(it, bold, italic) }
        plan = vm.planFont(page, block, text, forced)
    }

    AlertDialog(
        onDismissRequest = { vm.editing = null },
        title = { Text("Editar texto") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 2, maxLines = 8, label = { Text("Texto") })
                Spacer(Modifier.height(10.dp))
                FontStatus(plan, vm.fontsReady)
                Spacer(Modifier.height(10.dp))
                FamilyPicker(families, forcedFamily, "Automática (fuente original)") { forcedFamily = it }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        sizeStr, { sizeStr = it.filter { c -> c.isDigit() || c == '.' || c == ',' } },
                        Modifier.width(110.dp), singleLine = true, label = { Text("Tamaño") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("pt  (original ${origSize})", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(10.dp))
                Text("Color", fontSize = 13.sp)
                Spacer(Modifier.height(4.dp))
                ColorRow(color, true) { color = it }
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = { vm.deleteBlock(page, block) }) { Text("Borrar este texto", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = plan != null, onClick = {
                val p = plan ?: return@TextButton
                val sz = sizeStr.replace(',', '.').toFloatOrNull()
                val newSize = if (sz != null && kotlin.math.abs(sz - origSize) > 0.05f) sz else null
                vm.applyEdit(page, block, text, p, newSize, color)
            }) { Text("Aplicar") }
        },
        dismissButton = { TextButton(onClick = { vm.editing = null }) { Text("Cancelar") } },
    )
}

@Composable
private fun FontStatus(plan: FontPlan?, ready: Boolean) {
    val bg: Color
    val fg: Color
    val title: String
    val detail: String
    when {
        plan == null -> {
            bg = MaterialTheme.colorScheme.surfaceVariant; fg = MaterialTheme.colorScheme.onSurfaceVariant
            title = if (ready) "Revisando la fuente…" else "Analizando las fuentes del documento…"; detail = ""
        }
        plan.exactLook -> {
            bg = Color(0xFFE8F5E9); fg = Color(0xFF1B5E20)
            title = "Se conserva la fuente original"
            detail = plan.label
        }
        else -> {
            bg = Color(0xFFFFF8E1); fg = Color(0xFF8D5A00)
            val miss = (plan as? FontPlan.FromFile)?.missingFromOriginal.orEmpty()
            title = "La fuente del PDF no trae todas las letras"
            detail = (if (miss.isNotEmpty()) "Faltan: ${miss.take(20).joinToString(" ")}\n" else "") +
                "Se usará: ${plan.label}\nPara que quede idéntico, agrega la fuente original en \"Mis fuentes\"."
        }
    }
    Row(Modifier.fillMaxWidth().background(bg, RoundedCornerShape(10.dp)).padding(10.dp)) {
        if (plan != null) {
            Icon(if (plan.exactLook) Icons.Default.CheckCircle else Icons.Default.Warning, null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Column {
            Text(title, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            if (detail.isNotEmpty()) Text(detail, color = fg, fontSize = 12.sp)
        }
    }
}

/** Agregar texto nuevo en un punto de la página. */
@Composable
fun AddTextDialog(vm: AppViewModel, page: Int, x: Float, y: Float) {
    var text by remember { mutableStateOf("") }
    var family by remember { mutableStateOf("Liberation Sans") }
    var families by remember { mutableStateOf(emptyList<String>()) }
    var bold by remember { mutableStateOf(false) }
    var italic by remember { mutableStateOf(false) }
    var sizeStr by remember { mutableStateOf("12") }
    var color by remember { mutableStateOf<Long?>(0xFF000000L) }
    LaunchedEffect(Unit) { families = vm.choosableFamilies() }
    AlertDialog(
        onDismissRequest = { vm.addTextAt = null },
        title = { Text("Agregar texto") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 2, label = { Text("Texto") })
                Spacer(Modifier.height(8.dp))
                FamilyPicker(families, family, null) { family = it ?: "Liberation Sans" }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(bold, { bold = it }); Text("Negrita")
                    Spacer(Modifier.width(8.dp))
                    Checkbox(italic, { italic = it }); Text("Cursiva")
                }
                OutlinedTextField(
                    sizeStr, { sizeStr = it.filter { c -> c.isDigit() || c == '.' } }, Modifier.width(110.dp),
                    singleLine = true, label = { Text("Tamaño") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                Spacer(Modifier.height(8.dp))
                ColorRow(color, false) { color = it }
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                vm.addText(page, x, y, text, family, bold, italic, sizeStr.toFloatOrNull() ?: 12f, color ?: 0xFF000000L)
            }) { Text("Agregar") }
        },
        dismissButton = { TextButton(onClick = { vm.addTextAt = null }) { Text("Cancelar") } },
    )
}

@Composable
fun WatermarkDialog(vm: AppViewModel, onClose: () -> Unit) {
    var text by remember { mutableStateOf("CONFIDENCIAL") }
    var size by remember { mutableFloatStateOf(60f) }
    var alpha by remember { mutableFloatStateOf(0.25f) }
    var angle by remember { mutableFloatStateOf(45f) }
    var color by remember { mutableStateOf<Long?>(0xFFC62828L) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Marca de agua") },
        text = {
            Column {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Texto") })
                Text("Tamaño: ${size.roundToInt()} pt"); Slider(size, { size = it }, valueRange = 20f..140f)
                Text("Transparencia: ${(alpha * 100).roundToInt()}%"); Slider(alpha, { alpha = it }, valueRange = 0.05f..1f)
                Text("Ángulo: ${angle.roundToInt()}°"); Slider(angle, { angle = it }, valueRange = 0f..90f)
                ColorRow(color, false) { color = it }
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                val rgb = (color ?: 0xFF000000L) and 0xFFFFFFL
                val a = (alpha * 255).roundToInt().toLong() shl 24
                vm.watermark(text, size, a or rgb, angle)
                onClose()
            }) { Text("Aplicar a todas las páginas") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } },
    )
}

@Composable
fun SplitDialog(vm: AppViewModel, onClose: () -> Unit) {
    var every by remember { mutableStateOf("1") }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u ->
        if (u != null) vm.split(every.toIntOrNull()?.coerceAtLeast(1) ?: 1, u)
        onClose()
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Dividir PDF") },
        text = {
            Column {
                Text("El documento tiene ${vm.pageCount} páginas. ¿Cuántas páginas por archivo?")
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(every, { every = it.filter(Char::isDigit) }, singleLine = true, label = { Text("Páginas por archivo") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Spacer(Modifier.height(6.dp))
                Text("Luego elige la carpeta donde se guardarán los archivos.", fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = { tree.launch(null) }) { Text("Elegir carpeta") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } },
    )
}

@Composable
fun GotoDialog(count: Int, onClose: () -> Unit, onGo: (Int) -> Unit) {
    var n by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Ir a página") },
        text = {
            OutlinedTextField(n, { n = it.filter(Char::isDigit) }, singleLine = true, label = { Text("1 – $count") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        },
        confirmButton = {
            TextButton(onClick = {
                n.toIntOrNull()?.let { onGo((it - 1).coerceIn(0, count - 1)) }
                onClose()
            }) { Text("Ir") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } },
    )
}

/** Dibujar una firma con el dedo. */
@Composable
fun SignatureDialog(onClose: () -> Unit, onDone: (Bitmap) -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var ink by remember { mutableStateOf(0xFF1A3D8FL) }
    var canvasSize by remember { mutableStateOf(IntSize(1, 1)) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Tu firma") },
        text = {
            Column {
                Box(
                    Modifier.fillMaxWidth().height(200.dp).background(Color.White, RoundedCornerShape(8.dp))
                        .border(1.dp, Color.Gray, RoundedCornerShape(8.dp))
                        .onSizeChanged { canvasSize = it }
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { current = listOf(it) },
                                onDrag = { ch, _ -> ch.consume(); current = current + ch.position },
                                onDragEnd = { if (current.size > 1) strokes += current; current = emptyList() },
                            )
                        },
                ) {
                    Canvas(Modifier.matchParentSize()) {
                        for (s in strokes + listOf(current)) {
                            if (s.size < 2) continue
                            val p = Path().apply { moveTo(s[0].x, s[0].y); s.drop(1).forEach { lineTo(it.x, it.y) } }
                            drawPath(p, Color(ink.toInt()), style = Stroke(6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                    if (strokes.isEmpty() && current.isEmpty()) Text("Firma aquí", Modifier.align(Alignment.Center), color = Color.LightGray)
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ColorRow(ink, false) { ink = it ?: ink }
                }
                TextButton(onClick = { strokes.clear() }) { Text("Borrar y volver a firmar") }
            }
        },
        confirmButton = {
            TextButton(enabled = strokes.isNotEmpty(), onClick = {
                renderSignature(strokes, canvasSize, ink.toInt())?.let(onDone)
            }) { Text("Colocar en el PDF") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } },
    )
}


private fun renderSignature(strokes: List<List<Offset>>, size: IntSize, color: Int): Bitmap? {
    val pts = strokes.flatten()
    if (pts.isEmpty()) return null
    val pad = 10f
    val minX = (pts.minOf { it.x } - pad).coerceAtLeast(0f)
    val minY = (pts.minOf { it.y } - pad).coerceAtLeast(0f)
    val maxX = (pts.maxOf { it.x } + pad).coerceAtMost(size.width.toFloat())
    val maxY = (pts.maxOf { it.y } + pad).coerceAtMost(size.height.toFloat())
    val w = (maxX - minX).roundToInt().coerceAtLeast(2)
    val h = (maxY - minY).roundToInt().coerceAtLeast(2)
    val scale = 2f
    val bmp = Bitmap.createBitmap((w * scale).toInt(), (h * scale).toInt(), Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val paint = Paint().apply {
        this.color = color; isAntiAlias = true; style = Paint.Style.STROKE
        strokeWidth = 6f * scale; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    for (s in strokes) {
        if (s.size < 2) continue
        val p = android.graphics.Path()
        p.moveTo((s[0].x - minX) * scale, (s[0].y - minY) * scale)
        s.drop(1).forEach { p.lineTo((it.x - minX) * scale, (it.y - minY) * scale) }
        c.drawPath(p, paint)
    }
    return bmp
}

/** Muestra qué fuentes usa el PDF y cómo se reemplazarían. */
@Composable
fun DocFontsDialog(vm: AppViewModel, onClose: () -> Unit) {
    var list by remember { mutableStateOf<List<PdfDoc.DocFont>?>(null) }
    LaunchedEffect(Unit) { list = vm.docFonts() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Fuentes del documento") },
        text = {
            val l = list
            if (l == null) Text("Analizando…") else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    Text(
                        "Si editas usando solo letras que ya existen en el PDF, se usa la fuente original. " +
                            "Si faltan letras, se usa la columna de la derecha.",
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                items(l) { f ->
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(f.name, fontWeight = FontWeight.SemiBold)
                        Text(
                            (if (f.embedded) "Incrustada · ${f.chars} letras distintas" else "No incrustada (estándar)") +
                                "\nSi faltan letras: ${f.replacement}" + if (f.exact) " ✓ misma fuente" else " (gemela)",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cerrar") } },
    )
}

@Suppress("unused")
private fun Color.argbLong(): Long = this.toArgb().toLong() and 0xFFFFFFFFL
