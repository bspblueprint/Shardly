package com.bspblueprint.swiftget.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/** A download that can't go on (bad link, file gone on the server). Not retried. */
class DownloadFailed(message: String) : IOException(message)

/** The server stopped honouring byte ranges, so the file has to be fetched again from the start. */
private class RestartFromZero : IOException("The server sent the whole file instead of a part")

/** Where the bytes go. [Output.Channel] on a phone; a plain file in tests. */
fun interface Sink {
    fun write(buffer: ByteBuffer, position: Long): Int
}

/** An open file; closing it flushes to disk. */
interface SinkHandle : Sink, AutoCloseable

/** What the downloader needs from outside: storage, the saved state and the network. */
interface HttpHost {
    fun item(): DownloadItem?
    fun save(change: (DownloadItem) -> DownloadItem): DownloadItem?
    /** Makes the file to write into; returns (target, file name, shown path). */
    fun createTarget(name: String, mime: String?): Output.Target
    fun targetExists(target: String): Boolean
    fun openSink(target: String): SinkHandle
    fun truncate(target: String)
    fun publish(target: String, size: Long)
    fun live(live: Live)
    /** Suspends until the phone is online (and on Wi-Fi when Wi-Fi only is on). */
    suspend fun awaitNetwork()
}

/**
 * Downloads one link over several connections at once ("split download"). The file is cut
 * into parts; each part has its own connection asking the server for its byte range, and
 * writes into its own place in the file. When a connection finishes early it takes half of
 * the biggest part that is left, so all connections stay busy to the end. Progress of each
 * part is saved, so a pause, a lost network or a closed app resumes where it stopped.
 */
class HttpDownloader(private val client: OkHttpClient, private val host: HttpHost) {

    /** A running part: bytes [start]..[end]; [pos] is the next byte to fetch. */
    private class Seg(val start: Long, var pos: Long, var end: Long) {
        var done = false
        /** True once a connection works on this part. */
        var taken = false
    }

    private val lock = Any()
    private val segs = mutableListOf<Seg>()
    private var resumable = true
    private var sizeKnown = true
    private var maxAttempts = 8
    private val counter = AtomicLong()

    suspend fun run() {
        try {
            download()
        } catch (e: RestartFromZero) {
            // Start over on one connection; the server can't send parts of this file.
            val item = host.item() ?: return
            item.target?.let { host.truncate(it) }
            host.save { it.copy(parts = Segments.plan(it.size, 1, false), resumable = false, downloaded = 0) }
            download()
        }
    }

    private suspend fun download() = coroutineScope {
        var item = host.item() ?: return@coroutineScope
        if (item.parts.isEmpty()) item = probe(item)
        // The half-done file was deleted from Download: start again with a fresh file.
        if (item.target == null || !host.targetExists(item.target!!)) {
            val t = host.createTarget(item.fileName, item.mimeType)
            item = host.save {
                it.copy(
                    target = t.target, fileName = t.name, shownPath = t.shownPath, downloaded = 0,
                    parts = Segments.plan(it.size, it.wantedParts, it.resumable),
                )
            } ?: return@coroutineScope
        }
        resumable = item.resumable
        sizeKnown = item.size > 0
        maxAttempts = if (item.retry) 8 else 0
        synchronized(lock) {
            segs.clear()
            val parts = if (resumable) item.parts else Segments.plan(item.size, 1, false) // no ranges: start over
            parts.forEach { p -> segs += Seg(p.start, p.start + p.done, p.end).also { it.done = p.finished } }
        }
        if (!resumable && item.downloaded > 0) {
            host.truncate(item.target!!)
            host.save { it.copy(downloaded = 0, parts = Segments.plan(it.size, 1, false)) }
        }
        counter.set(synchronized(lock) { segs.sumOf { it.pos - it.start } })
        val url = item.url
        val target = item.target!!
        val validator = item.validator
        val referer = item.referer

        host.openSink(target).use { sink ->
            coroutineScope {
                val ticker = launch { tick() }
                try {
                    val workers = if (resumable) item.wantedParts.coerceIn(1, Segments.MAX_PARTS) else 1
                    (0 until workers).map {
                        launch(Dispatchers.IO) {
                            var seg: Seg? = steal()
                            while (seg != null) {
                                fetchWithRetry(seg, url, referer, validator, sink)
                                seg = steal()
                            }
                        }
                    }.joinAll()
                } finally {
                    ticker.cancel()
                    persist()
                }
            }
        }

        val total = counter.get()
        if (sizeKnown && total < item.size) throw IOException("The download stopped before the end")
        host.publish(target, total)
        host.save { it.copy(status = Status.DONE, size = total, downloaded = total, finishedAt = System.currentTimeMillis(), error = null) }
        host.live(Live())
    }

