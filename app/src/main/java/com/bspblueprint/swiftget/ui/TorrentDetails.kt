package com.bspblueprint.swiftget.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bspblueprint.swiftget.data.DownloadItem
import com.bspblueprint.swiftget.data.FilePriority
import com.bspblueprint.swiftget.data.Links
import com.bspblueprint.swiftget.data.PeerLine
import com.bspblueprint.swiftget.data.Status
import com.bspblueprint.swiftget.data.TorrentFile
import com.bspblueprint.swiftget.data.TorrentStats
import com.bspblueprint.swiftget.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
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

enum class TorrentTab(val label: String) { DETAILS("Details"), STATUS("Status"), FILES("Files"), TRACKERS("Trackers"), PEERS("Peers") }

/** What can be done from a torrent's page. */
data class TorrentActions(
    val back: () -> Unit = {},
    val pause: () -> Unit = {},
    val resume: () -> Unit = {},
    val reconnect: () -> Unit = {},
    val copyLink: () -> Unit = {},
    val redownload: () -> Unit = {},
    val remove: () -> Unit = {},
    val open: () -> Unit = {},
    val share: () -> Unit = {},
    val fileOps: () -> Unit = {},
    val setPriorities: (Map<Int, Int>) -> Unit = {},
    /** Sequential, then first and last pieces first. */
    val setOrder: (Boolean, Boolean) -> Unit = { _, _ -> },
    /** Download, then upload, in bytes a second; 0 = no limit. */
    val setLimits: (Int, Int) -> Unit = { _, _ -> },
)

/** A torrent's own page, reading the engine once a second while it is open. */
@Composable
fun TorrentScreen(item: DownloadItem, note: String?, vm: MainViewModel, snackbar: @Composable () -> Unit) {
    val context = LocalContext.current
    val stats by produceState<TorrentStats?>(null, item.id, item.status) {
        while (true) {
            value = withContext(Dispatchers.IO) { vm.engine.torrents.stats(item.id) }
            delay(1000)
        }
    }
    val actions = TorrentActions(
        back = { vm.showDetails(null) },
        pause = { vm.pause(item.id) },
        resume = { vm.resume(item.id) },
        reconnect = { vm.reconnect(item.id) },
        copyLink = { vm.copyLink(item) },
        redownload = { vm.redownload(item.id) },
        remove = { vm.askRemove(item.id) },
        open = { vm.openIntent(item)?.let { runCatching { context.startActivity(it) }.onFailure { vm.say("No app on this phone opens this kind of file") } } },
        share = { vm.shareIntent(item)?.let { runCatching { context.startActivity(it) } } },
        fileOps = { vm.showFileOps(item.id) },
        setPriorities = { vm.engine.setFilePriorities(item.id, it) },
        setOrder = { sequential, edges -> vm.engine.setDownloadOrder(item.id, sequential, edges) },
        setLimits = { down, up -> vm.engine.setSpeedLimits(item.id, down, up) },
    )
    TorrentPage(item, stats, note, actions, snackbar = snackbar)
}

