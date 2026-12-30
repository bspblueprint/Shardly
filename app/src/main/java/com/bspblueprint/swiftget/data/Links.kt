package com.bspblueprint.swiftget.data

import java.net.URI
import java.net.URLDecoder

/** Finding links in text, and naming files. Plain Kotlin, so it is unit tested on the JVM. */
object Links {
    private val linkRegex = Regex("""(?i)\b(?:https?://[^\s<>"'`]+|magnet:\?[^\s<>"'`]+)""")

    /** Every http(s) and magnet link in [text], in order, without repeats. */
    fun find(text: String): List<String> =
        linkRegex.findAll(text).map { clean(it.value) }.filter { valid(it) }.distinct().toList()

    /** Drops punctuation that usually ends a sentence, not a link: "see https://x.com/a.zip)." */
    private fun clean(raw: String): String {
        var s = raw
        while (s.isNotEmpty() && s.last() in ".,;:!?)]}>'\"") {
            // Keep a closing bracket when the link itself opened one, as in Wikipedia links.
            val c = s.last()
            if (c == ')' && s.count { it == '(' } >= s.count { it == ')' }) break
            if (c == ']' && s.count { it == '[' } >= s.count { it == ']' }) break
            s = s.dropLast(1)
        }
        return s
    }

    fun isMagnet(s: String) = s.trim().startsWith("magnet:?", ignoreCase = true)

    fun valid(s: String): Boolean {
        val t = s.trim()
        if (isMagnet(t)) return Regex("(?i)xt=urn:bt(i|m)h:").containsMatchIn(t)
        return runCatching {
            val u = URI(t)
            (u.scheme.equals("http", true) || u.scheme.equals("https", true)) && !u.host.isNullOrBlank()
        }.getOrDefault(false)
    }

