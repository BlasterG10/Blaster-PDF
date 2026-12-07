package com.blaster.pdf.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PagesScreen(vm: AppViewModel) {
    val sel = remember(vm.docVersion) { mutableStateListOf<Int>() }
    val baseName = vm.docName.removeSuffix(".pdf").removeSuffix(".PDF")
    val extract = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { u ->
        if (u != null) vm.extractPages(sel.toList(), u)
    }
    val merge = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::mergePdf) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { vm.screen = Screen.EDITOR }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
                title = { Text(if (sel.isEmpty()) "Páginas (${vm.pageCount})" else "${sel.size} seleccionadas") },
                actions = {
                    TextButton(onClick = {
                        if (sel.size == vm.pageCount) sel.clear() else { sel.clear(); sel.addAll(0 until vm.pageCount) }
                    }) { Text(if (sel.size == vm.pageCount) "Ninguna" else "Todas") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val one = sel.size == 1
                    val any = sel.isNotEmpty()
                    AssistChip(onClick = { vm.rotatePages(sel.toList(), 3) }, enabled = any, label = { Text("↺ Girar izq.") })
                    AssistChip(onClick = { vm.rotatePages(sel.toList(), 1) }, enabled = any, label = { Text("↻ Girar der.") })
                    AssistChip(onClick = { vm.deletePages(sel.toList()) }, enabled = any, label = { Text("Borrar") })
                    AssistChip(onClick = { val p = sel.first(); vm.movePage(p, p - 1) }, enabled = one && sel.first() > 0, label = { Text("◀ Mover") })
                    AssistChip(onClick = { val p = sel.first(); vm.movePage(p, p + 1) }, enabled = one && sel.first() < vm.pageCount - 1, label = { Text("Mover ▶") })
                    AssistChip(onClick = { vm.duplicatePage(sel.first()) }, enabled = one, label = { Text("Duplicar") })
                    AssistChip(onClick = { vm.insertBlank((sel.maxOrNull() ?: (vm.pageCount - 1)) + 1) }, label = { Text("+ Página en blanco") })
                    AssistChip(onClick = { extract.launch("${baseName}_paginas.pdf") }, enabled = any, label = { Text("Extraer a PDF nuevo") })
                    AssistChip(onClick = { merge.launch(arrayOf("application/pdf")) }, label = { Text("Unir otro PDF") })
                }
            }
        },
    ) { pad ->
        LazyVerticalGrid(
            GridCells.Adaptive(130.dp),
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(vm.pageCount, key = { "${vm.docVersion}-$it" }) { i ->
                Thumb(vm, i, i in sel) { if (i in sel) sel.remove(i) else sel.add(i) }
            }
        }
    }
}

@Composable
private fun Thumb(vm: AppViewModel, i: Int, selected: Boolean, onClick: () -> Unit) {
    val size = vm.doc?.sizes?.getOrNull(i) ?: return
    var bmp by remember(vm.docVersion, i) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(vm.docVersion, i) { vm.render(i, 300)?.let { bmp = it.asImageBitmap() } }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(size.width / size.height)
                .background(Color.White)
                .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else Color.LightGray, RoundedCornerShape(4.dp))
                .clickable(onClick = onClick),
        ) {
            bmp?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (selected) Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp))
        }
        Text("${i + 1}", fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
    }
}
