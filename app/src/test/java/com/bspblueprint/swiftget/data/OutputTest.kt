package com.bspblueprint.swiftget.data

import org.junit.Assert.assertEquals
import org.junit.Test

class OutputTest {
    @Test
    fun namesPickedFolders() {
        assertEquals("Download/" + Brand.FOLDER, Output.folderLabel(null))
        assertEquals(
            "Internal storage/Movies/New films",
            Output.folderLabel("content://com.android.externalstorage.documents/tree/primary%3AMovies%2FNew%20films"),
        )
        assertEquals("Internal storage", Output.folderLabel("content://com.android.externalstorage.documents/tree/primary%3A"))
        assertEquals("SD card (1A2B-3C4D)/Videos", Output.folderLabel("content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AVideos"))
    }
}
