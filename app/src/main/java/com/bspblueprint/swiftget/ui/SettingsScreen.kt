package com.bspblueprint.swiftget.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bspblueprint.swiftget.BuildConfig
import com.bspblueprint.swiftget.data.AppSettings
import com.bspblueprint.swiftget.data.Brand
import com.bspblueprint.swiftget.data.Output
import com.bspblueprint.swiftget.data.UPDATE_REPO
import com.bspblueprint.swiftget.ui.theme.Space
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the Settings screen can change; built from the view model, or empty for previews. */
class SettingsActions(
    val edit: ((AppSettings) -> AppSettings) -> Unit = {},
    val takeFolder: (Uri) -> String? = { null },
    val setFolder: (String?) -> Unit = {},
    val checkUpdate: () -> Unit = {},
    val downloadAndInstall: () -> Unit = {},
    val install: () -> Unit = {},
    val saveToken: (String) -> Unit = {},
    val clearToken: () -> Unit = {},
    val showCrashReport: () -> Unit = {},
)

fun MainViewModel.settingsActions() = SettingsActions(
    edit = this::editSettings,
    takeFolder = this::takeFolder,
    setFolder = this::setDefaultFolder,
    checkUpdate = { checkUpdate(false) },
    downloadAndInstall = { downloadAndInstall() },
    install = this::install,
    saveToken = this::saveToken,
    clearToken = this::clearToken,
    showCrashReport = this::showCrashReport,
)

private const val DEVELOPER = "Karunakaran Radhakrishnan"
private val SOURCE_URL = "https://github.com/$UPDATE_REPO"

