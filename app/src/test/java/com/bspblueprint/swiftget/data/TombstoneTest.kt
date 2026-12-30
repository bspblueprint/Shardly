package com.bspblueprint.swiftget.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

class TombstoneTest {
    private fun ByteArrayOutputStream.varint(v: Long) {
        var x = v
        while (x and 0x7f.toLong().inv() != 0L) {
            write(((x and 0x7f) or 0x80).toInt())
            x = x ushr 7
        }
        write(x.toInt())
    }

    private fun message(vararg fields: Pair<Int, Any>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((number, value) in fields) {
            val bytes = when (value) {
                is String -> value.toByteArray()
                is ByteArray -> value
                else -> null
            }
            out.varint((number shl 3 or (if (bytes == null) 0 else 2)).toLong())
            if (bytes == null) out.varint((value as Number).toLong()) else { out.varint(bytes.size.toLong()); out.write(bytes) }
        }
        return out.toByteArray()
    }

    @Test
    fun keepsTheSignalAndTheCrashingThreadsCalls() {
        val signal = message(1 to 11, 2 to "SIGSEGV", 4 to "SEGV_MAPERR", 8 to 1, 9 to 0x10L)
        val frame = message(1 to 0x4a2f0L, 4 to "libtorrent::hash", 6 to "/data/app/x/lib/arm64/libtorrent4j.so")
        val crashed = message(1 to 42, 2 to "disk", 4 to frame)
        val other = message(1 to 7, 2 to "other", 4 to message(1 to 1L, 6 to "libc.so"))
        val tombstone = message(
            6 to 42, 10 to signal,
            16 to message(1 to 7, 2 to other), 16 to message(1 to 42, 2 to crashed),
            18 to "private log lines",
        )
        assertEquals(
            "Signal 11 SIGSEGV SEGV_MAPERR at 0x10\nThread disk\n#0 libtorrent4j.so 0x4a2f0 libtorrent::hash\n",
            Tombstone.summary(tombstone),
        )
    }

    @Test
    fun junkGivesNothing() = assertEquals("", Tombstone.summary(byteArrayOf(-1, -1, -1)))
}
