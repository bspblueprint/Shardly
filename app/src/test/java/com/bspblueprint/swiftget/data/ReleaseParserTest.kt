package com.bspblueprint.swiftget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseParserTest {
    @Test
    fun readsTheNewestRelease() {
        val json = """
            {"tag_name":"v1.0.14","body":"Faster parts\n\nsigning: fixed\ncertificate SHA-256: ab",
             "assets":[{"id":77,"name":"SwiftGet-1.0.14.apk","size":1234,
               "browser_download_url":"https://github.com/bspblueprint/SwiftGet/releases/download/v1.0.14/SwiftGet-1.0.14.apk"}]}
        """.trimIndent()
        val r = ReleaseParser.latest(json)!!
        assertEquals(14, r.versionCode)
        assertEquals("1.0.14", r.versionName)
        assertEquals(77L, r.assetId)
        assertEquals("Faster parts", r.notes)
        assertTrue(r.fixedKey)
        assertTrue(r.downloadUrl.endsWith(".apk"))
    }

    @Test
    fun noApkMeansNoRelease() {
        assertNull(ReleaseParser.latest("""{"tag_name":"v1.0.3","assets":[]}"""))
    }
}
