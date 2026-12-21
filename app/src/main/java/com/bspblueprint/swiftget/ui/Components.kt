package com.bspblueprint.swiftget.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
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
import androidx.compose.material3.LinearProgressIndicator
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
import com.bspblueprint.swiftget.ui.theme.ShardlyColors
import com.bspblueprint.swiftget.ui.theme.Space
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bspblueprint.swiftget.data.DownloadItem
import com.bspblueprint.swiftget.data.Kind
import com.bspblueprint.swiftget.data.Live
import com.bspblueprint.swiftget.data.Status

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
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = scheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = Space.l, end = Space.xs, top = Space.m, bottom = Space.m)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileTile(iconFor(item), item.status)
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.fileName.ifBlank { item.url },
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        statusLine(item, live),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (item.status == Status.FAILED) scheme.error else scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when (item.status) {
                    Status.RUNNING, Status.QUEUED -> IconButton(onClick = onPause) { Icon(Icons.Filled.Pause, "Pause", tint = scheme.onSurfaceVariant) }
                    Status.PAUSED -> IconButton(onClick = onResume) { Icon(Icons.Filled.PlayArrow, "Resume", tint = scheme.primary) }
                    Status.FAILED -> IconButton(onClick = onResume) { Icon(Icons.Filled.Refresh, "Try again", tint = scheme.primary) }
                    Status.DONE -> if (item.target != null) IconButton(onClick = onOpen) { Icon(Icons.Filled.OpenInNew, "Open", tint = scheme.onSurfaceVariant) }
                }
                EntryMenu(item, onAction)
            }
            if (item.status != Status.DONE) {
                // Lined up with the file name, under the tile.
                Column(Modifier.padding(start = 40.dp + Space.m, end = Space.l, top = Space.s)) {
                    val running = item.status == Status.RUNNING
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            if (item.kind == Kind.HTTP && item.parts.size > 1) SplitBar(item, live)
                            else ProgressBar(item.progress, indeterminate = running && item.size <= 0, active = running)
                        }
                        if (item.size > 0) {
                            Text(
                                Format.percent(item.progress),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (running) scheme.primary else scheme.onSurfaceVariant,
                                textAlign = TextAlign.End,
                                modifier = Modifier.width(48.dp),
                            )
                        }
                    }
                    val extra = when {
                        item.kind == Kind.HTTP && item.parts.size > 1 -> "${item.parts.size} parts"
                        item.kind == Kind.TORRENT && running -> "${item.peers} peers · ${item.seeds} seeds"
                        else -> null
                    }
                    extra?.let {
                        Spacer(Modifier.height(Space.xs))
                        Text(it, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/**
 * The file-type icon on a rounded square. Its colour says the state, not the file type:
 * blue while downloading, green when finished, red when stopped by an error, grey otherwise.
 */
@Composable
fun FileTile(icon: ImageVector, status: Status) {
    val scheme = MaterialTheme.colorScheme
    val extra = ShardlyColors.extra
    val (bg, fg) = when (status) {
        Status.RUNNING -> scheme.primaryContainer to scheme.onPrimaryContainer
        Status.DONE -> extra.successContainer to extra.onSuccessContainer
        Status.FAILED -> scheme.errorContainer to scheme.onErrorContainer
        else -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
    }
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(bg), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(22.dp))
    }
}

private val BarHeight = 6.dp

/** Rounded bars on a track, one per part, with a small gap between parts. */
private fun DrawScope.bars(starts: List<Float>, widths: List<Float>, fills: List<Float>, track: Color, fill: Color) {
    val h = size.height
    val r = CornerRadius(h / 2, h / 2)
    val gap = if (starts.size > 1) 2.dp.toPx() else 0f
    starts.indices.forEach { i ->
        val x0 = starts[i] * size.width + (if (i == 0) 0f else gap / 2)
        val x1 = (starts[i] + widths[i]) * size.width - (if (i == starts.lastIndex) 0f else gap / 2)
        if (x1 <= x0) return@forEach
        drawRoundRect(track, topLeft = Offset(x0, 0f), size = Size(x1 - x0, h), cornerRadius = r)
        val fw = (x1 - x0) * fills[i].coerceIn(0f, 1f)
        if (fw > 0f) drawRoundRect(fill, topLeft = Offset(x0, 0f), size = Size(maxOf(fw, h), h), cornerRadius = r)
    }
}

