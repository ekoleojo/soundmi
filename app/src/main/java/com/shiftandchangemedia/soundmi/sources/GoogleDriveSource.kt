package com.shiftandchangemedia.soundmi.sources

import com.shiftandchangemedia.soundmi.data.AppPrefs
import com.shiftandchangemedia.soundmi.model.AudioItem
import com.shiftandchangemedia.soundmi.model.SourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.regex.Pattern

data class DeviceCodeResponse(
    val deviceCode: String,
    val userCode: String,
    val verificationUrl: String,
    val intervalSec: Int,
    val expiresInSec: Int
)

sealed class DevicePollResult {
    data object Pending : DevicePollResult()
    data class Success(val accessToken: String, val refreshToken: String, val expiresInSec: Int) : DevicePollResult()
    data class Error(val message: String) : DevicePollResult()
}

class GoogleDriveSource(private val prefs: AppPrefs) {

    /**
     * Parses any Google Drive file/folder URL or raw ID.
     * Returns Pair(driveId, isFolder).
     */
    fun parseDriveLink(input: String): Pair<String, Boolean>? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        val folderPattern = Pattern.compile("drive\\.google\\.com/drive/(?:u/\\d+/)?folders/([a-zA-Z0-9_-]{10,})")
        val folderMatcher = folderPattern.matcher(trimmed)
        if (folderMatcher.find()) {
            return (folderMatcher.group(1) ?: return null) to true
        }

        val filePattern = Pattern.compile("drive\\.google\\.com/file/d/([a-zA-Z0-9_-]{10,})")
        val fileMatcher = filePattern.matcher(trimmed)
        if (fileMatcher.find()) {
            return (fileMatcher.group(1) ?: return null) to false
        }

        val idParamPattern = Pattern.compile("[?&]id=([a-zA-Z0-9_-]{10,})")
        val idMatcher = idParamPattern.matcher(trimmed)
        if (idMatcher.find()) {
            val isFolder = trimmed.contains("folder", ignoreCase = true)
            return (idMatcher.group(1) ?: return null) to isFolder
        }

