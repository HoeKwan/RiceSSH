package com.rice.ssh.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.rice.ssh.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Exception raised when checking for, downloading, or preparing an application update fails.
 *
 * Messages are localized and safe to surface directly through a toast. Transport and HTTP failures
 * are wrapped in this type so callers do not need to distinguish between networking libraries.
 *
 * @property message Localized user-facing explanation of the failure.
 */
class UpdateException(message: String) : IOException(message)

/**
 * A GitHub release that contains an installable Android APK asset.
 *
 * @property version Normalized semantic version derived from [tagName] (for example `1.1.0-pre.1`).
 * @property tagName Original Git tag reported by GitHub.
 * @property title Human-readable release title, or [tagName] when the release has no title.
 * @property notes Markdown release notes supplied by the release body.
 * @property prerelease Whether GitHub marks the release as a pre-release.
 * @property apkUrl Direct browser download URL of the selected APK asset.
 * @property apkName File name of the selected APK asset.
 * @property apkSize Declared APK size in bytes, or zero when GitHub does not report it.
 * @property htmlUrl Web page URL of the release for supplemental information.
 */
data class UpdateRelease(
    val version: String,
    val tagName: String,
    val title: String,
    val notes: String,
    val prerelease: Boolean,
    val apkUrl: String,
    val apkName: String,
    val apkSize: Long,
    val htmlUrl: String,
)

/**
 * Result of checking GitHub Releases against the installed application version.
 */
sealed interface UpdateCheckResult {
    /** No eligible release is newer than the installed version. */
    data object UpToDate : UpdateCheckResult

    /**
     * A newer eligible release with an APK asset is available.
     *
     * @property release Release metadata and download information.
     */
    data class Available(val release: UpdateRelease) : UpdateCheckResult
}

/**
 * Coordinates GitHub Release checks and APK downloads for in-app updates.
 *
 * The manager talks to the public GitHub Releases API for `HoeKwan/RiceSSH`. Stable builds are
 * selected by default; pre-release builds are included only when the caller enables preview mode.
 * Semantic versions are compared so released tags can be ordered reliably and the installed
 * application never treats an older or equal build as an update. All network work runs on
 * [Dispatchers.IO], and downloaded APKs are staged in the app cache for installation through
 * [UpdateInstaller].
 *
 * @param context Application context used for package metadata, cache files, and localized errors.
 */
