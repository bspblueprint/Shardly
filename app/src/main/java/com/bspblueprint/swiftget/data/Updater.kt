package com.bspblueprint.swiftget.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The repository the app's own builds are published to, as GitHub Releases. It was
 * bspblueprint/SwiftGet; GitHub sends requests for the old name on to the renamed repository,
 * so builds that still use the old name keep finding updates.
 */
const val UPDATE_REPO = "bspblueprint/Shardly"

/** One published build: its version, notes and APK file on GitHub. */
data class ReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val notes: String,
    val assetId: Long,
    val assetName: String,
    val downloadUrl: String,
    val size: Long,
    /** False when the build was signed with a throwaway key (no KEYSTORE secrets in the repository). */
    val fixedKey: Boolean,
)

/** Reads GitHub Releases' answers (kept apart from the network so it can be tested). */
object ReleaseParser {
    private val json = Json { ignoreUnknownKeys = true }
    private fun JsonElement?.o(k: String) = (this as? JsonObject)?.get(k)?.takeIf { it !is JsonNull }
    private fun JsonElement?.s() = (this as? JsonPrimitive)?.content

    /** "v1.0.12" → 12. */
    fun buildNumber(tag: String): Int? = Regex("(\\d+)$").find(tag.trim())?.groupValues?.get(1)?.toIntOrNull()

    fun latest(text: String): ReleaseInfo? {
        val r = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return null
        val tag = r.o("tag_name").s() ?: return null
        val code = buildNumber(tag) ?: return null
        val apk = (r.o("assets") as? JsonArray).orEmpty().firstOrNull { it.o("name").s()?.endsWith(".apk", true) == true } ?: return null
        val body = r.o("body").s().orEmpty()
        return ReleaseInfo(
            versionCode = code,
            versionName = tag.removePrefix("v"),
            notes = body.lines().filterNot { it.startsWith("signing:", true) || it.startsWith("certificate", true) }.joinToString("\n").trim(),
            assetId = (apk.o("id") as? JsonPrimitive)?.longOrNull ?: return null,
            assetName = apk.o("name").s().orEmpty(),
            downloadUrl = apk.o("browser_download_url").s().orEmpty(),
            size = (apk.o("size") as? JsonPrimitive)?.longOrNull ?: 0L,
            fixedKey = body.lines().any { it.trim().equals("signing: fixed", true) },
        )
    }
}

/** What the update card shows. The token itself never leaves this class. */
data class UpdateStatus(
    val hasToken: Boolean = false,
    val maskedToken: String = "",
    val lastCheckAt: Long = 0L,
)

/**
 * Finds, downloads and hands the newest Shardly build to Android's installer. While the
 * repository is public no sign-in is needed. If it is made private, paste a read-only GitHub
 * token in Settings › App updates; it is kept encrypted on the phone and sent only to
 * api.github.com. Android asks the user to confirm every install.
 */
class Updater(private val context: Context, base: OkHttpClient = OkHttpClient()) {
    private val http = base.newBuilder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val file = File(context.filesDir, "update.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Serializable
    private data class Blob(val token: String? = null, val lastCheckAt: Long = 0L)

    private fun load(): Blob = runCatching { json.decodeFromString<Blob>(file.readText()) }.getOrDefault(Blob())

    @Synchronized
    private fun edit(change: (Blob) -> Blob) = file.writeText(json.encodeToString(change(load())))

    private fun token(): String? = Vault.decrypt(load().token)

    fun status(): UpdateStatus {
        val b = load()
        val t = Vault.decrypt(b.token)
        return UpdateStatus(t != null, t?.let { "…" + it.takeLast(4) }.orEmpty(), b.lastCheckAt)
    }

    fun saveToken(token: String) = edit { it.copy(token = Vault.encrypt(token.trim())) }
    fun clearToken() = edit { it.copy(token = null) }

    fun installedVersion(): Int = runCatching {
        PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0)).toInt()
    }.getOrDefault(0)

    private fun request(url: String, accept: String): Request {
        val b = Request.Builder().url(url)
            .header("Accept", accept)
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "${Brand.NAME}-Android")
        token()?.let { b.header("Authorization", "Bearer $it") }
        return b.build()
    }

    /** The newest published build. */
    suspend fun latest(): ReleaseInfo = withContext(Dispatchers.IO) {
        http.newCall(request("https://api.github.com/repos/$UPDATE_REPO/releases/latest", "application/vnd.github+json")).execute().use { r ->
            val body = r.body?.string().orEmpty()
            edit { it.copy(lastCheckAt = System.currentTimeMillis()) }
            when (r.code) {
                200 -> ReleaseParser.latest(body) ?: throw IOException("The newest release on GitHub has no app file yet")
                401 -> throw IOException("GitHub didn't accept the token. It may have expired; paste a new one.")
                403 -> throw IOException("GitHub is limiting checks for now. Try again in an hour.")
                404 -> throw IOException(
                    if (token() == null) "GitHub can't show ${Brand.NAME}'s releases. If the repository is private, add a read-only token below."
                    else "The token can't see ${Brand.NAME}'s releases. Give it read access to Contents for that repository."
                )
                else -> throw IOException("GitHub answered ${r.code}. Try again later.")
            }
        }
    }

    /**
     * Downloads the build's APK into the app's cache. With a token it goes through the API
     * (OkHttp drops the token when GitHub redirects to its file servers); without one it uses
     * the public download link.
     */
    suspend fun download(info: ReleaseInfo, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, "${Brand.NAME}-${info.versionName}.apk")
        val req = if (token() != null || info.downloadUrl.isBlank())
            request("https://api.github.com/repos/$UPDATE_REPO/releases/assets/${info.assetId}", "application/octet-stream")
        else Request.Builder().url(info.downloadUrl).header("User-Agent", "${Brand.NAME}-Android").build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("The download stopped (GitHub answered ${r.code})")
            val body = r.body ?: throw IOException("The download was empty")
            val total = body.contentLength().takeIf { it > 0 } ?: info.size
            body.byteStream().use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        out
    }

    /** True when the downloaded APK is signed with the same key as the app on this phone. */
    fun sameKey(apk: File): Boolean? = runCatching {
        val pm = context.packageManager
        val mine = signatures(pm.getPackageInfo(context.packageName, signingFlag()))
        val theirs = signatures(pm.getPackageArchiveInfo(apk.path, signingFlag()) ?: return null)
        if (mine.isEmpty() || theirs.isEmpty()) null else mine == theirs
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun signingFlag() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun signatures(p: PackageInfo): Set<String> =
        (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures).orEmpty().map { it.toCharsString() }.toSet()

    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun allowInstallsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun installIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", apk)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** Encrypts small secrets with a key that never leaves the phone's Android Keystore. */
object Vault {
    private const val ALIAS = "swiftget-vault"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val data = c.iv + c.doFinal(plain.toByteArray())
        return Base64.encodeToString(data, Base64.NO_WRAP)
    }

    fun decrypt(blob: String?): String? {
        blob ?: return null
        return runCatching {
            val data = Base64.decode(blob, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
            String(c.doFinal(data, 12, data.size - 12))
        }.getOrNull()
    }
}
