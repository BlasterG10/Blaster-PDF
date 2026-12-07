package com.blaster.pdf.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blaster.pdf.engine.Block
import com.blaster.pdf.engine.FontPlan
import com.blaster.pdf.engine.REF_W
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Línea base del bloque en coordenadas de referencia. */
fun baselineRef(b: Block): Float {
    val o = b.first
    val pr = o.pageRect
    val h = pr.top - pr.bottom
    if (h <= 0f || o.rect.height() <= 0f) return b.rect.bottom
    return o.rect.top + (pr.top - o.matrix[5]) * (o.rect.height() / h)
}

/** Color de fondo alrededor del bloque (para tapar el texto original mientras se escribe). */
fun sampleBackground(bmp: Bitmap?, b: Block, scaleToBmp: Float): Color {
    if (bmp == null) return Color.White
    val r = b.rect
    val pts = ArrayList<Pair<Int, Int>>()
    val l = (r.left * scaleToBmp).toInt() - 3
    val t = (r.top * scaleToBmp).toInt() - 3
    val rr = (r.right * scaleToBmp).toInt() + 3
    val bb = (r.bottom * scaleToBmp).toInt() + 3
    for (k in 0..8) {
        val x = l + (rr - l) * k / 8
        pts += x to t
        pts += x to bb
    }
    for (k in 0..4) {
        val y = t + (bb - t) * k / 4
        pts += l to y
        pts += rr to y
    }
    val counts = HashMap<Int, Int>()
    for ((x, y) in pts) {
        if (x !in 0 until bmp.width || y !in 0 until bmp.height) continue
        val c = bmp.getPixel(x, y) or 0xFF000000.toInt()
        // agrupar colores parecidos
        val q = c and 0xFFF0F0F0.toInt()
        counts[q] = (counts[q] ?: 0) + 1
    }
    val best = counts.maxByOrNull { it.value }?.key ?: return Color.White
    // devolver el píxel real más parecido al grupo ganador
    for ((x, y) in pts) {
        if (x !in 0 until bmp.width || y !in 0 until bmp.height) continue
        val c = bmp.getPixel(x, y) or 0xFF000000.toInt()
        if (c and 0xFFF0F0F0.toInt() == best) return Color(c)
    }
    return Color.White
}

