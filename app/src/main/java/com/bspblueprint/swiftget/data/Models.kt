package com.bspblueprint.swiftget.data

import kotlinx.serialization.Serializable

enum class Kind { HTTP, TORRENT }

enum class Status {
    /** Waiting for a free slot (or for Wi-Fi, when Wi-Fi only is on). */
    QUEUED,
    RUNNING,
    PAUSED,
    DONE,
    FAILED,
}

/** One byte range of a split download. [end] is inclusive; [done] counts bytes already saved. */
@Serializable
data class Part(val start: Long, val end: Long, val done: Long = 0L) {
    val length: Long get() = end - start + 1
    val finished: Boolean get() = done >= length
}

/** One torrent file, for the Files tab. [index] is its place in the torrent, which choices are kept by. */
@Serializable
data class TorrentFile(val path: String, val size: Long, val done: Long = 0L, val index: Int = -1)

/** How much a torrent file is wanted: the engine's own priority numbers. */
object FilePriority {
    const val SKIP = 0
    const val LOW = 1
    const val NORMAL = 4
    const val HIGH = 7
}

@Serializable
data class DownloadItem(
    val id: Long,
    val kind: Kind = Kind.HTTP,
    /** The link (http/https) or magnet link. For a .torrent file, its name. */
    val url: String,
    val fileName: String,
    val status: Status = Status.QUEUED,
    /** Total size in bytes, or -1 while unknown. */
    val size: Long = -1L,
    val downloaded: Long = 0L,
    /** Parts this download was split into. One part when the server can't send byte ranges. */
    val parts: List<Part> = emptyList(),
    /** Connections the user asked for. */
    val wantedParts: Int = 8,
    /** False when the server ignored byte ranges, so a pause restarts from zero. */
    val resumable: Boolean = true,
    val mimeType: String? = null,
    /** Where the file is saved: a content:// address (Android 10+) or a file path. */
    val target: String? = null,
    /** Path shown to the user, for example "Download/Shardly/file.zip". */
    val shownPath: String? = null,
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val finishedAt: Long = 0L,
    val referer: String? = null,
    /** The server's ETag or Last-Modified, so a resume notices when the file changed. */
    val validator: String? = null,
    // Torrent only.
    val infoHash: String? = null,
    /** The other hashes the same torrent answers to (hybrid torrents have two), so a magnet link for it is recognised. */
    val altHashes: List<String> = emptyList(),
    /** Copy of the .torrent file in the app's storage, for torrents added from a file. */
    val torrentFile: String? = null,
    val peers: Int = 0,
    val seeds: Int = 0,
    val uploaded: Long = 0L,
    val files: List<TorrentFile> = emptyList(),
    /** True once a finished torrent's files were copied to the public Download folder. */
    val exported: Boolean = false,
    /** A folder the user picked (Android folder address); null = the default Download/Shardly. */
    val folder: String? = null,
    /** Wait for Wi-Fi for this download, even when Settings allows mobile data. */
    val wifiOnly: Boolean = false,
    /** Try again by itself after network errors (up to 8 times). */
    val retry: Boolean = true,
    /** Go through the proxy set in Settings. */
    val useProxy: Boolean = false,
    /** Save with a leading dot, so galleries and most file lists don't show it. */
    val hidden: Boolean = false,
    /** Torrent files that aren't at normal priority, by [TorrentFile.index]. See [FilePriority]. */
    val filePriorities: Map<Int, Int> = emptyMap(),
    /** Download a torrent's pieces in order, start to end. */
    val sequential: Boolean = false,
    /** Fetch the first and last piece of each file before the rest. */
    val edgesFirst: Boolean = false,
    /** Speed limits for this torrent in bytes a second; 0 = no limit. */
    val downLimit: Int = 0,
    val upLimit: Int = 0,
    /** Time this torrent has been running, and sharing after it finished. */
    val activeSeconds: Long = 0L,
    val seedingSeconds: Long = 0L,
) {
    fun priorityOf(file: Int): Int = filePriorities[file] ?: FilePriority.NORMAL

    val progress: Float get() = if (size > 0) (downloaded.toFloat() / size).coerceIn(0f, 1f) else 0f
    val active: Boolean get() = status == Status.QUEUED || status == Status.RUNNING
}

