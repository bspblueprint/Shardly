package com.bspblueprint.swiftget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    @Test
    fun findsLinksInText() {
        val text = """
            Get it here: https://example.com/files/app.zip.
            Mirror (https://mirror.example.org/a/b/movie.mkv), and a torrent
            magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Ubuntu+ISO
            again https://example.com/files/app.zip
            not a link: ftp://old.example.com/x
        """.trimIndent()
        assertEquals(
            listOf(
                "https://example.com/files/app.zip",
                "https://mirror.example.org/a/b/movie.mkv",
                "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Ubuntu+ISO",
            ),
            Links.find(text),
        )
    }

    @Test
    fun keepsBracketsThatBelongToTheLink() {
        assertEquals(listOf("https://en.wikipedia.org/wiki/Foo_(bar)"), Links.find("see https://en.wikipedia.org/wiki/Foo_(bar)."))
    }

    @Test
    fun validChecksSchemeAndHost() {
        assertTrue(Links.valid("https://a.com/x"))
        assertTrue(Links.valid("http://a.com"))
        assertFalse(Links.valid("ftp://a.com/x"))
        assertFalse(Links.valid("hello"))
        assertFalse(Links.valid("magnet:?dn=nothing"))
    }

    @Test
    fun namesFiles() {
        assertEquals("my file.zip", Links.fileName("https://x.com/dl/my%20file.zip?token=1"))
        assertEquals("report.pdf", Links.fileName("https://x.com/get?id=3", "attachment; filename=\"report.pdf\""))
        assertEquals("naïve.txt", Links.fileName("https://x.com/get", "attachment; filename=x.txt; filename*=UTF-8''na%C3%AFve.txt"))
        assertEquals("download.pdf", Links.fileName("https://x.com/", null, "application/pdf"))
        assertEquals("get.mp4", Links.fileName("https://x.com/get", null, "video/mp4"))
        assertEquals("a_b.zip", Links.sanitize("../a:b.zip"))
    }

    @Test
    fun magnetName() {
        assertEquals("Ubuntu ISO", Links.magnetName("magnet:?xt=urn:btih:abc&dn=Ubuntu+ISO"))
    }

    @Test
    fun sameTorrentInTwoLinksIsRecognised() {
        val hex = "0123456789abcdef0123456789abcdef01234567"
        assertEquals(listOf(hex), Links.magnetHashes("magnet:?xt=urn:btih:${hex.uppercase()}&dn=a"))
        // The same hash written in base32.
        assertEquals(listOf(hex), Links.magnetHashes("magnet:?xt=urn:btih:AERUKZ4JVPG66AJDIVTYTK6N54ASGRLH"))
        val v2 = "a".repeat(64)
        assertEquals(listOf(hex, "a".repeat(40)), Links.magnetHashes("magnet:?xt=urn:btih:$hex&xt=urn:btmh:1220$v2"))
        assertEquals(emptyList<String>(), Links.magnetHashes("https://a.com/x"))
    }

    @Test
    fun aNewerMagnetKeepsTheOlderTrackers() {
        val hex = "0123456789abcdef0123456789abcdef01234567"
        val old = "magnet:?xt=urn:btih:$hex&dn=Old&tr=http%3A%2F%2Fa.example%2Fannounce&tr=udp%3A%2F%2Fb.example%3A80"
        val new = "magnet:?xt=urn:btih:${hex.uppercase()}&dn=New&tr=udp://b.example:80&tr=udp://c.example:80"
        val merged = Links.mergeMagnets(new, old)
        assertEquals(listOf("udp://b.example:80", "udp://c.example:80", "http://a.example/announce"), Links.magnetTrackers(merged))
        assertEquals("New", Links.magnetName(merged))
        assertEquals(listOf(hex), Links.magnetHashes(merged))
        assertEquals(new, Links.mergeMagnets(new, "My file.torrent name"))
    }

    @Test
    fun uniqueNames() {
        val taken = setOf("a.zip", "a (2).zip")
        assertEquals("a (3).zip", Links.unique("a.zip") { it in taken })
        assertEquals("b.zip", Links.unique("b.zip") { it in taken })
    }

    @Test
    fun sortsFilesIntoTypeFolders() {
        assertEquals("Videos", Links.category("film.mkv", null))
        assertEquals("Music", Links.category("song", "audio/mpeg"))
        assertEquals("Apps", Links.category("game.apk", null))
        assertEquals("Archives", Links.category("backup.tar.gz", null))
        assertEquals("Documents", Links.category("notes.pdf", null))
        assertEquals("Images", Links.category("photo.JPG", null))
        assertEquals("Other", Links.category("firmware.bin", null))
    }

    @Test
    fun splitsNameAndExtension() {
        assertEquals("movie.final" to "mp4", Links.splitName("movie.final.mp4"))
        assertEquals("README" to "", Links.splitName("README"))
        assertEquals(".bashrc" to "", Links.splitName(".bashrc"))
    }
}
