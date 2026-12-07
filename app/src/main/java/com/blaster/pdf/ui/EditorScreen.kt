package com.blaster.pdf.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blaster.pdf.engine.Block
import com.blaster.pdf.engine.REF_W
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.min

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }

    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { it?.let(vm::saveAs) }
    val exportImg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { u ->
        u?.let { vm.exportPageImage(listState.firstVisibleItemIndex, it) }
    }
    val mergePick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::mergePdf) }
    val imagePick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) {
            val bmp = vm.decodeBitmap(u, 1600)
            if (bmp != null) {
                vm.pendingImage = bmp
                vm.setEditMode(Mode.PLACE_IMAGE)
                vm.toast("Toca la página donde quieres poner la imagen")
            }
        }
    }
    val baseName = vm.docName.removeSuffix(".pdf").removeSuffix(".PDF")

    LaunchedEffect(vm.jumpTo) {
        vm.jumpTo?.let { listState.scrollToItem(it); vm.jumpTo = null }
    }

    BackHandler {
        when {
            vm.mode != Mode.VIEW -> vm.setEditMode(Mode.VIEW)
            vm.dirty -> dialog = "exit"
            else -> vm.closeDoc()
        }
    }

    Scaffold(
        topBar = {
            if (searching) {
                SearchBar(vm) { searching = false; vm.search("") }
            } else {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { if (vm.dirty) dialog = "exit" else vm.closeDoc() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                    },
                    title = {
                        Column {
                            Text(vm.docName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 17.sp)
                            Text(
                                "Página ${listState.firstVisibleItemIndex + 1} de ${vm.pageCount}" + if (vm.dirty) " · sin guardar" else "",
                                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = vm::undo, enabled = vm.canUndo) { Icon(Icons.AutoMirrored.Filled.Undo, "Deshacer") }
                        IconButton(onClick = vm::redo, enabled = vm.canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, "Rehacer") }
                        IconButton(onClick = { searching = true }) { Icon(Icons.Default.Search, "Buscar") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Más") }
                            DropdownMenu(menu, { menu = false }) {
                                MenuItem("Guardar") { menu = false; vm.save { saveAs.launch(vm.docName.ifBlank { "documento.pdf" }) } }
                                MenuItem("Guardar como…") { menu = false; saveAs.launch("${baseName}_editado.pdf") }
                                MenuItem("Compartir") { menu = false; vm.shareIntent { ctx.startActivity(it) } }
                                HorizontalDivider()
                                MenuItem("Páginas (ordenar, rotar, borrar…)") { menu = false; vm.screen = Screen.PAGES }
                                MenuItem("Unir otro PDF al final") { menu = false; mergePick.launch(arrayOf("application/pdf")) }
                                MenuItem("Dividir PDF") { menu = false; dialog = "split" }
                                MenuItem("Marca de agua") { menu = false; dialog = "watermark" }
                                MenuItem("Exportar página como imagen") { menu = false; exportImg.launch("${baseName}_pag${listState.firstVisibleItemIndex + 1}.png") }
                                MenuItem("Ir a página…") { menu = false; dialog = "goto" }
                                HorizontalDivider()
                                MenuItem("Fuentes del documento") { menu = false; dialog = "fonts" }
                                MenuItem("Mis fuentes") { menu = false; vm.screen = Screen.FONTS }
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            Column {
                SelectionBar(vm)
                NavigationBar {
                    ModeItem(vm, Mode.VIEW, Icons.Default.Visibility, "Ver")
                    ModeItem(vm, Mode.EDIT, Icons.Default.Edit, "Editar")
                    ModeItem(vm, Mode.ADD_TEXT, Icons.Default.TextFields, "Texto")
                    NavigationBarItem(
                        selected = vm.mode == Mode.PLACE_IMAGE && vm.pendingImage != null && dialog == null,
                        onClick = { imagePick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        icon = { Icon(Icons.Default.Image, null) }, label = { Text("Imagen") },
                    )
                    NavigationBarItem(selected = false, onClick = { dialog = "sign" }, icon = { Icon(Icons.Default.Draw, null) }, label = { Text("Firma") })
                    ModeItem(vm, Mode.HIGHLIGHT, Icons.Default.FormatColorFill, "Marcar")
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))) {
            PdfPages(vm, listState)
            ModeHint(vm)
        }
    }

    vm.editing?.let { (page, block) -> EditTextDialog(vm, page, block) }
    vm.addTextAt?.let { (page, x, y) -> AddTextDialog(vm, page, x, y) }
    when (dialog) {
        "exit" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("¿Salir sin guardar?") },
            text = { Text("Tienes cambios sin guardar en este PDF.") },
            confirmButton = { TextButton(onClick = { dialog = null; vm.save { saveAs.launch("${baseName}_editado.pdf") } }) { Text("Guardar") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { dialog = null; vm.closeDoc() }) { Text("Salir sin guardar") }
                    TextButton(onClick = { dialog = null }) { Text("Cancelar") }
                }
            },
        )
        "watermark" -> WatermarkDialog(vm) { dialog = null }
        "split" -> SplitDialog(vm) { dialog = null }
        "goto" -> GotoDialog(vm.pageCount, { dialog = null }) { p -> scope.launch { listState.scrollToItem(p) } }
        "sign" -> SignatureDialog({ dialog = null }) { bmp ->
            dialog = null
            vm.pendingImage = bmp
            vm.setEditMode(Mode.PLACE_IMAGE)
            vm.toast("Toca la página donde quieres poner la firma")
        }
        "fonts" -> DocFontsDialog(vm) { dialog = null }
    }
}

@Composable
private fun MenuItem(text: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, onClick = onClick)
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.ModeItem(vm: AppViewModel, m: Mode, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    NavigationBarItem(
        selected = vm.mode == m,
        onClick = {
            vm.setEditMode(m)
            when (m) {
                Mode.EDIT -> vm.toast("Toca un texto para editarlo. Mantén presionado y arrastra para moverlo.")
                Mode.ADD_TEXT -> vm.toast("Toca donde quieres escribir")
                Mode.HIGHLIGHT -> vm.toast("Toca una línea de texto para resaltarla")
                else -> {}
            }
        },
        icon = { Icon(icon, null) },
        label = { Text(label) },
    )
}

@Composable
private fun ModeHint(vm: AppViewModel) {
    val t = when (vm.mode) {
        Mode.EDIT -> if (!vm.fontsReady) "Analizando fuentes del documento…" else null
        Mode.PLACE_IMAGE -> "Toca la página para colocar"
        else -> null
    } ?: return
    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.TopCenter) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.inverseSurface) {
            Text(t, Modifier.padding(horizontal = 14.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.inverseOnSurface, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SelectionBar(vm: AppViewModel) {
    val (page, b) = vm.selected ?: return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (b.isImage) "Imagen" else "Texto", Modifier.padding(start = 8.dp).weight(1f), fontWeight = FontWeight.SemiBold)
            TextButton(onClick = { vm.scaleBlock(page, b, 1.15f) }) { Text("Agrandar") }
            TextButton(onClick = { vm.scaleBlock(page, b, 0.87f) }) { Text("Achicar") }
            TextButton(onClick = { vm.deleteBlock(page, b) }) { Text("Borrar") }
            IconButton(onClick = { vm.selected = null }) { Icon(Icons.Default.Close, "Cerrar") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(vm: AppViewModel, onClose: () -> Unit) {
    var q by remember { mutableStateOf(vm.searchQuery) }
    TopAppBar(
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Cerrar") } },
        title = {
            OutlinedTextField(
                q, { q = it }, singleLine = true, placeholder = { Text("Buscar en el PDF") },
                modifier = Modifier.fillMaxWidth(),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { vm.search(q) }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
            )
        },
        actions = { IconButton(onClick = { vm.search(q) }) { Icon(Icons.Default.Search, "Buscar") } },
    )
}

/** Lista de páginas con zoom (pellizcar). */
@Composable
private fun PdfPages(vm: AppViewModel, listState: androidx.compose.foundation.lazy.LazyListState) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val density = LocalDensity.current
        val viewW = constraints.maxWidth
        var zoom by remember { mutableFloatStateOf(1f) }
        val hScroll = rememberScrollState()
        val padPx = with(density) { 8.dp.toPx() }
        val pageW = ((viewW - 2 * padPx) * zoom).toInt().coerceAtLeast(100)
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                val z = event.calculateZoom()
                                if (z != 1f) zoom = (zoom * z).coerceIn(1f, 5f)
                                event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .horizontalScroll(hScroll, enabled = zoom > 1.01f),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.width(with(density) { (pageW + 2 * padPx).toDp() }).fillMaxHeight(),
                contentPadding = PaddingValues(8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(vm.pageCount, key = { "${vm.docVersion}-$it" }) { i -> PageView(vm, i, pageW) }
            }
        }
    }
}

@Composable
private fun PageView(vm: AppViewModel, i: Int, widthPx: Int) {
    val doc = vm.doc ?: return
    val size = doc.sizes.getOrNull(i) ?: return
    val density = LocalDensity.current
    val heightPx = (widthPx * size.height / size.width)
    val ver = vm.pageVersions[i] ?: 0
    val renderW = min(3000, (ceil(widthPx / 360.0) * 360).toInt())
    var bmp by remember(vm.docVersion, i) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(vm.docVersion, i, renderW, ver) {
        vm.render(i, renderW)?.let { bmp = it.asImageBitmap() }
    }
    val editing = vm.mode != Mode.VIEW
    LaunchedEffect(vm.docVersion, i, editing, ver) {
        if (editing && vm.blocks[i] == null) vm.loadBlocks(i)
    }
    val blocks = if (editing) vm.blocks[i].orEmpty() else emptyList()
    val scale = widthPx.toFloat() / REF_W
    var drag by remember { mutableStateOf<Pair<Block, Offset>?>(null) }
    val hits = vm.searchResults[i].orEmpty()
    val primary = MaterialTheme.colorScheme.primary

    fun hit(p: Offset, textOnly: Boolean = false): Block? {
        val x = p.x / scale
        val y = p.y / scale
        return blocks.filter { (!textOnly || it.isText) && x >= it.rect.left - 6 && x <= it.rect.right + 6 && y >= it.rect.top - 6 && y <= it.rect.bottom + 6 }
            .minByOrNull { it.rect.width() * it.rect.height() }
    }

    var mod = Modifier
        .size(with(density) { widthPx.toDp() }, with(density) { heightPx.toDp() })
        .background(Color.White)
    if (editing) {
        mod = mod
            .pointerInput(vm.mode, blocks) {
                detectTapGestures { p ->
                    when (vm.mode) {
                        Mode.EDIT -> {
                            val b = hit(p)
                            when {
                                b == null -> vm.selected = null
                                b.isImage -> vm.selected = i to b
                                !b.hasUnicode -> {
                                    vm.selected = i to b
                                    vm.toast("Este texto no trae sus letras legibles; puedes moverlo o borrarlo.")
                                }
                                else -> vm.editing = i to b
                            }
                        }
                        Mode.ADD_TEXT -> vm.addTextAt = Triple(i, p.x / scale, p.y / scale)
                        Mode.PLACE_IMAGE -> vm.placeImage(i, p.x / scale, p.y / scale)
                        Mode.HIGHLIGHT -> hit(p, textOnly = true)?.let { vm.highlight(i, it) }
                        else -> {}
                    }
                }
            }
            .pointerInput(vm.mode, blocks) {
                if (vm.mode != Mode.EDIT) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragStart = { p -> hit(p)?.let { drag = it to Offset.Zero } },
                    onDrag = { change, amount ->
                        val d = drag ?: return@detectDragGesturesAfterLongPress
                        change.consume()
                        drag = d.first to (d.second + amount)
                    },
                    onDragEnd = {
                        drag?.let { (b, off) -> vm.moveBlock(i, b, off.x / scale, off.y / scale) }
                        drag = null
                    },
                    onDragCancel = { drag = null },
                )
            }
    }

    Box(mod) {
        bmp?.let { Image(it, null, Modifier.fillMaxSize()) }
        Canvas(Modifier.fillMaxSize()) {
            for (r in hits) {
                drawRect(Color(0x66FFD600), Offset(r.left * scale, r.top * scale), Size(r.width() * scale, r.height() * scale))
            }
            if (editing) {
                val sel = vm.selected?.takeIf { it.first == i }?.second
                for (b in blocks) {
                    val tl = Offset(b.rect.left * scale - 2, b.rect.top * scale - 2)
                    val sz = Size(b.rect.width() * scale + 4, b.rect.height() * scale + 4)
                    val isSel = sel?.id == b.id
                    if (b.isText) {
                        drawRect(primary.copy(alpha = if (isSel) 0.22f else 0.06f), tl, sz)
                        drawRect(primary.copy(alpha = if (isSel) 1f else 0.45f), tl, sz, style = Stroke(if (isSel) 4f else 1.5f))
                    } else {
                        drawRect(Color(0xFF1E88E5), tl, sz, style = Stroke(if (isSel) 5f else 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
                    }
                }
                drag?.let { (b, off) ->
                    drawRect(primary, Offset(b.rect.left * scale + off.x, b.rect.top * scale + off.y), Size(b.rect.width() * scale, b.rect.height() * scale), style = Stroke(4f))
                }
            }
        }
        Text(
            "${i + 1}",
            Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0x88000000), RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            color = Color.White, fontSize = 11.sp,
        )
    }
}
