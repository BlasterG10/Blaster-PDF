package com.blaster.pdf.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)
        setContent { AppTheme { AppRoot(vm) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        if (uri != null) {
            vm.openUri(uri, persist = intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0)
            intent.action = null
        }
    }
}

private val Brand = Color(0xFFE53935)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx).copy(primary = Color(0xFFFF8A80), primaryContainer = Color(0xFF8C1D18))
        Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx).copy(primary = Brand, primaryContainer = Color(0xFFFFDAD6))
        dark -> darkColorScheme(primary = Color(0xFFFF8A80), primaryContainer = Color(0xFF8C1D18))
        else -> lightColorScheme(primary = Brand, primaryContainer = Color(0xFFFFDAD6))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun AppRoot(vm: AppViewModel) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            when (vm.screen) {
                Screen.HOME -> HomeScreen(vm)
                Screen.EDITOR -> EditorScreen(vm)
                Screen.PAGES -> PagesScreen(vm)
                Screen.FONTS -> FontsScreen(vm)
            }
            BackHandler(enabled = vm.screen == Screen.PAGES || vm.screen == Screen.FONTS) {
                vm.screen = if (vm.doc != null && vm.screen == Screen.PAGES) Screen.EDITOR else if (vm.doc != null) Screen.EDITOR else Screen.HOME
            }
            vm.busy?.let { msg ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Card {
                        Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(msg)
                        }
                    }
                }
            }
            PasswordDialog(vm)
            Toasts(vm)
        }
    }
}

@Composable
private fun PasswordDialog(vm: AppViewModel) {
    val cb = vm.passwordFor ?: return
    var pw by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { vm.passwordFor = null },
        title = { Text("PDF protegido") },
        text = {
            Column {
                Text("Escribe la contraseña para abrir el archivo.")
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(pw, { pw = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text("Contraseña") })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                vm.passwordFor = null
                scope.launch {
                    vm.busy = "Abriendo…"
                    try { cb(pw) } finally { vm.busy = null }
                }
            }) { Text("Abrir") }
        },
        dismissButton = { TextButton(onClick = { vm.passwordFor = null }) { Text("Cancelar") } },
    )
}
