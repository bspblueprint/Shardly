package com.bspblueprint.swiftget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.bspblueprint.swiftget.BuildConfig
import com.bspblueprint.swiftget.data.AppSettings
import com.bspblueprint.swiftget.data.UPDATE_REPO
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainViewModel, ui: UiState, settings: AppSettings, onClose: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("Downloads") {
                Text("Parts per download: ${settings.parts}", style = MaterialTheme.typography.titleSmall)
                Hint("New downloads are split into this many parts, each on its own connection. 8 suits most servers; some servers limit connections.")
                Slider(value = settings.parts.toFloat(), onValueChange = { v -> vm.editSettings { it.copy(parts = v.toInt()) } }, valueRange = 1f..16f, steps = 14)
                Spacer(Modifier.height(6.dp))
                Text("Downloads at the same time: ${settings.maxActive}", style = MaterialTheme.typography.titleSmall)
                Hint("The rest wait in the queue and start when one finishes.")
                Slider(value = settings.maxActive.toFloat(), onValueChange = { v -> vm.editSettings { it.copy(maxActive = v.toInt()) } }, valueRange = 1f..6f, steps = 4)
                Toggle("Wi-Fi only", "Downloads wait when the phone is on mobile data.", settings.wifiOnly) { on -> vm.editSettings { it.copy(wifiOnly = on) } }
                Hint("Files are saved in Download/SwiftGet.")
            }
            Section("Torrents") {
                Toggle(
                    "Keep sharing finished torrents",
                    "Off: a torrent stops sharing with others when it's done, which saves data and battery. On: it keeps sharing while SwiftGet is running.",
                    settings.seedAfterDone,
                ) { on -> vm.editSettings { it.copy(seedAfterDone = on) } }
            }
            UpdatesCard(vm, ui, settings)
            Section("About") {
                Text("SwiftGet ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodyMedium)
                Hint("Split downloads over OkHttp; torrents by libtorrent (libtorrent4j). Built on GitHub from $UPDATE_REPO.")
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun UpdatesCard(vm: MainViewModel, ui: UiState, settings: AppSettings) {
    var tokenText by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    Section("App updates") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("This phone: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
                ui.latest?.let { Text("Newest on GitHub: ${it.versionName}", style = MaterialTheme.typography.bodyMedium) }
                if (ui.update.lastCheckAt > 0) Hint("Last checked " + SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(ui.update.lastCheckAt)))
            }
            if (ui.updateBusy && ui.updateProgress == null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        ui.latest?.notes?.takeIf { ui.updateAvailable && it.isNotBlank() }?.let {
            Spacer(Modifier.height(6.dp))
            Hint("What's new: $it")
        }
        ui.updateProgress?.let { p -> LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) }
        ui.updateNote?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = if (ui.updateKeyMismatch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                ui.updateFile != null && !ui.updateKeyMismatch && ui.updateAvailable -> Button(onClick = vm::install, enabled = !ui.updateBusy) { Text("Install") }
                ui.updateAvailable && !ui.updateKeyMismatch -> Button(onClick = vm::downloadAndInstall, enabled = !ui.updateBusy) { Text("Download and install") }
                else -> {}
            }
            OutlinedButton(onClick = { vm.checkUpdate(false) }, enabled = !ui.updateBusy) { Text("Check now") }
        }
        Toggle("Check when the app opens", "At most every 6 hours.", settings.autoCheckUpdates) { on -> vm.editSettings { it.copy(autoCheckUpdates = on) } }
        TextButton(onClick = { showToken = !showToken }) {
            Text(if (ui.update.hasToken) "GitHub token: saved (${ui.update.maskedToken})" else "Private repository? Add a GitHub token")
        }
        if (showToken) {
            Hint("Only needed while the SwiftGet repository is private. Use a fine-grained token with read-only access to Contents. It's kept encrypted on this phone and only sent to GitHub.")
            OutlinedTextField(
                value = tokenText, onValueChange = { tokenText = it.trim() },
                label = { Text("Token") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.saveToken(tokenText); tokenText = ""; showToken = false }, enabled = tokenText.length > 10) { Text("Save token") }
                if (ui.update.hasToken) OutlinedButton(onClick = vm::clearToken) { Text("Remove token") }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Toggle(title: String, detail: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Hint(detail)
        }
        Spacer(Modifier.size(12.dp))
        Switch(checked = value, onCheckedChange = onChange)
    }
}