/** The page itself, drawn from plain values so it can also be previewed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TorrentPage(
    item: DownloadItem,
    stats: TorrentStats?,
    note: String?,
    actions: TorrentActions,
    startTab: TorrentTab = TorrentTab.STATUS,
    snackbar: @Composable () -> Unit = {},
) {
    var tab by rememberSaveable(item.id) { mutableStateOf(startTab) }
    var menu by remember { mutableStateOf(false) }
    // There are peers to reconnect to while it downloads or shares.
    val connected = stats != null && !stats.paused && (item.status == Status.RUNNING || item.status == Status.DONE)
    val scheme = MaterialTheme.colorScheme

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(item.fileName.ifBlank { "Torrent" }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
                    navigationIcon = { IconButton(onClick = actions.back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    actions = {
                        if (item.status == Status.RUNNING || item.status == Status.QUEUED) {
                            IconButton(onClick = actions.pause) { Icon(Icons.Filled.Pause, "Pause") }
                        } else if (item.status != Status.DONE) {
                            IconButton(onClick = actions.resume) { Icon(Icons.Filled.PlayArrow, "Resume") }
                        }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                MenuEntry("Reset peer connections", connected) { menu = false; actions.reconnect() }
                                if (item.status == Status.DONE && item.target != null) {
                                    MenuEntry("Open") { menu = false; actions.open() }
                                    MenuEntry("Share") { menu = false; actions.share() }
                                    MenuEntry("Copy/Move/Rename file") { menu = false; actions.fileOps() }
                                }
                                MenuEntry(if (Links.isMagnet(item.url)) "Copy link" else "Copy name") { menu = false; actions.copyLink() }
                                if (item.status != Status.QUEUED) MenuEntry("Redownload") { menu = false; actions.redownload() }
                                MenuEntry("Remove") { menu = false; actions.remove() }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = scheme.surface),
                )
                ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = Space.s, containerColor = scheme.surface) {
                    TorrentTab.entries.forEach { t ->
                        Tab(selected = t == tab, onClick = { tab = t }, text = { Text(t.label, maxLines = 1) })
                    }
                }
            }
        },
        snackbarHost = snackbar,
        containerColor = scheme.surface,
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            when (tab) {
                TorrentTab.DETAILS -> DetailsTab(item, actions)
                TorrentTab.STATUS -> StatusTab(item, stats, note, connected, actions)
                TorrentTab.FILES -> FilesTab(item, actions)
                TorrentTab.TRACKERS -> TrackersTab(stats)
                TorrentTab.PEERS -> PeersTab(stats)
            }
        }
    }
}

@Composable
private fun MenuEntry(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, enabled = enabled, onClick = onClick)
}

// ---- Status ----

private fun statusWord(item: DownloadItem, stats: TorrentStats?, note: String?): String = when (item.status) {
    Status.PAUSED -> "Paused"
    Status.QUEUED -> "Waiting"
    Status.FAILED -> "Stopped"
    Status.DONE -> if (stats != null && !stats.paused) "Sharing" else "Finished"
    Status.RUNNING -> when {
        note?.startsWith("Waiting") == true -> note
        stats == null -> "Starting"
        stats.checking -> "Checking"
        !stats.hasMetadata -> "Finding peers"
        stats.seeding -> "Finishing"
        else -> "Downloading"
    }
}

@Composable
private fun StatusTab(item: DownloadItem, stats: TorrentStats?, note: String?, connected: Boolean, actions: TorrentActions) {
    val none = "–"
    val running = stats?.takeIf { !it.paused }
    val size = stats?.wanted?.takeIf { it > 0 } ?: item.size
    val done = stats?.takeIf { it.hasMetadata && !it.checking }?.done ?: item.downloaded
    val uploaded = stats?.uploadedTotal ?: item.uploaded
    val active = stats?.activeSeconds ?: item.activeSeconds
    val seeding = stats?.seedingSeconds ?: item.seedingSeconds
    val cells = listOf(
        "Status" to statusWord(item, stats, note),
        "Speed" to (running?.let { "↓ ${Format.speed(it.downSpeed)}\n↑ ${Format.speed(it.upSpeed)}" } ?: none),
        "Downloaded" to if (size > 0) "${Format.bytes(done)} of ${Format.bytes(size)} (${Format.percent((done.toFloat() / size).coerceIn(0f, 1f))})" else Format.bytes(done),
        "Uploaded" to Format.bytes(uploaded),
        "Share ratio" to if (done > 0) String.format(Locale.US, "%.2f", uploaded.toDouble() / done) else none,
        "Time left" to (running?.takeIf { item.status == Status.RUNNING }?.let { Format.eta(size - done, it.downSpeed)?.removeSuffix(" left") } ?: none),
        "Peers" to (running?.let { "${it.peers} connected\n${it.knownPeers} found" } ?: none),
        "Seeds" to (running?.let { "${it.seeds} connected" + if (it.swarmSeeds >= 0) "\n${it.swarmSeeds} in total" else "" } ?: none),
        "Active time" to if (active > 0) duration(active) else none,
        "Seeding time" to if (seeding > 0) duration(seeding) else none,
        "Availability" to (running?.takeIf { it.copies >= 0 && it.peers > 0 }?.let { String.format(Locale.US, "%.2f copies", it.copies) } ?: none),
        "Pieces" to (stats?.takeIf { it.pieces > 0 }?.let { "${it.piecesDone} of ${it.pieces}\n${Format.bytes(it.pieceSize.toLong())} each" } ?: none),
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
        cells.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                StatCell(pair[0].first, pair[0].second, Modifier.weight(1f))
                VerticalDivider(Modifier.fillMaxHeight(), color = MaterialTheme.colorScheme.outlineVariant)
                StatCell(pair[1].first, pair[1].second, Modifier.weight(1f))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        Column(Modifier.padding(horizontal = Space.l, vertical = Space.m)) {
            (item.error ?: note?.takeIf { item.status == Status.RUNNING })?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(Space.m))
            }
            stats?.let { PieceMap(it.pieceMap) }

            Heading("Speed limit for this torrent")
            LimitRow("Download", item.downLimit) { actions.setLimits(it, item.upLimit) }
            LimitRow("Upload", item.upLimit) { actions.setLimits(item.downLimit, it) }

            Spacer(Modifier.height(Space.m))
            OutlinedButton(onClick = actions.reconnect, enabled = connected) {
                Icon(Icons.Filled.Refresh, null)
                Spacer(Modifier.width(Space.s))
                Text("Reset peer connections")
            }
            Text(
                "Drops every peer and connects again. What you have downloaded stays.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier) {
    Column(modifier.padding(horizontal = Space.l, vertical = Space.m)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(Space.xs))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Space.m, bottom = Space.xs))
}

/** The speeds offered for a limit, in bytes a second; 0 = no limit. */
val SPEED_LIMITS = listOf(0, 50, 100, 250, 500, 1024, 2048, 5120, 10240).map { it * 1024 }