    /** Asks for the first byte: tells the size, the name and whether parts are possible. */
    private suspend fun probe(item: DownloadItem): DownloadItem {
        host.awaitNetwork()
        val info = probeLink(client, item.url, item.referer)
        val name = item.fileName.ifBlank { info.fileName }
        return host.save {
            it.copy(
                size = info.size, resumable = info.resumable, fileName = Links.sanitize(name),
                mimeType = info.mimeType ?: Output.guessMime(name), validator = info.validator,
                parts = Segments.plan(info.size, it.wantedParts, info.resumable),
            )
        } ?: throw CancellationException("Removed")
    }

    /**
     * Work for an idle connection: a part nobody has taken yet, or else the back half of the
     * biggest part still running.
     */
    private fun steal(): Seg? {
        synchronized(lock) {
            segs.firstOrNull { !it.done && !it.taken }?.let { it.taken = true; return it }
            if (!resumable || !sizeKnown) return null
            val victim = segs.filter { !it.done }.maxByOrNull { it.end - it.pos } ?: return null
            val mid = Segments.splitPoint(victim.pos, victim.end) ?: return null
            val seg = Seg(mid, mid, victim.end).also { it.taken = true }
            victim.end = mid - 1
            segs += seg
            return seg
        }
    }

    private suspend fun fetchWithRetry(seg: Seg, url: String, referer: String?, validator: String?, sink: Sink) {
        var attempt = 0
        while (true) {
            val before = synchronized(lock) { if (seg.pos > seg.end) { seg.done = true; return }; seg.pos }
            try {
                host.awaitNetwork()
                fetch(seg, url, referer, validator, sink)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: RestartFromZero) {
                throw e
            } catch (e: DownloadFailed) {
                throw e
            } catch (e: IOException) {
                if (synchronized(lock) { seg.pos } > before) attempt = 0
                attempt++
                if (attempt > maxAttempts) throw DownloadFailed("Network error: " + (e.message ?: "connection lost"))
                delay(minOf(30_000L, 1000L shl (attempt - 1)))
            }
        }
    }

