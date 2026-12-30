package com.bspblueprint.swiftget.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bspblueprint.swiftget.data.DownloadItem
import com.bspblueprint.swiftget.data.PeerLine
import com.bspblueprint.swiftget.data.Status
import com.bspblueprint.swiftget.data.TorrentStats
import java.util.Locale

/** "5 peers · 3 seeds · ↑ 30 KB/s", the second line under a running torrent in the list. */
fun torrentLine(item: DownloadItem, stats: TorrentStats?): String = listOfNotNull(
    count(stats?.peers ?: item.peers, "peer"),
    count(stats?.seeds ?: item.seeds, "seed"),
    stats?.let { "↑\u00A0" + Format.speed(it.upSpeed) },
    stats?.takeIf { it.pieces > 0 }?.let { "${it.piecesDone}/${it.pieces}\u00A0pieces" },
).joinToString(" · ")

private fun count(n: Int, what: String) = "$n $what" + if (n == 1) "" else "s"

/** "1 h 5 min", "3 min 20 s". */
fun duration(seconds: Long): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60} min ${seconds % 60} s"
    else -> "${seconds / 3600} h ${(seconds % 3600) / 60} min"
}

/** A tracker's address cut to its host, which is the part worth reading (and hides personal keys). */
fun trackerName(url: String): String = url.substringAfter("://").substringBefore('/').substringAfterLast('@').ifBlank { url }

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
}

/**
 * What a torrent is doing. [stats] is there while it runs; otherwise only what was saved.
 */
@Composable
fun TorrentDetails(item: DownloadItem, stats: TorrentStats?, speed: Long) {
    val uploaded = stats?.uploadedTotal ?: item.uploaded
    val downloaded = stats?.downloadedTotal ?: item.downloaded
    val ratio = if (downloaded > 0) String.format(Locale.US, " · share ratio %.2f", uploaded.toDouble() / downloaded) else ""
    if (stats == null) {
        InfoRow("Uploaded", Format.bytes(uploaded) + if (item.status == Status.DONE) ratio else "")
        return
    }
    Heading("Now")
    InfoRow("Download", Format.speed(speed))
    InfoRow("Upload", Format.speed(stats.upSpeed))
    InfoRow("Time left", Format.eta(item.size - item.downloaded, speed)?.removeSuffix(" left") ?: "Not known yet")
    InfoRow("Running for", duration(stats.activeSeconds))

    Heading("Peers")
    InfoRow("Connected", "${stats.peers} (${stats.seeds} of them seeds)")
    if (stats.swarmSeeds >= 0 || stats.swarmPeers >= 0) {
        InfoRow("Sharing it", "${stats.swarmSeeds.coerceAtLeast(0)} seeds · ${stats.swarmPeers.coerceAtLeast(0)} downloading, says the tracker")
    }
    InfoRow("Addresses", "${stats.knownPeers} found")
    stats.topPeers.forEach { PeerRow(it) }

    if (stats.pieces > 0) {
        Heading("Pieces")
        InfoRow("Have", "${stats.piecesDone} of ${stats.pieces} · ${Format.bytes(stats.pieceSize.toLong())} each")
        if (stats.copies >= 0 && stats.peers > 0) InfoRow("Copies", String.format(Locale.US, "%.1f among connected peers", stats.copies))
        PieceMap(stats.pieceMap)
    }
    InfoRow("Downloaded", Format.bytes(downloaded))
    InfoRow("Uploaded", Format.bytes(uploaded) + ratio)

    if (stats.trackers.isNotEmpty()) {
        Heading("Trackers")
        stats.trackers.forEach { TwoLines(trackerName(it.url), it.state) }
    }
}

@Composable
private fun PeerRow(p: PeerLine) = TwoLines(
    listOfNotNull(p.address.ifBlank { null }, p.app.ifBlank { null }).joinToString(" · "),
    "↓ ${Format.speed(p.down)} · ↑ ${Format.speed(p.up)} · has ${Format.percent(p.progress)}",
)

/** A name that needs the whole width, with its numbers underneath. */
@Composable
private fun TwoLines(first: String, second: String) {
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(first, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(second, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The torrent from start to end: filled where the pieces are already here. */
@Composable
private fun PieceMap(map: List<Float>) {
    if (map.isEmpty()) return
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = MaterialTheme.colorScheme.primary
    Spacer(Modifier.height(4.dp))
    Canvas(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(4.dp))) {
        drawRect(track)
        val w = size.width / map.size
        map.forEachIndexed { i, share ->
            if (share > 0f) drawRect(fill, topLeft = Offset(i * w, 0f), size = Size(w + 1f, size.height), alpha = 0.25f + 0.75f * share)
        }
    }
    Spacer(Modifier.height(6.dp))
}