fun limitLabel(limit: Int): String = if (limit <= 0) "No limit" else Format.speed(limit.toLong())

@Composable
private fun LimitRow(label: String, limit: Int, onPick: (Int) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Box {
            TextButton(onClick = { menu = true }) {
                Text(limitLabel(limit))
                Icon(Icons.Filled.ArrowDropDown, "Change the ${label.lowercase()} limit")
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                SPEED_LIMITS.forEach { v -> MenuEntry(limitLabel(v)) { menu = false; onPick(v) } }
                MenuEntry("Other…") { menu = false; custom = if (limit > 0) "${limit / 1024}" else "" }
            }
        }
    }
    custom?.let { text ->
        val kb = text.toIntOrNull()
        AlertDialog(
            onDismissRequest = { custom = null },
            title = { Text("$label limit") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> custom = v.filter(Char::isDigit).take(6) },
                    label = { Text("KB a second") },
                    supportingText = { Text("0 means no limit") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                )
            },
            confirmButton = { Button(onClick = { custom = null; onPick((kb ?: 0) * 1024) }, enabled = kb != null) { Text("Set") } },
            dismissButton = { TextButton(onClick = { custom = null }) { Text("Cancel") } },
        )
    }
}

// ---- Files ----

private fun tidy(p: Map<Int, Int>) = p.filterValues { it != FilePriority.NORMAL }

private fun priorityLabel(p: Int) = when (p) {
    FilePriority.SKIP -> "Skip"
    FilePriority.LOW -> "Low"
    FilePriority.HIGH -> "High"
    else -> "Normal"
}

/**
 * Which files to fetch and in what order. Ticks and priorities take effect on Apply; the two
 * order choices at once. A finished torrent's list is only for looking at.
 */
