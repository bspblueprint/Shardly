package com.bspblueprint.swiftget.ui

import com.bspblueprint.swiftget.data.Brand

import android.app.Application
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bspblueprint.swiftget.BuildConfig
import com.bspblueprint.swiftget.CrashReport
import com.bspblueprint.swiftget.ShardlyApp
import com.bspblueprint.swiftget.data.AppSettings
import com.bspblueprint.swiftget.data.DownloadEngine
import com.bspblueprint.swiftget.data.DownloadItem
import com.bspblueprint.swiftget.data.Kind
import com.bspblueprint.swiftget.data.Status
import com.bspblueprint.swiftget.data.LinkInfo
import com.bspblueprint.swiftget.data.Links
import com.bspblueprint.swiftget.data.ReleaseInfo
import com.bspblueprint.swiftget.data.UpdateStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class Filter(val label: String) { ALL("All"), ACTIVE("Active"), DONE("Finished"), FAILED("Stopped") }

/** What the screen shows apart from the list itself. */
data class UiState(
    val filter: Filter = Filter.ALL,
    /** Links waiting for the user to confirm (one link opens the Add link sheet, several the list). */
    val pending: List<String>? = null,
    /** Text for the Add link sheet when it is open. */
    val addLink: String? = null,
    /** File name to prefill in the Download file window (Redownload with additional options). */
    val addName: String = "",
    /** The torrent being downloaded again from that window, so it isn't taken for a second copy. */
    val redownloadId: Long? = null,
    /** The entry waiting for the Remove confirmation. */
    val removeId: Long? = null,
    /** The entry whose file is being copied, moved or renamed. */
    val fileOpsId: Long? = null,
    val message: String? = null,
    val detailsId: Long? = null,
    val showSettings: Boolean = false,
    /** The crash report to show, after Shardly closed by itself or from About. */
    val crashReport: String? = null,
    /** True when there is an old crash report to open from About. */
    val hasCrashReport: Boolean = false,
    // Updates
    val update: UpdateStatus = UpdateStatus(),
    val latest: ReleaseInfo? = null,
    val updateBusy: Boolean = false,
    val updateProgress: Float? = null,
    val updateNote: String? = null,
    val updateFile: File? = null,
    val updateKeyMismatch: Boolean = false,
) {
    val updateAvailable: Boolean get() = (latest?.versionCode ?: 0) > BuildConfig.VERSION_CODE
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val swift = app as ShardlyApp
    val engine = swift.engine
    private val updater = swift.updater

    val items: StateFlow<List<DownloadItem>> = engine.store.items
    val live = engine.live
    val settings: StateFlow<AppSettings> = engine.store.settings

    private val _ui = MutableStateFlow(
        UiState(update = updater.status(), crashReport = swift.crashReport, hasCrashReport = CrashReport.last(app) != null),
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    init {
        if (settings.value.autoCheckUpdates) {
            val last = updater.status().lastCheckAt
            if (System.currentTimeMillis() - last > 6 * 60 * 60 * 1000L) checkUpdate(quiet = true)
        }
    }

    fun setFilter(f: Filter) = _ui.update { it.copy(filter = f) }
    fun say(text: String?) = _ui.update { it.copy(message = text) }

    fun showCrashReport() = _ui.update { it.copy(crashReport = CrashReport.last(getApplication())) }
    fun closeCrashReport() {
        swift.crashReport = null
        _ui.update { it.copy(crashReport = null) }
    }

    // ---- Adding ----

    fun openAddLink(text: String = "", name: String = "", redownloadId: Long? = null) =
        _ui.update { it.copy(addLink = text, addName = name, redownloadId = redownloadId, pending = null) }
    fun closeAdd() = _ui.update { it.copy(addLink = null, addName = "", redownloadId = null, pending = null) }

    /** Links found in some text (clipboard, a shared message, a text file). */
    fun offerLinks(text: String, source: String) {
        val links = Links.find(text)
        when {
            links.isEmpty() -> say("No links found in $source")
            links.size == 1 -> openAddLink(links[0])
            else -> _ui.update { it.copy(pending = links, addLink = null) }
        }
    }

    fun fromClipboard() {
        val cm = getApplication<Application>().getSystemService(ClipboardManager::class.java)
        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.let { clip ->
            (0 until clip.itemCount).joinToString("\n") { clip.getItemAt(it).coerceToText(getApplication()).toString() }
        }.orEmpty()
        if (text.isBlank()) say("The clipboard is empty") else offerLinks(text, "the clipboard")
    }

    fun importTextFile(uri: Uri) = viewModelScope.launch {
        val text = withContext(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { s ->
                    s.readBytes().take(2 * 1024 * 1024).toByteArray().toString(Charsets.UTF_8)
                }
            }.getOrNull()
        }
        if (text == null) say("Couldn't read that file") else offerLinks(text, "that file")
    }

    fun addTorrentFile(uri: Uri) = viewModelScope.launch {
        runCatching { engine.addTorrentFile(uri) }
            .onSuccess {
                say(
                    when {
                        !it.alreadyListed -> "Added “${it.item.fileName}”"
                        it.item.status == Status.DONE -> "“${it.item.fileName}” is already downloaded. Use Redownload to fetch it again."
                        else -> "Updated “${it.item.fileName}” with this .torrent file"
                    },
                )
            }
            .onFailure { say(it.message ?: "Couldn't add that torrent") }
    }

    /** From the Download file dialog: Add (paused) or Start. */
    fun add(url: String, options: DownloadEngine.Options) {
        if (!Links.valid(url)) { say("That doesn't look like a web or magnet link"); return }
        val existing = engine.torrentFor(url)
        val again = _ui.value.redownloadId
        if (existing != null && existing.id == again) engine.redownloadTorrent(existing.id, url, options) else engine.addLink(url, options)
        closeAdd()
        say(
            when {
                existing != null && existing.id == again -> "Downloading again"
                existing != null && existing.status == Status.DONE -> "“${existing.fileName}” is already downloaded. Use Redownload to fetch it again."
                existing != null -> "Updated “${existing.fileName}” with the new link"
                options.start -> "Download started"
                else -> "Added to the list. Tap ▶ to start it."
            },
        )
    }

    fun addAll(urls: List<String>, parts: Int) {
        var added = 0
        var updated = 0
        urls.filter { Links.valid(it) }.forEach {
            if (engine.torrentFor(it) != null) updated++ else added++
            engine.addLink(it, DownloadEngine.Options(parts = parts))
        }
        closeAdd()
        val note = if (updated == 0) "" else " ($updated already in your list)"
        say((if (added == 1) "1 download added" else "$added downloads added") + note)
    }

    /** A link, text or .torrent file shared from another app, or a magnet link tapped in a browser. */
    fun handleIntent(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                when {
                    stream != null && intent.type == "application/x-bittorrent" -> addTorrentFile(stream)
                    stream != null && intent.type?.startsWith("text/") == true -> importTextFile(stream)
                    !text.isNullOrBlank() -> offerLinks(text, "what you shared")
                }
            }
            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return
                if (data.scheme.equals("magnet", true)) openAddLink(data.toString()) else addTorrentFile(data)
            }
        }
    }

    /** Size, name and resume support for the dialog. */
    suspend fun probe(url: String, referer: String?, useProxy: Boolean): Result<LinkInfo> =
        runCatching { engine.probe(url, referer, useProxy) }

    fun storage(): Pair<Long, Long> = engine.output.storage()

    /** Keeps write access to a folder picked in Android's folder picker. Returns its address. */
    fun takeFolder(uri: Uri): String? = runCatching {
        getApplication<Application>().contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        uri.toString().also { engine.rememberFolder(it) }
    }.onFailure { say("${Brand.NAME} couldn't get access to that folder") }.getOrNull()

    fun setDefaultFolder(folder: String?) = editSettings { it.copy(defaultFolder = folder) }

    // ---- List actions ----

    fun pause(id: Long) = engine.pause(id)
    fun resume(id: Long) = engine.resume(id)
    fun restart(id: Long) = engine.restart(id)
    fun remove(id: Long, deleteFile: Boolean) { engine.remove(id, deleteFile); _ui.update { it.copy(detailsId = null) } }
    fun pauseAll() = engine.pauseAll()
    fun resumeAll() = engine.resumeAll()
    fun clearFinished() = engine.clearFinished()
    fun showDetails(id: Long?) = _ui.update { it.copy(detailsId = id) }

    /** Drops a torrent's peers and connects again; the download stays. */
    fun reconnect(id: Long) = viewModelScope.launch {
        val done = withContext(Dispatchers.IO) { engine.torrents.reconnect(id) }
        say(if (done) "Reconnecting to peers. Your download stays." else "There are no connections to reset right now")
    }

    // ---- Entry menu ----

    fun askRemove(id: Long?) = _ui.update { it.copy(removeId = id) }

    fun confirmRemove(deleteFile: Boolean) {
        val id = _ui.value.removeId ?: return
        _ui.update { it.copy(removeId = null) }
        remove(id, deleteFile)
        say(if (deleteFile) "Removed, and the file was deleted" else "Removed from the list. The file is still in storage.")
    }

    /** Opens the Download file window with this entry's link and name, as a new download. */
    fun redownloadWithOptions(item: DownloadItem) {
        _ui.update { it.copy(detailsId = null) }
        when {
            item.kind == Kind.HTTP -> openAddLink(item.url, item.fileName)
            // A torrent from a file has no link to show in the window.
            !Links.isMagnet(item.url) -> redownload(item.id)
            else -> openAddLink(item.url, redownloadId = item.id)
        }
    }

    fun redownload(id: Long) {
        restart(id)
        say("Downloading again")
    }

    fun copyLink(item: DownloadItem) {
        getApplication<Application>().getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(android.content.ClipData.newPlainText("link", item.url))
        say("Download link copied")
    }

    fun openFolder(item: DownloadItem) {
        val ctx = getApplication<Application>()
        val target = item.target
        val intents = if (target != null) engine.output.folderIntents(target, item.shownPath)
        else listOf(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val opened = intents.any { runCatching { ctx.startActivity(it) }.isSuccess }
        if (!opened) say("This phone has no app that opens folders. The file is in ${item.shownPath ?: "Download/" + Brand.FOLDER}.")
    }

    fun showFileOps(id: Long?) = _ui.update { it.copy(fileOpsId = id, detailsId = if (id != null) null else it.detailsId) }

    fun rename(id: Long, newName: String) = viewModelScope.launch {
        if (newName.isBlank()) { say("Type a name first"); return@launch }
        runCatching { engine.rename(id, newName) }
            .onSuccess { showFileOps(null); say("Renamed") }
            .onFailure { say(it.message ?: "Couldn't rename the file") }
    }

    fun copyOrMove(id: Long, uri: Uri, move: Boolean) = viewModelScope.launch {
        val folder = takeFolder(uri) ?: return@launch
        runCatching { engine.copyTo(id, folder, move) }
            .onSuccess { t -> showFileOps(null); say((if (move) "Moved to " else "Copied to ") + (t?.shownPath ?: com.bspblueprint.swiftget.data.Output.folderLabel(folder))) }
            .onFailure { say(it.message ?: "Couldn't copy the file") }
    }

    fun openIntent(item: DownloadItem): Intent? = item.target?.let { engine.output.openIntent(it, item.mimeType) }
    fun shareIntent(item: DownloadItem): Intent? = item.target?.let { engine.output.shareIntent(it, item.mimeType) }

    // ---- Settings ----

    fun showSettings(on: Boolean) = _ui.update { it.copy(showSettings = on) }
    fun editSettings(change: (AppSettings) -> AppSettings) {
        engine.store.editSettings(change)
        engine.schedule()
    }

    // ---- Updates ----

    fun saveToken(t: String) { updater.saveToken(t); _ui.update { it.copy(update = updater.status()) }; checkUpdate(false) }
    fun clearToken() { updater.clearToken(); _ui.update { it.copy(update = updater.status()) } }

    fun checkUpdate(quiet: Boolean) = viewModelScope.launch {
        _ui.update { it.copy(updateBusy = true, updateNote = if (quiet) it.updateNote else null) }
        runCatching { updater.latest() }
            .onSuccess { r ->
                _ui.update {
                    it.copy(
                        latest = r, updateBusy = false, update = updater.status(),
                        updateNote = if (r.versionCode > BuildConfig.VERSION_CODE) "Version ${r.versionName} is ready." else "You have the newest version.",
                    )
                }
            }
            .onFailure { e -> _ui.update { it.copy(updateBusy = false, update = updater.status(), updateNote = if (quiet) it.updateNote else e.message) } }
    }

    fun downloadAndInstall() = viewModelScope.launch {
        val info = _ui.value.latest ?: return@launch
        _ui.update { it.copy(updateBusy = true, updateProgress = 0f, updateNote = "Downloading ${info.versionName}…") }
        runCatching { updater.download(info) { p -> _ui.update { s -> s.copy(updateProgress = p) } } }
            .onSuccess { f ->
                val same = updater.sameKey(f)
                if (same == false) {
                    _ui.update {
                        it.copy(
                            updateBusy = false, updateProgress = null, updateFile = f, updateKeyMismatch = true,
                            updateNote = "This build is signed with a different key from the app on this phone, so Android won't install it over the top. Uninstall ${Brand.NAME} once, then install it from the GitHub release.",
                        )
                    }
                } else {
                    _ui.update { it.copy(updateBusy = false, updateProgress = null, updateFile = f, updateKeyMismatch = false, updateNote = "Downloaded. Android will ask you to confirm the install.") }
                    install()
                }
            }
            .onFailure { e -> _ui.update { it.copy(updateBusy = false, updateProgress = null, updateNote = e.message) } }
    }

    fun install() {
        val f = _ui.value.updateFile ?: return
        val ctx = getApplication<Application>()
        if (!updater.canInstall()) {
            _ui.update { it.copy(updateNote = "Allow ${Brand.NAME} to install apps, then tap Install again.") }
            ctx.startActivity(updater.allowInstallsIntent())
            return
        }
        ctx.startActivity(updater.installIntent(f))
    }
}
