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
import com.bspblueprint.swiftget.ui.theme.Palette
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

    if (ui.showSettings) {
        BackHandler { vm.showSettings(false) }
        SettingsScreen(vm, ui, settings, onClose = { vm.showSettings(false) })
        return
    }

    val shown = items.filter {
        when (ui.filter) {
            Filter.ALL -> true
            Filter.ACTIVE -> it.status == Status.RUNNING || it.status == Status.QUEUED || it.status == Status.PAUSED
            Filter.DONE -> it.status == Status.DONE
            Filter.FAILED -> it.status == Status.FAILED
        }
    }
    val totalSpeed = items.filter { it.status == Status.RUNNING }.sumOf { live[it.id]?.speed ?: 0L }
    val running = items.count { it.status == Status.RUNNING }
    var menu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(14.dp).rotate(45f).background(Palette.ember))
                        Spacer(Modifier.width(12.dp))
                        Text(Brand.NAME, style = MaterialTheme.typography.headlineSmall)
                    }
                },
                actions = {
                    IconButton(onClick = { vm.showSettings(true) }) { Icon(Icons.Filled.Settings, "Settings") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Pause all") }, onClick = { menu = false; vm.pauseAll() })
                            DropdownMenuItem(text = { Text("Resume all") }, onClick = { menu = false; vm.resumeAll() })
                            DropdownMenuItem(text = { Text("Clear finished from list") }, onClick = { menu = false; vm.clearFinished() })
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        snackbarHost = { SnackbarHost(snack) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            Column(Modifier.fillMaxSize()) {
                Dashboard(items = items, speed = totalSpeed, running = running)
                SegmentedFilter(ui.filter, items, vm::setFilter)
                if (shown.isEmpty()) {
                    Empty(ui.filter, Modifier.weight(1f))
                } else {
                    LazyColumn(
                        Modifier.weight(1f),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 120.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(shown, key = { it.id }) { item ->
                            DownloadCard(
                                modifier = Modifier.animateItem(),
                                item = item,
                                live = live[item.id],
                                onClick = { vm.showDetails(item.id) },
                                onPause = { vm.pause(item.id) },
                                onResume = { vm.resume(item.id) },
                                onOpen = {
                                    vm.openIntent(item)?.let { runCatching { context.startActivity(it) }.onFailure { vm.say("No app on this phone opens this kind of file") } }
                                },
                                onAction = { action -> runEntryAction(action, item, vm, context) },
                            )
                        }
                    }
                }
            }
            SpeedDial(
                modifier = Modifier.align(Alignment.BottomEnd),
                onTextFile = { pickText.launch(arrayOf("text/*")) },
                onClipboard = { vm.fromClipboard() },
                onLink = { vm.openAddLink("") },
                onTorrent = { pickTorrent.launch(arrayOf("application/x-bittorrent", "application/octet-stream")) },
            )
        }
    }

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
        items.firstOrNull { it.id == id }?.let { item ->
            DetailsSheet(item = item, live = live[id], vm = vm, onDismiss = { vm.showDetails(null) })
        }
    }
}

/** A dark panel at the top: speed right now, and how many are running, waiting and done. */
@Composable
private fun Dashboard(items: List<DownloadItem>, speed: Long, running: Int) {
    val waiting = items.count { it.status == Status.QUEUED || it.status == Status.PAUSED }
    val done = items.count { it.status == Status.DONE }
    val animated by animateFloatAsState(speed.toFloat(), animationSpec = tween(600), label = "speed")
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 10.dp, bottomEnd = 28.dp, bottomStart = 10.dp))
            .background(Brush.linearGradient(listOf(Palette.ink, Palette.inkSoft))),
    ) {
        // Decorative shards in the corner.
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            drawPath(Path().apply { moveTo(w * 0.72f, 0f); lineTo(w * 0.86f, 0f); lineTo(w * 0.70f, h); lineTo(w * 0.56f, h); close() }, Palette.ember.copy(alpha = 0.16f))
            drawPath(Path().apply { moveTo(w * 0.90f, 0f); lineTo(w, 0f); lineTo(w, h * 0.35f); lineTo(w * 0.82f, h); lineTo(w * 0.74f, h); close() }, Palette.mint.copy(alpha = 0.14f))
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(if (running > 0) "DOWNLOADING NOW" else "ALL QUIET", style = MaterialTheme.typography.labelSmall, color = Palette.emberSoft)
            Text(
                if (running > 0) Format.speed(animated.toLong()) else "Ready",
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Stat("$running", "running", Palette.ember)
                Stat("$waiting", "waiting", Palette.gold)
                Stat("$done", "done", Palette.mint)
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).rotate(45f).background(color))
        Spacer(Modifier.width(7.dp))
        Text(value, style = MaterialTheme.typography.titleSmall, color = Color.White)
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f))
    }
}

/** All / Active / Finished / Stopped, as one pill with a sliding highlight. */
@Composable
private fun SegmentedFilter(selected: Filter, items: List<DownloadItem>, onPick: (Filter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant).padding(4.dp),
    ) {
        Filter.entries.forEach { f ->
            val n = when (f) {
                Filter.ALL -> items.size
                Filter.ACTIVE -> items.count { it.status == Status.RUNNING || it.status == Status.QUEUED || it.status == Status.PAUSED }
                Filter.DONE -> items.count { it.status == Status.DONE }
                Filter.FAILED -> items.count { it.status == Status.FAILED }
            }
            val on = f == selected
            val bg by animateColorAsState(if (on) MaterialTheme.colorScheme.primary else Color.Transparent, label = "tab")
            val fg by animateColorAsState(if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, label = "tabText")
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(50)).background(bg).clickable { onPick(f) }.padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("${f.label} $n", style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Empty(filter: Filter, modifier: Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Canvas(Modifier.size(72.dp)) {
            val w = size.width
            drawPath(Path().apply { moveTo(w * 0.18f, w * 0.12f); lineTo(w * 0.40f, w * 0.12f); lineTo(w * 0.56f, w * 0.62f); lineTo(w * 0.46f, w * 0.86f); close() }, Palette.ember)
            drawPath(Path().apply { moveTo(w * 0.82f, w * 0.12f); lineTo(w * 0.60f, w * 0.12f); lineTo(w * 0.44f, w * 0.62f); lineTo(w * 0.54f, w * 0.86f); close() }, Palette.mint)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            when (filter) {
                Filter.ALL -> "No downloads yet"
                Filter.ACTIVE -> "Nothing downloading"
                Filter.DONE -> "No finished downloads"
                Filter.FAILED -> "Nothing stopped with an error"
            },
            style = MaterialTheme.typography.titleMedium,
        )
        if (filter == Filter.ALL) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Tap + to add a link, paste links from the clipboard, import a text file of links, or open a .torrent file. You can also share a link to ${Brand.NAME} from any app.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
