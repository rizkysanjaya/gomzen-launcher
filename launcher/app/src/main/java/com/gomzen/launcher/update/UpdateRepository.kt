/*
 * Header Doc:
 * - Purpose: Checks GitHub Releases for newer launcher APK editions (full/lite, including prereleases), downloads verified HTTPS APK payloads into cache/updates/, and builds Android package installer and unknown-sources intents via FileProvider.
 * - Used by: LauncherApp (Koin singleton), in-app updater UI (Settings / update dialog), UpdateRepositoryTest.
 * - Dependencies: com.gomzen.launcher.BuildConfig, androidx.core.content.FileProvider, android.provider.Settings, kotlinx.coroutines, org.json (JSONArray/JSONObject), javax.net.ssl.HttpsURLConnection.
 * - Public entries: ReleaseInfo, UpdateCheckResult (UpdateAvailable, UpToDate, Error), UpdateRepository (optional isFullEdition/currentVersionName/ioDispatcher/httpFetcher/uriProvider test seams; checkForUpdate, downloadApk, canInstallPackages, createUnknownSourcesIntent, createInstallIntent; companion: formatFileSize, compareVersions, isNewerVersion).
 * - Side effects: Performs bounded HTTPS network requests on ioDispatcher (or injected httpFetcher), writes/prunes APK files under Context.cacheDir/updates/, and exposes cached APKs via FileProvider content URIs.
 */
package com.gomzen.launcher.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.gomzen.launcher.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URL
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val downloadUrl: String,
    val assetName: String,
    val assetSizeBytes: Long,
    val htmlUrl: String,
    val isPrerelease: Boolean,
)

sealed class UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult()
    data class UpToDate(val currentVersion: String) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