/**
 * Settings in groups, each a list of rows: Downloads, Network, Storage, Torrents, Appearance,
 * Updates, then About on a page of its own.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    ui: UiState,
    settings: AppSettings,
    actions: SettingsActions,
    onClose: () -> Unit,
    startOnAbout: Boolean = false,
) {
    var about by rememberSaveable { mutableStateOf(startOnAbout) }
    if (about) {
        BackHandler { about = false }
        AboutScreen(ui, onClose = { about = false })
        return
    }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let(actions.takeFolder)?.let(actions.setFolder)
    }
    val edit = actions.edit

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = Space.l).navigationBarsPadding(),
        ) {
            Group("Downloads") {
                SliderRow(
                    Icons.Outlined.CallSplit, "Parts per download", "${settings.parts}",
                    "Each part downloads on its own connection. 8 suits most servers.",
                    settings.parts, 1..16,
                ) { v -> edit { it.copy(parts = v) } }
                Divider()
                SliderRow(
                    Icons.Outlined.Layers, "Downloads at the same time", "${settings.maxActive}",
                    "The rest wait in the queue.",
                    settings.maxActive, 1..6,
                ) { v -> edit { it.copy(maxActive = v) } }
            }
            Group("Network") {
                SwitchRow(Icons.Outlined.Wifi, "Wi-Fi only", "Wait while the phone is on mobile data", settings.wifiOnly) { on -> edit { it.copy(wifiOnly = on) } }
                Divider()
                LinkRow(
                    Icons.Outlined.Router, "Proxy",
                    if (settings.proxyHost.isBlank()) "Off" else "${settings.proxyType} · ${settings.proxyHost}:${settings.proxyPort}, for downloads where you tick Use proxy",
                ) { dialog = "proxy" }
            }
            Group("Storage") {
                LinkRow(
                    Icons.Outlined.Folder, "Download folder",
                    Output.folderLabel(settings.defaultFolder) + if (settings.defaultFolder == null && settings.sortByType) "/<type>" else "",
                ) { runCatching { pick.launch(null) } }
                if (settings.defaultFolder != null) {
                    Divider()
                    LinkRow(Icons.Outlined.Restore, "Use the standard folder", "Download/${Brand.FOLDER}", chevron = false) { actions.setFolder(null) }
                } else {
                    Divider()
                    SwitchRow(
                        Icons.Outlined.Category, "Sort into folders by type",
                        "Videos, Music, Images, Documents, Apps, Archives, Torrents, Other",
                        settings.sortByType,
                    ) { on -> edit { it.copy(sortByType = on) } }
                }
            }
            Note("Downloaded files are kept apart from ${Brand.NAME}'s own data (the list, settings and unfinished torrent pieces), which stays in the app's private storage.")
            Group("Torrents") {
                SwitchRow(
                    Icons.Outlined.Shield, "Torrents only over a VPN",
                    "They wait while no VPN is connected",
                    settings.vpnOnlyTorrents,
                ) { on -> edit { it.copy(vpnOnlyTorrents = on) } }
                Divider()
                SwitchRow(
                    Icons.Outlined.Lock, "Require encryption",
                    "Only connect to peers that encrypt. You may find fewer",
                    settings.encryptedTorrents,
                ) { on -> edit { it.copy(encryptedTorrents = on) } }
                Divider()
                SwitchRow(
                    Icons.Outlined.Hub, "Keep sharing finished torrents",
                    "Off: sharing stops as soon as a download finishes",
                    settings.seedAfterDone,
                ) { on -> edit { it.copy(seedAfterDone = on) } }
            }
            Note("${Brand.NAME} has no VPN of its own, so connect one with a VPN app. Without it, everyone sharing a torrent with you can see your IP address, even with encryption on.")
            Group("Appearance") {
                LinkRow(Icons.Outlined.DarkMode, "Theme", themeLabel(settings.theme)) { dialog = "theme" }
                if (Build.VERSION.SDK_INT >= 31) {
                    Divider()
                    SwitchRow(
                        Icons.Outlined.Palette, "Wallpaper colours",
                        "Use colours from your wallpaper instead of ${Brand.NAME} blue",
                        settings.wallpaperColors,
                    ) { on -> edit { it.copy(wallpaperColors = on) } }
                }
            }
            Group("Updates") {
                UpdateRow(ui, actions)
                Divider()
                SwitchRow(Icons.Outlined.Update, "Check when the app opens", "At most every 6 hours", settings.autoCheckUpdates) { on -> edit { it.copy(autoCheckUpdates = on) } }
                Divider()
                LinkRow(
                    Icons.Outlined.Key, "GitHub token",
                    if (ui.update.hasToken) "Saved (${ui.update.maskedToken})" else "Only needed if the repository is private",
                ) { dialog = "token" }
            }
            Group("About") {
                LinkRow(Icons.Outlined.Info, "About ${Brand.NAME}", "Version ${BuildConfig.VERSION_NAME} · developer, source code, licences") { about = true }
                if (ui.hasCrashReport) {
                    Divider()
                    LinkRow(Icons.Outlined.Info, "Last crash report", "From the last time ${Brand.NAME} closed by itself") { actions.showCrashReport() }
                }
            }
            Spacer(Modifier.height(Space.xl))
        }
    }

    when (dialog) {
        "proxy" -> ProxyDialog(settings, edit) { dialog = null }
        "theme" -> ThemeDialog(settings.theme, onPick = { t -> edit { it.copy(theme = t) }; dialog = null }) { dialog = null }
        "token" -> TokenDialog(ui, actions) { dialog = null }
    }
}

private fun themeLabel(t: String) = when (t) {
    "light" -> "Light"
    "dark" -> "Dark"
    else -> "Same as the phone"
}

/** The newest version, and the button that fits: Check now, Download and install, or Install. */
@Composable
private fun UpdateRow(ui: UiState, actions: SettingsActions) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.m)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.SystemUpdate, null, tint = scheme.onSurfaceVariant)
            Spacer(Modifier.width(Space.l))
            Column(Modifier.weight(1f)) {
                Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
                val line = when {
                    ui.updateAvailable -> "Version ${ui.latest?.versionName} is available"
                    ui.latest != null -> "Up to date"
                    else -> null
                }
                val checked = if (ui.update.lastCheckAt > 0) "Checked " + SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(ui.update.lastCheckAt)) else null
                listOfNotNull(line, checked).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = if (ui.updateAvailable) scheme.primary else scheme.onSurfaceVariant)
                }
            }
            if (ui.updateBusy && ui.updateProgress == null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        Column(Modifier.padding(start = 40.dp)) {
            ui.latest?.notes?.takeIf { ui.updateAvailable && it.isNotBlank() }?.let {
                Spacer(Modifier.height(Space.s))
                Text("What's new: $it", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            ui.updateProgress?.let { p -> LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = Space.m)) }
            ui.updateNote?.let {
                Spacer(Modifier.height(Space.s))
                Text(it, style = MaterialTheme.typography.bodySmall, color = if (ui.updateKeyMismatch) scheme.error else scheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(Space.m))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                when {
                    ui.updateFile != null && !ui.updateKeyMismatch && ui.updateAvailable -> Button(onClick = actions.install, enabled = !ui.updateBusy) { Text("Install") }
                    ui.updateAvailable && !ui.updateKeyMismatch -> Button(onClick = actions.downloadAndInstall, enabled = !ui.updateBusy) { Text("Download and install") }
                    else -> {}
                }
                OutlinedButton(onClick = actions.checkUpdate, enabled = !ui.updateBusy) { Text("Check now") }
            }
        }
    }
}

