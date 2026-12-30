package com.bspblueprint.swiftget.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bspblueprint.swiftget.data.AppSettings
import com.bspblueprint.swiftget.data.DownloadItem
import com.bspblueprint.swiftget.data.FilePriority
import com.bspblueprint.swiftget.data.TorrentFile
import com.bspblueprint.swiftget.data.Kind
import com.bspblueprint.swiftget.data.Live
import com.bspblueprint.swiftget.data.Part
import com.bspblueprint.swiftget.data.PeerLine
import com.bspblueprint.swiftget.data.TorrentStats
import com.bspblueprint.swiftget.data.TrackerState
import com.bspblueprint.swiftget.data.Status
import com.bspblueprint.swiftget.ui.theme.ShardlyTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE = "w411dp-h891dp-xxhdpi"
private const val PHONE_NIGHT = "w411dp-h891dp-night-xxhdpi"
private const val TALL = "w411dp-h1500dp-xxhdpi"
private const val TALL_NIGHT = "w411dp-h1500dp-night-xxhdpi"

/**
 * Draws the main screens to PNG files in app/build/screenshots, so the design can be seen
 * without installing the app. The downloads here are made up.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = PHONE, application = Application::class)
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun shoot(name: String, content: @Composable () -> Unit) {
        compose.setContent { ShardlyTheme(content = content) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    @Composable
    private fun Home(dialOpen: Boolean = false) = HomeScreen(
        items = Sample.items, live = Sample.live, filter = Filter.ALL, onFilter = {},
        onSettings = {}, onPauseAll = {}, onResumeAll = {}, onClearFinished = {},
        onCard = {}, onPause = {}, onResume = {}, onOpen = {}, onAction = { _, _ -> },
        onTextFile = {}, onClipboard = {}, onLink = {}, onTorrent = {}, dialOpen = dialOpen,
    )

    @Test fun home() = shoot("01-home") { Home() }

    @Test @Config(qualifiers = PHONE_NIGHT)
    fun homeDark() = shoot("02-home-dark") { Home() }

    @Test fun addMenu() = shoot("03-add-menu") { Home(dialOpen = true) }

    @Test fun empty() = shoot("04-empty") {
        HomeScreen(
            items = emptyList(), live = emptyMap(), filter = Filter.ALL, onFilter = {},
            onSettings = {}, onPauseAll = {}, onResumeAll = {}, onClearFinished = {},
            onCard = {}, onPause = {}, onResume = {}, onOpen = {}, onAction = { _, _ -> },
            onTextFile = {}, onClipboard = {}, onLink = {}, onTorrent = {},
        )
    }

    @Test @Config(qualifiers = TALL)
    fun settings() = shoot("05-settings") { SettingsScreen(UiState(), AppSettings(), SettingsActions(), onClose = {}) }

    @Test @Config(qualifiers = TALL_NIGHT)
    fun settingsDark() = shoot("06-settings-dark") { SettingsScreen(UiState(), AppSettings(), SettingsActions(), onClose = {}) }

    @Test @Config(qualifiers = TALL)
    fun about() {
        compose.setContent { ShardlyTheme { AboutScreen(UiState(), onClose = {}) } }
        compose.onNodeWithText("Open-source licences").performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screenshots/07-about.png")
    }

    @Composable
    private fun Torrent(tab: TorrentTab, item: DownloadItem = Sample.torrent) =
        TorrentPage(item, Sample.stats, note = null, actions = TorrentActions(), startTab = tab)

    @Test fun torrentStatus() = shoot("09-torrent-status") { Torrent(TorrentTab.STATUS) }

    @Test fun torrentFiles() = shoot("10-torrent-files") { Torrent(TorrentTab.FILES) }

    @Test fun torrentTrackers() = shoot("11-torrent-trackers") { Torrent(TorrentTab.TRACKERS) }

    @Test fun torrentPeers() = shoot("12-torrent-peers") { Torrent(TorrentTab.PEERS) }

    @Test @Config(qualifiers = PHONE_NIGHT)
    fun torrentStatusDark() = shoot("13-torrent-status-dark") { Torrent(TorrentTab.STATUS) }

    @Test @Config(qualifiers = "w411dp-h300dp-xxhdpi")
    fun icon() = shoot("08-icon") {
        Row(
            Modifier.background(MaterialTheme.colorScheme.surface).padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppMark(160.dp)
            Box { AppMark(64.dp) }
            AppMark(40.dp)
        }
    }
}

private object Sample {
    private const val MB = 1024L * 1024

    private fun parts(size: Long, n: Int, fill: List<Float>): List<Part> {
        val step = size / n
        return (0 until n).map { i ->
            val start = i * step
            val end = if (i == n - 1) size - 1 else start + step - 1
            Part(start, end, ((end - start + 1) * fill[i % fill.size]).toLong())
        }
    }

    private val videoParts = parts(1_450 * MB, 8, listOf(0.82f, 0.64f, 0.71f, 0.55f, 0.77f, 0.60f, 0.69f, 0.48f))
    private val isoParts = parts(4_700 * MB, 8, listOf(0.35f, 0.22f, 0.30f, 0.18f, 0.27f, 0.25f, 0.20f, 0.31f))

    val items = listOf(
        DownloadItem(
            id = 1, url = "https://example.com/v.mp4", fileName = "Conference keynote 2026.mp4", status = Status.RUNNING,
            size = 1_450 * MB, downloaded = videoParts.sumOf { it.done }, parts = videoParts, mimeType = "video/mp4",
        ),
        DownloadItem(
            id = 2, kind = Kind.TORRENT, url = "magnet:?xt=urn:btih:0", fileName = "debian-13.2.0-amd64-netinst.iso", status = Status.RUNNING,
            size = 754 * MB, downloaded = 312 * MB, peers = 18, seeds = 42,
        ),
        DownloadItem(
            id = 3, url = "https://example.com/u.iso", fileName = "ubuntu-24.04.3-desktop-amd64.iso", status = Status.PAUSED,
            size = 4_700 * MB, downloaded = isoParts.sumOf { it.done }, parts = isoParts,
        ),
        DownloadItem(id = 4, url = "https://example.com/s.zip", fileName = "Project assets.zip", status = Status.QUEUED, size = 268 * MB),
        DownloadItem(
            id = 5, url = "https://example.com/r.pdf", fileName = "Annual report.pdf", status = Status.DONE, size = 12 * MB, downloaded = 12 * MB,
            target = "content://media/5", shownPath = "Download/Shardly/Documents", mimeType = "application/pdf",
        ),
        DownloadItem(
            id = 6, url = "https://example.com/m.mp3", fileName = "Podcast episode 41.mp3", status = Status.FAILED,
            size = 86 * MB, downloaded = 20 * MB, error = "The server stopped answering · tap ↻ to try again", mimeType = "audio/mpeg",
        ),
    )

    val stats = TorrentStats(
        upSpeed = 84 * 1024, peers = 18, seeds = 12, swarmSeeds = 240, swarmPeers = 31, knownPeers = 118,
        downSpeed = 1946 * 1024, wanted = 754 * MB, done = 312 * MB, hasMetadata = true, seedingSeconds = 0,
        dht = "Working (312 nodes)", lsd = "On", pex = "On",
        piecesDone = 1248, pieces = 3016, pieceSize = 256 * 1024,
        pieceMap = List(120) { if (it < 44) 1f else if (it % 7 == 0) 0.6f else 0f },
        copies = 12.4f, downloadedTotal = 318 * MB, uploadedTotal = 21 * MB, activeSeconds = 214,
        trackers = listOf(TrackerState("http://bttracker.debian.org:6969/announce", "Working"), TrackerState("udp://tracker.example.org:1337", "Not answering")),
        topPeers = listOf(
            PeerLine("203.0.113.7:6881", "qBittorrent 5.0", 620 * 1024, 0, 1f),
            PeerLine("198.51.100.23:51413", "Transmission 4.0", 410 * 1024, 30 * 1024, 0.72f),
        ),
    )

    /** A made-up torrent with a few files, one of them skipped. */
    val torrent = items[1].copy(
        filePriorities = mapOf(2 to FilePriority.SKIP, 0 to FilePriority.HIGH), sequential = true, downLimit = 2048 * 1024,
        files = listOf(
            TorrentFile("Sample pack/debian-13.2.0-amd64-netinst.iso", 754 * MB, 312 * MB, 0),
            TorrentFile("Sample pack/notes/release-notes.txt", 24 * 1024, 24 * 1024, 1),
            TorrentFile("Sample pack/notes/checksums.txt", 2 * 1024, 0, 2),
        ),
    )

    val live = mapOf(
        1L to Live(speed = (6.4 * MB).toLong()),
        2L to Live(speed = (1.9 * MB).toLong(), torrent = stats),
    )
}
