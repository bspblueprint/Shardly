package com.bspblueprint.swiftget.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/**
 * Where downloads go. App data (the download list, settings, .torrent copies, torrent pieces
 * still being fetched) stays in the app's own storage. Downloaded files go to their own folder:
 *
 * - By default Download/Shardly, sorted into Videos, Music, Images, Documents, Apps, Archives,
 *   Torrents and Other (Android 10+, through the media store, no storage permission needed).
 *   A file stays hidden from other apps until it is complete.
 * - Or a folder the user picked with Android's folder picker, in Settings or per download.
 * - On Android 8 and 9, the app's own Download folder.
 */
class Output(private val context: Context) {
    private val resolver get() = context.contentResolver

    data class Target(val target: String, val name: String, val shownPath: String)

    private val legacyDir: File
        get() = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, Brand.FOLDER).apply { mkdirs() }

    /**
     * Makes an empty file to download into. [folder] is a picked folder's address, or null for
     * Download/Shardly. [subFolder] is a folder inside it, such as "Videos".
     */
    fun create(name: String, mime: String?, folder: String? = null, subFolder: String? = null, hidden: Boolean = false): Target {
        val wanted = if (hidden && !name.startsWith(".")) ".$name" else name
        if (folder != null) return createInTree(Uri.parse(folder), wanted, subFolder)
        val path = Brand.FOLDER + (subFolder?.let { "/" + it.trim('/') } ?: "")
        if (Build.VERSION.SDK_INT >= 29) {
            // Android refuses some file types here (subtitles from a film torrent, for one); as a
            // plain file it takes them, and the name keeps its ending.
            val uri = insertDownload(wanted, mime, path)
                ?: insertDownload(wanted, "application/octet-stream", path)
                ?: (if (wanted != name) insertDownload(name, "application/octet-stream", path) else null) // the phone refused a hidden name
                ?: throw IOException("Android couldn't make the file in Download/$path")
            // Android renames the file if the name is taken, so read the name it chose.
            val real = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: wanted
            return Target(uri.toString(), real, "Download/$path/$real")
        }
        val dir = if (subFolder != null) File(legacyDir, subFolder).apply { mkdirs() } else legacyDir
        val unique = Links.unique(wanted) { File(dir, it).exists() }
        val f = File(dir, unique)
        f.createNewFile()
        return Target(f.absolutePath, unique, f.absolutePath)
    }

    private fun insertDownload(name: String, mime: String?, path: String): Uri? = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime ?: guessMime(name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + path)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    }.getOrNull()

    /** A file in a folder the user picked, through Android's documents system. */
    private fun createInTree(tree: Uri, name: String, subFolder: String?): Target {
        val parentId = ensureDirs(tree, subFolder)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        val unique = Links.unique(name) { childId(tree, parentId, it) != null }
        // A plain type keeps the name exactly as given (no extension added).
        val doc = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", unique)
            ?: throw IOException("Android couldn't make the file in ${folderLabel(tree.toString())}")
        val real = resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: unique
        val shown = folderLabel(tree.toString()) + (subFolder?.let { "/" + it.trim('/') } ?: "") + "/" + real
        return Target(doc.toString(), real, shown)
    }

    /** Finds or makes the folders in [path] inside [tree]. Returns the last folder's id. */
    private fun ensureDirs(tree: Uri, path: String?): String {
        var id = DocumentsContract.getTreeDocumentId(tree)
        path?.split('/')?.filter { it.isNotBlank() }?.forEach { seg ->
            id = childId(tree, id, seg, dirOnly = true) ?: run {
                val made = DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id), DocumentsContract.Document.MIME_TYPE_DIR, seg)
                    ?: throw IOException("Android couldn't make the folder $seg")
                DocumentsContract.getDocumentId(made)
            }
        }
        return id
    }

    private fun childId(tree: Uri, parentId: String, name: String, dirOnly: Boolean = false): String? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        return runCatching {
            resolver.query(children, cols, null, null, null)?.use { c ->
                var found: String? = null
                while (found == null && c.moveToNext()) {
                    if (c.getString(1) == name && (!dirOnly || c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)) found = c.getString(0)
                }
                found
            }
        }.getOrNull()
    }

    /** True when Shardly can still write to a folder the user picked earlier. */
    fun canWrite(folder: String): Boolean =
        resolver.persistedUriPermissions.any { it.uri.toString() == folder && it.isWritePermission }

    /** Opens the file for writing at any position. Several parts write to it at once. */
    fun open(target: String): Channel {
        return if (target.startsWith("content://")) {
            val pfd = resolver.openFileDescriptor(Uri.parse(target), "rw")
                ?: throw IOException("The file was removed")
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

    private fun isDocument(target: String) =
        target.startsWith("content://") && runCatching { DocumentsContract.isDocumentUri(context, Uri.parse(target)) }.getOrDefault(false)

    /** Shows the finished file to other apps (gallery, file manager). */
    fun publish(target: String, size: Long) {
        if (target.startsWith("content://") && !isDocument(target) && Build.VERSION.SDK_INT >= 29) {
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
            resolver.query(Uri.parse(target), null, null, null, null)?.use { it.count > 0 } ?: false
        }.getOrDefault(false) else File(target).exists()
    }

    fun delete(target: String?) {
        target ?: return
        when {
            isDocument(target) -> runCatching { DocumentsContract.deleteDocument(resolver, Uri.parse(target)) }
            target.startsWith("content://") -> runCatching { resolver.delete(Uri.parse(target), null, null) }
            else -> runCatching { File(target).delete() }
        }
    }

    /**
     * Copies a finished torrent file out of the app's storage into [folder] (or
     * Download/Shardly) under [relativeFolder]. Returns where it went.
     */
    fun export(file: File, relativeFolder: String?, folder: String? = null): Target {
        if (folder == null && Build.VERSION.SDK_INT < 29) return Target(file.absolutePath, file.name, file.absolutePath)
        val t = create(file.name, guessMime(file.name), folder, relativeFolder)
        open(t.target).use { out ->
            file.inputStream().channel.use { input ->
                var pos = 0L
                val size = input.size()
                while (pos < size) pos += input.transferTo(pos, size - pos, out.channel)
            }
        }
        publish(t.target, file.length())
        return t
    }

    /** Renames a finished file in place. Returns where it is now. */
    fun rename(target: String, shownPath: String?, newName: String): Target {
        val parentShown = shownPath?.substringBeforeLast('/', "")?.ifBlank { null }
        return when {
            isDocument(target) -> {
                val uri = DocumentsContract.renameDocument(resolver, Uri.parse(target), newName)
                    ?: throw IOException("Android couldn't rename the file")
                val real = displayName(uri) ?: newName
                Target(uri.toString(), real, listOfNotNull(parentShown, real).joinToString("/"))
            }
            target.startsWith("content://") -> {
                val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
                if (resolver.update(Uri.parse(target), values, null, null) <= 0) throw IOException("Android couldn't rename the file")
                val real = displayName(Uri.parse(target)) ?: newName
                Target(target, real, listOfNotNull(parentShown, real).joinToString("/"))
            }
            else -> {
                val f = File(target)
                val to = File(f.parentFile, Links.unique(newName) { File(f.parentFile, it).exists() })
                if (!f.renameTo(to)) throw IOException("Couldn't rename the file")
                Target(to.absolutePath, to.name, to.absolutePath)
            }
        }
    }

    /** Copies a finished file into a folder the user picked. Returns the copy. */
    fun copyTo(target: String, name: String, mime: String?, folder: String): Target {
        val t = create(name, mime, folder)
        val input = if (target.startsWith("content://")) resolver.openInputStream(Uri.parse(target)) else File(target).inputStream()
        input?.use { inp ->
            resolver.openOutputStream(Uri.parse(t.target), "w")?.use { out -> inp.copyTo(out, 256 * 1024) }
                ?: throw IOException("Couldn't write the copy")
        } ?: run { delete(t.target); throw IOException("Couldn't read the file") }
        return t
    }

    private fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    /**
     * Opens the folder that holds a file in the phone's Files app. Android has no single way to
     * do this, so it tries the Files app's own folder address, then the Downloads screen.
     */
    fun folderIntents(target: String, shownPath: String?): List<Intent> {
        val out = mutableListOf<Intent>()
        val authority = "com.android.externalstorage.documents"
        val parentId: String? = when {
            isDocument(target) -> runCatching { DocumentsContract.getDocumentId(Uri.parse(target)).substringBeforeLast('/') }.getOrNull()
            target.startsWith("content://") -> shownPath?.substringBeforeLast('/', "")?.ifBlank { null }?.let { "primary:$it" }
            else -> null
        }
        if (parentId != null) {
            val uri = DocumentsContract.buildDocumentUri(authority, parentId)
            out += Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            out += Intent(Intent.ACTION_VIEW).setDataAndType(uri, "vnd.android.document/root")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        out += Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return out
    }

    /** Free and total space on the phone's main storage, where downloads are saved. */
    fun storage(): Pair<Long, Long> = runCatching {
        val s = StatFs(Environment.getExternalStorageDirectory().path)
        s.availableBytes to s.totalBytes
    }.getOrDefault(-1L to -1L)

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

        /** "Internal storage/Movies/New" for a picked folder; "Download/Shardly" for none. */
        fun folderLabel(folder: String?): String {
            folder ?: return "Download/${Brand.FOLDER}"
            val id = java.net.URLDecoder.decode(folder.substringAfter("/tree/", folder).substringBefore("/document/"), "UTF-8")
            val volume = id.substringBefore(':')
            val path = id.substringAfter(':', "").trim('/')
            val root = if (volume == "primary") "Internal storage" else "SD card ($volume)"
            return if (path.isEmpty()) root else "$root/$path"
        }
    }
}
