package com.bspblueprint.swiftget.data

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.bspblueprint.swiftget.MainActivity
import com.bspblueprint.swiftget.R
import com.bspblueprint.swiftget.service.DownloadService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The download queue. Starts downloads up to the "at the same time" limit from Settings, keeps
 * the rest waiting, and starts the next one whenever one ends. Survives the app being closed:
 * anything that was running carries on when the app opens again.
 */
class DownloadEngine(private val context: Context, val scope: CoroutineScope, closedByItself: Boolean = false) {
    val store = Store(context.filesDir, scope)
    val output = Output(context)
    val torrents = TorrentEngine(context, store, output, vpn = ::vpnAddresses)
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    private val jobs = ConcurrentHashMap<Long, Job>()
    private val _live = MutableStateFlow<Map<Long, Live>>(emptyMap())
    val live: StateFlow<Map<Long, Live>> = _live.asStateFlow()

    init {
        // Downloads that were running when the app closed go back in the queue. Torrents don't after
        // a crash: starting the same one again at once could close the app again and again.
        store.items.value.filter { it.active }.forEach { item ->
            if (closedByItself && item.kind == Kind.TORRENT) {
                store.update(item.id) { it.copy(status = Status.PAUSED, error = "Paused because Shardly closed unexpectedly. Tap Resume to try again.") }
            } else if (item.status == Status.RUNNING) {
                store.update(item.id) { it.copy(status = Status.QUEUED) }
            }
        }
        store.flush()
        watchProtection()
        schedule()
    }

    // ---- Torrent protection ----