@Composable
private fun FilesTab(item: DownloadItem, actions: TorrentActions) {
    val files = item.files
    if (files.isEmpty()) {
        Empty("The list of files appears once the torrent has started and its details have arrived.")
        return
    }
    val editable = item.status != Status.DONE
    var picks by remember(item.id, item.filePriorities) { mutableStateOf(item.filePriorities) }
    var folders by rememberSaveable(item.id) { mutableStateOf(false) }
    var search by rememberSaveable(item.id) { mutableStateOf("") }
    val pending = tidy(picks) != tidy(item.filePriorities)
    fun priority(f: TorrentFile) = picks[f.index] ?: FilePriority.NORMAL
    fun set(changed: List<TorrentFile>, value: Int) {
        picks = picks + changed.associate { it.index to value }
    }
    val chosen = files.filter { priority(it) != FilePriority.SKIP }
    val shown = files.filter { search.isBlank() || it.path.contains(search.trim(), ignoreCase = true) }
    fun tick(list: List<TorrentFile>, on: Boolean) =
        if (on) set(list.filter { priority(it) == FilePriority.SKIP }, FilePriority.NORMAL) else set(list, FilePriority.SKIP)

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f)) {
            item {
                Column(Modifier.padding(horizontal = Space.s)) {
                    CheckRow("Download in order, start to end", item.sequential, editable) { actions.setOrder(it, item.edgesFirst) }
                    CheckRow("First and last pieces of each file first", item.edgesFirst, editable) { actions.setOrder(item.sequential, it) }
                    CheckRow("Folder view", folders, true) { folders = it }
                    CheckRow("Select all · ${chosen.size} of ${files.size}, ${Format.bytes(chosen.sumOf { it.size })}", chosen.size == files.size, editable) { tick(files, it) }
                    if (files.size > 5) {
                        OutlinedTextField(
                            value = search, onValueChange = { search = it }, label = { Text("Search files") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.s),
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(top = Space.s), color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (folders) {
                shown.groupBy { it.path.substringBeforeLast('/', "") }.toSortedMap().forEach { (folder, inside) ->
                    item(key = "folder:$folder") {
                        CheckRow(folder.ifBlank { "(top folder)" }, inside.all { priority(it) != FilePriority.SKIP }, editable) { tick(inside, it) }
                    }
                    items(inside, key = { it.index }) { f ->
                        FileRow(f, f.path.substringAfterLast('/'), priority(f), editable) { set(listOf(f), it) }
                    }
                }
            } else {
                items(shown, key = { it.index }) { f ->
                    FileRow(f, f.path, priority(f), editable) { set(listOf(f), it) }
                }
            }
            if (!editable) item {
                Text(
                    "This torrent is finished. Redownload fetches the chosen files again, and you can change the choice while it runs.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(Space.l),
                )
            }
        }
        if (pending && editable) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Space.l, vertical = Space.s),
                    horizontalArrangement = Arrangement.spacedBy(Space.s),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (chosen.isEmpty()) "Keep at least one file" else "Not applied yet",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { picks = item.filePriorities }) { Text("Undo") }
                    Button(onClick = { actions.setPriorities(tidy(picks)) }, enabled = chosen.isNotEmpty()) { Text("Apply") }
                }
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun FileRow(f: TorrentFile, name: String, priority: Int, editable: Boolean, onPick: (Int) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val share = if (f.size > 0) (f.done.toFloat() / f.size).coerceIn(0f, 1f) else 1f
    Row(Modifier.fillMaxWidth().padding(start = Space.l, end = Space.s, top = Space.s), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(Space.xs))
            LinearProgressIndicator(progress = { share }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${Format.bytes(f.done)} of ${Format.bytes(f.size)} · ${Format.percent(share)}",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Box {
                    TextButton(onClick = { menu = true }, enabled = editable && priority != FilePriority.SKIP) {
                        Text("Priority: ${priorityLabel(priority)}", style = MaterialTheme.typography.labelMedium)
                        Icon(Icons.Filled.ArrowDropDown, null)
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        listOf(FilePriority.HIGH, FilePriority.NORMAL, FilePriority.LOW).forEach { p ->
                            MenuEntry(priorityLabel(p)) { menu = false; onPick(p) }
                        }
                    }
                }
            }
        }
        Checkbox(
            checked = priority != FilePriority.SKIP,
            onCheckedChange = { onPick(if (it) FilePriority.NORMAL else FilePriority.SKIP) },
            enabled = editable,
        )
    }
}

