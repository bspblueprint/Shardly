package com.bspblueprint.swiftget.data

/**
 * Reads the few parts of Android's native crash record (a "tombstone", in protobuf form) that
 * say where the app died: the signal and the crashing thread's chain of calls. The rest of the
 * record (memory, logs, open files) is left out, so nothing personal goes into a report.
 */
object Tombstone {
    fun summary(bytes: ByteArray): String = runCatching {
        val top = fields(bytes)
        val out = StringBuilder()
        val tid = top.number(6)
        top.message(10)?.let { s ->
            out.append("Signal ").append(s.number(1)).append(' ').append(s.text(2)).append(' ').append(s.text(4))
            if (s.number(8) != 0L) out.append(" at 0x").append(java.lang.Long.toHexString(s.number(9)))
            out.append('\n')
        }
        top.text(14).takeIf { it.isNotBlank() }?.let { out.append("Abort message: ").append(it.take(500)).append('\n') }
        // Threads are a map: each entry is (1: thread id, 2: the thread).
        val thread = top.filter { it.number == 16 }.mapNotNull { it.bytes?.let(::fields) }
            .firstOrNull { it.number(1) == tid }?.message(2)
        if (thread != null) {
            out.append("Thread ").append(thread.text(2)).append('\n')
            thread.filter { it.number == 4 }.mapNotNull { it.bytes?.let(::fields) }.take(40).forEachIndexed { i, f ->
                out.append('#').append(i).append(' ').append(f.text(6).substringAfterLast('/'))
                    .append(" 0x").append(java.lang.Long.toHexString(f.number(1)))
                f.text(4).takeIf { it.isNotBlank() }?.let { out.append(' ').append(it.take(200)) }
                out.append('\n')
            }
        }
        out.toString()
    }.getOrDefault("")

    private class Field(val number: Int, val value: Long, val bytes: ByteArray?)

    private fun List<Field>.number(n: Int): Long = lastOrNull { it.number == n }?.value ?: 0L
    private fun List<Field>.text(n: Int): String = lastOrNull { it.number == n }?.bytes?.toString(Charsets.UTF_8).orEmpty()
    private fun List<Field>.message(n: Int): List<Field>? = lastOrNull { it.number == n }?.bytes?.let(::fields)

    /** One level of protobuf: numbered values that are either a number or a run of bytes. */
    private fun fields(b: ByteArray): List<Field> {
        val out = ArrayList<Field>()
        var i = 0
        fun varint(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                val x = b[i++].toInt()
                v = v or ((x and 0x7f).toLong() shl shift)
                if (x and 0x80 == 0) return v
                shift += 7
            }
        }
        while (i < b.size) {
            val key = varint()
            val number = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> out.add(Field(number, varint(), null))
                1 -> i += 8
                2 -> {
                    val n = varint().toInt()
                    out.add(Field(number, 0L, b.copyOfRange(i, i + n)))
                    i += n
                }
                5 -> i += 4
                else -> return out
            }
        }
        return out
    }
}