class UpdateRepository(
    private val context: Context,
    private val isFullEdition: Boolean = BuildConfig.ENABLE_RESTRICTED_SERVICES,
    private val currentVersionName: String = BuildConfig.VERSION_NAME,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val httpFetcher: ((String) -> String)? = null,
    private val uriProvider: (Context, String, File) -> Uri = FileProvider::getUriForFile,
) {

    suspend fun checkForUpdate(): UpdateCheckResult = withContext(ioDispatcher) {
        try {
            val payload = httpFetcher?.invoke(RELEASES_API_URL) ?: fetchReleasesJson(RELEASES_API_URL)
            val releases = JSONArray(payload)
            var bestRelease: ReleaseInfo? = null

            for (i in 0 until releases.length()) {
                val obj = releases.optJSONObject(i) ?: continue
                val candidate = parseRelease(obj) ?: continue
                if (bestRelease == null || compareVersions(candidate.tagName, bestRelease.tagName) > 0) {
                    bestRelease = candidate
                }
            }

            if (bestRelease != null && isNewerVersion(bestRelease.tagName, currentVersionName)) {
                UpdateCheckResult.UpdateAvailable(bestRelease)
            } else {
                UpdateCheckResult.UpToDate(currentVersionName)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val msg = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            UpdateCheckResult.Error(msg)
        }
    }

    suspend fun downloadApk(
        release: ReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<File> = withContext(ioDispatcher) {
        if (!release.downloadUrl.startsWith("https://")) {
            return@withContext Result.failure(
                IllegalArgumentException("Update download URL must use HTTPS"),
            )
        }

        val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME).apply { mkdirs() }
        pruneOldApks(updatesDir)
        val targetFile = File(updatesDir, sanitizeApkFileName(release.assetName))

        var conn: HttpsURLConnection? = null
        try {
            conn = openDownloadConnection(release.downloadUrl)
            val contentLength = conn.contentLengthLong
            if (contentLength > MAX_APK_BYTES) {
                throw IllegalStateException("APK size exceeds 64 MB limit: $contentLength bytes")
            }
            val totalBytes = if (contentLength > 0L) contentLength else release.assetSizeBytes.coerceAtLeast(0L)

            var downloaded = 0L
            var lastReportedBytes = -1L
            var lastProgressNs = 0L
            val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)

            conn.inputStream.use { input ->
                FileOutputStream(targetFile).use { output ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        downloaded += read
                        if (downloaded > MAX_APK_BYTES) {
                            throw IllegalStateException("APK download exceeded 64 MB limit")
                        }
                        output.write(buffer, 0, read)

                        val nowNs = System.nanoTime()
                        val isComplete = totalBytes > 0L && downloaded >= totalBytes
                        if (lastReportedBytes < 0L ||
                            isComplete ||
                            nowNs - lastProgressNs >= PROGRESS_INTERVAL_NS
                        ) {
                            onProgress(downloaded, totalBytes)
                            lastReportedBytes = downloaded
                            lastProgressNs = nowNs
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded <= 0L) {
                throw IllegalStateException("Downloaded APK is empty")
            }
            if (lastReportedBytes != downloaded) {
                onProgress(downloaded, if (totalBytes > 0L) totalBytes else downloaded)
            }
            Result.success(targetFile)
        } catch (ce: CancellationException) {
            deleteQuietly(targetFile)
            throw ce
        } catch (e: Exception) {
            deleteQuietly(targetFile)
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }

    fun canInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun createUnknownSourcesIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun createInstallIntent(apkFile: File): Intent {
        val uri = uriProvider(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun parseRelease(obj: JSONObject): ReleaseInfo? {
        if (obj.optBoolean("draft", false)) return null
        val tagName = obj.optCleanString("tag_name")
        if (tagName.isEmpty()) return null

        val assets = obj.optJSONArray("assets") ?: return null
        val selectedAsset = selectApkAsset(assets) ?: return null

        val versionName = obj.optCleanString("name").ifEmpty { tagName }
        val releaseNotes = obj.optCleanString("body")
        val htmlUrl = obj.optCleanString("html_url")
        val isPrerelease = obj.optBoolean("prerelease", false)

        return ReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            releaseNotes = releaseNotes,
            downloadUrl = selectedAsset.downloadUrl,
            assetName = selectedAsset.name,
            assetSizeBytes = selectedAsset.sizeBytes,
            htmlUrl = htmlUrl,
            isPrerelease = isPrerelease,
        )
    }

    private fun selectApkAsset(assets: JSONArray): ApkAsset? {
        val preferredSuffix = if (isFullEdition) FULL_APK_SUFFIX else LITE_APK_SUFFIX
        var hasAnyEditionAsset = false
        var fallbackAsset: ApkAsset? = null

        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optCleanString("name")
            val lower = name.lowercase(Locale.US)
            if (!lower.endsWith(APK_SUFFIX)) continue

            val downloadUrl = asset.optCleanString("browser_download_url")
            if (!downloadUrl.startsWith("https://")) continue

            val sizeBytes = asset.optLong("size", 0L).coerceAtLeast(0L)
            val parsed = ApkAsset(name = name, downloadUrl = downloadUrl, sizeBytes = sizeBytes)

            if (lower.endsWith(preferredSuffix)) {
                return parsed
            }
            if (lower.endsWith(FULL_APK_SUFFIX) || lower.endsWith(LITE_APK_SUFFIX)) {
                hasAnyEditionAsset = true
            } else if (fallbackAsset == null) {
                fallbackAsset = parsed
            }
        }

        return if (hasAnyEditionAsset) null else fallbackAsset
    }

    private fun fetchReleasesJson(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpsURLConnection).apply {
            connectTimeout = API_TIMEOUT_MS
            readTimeout = API_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("Accept", GITHUB_ACCEPT_HEADER)
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                runCatching { conn.errorStream?.close() }
                throw IllegalStateException("HTTP $code from GitHub releases API")
            }
            val contentLength = conn.contentLengthLong
            if (contentLength > MAX_API_RESPONSE_BYTES) {
                throw IllegalStateException("GitHub releases response too large: $contentLength bytes")
            }
            return conn.inputStream.use { input ->
                readBoundedUtf8(input, MAX_API_RESPONSE_BYTES)
            }
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun openDownloadConnection(initialUrl: String): HttpsURLConnection {
        var currentUrl = URL(initialUrl)
        var hops = 0
        while (true) {
            coroutineContext.ensureActive()
            if (!currentUrl.protocol.equals("https", ignoreCase = true)) {
                throw SecurityException("Update download URL must use HTTPS")
            }
            val conn = (currentUrl.openConnection() as HttpsURLConnection).apply {
                connectTimeout = DOWNLOAD_CONNECT_TIMEOUT_MS
                readTimeout = DOWNLOAD_READ_TIMEOUT_MS
                instanceFollowRedirects = false
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/octet-stream")
            }
            val code = try {
                conn.responseCode
            } catch (e: Exception) {
                conn.disconnect()
                throw e
            }
            if (code in REDIRECT_CODES) {
                val location = conn.getHeaderField("Location")?.trim()
                runCatching { conn.errorStream?.close() }
                runCatching { conn.inputStream?.close() }
                conn.disconnect()
                if (location.isNullOrEmpty()) {
                    throw IllegalStateException("HTTP $code redirect missing Location header")
                }
                hops++
                if (hops > MAX_REDIRECTS) {
                    throw IllegalStateException("Too many redirects while downloading update")
                }
                currentUrl = URL(currentUrl, location)
                continue
            }
            if (code !in 200..299) {
                runCatching { conn.errorStream?.close() }
                conn.disconnect()
                throw IllegalStateException("HTTP $code downloading update")
            }
            return conn
        }
    }

    private fun readBoundedUtf8(input: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            if (read == 0) continue
            total += read
            if (total > maxBytes) {
                throw IllegalStateException("GitHub releases response exceeded $maxBytes bytes")
            }
            out.write(buf, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun pruneOldApks(updatesDir: File) {
        updatesDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(APK_SUFFIX, ignoreCase = true)) {
                deleteQuietly(file)
            }
        }
    }

    private fun sanitizeApkFileName(rawName: String): String {
        val base = rawName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(SAFE_FILENAME_REGEX, "_")
            .trim('.')
            .ifBlank { "update.apk" }
        return if (base.endsWith(APK_SUFFIX, ignoreCase = true)) base else "$base.apk"
    }

    private fun deleteQuietly(file: File) {
        runCatching {
            if (file.exists()) file.delete()
        }
    }

    private fun JSONObject.optCleanString(key: String): String =
        if (isNull(key)) "" else optString(key, "").trim()

    private data class ApkAsset(
        val name: String,
        val downloadUrl: String,
        val sizeBytes: Long,
    )

    private data class ParsedVersion(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val prereleaseRank: Int,
        val prereleaseNumber: Int,
    ) : Comparable<ParsedVersion> {
        override fun compareTo(other: ParsedVersion): Int {
            if (major != other.major) return major.compareTo(other.major)
            if (minor != other.minor) return minor.compareTo(other.minor)
            if (patch != other.patch) return patch.compareTo(other.patch)
            if (prereleaseRank != other.prereleaseRank) {
                return prereleaseRank.compareTo(other.prereleaseRank)
            }
            return prereleaseNumber.compareTo(other.prereleaseNumber)
        }
    }

    companion object {
        internal const val RELEASES_API_URL =
            "https://api.github.com/repos/rizkysanjaya/gomzen-launcher/releases?per_page=10"

        private const val GITHUB_ACCEPT_HEADER = "application/vnd.github+json"
        private const val USER_AGENT = "GomzenLauncher/1.0"
        private const val API_TIMEOUT_MS = 10_000
        private const val MAX_API_RESPONSE_BYTES = 512 * 1024

        private const val DOWNLOAD_CONNECT_TIMEOUT_MS = 15_000
        private const val DOWNLOAD_READ_TIMEOUT_MS = 30_000
        private const val DOWNLOAD_BUFFER_BYTES = 16 * 1024
        private const val MAX_REDIRECTS = 5
        private const val MAX_APK_BYTES = 64L * 1024L * 1024L
        private const val PROGRESS_INTERVAL_NS = 60_000_000L

        private const val UPDATES_DIR_NAME = "updates"
        private const val APK_SUFFIX = ".apk"
        private const val FULL_APK_SUFFIX = "-full.apk"
        private const val LITE_APK_SUFFIX = "-lite.apk"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

        private const val RANK_ALPHA = 0
        private const val RANK_BETA = 1
        private const val RANK_RC = 2
        private const val RANK_STABLE = 3

        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val SAFE_FILENAME_REGEX = Regex("""[^A-Za-z0-9._-]""")
        private val EDITION_SUFFIX_REGEX = Regex("""(?:[-_\s]+)(?:full|lite)\b""")
        private val VERSION_TUPLE_REGEX = Regex("""(\d+)\.(\d+)(?:\.(\d+))?""")
        private val SINGLE_VERSION_REGEX = Regex("""\bv?(\d+)\b""")
        private val ALPHA_REGEX = Regex("""(?:^|[^a-z])alpha(?:[.\-_]?(\d+))?(?:$|[^a-z])""")
        private val BETA_REGEX = Regex("""(?:^|[^a-z])beta(?:[.\-_]?(\d+))?(?:$|[^a-z])""")
        private val RC_REGEX = Regex("""(?:^|[^a-z])rc(?:[.\-_]?(\d+))?(?:$|[^a-z])""")

        fun formatFileSize(bytes: Long): String {
            if (bytes <= 0L) return "0 B"
            val kb = bytes / 1024.0
            if (kb < 1.0) return "$bytes B"
            val mb = kb / 1024.0
            if (mb < 1.0) {
                val roundedKb = kb.roundToInt()
                return if (roundedKb >= 1024) {
                    String.format(Locale.US, "%.1f MB", mb)
                } else {
                    "$roundedKb KB"
                }
            }
            return String.format(Locale.US, "%.1f MB", mb)
        }

        fun compareVersions(candidate: String, current: String): Int =
            parseVersion(candidate).compareTo(parseVersion(current))

        fun isNewerVersion(candidate: String, current: String): Boolean =
            compareVersions(candidate, current) > 0

        private fun parseVersion(raw: String): ParsedVersion {
            val normalized = EDITION_SUFFIX_REGEX.replace(raw.trim().lowercase(Locale.US), "")
            val tupleMatch = VERSION_TUPLE_REGEX.find(normalized)
            val major: Int
            val minor: Int
            val patch: Int
            val remainder: String

            if (tupleMatch != null) {
                major = tupleMatch.groupValues[1].toIntOrNull() ?: 0
                minor = tupleMatch.groupValues[2].toIntOrNull() ?: 0
                patch = tupleMatch.groupValues[3].toIntOrNull() ?: 0
                remainder = normalized.removeRange(tupleMatch.range)
            } else {
                val singleMatch = SINGLE_VERSION_REGEX.find(normalized)
                major = singleMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                minor = 0
                patch = 0
                remainder = if (singleMatch != null) normalized.removeRange(singleMatch.range) else normalized
            }

            val alphaMatch = ALPHA_REGEX.find(remainder)
            val betaMatch = BETA_REGEX.find(remainder)
            val rcMatch = RC_REGEX.find(remainder)

            val (rank, preNum) = when {
                alphaMatch != null -> RANK_ALPHA to (alphaMatch.groupValues[1].toIntOrNull() ?: 0)
                betaMatch != null -> RANK_BETA to (betaMatch.groupValues[1].toIntOrNull() ?: 0)
                rcMatch != null -> RANK_RC to (rcMatch.groupValues[1].toIntOrNull() ?: 0)
                else -> RANK_STABLE to 0
            }

            return ParsedVersion(
                major = major,
                minor = minor,
                patch = patch,
                prereleaseRank = rank,
                prereleaseNumber = preNum,
            )
        }
    }
}