@Serializable
data class AppSettings(
    /** Connections per download (split parts). */
    val parts: Int = 8,
    /** Downloads that run at the same time; the rest wait in the queue. */
    val maxActive: Int = 3,
    val wifiOnly: Boolean = false,
    /** Keep sharing a finished torrent with others (seeding). Off saves data and battery. */
    val seedAfterDone: Boolean = false,
    /** Torrents wait unless the phone is using a VPN. */
    val vpnOnlyTorrents: Boolean = false,
    /** Torrents only connect to peers that encrypt. */
    val encryptedTorrents: Boolean = false,
    /** Check GitHub for a new Shardly build when the app opens. */
    val autoCheckUpdates: Boolean = true,
    /** Default save folder the user picked (Android folder address); null = Download/Shardly. */
    val defaultFolder: String? = null,
    /** In Download/Shardly, put files in Videos, Music, Documents and so on. */
    val sortByType: Boolean = true,
    /** Folders used lately, newest first, for the Download file dialog. */
    val recentFolders: List<String> = emptyList(),
    val proxyHost: String = "",
    val proxyPort: Int = 8080,
    /** "HTTP" or "SOCKS". */
    val proxyType: String = "HTTP",
    /** App theme: "system", "light" or "dark". */
    val theme: String = "system",
    /** Android 12+: take the app's colours from the wallpaper instead of Shardly blue. */
    val wallpaperColors: Boolean = false,
)

/** What a quick look at a link tells before downloading. */
data class LinkInfo(
    val size: Long,
    val resumable: Boolean,
    val fileName: String,
    val mimeType: String?,
    val validator: String?,
)

/** Live numbers that change every second and aren't worth saving. */
data class Live(
    val speed: Long = 0L,
    /** Bytes saved per part, for the split bar. */
    val partDone: List<Long> = emptyList(),
    val partLength: List<Long> = emptyList(),
    /** A short line such as "Waiting for Wi-Fi". */
    val note: String? = null,
    /** What a running torrent is doing, for its details page. */
    val torrent: TorrentStats? = null,
)

/** One place a torrent asks for peers, and how that went. */
data class TrackerState(val url: String, val state: String)

/** One phone or computer a torrent is connected to. */
data class PeerLine(val address: String, val app: String, val down: Long, val up: Long, val progress: Float)

/** A running torrent's numbers, read once a second. -1 means not known. */
data class TorrentStats(
    val upSpeed: Long = 0L,
    val downSpeed: Long = 0L,
    val peers: Int = 0,
    val seeds: Int = 0,
    /** Seeds and downloaders the trackers say exist, connected or not. */
    val swarmSeeds: Int = -1,
    val swarmPeers: Int = -1,
    /** Addresses found so far that could be connected to. */
    val knownPeers: Int = 0,
    val piecesDone: Int = 0,
    val pieces: Int = 0,
    val pieceSize: Int = 0,
    /** How much of each stretch of the torrent is here (0 to 1), for the piece map. */
    val pieceMap: List<Float> = emptyList(),
    /** Full copies of the torrent among connected peers. */
    val copies: Float = -1f,
    val downloadedTotal: Long = 0L,
    val uploadedTotal: Long = 0L,
    val activeSeconds: Long = 0L,
    val seedingSeconds: Long = 0L,
    val trackers: List<TrackerState> = emptyList(),
    /** The connected peers, busiest first. */
    val topPeers: List<PeerLine> = emptyList(),
    /** The other ways of finding peers, in words: "Working", "Off (private torrent)" and so on. */
    val dht: String = "",
    val lsd: String = "",
    val pex: String = "",
    /** What the chosen files add up to, and how much of that is here. */
    val wanted: Long = 0L,
    val done: Long = 0L,
    /** Stopped inside the engine, for example while sharing is off. */
    val paused: Boolean = false,
    val seeding: Boolean = false,
    val checking: Boolean = false,
    val hasMetadata: Boolean = false,
)
