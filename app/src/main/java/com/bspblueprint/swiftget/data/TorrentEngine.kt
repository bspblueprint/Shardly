package com.bspblueprint.swiftget.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.libtorrent4j.FileStorage
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.io.IOException

/**
 * Torrents, through libtorrent (the engine inside qBittorrent and Deluge). Files download into
 * the app's own folder first, because torrents write pieces all over every file at once; when a
 * torrent is complete its files are copied to Download/SwiftGet, where other apps see them.
 * Sharing back to others (seeding) stops when the torrent is done, unless Settings says
 * otherwise.
 */
class TorrentEngine(context: Context, private val store: Store, private val output: Output) {
    private val root = File(context.getExternalFilesDir(null) ?: context.filesDir, "torrents").apply { mkdirs() }
    val torrentFiles = File(context.filesDir, "torrent-files").apply { mkdirs() }
    private var session: SessionManager? = null
    private val lock = Any()

    private fun session(): SessionManager = synchronized(lock) {
        session ?: SessionManager(false).also { s ->
            val pack = SettingsPack()
                .activeDownloads(8)
                .activeSeeds(8)
                .connectionsLimit(200)
            pack.setEnableDht(true)
            pack.setEnableLsd(true)
            s.start(SessionParams(pack))
            session = s
        }
    }

    fun saveDir(id: Long) = File(root, id.toString())

    /** Checks a .torrent file and keeps a copy. Returns (name, info hash, total size). */
    suspend fun readTorrentFile(bytes: ByteArray): Triple<String, String, Long> = withContext(Dispatchers.IO) {
        val ti = runCatching { TorrentInfo(bytes) }.getOrElse { throw DownloadFailed("That isn't a valid .torrent file") }
        Triple(ti.name(), ti.infoHash().toHex(), ti.totalSize())
    }

    private fun find(hash: String): TorrentHandle? =
        session?.find(Sha1Hash.parseHex(hash))?.takeIf { it.isValid }

    /** Runs one torrent until it is complete. A pause cancels the coroutine. */
    suspend fun run(id: Long, awaitNetwork: suspend () -> Unit, live: (Live) -> Unit) = withContext(Dispatchers.IO) {
        awaitNetwork()
        var item = store.get(id) ?: return@withContext
        val s = session()
        val dir = saveDir(id).apply { mkdirs() }
        var hash = item.infoHash
        var handle = hash?.let { find(it) }
        if (handle == null) {
            if (item.torrentFile != null) {
                val ti = TorrentInfo(File(item.torrentFile!!))
                hash = ti.infoHash().toHex()
                s.download(ti, dir)
            } else {
                hash = org.libtorrent4j.AddTorrentParams.parseMagnetUri(item.url).infoHashes.best.toHex()
                s.download(item.url, dir, torrent_flags_t())
            }
            item = store.update(id) { it.copy(infoHash = hash) } ?: return@withContext
        }
        var missing = 0
        var resumed = false
        try {
            while (true) {
                handle = find(hash!!)
                if (handle == null) {
                    if (++missing > 120) throw DownloadFailed("The torrent engine couldn't add this torrent")
                    delay(500)
                    continue
                }
                if (!resumed) { handle.resume(); resumed = true }
                val st: TorrentStatus = handle.status()
                if (st.errorCode().isError) throw DownloadFailed("Torrent error: " + st.errorCode().message)
                val meta = st.hasMetadata()
                val files = if (meta) filesOf(handle) else emptyList()
                store.update(id) {
                    it.copy(
                        fileName = if (meta && st.name().isNotBlank()) st.name() else it.fileName,
                        size = if (meta) st.totalWanted() else -1,
                        downloaded = st.totalWantedDone(),
                        peers = st.numPeers(),
                        seeds = st.numSeeds(),
                        uploaded = st.allTimeUpload(),
                        files = files,
                    )
                }
                val note = when (st.state()) {
                    TorrentStatus.State.DOWNLOADING_METADATA -> "Finding peers and reading the torrent's file list…"
                    TorrentStatus.State.CHECKING_FILES, TorrentStatus.State.CHECKING_RESUME_DATA -> "Checking pieces already saved…"
                    else -> null
                }
                live(Live(speed = st.downloadPayloadRate().toLong(), note = note))
                if (meta && (st.isFinished || st.isSeeding) && st.totalWanted() > 0 && st.totalWantedDone() >= st.totalWanted()) break
                delay(1000)
            }
            finish(id, handle!!)
        } catch (e: kotlinx.coroutines.CancellationException) {
            find(hash!!)?.pause()
            throw e
        }
    }

