package com.bspblueprint.swiftget.ui

import com.bspblueprint.swiftget.data.DownloadItem
import com.bspblueprint.swiftget.data.Kind
import com.bspblueprint.swiftget.data.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntryMenuTest {
    private val done = DownloadItem(id = 1, url = "https://x.com/a.apk", fileName = "a.apk", status = Status.DONE, target = "content://media/1")

    @Test
    fun finishedFileGetsTheFullMenu() {
        assertEquals(EntryAction.entries.toList(), actionsFor(done))
    }

    @Test
    fun runningDownloadCantBeOpenedOrRedownloaded() {
        val a = actionsFor(done.copy(status = Status.RUNNING, target = null))
        assertFalse(EntryAction.OPEN in a)
        assertFalse(EntryAction.REDOWNLOAD in a)
        assertTrue(EntryAction.REMOVE in a)
        assertTrue(EntryAction.COPY_LINK in a)
    }

    @Test
    fun torrentFromFileHasNoLinkToCopy() {
        val a = actionsFor(done.copy(kind = Kind.TORRENT, torrentFile = "/x.torrent", target = null))
        assertFalse(EntryAction.COPY_LINK in a)
        assertFalse(EntryAction.REDOWNLOAD_OPTIONS in a)
        assertTrue(EntryAction.OPEN_FOLDER in a)
    }
}
