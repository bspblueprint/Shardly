package com.bspblueprint.swiftget.data

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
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
class DownloadEngine(private val context: Context, val scope: CoroutineScope) {
    val store = Store(context.filesDir, scope)
    val output = Output(context)
    val torrents = TorrentEngine(context, store, output)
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
        // Downloads that were running when the app closed go back in the queue.
        store.items.value.filter { it.status == Status.RUNNING }.forEach { item ->
            store.update(item.id) { it.copy(status = Status.QUEUED) }
        }
        schedule()
    }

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

    /** Adds a .torrent file the user picked or shared. */
    suspend fun addTorrentFile(uri: Uri): DownloadItem {
        val bytes = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("Couldn't read that file")
        }
        if (bytes.size > 20 * 1024 * 1024) throw IOException("That file is too big to be a .torrent file")
        val (name, hash, size) = torrents.readTorrentFile(bytes)
        store.items.value.firstOrNull { it.infoHash == hash }?.let { throw IOException("“$name” is already in your list") }
        val item = store.add { id ->
            val copy = File(torrents.torrentFiles, "$id.torrent").apply { writeBytes(bytes) }
            DownloadItem(id = id, kind = Kind.TORRENT, url = name, fileName = name, size = size, infoHash = hash, torrentFile = copy.absolutePath)
        }
        schedule()
        return item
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
            torrents.remove(item)
            store.update(id) { it.copy(status = Status.QUEUED, downloaded = 0, error = null, finishedAt = 0, exported = false, infoHash = if (it.torrentFile != null) it.infoHash else null) }
        }
        schedule()
    }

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
