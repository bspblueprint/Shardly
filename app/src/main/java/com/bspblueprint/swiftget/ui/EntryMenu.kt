package com.bspblueprint.swiftget.ui

import com.bspblueprint.swiftget.data.Brand

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bspblueprint.swiftget.data.DownloadItem
import com.bspblueprint.swiftget.data.Kind
import com.bspblueprint.swiftget.data.Links
import com.bspblueprint.swiftget.data.Status

/** What the ⋮ menu on each download offers. */
enum class EntryAction(val label: String) {
    OPEN("Open"),
    SHARE("Share"),
    OPEN_FOLDER("Open folder"),
    REDOWNLOAD("Redownload"),
    REDOWNLOAD_OPTIONS("Redownload with additional options"),
    REMOVE("Remove"),
    COPY_LINK("Copy download link"),
    FILE_OPS("Copy/Move/Rename file"),
    PROPERTIES("Properties"),
}

/** The menu items that make sense for this download right now. */
fun actionsFor(item: DownloadItem): List<EntryAction> {
    val done = item.status == Status.DONE
    val file = done && item.target != null
    // A torrent added from a .torrent file has no link, unless a magnet link was added to it later.
    val fromTorrentFile = item.kind == Kind.TORRENT && !Links.isMagnet(item.url)
    return EntryAction.entries.filter { a ->
        when (a) {
            EntryAction.OPEN, EntryAction.SHARE, EntryAction.FILE_OPS -> file
            EntryAction.OPEN_FOLDER -> done
            EntryAction.REDOWNLOAD -> item.status != Status.QUEUED && item.status != Status.RUNNING
            EntryAction.REDOWNLOAD_OPTIONS -> !fromTorrentFile
            EntryAction.COPY_LINK -> !fromTorrentFile
            EntryAction.REMOVE, EntryAction.PROPERTIES -> true
        }
    }
}

fun runEntryAction(action: EntryAction, item: DownloadItem, vm: MainViewModel, context: Context) {
    when (action) {
        EntryAction.OPEN -> vm.openIntent(item)?.let { runCatching { context.startActivity(it) }.onFailure { vm.say("No app on this phone opens this kind of file") } }
        EntryAction.SHARE -> vm.shareIntent(item)?.let { runCatching { context.startActivity(it) } }
        EntryAction.OPEN_FOLDER -> vm.openFolder(item)
        EntryAction.REDOWNLOAD -> vm.redownload(item.id)
        EntryAction.REDOWNLOAD_OPTIONS -> vm.redownloadWithOptions(item)
        EntryAction.REMOVE -> vm.askRemove(item.id)
        EntryAction.COPY_LINK -> vm.copyLink(item)
        EntryAction.FILE_OPS -> vm.showFileOps(item.id)
        EntryAction.PROPERTIES -> vm.showDetails(item.id)
    }
}

/** The ⋮ button on a download, with its menu. */
@Composable
fun EntryMenu(item: DownloadItem, onAction: (EntryAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "More for ${item.fileName}") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actionsFor(item).forEach { a ->
                DropdownMenuItem(text = { Text(a.label) }, onClick = { open = false; onAction(a) })
            }
        }
    }
}

/**
 * "Delete selected download from Shardly list?" The file stays in storage unless the box is
 * ticked; the box starts unticked and No is the safe answer.
 */
@Composable
fun RemoveDialog(item: DownloadItem, onNo: () -> Unit, onDelete: (Boolean) -> Unit) {
    var alsoFile by remember { mutableStateOf(false) }
    val unfinished = item.status != Status.DONE
    AlertDialog(
        onDismissRequest = onNo,
        title = { Text("Confirm!", fontWeight = FontWeight.SemiBold) },
        text = {
            Column {
                Text("Delete selected download from ${Brand.NAME} list?", style = MaterialTheme.typography.bodyLarge)
                Text(item.fileName.ifBlank { item.url }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().clickable { alsoFile = !alsoFile }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = alsoFile, onCheckedChange = { alsoFile = it })
                    Text("Delete file from storage as well", style = MaterialTheme.typography.bodyLarge)
                }
                if (unfinished && item.kind == Kind.HTTP && item.downloaded > 0) Text(
                    "The half-downloaded file is removed either way, because it can't be used on its own.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = { TextButton(onClick = onNo) { Text("NO", fontWeight = FontWeight.SemiBold) } },
        confirmButton = { TextButton(onClick = { onDelete(alsoFile) }) { Text("DELETE", fontWeight = FontWeight.SemiBold) } },
    )
}

/** Copy the file to a folder, move it there, or rename it. */
@Composable
fun FileOpsDialog(item: DownloadItem, vm: MainViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(item.fileName) }
    var move by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        uri?.let { vm.copyOrMove(item.id, it, move) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Copy, move or rename") },
        text = {
            Column {
                Text("Now in: " + (item.shownPath ?: "Download/${Brand.FOLDER}"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("File name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { vm.rename(item.id, name.trim()) }, enabled = name.isNotBlank() && name.trim() != item.fileName) { Text("Rename") }
                }
                Spacer(Modifier.height(6.dp))
                Text("Copy or move to another folder (you pick it next):", style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { move = false; runCatching { pick.launch(null) } }) { Text("Copy to…") }
                    OutlinedButton(onClick = { move = true; runCatching { pick.launch(null) } }) { Text("Move to…") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