/** El cuadro de texto que se dibuja encima de la página, en la misma posición y fuente. */
@Composable
fun InlineField(vm: AppViewModel, e: InlineEdit, widthPx: Int, pageWidthPt: Float, bg: Color) {
    val density = LocalDensity.current
    val scale = widthPx.toFloat() / REF_W
    val fontPx = e.sizePt * widthPx / pageWidthPt
    val fontSp = with(density) { fontPx.toSp() }
    val r = e.block.rect
    val base = baselineRef(e.block)
    var firstBaseline by remember(e) { mutableFloatStateOf(fontPx * 0.8f) }
    val x = (r.left + e.offset.x) * scale
    val y = (base + e.offset.y) * scale - firstBaseline
    val focus = remember(e) { FocusRequester() }
    val primary = MaterialTheme.colorScheme.primary
    val argb = e.color ?: e.block.first.argb.takeIf { !e.isNew } ?: 0xFF000000L
    val tf = vm.typefaceFor(e)

    LaunchedEffect(e) {
        delay(50)
        try { focus.requestFocus() } catch (_: Throwable) {}
    }
    LaunchedEffect(e, e.value.text, e.forcedFamily) {
        if (e.isNew) return@LaunchedEffect
        delay(220)
        vm.refreshPlan(e)
    }

    val minW = with(density) { (r.width() * scale).toDp() }
    Box(Modifier.offset { IntOffset(x.roundToInt(), y.roundToInt()) }) {
        BasicTextField(
            value = e.value,
            onValueChange = { e.value = it },
            textStyle = TextStyle(
                fontSize = fontSp,
                lineHeight = fontSp * 1.2f,
                fontFamily = tf?.let { FontFamily(it) } ?: FontFamily.Default,
                color = Color(argb.toInt()),
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
            cursorBrush = SolidColor(primary),
            modifier = Modifier
                .focusRequester(focus)
                .widthIn(min = minW)
                .drawBehind {
                    val pad = 4.dp.toPx()
                    drawRoundRect(bg, Offset(-pad, -pad), Size(size.width + 2 * pad, size.height + 2 * pad), CornerRadius(pad))
                    drawRoundRect(primary, Offset(-pad, -pad), Size(size.width + 2 * pad, size.height + 2 * pad), CornerRadius(pad), style = Stroke(1.5.dp.toPx()))
                },
            onTextLayout = { tl ->
                firstBaseline = tl.firstBaseline
                val fx = x / scale
                val fy = y / scale
                e.fieldRect = android.graphics.RectF(fx, fy, fx + tl.size.width / scale, fy + tl.size.height / scale)
                e.pendingTap?.let { tap ->
                    val local = Offset((tap.x - r.left) * scale, tap.y * scale - y)
                    val off = tl.getOffsetForPosition(local)
                    e.value = e.value.copy(selection = TextRange(off))
                    e.pendingTap = null
                }
            },
        )
        // Asa para arrastrar el texto mientras se edita
        Box(
            Modifier
                .offset { IntOffset(-(6.dp.roundToPx()), -(34.dp.roundToPx())) }
                .size(24.dp)
                .background(primary, CircleShape)
                .pointerInput(e) {
                    detectDragGestures { ch, amount ->
                        ch.consume()
                        e.offset = e.offset + Offset(amount.x / scale, amount.y / scale)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.DragIndicator, "Mover", tint = Color.White, modifier = Modifier.size(16.dp))
        }
    }
}

private val QUICK_COLORS = listOf(0xFF000000L, 0xFF1C1C1EL, 0xFF0A6CFFL, 0xFFD93025L, 0xFF1E8E3EL, 0xFF8E8E93L, 0xFFFFFFFFL)

/** Barra de herramientas que aparece encima del teclado mientras se escribe. */
@Composable
fun InlineToolbar(vm: AppViewModel, e: InlineEdit) {
    var fontMenu by remember { mutableStateOf(false) }
    var colorMenu by remember { mutableStateOf(false) }
    var families by remember { mutableStateOf(emptyList<String>()) }
    var info by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { families = vm.choosableFamilies() }
    val plan = e.plan

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        shadowElevation = 12.dp,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp)) {
            // Estado de la fuente
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (bg, fg, label) = when {
                    e.isNew -> Triple(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, "Texto nuevo · ${e.forcedFamily ?: "Liberation Sans"}")
                    plan == null -> Triple(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, if (vm.fontsReady) "Revisando fuente…" else "Analizando fuentes…")
                    plan.exactLook -> Triple(Color(0x1F34C759), Color(0xFF1E8E3E), "Fuente original · ${e.block.first.cleanFontName}")
                    else -> Triple(Color(0x26FF9F0A), Color(0xFFB26A00), "Fuente parecida · ${(plan as? FontPlan.FromFile)?.entry?.label ?: ""}")
                }
                Row(
                    Modifier.weight(1f).background(bg, RoundedCornerShape(10.dp)).clickable { info = !info }.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (plan?.exactLook == true || e.isNew) Icons.Default.CheckCircle else Icons.Default.Info, null, tint = fg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
                Spacer(Modifier.width(6.dp))
                IconButton(onClick = { vm.cancelInline() }) { Icon(Icons.Default.Close, "Cancelar") }
                FilledIconButton(onClick = { vm.commitInline() }) { Icon(Icons.Default.Check, "Listo") }
            }
            if (info && plan != null && !e.isNew) {
                val miss = (plan as? FontPlan.FromFile)?.missingFromOriginal.orEmpty()
                Text(
                    if (plan.exactLook) plan.label
                    else (if (miss.isNotEmpty()) "La fuente del PDF no trae: ${miss.take(20).joinToString(" ")}. " else "") +
                        "Se usará ${plan.label}. Agrega la fuente original en \"Mis fuentes\" para que quede idéntico.",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                )
            }
            Spacer(Modifier.size(6.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // Fuente
                Box {
                    ToolPill(e.forcedFamily?.let { if (e.isNew) it else "Aa $it" } ?: "Aa Original") { fontMenu = true }
                    DropdownMenu(fontMenu, { fontMenu = false }, modifier = Modifier.heightIn(max = 360.dp)) {
                        if (!e.isNew) DropdownMenuItem(text = { Text("Original (automática)", fontWeight = FontWeight.SemiBold) }, onClick = { fontMenu = false; e.forcedFamily = null })
                        families.forEach { f ->
                            DropdownMenuItem(text = { Text(f) }, onClick = {
                                fontMenu = false
                                if (e.isNew) vm.setNewTextFamily(e, f) else e.forcedFamily = f
                            })
                        }
                    }
                }
                VerticalDivider(Modifier.padding(vertical = 8.dp).heightIn(max = 24.dp))
                // Tamaño
                IconButton(onClick = { e.sizePt = (e.sizePt - 0.5f).coerceAtLeast(3f) }) { Icon(Icons.Default.Remove, "Más pequeño") }
                Text("${(e.sizePt * 10).roundToInt() / 10f} pt", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                IconButton(onClick = { e.sizePt = (e.sizePt + 0.5f).coerceAtMost(200f) }) { Icon(Icons.Default.Add, "Más grande") }
                VerticalDivider(Modifier.padding(vertical = 8.dp).heightIn(max = 24.dp))
                // Color
                Box {
                    val cur = e.color ?: e.block.first.argb.takeIf { !e.isNew } ?: 0xFF000000L
                    Box(
                        Modifier.size(30.dp).background(Color(cur.toInt()), CircleShape)
                            .border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                            .clickable { colorMenu = true },
                    )
                    DropdownMenu(colorMenu, { colorMenu = false }) {
                        Row(Modifier.padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!e.isNew) Box(
                                Modifier.size(30.dp).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable { e.color = null; colorMenu = false },
                                contentAlignment = Alignment.Center,
                            ) { Text("orig", fontSize = 9.sp) }
                            QUICK_COLORS.forEach { c ->
                                Box(
                                    Modifier.size(30.dp).background(Color(c.toInt()), CircleShape)
                                        .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                                        .clickable { e.color = c; colorMenu = false },
                                )
                            }
                        }
                    }
                }
                VerticalDivider(Modifier.padding(vertical = 8.dp).heightIn(max = 24.dp))
                IconButton(onClick = { if (e.isNew) vm.cancelInline() else vm.deleteInline() }) {
                    Icon(Icons.Default.DeleteOutline, "Borrar texto", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun ToolPill(text: String, onClick: () -> Unit) {
    Text(
        text,
        Modifier.background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(10.dp)).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1,
    )
}