        // Raw Drive ID
        if (trimmed.matches(Regex("^[a-zA-Z0-9_-]{15,}$"))) {
            return trimmed to false
        }
        return null
    }

    fun directPublicStreamUrl(fileId: String): String {
        return "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t"
    }

    fun apiMediaStreamUrl(fileId: String, apiKey: String = ""): String {
        val base = "https://www.googleapis.com/drive/v3/files/$fileId?alt=media"
        return if (apiKey.isNotBlank()) "$base&key=${URLEncoder.encode(apiKey, "UTF-8")}" else base
    }

    /**
     * Ensures OAuth access token is fresh using saved refresh token if needed.
     */
    suspend fun getValidAccessToken(): String? = withContext(Dispatchers.IO) {
        val token = prefs.driveAccessToken
        val now = System.currentTimeMillis()
        if (token.isNotBlank() && (prefs.driveTokenExpiryMs == 0L || now < prefs.driveTokenExpiryMs - 60_000L)) {
            return@withContext token
        }
        val refresh = prefs.driveRefreshToken
        val clientId = prefs.driveClientId
        val clientSecret = prefs.driveClientSecret
        if (refresh.isBlank() || clientId.isBlank()) {
            return@withContext token.ifBlank { null }
        }

        runCatching {
            val body = buildString {
                append("client_id=").append(URLEncoder.encode(clientId, "UTF-8"))
                if (clientSecret.isNotBlank()) {
                    append("&client_secret=").append(URLEncoder.encode(clientSecret, "UTF-8"))
                }
                append("&refresh_token=").append(URLEncoder.encode(refresh, "UTF-8"))
                append("&grant_type=refresh_token")
            }
            val resp = httpPostForm("https://oauth2.googleapis.com/token", body)
            val json = JSONObject(resp)
            val newAccess = json.optString("access_token")
            val expiresIn = json.optLong("expires_in", 3600L)
            if (newAccess.isNotBlank()) {
                prefs.driveAccessToken = newAccess
                prefs.driveTokenExpiryMs = System.currentTimeMillis() + expiresIn * 1000L
                return@withContext newAccess
            }
        }
        token.ifBlank { null }
    }

    /**
     * TV-Native Google OAuth 2.0 Device Code Sign-In (works on Fire TV Stick without Play Services).
     */
    suspend fun requestDeviceCode(clientId: String): Result<DeviceCodeResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val body = "client_id=${URLEncoder.encode(clientId, "UTF-8")}" +
                "&scope=${URLEncoder.encode("https://www.googleapis.com/auth/drive.readonly", "UTF-8")}"
            val resp = httpPostForm("https://oauth2.googleapis.com/device/code", body)
            val json = JSONObject(resp)
            if (json.has("error")) {
                throw IllegalStateException(json.optString("error_description", json.optString("error")))
            }
            DeviceCodeResponse(
                deviceCode = json.getString("device_code"),
                userCode = json.getString("user_code"),
                verificationUrl = json.optString("verification_url", "https://www.google.com/device"),
                intervalSec = json.optInt("interval", 5),
                expiresInSec = json.optInt("expires_in", 1800)
            )
        }
    }

    suspend fun pollDeviceToken(
        clientId: String,
        clientSecret: String,
        deviceCode: String
    ): DevicePollResult = withContext(Dispatchers.IO) {
        try {
            val body = buildString {
                append("client_id=").append(URLEncoder.encode(clientId, "UTF-8"))
                if (clientSecret.isNotBlank()) {
                    append("&client_secret=").append(URLEncoder.encode(clientSecret, "UTF-8"))
                }
                append("&device_code=").append(URLEncoder.encode(deviceCode, "UTF-8"))
                append("&grant_type=").append(
                    URLEncoder.encode("urn:ietf:params:oauth:grant-type:device_code", "UTF-8")
                )
            }
            val resp = httpPostForm("https://oauth2.googleapis.com/token", body)
            val json = JSONObject(resp)
            val err = json.optString("error")
            when {
                err == "authorization_pending" || err == "slow_down" -> DevicePollResult.Pending
                err.isNotEmpty() -> DevicePollResult.Error(json.optString("error_description", err))
                else -> {
                    val access = json.getString("access_token")
                    val refresh = json.optString("refresh_token", "")
                    val expires = json.optInt("expires_in", 3600)
                    prefs.driveAccessToken = access
                    if (refresh.isNotBlank()) prefs.driveRefreshToken = refresh
                    prefs.driveTokenExpiryMs = System.currentTimeMillis() + expires * 1000L
                    DevicePollResult.Success(access, refresh, expires)
                }
            }
        } catch (e: Exception) {
            DevicePollResult.Error(e.message ?: "Polling error")
        }
    }

    /**
     * Lists a Google Drive folder (or "root" when signed in) using:
     * 1. OAuth Bearer token via Drive API v3
     * 2. API Key via Drive API v3 (for public shared folders)
     * 3. Zero-config public embeddedfolderview HTML parser (for public shared folders with no key!)
     */
    suspend fun browseFolder(folderId: String): Result<List<AudioItem>> = withContext(Dispatchers.IO) {
        val token = getValidAccessToken()
        val apiKey = prefs.driveApiKey

        if (!token.isNullOrBlank() || (apiKey.isNotBlank() && folderId != "root")) {
            val apiResult = listViaDriveApi(folderId, token, apiKey)
            if (apiResult.isSuccess) return@withContext apiResult
            // If public folder failed with expired token, try public HTML fallback
            if (folderId != "root") {
                val htmlFallback = listPublicFolderHtml(folderId)
                if (htmlFallback.isSuccess && htmlFallback.getOrNull()?.isNotEmpty() == true) {
                    return@withContext htmlFallback
                }
            }
            return@withContext apiResult
        }

        if (folderId == "root") {
            return@withContext Result.failure(
                IllegalStateException("Sign in to Google Drive or add a shared Drive link/folder.")
            )
        }

        listPublicFolderHtml(folderId)
    }

    /**
     * Searches all audio files in the signed-in user's Google Drive.
     */
    suspend fun listAllSignedInAudio(): Result<List<AudioItem>> = withContext(Dispatchers.IO) {
        val token = getValidAccessToken()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in to Google Drive"))
        runCatching {
            val query = "mimeType contains 'audio/' and trashed = false"
            val url = "https://www.googleapis.com/drive/v3/files" +
                "?q=${URLEncoder.encode(query, "UTF-8")}" +
                "&fields=${URLEncoder.encode("files(id,name,mimeType,size)", "UTF-8")}" +
                "&orderBy=${URLEncoder.encode("name", "UTF-8")}" +
                "&pageSize=200"
            val resp = httpGet(url, mapOf("Authorization" to "Bearer $token"))
            parseDriveApiJson(resp, token, "")
        }
    }

    private fun listViaDriveApi(folderId: String, token: String?, apiKey: String): Result<List<AudioItem>> {
        return runCatching {
            val query = "'$folderId' in parents and trashed = false and " +
                "(mimeType = 'application/vnd.google-apps.folder' or mimeType contains 'audio/' or name contains '.mp3' or name contains '.flac' or name contains '.wav' or name contains '.m4a' or name contains '.ogg' or name contains '.opus')"
            val url = buildString {
                append("https://www.googleapis.com/drive/v3/files")
                append("?q=").append(URLEncoder.encode(query, "UTF-8"))
                append("&fields=").append(URLEncoder.encode("files(id,name,mimeType,size)", "UTF-8"))
                append("&orderBy=").append(URLEncoder.encode("folder,name", "UTF-8"))
                append("&pageSize=200")
                if (token.isNullOrBlank() && apiKey.isNotBlank()) {
                    append("&key=").append(URLEncoder.encode(apiKey, "UTF-8"))
                }
            }
            val headers = if (!token.isNullOrBlank()) mapOf("Authorization" to "Bearer $token") else emptyMap()
            val resp = httpGet(url, headers)
            parseDriveApiJson(resp, token, apiKey)
        }
    }

    private fun parseDriveApiJson(resp: String, token: String?, apiKey: String): List<AudioItem> {
        val json = JSONObject(resp)
        if (json.has("error")) {
            val msg = json.getJSONObject("error").optString("message", "Google Drive API error")
            throw IllegalStateException(msg)
        }
        val files = json.optJSONArray("files") ?: return emptyList()
        val folders = mutableListOf<AudioItem>()
        val tracks = mutableListOf<AudioItem>()

        for (i in 0 until files.length()) {
            val f = files.getJSONObject(i)
            val id = f.getString("id")
            val name = f.optString("name", "Untitled")
            val mime = f.optString("mimeType", "")
            val size = f.optString("size", "0").toLongOrNull() ?: 0L

            if (mime == "application/vnd.google-apps.folder") {
                folders.add(
                    AudioItem(
                        id = "gdrive_dir_$id",
                        title = name,
                        subtitle = "Google Drive Folder",
                        uri = "gdrive://folder/$id",
                        source = SourceType.GOOGLE_DRIVE,
                        isFolder = true,
                        format = "DIR",
                        extraId = id
                    )
                )
            } else if (mime.startsWith("audio/") || AudioUtils.isAudioFile(name)) {
                val headers = if (!token.isNullOrBlank()) {
                    mapOf("Authorization" to "Bearer $token")
                } else emptyMap()
                val streamUrl = if (!token.isNullOrBlank() || apiKey.isNotBlank()) {
                    apiMediaStreamUrl(id, if (token.isNullOrBlank()) apiKey else "")
                } else {
                    directPublicStreamUrl(id)
                }
                tracks.add(
                    AudioItem(
                        id = "gdrive_$id",
                        title = AudioUtils.stripExtension(name),
                        subtitle = "Google Drive" + if (size > 0) " · ${AudioUtils.formatSize(size)}" else "",
                        uri = streamUrl,
                        source = SourceType.GOOGLE_DRIVE,
                        isFolder = false,
                        format = AudioUtils.formatBadge(if (AudioUtils.isAudioFile(name)) name else mime),
                        sizeBytes = size,
                        httpHeaders = headers,
                        extraId = id
                    )
                )
            }
        }
        return folders + tracks
    }

    /**
     * Zero-configuration parser for publicly shared Google Drive folders ("Anyone with the link").
     */
    private fun listPublicFolderHtml(folderId: String): Result<List<AudioItem>> {
        return runCatching {
            val url = "https://drive.google.com/embeddedfolderview?id=$folderId#list"
            val html = httpGet(url, mapOf("User-Agent" to "Mozilla/5.0"))
            val folders = mutableListOf<AudioItem>()
            val tracks = mutableListOf<AudioItem>()
            val seen = mutableSetOf<String>()

            // Match entry blocks in embeddedfolderview
            val entryPattern = Pattern.compile(
                """<a[^>]+href="https://drive\.google\.com/(file/d/|drive/folders/)([a-zA-Z0-9_-]{10,})[^"]*"[^>]*>.*?<div class="flip-entry-title">([^<]+)</div>""",
                Pattern.DOTALL
            )
            val matcher = entryPattern.matcher(html)
            while (matcher.find()) {
                val kind = matcher.group(1) ?: continue
                val id = matcher.group(2) ?: continue
                val rawName = decodeHtmlEntities(matcher.group(3)?.trim() ?: "Untitled")
                if (!seen.add(id)) continue

                if (kind.contains("folders")) {
                    folders.add(
                        AudioItem(
                            id = "gdrive_dir_$id",
                            title = rawName,
                            subtitle = "Shared Drive Folder",
                            uri = "gdrive://folder/$id",
                            source = SourceType.GOOGLE_DRIVE,
                            isFolder = true,
                            format = "DIR",
                            extraId = id
                        )
                    )
                } else if (AudioUtils.isAudioFile(rawName)) {
                    tracks.add(
                        AudioItem(
                            id = "gdrive_$id",
                            title = AudioUtils.stripExtension(rawName),
                            subtitle = "Shared Google Drive",
                            uri = directPublicStreamUrl(id),
                            source = SourceType.GOOGLE_DRIVE,
                            isFolder = false,
                            format = AudioUtils.formatBadge(rawName),
                            extraId = id
                        )
                    )
                }
            }

            if (folders.isEmpty() && tracks.isEmpty()) {
                throw IllegalStateException(
                    "No public audio files found. Ensure folder sharing is set to 'Anyone with the link', or sign in with Drive OAuth / API Key."
                )
            }
            folders + tracks
        }
    }

    private fun decodeHtmlEntities(s: String): String {
        return s.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
    }

    private fun httpGet(urlStr: String, headers: Map<String, String>): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            BufferedReader(InputStreamReader(stream)).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun httpPostForm(urlStr: String, body: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        }
        return try {
            OutputStreamWriter(conn.outputStream).use { it.write(body) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            BufferedReader(InputStreamReader(stream)).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
