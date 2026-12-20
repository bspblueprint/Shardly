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
import com.bspblueprint.swiftget.data.Links
import com.bspblueprint.swiftget.ui.theme.Palette
import com.bspblueprint.swiftget.ui.theme.typeColor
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
    modifier: Modifier = Modifier,
) {
    val tint = typeColor(if (item.kind == Kind.TORRENT) "Torrents" else Links.category(item.fileName, item.mimeType))
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 8.dp, bottomEnd = 22.dp, bottomStart = 8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ShardTile(iconFor(item), tint)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.fileName.ifBlank { item.url },
                        style = MaterialTheme.typography.titleSmall,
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
                if (item.status != Status.DONE && item.size > 0) {
                    Text(
                        Format.percent(item.progress),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (item.status == Status.RUNNING) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp),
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
                Column(Modifier.padding(start = 2.dp, end = 10.dp, top = 10.dp)) {
                    if (item.kind == Kind.HTTP && item.parts.size > 1) SplitBar(item, live)
                    else ProgressBar(item.progress, indeterminate = item.status == Status.RUNNING && item.size <= 0, running = item.status == Status.RUNNING)
                    val extra = when {
                        item.kind == Kind.HTTP && item.parts.size > 1 -> "${item.parts.size} shards"
                        item.kind == Kind.TORRENT && item.status == Status.RUNNING -> "${item.peers} peers · ${item.seeds} seeds"
                        else -> null
                    }
                    extra?.let {
                        Spacer(Modifier.height(6.dp))
                        Text(it.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** The file-type icon on a tilted square ("shard tile") in the type's colour. */
@Composable
fun ShardTile(icon: ImageVector, tint: Color) {
    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(34.dp).rotate(45f).clip(RoundedCornerShape(9.dp)).background(tint.copy(alpha = 0.18f)))
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

/** One slanted shard per part, like pieces fitting together; a bright band runs over active ones. */
private fun DrawScope.shards(
    starts: List<Float>, widths: List<Float>, fills: List<Float>,
    track: Color, colors: List<Color>, sheen: Float?,
) {
    val h = size.height
    val skew = h * 0.9f
    val gap = 3f
    starts.indices.forEach { i ->
        val x0 = starts[i] * size.width + (if (i == 0) 0f else gap / 2)
        val x1 = (starts[i] + widths[i]) * size.width - (if (i == starts.lastIndex) 0f else gap / 2)
        if (x1 <= x0) return@forEach
        val shape = Path().apply {
            moveTo(x0 + (if (i == 0) 0f else skew), 0f)
            lineTo(x1, 0f)
            lineTo(x1 - (if (i == starts.lastIndex) 0f else skew), h)
            lineTo(x0, h)
            close()
        }
        clipPath(shape) {
            drawRect(track)
            val fw = (x1 - x0) * fills[i].coerceIn(0f, 1f)
            if (fw > 0) {
                drawRect(colors[i % colors.size], topLeft = Offset(x0, 0f), size = Size(fw + skew * fills[i], h))
                if (sheen != null && fills[i] < 1f) {
                    val sx = x0 + (fw + skew) * sheen
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.45f), Color.Transparent), startX = sx - 40f, endX = sx + 40f),
                        topLeft = Offset(sx - 40f, 0f), size = Size(80f, h),
                    )
                }
            }
        }
    }
}

@Composable
private fun sheen(running: Boolean): Float? {
    if (!running) return null
    val t = rememberInfiniteTransition(label = "sheen")
    val v by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "sheen")
    return v
}

@Composable
fun ProgressBar(progress: Float, indeterminate: Boolean = false, running: Boolean = false) {
    val p by animateFloatAsState(if (indeterminate) 0.3f else progress, label = "progress")
    val track = MaterialTheme.colorScheme.surfaceVariant
    val fill = MaterialTheme.colorScheme.secondary
    val s = sheen(running)
    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
        shards(listOf(0f), listOf(1f), listOf(p), track, listOf(fill), s)
    }
}

/** The download as one bar cut into its parts, each a shard filling as its connection saves bytes. */
@Composable
fun SplitBar(item: DownloadItem, live: Live?, height: Float = 12f) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val colors = listOf(Palette.ember, Palette.mint, Palette.gold, Palette.sky)
    val parts = item.parts
    val total = item.size.takeIf { it > 0 } ?: return ProgressBar(item.progress)
    val done = live?.partDone?.takeIf { it.size == parts.size }
    val s = sheen(item.status == Status.RUNNING)
    Canvas(Modifier.fillMaxWidth().height(height.dp)) {
        shards(
            starts = parts.map { it.start.toFloat() / total },
            widths = parts.map { it.length.toFloat() / total },
            fills = parts.mapIndexed { i, p -> (done?.getOrNull(i) ?: p.done).toFloat() / p.length.coerceAtLeast(1) },
            track = track, colors = colors, sheen = s,
        )
    }
}

/**
 * The add button: a diamond that opens a fan of ways in (labels beside small diamonds), the
 * same choices as the design Karuna sent, in this app's own look.
 */
@Composable
fun SpeedDial(modifier: Modifier, onTextFile: () -> Unit, onClipboard: () -> Unit, onLink: () -> Unit, onTorrent: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(if (open) 90f else 0f, animationSpec = spring(dampingRatio = 0.55f), label = "turn")
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier.fillMaxSize().background(Palette.night.copy(alpha = 0.55f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { open = false },
            )
        }
        Column(
            modifier.navigationBarsPadding().padding(end = 22.dp, bottom = 22.dp).align(Alignment.BottomEnd),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val items = listOf(
                Triple("Open .torrent file", Icons.AutoMirrored.Filled.NoteAdd, Dial.torrent) to onTorrent,
                Triple("Import from text file", Icons.Filled.Description, Dial.textFile) to onTextFile,
                Triple("From clipboard", Icons.Filled.ContentPasteGo, Dial.clipboard) to onClipboard,
                Triple("Add link", Icons.Filled.AddLink, Dial.link) to onLink,
            )
            items.forEachIndexed { i, (spec, action) ->
                AnimatedVisibility(
                    open,
                    enter = fadeIn(tween(160, delayMillis = (items.size - 1 - i) * 40)) + slideInVertically(tween(220, delayMillis = (items.size - 1 - i) * 40)) { it / 2 },
                    exit = fadeOut(tween(120)) + slideOutVertically(tween(160)) { it / 2 },
                ) {
                    DialItem(spec.first, spec.second, spec.third) { open = false; action() }
                }
            }
            Box(
                Modifier.size(64.dp)
                    .rotate(45f + turn)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Brush.linearGradient(listOf(Palette.ember, Color(0xFFFF8F5A))))
                    .clickable { open = !open },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Add, if (open) "Close" else "Add download", tint = Color.White, modifier = Modifier.size(30.dp).rotate(-45f))
            }
        }
    }
}

@Composable
private fun DialItem(label: String, icon: ImageVector, color: Color, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 14.dp, bottomStart = 4.dp, topEnd = 4.dp, bottomEnd = 14.dp),
            shadowElevation = 4.dp,
            onClick = onClick,
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).rotate(45f).background(color))
                Spacer(Modifier.width(10.dp))
                Text(label, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall)
            }
        }
        Spacer(Modifier.width(16.dp))
        Box(
            Modifier.size(46.dp).rotate(45f).clip(RoundedCornerShape(13.dp)).background(color).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, label, tint = Color.White, modifier = Modifier.rotate(-45f)) }
        Spacer(Modifier.width(9.dp))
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
