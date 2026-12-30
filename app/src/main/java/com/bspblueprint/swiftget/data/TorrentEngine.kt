package com.bspblueprint.swiftget.data

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.FileStorage
import org.libtorrent4j.InfoHash
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.swig.error_code
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.load_torrent_limits
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.io.IOException

/** What a .torrent file says it holds. */
data class TorrentFileInfo(val name: String, val hash: String, val hashes: List<String>, val size: Long)

/**
 * Torrents, through libtorrent (the engine inside qBittorrent and Deluge). Files download into
 * the app's own folder first, because torrents write pieces all over every file at once; when a
 * torrent is complete its files are copied to Download/Shardly, where other apps see them.
 * Sharing back to others (seeding) stops when the torrent is done, unless Settings says
 * otherwise. Settings can also keep torrents to a VPN and to encrypted connections
 * ([Protection]).
 *
 * Every call into the engine holds [lock], so a torrent is never removed (or the engine stopped)
 * while another thread is still reading it. Reading a removed torrent closes the whole app.
 */
class TorrentEngine(
    context: Context,
    private val store: Store,
    private val output: Output,
    /** The addresses of the VPN the phone is using, empty when there's none. */
    private val vpn: () -> List<String> = { emptyList() },
    /** Extra engine settings; tests use it to keep the engine on this computer only. */
    private val tune: (SettingsPack) -> Unit = {},
) {
    private val sharedRoot = File(context.getExternalFilesDir(null) ?: context.filesDir, "torrents")
    private val privateRoot = File(context.filesDir, "torrents")
    val torrentFiles = File(context.filesDir, "torrent-files").apply { mkdirs() }
    private var session: SessionManager? = null
    private val lock = Any()
    /** What the running engine was last told about the network. */
    private var applied: Protection? = null

    /** The upload and time totals a torrent had when the engine took it on; the engine counts from zero. */
    private class Carried(val uploaded: Long, val active: Long, val seeding: Long)
    private val carried = HashMap<Long, Carried>()

    /** Which torrent each running entry is using, so two entries never work on the same one. */
    private class Claim(var hashes: Set<String>)
    private val claims = HashMap<Long, Claim>()

    /** Lists from before magnet links updated their entry can hold one torrent twice. Call with [lock] held. */
    private fun claim(id: Long, mine: Claim) {
        claims.entries.firstOrNull { it.key != id && it.value.hashes.any { h -> h in mine.hashes } }?.let {
            val name = store.get(it.key)?.fileName ?: "another entry"
            throw DownloadFailed("This torrent is already downloading as “$name”. You can remove this extra entry.")
        }
        claims[id] = mine
    }

    /** What Settings and the network call for right now. */
    private fun protection(): Protection {
        val s = store.settings.value
        return Protection(s.vpnOnlyTorrents, s.encryptedTorrents, if (s.vpnOnlyTorrents) vpn() else emptyList())
    }

    private fun packFor(protection: Protection) = SettingsPack()
        .activeDownloads(8)
        .activeSeeds(8)
        .connectionsLimit(200)
        .also { pack ->
            pack.setEnableDht(true)
            protection.apply(pack)
            tune(pack)
        }

    private fun session(): SessionManager = synchronized(lock) {
        session ?: SessionManager(false).also { s ->
            val protection = protection()
            // Plain reads and writes for the files. The engine's newer disk code, which this build
            // of it uses by default, had several crash bugs that were only fixed after it was built.
            val params = SessionParams(packFor(protection))
            params.setPosixDiskIO()
            s.start(params)
            if (protection.blocked) s.pause()
            applied = protection
            session = s
        }
    }

    /**
     * Call when the network or the protection settings change. Reconnects everything under the
     * new rules, or holds every torrent (downloading or sharing) until a VPN is back.
     */
    fun refreshProtection() = synchronized(lock) {
        val s = session ?: return@synchronized
        val protection = protection()
        if (protection == applied) return@synchronized
        // The new rules first, so nothing sent while pausing can go out the old way.
        s.applySettings(packFor(protection))
        // Drops the connections made under the old rules.
        s.pause()
        if (!protection.blocked) s.resume()
        applied = protection
    }

    /** Whether the engine is working on (or sharing) a torrent with one of these hashes. */
    fun isInEngine(hashes: Collection<String>): Boolean = synchronized(lock) { find(hashes) != null }

    /** Stops sharing every finished torrent; downloads carry on. */
    fun stopSharing() {
        synchronized(lock) {
            store.items.value.filter { it.kind == Kind.TORRENT && it.status == Status.DONE }.forEach { item ->
                val hashes = hashesOf(item)
                val inUse = claims.values.any { c -> c.hashes.any { it in hashes } }
                if (!inUse) find(hashes)?.let { session?.remove(it) }
            }
        }
        stopIfIdle()
    }

    /**
     * Where a torrent's files are written while it downloads. A torrent writes all over its files,
     * and on newer Android doing that in the app's folder on shared storage can crash the system's
     * file service, which closes the app a few seconds in. So they go in the app's private storage.
     * Android 9 and older keep finished files here, and Android 10 and 11 carry on with what an
     * older version of the app had already started.
     */
    fun saveDir(id: Long): File {
        val shared = File(sharedRoot, id.toString())
        val useShared = Build.VERSION.SDK_INT < 29 || (Build.VERSION.SDK_INT <= 30 && shared.isDirectory)
        return if (useShared) shared else File(privateRoot, id.toString())
    }

    /** Half-downloaded pieces left in shared storage by an older version of the app. */
    private fun leftover(id: Long) = File(sharedRoot, id.toString()).takeIf { it != saveDir(id) }

    /** Checks a .torrent file and reads its name, hashes and size. */
    suspend fun readTorrentFile(bytes: ByteArray): TorrentFileInfo = withContext(Dispatchers.IO) {
        val ti = runCatching { TorrentInfo(bytes) }.getOrElse { throw DownloadFailed("That isn't a valid .torrent file") }
        TorrentFileInfo(ti.name(), ti.infoHash().toHex(), hex(ti.infoHashes()), ti.totalSize())
    }

    private fun hex(h: InfoHash): List<String> =
        listOfNotNull(h.best.toHex(), if (h.hasV1()) h.v1.toHex() else null).distinct()

    /** Every hash [item] is known by: from the engine, its magnet link and its .torrent file. */
    fun hashesOf(item: DownloadItem): Set<String> {
        val out = LinkedHashSet<String>()
        item.infoHash?.let { out += it.lowercase() }
        out += item.altHashes
        out += Links.magnetHashes(item.url)
        if (item.torrentFile != null && item.altHashes.isEmpty()) {
            runCatching { out += hex(TorrentInfo(File(item.torrentFile)).infoHashes()) }
        }
        return out
    }

    /** The torrent already in the list that is the same one as [hashes], if any. */
    fun findInList(hashes: Collection<String>): DownloadItem? {
        if (hashes.isEmpty()) return null
        return store.items.value.firstOrNull { it.kind == Kind.TORRENT && hashesOf(it).any { h -> h in hashes } }
    }

    private fun find(hashes: Collection<String>): TorrentHandle? {
        val s = session ?: return null
        return hashes.asSequence().mapNotNull { s.find(Sha1Hash.parseHex(it)) }.firstOrNull { it.isValid }
    }

    private fun savePath(h: TorrentHandle): String =
        h.status(TorrentHandle.QUERY_SAVE_PATH).swig().save_path

    /**
     * Adds a .torrent file with everything in it. The engine's own "add by torrent info" drops
     * the file's tracker and web addresses, and without them it often finds nobody to
     * download from.
     */
    private fun addFromFile(s: SessionManager, file: File, dir: File) {
        val ec = error_code()
        val params = libtorrent.load_torrent_file(file.absolutePath, ec, load_torrent_limits())
        if (ec.value() != 0) throw DownloadFailed("The .torrent file can't be read: " + ec.message())
        params.setSave_path(dir.absolutePath)
        s.swig().async_add_torrent(params)
    }

    /** Gives a torrent that is already in the engine the trackers and web addresses of a magnet link. */
    private fun addSources(h: TorrentHandle, magnet: String) {
        val have = h.trackers().map { it.url() }.toSet()
        val new = Links.magnetTrackers(magnet).filter { it !in have }
        new.forEach { h.addTracker(AnnounceEntry(it)) }
        Links.magnetWebSeeds(magnet).forEach { h.addUrlSeed(it) }
        if (new.isNotEmpty()) h.forceReannounce()
    }

    /** A new link for a torrent in the list: if the engine has it, start using it at once. */
    fun update(item: DownloadItem) = synchronized(lock) {
        find(hashesOf(item))?.let { h -> addSources(h, item.url) }
        Unit
    }

    /** The engine's torrent for this entry, only if this entry's folder is the one it writes to. */
    private fun ownHandle(item: DownloadItem): TorrentHandle? =
        find(hashesOf(item))?.takeIf { savePath(it) == saveDir(item.id).absolutePath }

    /** Passes the entry's file choices, download order and speed limits to a torrent the engine has. */
    fun applyChoices(id: Long) = synchronized(lock) {
        val item = store.get(id) ?: return@synchronized
        ownHandle(item)?.let { apply(it, item) }
        Unit
    }

    /** The priority each file of [info] should have, pad files included. */
    private fun wantedPriorities(info: TorrentInfo, item: DownloadItem): Array<Priority> =
        Array(info.files().numFiles()) { Priority.fromSwig(item.priorityOf(it)) }

    private fun samePriorities(h: TorrentHandle, item: DownloadItem): Boolean {
        val info = h.torrentFile() ?: return false
        val now = h.filePriorities()
        val fs = info.files()
        return (0 until fs.numFiles()).all { isPad(fs, it) || (now.getOrNull(it)?.swig()?.toInt() ?: FilePriority.NORMAL) == item.priorityOf(it) }
    }

    /**
     * Makes the engine match what the entry asks for. Safe to call again and again: the engine
     * takes a moment over file priorities and resets piece priorities when it does, so the
     * running torrent repeats this every second.
     */
    private fun apply(h: TorrentHandle, item: DownloadItem) {
        if (h.downloadLimit.coerceAtLeast(0) != item.downLimit) h.downloadLimit = item.downLimit
        if (h.uploadLimit.coerceAtLeast(0) != item.upLimit) h.uploadLimit = item.upLimit
        val sequential = h.flags.and_(TorrentFlags.SEQUENTIAL_DOWNLOAD).non_zero()
        if (sequential != item.sequential) {
            if (item.sequential) h.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) else h.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        }
        val info = h.torrentFile() ?: return
        if (!samePriorities(h, item)) {
            h.prioritizeFiles(wantedPriorities(info, item))
            return // The piece priorities follow once the engine has taken these.
        }
        // The first and last piece of every wanted file, at top priority or back at their file's.
        val fs = info.files()
        val edges = HashMap<Int, Int>()
        for (i in 0 until fs.numFiles()) {
            val priority = item.priorityOf(i)
            if (priority == FilePriority.SKIP || isPad(fs, i) || fs.fileSize(i) == 0L) continue
            for (piece in listOf(fs.pieceIndexAtFile(i), fs.lastPieceIndexAtFile(i))) {
                edges[piece] = maxOf(edges[piece] ?: 0, priority)
            }
        }
        val pieces = h.piecePriorities()
        var changed = false
        for ((piece, own) in edges) {
            if (piece !in pieces.indices) continue
            val target = if (item.edgesFirst) FilePriority.HIGH else own
            // Pieces already here report their priority too, so this settles after one pass.
            if (pieces[piece].swig().toInt() != target) {
                pieces[piece] = Priority.fromSwig(target)
                changed = true
            }
        }
        if (changed) h.prioritizePieces(pieces)
    }

    /**
     * Drops every connection to other peers and looks for them afresh. What has been downloaded
     * stays. False when there is nothing running to reconnect.
     */
    fun reconnect(id: Long): Boolean = synchronized(lock) {
        val item = store.get(id) ?: return@synchronized false
        val h = ownHandle(item) ?: return@synchronized false
        if (applied?.blocked == true || h.isPausedNow()) return@synchronized false
        h.pause()
        // Forgets the peers it knew, so none is left waiting out a retry delay.
        h.swig().clear_peers()
        h.resume()
        h.forceReannounce(0, -1, TorrentHandle.IGNORE_MIN_INTERVAL)
        h.forceDHTAnnounce()
        h.forceLSDAnnounce()
        true
    }

    private fun TorrentHandle.isPausedNow() = flags.and_(TorrentFlags.PAUSED).non_zero()

    /** What the engine knows about this entry's torrent right now; null when it isn't in the engine. */
    fun stats(id: Long): TorrentStats? = synchronized(lock) {
        val item = store.get(id) ?: return@synchronized null
        ownHandle(item)?.let { read(it, id, 0).stats }
    }

    /** Runs one torrent until it is complete. A pause cancels the coroutine. */
    suspend fun run(id: Long, awaitNetwork: suspend () -> Unit, live: (Live) -> Unit) = withContext(Dispatchers.IO) {
        awaitNetwork()
        // Don't even start the engine while there's no VPN to use.
        while (protection().blocked) {
            live(Live(note = WAITING_FOR_VPN))
            delay(1000)
        }
        var item = store.get(id) ?: return@withContext
        val claim = Claim(hashesOf(item))
        synchronized(lock) { claim(id, claim) }
        try {
            download(item, claim, live)
        } finally {
            synchronized(lock) { if (claims[id] === claim) claims.remove(id) }
        }
    }

    private suspend fun download(start: DownloadItem, claim: Claim, live: (Live) -> Unit) {
        val id = start.id
        var item = start
        leftover(id)?.deleteRecursively()
        val dir = saveDir(id).apply { mkdirs() }
        var hashes: Set<String> = claim.hashes
        synchronized(lock) {
            val s = session()
            var existing = find(hashes)
            // Left over from another entry for this torrent: its files are in that entry's folder.
            if (existing != null && savePath(existing) != dir.absolutePath) {
                s.remove(existing)
                existing = null
            }
            if (existing == null) {
                carried[id] = Carried(item.uploaded, item.activeSeconds, item.seedingSeconds)
                val file = item.torrentFile?.let { File(it) }?.takeIf { it.isFile }
                if (file != null) {
                    addFromFile(s, file, dir)
                } else if (Links.isMagnet(item.url)) {
                    s.download(item.url, dir, torrent_flags_t())
                    hashes = hashes + org.libtorrent4j.AddTorrentParams.parseMagnetUri(item.url).infoHashes.best.toHex()
                } else {
                    throw DownloadFailed("The saved .torrent file is missing. Open the .torrent file again.")
                }
            }
        }
        item = store.update(id) { it.copy(infoHash = it.infoHash ?: hashes.firstOrNull()) } ?: return

        var missing = 0
        var started = false
        var ticks = 0
        try {
            while (true) {
                // Also done when Android reports a change; this covers a report that's late or missed.
                refreshProtection()
                val tick = synchronized(lock) {
                    val handle = find(hashes) ?: return@synchronized null
                    if (!started) {
                        // Left to manage its own queue, the engine restarts torrents this app has
                        // paused. The app has its own queue.
                        handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
                        handle.resume()
                        // A .torrent item that was later given a magnet link: use that link's trackers too.
                        store.get(id)?.let { addSources(handle, it.url) }
                        started = true
                    }
                    store.get(id)?.let { apply(handle, it) }
                    read(handle, id, ticks)
                }
                if (tick == null) {
                    if (++missing > 120) throw DownloadFailed("The torrent engine couldn't add this torrent")
                    delay(500)
                    continue
                }
                missing = 0
                ticks++
                tick.error?.let { throw DownloadFailed("Torrent error: $it") }
                if (tick.hashes.isNotEmpty() && !hashes.containsAll(tick.hashes)) {
                    hashes = hashes + tick.hashes
                    claim.hashes = hashes
                    synchronized(lock) { claim(id, claim) }
                }
                store.update(id) {
                    it.copy(
                        fileName = tick.name ?: it.fileName,
                        size = if (tick.hasMetadata) tick.wanted else it.size,
                        downloaded = tick.done,
                        peers = tick.stats.peers,
                        seeds = tick.stats.seeds,
                        uploaded = tick.stats.uploadedTotal,
                        activeSeconds = tick.stats.activeSeconds,
                        seedingSeconds = tick.stats.seedingSeconds,
                        files = tick.files,
                        altHashes = (it.altHashes + tick.hashes).distinct(),
                    )
                }
                val blocked = synchronized(lock) { applied?.blocked == true }
                if (blocked) ticks = 0
                live(Live(speed = if (blocked) 0 else tick.speed, note = if (blocked) WAITING_FOR_VPN else tick.note, torrent = tick.stats))
                if (tick.complete) break
                delay(1000)
            }
            finish(id, hashes)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Pause only if nothing has started this torrent again meanwhile.
            synchronized(lock) { if (store.get(id)?.status != Status.RUNNING) find(hashes)?.pause() }
            throw e
        }
    }

    private class Tick(
        val name: String?, val hasMetadata: Boolean, val wanted: Long, val done: Long, val speed: Long,
        val note: String?, val error: String?, val complete: Boolean, val files: List<TorrentFile>,
        val hashes: List<String>, val stats: TorrentStats,
    )

    /** One reading of a torrent. Call with [lock] held. */
    private fun read(handle: TorrentHandle, id: Long, tick: Int): Tick {
        val st: TorrentStatus = handle.status(
            TorrentHandle.QUERY_NAME.or_(TorrentHandle.QUERY_PIECES).or_(TorrentHandle.QUERY_DISTRIBUTED_COPIES),
        )
        val meta = st.hasMetadata()
        val state = st.state()
        val info = if (meta) handle.torrentFile() else null
        val files = if (meta) filesOf(handle) else emptyList()
        val pieces = info?.numPieces() ?: 0
        val bits = st.pieces()
        val map = if (pieces > 0 && bits.size() >= pieces) pieceMap(pieces) { bits.getBit(it) } else emptyList()
        val trackers = handle.trackers().take(30).map { t ->
            // One answer per network (IPv4 and IPv6, say); one of them still trying or working is enough.
            val ends = t.endpoints().map { it.infohashV1() }
            val problem = ends.firstOrNull { it.fails() > 0 && it.message().isNotBlank() }?.message()
            TrackerState(
                t.url(),
                when {
                    t.isVerified -> "Working"
                    ends.isEmpty() || ends.any { it.fails().toInt() == 0 } -> "Asking…"
                    problem != null -> "Not answering: $problem"
                    else -> "Not answering"
                },
            )
        }
        val peers = handle.peerInfo()
            .map { PeerLine(it.ip() ?: "", it.client() ?: "", it.downSpeed().toLong(), it.upSpeed().toLong(), it.progress()) }
            .sortedByDescending { it.down + it.up }
            .take(50)
        val before = carried[id]
        val private = info?.isPrivate == true
        val s = session
        val protection = applied
        fun discovery(on: () -> String) = when {
            private -> "Off (private torrent)"
            protection?.blocked == true -> "Waiting for a VPN"
            else -> on()
        }
        val stats = TorrentStats(
            upSpeed = st.uploadPayloadRate().toLong(),
            downSpeed = st.downloadPayloadRate().toLong(),
            dht = discovery {
                when {
                    s == null || !s.isDhtRunning -> "Off"
                    s.dhtNodes() > 0 -> "Working (${s.dhtNodes()} nodes)"
                    else -> "Looking for nodes…"
                }
            },
            lsd = discovery { if (protection?.vpnOnly == true) "Off while VPN only is on" else "On" },
            pex = discovery { "On" },
            wanted = st.totalWanted(),
            done = st.totalWantedDone(),
            paused = handle.isPausedNow(),
            seeding = st.state() == TorrentStatus.State.SEEDING || st.state() == TorrentStatus.State.FINISHED,
            checking = st.state() == TorrentStatus.State.CHECKING_FILES || st.state() == TorrentStatus.State.CHECKING_RESUME_DATA,
            hasMetadata = meta,
            peers = st.numPeers(),
            seeds = st.numSeeds(),
            swarmSeeds = st.numComplete(),
            swarmPeers = st.numIncomplete(),
            knownPeers = st.listPeers(),
            piecesDone = st.numPieces(),
            pieces = pieces,
            pieceSize = info?.pieceLength() ?: 0,
            pieceMap = map,
            copies = if (st.state() == TorrentStatus.State.DOWNLOADING) st.distributedCopies() else -1f,
            downloadedTotal = st.allTimeDownload(),
            uploadedTotal = (before?.uploaded ?: 0L) + st.allTimeUpload(),
            activeSeconds = (before?.active ?: 0L) + st.activeDuration() / 1000,
            seedingSeconds = (before?.seeding ?: 0L) + st.seedingDuration() / 1000,
            trackers = trackers,
            topPeers = peers,
        )
        val note = when (state) {
            TorrentStatus.State.DOWNLOADING_METADATA ->
                if (st.numPeers() == 0 && tick > 30) "No peers found yet. The link may have no one sharing it now, or this network blocks torrents."
                else "Finding peers and reading the torrent's file list…"
            TorrentStatus.State.CHECKING_FILES, TorrentStatus.State.CHECKING_RESUME_DATA -> "Checking pieces already saved…"
            TorrentStatus.State.DOWNLOADING ->
                if (st.numPeers() == 0 && tick > 30) "No peers found yet. No one may be sharing it now, or this network blocks torrents." else null
            else -> null
        }
        return Tick(
            name = if (meta) st.name().ifBlank { info?.name().orEmpty() }.ifBlank { null } else null,
            hasMetadata = meta,
            wanted = st.totalWanted(),
            done = st.totalWantedDone(),
            speed = st.downloadPayloadRate().toLong(),
            note = note,
            error = st.errorCode().let { if (it.isError) it.message else null },
            // Not before the engine has taken a change of files, or it could finish on the old choice.
            complete = meta && (st.isFinished || st.isSeeding) && st.totalWanted() > 0 && st.totalWantedDone() >= st.totalWanted() &&
                store.get(id)?.let { samePriorities(handle, it) } != false,
            files = files,
            hashes = if (meta) info?.let { hex(it.infoHashes()) }.orEmpty() else emptyList(),
            stats = stats,
        )
    }

    private fun filesOf(h: TorrentHandle): List<TorrentFile> {
        val fs: FileStorage = h.torrentFile()?.files() ?: return emptyList()
        val progress = runCatching { h.fileProgress() }.getOrNull()
        return (0 until fs.numFiles()).mapNotNull { i ->
            if (isPad(fs, i)) null
            else TorrentFile(fs.filePath(i), fs.fileSize(i), progress?.getOrNull(i) ?: 0L, i)
        }
    }

    private fun isPad(fs: FileStorage, i: Int) =
        runCatching { fs.fileFlags(i).and_(FileStorage.FLAG_PAD_FILE).non_zero() }.getOrDefault(false)

    /** Copies the files to Download/Shardly, then stops sharing unless seeding is on. */
    private fun finish(id: Long, hashes: Set<String>) {
        val dir = saveDir(id)
        val item = store.get(id) ?: return
        // Read what's needed first, so the copying below (which can take long) doesn't hold the lock.
        val (name, paths) = synchronized(lock) {
            val h = find(hashes) ?: return
            // Stop sharing now, not after the copying.
            if (!store.settings.value.seedAfterDone) h.pause()
            val fs = h.torrentFile()?.files()
            // Skipped files stay out, even if part of one was fetched before it was skipped.
            val paths = if (fs == null) emptyList() else (0 until fs.numFiles())
                .filterNot { isPad(fs, it) || item.priorityOf(it) == FilePriority.SKIP }
                .map { fs.filePath(it) }
            (h.torrentFile()?.name() ?: item.fileName) to paths
        }
        var first: Output.Target? = null
        var count = 0
        val folder = item.folder
        val base = if (folder == null && store.settings.value.sortByType) "Torrents" else null
        for (rel in paths) {
            val src = File(dir, rel)
            if (!src.exists()) continue
            val sub = listOfNotNull(base, rel.substringBeforeLast('/', "").ifBlank { null }).joinToString("/").ifBlank { null }
            val t = try { output.export(src, sub, folder) } catch (e: Exception) { throw IOException("Couldn't copy ${src.name} to ${Output.folderLabel(folder)}: ${e.message}") }
            if (first == null) first = t
            count++
        }
        val seed = store.settings.value.seedAfterDone
        store.update(id) {
            it.copy(
                status = Status.DONE,
                target = if (count == 1) first?.target else null,
                shownPath = when {
                    folder == null && Build.VERSION.SDK_INT < 29 -> dir.absolutePath
                    count == 1 -> first?.shownPath
                    else -> Output.folderLabel(folder) + "/" + listOfNotNull(base, name).joinToString("/")
                },
                downloaded = it.size.coerceAtLeast(0),
                finishedAt = System.currentTimeMillis(),
                exported = folder != null || Build.VERSION.SDK_INT >= 29,
                error = null,
            )
        }
        synchronized(lock) {
            val h = find(hashes)
            if (!seed && (folder != null || Build.VERSION.SDK_INT >= 29)) {
                h?.let { session?.remove(it) }
                dir.deleteRecursively()
            } else if (!seed) {
                h?.pause()
            }
        }
        stopIfIdle()
    }

    fun pause(id: Long) {
        val item = store.get(id) ?: return
        val hashes = hashesOf(item)
        synchronized(lock) { find(hashes)?.pause() }
    }

    /** Takes a torrent out of the engine but keeps what it has downloaded, so it can be added afresh. */
    fun detach(id: Long) {
        val item = store.get(id) ?: return
        val hashes = hashesOf(item)
        synchronized(lock) { find(hashes)?.let { session?.remove(it) } }
    }

    /**
     * Takes a torrent out of the engine and deletes its half-downloaded pieces. [keepTorrentFile]
     * is for starting it again. If another entry is the same torrent, the engine keeps it.
     */
    fun remove(item: DownloadItem, keepTorrentFile: Boolean = false) {
        val hashes = hashesOf(item)
        synchronized(lock) {
            val inUse = claims.any { it.key != item.id && it.value.hashes.any { h -> h in hashes } }
            if (!inUse) find(hashes)?.let { h ->
                if (savePath(h) == saveDir(item.id).absolutePath) session?.remove(h, SessionHandle.DELETE_FILES) else session?.remove(h)
            }
        }
        leftover(item.id)?.deleteRecursively()
        saveDir(item.id).deleteRecursively()
        if (!keepTorrentFile) item.torrentFile?.let { File(it).delete() }
        stopIfIdle()
    }

    /** Stops the engine when nothing is downloading or sharing, to save battery. */
    fun stopIfIdle() = synchronized(lock) {
        val anyActive = store.items.value.any { it.kind == Kind.TORRENT && it.active }
        val seeding = store.settings.value.seedAfterDone && store.items.value.any { it.kind == Kind.TORRENT && it.status == Status.DONE }
        if (!anyActive && !seeding) {
            session?.let { s -> runCatching { s.stop() } }
            session = null
        }
    }

    companion object {
        const val WAITING_FOR_VPN = "Waiting for a VPN"
        private const val MAP_CELLS = 120

        /** Squeezes [pieces] yes/no pieces into at most [MAP_CELLS] shares, in order. */
        fun pieceMap(pieces: Int, have: (Int) -> Boolean): List<Float> {
            val cells = minOf(pieces, MAP_CELLS)
            return List(cells) { c ->
                val from = (c.toLong() * pieces / cells).toInt()
                val to = ((c + 1L) * pieces / cells).toInt()
                (from until to).count(have).toFloat() / (to - from)
            }
        }
    }
}