class UpdateManager(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /**
     * Returns the installed application version name.
     *
     * The value comes from Android package metadata so it always matches the generated APK, even
     * when the settings screen is shown after an in-app update.
     *
     * @return Installed version name, or `1.0.0` when package metadata is unavailable.
     */
    @Suppress("DEPRECATION")
    fun currentVersion(): String {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return info.versionName?.takeIf { it.isNotBlank() } ?: "1.0.0"
    }

    /**
     * Checks GitHub Releases for a newer compatible APK.
     *
     * Releases marked as drafts are ignored. When [previewEnabled] is false, releases marked as
     * pre-releases are ignored as well. Among eligible releases with an `.apk` asset, the highest
     * semantic version is selected and compared against [currentVersion].
     *
     * @param previewEnabled Whether pre-release tags should participate in update selection.
     * @param currentVersion Installed version used for comparison; defaults to [currentVersion].
     * @return [UpdateCheckResult.Available] when a newer release exists, otherwise
     *   [UpdateCheckResult.UpToDate].
     * @throws UpdateException When GitHub cannot be reached, returns an error, or sends invalid data.
     */
    suspend fun checkForUpdate(
        previewEnabled: Boolean,
        currentVersion: String = currentVersion(),
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(RELEASES_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "RiceSSH-Android/$currentVersion")
            .get()
            .build()

        val body = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw UpdateException(context.getString(R.string.update_check_failed_http, response.code))
                }
                response.body?.string().orEmpty()
            }
        } catch (e: UpdateException) {
            throw e
        } catch (e: IOException) {
            throw UpdateException(context.getString(R.string.update_check_failed_network, e.message.orEmpty()))
        }

        val array = try {
            Json.parseToJsonElement(body) as? JsonArray
        } catch (_: Exception) {
            null
        } ?: throw UpdateException(context.getString(R.string.update_check_invalid_response))

        val candidates = array.mapNotNull { element ->
            parseRelease(element as? JsonObject ?: return@mapNotNull null, previewEnabled)
        }.sortedWith { left, right -> compareVersions(right.version, left.version) }

        val latest = candidates.firstOrNull()
        if (latest != null && compareVersions(latest.version, currentVersion) > 0) {
            UpdateCheckResult.Available(latest)
        } else {
            UpdateCheckResult.UpToDate
        }
    }

    /**
     * Downloads the selected release APK into the application cache.
     *
     * Existing staged APKs are removed before downloading. Bytes are streamed to a `.part` file and
     * renamed only after the transfer completes, preventing partial files from reaching the package
     * installer. Progress is reported at most about ten times per second, plus once on completion.
     *
     * @param release Release whose APK asset should be downloaded.
     * @param onProgress Suspending callback receiving downloaded bytes and total bytes (or zero
     *   when the server does not report a length).
     * @return Completed APK file inside `cacheDir/updates`.
     * @throws UpdateException When the network request fails, returns an HTTP error, or yields an
     *   empty file.
     */
    suspend fun downloadApk(
        release: UpdateRelease,
        onProgress: suspend (downloaded: Long, total: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, UPDATE_DIRECTORY).apply { mkdirs() }
        directory.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".apk", ignoreCase = true) }
            ?.forEach { it.delete() }

        val safeVersion = release.version.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val target = File(directory, "RiceSSH-$safeVersion.apk")
        val partial = File(directory, "${target.name}.part")
        val scope = this

        val request = Request.Builder()
            .url(release.apkUrl)
            .header("User-Agent", "RiceSSH-Android/${currentVersion()}")
            .get()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw UpdateException(context.getString(R.string.update_download_failed_http, response.code))
                }
                val body = response.body ?: throw UpdateException(
                    context.getString(R.string.update_download_failed)
                )
                val total = body.contentLength().takeIf { it > 0L } ?: release.apkSize
                var downloaded = 0L
                var lastReportTime = System.nanoTime()

                body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                        while (true) {
                            scope.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.nanoTime()
                            if (now - lastReportTime >= PROGRESS_INTERVAL_NANOS) {
                                lastReportTime = now
                                onProgress(downloaded, total)
                            }
                        }
                    }
                }
                onProgress(downloaded, total)
            }

            if (partial.length() <= 0L) {
                throw UpdateException(context.getString(R.string.update_download_empty))
            }
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            onProgress(target.length(), target.length())
            target
        } catch (e: CancellationException) {
            partial.delete()
            throw e
        } catch (e: UpdateException) {
            partial.delete()
            throw e
        } catch (e: IOException) {
            partial.delete()
            throw UpdateException(context.getString(R.string.update_download_failed_network, e.message.orEmpty()))
        }
    }

    /**
     * Parses one GitHub release object into an eligible [UpdateRelease].
     *
     * Returns null for drafts, disallowed pre-releases, malformed tags, or releases without any
     * `.apk` asset. APK selection prefers assets whose file name contains `release`.
     */
    private fun parseRelease(obj: JsonObject, previewEnabled: Boolean): UpdateRelease? {
        if (obj.bool("draft")) return null
        val prerelease = obj.bool("prerelease")
        if (prerelease && !previewEnabled) return null

        val tagName = obj.string("tag_name")?.trim().orEmpty()
        val version = normalizeVersion(tagName)
        if (version.isEmpty() || parseVersion(version) == null) return null

        val assets = (obj["assets"] as? JsonArray).orEmpty()
        val apkAsset = assets.mapNotNull { it as? JsonObject }
            .filter { asset ->
                val name = asset.string("name").orEmpty()
                val url = asset.string("browser_download_url").orEmpty()
                name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()
            }
            .sortedBy { asset ->
                val name = asset.string("name").orEmpty()
                if (name.contains("release", ignoreCase = true)) 0 else 1
            }
            .firstOrNull() ?: return null

        return UpdateRelease(
            version = version,
            tagName = tagName,
            title = obj.string("name")?.takeIf { it.isNotBlank() } ?: tagName,
            notes = obj.string("body").orEmpty(),
            prerelease = prerelease,
            apkUrl = apkAsset.string("browser_download_url").orEmpty(),
            apkName = apkAsset.string("name").orEmpty(),
            apkSize = apkAsset.long("size") ?: 0L,
            htmlUrl = obj.string("html_url").orEmpty(),
        )
    }

    companion object {
        /** Public GitHub Releases endpoint for the RiceSSH repository. */
        private const val RELEASES_API_URL = "https://api.github.com/repos/HoeKwan/RiceSSH/releases?per_page=30"

        /** Subdirectory under `cacheDir` that stages downloaded update packages. */
        private const val UPDATE_DIRECTORY = "updates"

        /** Streaming buffer used while writing APK bytes to disk. */
        private const val DOWNLOAD_BUFFER_SIZE = 16 * 1024

        /** Minimum interval between download progress callbacks (100 ms). */
        private const val PROGRESS_INTERVAL_NANOS = 100_000_000L

        /**
         * Removes an optional leading `v` or `V` from a Git release tag.
         *
         * @param tag Git tag such as `v1.1.0-pre.1`.
         * @return Normalized version string without the prefix.
         */
        internal fun normalizeVersion(tag: String): String =
            tag.trim().removePrefix("v").removePrefix("V")

        /**
         * Compares two semantic version strings.
         *
         * Major, minor, and patch components are compared numerically. A version without a
         * pre-release suffix has higher precedence than one with a suffix. Pre-release identifiers
         * are compared dot-by-dot using SemVer 2.0 rules: numeric identifiers are compared
         * numerically, numeric identifiers sort before non-numeric identifiers, and non-numeric
         * identifiers compare lexically. Unparseable inputs fall back to lexical string ordering.
         *
         * @param left First version string.
         * @param right Second version string.
         * @return Negative when [left] is older, zero when equal, positive when newer.
         */
        internal fun compareVersions(left: String, right: String): Int {
            val parsedLeft = parseVersion(left)
            val parsedRight = parseVersion(right)
            if (parsedLeft == null || parsedRight == null) return left.compareTo(right)

            val coreComparison = compareValues(parsedLeft.major, parsedRight.major)
                .takeIf { it != 0 }
                ?: compareValues(parsedLeft.minor, parsedRight.minor).takeIf { it != 0 }
                ?: compareValues(parsedLeft.patch, parsedRight.patch)
            if (coreComparison != 0) return coreComparison

            if (parsedLeft.pre.isEmpty() && parsedRight.pre.isEmpty()) return 0
            if (parsedLeft.pre.isEmpty()) return 1
            if (parsedRight.pre.isEmpty()) return -1

            val count = maxOf(parsedLeft.pre.size, parsedRight.pre.size)
            for (index in 0 until count) {
                val leftPart = parsedLeft.pre.getOrNull(index) ?: return -1
                val rightPart = parsedRight.pre.getOrNull(index) ?: return 1
                val leftNumber = leftPart.toLongOrNull()
                val rightNumber = rightPart.toLongOrNull()
                val comparison = when {
                    leftNumber != null && rightNumber != null -> leftNumber.compareTo(rightNumber)
                    leftNumber != null -> -1
                    rightNumber != null -> 1
                    else -> leftPart.compareTo(rightPart)
                }
                if (comparison != 0) return comparison
            }
            return 0
        }

        /**
         * Parses `major.minor.patch[-prerelease][+build]` into comparable components.
         *
         * Missing minor or patch components default to zero. Build metadata after `+` is ignored.
         *
         * @param version Version string with or without a leading `v`.
         * @return Parsed components, or null when the core version contains non-numeric segments.
         */
        private fun parseVersion(version: String): ParsedVersion? {
            val clean = normalizeVersion(version).substringBefore("+")
            val mainAndPre = clean.split("-", limit = 2)
            val numbers = mainAndPre[0].split(".").map { it.toLongOrNull() ?: return null }
            if (numbers.isEmpty() || numbers.size > 3) return null
            val pre = mainAndPre.getOrNull(1)?.takeIf { it.isNotEmpty() }?.split(".").orEmpty()
            return ParsedVersion(
                major = numbers.getOrElse(0) { 0L },
                minor = numbers.getOrElse(1) { 0L },
                patch = numbers.getOrElse(2) { 0L },
                pre = pre,
            )
        }
    }
}


