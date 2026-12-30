package com.bspblueprint.swiftget.data

import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentBuilder
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.libtorrent
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Real torrent downloads on this computer: a second copy of the engine shares a few files of
 * random bytes (nobody's content), and a tiny tracker introduces the two.
 */
class TorrentEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private val tracker = MockWebServer()
    private val seeder = SessionManager(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var pack: File
    private lateinit var torrent: ByteArray

    private fun localOnly(p: SettingsPack, port: Int) {
        p.listenInterfaces("127.0.0.1:$port")
        p.setEnableDht(false)
        p.setEnableLsd(false)
    }

    @Before
    fun share() {
        val ports = ConcurrentHashMap.newKeySet<Int>()
        tracker.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val port = request.requestUrl?.queryParameter("port")?.toInt() ?: return MockResponse().setResponseCode(404)
                val others = ports.filter { it != port }
                ports.add(port)
                val body = Buffer().writeUtf8("d8:intervali2e12:min intervali1e5:peers${others.size * 6}:")
                others.forEach { body.write(byteArrayOf(127, 0, 0, 1)).writeShort(it) }
                return MockResponse().setBody(body.writeUtf8("e"))
            }
        }
        tracker.start(InetAddress.getByName("127.0.0.1"), 0)

        pack = File(tmp.newFolder("seed"), "Test pack")
        listOf("one.bin" to 600_000, "sub/two.bin" to 400_000).forEachIndexed { i, (name, size) ->
            File(pack, name).apply { parentFile!!.mkdirs(); writeBytes(Random(i).nextBytes(size)) }
        }
        torrent = TorrentBuilder().path(pack).addTracker(trackerUrl()).generate().entry().bencode()

        val settings = SettingsPack()
        localOnly(settings, 46881)
        seeder.start(SessionParams(settings))
        val file = tmp.newFile("seed.torrent").apply { writeBytes(torrent) }
        val params = libtorrent.load_torrent_file(file.absolutePath)
        params.setSave_path(pack.parentFile!!.absolutePath)
        seeder.swig().async_add_torrent(params)
        // The tracker must know the seeder first, or a downloader waits minutes to ask again.
        val deadline = System.currentTimeMillis() + 30_000
        while (ports.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertTrue("the seeder never announced", ports.isNotEmpty())
    }

    @After
    fun stop() {
        seeder.stop()
        tracker.shutdown()
        scope.cancel()
    }

    private fun trackerUrl() = "http://127.0.0.1:${tracker.port}/announce"

    private class Phone(val store: Store, val engine: TorrentEngine) {
        /** The VPN the pretend phone is on; empty for none. On this computer it's just loopback. */
        @Volatile var vpn: List<String> = emptyList()
        @Volatile var note: String? = null
    }

    private fun phone(): Phone {
        val home = tmp.newFolder("phone")
        val context: Context = object : ContextWrapper(null) {
            override fun getFilesDir() = File(home, "files").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = File(home, "external").apply { mkdirs() }
        }
        val store = Store(File(home, "files").apply { mkdirs() }, scope)
        lateinit var phone: Phone
        val engine = TorrentEngine(context, store, Output(context), vpn = { phone.vpn }) { localOnly(it, 46891) }
        phone = Phone(store, engine)
        return phone
    }

    private fun Phone.addFile(): DownloadItem {
        val info = TorrentInfo(torrent)
        return store.add { id ->
            val copy = File(engine.torrentFiles, "$id.torrent").apply { writeBytes(torrent) }
            DownloadItem(id = id, kind = Kind.TORRENT, url = info.name(), fileName = info.name(), infoHash = info.infoHash().toHex(), torrentFile = copy.absolutePath, status = Status.RUNNING)
        }
    }

    private fun Phone.download(item: DownloadItem) = runBlocking {
        withTimeout(60_000) { engine.run(item.id, {}) {} }
    }

    private fun Phone.assertSameFiles(item: DownloadItem) {
        for (name in listOf("one.bin", "sub/two.bin")) {
            assertArrayEquals(File(pack, name).readBytes(), File(engine.saveDir(item.id), "Test pack/$name").readBytes())
        }
    }

    @Test
    fun torrentFileFindsPeersThroughItsTrackerAndFinishes() {
        val phone = phone()
        val item = phone.addFile()
        phone.download(item)
        val done = phone.store.get(item.id)!!
        assertEquals(Status.DONE, done.status)
        assertEquals("Test pack", done.fileName)
        phone.assertSameFiles(item)
    }

    @Test
    fun magnetLinkDownloadsAndIsRecognisedAsTheSameTorrent() {
        val phone = phone()
        val info = TorrentInfo(torrent)
        val magnet = "magnet:?xt=urn:btih:${info.infoHash().toHex()}&tr=" + java.net.URLEncoder.encode(trackerUrl(), "UTF-8")
        val item = phone.store.add { id -> DownloadItem(id = id, kind = Kind.TORRENT, url = magnet, fileName = "Torrent", status = Status.RUNNING) }
        // Before the engine has seen it, the link alone says which torrent it is.
        assertEquals(item.id, phone.engine.findInList(Links.magnetHashes(magnet))?.id)
        phone.download(item)
        val done = phone.store.get(item.id)!!
        assertEquals("Test pack", done.fileName)
        // A hybrid torrent is found by either of its two hashes.
        info.infoHashes().let { h ->
            assertEquals(item.id, phone.engine.findInList(listOf(h.best.toHex()))?.id)
            if (h.hasV1()) assertEquals(item.id, phone.engine.findInList(listOf(h.v1.toHex()))?.id)
        }
        phone.assertSameFiles(item)
    }

    @Test
    fun startingAgainKeepsTheTorrentFile() {
        val phone = phone()
        val item = phone.addFile()
        phone.engine.remove(phone.store.get(item.id)!!, keepTorrentFile = true)
        assertTrue(File(item.torrentFile!!).isFile)
        phone.download(item)
        phone.assertSameFiles(item)
    }

    @Test
    fun aSecondCopyInTheListIsStoppedInsteadOfSharingTheFirstOnes() {
        val phone = phone()
        val items = listOf(phone.addFile(), phone.addFile())
        val results = runBlocking {
            withTimeout(60_000) {
                items.map { item -> async(Dispatchers.IO) { runCatching { phone.engine.run(item.id, {}) {} } } }.awaitAll()
            }
        }
        val failures = results.mapNotNull { it.exceptionOrNull() }
        assertEquals("one runs, one is stopped: $results", 1, failures.size)
        assertTrue("got ${failures[0]}", failures[0] is DownloadFailed)
        phone.assertSameFiles(items[results.indexOfFirst { it.isSuccess }])
    }

    private fun Phone.start(item: DownloadItem) =
        scope.async(Dispatchers.IO) { engine.run(item.id, {}) { note = it.note } }

    private fun waitFor(what: String, test: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (!test() && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertTrue("never happened: $what", test())
    }

    @Test
    fun vpnOnlyTorrentWaitsUntilThereIsAVpn() {
        val phone = phone()
        phone.store.editSettings { it.copy(vpnOnlyTorrents = true) }
        val item = phone.addFile()
        val job = phone.start(item)
        waitFor("the waiting note") { phone.note == TorrentEngine.WAITING_FOR_VPN }
        Thread.sleep(3000)
        assertEquals("nothing is downloaded without a VPN", 0L, phone.store.get(item.id)!!.downloaded)
        phone.vpn = listOf("127.0.0.1")
        runBlocking { withTimeout(60_000) { job.await() } }
        assertEquals(Status.DONE, phone.store.get(item.id)!!.status)
        phone.assertSameFiles(item)
    }

    @Test
    fun losingTheVpnHoldsTheTorrentUntilItIsBack() {
        val phone = phone()
        phone.store.editSettings { it.copy(vpnOnlyTorrents = true) }
        phone.vpn = listOf("127.0.0.1")
        seeder.pause() // Nobody to download from yet, so the torrent is still running when the VPN goes.
        val item = phone.addFile()
        val job = phone.start(item)
        waitFor("the torrent starting") { phone.store.get(item.id)!!.files.isNotEmpty() }
        phone.vpn = emptyList()
        waitFor("the waiting note") { phone.note == TorrentEngine.WAITING_FOR_VPN }
        seeder.resume()
        Thread.sleep(6000)
        assertEquals("nothing arrives without the VPN", 0L, phone.store.get(item.id)!!.downloaded)
        phone.vpn = listOf("127.0.0.1")
        runBlocking { withTimeout(60_000) { job.await() } }
        phone.assertSameFiles(item)
    }

    private fun seederEncryption(policy: settings_pack.enc_policy) {
        seeder.applySettings(
            SettingsPack()
                .setInteger(settings_pack.int_types.out_enc_policy.swigValue(), policy.swigValue())
                .setInteger(settings_pack.int_types.in_enc_policy.swigValue(), policy.swigValue()),
        )
        Thread.sleep(500)
    }

    @Test
    fun requiringEncryptionStillDownloadsFromPeersThatEncrypt() {
        val phone = phone()
        phone.store.editSettings { it.copy(encryptedTorrents = true) }
        val item = phone.addFile()
        phone.download(item)
        phone.assertSameFiles(item)
    }

    @Test
    fun requiringEncryptionRefusesPeersThatDoNot() {
        seederEncryption(settings_pack.enc_policy.pe_disabled)
        val phone = phone()
        phone.store.editSettings { it.copy(encryptedTorrents = true) }
        val item = phone.addFile()
        val job = phone.start(item)
        Thread.sleep(10_000)
        assertEquals(0L, phone.store.get(item.id)!!.downloaded)
        assertTrue(job.isActive)
        // Turning the setting off lets the same torrent use that peer, without restarting it.
        phone.store.editSettings { it.copy(encryptedTorrents = false) }
        runBlocking { withTimeout(60_000) { job.await() } }
        phone.assertSameFiles(item)
    }

    @Test
    fun turningSharingOffStopsSharingFinishedTorrents() {
        val phone = phone()
        phone.store.editSettings { it.copy(seedAfterDone = true) }
        val item = phone.addFile()
        phone.download(item)
        val hashes = phone.engine.hashesOf(phone.store.get(item.id)!!)
        assertTrue("still sharing", phone.engine.isInEngine(hashes))
        phone.store.editSettings { it.copy(seedAfterDone = false) }
        phone.engine.stopSharing()
        assertFalse(phone.engine.isInEngine(hashes))
    }

    @Test
    fun protectionTiesEveryConnectionToTheVpn() {
        fun listen(p: Protection) = SettingsPack().also { p.apply(it) }.listenInterfaces()
        assertEquals("10.8.0.2:6881,[fd00::2]:6881", listen(Protection(true, false, listOf("10.8.0.2", "fd00::2"))))
        assertEquals("127.0.0.1:6881", listen(Protection(true, false, emptyList())))
        assertEquals("0.0.0.0:6881,[::]:6881", listen(Protection(false, false, emptyList())))
        assertTrue(Protection(true, false, emptyList()).blocked)
        assertFalse(Protection(false, false, emptyList()).blocked)
    }

    private fun Phone.index(name: String): Int {
        val files = TorrentInfo(torrent).files()
        return (0 until files.numFiles()).first { files.filePath(it).endsWith(name) }
    }

    @Test
    fun skippedFileIsNotFetchedOrCopiedOut() {
        val phone = phone()
        val item = phone.addFile()
        val skipped = phone.index("two.bin")
        phone.store.update(item.id) { it.copy(filePriorities = mapOf(skipped to FilePriority.SKIP)) }
        phone.download(item)
        val done = phone.store.get(item.id)!!
        assertEquals(Status.DONE, done.status)
        assertEquals(600_000L, done.size)
        // Only one file was copied out, so the entry opens that one.
        assertTrue("copied ${done.target}", done.target!!.endsWith("one.bin"))
        assertArrayEquals(File(pack, "one.bin").readBytes(), File(phone.engine.saveDir(item.id), "Test pack/one.bin").readBytes())
    }

    @Test
    fun choicesReachARunningTorrentAndCanBeChanged() {
        val phone = phone()
        seeder.pause() // Nobody to download from yet, so the torrent stays running.
        val item = phone.addFile()
        val job = phone.start(item)
        waitFor("the file list") { phone.store.get(item.id)!!.files.size == 2 }
        val two = phone.index("two.bin")
        phone.store.update(item.id) {
            it.copy(
                filePriorities = mapOf(two to FilePriority.SKIP), sequential = true, edgesFirst = true,
                downLimit = 500 * 1024, upLimit = 100 * 1024,
            )
        }
        phone.engine.applyChoices(item.id)
        waitFor("the smaller size") { phone.store.get(item.id)!!.size == 600_000L }
        // Ticked again, everything is wanted once more.
        phone.store.update(item.id) { it.copy(filePriorities = mapOf(two to FilePriority.HIGH), edgesFirst = false) }
        phone.engine.applyChoices(item.id)
        waitFor("the full size") { phone.store.get(item.id)!!.size == 1_000_000L }
        seeder.resume()
        runBlocking { withTimeout(60_000) { job.await() } }
        phone.assertSameFiles(item)
        // Two files copied out: the entry points to their folder, not to one of them.
        assertEquals(null, phone.store.get(item.id)!!.target)
    }

    @Test
    fun speedLimitSlowsTheDownloadUntilItIsLifted() {
        val phone = phone()
        val item = phone.addFile()
        phone.store.update(item.id) { it.copy(downLimit = 50 * 1024) }
        val job = phone.start(item)
        Thread.sleep(6000)
        // A megabyte at 50 KB a second takes about 20 seconds.
        assertTrue("limit ignored", job.isActive)
        val part = phone.store.get(item.id)!!.downloaded
        assertTrue("got $part bytes in 6 s", part < 700_000)
        phone.store.update(item.id) { it.copy(downLimit = 0) }
        phone.engine.applyChoices(item.id)
        runBlocking { withTimeout(10_000) { job.await() } }
        phone.assertSameFiles(item)
    }

    @Test
    fun resettingPeerConnectionsKeepsTheDownloadAndReconnects() {
        val phone = phone()
        val item = phone.addFile()
        assertFalse("nothing running yet", phone.engine.reconnect(item.id))
        phone.store.update(item.id) { it.copy(status = Status.RUNNING, downLimit = 50 * 1024) }
        val job = phone.start(item)
        waitFor("some of the download") { phone.store.get(item.id)!!.downloaded > 100_000 }
        val before = phone.store.get(item.id)!!.downloaded
        assertTrue(phone.engine.reconnect(item.id))
        waitFor("a peer again") { (phone.engine.stats(item.id)?.peers ?: 0) > 0 }
        val after = phone.engine.stats(item.id)!!
        assertTrue("lost what was downloaded: $before then ${after.done}", after.done >= before)
        waitFor("more of the download") { phone.store.get(item.id)!!.downloaded > before + 50_000 }
        phone.store.update(item.id) { it.copy(downLimit = 0) }
        phone.engine.applyChoices(item.id)
        runBlocking { withTimeout(60_000) { job.await() } }
        phone.assertSameFiles(item)
    }

    @Test
    fun totalsCarryOnFromEarlierRuns() {
        val phone = phone()
        phone.store.editSettings { it.copy(seedAfterDone = true) }
        val item = phone.addFile()
        phone.store.update(item.id) { it.copy(uploaded = 5_000_000, activeSeconds = 3600) }
        phone.download(item)
        val done = phone.store.get(item.id)!!
        assertTrue("uploaded ${done.uploaded}", done.uploaded >= 5_000_000)
        assertTrue("active ${done.activeSeconds}", done.activeSeconds >= 3600)
        val stats = phone.engine.stats(item.id)!!
        assertTrue(stats.uploadedTotal >= 5_000_000)
    }

    @Test
    fun pieceMapSqueezesPiecesIntoCells() {
        assertEquals(listOf(1f, 0f, 1f), TorrentEngine.pieceMap(3) { it != 1 })
        val map = TorrentEngine.pieceMap(1000) { it < 500 }
        assertEquals(120, map.size)
        assertEquals(1f, map.first())
        assertEquals(0f, map.last())
    }
}
