package com.bspblueprint.swiftget.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailsSheet(item: DownloadItem, live: Live?, vm: MainViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Pause, Resume and the rest. A torrent's page is long, so there they sit above its details.
    val actions: @Composable () -> Unit = {
        Column {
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
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("link", item.url))
                    vm.say("Link copied")
                }) { Text(if (item.kind == Kind.TORRENT && !Links.isMagnet(item.url)) "Copy name" else "Copy link") }
                if (item.status != Status.QUEUED) TextButton(onClick = { vm.redownload(item.id) }) { Text("Redownload") }
                if (item.status == Status.DONE && item.target != null) TextButton(onClick = { vm.showFileOps(item.id) }) { Text("Copy/Move/Rename") }
                TextButton(onClick = { vm.askRemove(item.id) }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Text("Properties", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(item.fileName.ifBlank { "Download" }, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                statusLine(item, live),
                style = MaterialTheme.typography.bodyMedium,
                color = if (item.status == Status.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            if (item.kind == Kind.HTTP && item.parts.size > 1 && item.status != Status.DONE) {
                SplitBar(item, live)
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
                actions()
                TorrentDetails(item, live?.torrent?.takeIf { item.status == Status.RUNNING }, live?.speed ?: 0L)
                InfoRow("Type", "Torrent")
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

            if (item.kind != Kind.TORRENT) actions()
        }
    }
}
