package com.bspblueprint.swiftget.ui

import com.bspblueprint.swiftget.data.Brand

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import com.bspblueprint.swiftget.data.DownloadItem
import com.bspblueprint.swiftget.data.Kind
import com.bspblueprint.swiftget.ui.theme.Space
import com.bspblueprint.swiftget.data.Live
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bspblueprint.swiftget.data.Status

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: MainViewModel) {
    val items by vm.items.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snack = remember { SnackbarHostState() }

    val pickText = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importTextFile) }
    val pickTorrent = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::addTorrentFile) }

    LaunchedEffect(ui.message) {
        ui.message?.let { snack.showSnackbar(it); vm.say(null) }
    }

    ui.crashReport?.let { CrashDialog(it, onClose = vm::closeCrashReport) }

    if (ui.showSettings) {
        BackHandler { vm.showSettings(false) }
        SettingsScreen(ui, settings, vm.settingsActions(), onClose = { vm.showSettings(false) })
        return
    }

    // A torrent has a page of its own, with tabs; other downloads open a sheet over the list.
    val torrent = ui.detailsId?.let { id -> items.firstOrNull { it.id == id && it.kind == Kind.TORRENT } }
    if (torrent != null) {
        BackHandler { vm.showDetails(null) }
        TorrentScreen(torrent, live[torrent.id]?.note, vm, snackbar = { SnackbarHost(snack) })
    } else HomeScreen(
        items = items,
        live = live,
        filter = ui.filter,
        onFilter = vm::setFilter,
        onSettings = { vm.showSettings(true) },
        onPauseAll = vm::pauseAll,
        onResumeAll = vm::resumeAll,
        onClearFinished = vm::clearFinished,
        onCard = { vm.showDetails(it.id) },
        onPause = { vm.pause(it.id) },
        onResume = { vm.resume(it.id) },
        onOpen = { item ->
            vm.openIntent(item)?.let { runCatching { context.startActivity(it) }.onFailure { vm.say("No app on this phone opens this kind of file") } }
        },
        onAction = { action, item -> runEntryAction(action, item, vm, context) },
        onTextFile = { pickText.launch(arrayOf("text/*")) },
        onClipboard = { vm.fromClipboard() },
        onLink = { vm.openAddLink("") },
        onTorrent = { pickTorrent.launch(arrayOf("application/x-bittorrent", "application/octet-stream")) },
        snackbar = { SnackbarHost(snack) },
    )

    ui.addLink?.let { text ->
        DownloadDialog(initial = text, settings = settings, vm = vm, onDismiss = vm::closeAdd, initialName = ui.addName)
    }
    ui.pending?.let { links ->
        AddManyDialog(links = links, defaultParts = settings.parts, onDismiss = vm::closeAdd, onAdd = vm::addAll)
    }
    ui.removeId?.let { id ->
        items.firstOrNull { it.id == id }?.let { item -> RemoveDialog(item, onNo = { vm.askRemove(null) }, onDelete = vm::confirmRemove) }
    }
    ui.fileOpsId?.let { id ->
        items.firstOrNull { it.id == id }?.let { item -> FileOpsDialog(item, vm, onDismiss = { vm.showFileOps(null) }) }
    }
    ui.detailsId?.let { id ->
        items.firstOrNull { it.id == id && it.kind != Kind.TORRENT }?.let { item ->
            DetailsSheet(item = item, live = live[id], vm = vm, onDismiss = { vm.showDetails(null) })
        }
    }
}