// ---- Trackers, peers, details ----

@Composable
private fun TrackersTab(stats: TorrentStats?) {
    if (stats == null) {
        Empty("Start the torrent to see how it is looking for peers.")
        return
    }
    val sources = listOf("DHT" to stats.dht, "Local network (LSD)" to stats.lsd, "Peer exchange (PeX)" to stats.pex)
    LazyColumn(Modifier.fillMaxSize()) {
        items(sources) { (name, state) -> ListLine(name, state) }
        items(stats.trackers) { ListLine(trackerName(it.url), it.state) }
    }
}

@Composable
private fun PeersTab(stats: TorrentStats?) {
    val peers = stats?.topPeers.orEmpty()
    if (peers.isEmpty()) {
        Empty("No peers connected right now.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(peers) { PeerRow(it) }
    }
}

@Composable
private fun PeerRow(p: PeerLine) = ListLine(
    listOfNotNull(p.address.ifBlank { null }, p.app.ifBlank { null }).joinToString(" · "),
    "↓ ${Format.speed(p.down)} · ↑ ${Format.speed(p.up)} · has ${Format.percent(p.progress)}",
)

/** A name that needs the whole width, with its state or numbers underneath. */
@Composable
private fun ListLine(first: String, second: String) {
    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = Space.l, vertical = Space.s)) {
            Text(first, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsTab(item: DownloadItem, actions: TorrentActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(Space.l)) {
        InfoRow("Name", item.fileName)
        InfoRow("Size", if (item.size > 0) Format.bytes(item.size) else "Not known yet")
        if (item.files.isNotEmpty()) InfoRow("Files", "${item.files.count { item.priorityOf(it.index) != FilePriority.SKIP }} chosen of ${item.files.size}")
        item.shownPath?.let { InfoRow("Saved in", it) }
        item.infoHash?.let { InfoRow("Info hash", it) }
        if (Links.isMagnet(item.url)) InfoRow("Link", item.url)
        InfoRow("Added", DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.createdAt)))
        item.error?.let { InfoRow("Note", it) }
        Spacer(Modifier.height(Space.m))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            if (item.status == Status.DONE && item.target != null) {
                Button(onClick = actions.open) { Text("Open") }
                OutlinedButton(onClick = actions.share) { Text("Share") }
                TextButton(onClick = actions.fileOps) { Text("Copy/Move/Rename") }
            }
            TextButton(onClick = actions.copyLink) { Text(if (Links.isMagnet(item.url)) "Copy link" else "Copy name") }
            if (item.status != Status.QUEUED) TextButton(onClick = actions.redownload) { Text("Redownload") }
            TextButton(onClick = actions.remove) { Text("Remove", color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun Empty(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(Space.l))
}

/** The torrent from start to end: filled where the pieces are already here. */
@Composable
private fun PieceMap(map: List<Float>) {
    if (map.isEmpty()) return
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(4.dp))) {
        drawRect(track)
        val w = size.width / map.size
        map.forEachIndexed { i, share ->
            if (share > 0f) drawRect(fill, topLeft = Offset(i * w, 0f), size = Size(w + 1f, size.height), alpha = 0.25f + 0.75f * share)
        }
    }
    Spacer(Modifier.height(6.dp))
}
