package com.bspblueprint.swiftget.data

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Collections
import kotlin.random.Random

/** Runs real split downloads against a local test server. */
class HttpDownloaderTest {
    private lateinit var server: MockWebServer
    private val body = Random(42).nextBytes(5 * 1024 * 1024 + 123)
    private val ranges = Collections.synchronizedList(mutableListOf<String?>())
    private var allowRanges = true
    /** Bytes per second for ranges starting at 0 (0 = full speed), to make one part slow. */
    @Volatile private var slowFirst = 0L
    @Volatile private var slowAll = 0L

    @Before
    fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val range = request.getHeader("Range")
                ranges += range
                if (range == null || !allowRanges) {
                    return MockResponse().setResponseCode(200).setBody(Buffer().write(body))
                        .setHeader("Content-Type", "application/zip")
                }
                val spec = range.removePrefix("bytes=")
                val start = spec.substringBefore('-').toLong()
                val end = spec.substringAfter('-').toLongOrNull() ?: (body.size - 1L)
                val e = minOf(end, body.size - 1L)
                val r = MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes $start-$e/${body.size}")
                    .setHeader("Content-Type", "application/zip")
                    .setHeader("ETag", "\"v1\"")
                    .setBody(Buffer().write(body, start.toInt(), (e - start + 1).toInt()))
                val rate = if (start == 0L && slowFirst > 0) slowFirst else slowAll
                if (rate > 0) r.throttleBody(rate / 10, 100, java.util.concurrent.TimeUnit.MILLISECONDS)
                return r
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.shutdown()

    private class FakeHost(var item: DownloadItem, private val dir: File) : HttpHost {
        override fun item() = item
        override fun save(change: (DownloadItem) -> DownloadItem): DownloadItem { item = change(item); return item }
        override fun createTarget(name: String, mime: String?): Output.Target {
            val f = File(dir, name); f.createNewFile()
            return Output.Target(f.absolutePath, name, f.absolutePath)
        }
        override fun targetExists(target: String) = File(target).exists()
        override fun openSink(target: String): SinkHandle {
            val raf = RandomAccessFile(target, "rw")
            return object : SinkHandle {
                override fun write(buffer: ByteBuffer, position: Long) = raf.channel.write(buffer, position)
                override fun close() = raf.close()
            }
        }
        override fun truncate(target: String) { RandomAccessFile(target, "rw").use { it.setLength(0) } }
        override fun publish(target: String, size: Long) {}
        override fun live(live: Live) {}
        override suspend fun awaitNetwork() {}
    }

    private fun tempDir() = kotlin.io.path.createTempDirectory("sg").toFile()

    @Test
    fun splitDownloadSavesTheExactFile() = runBlocking {
        val dir = tempDir()
        val host = FakeHost(DownloadItem(id = 1, url = server.url("/files/data.zip").toString(), fileName = "", wantedParts = 8), dir)
        HttpDownloader(OkHttpClient(), host).run()
        val item = host.item
        assertEquals(Status.DONE, item.status)
        assertEquals("data.zip", item.fileName)
        assertTrue(item.resumable)
        assertTrue("expected several parts, got ${item.parts.size}", item.parts.size >= 8)
        assertArrayEquals(body, File(item.target!!).readBytes())
    }

    @Test
    fun serverWithoutRangesUsesOneConnection() = runBlocking {
        allowRanges = false
        val dir = tempDir()
        val host = FakeHost(DownloadItem(id = 2, url = server.url("/x/plain.zip").toString(), fileName = "", wantedParts = 8), dir)
        HttpDownloader(OkHttpClient(), host).run()
        assertEquals(Status.DONE, host.item.status)
        assertFalse(host.item.resumable)
        assertArrayEquals(body, File(host.item.target!!).readBytes())
    }

    @Test
    fun resumesFromSavedParts() = runBlocking {
        val dir = tempDir()
        val f = File(dir, "resume.zip")
        val parts = Segments.plan(body.size.toLong(), 4, true)
        // Pretend the first half of every part was saved before a pause.
        RandomAccessFile(f, "rw").use { raf ->
            parts.forEach { p -> raf.seek(p.start); raf.write(body, p.start.toInt(), (p.length / 2).toInt()) }
        }
        val saved = parts.map { it.copy(done = it.length / 2) }
        val item = DownloadItem(
            id = 3, url = server.url("/r/resume.zip").toString(), fileName = "resume.zip", size = body.size.toLong(),
            parts = saved, wantedParts = 4, target = f.absolutePath, downloaded = saved.sumOf { it.done }, validator = "\"v1\"",
        )
        val host = FakeHost(item, dir)
        HttpDownloader(OkHttpClient(), host).run()
        assertEquals(Status.DONE, host.item.status)
        assertArrayEquals(body, f.readBytes())
        // No request started from byte 0 of the first part again.
        assertFalse(ranges.any { it == "bytes=0-${parts[0].end}" })
    }

    @Test
    fun idleConnectionTakesOverHalfOfASlowPart() = runBlocking {
        slowFirst = 1024L * 1024 // the first part crawls at 1 MB/s
        val dir = tempDir()
        val host = FakeHost(DownloadItem(id = 4, url = server.url("/s/slow.zip").toString(), fileName = "", wantedParts = 2), dir)
        HttpDownloader(OkHttpClient(), host).run()
        assertEquals(Status.DONE, host.item.status)
        assertTrue("the fast connection should have split the slow part, parts=${host.item.parts.size}", host.item.parts.size > 2)
        assertArrayEquals(body, File(host.item.target!!).readBytes())
    }

    @Test
    fun pauseThenResumeGivesTheExactFile() = runBlocking {
        slowAll = 512L * 1024
        val dir = tempDir()
        val host = FakeHost(DownloadItem(id = 5, url = server.url("/p/pause.zip").toString(), fileName = "", wantedParts = 4), dir)
        val job = launch(kotlinx.coroutines.Dispatchers.IO) { HttpDownloader(OkHttpClient(), host).run() }
        kotlinx.coroutines.delay(900)
        job.cancel()
        job.join()
        val saved = host.item.downloaded
        assertTrue("some bytes saved before the pause: $saved", saved > 0 && saved < body.size)
        assertEquals(saved, host.item.parts.sumOf { it.done })
        slowAll = 0
        HttpDownloader(OkHttpClient(), host).run()
        assertEquals(Status.DONE, host.item.status)
        assertArrayEquals(body, File(host.item.target!!).readBytes())
    }
}
