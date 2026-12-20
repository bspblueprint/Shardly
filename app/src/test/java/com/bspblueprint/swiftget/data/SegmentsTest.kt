package com.bspblueprint.swiftget.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SegmentsTest {
    @Test
    fun plansEqualPartsThatCoverTheFile() {
        val parts = Segments.plan(10_000_000, 8, true)
        assertEquals(8, parts.size)
        assertEquals(0L, parts.first().start)
        assertEquals(9_999_999L, parts.last().end)
        parts.zipWithNext().forEach { (a, b) -> assertEquals(a.end + 1, b.start) }
        assertEquals(10_000_000L, parts.sumOf { it.length })
    }

    @Test
    fun smallFilesAndNoRangesGetFewerParts() {
        assertEquals(1, Segments.plan(100_000, 8, true).size)
        assertEquals(2, Segments.plan(1_100_000, 8, true).size)
        assertEquals(1, Segments.plan(10_000_000, 8, false).size)
        assertEquals(1, Segments.plan(-1, 8, true).size)
    }

    @Test
    fun splitsOnlyBigRemainders() {
        assertNull(Segments.splitPoint(0, 1_000_000))
        assertEquals(5_000_000L, Segments.splitPoint(0, 9_999_999))
    }
}