/** The main screen, drawn from plain values so it can also be previewed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    items: List<DownloadItem>,
    live: Map<Long, Live>,
    filter: Filter,
    onFilter: (Filter) -> Unit,
    onSettings: () -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onClearFinished: () -> Unit,
    onCard: (DownloadItem) -> Unit,
    onPause: (DownloadItem) -> Unit,
    onResume: (DownloadItem) -> Unit,
    onOpen: (DownloadItem) -> Unit,
    onAction: (EntryAction, DownloadItem) -> Unit,
    onTextFile: () -> Unit,
    onClipboard: () -> Unit,
    onLink: () -> Unit,
    onTorrent: () -> Unit,
    snackbar: @Composable () -> Unit = {},
    dialOpen: Boolean = false,
) {
    val shown = items.filter { filter.matches(it.status) }
    val speed = items.filter { it.status == Status.RUNNING }.sumOf { live[it.id]?.speed ?: 0L }
    var menu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppMark(28.dp)
                        Spacer(Modifier.width(Space.m))
                        Text(Brand.NAME, style = MaterialTheme.typography.titleLarge)
                    }
                },
                actions = {
                    IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Pause all") }, leadingIcon = { Icon(Icons.Outlined.PauseCircle, null) }, onClick = { menu = false; onPauseAll() })
                            DropdownMenuItem(text = { Text("Resume all") }, leadingIcon = { Icon(Icons.Outlined.PlayCircle, null) }, onClick = { menu = false; onResumeAll() })
                            DropdownMenuItem(text = { Text("Clear finished from list") }, leadingIcon = { Icon(Icons.Outlined.ClearAll, null) }, onClick = { menu = false; onClearFinished() })
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
        snackbarHost = snackbar,
        containerColor = MaterialTheme.colorScheme.surface,
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            Column(Modifier.fillMaxSize()) {
                Summary(items = items, speed = speed)
                FilterRow(filter, items, onFilter)
                if (shown.isEmpty()) {
                    Empty(filter, Modifier.weight(1f))
                } else {
                    LazyColumn(
                        Modifier.weight(1f),
                        contentPadding = PaddingValues(start = Space.l, end = Space.l, top = Space.xs, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        items(shown, key = { it.id }) { item ->
                            DownloadCard(
                                modifier = Modifier.animateItem(),
                                item = item,
                                live = live[item.id],
                                onClick = { onCard(item) },
                                onPause = { onPause(item) },
                                onResume = { onResume(item) },
                                onOpen = { onOpen(item) },
                                onAction = { action -> onAction(action, item) },
                            )
                        }
                    }
                }
            }
            SpeedDial(
                modifier = Modifier.align(Alignment.BottomEnd),
                onTextFile = onTextFile,
                onClipboard = onClipboard,
                onLink = onLink,
                onTorrent = onTorrent,
                startOpen = dialOpen,
            )
        }
    }
}

fun Filter.matches(status: Status): Boolean = when (this) {
    Filter.ALL -> true
    Filter.ACTIVE -> status == Status.RUNNING || status == Status.QUEUED || status == Status.PAUSED
    Filter.DONE -> status == Status.DONE
    Filter.FAILED -> status == Status.FAILED
}

/** Total speed now, and how many downloads are active, waiting and finished. */
@Composable
private fun Summary(items: List<DownloadItem>, speed: Long) {
    val running = items.count { it.status == Status.RUNNING }
    val waiting = items.count { it.status == Status.QUEUED || it.status == Status.PAUSED }
    val done = items.count { it.status == Status.DONE }
    val animated by animateFloatAsState(speed.toFloat(), animationSpec = tween(600), label = "speed")
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.xs),
    ) {
        Column(Modifier.padding(Space.l)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (running > 0) "Downloading" else "No active downloads",
                        style = MaterialTheme.typography.labelLarge,
                        color = scheme.onSurfaceVariant,
                    )
                    Text(
                        if (running > 0) Format.speed(animated.toLong()) else "Ready",
                        style = MaterialTheme.typography.headlineSmall,
                        color = scheme.onSurface,
                    )
                }
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(if (running > 0) scheme.primaryContainer else scheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Speed, null,
                        tint = if (running > 0) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider(Modifier.padding(vertical = Space.m), color = scheme.outlineVariant)
            Row {
                Stat("$running", "Active", Modifier.weight(1f))
                Stat("$waiting", "Waiting", Modifier.weight(1f))
                Stat("$done", "Finished", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** All / Active / Finished / Stopped, as filter chips with counts. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterRow(selected: Filter, items: List<DownloadItem>, onPick: (Filter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.l, vertical = Space.s),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Filter.entries.forEach { f ->
            val n = items.count { f.matches(it.status) }
            FilterChip(
                selected = f == selected,
                onClick = { onPick(f) },
                label = { Text("${f.label} $n") },
                leadingIcon = if (f == selected) { { Icon(Icons.Filled.Check, null, Modifier.size(FilterChipDefaults.IconSize)) } } else null,
            )
        }
    }
}

@Composable
private fun Empty(filter: Filter, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(horizontal = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(scheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.FileDownload, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(Space.l))
        Text(
            when (filter) {
                Filter.ALL -> "No downloads yet"
                Filter.ACTIVE -> "Nothing downloading"
                Filter.DONE -> "No finished downloads"
                Filter.FAILED -> "Nothing stopped with an error"
            },
            style = MaterialTheme.typography.titleMedium,
            color = scheme.onSurface,
        )
        if (filter == Filter.ALL) {
            Spacer(Modifier.height(Space.s))
            Text(
                "Tap + to add a link, paste links from the clipboard, import a text file of links, or open a .torrent file. You can also share a link to ${Brand.NAME} from any app.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