/** Extracts a string value from a JSON object when the property is a primitive. */
private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

/** Extracts a boolean value from a JSON object, defaulting to false. */
private fun JsonObject.bool(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

/** Extracts a long value from a JSON object, or null when absent or malformed. */
private fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.longOrNull

/**
 * Parsed semantic version components used by [UpdateManager.compareVersions].
 */
private data class ParsedVersion(
    val major: Long,
    val minor: Long,
    val patch: Long,
    val pre: List<String>,
)

/**
 * Android package-installer helpers for downloaded updates.
 *
 * Installation is performed through [FileProvider] so the package installer can read the APK from
 * the app cache without exposing a file URI. On Android 8.0 and newer the user must grant the
 * “install unknown apps” permission before the installer activity can be launched.
 */
object UpdateInstaller {

    /**
     * Returns whether the application is currently allowed to request package installation.
     *
     * @param context Any context belonging to the application.
     */
    fun canRequestPackageInstalls(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    /**
     * Opens the system screen where the user can allow this app to install unknown apps.
     *
     * @param context Application context used to start the settings activity.
     * @return True when the settings activity was launched, false when no handler exists.
     */
    fun openInstallPermissionSettings(context: Context): Boolean = runCatching {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }.isSuccess

    /**
     * Launches the system package installer for a staged APK file.
     *
     * @param context Application context used to resolve the FileProvider URI and start the installer.
     * @param apk APK file located under the configured `updates/` cache path.
     * @return True when the installer activity was launched, false when no handler exists.
     */
    fun install(context: Context, apk: File): Boolean = runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.isSuccess
}