    private suspend fun fetch(seg: Seg, url: String, referer: String?, validator: String?, sink: Sink) {
        val (pos, end) = synchronized(lock) { seg.pos to seg.end }
        val ranged = resumable || pos > 0
        val req = request(url, if (ranged) pos else null, if (ranged && sizeKnown) end else null, if (pos > 0) validator else null, referer)
        client.newCall(req).perform { r ->
            when {
                r.code == 206 -> {
                    val from = r.header("Content-Range")?.removePrefix("bytes")?.trim()?.substringBefore('-')?.toLongOrNull()
                    if (from != null && from != pos) throw RestartFromZero()
                }
                r.code == 200 -> if (pos > 0 || synchronized(lock) { segs.size } > 1) throw RestartFromZero()
                r.code == 416 -> if (sizeKnown) { synchronized(lock) { seg.done = true }; return@perform } else throw DownloadFailed("The server refused the range")
                else -> throw errorFor(r.code)
            }
            val source = r.body?.source() ?: throw IOException("Empty answer")
            val buf = ByteArray(64 * 1024)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw IOException("Stopped")
                val allowed = synchronized(lock) { minOf(buf.size.toLong(), seg.end - seg.pos + 1).toInt() }
                if (allowed <= 0) break
                val n = source.read(buf, 0, allowed)
                if (n == -1) {
                    if (!sizeKnown) { synchronized(lock) { seg.end = seg.pos - 1 }; break }
                    throw IOException("The connection closed early")
                }
                val at = synchronized(lock) { seg.pos }
                var off = 0
                while (off < n) off += sink.write(ByteBuffer.wrap(buf, off, n - off), at + off)
                synchronized(lock) { seg.pos += n }
                counter.addAndGet(n.toLong())
            }
            synchronized(lock) { seg.done = true }
        }
    }

    /**
     * Runs the call on an IO thread. A pause cancels the coroutine, which cancels the call, so a
     * connection that is waiting for data stops at once.
     */
    private suspend fun <T> Call.perform(block: (Response) -> T): T = coroutineScope {
        val call = this@perform
        val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
        try {
            withContext(Dispatchers.IO) { call.execute().use(block) }
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun tick() {
        val samples = ArrayDeque<Long>()
        var last = counter.get()
        while (true) {
            delay(1000)
            val now = counter.get()
            samples.addLast(now - last)
            last = now
            if (samples.size > 5) samples.removeFirst()
            persist()
            val partDone = synchronized(lock) { segs.map { it.pos - it.start } }
            host.live(Live(speed = samples.average().toLong(), partDone = partDone))
        }
    }

    private fun persist() {
        val parts = synchronized(lock) { segs.map { Part(it.start, it.end, (it.pos - it.start).coerceAtLeast(0)) } }
        val done = counter.get()
        host.save { it.copy(parts = parts, downloaded = done, size = if (sizeKnown) it.size else -1) }
    }

    private fun request(url: String, from: Long?, to: Long?, validator: String?, referer: String?): Request {
        val b = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Encoding", "identity")
        if (from != null) b.header("Range", "bytes=$from-" + (to?.toString() ?: ""))
        if (validator != null) b.header("If-Range", validator)
        if (!referer.isNullOrBlank()) b.header("Referer", referer)
        return b.build()
    }

    companion object {
        /**
         * A quick look at a link before downloading: asks the server for its first byte, which
         * tells the size, the file name and whether the file can be split into parts (resumed).
         */
        suspend fun probeLink(client: OkHttpClient, url: String, referer: String?): LinkInfo = withContext(Dispatchers.IO) {
            val b = Request.Builder().url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept-Encoding", "identity")
                .header("Range", "bytes=0-0")
            if (!referer.isNullOrBlank()) b.header("Referer", referer)
            val call = client.newCall(b.build())
            coroutineScope {
                val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
                try {
                    withContext(Dispatchers.IO) {
                        call.execute().use { r ->
                            if (!r.isSuccessful) throw errorFor(r.code)
                            val total: Long
                            val canRange: Boolean
                            if (r.code == 206) {
                                total = r.header("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull() ?: -1L
                                canRange = total > 0
                            } else {
                                total = r.body?.contentLength() ?: -1L
                                canRange = false
                            }
                            val mime = r.header("Content-Type")?.substringBefore(';')?.trim()
                                ?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
                            val name = Links.fileName(r.request.url.toString(), r.header("Content-Disposition"), mime)
                            val validator = r.header("ETag")?.takeIf { !it.startsWith("W/") } ?: r.header("Last-Modified")
                            LinkInfo(total, canRange, Links.sanitize(name), mime, validator)
                        }
                    }
                } finally {
                    watcher.cancel()
                }
            }
        }

        fun errorFor(code: Int): IOException = when (code) {
            408, 429, in 500..599 -> IOException("The server is busy ($code)")
            401, 403 -> DownloadFailed("The server refused the download ($code). The link may need a sign-in or may have expired.")
            404, 410 -> DownloadFailed("The file isn't on the server any more ($code)")
            else -> DownloadFailed("The server answered $code")
        }

        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36 ${Brand.NAME}/1.0"
    }
}
