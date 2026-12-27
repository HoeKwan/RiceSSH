package com.rice.ssh.data.sync

import android.content.Context
import com.rice.ssh.R
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Exception describing a WebDAV configuration, authentication, or transport failure.
 *
 * @property status HTTP status code associated with the failure, or zero when none applies.
 */
class WebDavException(message: String, val status: Int = 0) : IOException(message)

/**
 * Minimal blocking WebDAV client for storing the encrypted sync document.
 *
 * Supports Basic authentication, PROPFIND health checks, GET/PUT transfers, and recursive
 * MKCOL directory creation. All requests use explicit timeouts and close responses with
 * `use`; network calls block the calling coroutine and must run on a background dispatcher.
 *
 * @param baseUrl Base WebDAV URL, including scheme and optional path prefix.
 * @param username Account name used for Basic authentication.
 * @param password Account password used for Basic authentication.
 * @param appContext Context used to load localized error messages.
 */
class WebDavClient(
    private val baseUrl: String,
    private val username: String,
    private val password: String,
    private val appContext: Context,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    /** Returns a UTF-8 Basic authorization header, or null for anonymous access. */
    private fun authHeader(): String? =
        if (username.isEmpty() && password.isEmpty()) null else Credentials.basic(username, password, Charsets.UTF_8)

    /**
     * Resolves a relative WebDAV path against [baseUrl] with percent-encoded segments.
     *
     * The base URL is validated with OkHttp before returning so malformed configuration fails
     * with a localized [WebDavException].
     *
     * @param path Relative file or directory path; leading/trailing slashes are ignored.
     * @param isDirectory Whether to append a trailing slash for directory requests.
     * @return Fully qualified URL string.
     * @throws WebDavException When [baseUrl] is not a valid HTTP(S) URL.
     */
    private fun buildUrl(path: String, isDirectory: Boolean = false): String {
        val base = baseUrl.trim().trimEnd('/')
        val cleanPath = path.trim('/').split('/').filter { it.isNotBlank() }.joinToString("/") { encodeSegment(it) }
        val full = if (cleanPath.isEmpty()) "$base/" else "$base/$cleanPath" + if (isDirectory) "/" else ""

        base.toHttpUrlOrNull() ?: throw WebDavException(appContext.getString(R.string.webdav_url_invalid, baseUrl))
        return full
    }

    /** Percent-encodes one path segment as UTF-8, converting form-style `+` to `%20`. */
    private fun encodeSegment(segment: String): String =
        java.net.URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

    /** Creates a request builder with the RiceSSH user agent and optional Basic auth header. */
    private fun requestBuilder(url: String): Request.Builder {
        val b = Request.Builder().url(url).header("User-Agent", "RiceSSH-WebDAV/1.0")
        authHeader()?.let { b.header("Authorization", it) }
        return b
    }


    /**
     * Checks WebDAV availability by issuing a depth-zero PROPFIND on the base URL.
     *
     * @return Localized success message including the HTTP status code.
     * @throws WebDavException With a specific message for authentication, missing-path, or unsupported-server failures.
     */
    fun testConnection(): String {
        val url = buildUrl("", isDirectory = true)
        val body = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        val req = requestBuilder(url)
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType()))
            .header("Depth", "0")
            .build()
        client.newCall(req).execute().use { resp ->
            return when {
                resp.isSuccessful || resp.code == 207 -> appContext.getString(R.string.webdav_connected_http, resp.code)
                resp.code == 401 || resp.code == 403 -> throw WebDavException(appContext.getString(R.string.webdav_auth_failed_detail, resp.code), resp.code)
                resp.code == 404 -> throw WebDavException(appContext.getString(R.string.webdav_not_found), resp.code)
                resp.code == 405 -> throw WebDavException(appContext.getString(R.string.webdav_not_supported), resp.code)
                else -> throw WebDavException(appContext.getString(R.string.webdav_http_error, resp.code), resp.code)
            }
        }
    }


    /**
     * Downloads a remote file.
     *
     * @param path Relative remote path.
     * @return File bytes, or null when the server responds with HTTP 404.
     * @throws WebDavException When the request fails with a non-success status.
     */
    fun get(path: String): ByteArray? {
        val req = requestBuilder(buildUrl(path)).get().build()
        client.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null
            if (!resp.isSuccessful) throw WebDavException(appContext.getString(R.string.webdav_download_failed, resp.code), resp.code)
            return resp.body?.bytes() ?: ByteArray(0)
        }
    }

    /**
     * Uploads a remote file, creating parent collections first.
     *
     * @param path Relative destination path.
     * @param data File bytes to upload.
     * @param contentType MIME type for the request body.
     * @throws WebDavException When directory creation or upload fails.
     */
    fun put(path: String, data: ByteArray, contentType: String = "application/octet-stream") {
        ensureParentDirectories(path)
        val req = requestBuilder(buildUrl(path))
            .put(data.toRequestBody(contentType.toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw WebDavException(appContext.getString(R.string.webdav_upload_failed, resp.code), resp.code)
        }
    }


    /**
     * Creates a WebDAV collection (directory).
     *
     * HTTP 405, 301, and 409 are treated as success because they typically mean the collection
     * already exists or an equivalent directory path is present. Authentication errors are
     * reported separately for clearer user diagnostics.
     *
     * @param path Relative directory path; empty means the configured base URL.
     */
    fun mkcol(path: String) {
        val req = requestBuilder(buildUrl(path, isDirectory = true)).method("MKCOL", null).build()
        client.newCall(req).execute().use { resp ->
            if (resp.isSuccessful || resp.code == 405 || resp.code == 301 || resp.code == 409) return
            if (resp.code == 401 || resp.code == 403) throw WebDavException(appContext.getString(R.string.webdav_auth_failed, resp.code), resp.code)
            throw WebDavException(appContext.getString(R.string.webdav_mkcol_failed, resp.code), resp.code)
        }
    }


    /**
     * Creates every parent collection needed before a PUT to [path].
     *
     * A top-level file needs only the configured base collection; deeper paths are created
     * incrementally from left to right.
     */
    fun ensureParentDirectories(path: String) {
        val segments = path.trim('/').split('/').filter { it.isNotBlank() }
        if (segments.size <= 1) return
        mkcol("")
        var current = ""
        for (i in 0 until segments.size - 1) {
            current = if (current.isEmpty()) segments[i] else "$current/${segments[i]}"
            mkcol(current)
        }
    }

    }
