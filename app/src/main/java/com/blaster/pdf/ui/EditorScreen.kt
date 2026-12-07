package com.blaster.pdf.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
            }
        }
    }
    val baseName = vm.docName.removeSuffix(".pdf").removeSuffix(".PDF")

    LaunchedEffect(vm.jumpTo) {
        vm.jumpTo?.let { listState.scrollToItem(it); vm.jumpTo = null }
    }

    BackHandler {
        when {
            vm.inline != null -> vm.commitInline()
            vm.mode != Mode.VIEW -> vm.setEditMode(Mode.VIEW)
            vm.dirty -> dialog = "exit"
            else -> vm.closeDoc()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (searching) {
                SearchBar(vm) { searching = false; vm.search("") }
            } else {
                Column {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                        navigationIcon = {
                            IconButton(onClick = { if (vm.dirty) dialog = "exit" else vm.closeDoc() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") }
                        },
                        title = {
                            Column {
                                Text(vm.docName, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${listState.firstVisibleItemIndex + 1} de ${vm.pageCount}" + if (vm.dirty) "  ·  Sin guardar" else "",
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        actions = {
                            IconButton(onClick = vm::undo, enabled = vm.canUndo || vm.inline != null) { Icon(Icons.AutoMirrored.Filled.Undo, "Deshacer") }
                            IconButton(onClick = vm::redo, enabled = vm.canRedo) { Icon(Icons.AutoMirrored.Filled.Redo, "Rehacer") }
                            IconButton(onClick = { searching = true }) { Icon(Icons.Outlined.Search, "Buscar") }
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreHoriz, "Más") }
                                DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(16.dp)) {
                                    MenuItem("Guardar") { menu = false; vm.save { saveAs.launch(vm.docName.ifBlank { "documento.pdf" }) } }
                                    MenuItem("Guardar como…") { menu = false; saveAs.launch("${baseName}_editado.pdf") }
                                    MenuItem("Compartir") { menu = false; vm.shareIntent { ctx.startActivity(it) } }
                                    HorizontalDivider()
                                    MenuItem("Páginas") { menu = false; vm.commitInline(); vm.screen = Screen.PAGES }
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
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
        bottomBar = {
            val e = vm.inline
            Column(Modifier.imePadding()) {
                when {
                    e != null -> InlineToolbar(vm, e)
                    vm.selected != null -> SelectionBar(vm)
                    else -> FloatingTools(vm, onImage = {
                        imagePick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }, onSign = { dialog = "sign" })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            PdfPages(vm, listState)
            ModeHint(vm)
        }
    }

    when (dialog) {
        "exit" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("¿Salir sin guardar?") },
            text = { Text("Tienes cambios sin guardar en este PDF.") },
            confirmButton = { TextButton(onClick = { dialog = null; vm.save { saveAs.launch("${baseName}_editado.pdf") } }) { Text("Guardar") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { dialog = null; vm.closeDoc() }) { Text("No guardar", color = MaterialTheme.colorScheme.error) }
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
        }
        "fonts" -> DocFontsDialog(vm) { dialog = null }
    }
}

@Composable
private fun MenuItem(text: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, onClick = onClick)
}

/** Barra de herramientas flotante (estilo iOS). */
@Composable
private fun FloatingTools(vm: AppViewModel, onImage: () -> Unit, onSign: () -> Unit) {
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 10.dp,
        ) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Tool(Icons.Outlined.PanTool, "Ver", vm.mode == Mode.VIEW) { vm.setEditMode(Mode.VIEW) }
                Tool(Icons.Outlined.Edit, "Editar", vm.mode == Mode.EDIT) { vm.setEditMode(Mode.EDIT) }
                Tool(Icons.Outlined.TextFields, "Texto", vm.mode == Mode.ADD_TEXT) { vm.setEditMode(Mode.ADD_TEXT) }
                Tool(Icons.Outlined.Image, "Imagen", vm.mode == Mode.PLACE_IMAGE && vm.pendingImage != null) { onImage() }
                Tool(Icons.Outlined.Draw, "Firma", false) { onSign() }
                Tool(Icons.Outlined.BorderColor, "Resaltar", vm.mode == Mode.HIGHLIGHT) { vm.setEditMode(Mode.HIGHLIGHT) }
            }
        }
    }
}

@Composable
private fun Tool(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Column(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = if (selected) primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(
            label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModeHint(vm: AppViewModel) {
    val t = when {
        vm.inline != null -> null
        vm.mode == Mode.EDIT && !vm.fontsReady -> "Analizando las fuentes del documento…"
        vm.mode == Mode.EDIT -> "Toca un texto para escribir · Mantén presionado para mover"
        vm.mode == Mode.ADD_TEXT -> "Toca donde quieres escribir"
        vm.mode == Mode.PLACE_IMAGE -> "Toca la página para colocar"
        vm.mode == Mode.HIGHLIGHT -> "Toca una línea para resaltarla"
        else -> null
    } ?: return
    Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.TopCenter) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.88f)) {
            Text(t, Modifier.padding(horizontal = 14.dp, vertical = 7.dp), color = MaterialTheme.colorScheme.inverseOnSurface, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SelectionBar(vm: AppViewModel) {
    val (page, b) = vm.selected ?: return
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 10.dp) {
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (b.isImage) "Imagen" else "Texto", Modifier.padding(horizontal = 8.dp), fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { vm.scaleBlock(page, b, 1.15f) }) { Text("Agrandar") }
                TextButton(onClick = { vm.scaleBlock(page, b, 0.87f) }) { Text("Achicar") }
                TextButton(onClick = { vm.deleteBlock(page, b) }) { Text("Borrar", color = MaterialTheme.colorScheme.error) }
                IconButton(onClick = { vm.selected = null }) { Icon(Icons.Default.Close, "Cerrar") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(vm: AppViewModel, onClose: () -> Unit) {
    var q by remember { mutableStateOf(vm.searchQuery) }
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Cerrar") } },
        title = {
            OutlinedTextField(
                q, { q = it }, singleLine = true, placeholder = { Text("Buscar en el PDF") },
                modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
                shape = RoundedCornerShape(14.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { vm.search(q) }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Search),
            )
        },
        actions = { IconButton(onClick = { vm.search(q) }) { Icon(Icons.Outlined.Search, "Buscar") } },
    )
}

/** Lista de páginas con zoom (pellizcar). */
@Composable
private fun PdfPages(vm: AppViewModel, listState: LazyListState) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val density = LocalDensity.current
        val viewW = constraints.maxWidth
        var zoom by remember { mutableFloatStateOf(1f) }
        val hScroll = rememberScrollState()
        val padPx = with(density) { 12.dp.toPx() }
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
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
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
    val focusManager = LocalFocusManager.current
    val heightPx = (widthPx * size.height / size.width)
    val ver = vm.pageVersions[i] ?: 0
    val renderW = min(3000, (ceil(widthPx / 360.0) * 360).toInt())
    var raw by remember(vm.docVersion, i) { mutableStateOf<Bitmap?>(null) }
    var bmp by remember(vm.docVersion, i) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(vm.docVersion, i, renderW, ver) {
        vm.render(i, renderW)?.let { raw = it; bmp = it.asImageBitmap() }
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
    val inline = vm.inline?.takeIf { it.page == i }

    fun hit(p: Offset, textOnly: Boolean = false): Block? {
        val x = p.x / scale
        val y = p.y / scale
        return blocks.filter { (!textOnly || it.isText) && x >= it.rect.left - 6 && x <= it.rect.right + 6 && y >= it.rect.top - 6 && y <= it.rect.bottom + 6 }
            .minByOrNull { it.rect.width() * it.rect.height() }
    }

    var mod = Modifier
        .size(with(density) { widthPx.toDp() }, with(density) { heightPx.toDp() })
        .shadow(3.dp, RoundedCornerShape(3.dp))
        .background(Color.White)
    if (editing) {
        mod = mod
            .pointerInput(vm.mode, blocks, inline) {
                detectTapGestures { p ->
                    val ref = Offset(p.x / scale, p.y / scale)
                    val open = vm.inline
                    if (open != null && open.page == i) {
                        val fr = open.fieldRect
                        // Tocar dentro del cuadro que se está editando: lo maneja el propio cuadro.
                        if (ref.x >= fr.left - 12 && ref.x <= fr.right + 12 && ref.y >= fr.top - 12 && ref.y <= fr.bottom + 12) return@detectTapGestures
                    }
                    when (vm.mode) {
                        Mode.EDIT -> {
                            val b = hit(p)
                            val cur = vm.inline
                            when {
                                b == null -> {
                                    vm.commitInline()
                                    focusManager.clearFocus()
                                    vm.selected = null
                                }
                                b.isImage -> {
                                    vm.commitInline()
                                    vm.selected = i to b
                                }
                                !b.hasUnicode -> {
                                    vm.commitInline()
                                    vm.selected = i to b
                                    vm.toast("Este texto no trae sus letras legibles; puedes moverlo o borrarlo.")
                                }
                                cur != null && cur.page == i && cur.block.id == b.id -> {}
                                else -> vm.startInline(i, b, ref)
                            }
                        }
                        Mode.ADD_TEXT -> {
                            if (vm.inline != null) {
                                vm.commitInline()
                                focusManager.clearFocus()
                            } else {
                                vm.startNewText(i, ref.x, ref.y)
                            }
                        }
                        Mode.PLACE_IMAGE -> vm.placeImage(i, ref.x, ref.y)
                        Mode.HIGHLIGHT -> hit(p, textOnly = true)?.let { vm.highlight(i, it) }
                        else -> {}
                    }
                }
            }
            .pointerInput(vm.mode, blocks) {
                if (vm.mode != Mode.EDIT) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragStart = { p ->
                        vm.commitInline()
                        hit(p)?.let { drag = it to Offset.Zero }
                    },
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
                drawRoundRect(Color(0x66FFCC00), Offset(r.left * scale, r.top * scale), Size(r.width() * scale, r.height() * scale), CornerRadius(3f))
            }
            if (editing) {
                val sel = vm.selected?.takeIf { it.first == i }?.second
                for (b in blocks) {
                    if (inline != null && inline.block.id == b.id) continue
                    val tl = Offset(b.rect.left * scale - 3, b.rect.top * scale - 3)
                    val sz = Size(b.rect.width() * scale + 6, b.rect.height() * scale + 6)
                    val isSel = sel?.id == b.id
                    if (b.isText) {
                        drawRoundRect(primary.copy(alpha = if (isSel) 0.16f else 0.05f), tl, sz, CornerRadius(5f))
                        drawRoundRect(primary.copy(alpha = if (isSel) 0.9f else 0.28f), tl, sz, CornerRadius(5f), style = Stroke(if (isSel) 3f else 1.2f))
                    } else {
                        drawRoundRect(
                            primary.copy(alpha = 0.7f), tl, sz, CornerRadius(5f),
                            style = Stroke(if (isSel) 4f else 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
                        )
                    }
                }
                drag?.let { (b, off) ->
                    drawRoundRect(
                        primary, Offset(b.rect.left * scale + off.x, b.rect.top * scale + off.y),
                        Size(b.rect.width() * scale, b.rect.height() * scale), CornerRadius(5f), style = Stroke(3f),
                    )
                }
            }
        }
        if (inline != null) {
            val bg = remember(inline, raw) { sampleBackground(raw, inline.block, (raw?.width ?: renderW).toFloat() / REF_W) }
            InlineField(vm, inline, widthPx, size.width, if (inline.isNew) Color.Transparent else bg)
        }
        Text(
            "${i + 1}",
            Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color(0x66000000), RoundedCornerShape(10.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
            color = Color.White, fontSize = 11.sp,
        )
    }
}