    /** Passes network and settings changes on to the torrent engine as they happen. */
    private fun watchProtection() {
        scope.launch(Dispatchers.IO) {
            store.settings.map { Triple(it.vpnOnlyTorrents, it.encryptedTorrents, it.seedAfterDone) }
                .distinctUntilChanged()
                .drop(1)
                .collect { (_, _, seed) ->
                    torrents.refreshProtection()
                    if (!seed) torrents.stopSharing()
                }
        }
        val changed = object : ConnectivityManager.NetworkCallback() {
            private fun refresh() {
                scope.launch(Dispatchers.IO) { torrents.refreshProtection() }
            }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refresh()
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = refresh()
            override fun onLost(network: Network) = refresh()
        }
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(changed) }
    }

    /** The addresses of the VPN this app's traffic goes through; empty when there's none. */
    fun vpnAddresses(): List<String> = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val network = cm.activeNetwork ?: return emptyList()
        if (cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) return emptyList()
        cm.getLinkProperties(network)?.linkAddresses.orEmpty()
            .map { it.address }
            .filterNot { it.isLinkLocalAddress || it.isLoopbackAddress || it.isAnyLocalAddress }
            .mapNotNull { it.hostAddress?.substringBefore('%') }
            .sorted()
    }.getOrDefault(emptyList())

    // ---- Adding ----

    /** What the Download file dialog chose. Null fields fall back to Settings. */
    data class Options(
        val fileName: String = "",
        val parts: Int? = null,
        val referer: String? = null,
        val folder: String? = null,
        val useDefaultFolder: Boolean = true,
        val wifiOnly: Boolean = false,
        val retry: Boolean = true,
        val useProxy: Boolean = false,
        val hidden: Boolean = false,
        /** False = add to the list paused ("Add"); true = start now ("Start"). */
        val start: Boolean = true,
    )

    fun addLink(url: String, options: Options = Options()): DownloadItem {
        val clean = url.trim()
        // A magnet link for a torrent that's already listed updates that entry instead of adding a second one.
        torrentFor(clean)?.let { return updateTorrentLink(it, clean, options.start) }
        val s = store.settings.value
        val folder = if (options.useDefaultFolder) s.defaultFolder else options.folder
        val status = if (options.start) Status.QUEUED else Status.PAUSED
        val item = if (Links.isMagnet(clean)) {
            store.add { id ->
                DownloadItem(
                    id = id, kind = Kind.TORRENT, url = clean, fileName = Links.magnetName(clean) ?: "Torrent", status = status,
                    folder = folder, wifiOnly = options.wifiOnly,
                )
            }
        } else {
            val p = (options.parts ?: s.parts).coerceIn(1, Segments.MAX_PARTS)
            store.add { id ->
                DownloadItem(
                    id = id, url = clean, fileName = options.fileName.takeIf { it.isNotBlank() }?.let { Links.sanitize(it) } ?: "",
                    wantedParts = p, referer = options.referer?.takeIf { it.isNotBlank() }, status = status,
                    folder = folder, wifiOnly = options.wifiOnly, retry = options.retry, useProxy = options.useProxy, hidden = options.hidden,
                )
            }
        }
        folder?.let { rememberFolder(it) }
        schedule()
        return item
    }

    /** The torrent in the list that a magnet link is for, if there is one. */
    fun torrentFor(url: String): DownloadItem? = torrents.findInList(Links.magnetHashes(url.trim()))

    /**
     * Puts a new magnet link on a torrent that's already in the list: its trackers are added to
     * the old ones, and a paused or stopped download carries on when [start] is true. A finished
     * one stays finished.
     */
    private fun updateTorrentLink(existing: DownloadItem, magnet: String, start: Boolean): DownloadItem {
        if (existing.status == Status.DONE) return existing
        val item = store.update(existing.id) {
            it.copy(
                url = Links.mergeMagnets(magnet, it.url),
                fileName = if (it.files.isEmpty() && it.torrentFile == null) Links.magnetName(magnet) ?: it.fileName else it.fileName,
                status = if (start && (it.status == Status.PAUSED || it.status == Status.FAILED)) Status.QUEUED else it.status,
                error = if (start) null else it.error,
            )
        } ?: return existing
        scope.launch(Dispatchers.IO) { torrents.update(item) }
        schedule()
        return item
    }

    /** Downloads a finished (or stopped) torrent again, with the folder and Wi-Fi choice from the dialog. */
    fun redownloadTorrent(id: Long, url: String, options: Options) {
        val s = store.settings.value
        val folder = if (options.useDefaultFolder) s.defaultFolder else options.folder
        store.update(id) { it.copy(url = url.trim(), folder = folder, wifiOnly = options.wifiOnly) }
        folder?.let { rememberFolder(it) }
        restart(id)
        if (!options.start) pause(id)
    }

    /** Keeps the last 5 picked folders for the dialog's history button. */
    fun rememberFolder(folder: String) {
        store.editSettings { it.copy(recentFolders = (listOf(folder) + it.recentFolders.filter { f -> f != folder }).take(5)) }
    }

    /** A quick look at a link for the Download file dialog: size, name, and whether it can resume. */
    suspend fun probe(url: String, referer: String?, useProxy: Boolean): LinkInfo =
        HttpDownloader.probeLink(clientFor(useProxy), url, referer)

    /** The proxy from Settings, when a download asks for it. */
    fun clientFor(useProxy: Boolean): OkHttpClient {
        val s = store.settings.value
        if (!useProxy || s.proxyHost.isBlank()) return client
        val type = if (s.proxyType == "SOCKS") java.net.Proxy.Type.SOCKS else java.net.Proxy.Type.HTTP
        return client.newBuilder().proxy(java.net.Proxy(type, java.net.InetSocketAddress.createUnresolved(s.proxyHost.trim(), s.proxyPort))).build()
    }

    /** What came of opening a .torrent file: a new entry, or one that was already listed. */
    data class TorrentAdded(val item: DownloadItem, val alreadyListed: Boolean)

    /** Adds a .torrent file the user picked or shared. */
    suspend fun addTorrentFile(uri: Uri): TorrentAdded {
        val bytes = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Couldn't read that file")
        }
        if (bytes.size > 20 * 1024 * 1024) throw IOException("That file is too big to be a .torrent file")
        val (name, hash, hashes, size) = torrents.readTorrentFile(bytes)
        torrents.findInList(hashes)?.let { return TorrentAdded(attachTorrentFile(it, bytes, size), alreadyListed = true) }
        val item = store.add { id ->
            val copy = File(torrents.torrentFiles, "$id.torrent").apply { writeBytes(bytes) }
            DownloadItem(id = id, kind = Kind.TORRENT, url = name, fileName = name, size = size, infoHash = hash, altHashes = hashes, torrentFile = copy.absolutePath)
        }
        schedule()
        return TorrentAdded(item, alreadyListed = false)
    }

    /**
     * A .torrent file for a torrent that's already listed (added as a magnet link, say): the
     * entry keeps the file, which brings its trackers and file list, and carries on.
     */
    private fun attachTorrentFile(existing: DownloadItem, bytes: ByteArray, size: Long): DownloadItem {
        if (existing.status == Status.DONE) return existing
        // The same file again: there's nothing new in it, so just carry on if it had stopped.
        if (existing.torrentFile?.let { File(it).isFile } == true) {
            resume(existing.id)
            return existing
        }
        val copy = File(torrents.torrentFiles, "${existing.id}.torrent").apply { writeBytes(bytes) }
        val wasActive = existing.active
        // Restart it from the file. What's already downloaded is kept and checked, not fetched again.
        if (wasActive) pause(existing.id)
        scope.launch(Dispatchers.IO) {
            torrents.detach(existing.id)
            store.update(existing.id) {
                it.copy(torrentFile = copy.absolutePath, size = if (it.size > 0) it.size else size, status = Status.QUEUED, error = null)
            }
            schedule()
        }
        return existing
    }

    // ---- Controls ----

    fun pause(id: Long) {
        store.update(id) { if (it.active) it.copy(status = Status.PAUSED) else it }
        jobs.remove(id)?.cancel()
        if (store.get(id)?.kind == Kind.TORRENT) torrents.pause(id)
        _live.update { it - id }
        schedule()
    }

    fun resume(id: Long) {
        store.update(id) { if (it.status == Status.PAUSED || it.status == Status.FAILED) it.copy(status = Status.QUEUED, error = null) else it }
        schedule()
    }

    /** Starts again from zero (keeps the link and name). */
    fun restart(id: Long) {
        jobs.remove(id)?.cancel()
        val item = store.get(id) ?: return
        if (item.kind == Kind.HTTP) {
            output.delete(item.target)
            store.update(id) { it.copy(status = Status.QUEUED, parts = emptyList(), downloaded = 0, target = null, size = -1, error = null, finishedAt = 0) }
        } else {
            torrents.remove(item, keepTorrentFile = true)
            store.update(id) { it.copy(status = Status.QUEUED, downloaded = 0, uploaded = 0, activeSeconds = 0, seedingSeconds = 0, error = null, finishedAt = 0, exported = false, files = emptyList(), infoHash = if (it.torrentFile != null) it.infoHash else null) }
        }
        schedule()
    }

    // ---- Torrent choices ----

    private fun editTorrent(id: Long, change: (DownloadItem) -> DownloadItem) {
        store.update(id) { if (it.kind == Kind.TORRENT) change(it) else it }
        store.flush()
        scope.launch(Dispatchers.IO) { torrents.applyChoices(id) }
    }

    /** Which files to fetch and how much each is wanted ([FilePriority]). At least one stays wanted. */
    fun setFilePriorities(id: Long, priorities: Map<Int, Int>) = editTorrent(id) { item ->
        val kept = priorities.filterValues { it != FilePriority.NORMAL }
        if (item.files.isNotEmpty() && item.files.all { kept[it.index] == FilePriority.SKIP }) return@editTorrent item
        // The size shown is what is chosen, also while the torrent is paused.
        val chosen = item.files.filter { kept[it.index] != FilePriority.SKIP }
        if (item.files.isEmpty()) item.copy(filePriorities = kept)
        else item.copy(filePriorities = kept, size = chosen.sumOf { it.size }, downloaded = chosen.sumOf { it.done })
    }

    fun setDownloadOrder(id: Long, sequential: Boolean, edgesFirst: Boolean) =
        editTorrent(id) { it.copy(sequential = sequential, edgesFirst = edgesFirst) }

    /** Bytes a second, 0 for no limit. */
    fun setSpeedLimits(id: Long, down: Int, up: Int) =
        editTorrent(id) { it.copy(downLimit = down.coerceAtLeast(0), upLimit = up.coerceAtLeast(0)) }

    fun pauseAll() = store.items.value.filter { it.active }.forEach { pause(it.id) }

    fun resumeAll() {
        store.items.value.filter { it.status == Status.PAUSED }.forEach { item -> store.update(item.id) { it.copy(status = Status.QUEUED, error = null) } }
        schedule()
    }

    /** Removes from the list; [deleteFile] also deletes the downloaded or half-downloaded file. */
    fun remove(id: Long, deleteFile: Boolean) {
        jobs.remove(id)?.cancel()
        val item = store.get(id) ?: return
        store.remove(id)
        _live.update { it - id }
        scope.launch(Dispatchers.IO) {
            if (item.kind == Kind.TORRENT) {
                torrents.remove(item)
                if (deleteFile && item.target != null) output.delete(item.target)
            } else if (deleteFile || item.status != Status.DONE) {
                // A half-done file is useless on its own, so it always goes.
                output.delete(item.target)
            }
        }
        schedule()
    }

    /** Renames a finished download's file. */
    suspend fun rename(id: Long, newName: String) {
        withContext(Dispatchers.IO) {
            val item = store.get(id) ?: return@withContext
            val target = item.target ?: throw IOException("This download has no single file to rename")
            val t = output.rename(target, item.shownPath, Links.sanitize(newName))
            store.update(id) { it.copy(target = t.target, fileName = t.name, shownPath = t.shownPath) }
        }
    }

    /** Copies (or moves) a finished download's file to a folder the user picked. */
    suspend fun copyTo(id: Long, folder: String, move: Boolean): Output.Target? = withContext(Dispatchers.IO) {
        val item = store.get(id) ?: return@withContext null
        val target = item.target ?: throw IOException("This download has no single file to copy")
        val t = output.copyTo(target, item.fileName, item.mimeType, folder)
        rememberFolder(folder)
        if (move) {
            output.delete(target)
            store.update(id) { it.copy(target = t.target, fileName = t.name, shownPath = t.shownPath, folder = folder) }
        }
        t
    }

    fun clearFinished() = store.items.value.filter { it.status == Status.DONE }.forEach { remove(it.id, deleteFile = false) }

    /** Android stopped the background work (6-hour limit): pause everything, with a note. */
    fun pauseForSystem(note: String) {
        store.items.value.filter { it.active }.forEach { item ->
            jobs.remove(item.id)?.cancel()
            store.update(item.id) { it.copy(status = Status.PAUSED, error = note) }
        }
        _live.value = emptyMap()
    }

    // ---- Queue ----

    @Synchronized
    fun schedule() {
        val limit = store.settings.value.maxActive.coerceIn(1, 10)
        jobs.entries.removeIf { !it.value.isActive }
        val waiting = store.items.value.filter { it.status == Status.QUEUED && !jobs.containsKey(it.id) }.sortedBy { it.createdAt }
        var free = limit - jobs.size
        for (item in waiting) {
            if (free <= 0) break
            start(item.id)
            free--
        }
        if (jobs.isNotEmpty()) startService()
    }

    private fun start(id: Long) {
        store.update(id) { it.copy(status = Status.RUNNING, error = null) }
        val job = scope.launch(Dispatchers.IO) {
            val item = store.get(id) ?: return@launch
            try {
                if (item.kind == Kind.HTTP) {
                    HttpDownloader(clientFor(item.useProxy), hostFor(id)).run()
                } else {
                    torrents.run(id, { awaitNetwork(id) }) { l -> _live.update { it + (id to l) } }
                }
                notifyDone(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val message = when (e) {
                    is DownloadFailed -> e.message
                    is IOException -> "Stopped: " + (e.message ?: "network error")
                    else -> "Something went wrong: " + (e.message ?: e.javaClass.simpleName)
                }
                store.update(id) { if (it.status == Status.RUNNING) it.copy(status = Status.FAILED, error = message) else it }
                notifyFailed(id, message ?: "")
            } finally {
                // Only tidy up if this job is still the current one (a quick pause and resume starts a new job).
                val me = coroutineContext[Job]
                if (me != null && jobs.remove(id, me)) _live.update { it - id }
                if (item.kind == Kind.TORRENT) torrents.stopIfIdle()
                scope.launch { delay(50); schedule() }
            }
        }
        jobs[id] = job
    }

    private fun hostFor(id: Long) = object : HttpHost {
        override fun item() = store.get(id)
        override fun save(change: (DownloadItem) -> DownloadItem) = store.update(id, change)
        override fun createTarget(name: String, mime: String?): Output.Target {
            val item = store.get(id)
            val folder = item?.folder
            if (folder != null && !output.canWrite(folder)) {
                throw DownloadFailed("${Brand.NAME} can't save to ${Output.folderLabel(folder)} any more. Pick the folder again, or use the default.")
            }
            val sub = if (folder == null && store.settings.value.sortByType) Links.category(name, mime) else null
            return output.create(name, mime, folder, sub, item?.hidden == true)
        }
        override fun targetExists(target: String) = output.exists(target)
        override fun openSink(target: String): SinkHandle {
            val ch = output.open(target)
            return object : SinkHandle {
                override fun write(buffer: ByteBuffer, position: Long) = ch.channel.write(buffer, position)
                override fun close() = ch.close()
            }
        }
        override fun truncate(target: String) = output.truncate(target)
        override fun publish(target: String, size: Long) = output.publish(target, size)
        override fun live(live: Live) {
            val parts = store.get(id)?.parts.orEmpty()
            _live.update { it + (id to live.copy(partLength = parts.map { p -> p.length })) }
        }
        override suspend fun awaitNetwork() = this@DownloadEngine.awaitNetwork(id)
    }

    // ---- Network ----

    private fun wifiOnly(id: Long) = store.settings.value.wifiOnly || store.get(id)?.wifiOnly == true

    fun networkOk(wifiOnly: Boolean): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return !wifiOnly || !cm.isActiveNetworkMetered
    }

    private suspend fun awaitNetwork(id: Long) {
        var waited = false
        while (!networkOk(wifiOnly(id))) {
            waited = true
            val note = if (wifiOnly(id)) "Waiting for Wi-Fi" else "Waiting for the internet"
            _live.update { it + (id to (it[id] ?: Live()).copy(speed = 0, note = note)) }
            delay(3000)
        }
        if (waited) _live.update { m -> m[id]?.let { m + (id to it.copy(note = null)) } ?: m }
    }

    // ---- Service and notifications ----

    fun hasWork() = jobs.values.any { it.isActive }

    private fun startService() {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)) }
    }

    private fun canNotify() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notifyDone(id: Long) {
        val item = store.get(id) ?: return
        if (item.status != Status.DONE || !canNotify()) return
        val open = item.target?.let { output.openIntent(it, item.mimeType) } ?: Intent(context, MainActivity::class.java)
        val pi = PendingIntent.getActivity(context, id.toInt(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, DownloadService.CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("Download finished")
            .setContentText(item.fileName)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(1000 + id.toInt(), n)
    }

    private fun notifyFailed(id: Long, message: String) {
        val item = store.get(id) ?: return
        if (!canNotify()) return
        val pi = PendingIntent.getActivity(context, id.toInt(), Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, DownloadService.CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("Download stopped: " + item.fileName.ifBlank { item.url })
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(1000 + id.toInt(), n)
    }
}
