package com.bspblueprint.swiftget.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/**
 * Where finished files go. On Android 10 and newer, the public Download/SwiftGet folder through
 * Android's media store (no storage permission needed); a file stays hidden from other apps
 * until it is complete. On Android 8 and 9, the app's own Download folder.
 */
class Output(private val context: Context) {
    private val resolver get() = context.contentResolver

    data class Target(val target: String, val name: String, val shownPath: String)

    private val legacyDir: File
        get() = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "SwiftGet").apply { mkdirs() }

    /** Makes an empty file to download into. [subFolder] is a folder inside Download/SwiftGet. */
    fun create(name: String, mime: String?, subFolder: String? = null): Target {
        val folder = "SwiftGet" + (subFolder?.let { "/" + it.trim('/') } ?: "")
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime ?: guessMime(name))
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + folder)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Android couldn't make the file in Download/$folder")
            // Android renames the file if the name is taken, so read the name it chose.
            val real = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: name
            return Target(uri.toString(), real, "Download/$folder/$real")
        }
        val dir = if (subFolder != null) File(legacyDir, subFolder).apply { mkdirs() } else legacyDir
        val unique = Links.unique(name) { File(dir, it).exists() }
        val f = File(dir, unique)
        f.createNewFile()
        return Target(f.absolutePath, unique, f.absolutePath)
    }

    /** Opens the file for writing at any position. Several parts write to it at once. */
    fun open(target: String): Channel {
        return if (target.startsWith("content://")) {
            val pfd = resolver.openFileDescriptor(Uri.parse(target), "rw")
                ?: throw IOException("The file in Download was removed")
            val stream = java.io.FileOutputStream(pfd.fileDescriptor)
            Channel(stream.channel) { stream.close(); pfd.close() }
        } else {
            val raf = RandomAccessFile(File(target), "rw")
            Channel(raf.channel) { raf.close() }
        }
    }

    class Channel(val channel: FileChannel, private val onClose: () -> Unit) : AutoCloseable {
        override fun close() { runCatching { channel.force(false) }; runCatching { onClose() } }
    }

    /** Empties the file, for a download that has to start over. */
    fun truncate(target: String) {
        open(target).use { it.channel.truncate(0) }
    }

    /** Shows the finished file to other apps (gallery, file manager). */
    fun publish(target: String, size: Long) {
        if (target.startsWith("content://") && Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
                if (size >= 0) put(MediaStore.MediaColumns.SIZE, size)
            }
            runCatching { resolver.update(Uri.parse(target), values, null, null) }
        }
    }

    fun exists(target: String?): Boolean {
        target ?: return false
        return if (target.startsWith("content://")) runCatching {
            resolver.query(Uri.parse(target), arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count > 0 } ?: false
        }.getOrDefault(false) else File(target).exists()
    }

    fun delete(target: String?) {
        target ?: return
        if (target.startsWith("content://")) runCatching { resolver.delete(Uri.parse(target), null, null) }
        else runCatching { File(target).delete() }
    }

    /** Copies a finished torrent file into Download/SwiftGet/<folder>. Returns where it went. */
    fun export(file: File, relativeFolder: String?): String {
        if (Build.VERSION.SDK_INT < 29) return file.absolutePath
        val t = create(file.name, guessMime(file.name), relativeFolder)
        open(t.target).use { out ->
            file.inputStream().channel.use { input ->
                var pos = 0L
                val size = input.size()
                while (pos < size) pos += input.transferTo(pos, size - pos, out.channel)
            }
        }
        publish(t.target, file.length())
        return t.target
    }

    /** A content address another app can open. */
    fun shareUri(target: String): Uri =
        if (target.startsWith("content://")) Uri.parse(target)
        else FileProvider.getUriForFile(context, context.packageName + ".files", File(target))

    fun openIntent(target: String, mime: String?): Intent =
        Intent(Intent.ACTION_VIEW).setDataAndType(shareUri(target), mime ?: guessMime(target))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    fun shareIntent(target: String, mime: String?): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType(mime ?: guessMime(target))
                .putExtra(Intent.EXTRA_STREAM, shareUri(target))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            null,
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    companion object {
        fun guessMime(name: String): String {
            val ext = name.substringAfterLast('.', "").lowercase()
            return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }
}
