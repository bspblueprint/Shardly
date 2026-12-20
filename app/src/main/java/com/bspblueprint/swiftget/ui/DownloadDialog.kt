package com.bspblueprint.swiftget.ui

import com.bspblueprint.swiftget.data.Brand

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.bspblueprint.swiftget.data.AppSettings
import com.bspblueprint.swiftget.ui.theme.ShardlyColors
import com.bspblueprint.swiftget.data.DownloadEngine
import com.bspblueprint.swiftget.data.LinkInfo
import com.bspblueprint.swiftget.data.Links
import com.bspblueprint.swiftget.data.Output
import kotlinx.coroutines.delay
import java.text.NumberFormat



/**
 * "Download file": everything about a link before it starts, laid out like the design Karuna
 * sent: the link and whether it can resume, a referrer page, the name and extension, the size,
 * free storage, the save folder (recent folders, or pick one), and the options.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadDialog(initial: String, settings: AppSettings, vm: MainViewModel, onDismiss: () -> Unit, initialName: String = "") {
    // The highlight (brand blue) and the "yes, it can resume" green, from the theme.
    val accent = MaterialTheme.colorScheme.primary
    val yes = ShardlyColors.extra.success
    val context = LocalContext.current
    var url by remember { mutableStateOf(initial) }
    var showLink by remember { mutableStateOf(initial.isBlank()) }
    var referer by remember { mutableStateOf("") }
    var showReferer by remember { mutableStateOf(false) }
    var baseName by remember { mutableStateOf(Links.splitName(initialName).first) }
    var ext by remember { mutableStateOf(Links.splitName(initialName).second) }
    var nameEdited by remember { mutableStateOf(initialName.isNotBlank()) }
    var info by remember { mutableStateOf<LinkInfo?>(null) }
    var checking by remember { mutableStateOf(false) }
    var probeError by remember { mutableStateOf<String?>(null) }
    var useDefault by remember { mutableStateOf(true) }
    var folder by remember { mutableStateOf<String?>(null) }
    var recentOpen by remember { mutableStateOf(false) }
    var wifiOnly by remember { mutableStateOf(settings.wifiOnly) }
    var retry by remember { mutableStateOf(true) }
    var useProxy by remember { mutableStateOf(false) }
    var hidden by remember { mutableStateOf(false) }
    var multiPart by remember { mutableStateOf(true) }
    var advanced by remember { mutableStateOf(false) }
    var parts by remember { mutableFloatStateOf(settings.parts.toFloat()) }
    val magnet = Links.isMagnet(url)
    val valid = Links.valid(url)

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let { vm.takeFolder(it) }?.let { folder = it; useDefault = false }
    }

    // A quick look at the link (size, name, resume) a moment after it stops changing.
    LaunchedEffect(url, referer, useProxy) {
        info = null; probeError = null
        if (!valid || magnet) {
            if (magnet && !nameEdited) Links.magnetName(url)?.let { baseName = it; ext = "" }
            return@LaunchedEffect
        }
        if (!nameEdited) Links.splitName(Links.fileName(url)).let { (b, e) -> baseName = b; ext = e }
        delay(500)
        checking = true
        vm.probe(url, referer.ifBlank { null }, useProxy)
            .onSuccess { i ->
                info = i
                if (!nameEdited) Links.splitName(i.fileName).let { (b, e) -> baseName = b; ext = e }
            }
            .onFailure { probeError = it.message ?: "Couldn't reach the server" }
        checking = false
    }

    val fullName = if (ext.isBlank()) baseName.trim() else baseName.trim() + "." + ext.trim().trimStart('.')
    val chosenFolder = if (useDefault) settings.defaultFolder else folder
    val folderText = when {
        chosenFolder != null -> Output.folderLabel(chosenFolder)
        settings.sortByType -> "Download/${Brand.FOLDER}/" + (if (magnet) "Torrents" else Links.category(fullName, info?.mimeType))
        else -> "Download/${Brand.FOLDER}"
    }
    val (free, total) = remember { vm.storage() }

    fun submit(start: Boolean) {
        vm.add(
            url,
            DownloadEngine.Options(
                fileName = if (magnet) "" else fullName,
                parts = if (multiPart) parts.toInt() else 1,
                referer = referer.ifBlank { null },
                folder = folder,
                useDefaultFolder = useDefault,
                wifiOnly = wifiOnly,
                retry = retry,
                useProxy = useProxy,
                hidden = hidden,
                start = start,
            ),
        )
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(0.94f),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp)) {
                // Title
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Download file!", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (valid && !magnet) IconButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }) { Icon(Icons.Filled.Language, "Open the link in the browser") }
                }
                Spacer(Modifier.height(8.dp))

                // Link (Resume: Yes)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        buildAnnotatedString {
                            append(if (magnet) "Torrent link" else "Link (Resume: ")
                            if (!magnet) {
                                when {
                                    checking -> withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append("…") }
                                    info?.resumable == true -> withStyle(SpanStyle(color = yes)) { append("Yes") }
                                    info != null -> withStyle(SpanStyle(color = accent)) { append("No") }
                                    else -> append("?")
                                }
                                append(")")
                            }
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = {
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("link", url))
                        vm.say("Link copied")
                    }, enabled = url.isNotBlank()) { Icon(Icons.Filled.ContentCopy, "Copy link") }
                    IconButton(onClick = {
                        runCatching {
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }, enabled = url.isNotBlank()) { Icon(Icons.Filled.Share, "Share link") }
                    IconButton(onClick = { showLink = !showLink }) { Icon(if (showLink) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, "Show the whole link") }
                }
                PlainField(
                    value = url, onChange = { url = it.trim() },
                    placeholder = "https://… or magnet:?…", singleLine = !showLink,
                    keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                if (url.isNotBlank() && !valid) ErrorNote("That doesn't look like a web (http/https) or magnet link")
                probeError?.let { ErrorNote(it) }

                if (!magnet) {
                    // Referrer page
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth().clickable { showReferer = !showReferer }, verticalAlignment = Alignment.CenterVertically) {
                        Text("Download/Referer page link", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        Icon(if (showReferer || referer.isNotBlank()) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
                    }
                    if (showReferer || referer.isNotBlank()) {
                        PlainField(value = referer, onChange = { referer = it.trim() }, placeholder = "leave empty if not sure", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    }
                }

                // Save as
                Spacer(Modifier.height(10.dp))
                Text(if (magnet) "Torrent name:" else "Save as:", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (magnet) {
                    Text(baseName.ifBlank { "Read from the torrent once it starts" }, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 6.dp))
                } else {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Box(Modifier.weight(1f)) {
                            PlainField(value = baseName, onChange = { baseName = it; nameEdited = true }, placeholder = "file name")
                        }
                        Spacer(Modifier.width(12.dp))
                        Box(Modifier.width(84.dp)) {
                            PlainField(value = ext, onChange = { ext = it.trim().trimStart('.'); nameEdited = true }, placeholder = "ext", color = accent)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        when {
                            checking -> "Checking the size…"
                            info == null -> "Size not known yet"
                            info!!.size > 0 -> "${Format.bytes(info!!.size)} (${NumberFormat.getIntegerInstance().format(info!!.size)} bytes)"
                            else -> "The server didn't say how big it is"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Storage
                if (free >= 0 && total > 0) {
                    Spacer(Modifier.height(8.dp))
                    val pct = free * 1000 / total / 10.0
                    val notEnough = (info?.size ?: 0) > free
                    Text(
                        buildAnnotatedString {
                            append("Storage: ")
                            withStyle(SpanStyle(color = accent)) { append(Format.bytes(free)) }
                            append("/" + Format.bytes(total) + ", ")
                            withStyle(SpanStyle(color = accent)) { append("$pct%") }
                            append(" free")
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (notEnough) ErrorNote("There isn't enough free space for this file")
                }

                // Folder: recent folders, the path, and the folder picker
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(onClick = { recentOpen = true }) { Icon(Icons.Filled.History, "Recent folders") }
                        DropdownMenu(expanded = recentOpen, onDismissRequest = { recentOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Default: " + (settings.defaultFolder?.let { Output.folderLabel(it) } ?: "Download/${Brand.FOLDER}")) },
                                onClick = { useDefault = true; folder = null; recentOpen = false },
                            )
                            settings.recentFolders.filter { it != settings.defaultFolder }.forEach { f ->
                                DropdownMenuItem(text = { Text(Output.folderLabel(f)) }, onClick = { useDefault = false; folder = f; recentOpen = false })
                            }
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(folderText, style = MaterialTheme.typography.bodyLarge)
                        HorizontalDivider()
                    }
                    IconButton(onClick = { runCatching { pickFolder.launch(null) } }) { Icon(Icons.Filled.CreateNewFolder, "Choose a folder") }
                }

                // Options
                Spacer(Modifier.height(6.dp))
                FlowRow(verticalArrangement = Arrangement.Center) {
                    Check("Wi-Fi only", wifiOnly, color = accent) { wifiOnly = it }
                    if (!magnet) {
                        Check("Retry", retry) { retry = it }
                        Check("Use proxy", useProxy, enabled = settings.proxyHost.isNotBlank()) { useProxy = it }
                    }
                }
                if (!magnet) {
                    if (settings.proxyHost.isBlank()) Text("Set a proxy in Settings to use it here.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp))
                    Check("Hidden file", hidden) { hidden = it }
                    Check("Use advance download method (${if (multiPart) "${parts.toInt()} parts" else "1 part"})", multiPart) { multiPart = it }
                    Check("Advance option", advanced) { advanced = it }
                    if (advanced) {
                        Column(Modifier.padding(start = 12.dp, end = 4.dp)) {
                            Text("Parts: ${parts.toInt()}", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Each part downloads over its own connection at the same time. Used when the advance method is on and the server can resume.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Slider(value = parts, onValueChange = { parts = it; multiPart = it >= 2f }, valueRange = 1f..16f, steps = 14)
                        }
                    }
                    if (hidden) Text(
                        "Saved with a dot before the name, so galleries and most file lists skip it.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp),
                    )
                }

                // Buttons
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { submit(start = false) }, enabled = valid && (magnet || baseName.isNotBlank())) { Text("ADD", fontWeight = FontWeight.SemiBold) }
                    Row {
                        TextButton(onClick = onDismiss) { Text("CANCEL", fontWeight = FontWeight.SemiBold) }
                        TextButton(onClick = { submit(start = true) }, enabled = valid && (magnet || baseName.isNotBlank())) { Text("START", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlainField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    singleLine: Boolean = false,
    color: Color = Color.Unspecified,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
) {
    TextField(
        value = value,
        onValueChange = onChange,
        placeholder = { Text(placeholder) },
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 4,
        keyboardOptions = keyboard,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Check(label: String, checked: Boolean, color: Color = Color.Unspecified, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.clickable(enabled = enabled) { onChange(!checked) }.padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = when {
                !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                color != Color.Unspecified -> color
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
}
