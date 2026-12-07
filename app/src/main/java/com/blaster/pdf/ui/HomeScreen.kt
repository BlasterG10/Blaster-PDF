package com.blaster.pdf.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FontDownload
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

@Composable
fun HomeScreen(vm: AppViewModel) {
    val openPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.openUri(it) } }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris -> vm.createFromImages(uris) }
    val cs = MaterialTheme.colorScheme

    LazyColumn(
        Modifier.fillMaxSize().background(cs.background).statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) {
                Box(
                    Modifier.size(44.dp).background(
                        Brush.linearGradient(listOf(Color(0xFFFF6B5E), Color(0xFFE5483D))), RoundedCornerShape(12.dp),
                    ),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Outlined.Description, null, tint = Color.White, modifier = Modifier.size(24.dp)) }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Blaster PDF", style = MaterialTheme.typography.headlineMedium)
                    Text("Edita con la fuente original", color = cs.onSurfaceVariant, fontSize = 14.sp)
                }
            }
        }
        item {
            // Acción principal
            Surface(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).clickable { openPdf.launch(arrayOf("application/pdf")) },
                shape = RoundedCornerShape(22.dp), color = cs.primary,
            ) {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).background(Color.White.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.FolderOpen, null, tint = Color.White)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Abrir PDF", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("Toca un texto y escribe, como en Word", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Color.White)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SmallAction(Icons.Outlined.Image, "Imágenes\na PDF", Color(0xFF5E5CE6), Modifier.weight(1f)) {
                    pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                SmallAction(Icons.Outlined.NoteAdd, "PDF en\nblanco", Color(0xFF30B0C7), Modifier.weight(1f)) { vm.createBlank() }
                SmallAction(Icons.Outlined.FontDownload, "Mis\nfuentes", Color(0xFFFF9F0A), Modifier.weight(1f)) { vm.screen = Screen.FONTS }
            }
        }
        item {
            Text("Recientes", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 10.dp, start = 4.dp))
        }
        if (vm.recents.isEmpty()) {
            item {
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = cs.surface) {
                    Text(
                        "Aquí aparecerán los PDF que abras.", Modifier.padding(20.dp),
                        color = cs.onSurfaceVariant, fontSize = 14.sp,
                    )
                }
            }
        } else {
            item {
                Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = cs.surface) {
                    Column {
                        vm.recents.forEachIndexed { idx, r ->
                            Row(
                                Modifier.fillMaxWidth().clickable { vm.openFromRecent(r) }.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier.size(38.dp).background(cs.tertiaryContainer, RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center,
                                ) { Text("PDF", color = cs.tertiary, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(r.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                                    Text(
                                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(r.time)),
                                        fontSize = 12.sp, color = cs.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { vm.removeRecent(r) }) { Icon(Icons.Default.Close, "Quitar", tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp)) }
                            }
                            if (idx < vm.recents.lastIndex) HorizontalDivider(Modifier.padding(start = 64.dp), color = cs.outlineVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallAction(icon: ImageVector, label: String, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.padding(14.dp)) {
            Box(Modifier.size(36.dp).background(tint.copy(alpha = 0.14f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(10.dp))
            Text(label, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 17.sp)
        }
    }
}

@Composable
fun Toasts(vm: AppViewModel) {
    val msg = vm.message ?: return
    LaunchedEffect(msg) {
        delay(2800)
        if (vm.message == msg) vm.message = null
    }
    Box(Modifier.fillMaxSize().imePadding().navigationBarsPadding().padding(16.dp).padding(bottom = 90.dp), contentAlignment = Alignment.BottomCenter) {
        Snackbar(shape = RoundedCornerShape(16.dp), containerColor = MaterialTheme.colorScheme.inverseSurface) { Text(msg) }
    }
}
