package com.bspblueprint.swiftget.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bspblueprint.swiftget.data.DownloadItem
import com.bspblueprint.swiftget.data.Kind
import com.bspblueprint.swiftget.data.Links
import com.bspblueprint.swiftget.data.Live
import com.bspblueprint.swiftget.data.Status

/** Add one link: the link, an optional file name, and how many parts to split it into. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddLinkSheet(initial: String, defaultParts: Int, onDismiss: () -> Unit, onAdd: (String, String, Int, String) -> Unit) {
    var url by remember { mutableStateOf(initial) }
    var name by remember { mutableStateOf("") }
    var referer by remember { mutableStateOf("") }
    var parts by remember { mutableFloatStateOf(defaultParts.toFloat()) }
    var more by remember { mutableStateOf(false) }
    val magnet = Links.isMagnet(url)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Text("Add link", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = url, onValueChange = { url = it.trim() },
                label = { Text("Web or magnet link") },
                placeholder = { Text("https://… or magnet:?…") },
                singleLine = false, maxLines = 4,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            if (url.isNotBlank() && !Links.valid(url)) {
                Spacer(Modifier.height(4.dp))
                ErrorNote("That doesn't look like a web (http/https) or magnet link")
            }
            Spacer(Modifier.height(10.dp))
            if (magnet) {
                Text(
                    "This is a torrent. SwiftGet finds the files from other people sharing it, then copies them to Download/SwiftGet when it's done.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("File name (optional)") },
                    placeholder = { Text("Taken from the server if empty") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
                Text("Split into ${parts.toInt()} part${if (parts.toInt() == 1) "" else "s"}", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Each part downloads over its own connection at the same time. More parts are usually faster, if the server allows it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(value = parts, onValueChange = { parts = it }, valueRange = 1f..16f, steps = 14)
                TextButton(onClick = { more = !more }) { Text(if (more) "Hide advanced" else "Advanced") }
                if (more) {
                    OutlinedTextField(
                        value = referer, onValueChange = { referer = it.trim() },
                        label = { Text("Referrer page (optional)") },
                        supportingText = { Text("Some sites only allow downloads that come from their own page") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.padding(4.dp))
                Button(onClick = { onAdd(url, name, parts.toInt(), referer) }, enabled = Links.valid(url)) { Text("Download") }
            }
        }
    }
}

/** Several links found at once (clipboard or a text file): tick the ones to download. */
@Composable
fun AddManyDialog(links: List<String>, defaultParts: Int, onDismiss: () -> Unit, onAdd: (List<String>, Int) -> Unit) {
    val picked = remember { mutableStateListOf<Boolean>().apply { repeat(links.size) { add(true) } } }
    var parts by remember { mutableFloatStateOf(defaultParts.toFloat()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${links.size} links found") },
        text = {
            Column {
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    itemsIndexed(links) { i, link ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = picked[i], onCheckedChange = { picked[i] = it })
                            Column {
                                Text(
                                    if (Links.isMagnet(link)) (Links.magnetName(link) ?: "Torrent") else Links.fileName(link),
                                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(link, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Split each into ${parts.toInt()} part${if (parts.toInt() == 1) "" else "s"}", style = MaterialTheme.typography.titleSmall)
                Slider(value = parts, onValueChange = { parts = it }, valueRange = 1f..16f, steps = 14)
            }
        },
        confirmButton = {
            val n = picked.count { it }
            Button(onClick = { onAdd(links.filterIndexed { i, _ -> picked[i] }, parts.toInt()) }, enabled = n > 0) { Text("Download $n") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Everything about one download, with its parts or files, and what you can do with it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailsSheet(item: DownloadItem, live: Live?, vm: MainViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Text(item.fileName.ifBlank { "Download" }, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                statusLine(item, live),
                style = MaterialTheme.typography.bodyMedium,
                color = if (item.status == Status.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            if (item.kind == Kind.HTTP && item.parts.size > 1 && item.status != Status.DONE) {
                SplitBar(item, live, height = 16f)
                Spacer(Modifier.height(8.dp))
                val done = live?.partDone?.takeIf { it.size == item.parts.size }
                item.parts.forEachIndexed { i, p ->
                    val d = (done?.getOrNull(i) ?: p.done).coerceIn(0, p.length)
                    InfoRow("Part ${i + 1}", "${Format.bytes(d)} of ${Format.bytes(p.length)}" + if (d >= p.length) " · done" else "")
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
            } else if (item.status != Status.DONE) {
                ProgressBar(item.progress, indeterminate = item.status == Status.RUNNING && item.size <= 0)
                Spacer(Modifier.height(8.dp))
            }

            if (item.kind == Kind.TORRENT) {
                InfoRow("Type", "Torrent")
                InfoRow("Peers", "${item.peers} connected · ${item.seeds} seeds")
                InfoRow("Uploaded", Format.bytes(item.uploaded))
                item.infoHash?.let { InfoRow("Info hash", it) }
            } else {
                InfoRow("Link", item.url)
                InfoRow("Parts", if (item.resumable) "${item.parts.size.coerceAtLeast(1)} (you asked for ${item.wantedParts})" else "1 (this server can't send parts, so a pause starts over)")
            }
            InfoRow("Size", if (item.size > 0) Format.bytes(item.size) else "Not known yet")
            item.shownPath?.let { InfoRow("Saved in", it) }
            item.error?.let { InfoRow("Note", it) }

            if (item.kind == Kind.TORRENT && item.files.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("Files (${item.files.size})", style = MaterialTheme.typography.titleSmall)
                item.files.take(200).forEach { f ->
                    InfoRow(Format.percent(if (f.size > 0) f.done.toFloat() / f.size else 1f), f.path + " · " + Format.bytes(f.size))
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (item.status) {
                    Status.RUNNING, Status.QUEUED -> OutlinedButton(onClick = { vm.pause(item.id) }) { Text("Pause") }
                    Status.PAUSED, Status.FAILED -> Button(onClick = { vm.resume(item.id) }) { Text(if (item.status == Status.FAILED) "Try again" else "Resume") }
                    Status.DONE -> if (item.target != null) {
                        Button(onClick = { vm.openIntent(item)?.let { runCatching { context.startActivity(it) }.onFailure { vm.say("No app on this phone opens this kind of file") } } }) { Text("Open") }
                        OutlinedButton(onClick = { vm.shareIntent(item)?.let { runCatching { context.startActivity(it) } } }) { Text("Share") }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("link", item.url))
                    vm.say("Link copied")
                }) { Text(if (item.kind == Kind.TORRENT && item.torrentFile != null) "Copy name" else "Copy link") }
                if (item.status != Status.QUEUED) TextButton(onClick = { vm.restart(item.id) }) { Text("Start over") }
                TextButton(onClick = { confirmDelete = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    if (confirmDelete) {
        var alsoFile by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this download?") },
            text = {
                Column {
                    Text("It goes from the list." + if (item.status != Status.DONE) " The unfinished file is deleted too." else "")
                    if (item.status == Status.DONE && item.target != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = alsoFile, onCheckedChange = { alsoFile = it })
                            Text("Also delete the file from Download")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.remove(item.id, alsoFile) }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