@Composable
private fun ProxyDialog(settings: AppSettings, edit: ((AppSettings) -> AppSettings) -> Unit, onDismiss: () -> Unit) {
    var type by remember { mutableStateOf(settings.proxyType) }
    var host by remember { mutableStateOf(settings.proxyHost) }
    var port by remember { mutableStateOf(settings.proxyPort.toString()) }
    val portOk = port.toIntOrNull()?.let { it in 1..65535 } == true
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Router, null) },
        title = { Text("Proxy") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Text(
                    "Used only by downloads where you tick Use proxy. Leave the address empty to turn it off.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    listOf("HTTP", "SOCKS").forEach { t -> FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t) }) }
                }
                OutlinedTextField(value = host, onValueChange = { host = it.trim() }, label = { Text("Address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = port, onValueChange = { v -> port = v.filter { it.isDigit() }.take(5) },
                    label = { Text("Port") }, singleLine = true, isError = !portOk,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                edit { it.copy(proxyType = type, proxyHost = host, proxyPort = port.toIntOrNull() ?: it.proxyPort) }
                onDismiss()
            }, enabled = portOk || host.isBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ThemeDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Theme") },
        text = {
            Column {
                listOf("system", "light", "dark").forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = current == t, role = Role.RadioButton) { onPick(t) }.padding(vertical = Space.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = current == t, onClick = null)
                        Spacer(Modifier.width(Space.m))
                        Text(themeLabel(t), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun TokenDialog(ui: UiState, actions: SettingsActions, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Key, null) },
        title = { Text("GitHub token") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Text(
                    "Only needed while the ${Brand.NAME} repository is private. Use a fine-grained token with read-only access to Contents. " +
                        "It's kept encrypted on this phone and only sent to GitHub.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = text, onValueChange = { text = it.trim() },
                    label = { Text(if (ui.update.hasToken) "New token" else "Token") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (ui.update.hasToken) {
                    TextButton(onClick = { actions.clearToken(); onDismiss() }) { Text("Remove saved token", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { actions.saveToken(text); onDismiss() }, enabled = text.length > 10) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** About: what the app is, who made it, where the code is, and the libraries it uses. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(ui: UiState, onClose: () -> Unit) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var licences by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("About") },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = scheme.surface),
            )
        },
        containerColor = scheme.surface,
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = Space.l).navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(Space.l))
            AppMark(72.dp)
            Spacer(Modifier.height(Space.l))
            Text(Brand.NAME, style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
            Text(
                "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})" + if (ui.updateAvailable) " · update available" else "",
                style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Space.m))
            Text(
                "A download manager for Android. ${Brand.NAME} splits each download into parts that arrive in parallel, " +
                    "resumes after a break, and handles torrents and magnet links.",
                style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(Space.s))
            Group(null) {
                LinkRow(Icons.Outlined.Person, "Developer", DEVELOPER, chevron = false, onClick = null)
                Divider()
                LinkRow(Icons.Outlined.Code, "Source code", SOURCE_URL.removePrefix("https://"), trailing = Icons.AutoMirrored.Outlined.OpenInNew) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SOURCE_URL))) }
                }
                Divider()
                LinkRow(Icons.Outlined.Gavel, "Open-source licences", "Libraries ${Brand.NAME} is built with") { licences = !licences }
                if (licences) {
                    Column(Modifier.padding(start = 56.dp, end = Space.l, bottom = Space.m)) {
                        LIBRARIES.forEach { (name, licence) ->
                            Row(Modifier.padding(vertical = Space.xs)) {
                                Text(name, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface, modifier = Modifier.weight(1f))
                                Text(licence, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(Space.l))
            Text("© 2026 $DEVELOPER", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            Spacer(Modifier.height(Space.xl))
        }
    }
}

private val LIBRARIES = listOf(
    "OkHttp" to "Apache 2.0",
    "libtorrent4j" to "MIT",
    "libtorrent" to "BSD 3-Clause",
    "Jetpack Compose, AndroidX" to "Apache 2.0",
    "Kotlin, kotlinx" to "Apache 2.0",
    "Material Symbols" to "Apache 2.0",
)

// ---- Building blocks ----

/** A titled group of rows on one rounded panel. */
@Composable
private fun Group(title: String?, content: @Composable () -> Unit) {
    if (title != null) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.fillMaxWidth().padding(start = Space.l, top = Space.xl, bottom = Space.s),
        )
    } else Spacer(Modifier.height(Space.l))
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column { content() }
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

@Composable
private fun Note(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = Space.l, end = Space.l, top = Space.s),
)

@Composable
private fun RowShell(icon: ImageVector, onClick: (() -> Unit)?, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = Space.l, vertical = Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(Space.l))
        Box(Modifier.weight(1f)) { content() }
    }
}

@Composable
private fun Texts(title: String, summary: String?) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        summary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun LinkRow(
    icon: ImageVector,
    title: String,
    summary: String?,
    chevron: Boolean = true,
    trailing: ImageVector? = null,
    onClick: (() -> Unit)?,
) {
    RowShell(icon, onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Texts(title, summary) }
            val end = trailing ?: if (chevron && onClick != null) Icons.Filled.ChevronRight else null
            end?.let { Icon(it, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = Space.s).size(20.dp)) }
        }
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, title: String, summary: String, value: Boolean, onChange: (Boolean) -> Unit) {
    RowShell(icon, { onChange(!value) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Texts(title, summary) }
            Spacer(Modifier.width(Space.m))
            Switch(checked = value, onCheckedChange = onChange)
        }
    }
}

@Composable
private fun SliderRow(icon: ImageVector, title: String, value: String, summary: String, current: Int, range: IntRange, onChange: (Int) -> Unit) {
    RowShell(icon, null) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            }
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(
                value = current.toFloat(),
                // Snaps to whole numbers without drawing a tick for each one.
                onValueChange = { v -> Math.round(v).let { if (it != current) onChange(it) } },
                valueRange = range.first.toFloat()..range.last.toFloat(),
            )
        }
    }
}
