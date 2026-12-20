package com.bspblueprint.swiftget.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPasteGo
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bspblueprint.swiftget.data.DownloadItem
import com.bspblueprint.swiftget.data.Kind
import com.bspblueprint.swiftget.data.Live
import com.bspblueprint.swiftget.data.Status
import com.bspblueprint.swiftget.ui.theme.Dial

fun iconFor(item: DownloadItem): ImageVector {
    if (item.kind == Kind.TORRENT) return Icons.Filled.Hub
    val n = item.fileName.lowercase()
    val m = item.mimeType.orEmpty()
    return when {
        m.startsWith("video/") || n.endsWith(".mkv") || n.endsWith(".mp4") -> Icons.Filled.VideoFile
        m.startsWith("audio/") || n.endsWith(".mp3") -> Icons.Filled.AudioFile
        m.startsWith("image/") -> Icons.Filled.Image
        n.endsWith(".pdf") -> Icons.Filled.PictureAsPdf
        n.endsWith(".apk") -> Icons.Filled.Android
        n.endsWith(".zip") || n.endsWith(".rar") || n.endsWith(".7z") || n.endsWith(".gz") || n.endsWith(".tar") -> Icons.Filled.Archive
        m.startsWith("text/") -> Icons.Filled.Description
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }
}

/** "12.4 MB of 50 MB · 2.1 MB/s · 3 min left", or the state in words. */
fun statusLine(item: DownloadItem, live: Live?): String {
    val sizeText = if (item.size > 0) "${Format.bytes(item.downloaded)} of ${Format.bytes(item.size)}" else if (item.downloaded > 0) Format.bytes(item.downloaded) else null
    return when (item.status) {
        Status.QUEUED -> "Waiting in the queue" + (sizeText?.let { " · $it" } ?: "")
        Status.RUNNING -> live?.note ?: listOfNotNull(
            sizeText ?: "Connecting…",
            live?.speed?.let { Format.speed(it) },
            live?.speed?.let { Format.eta(item.size - item.downloaded, it) },
        ).joinToString(" · ")
        Status.PAUSED -> if (item.downloaded == 0L && item.size < 0 && item.error == null) "Not started yet · tap ▶ to start" else "Paused" + (sizeText?.let { " · $it" } ?: "") + (if (!item.resumable && item.kind == Kind.HTTP && item.downloaded > 0) " · starts over" else "")
        Status.DONE -> Format.bytes(item.size) + " · " + (item.shownPath ?: "Saved")
        Status.FAILED -> item.error ?: "Stopped"
    }
}

