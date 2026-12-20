package com.bspblueprint.swiftget.data

/** How a download is cut into parts. Plain Kotlin, unit tested on the JVM. */
object Segments {
    /** Smallest part worth its own connection. */
    const val MIN_PART = 512L * 1024
    /** A running part is split for an idle connection only if this much of it is left. */
    const val MIN_SPLIT = 2L * 1024 * 1024
    const val MAX_PARTS = 32

    /**
     * Cuts [size] bytes into up to [wanted] equal parts (fewer for small files). An unknown
     * size, or a server without byte ranges, gets one part.
     */
    fun plan(size: Long, wanted: Int, resumable: Boolean): List<Part> {
        if (size <= 0) return listOf(Part(0, if (size == 0L) -1 else Long.MAX_VALUE - 1))
        val n = if (!resumable) 1 else wanted.coerceIn(1, MAX_PARTS).coerceAtMost(maxOf(1, (size / MIN_PART).toInt()))
        val base = size / n
        return (0 until n).map { i ->
            val start = i * base
            val end = if (i == n - 1) size - 1 else start + base - 1
            Part(start, end)
        }
    }

    /**
     * Where to split a running part that is at [pos] and ends at [end], so an idle connection
     * can take the back half. Null when too little is left to be worth it.
     */
    fun splitPoint(pos: Long, end: Long): Long? {
        val left = end - pos + 1
        if (left < MIN_SPLIT) return null
        return pos + left / 2
    }

    /** Bytes still to fetch. */
    fun remaining(parts: List<Part>): Long = parts.sumOf { (it.length - it.done).coerceAtLeast(0) }

    /** Parts that still have bytes to fetch. */
    fun unfinished(parts: List<Part>) = parts.filter { !it.finished }
}
