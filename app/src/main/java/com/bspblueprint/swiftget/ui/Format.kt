package com.bspblueprint.swiftget.ui

import java.text.DecimalFormat

object Format {
    private val one = DecimalFormat("0.0")
    private val two = DecimalFormat("0.00")

    fun bytes(b: Long): String = when {
        b < 0 -> "?"
        b < 1024 -> "$b B"
        b < 1024L * 1024 -> one.format(b / 1024.0) + " KB"
        b < 1024L * 1024 * 1024 -> one.format(b / 1024.0 / 1024) + " MB"
        else -> two.format(b / 1024.0 / 1024 / 1024) + " GB"
    }

    fun speed(bps: Long): String = bytes(bps) + "/s"

    /** "3 min left", "1 h 5 min left". */
    fun eta(remaining: Long, bps: Long): String? {
        if (bps <= 0 || remaining <= 0) return null
        val s = remaining / bps
        return when {
            s < 60 -> "${s}s left"
            s < 3600 -> "${s / 60} min left"
            s < 86400 -> "${s / 3600} h ${(s % 3600) / 60} min left"
            else -> "${s / 86400} days left"
        }
    }

    fun percent(f: Float): String = "${(f * 100).toInt()}%"
}