@Composable
fun ProgressBar(progress: Float, indeterminate: Boolean = false, active: Boolean = true) {
    if (indeterminate) {
        LinearProgressIndicator(Modifier.fillMaxWidth().height(BarHeight).clip(RoundedCornerShape(50)), trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
        return
    }
    val p by animateFloatAsState(progress, label = "progress")
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Canvas(Modifier.fillMaxWidth().height(BarHeight)) { bars(listOf(0f), listOf(1f), listOf(p), track, fill) }
}

/** The download as one bar cut into its parts, each filling as its connection saves bytes. */
@Composable
fun SplitBar(item: DownloadItem, live: Live?) {
    val total = item.size.takeIf { it > 0 } ?: return ProgressBar(item.progress, active = item.status == Status.RUNNING)
    val parts = item.parts
    val done = live?.partDone?.takeIf { it.size == parts.size }
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = if (item.status == Status.RUNNING) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Canvas(Modifier.fillMaxWidth().height(BarHeight)) {
        bars(
            starts = parts.map { it.start.toFloat() / total },
            widths = parts.map { it.length.toFloat() / total },
            fills = parts.mapIndexed { i, p -> (done?.getOrNull(i) ?: p.done).toFloat() / p.length.coerceAtLeast(1) },
            track = track, fill = fill,
        )
    }
}

/**
 * The add button (Material speed dial): tap it for the four ways in, the same choices as the
 * design Karuna sent. The list dims the screen behind it; tap outside to close.
 */
@Composable
fun SpeedDial(
    modifier: Modifier,
    onTextFile: () -> Unit,
    onClipboard: () -> Unit,
    onLink: () -> Unit,
    onTorrent: () -> Unit,
    startOpen: Boolean = false,
) {
    var open by remember { mutableStateOf(startOpen) }
    val turn by animateFloatAsState(if (open) 45f else 0f, animationSpec = spring(dampingRatio = 0.8f), label = "turn")
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { open = false },
            )
        }
        Column(
            modifier.navigationBarsPadding().padding(end = Space.l, bottom = Space.l).align(Alignment.BottomEnd),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(Space.l),
        ) {
            val items = listOf(
                Triple("Open .torrent file", Icons.AutoMirrored.Filled.NoteAdd, onTorrent),
                Triple("Import from text file", Icons.Filled.Description, onTextFile),
                Triple("From clipboard", Icons.Filled.ContentPasteGo, onClipboard),
                Triple("Add link", Icons.Filled.AddLink, onLink),
            )
            items.forEachIndexed { i, (label, icon, action) ->
                AnimatedVisibility(
                    open,
                    enter = fadeIn(tween(150, delayMillis = (items.size - 1 - i) * 30)) + slideInVertically(tween(200, delayMillis = (items.size - 1 - i) * 30)) { it / 3 },
                    exit = fadeOut(tween(100)) + slideOutVertically(tween(150)) { it / 3 },
                ) {
                    DialItem(label, icon) { open = false; action() }
                }
            }
            FloatingActionButton(
                onClick = { open = !open },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ) {
                Icon(Icons.Filled.Add, if (open) "Close" else "Add download", modifier = Modifier.rotate(turn))
            }
        }
    }
}

@Composable
private fun DialItem(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            onClick = onClick,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.small,
            shadowElevation = 2.dp,
        ) {
            Text(
                label,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = Space.m, vertical = Space.s),
            )
        }
        Spacer(Modifier.width(Space.l))
        SmallFloatingActionButton(
            onClick = onClick,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(end = Space.xs),
        ) { Icon(icon, label) }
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
