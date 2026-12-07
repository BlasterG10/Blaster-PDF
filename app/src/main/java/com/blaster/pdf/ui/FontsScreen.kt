package com.blaster.pdf.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blaster.pdf.engine.FontEntry
import com.blaster.pdf.engine.FontSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FontsScreen(vm: AppViewModel) {
    var list by remember { mutableStateOf<List<FontEntry>?>(null) }
    LaunchedEffect(vm.fontsVersion) { list = withContext(Dispatchers.Default) { vm.fonts.entries() } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.importFonts(uris) }
    val back = { vm.screen = if (vm.doc != null) Screen.EDITOR else Screen.HOME }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
                title = { Text("Mis fuentes") },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { pick.launch(arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "*/*")) }) {
                Icon(Icons.Default.Add, null); Text("  Agregar fuentes")
            }
        },
    ) { pad ->
        val l = list
        LazyColumn(Modifier.padding(pad).fillMaxSize().padding(horizontal = 16.dp)) {
            item {
                Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Column(Modifier.padding(14.dp)) {
                        Text("¿Para qué sirve?", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Los PDF casi nunca traen la fuente completa, solo las letras que usan. Si al editar escribes una letra " +
                                "que no está, la app busca la misma fuente aquí. Agrega tus fuentes (.ttf / .otf) para que el texto " +
                                "editado quede idéntico.\n\nEn Windows están en C:\\Windows\\Fonts (Arial, Calibri, Times New Roman, " +
                                "Verdana…). Cópialas al teléfono y agrégalas con el botón.",
                            fontSize = 13.sp,
                        )
                    }
                }
            }
            if (l == null) item { Text("Cargando…") } else {
                val user = l.filter { it.source == FontSource.USER }
                val bundled = l.filter { it.source == FontSource.BUNDLED }
                val system = l.filter { it.source == FontSource.SYSTEM }
                item { Section("Tus fuentes (${user.size})") }
                if (user.isEmpty()) item { Text("Todavía no agregaste fuentes.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(user, key = { "u" + it.file.absolutePath }) { e -> FontRow(e) { vm.deleteFont(e) } }
                item { Section("Incluidas en la app (gemelas de Arial, Times, Courier, Calibri, Cambria)") }
                items(bundled, key = { "b" + it.file.absolutePath }) { e -> FontRow(e, null) }
                item { Section("Del sistema (${system.size})") }
                items(system.take(60), key = { "s" + it.file.absolutePath }) { e -> FontRow(e, null) }
                item { Spacer(Modifier.height(80.dp)) }
            }
        }
    }
}

@Composable
private fun Section(t: String) {
    Text(t, Modifier.padding(top = 16.dp, bottom = 6.dp), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun FontRow(e: FontEntry, onDelete: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(e.label, fontWeight = FontWeight.Medium)
            Text(e.psName.ifBlank { e.file.name }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onDelete != null) IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Quitar") }
    }
    HorizontalDivider()
}