    /** The torrent's display name from a magnet link (dn=), if it has one. */
    fun magnetName(magnet: String): String? =
        magnet.substringAfter('?', "").split('&').firstOrNull { it.startsWith("dn=", true) }
            ?.substring(3)?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }?.takeIf { it.isNotBlank() }

    private fun params(magnet: String): List<String> = magnet.trim().substringAfter('?', "").split('&').filter { it.isNotBlank() }

    private fun values(magnet: String, key: String): List<String> = params(magnet)
        .filter { it.substringBefore('=').substringBefore('.').equals(key, true) }
        .map { decode(it.substringAfter('=', "")) }.filter { it.isNotBlank() }

    /** The tracker addresses (tr=) in a magnet link. */
    fun magnetTrackers(magnet: String): List<String> = if (isMagnet(magnet)) values(magnet, "tr").distinct() else emptyList()

    /** The web addresses that also serve the files (ws=). */
    fun magnetWebSeeds(magnet: String): List<String> = if (isMagnet(magnet)) values(magnet, "ws").distinct() else emptyList()

    /**
     * Which torrent a magnet link is for, as 40 hex characters, so two links for the same
     * torrent are seen as one. Hybrid torrents have two (the second is cut to 40).
     */
    fun magnetHashes(magnet: String): List<String> {
        if (!isMagnet(magnet)) return emptyList()
        return values(magnet, "xt").mapNotNull { xt ->
            val v = xt.substringAfterLast(':')
            when {
                xt.startsWith("urn:btih:", true) && v.length == 40 && v.all { it.isHex() } -> v.lowercase()
                xt.startsWith("urn:btih:", true) && v.length == 32 -> base32ToHex(v)
                xt.startsWith("urn:btmh:", true) && v.length == 68 && v.startsWith("1220") && v.all { it.isHex() } -> v.substring(4, 44).lowercase()
                else -> null
            }
        }.distinct()
    }

    private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    private fun base32ToHex(s: String): String? {
        var bits = 0
        var count = 0
        val out = StringBuilder()
        for (c in s.uppercase()) {
            val v = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".indexOf(c)
            if (v < 0) return null
            bits = ((bits shl 5) or v) and 0xFFFF
            count += 5
            while (count >= 8) {
                count -= 8
                out.append(((bits shr count) and 0xFF).toString(16).padStart(2, '0'))
            }
        }
        return out.toString()
    }

    /** The [newer] magnet link, with any trackers, web seeds and peers only the [older] one had. */
    fun mergeMagnets(newer: String, older: String): String {
        if (!isMagnet(older)) return newer.trim()
        val have = params(newer).map { decode(it) }.toSet()
        val keys = setOf("tr", "ws", "x.pe", "dn", "xt")
        val newerKeys = params(newer).map { it.substringBefore('=').lowercase() }.toSet()
        val extra = params(older).filter {
            val key = it.substringBefore('=').lowercase()
            val base = if (key == "x.pe") key else key.substringBefore('.')
            when {
                base !in keys -> false
                // One name and one kind of hash are enough; the newer link's win.
                base == "dn" -> "dn" !in newerKeys
                base == "xt" -> magnetHashes("magnet:?$it").none { h -> h in magnetHashes(newer) }
                else -> decode(it) !in have
            }
        }
        return (listOf(newer.trim()) + extra).joinToString("&")
    }

    private fun decode(s: String) = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s).replace("%2B", "+")

    /**
     * The file name to save as: the server's Content-Disposition name first, then the last part
     * of the link's path, then "download". Adds an extension from the content type if missing.
     */
    fun fileName(url: String, contentDisposition: String? = null, mimeType: String? = null): String {
        val fromHeader = contentDisposition?.let { dispositionName(it) }
        val fromUrl = runCatching { URI(url).rawPath }.getOrNull()
            ?.substringAfterLast('/')?.let { decode(it) }?.takeIf { it.isNotBlank() }
        var name = sanitize(fromHeader ?: fromUrl ?: "download")
        if (!name.contains('.') || name.endsWith('.')) {
            extensionFor(mimeType)?.let { name = name.trimEnd('.') + "." + it }
        }
        return name
    }

    /** filename*=UTF-8''na%20me.zip wins over filename="name.zip". */
    fun dispositionName(header: String): String? {
        val star = Regex("""(?i)filename\*\s*=\s*([^;]+)""").find(header)?.groupValues?.get(1)?.trim()
        if (star != null) {
            val value = star.trim('"').substringAfter("''", star.trim('"'))
            decode(value).takeIf { it.isNotBlank() }?.let { return it }
        }
        val plain = Regex("""(?i)filename\s*=\s*("([^"]*)"|[^;]+)""").find(header)
        return (plain?.groupValues?.get(2)?.takeIf { it.isNotEmpty() } ?: plain?.groupValues?.get(1))
            ?.trim()?.trim('"')?.takeIf { it.isNotBlank() }
    }

    /** Removes characters that file systems refuse, and folder parts. */
    fun sanitize(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base.replace(Regex("""[\u0000-\u001f<>:"|?*]"""), "_").trim().trim('.').trim()
        val safe = cleaned.ifBlank { "download" }
        return if (safe.length > 120) {
            val ext = safe.substringAfterLast('.', "").takeIf { it.length in 1..10 }
            if (ext != null) safe.take(119 - ext.length) + "." + ext else safe.take(120)
        } else safe
    }

    fun extensionFor(mime: String?): String? = when (mime?.substringBefore(';')?.trim()?.lowercase()) {
        "application/zip" -> "zip"
        "application/pdf" -> "pdf"
        "application/vnd.android.package-archive" -> "apk"
        "application/x-bittorrent" -> "torrent"
        "application/x-7z-compressed" -> "7z"
        "application/x-rar-compressed", "application/vnd.rar" -> "rar"
        "application/gzip", "application/x-gzip" -> "gz"
        "application/x-tar" -> "tar"
        "application/json" -> "json"
        "text/plain" -> "txt"
        "text/html" -> "html"
        "text/csv" -> "csv"
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "audio/mpeg" -> "mp3"
        "audio/mp4" -> "m4a"
        "video/mp4" -> "mp4"
        "video/x-matroska" -> "mkv"
        "video/webm" -> "webm"
        "application/x-iso9660-image" -> "iso"
        else -> null
    }

    /** The type folder a file goes in, inside Download/Shardly. */
    fun category(name: String, mime: String?): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        val m = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when {
            ext == "apk" || ext == "apks" || ext == "xapk" || m == "application/vnd.android.package-archive" -> "Apps"
            ext in setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "3gp", "flv", "wmv", "ts", "mpg", "mpeg") || m.startsWith("video/") -> "Videos"
            ext in setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma", "amr") || m.startsWith("audio/") -> "Music"
            ext in setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "bmp", "svg") || m.startsWith("image/") -> "Images"
            ext in setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "iso", "img") -> "Archives"
            ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "txt", "csv", "epub", "rtf", "md", "json", "xml", "html", "htm") || m.startsWith("text/") -> "Documents"
            ext == "torrent" -> "Torrents"
            else -> "Other"
        }
    }

    /** Splits "movie.final.mp4" into ("movie.final", "mp4"). */
    fun splitName(name: String): Pair<String, String> {
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && name.length - dot - 1 in 1..10) name.substring(0, dot) to name.substring(dot + 1) else name to ""
    }

    /** Gives "name (2).ext" style names when [taken] says a name is in use. */
    fun unique(name: String, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 }
        val stem = if (dot != null) name.substring(0, dot) else name
        val ext = if (dot != null) name.substring(dot) else ""
        var i = 2
        while (taken("$stem ($i)$ext")) i++
        return "$stem ($i)$ext"
    }
}