    private fun filesOf(h: TorrentHandle): List<TorrentFile> {
        val fs: FileStorage = h.torrentFile()?.files() ?: return emptyList()
        val progress = runCatching { h.fileProgress() }.getOrNull()
        return (0 until fs.numFiles()).mapNotNull { i ->
            if (isPad(fs, i)) null
            else TorrentFile(fs.filePath(i), fs.fileSize(i), progress?.getOrNull(i) ?: 0L)
        }
    }

    private fun isPad(fs: FileStorage, i: Int) =
        runCatching { fs.fileFlags(i).and_(FileStorage.FLAG_PAD_FILE).non_zero() }.getOrDefault(false)

    /** Copies the files to Download/SwiftGet, then stops sharing unless seeding is on. */
    private fun finish(id: Long, h: TorrentHandle) {
        val dir = saveDir(id)
        val fs = h.torrentFile()?.files()
        var first: Output.Target? = null
        var count = 0
        val item = store.get(id)
        val folder = item?.folder
        val base = if (folder == null && store.settings.value.sortByType) "Torrents" else null
        if (fs != null) {
            for (i in 0 until fs.numFiles()) {
                if (isPad(fs, i)) continue
                val rel = fs.filePath(i)
                val src = File(dir, rel)
                if (!src.exists()) continue
                val sub = listOfNotNull(base, rel.substringBeforeLast('/', "").ifBlank { null }).joinToString("/").ifBlank { null }
                val t = try { output.export(src, sub, folder) } catch (e: Exception) { throw IOException("Couldn't copy ${src.name} to ${Output.folderLabel(folder)}: ${e.message}") }
                if (first == null) first = t
                count++
            }
        }
        val name = h.status().name()
        val seed = store.settings.value.seedAfterDone
        store.update(id) {
            it.copy(
                status = Status.DONE,
                target = if (count == 1) first?.target else null,
                shownPath = when {
                    folder == null && android.os.Build.VERSION.SDK_INT < 29 -> dir.absolutePath
                    count == 1 -> first?.shownPath
                    else -> Output.folderLabel(folder) + "/" + listOfNotNull(base, name).joinToString("/")
                },
                downloaded = it.size.coerceAtLeast(0),
                finishedAt = System.currentTimeMillis(),
                exported = folder != null || android.os.Build.VERSION.SDK_INT >= 29,
                error = null,
            )
        }
        if (!seed && (folder != null || android.os.Build.VERSION.SDK_INT >= 29)) {
            session?.remove(h)
            dir.deleteRecursively()
        } else if (!seed) {
            h.pause()
        }
        stopIfIdle()
    }

    fun pause(id: Long) {
        store.get(id)?.infoHash?.let { find(it)?.pause() }
    }

    fun remove(item: DownloadItem) {
        item.infoHash?.let { hash -> find(hash)?.let { h -> session?.remove(h, SessionHandle.DELETE_FILES) } }
        saveDir(item.id).deleteRecursively()
        item.torrentFile?.let { File(it).delete() }
        stopIfIdle()
    }

    /** Stops the engine when nothing is downloading or sharing, to save battery. */
    fun stopIfIdle() {
        val anyActive = store.items.value.any { it.kind == Kind.TORRENT && it.active }
        val seeding = store.settings.value.seedAfterDone && store.items.value.any { it.kind == Kind.TORRENT && it.status == Status.DONE }
        if (!anyActive && !seeding) synchronized(lock) {
            session?.let { s -> runCatching { s.stop() } }
            session = null
        }
    }
}