@Composable
fun DownloadCard(
    item: DownloadItem,
    live: Live?,
    onClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onOpen: () -> Unit,
    onAction: (EntryAction) -> Unit,
) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) { Icon(iconFor(item), null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.fileName.ifBlank { item.url },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        statusLine(item, live),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (item.status == Status.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when (item.status) {
                    Status.RUNNING, Status.QUEUED -> IconButton(onClick = onPause) { Icon(Icons.Filled.Pause, "Pause") }
                    Status.PAUSED -> IconButton(onClick = onResume) { Icon(Icons.Filled.PlayArrow, "Resume") }
                    Status.FAILED -> IconButton(onClick = onResume) { Icon(Icons.Filled.Refresh, "Try again") }
                    Status.DONE -> if (item.target != null) IconButton(onClick = onOpen) { Icon(Icons.Filled.OpenInNew, "Open") }
                }
                EntryMenu(item, onAction)
            }
            if (item.status != Status.DONE) {
                Spacer(Modifier.height(10.dp))
                if (item.kind == Kind.HTTP && item.parts.size > 1) {
                    SplitBar(item, live)
                    Spacer(Modifier.height(4.dp))
                    Row {
                        Text(
                            "${item.parts.size} parts" + (if (item.size > 0) " · " + Format.percent(item.progress) else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    ProgressBar(item.progress, indeterminate = item.status == Status.RUNNING && item.size <= 0)
                    if (item.kind == Kind.TORRENT && item.status == Status.RUNNING) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${item.peers} peers · ${item.seeds} seeds" + (if (item.size > 0) " · " + Format.percent(item.progress) else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ProgressBar(progress: Float, indeterminate: Boolean = false) {
    val p by animateFloatAsState(progress, label = "progress")
    val track = MaterialTheme.colorScheme.surfaceVariant
    val fill = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(6.dp)) {
        drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
        val w = if (indeterminate) size.width * 0.3f else size.width * p
        if (w > 0) drawRoundRect(fill, size = Size(w, size.height), cornerRadius = CornerRadius(size.height / 2))
    }
}

/** One bar, cut into the download's parts, each filling as its connection saves bytes. */
@Composable
fun SplitBar(item: DownloadItem, live: Live?, height: Float = 10f) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val colors = listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.tertiary)
    val parts = item.parts
    val total = item.size.takeIf { it > 0 } ?: return ProgressBar(item.progress)
    val done = live?.partDone?.takeIf { it.size == parts.size }
    Canvas(Modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(4.dp))) {
        drawRect(track)
        parts.forEachIndexed { i, part ->
            val x = size.width * part.start / total
            val w = size.width * part.length / total
            val d = (done?.getOrNull(i) ?: part.done).coerceIn(0, part.length)
            val fw = w * d / part.length.coerceAtLeast(1)
            drawRect(colors[i % colors.size], topLeft = Offset(x, 0f), size = Size(fw, size.height))
            if (i > 0) drawRect(Color.White.copy(alpha = 0.7f), topLeft = Offset(x - 0.5f, 0f), size = Size(1f, size.height))
        }
    }
}

/** The + button that opens the add menu, as in the design: label chips beside round buttons. */
@Composable
fun SpeedDial(modifier: Modifier, onTextFile: () -> Unit, onClipboard: () -> Unit, onLink: () -> Unit, onTorrent: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 45f else 0f, label = "turn")
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { open = false },
            )
        }
        Column(
            modifier.navigationBarsPadding().padding(end = 20.dp, bottom = 20.dp).align(Alignment.BottomEnd),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AnimatedVisibility(open, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    DialItem("Open .torrent file", Icons.AutoMirrored.Filled.NoteAdd, Dial.torrent) { open = false; onTorrent() }
                    DialItem("Import from text file", Icons.Filled.Description, Dial.textFile) { open = false; onTextFile() }
                    DialItem("From clipboard", Icons.Filled.ContentPasteGo, Dial.clipboard) { open = false; onClipboard() }
                    DialItem("Add link", Icons.Filled.AddLink, Dial.link) { open = false; onLink() }
                }
            }
            FloatingActionButton(
                onClick = { open = !open },
                containerColor = Dial.main,
                contentColor = Color.White,
                shape = CircleShape,
                elevation = FloatingActionButtonDefaults.elevation(6.dp),
                modifier = Modifier.size(64.dp),
            ) {
                Icon(if (open) Icons.Filled.Close else Icons.Filled.Add, if (open) "Close" else "Add download", Modifier.size(30.dp).rotate(if (open) 0f else turn))
            }
        }
    }
}

@Composable
private fun DialItem(label: String, icon: ImageVector, color: Color, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(color = color, shape = RoundedCornerShape(4.dp), shadowElevation = 2.dp, onClick = onClick) {
            Text(label, color = Color.White, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
        }
        Spacer(Modifier.width(14.dp))
        SmallFloatingActionButton(onClick = onClick, containerColor = color, contentColor = Color.White, shape = CircleShape, modifier = Modifier.size(52.dp)) {
            Icon(icon, label)
        }
        Spacer(Modifier.width(6.dp))
    }
}

@Composable
fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(110.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
    }
}

@Composable
fun ErrorNote(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.ErrorOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}
