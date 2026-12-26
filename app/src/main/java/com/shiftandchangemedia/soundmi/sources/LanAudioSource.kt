package com.shiftandchangemedia.soundmi.sources

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Base64
import com.shiftandchangemedia.soundmi.model.AudioItem
import com.shiftandchangemedia.soundmi.model.SavedNetworkServer
import com.shiftandchangemedia.soundmi.model.SourceType
import com.shiftandchangemedia.soundmi.player.SmbAuth
import com.shiftandchangemedia.soundmi.player.TrackAuthRegistry
import jcifs.smb.SmbFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.util.regex.Pattern

data class DlnaServer(
    val id: String,
    val name: String,
    val locationUrl: String,
    val controlUrl: String
)

class LanAudioSource(private val context: Context) {

    /**
     * Discovers DLNA / UPnP Media Servers (Plex, Jellyfin, Kodi, Synology, Windows, Routers) via SSDP multicast.
     */
    suspend fun discoverDlnaServers(timeoutMs: Int = 2600): List<DlnaServer> = withContext(Dispatchers.IO) {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("soundmi_ssdp")?.apply {
            setReferenceCounted(true)
            runCatching { acquire() }
        }

        val locations = linkedSetOf<String>()
        try {
            val socket = DatagramSocket().apply {
                soTimeout = 700
                broadcast = true
            }
            socket.use { sock ->
                val targets = listOf(
                    "urn:schemas-upnp-org:device:MediaServer:1",
                    "urn:schemas-upnp-org:service:ContentDirectory:1"
                )
                val group = InetAddress.getByName("239.255.255.250")
                for (st in targets) {
                    val query = (
                        "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 2\r\n" +
                            "ST: $st\r\n\r\n"
                        ).toByteArray()
                    runCatching {
                        sock.send(DatagramPacket(query, query.size, group, 1900))
                    }
                }

                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(4096)
                while (System.currentTimeMillis() < deadline) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        sock.receive(packet)
                        val resp = String(packet.data, 0, packet.length)
                        resp.lines().forEach { line ->
                            if (line.startsWith("LOCATION:", ignoreCase = true)) {
                                val loc = line.substringAfter(':').trim()
                                if (loc.startsWith("http")) locations.add(loc)
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // continue until deadline
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        } finally {
            runCatching { if (lock?.isHeld == true) lock.release() }
        }

        val servers = mutableListOf<DlnaServer>()
        for (loc in locations) {
            runCatching {
                val xml = httpGet(loc, emptyMap())
                val friendlyName = extractXmlTag(xml, "friendlyName") ?: URL(loc).host
                val controlUrl = extractContentDirectoryControlUrl(xml, loc)
                if (controlUrl != null) {
                    servers.add(
                        DlnaServer(
                            id = "dlna_${loc.hashCode()}",
                            name = friendlyName,
                            locationUrl = loc,
                            controlUrl = controlUrl
                        )
                    )
                }
            }
        }
        servers
    }

    /**
     * Sends UPnP ContentDirectory SOAP Browse to navigate a DLNA server folder.
     */
    suspend fun browseDlna(controlUrl: String, objectId: String = "0"): Result<List<AudioItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val soapBody = """
                    <?xml version="1.0" encoding="utf-8"?>
                    <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
                      <s:Body>
                        <u:Browse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1">
                          <ObjectID>$objectId</ObjectID>
                          <BrowseFlag>BrowseDirectChildren</BrowseFlag>
                          <Filter>*</Filter>
                          <StartingIndex>0</StartingIndex>
                          <RequestedCount>200</RequestedCount>
                          <SortCriteria></SortCriteria>
                        </u:Browse>
                      </s:Body>
                    </s:Envelope>
                """.trimIndent()

                val conn = (URL(controlUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
                    setRequestProperty(
                        "SOAPACTION",
                        "\"urn:schemas-upnp-org:service:ContentDirectory:1#Browse\""
                    )
                }
                val resp = try {
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(soapBody) }
                    val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
                    BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                } finally {
                    conn.disconnect()
                }

                val rawResult = extractXmlTag(resp, "Result") ?: ""
                val didl = unescapeXml(rawResult)
                parseDidlLite(didl, controlUrl)
            }
        }

    private fun parseDidlLite(didl: String, controlUrl: String): List<AudioItem> {
        val folders = mutableListOf<AudioItem>()
        val items = mutableListOf<AudioItem>()

        // Parse <container id="...">...</container>
        val containerPattern = Pattern.compile("<container\\b[^>]*\\bid=\"([^\"]+)\"[^>]*>(.*?)</container>", Pattern.DOTALL)
        val cm = containerPattern.matcher(didl)
        while (cm.find()) {
            val id = cm.group(1) ?: continue
            val inner = cm.group(2) ?: ""
            val title = unescapeXml(extractXmlTag(inner, "dc:title") ?: "Folder")
            folders.add(
                AudioItem(
                    id = "dlna_dir_${controlUrl.hashCode()}_$id",
                    title = title,
                    subtitle = "DLNA Folder",
                    uri = controlUrl,
                    source = SourceType.LAN_DLNA,
                    isFolder = true,
                    format = "DIR",
                    extraId = id
                )
            )
        }

        // Parse <item id="...">...</item>
        val itemPattern = Pattern.compile("<item\\b[^>]*\\bid=\"([^\"]+)\"[^>]*>(.*?)</item>", Pattern.DOTALL)
        val im = itemPattern.matcher(didl)
        while (im.find()) {
            val id = im.group(1) ?: continue
            val inner = im.group(2) ?: ""
            val upnpClass = extractXmlTag(inner, "upnp:class") ?: ""
            val resMatch = Pattern.compile("<res\\b([^>]*)>([^<]+)</res>", Pattern.DOTALL).matcher(inner)
            if (!resMatch.find()) continue
            val resAttrs = resMatch.group(1) ?: ""
            val streamUrl = unescapeXml(resMatch.group(2)?.trim() ?: "")
            if (!streamUrl.startsWith("http")) continue

            val isAudio = upnpClass.contains("audio", ignoreCase = true) ||
                resAttrs.contains("audio", ignoreCase = true) ||
                AudioUtils.isAudioFile(streamUrl)
            if (!isAudio) continue

            val title = unescapeXml(extractXmlTag(inner, "dc:title") ?: "Track")
            val artist = unescapeXml(extractXmlTag(inner, "upnp:artist") ?: extractXmlTag(inner, "dc:creator") ?: "")
            val album = unescapeXml(extractXmlTag(inner, "upnp:album") ?: "")
            val artUri = unescapeXml(extractXmlTag(inner, "upnp:albumArtURI") ?: "").ifBlank { null }
            val durAttr = Pattern.compile("duration=\"([^\"]+)\"").matcher(resAttrs)
            val durationMs = if (durAttr.find()) AudioUtils.parseDurationString(durAttr.group(1)) else 0L

            val subtitle = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" · ")
                .ifBlank { "DLNA Media Server" }

            items.add(
                AudioItem(
                    id = "dlna_item_${id.hashCode()}_${streamUrl.hashCode()}",
                    title = title,
                    subtitle = subtitle,
                    uri = streamUrl,
                    source = SourceType.LAN_DLNA,
                    isFolder = false,
                    durationMs = durationMs,
                    format = AudioUtils.formatBadge(if (AudioUtils.isAudioFile(streamUrl)) streamUrl else resAttrs),
                    artworkUri = artUri
                )
            )
        }

        return folders + items
    }

    /**
     * Browses an SMB / CIFS Windows or NAS share via jcifs-ng (SMB2/SMB3).
     */
    suspend fun browseSmb(
        smbUrl: String,
        username: String = "",
        password: String = "",
        domain: String = ""
    ): Result<List<AudioItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val normalizedUrl = if (smbUrl.endsWith("/")) smbUrl else "$smbUrl/"
            val auth = SmbAuth(username, password, domain)
            TrackAuthRegistry.registerSmbAuth(normalizedUrl, auth)
            val cifsContext = TrackAuthRegistry.buildCifsContext(auth)

            val dir = SmbFile(normalizedUrl, cifsContext)
            val entries = dir.listFiles() ?: emptyArray()
            val folders = mutableListOf<AudioItem>()
            val tracks = mutableListOf<AudioItem>()

            for (entry in entries) {
                val rawName = entry.name.trimEnd('/')
                if (rawName.startsWith(".") || rawName.endsWith("$")) continue
                val entryUrl = entry.canonicalPath
                TrackAuthRegistry.registerSmbAuth(entryUrl, auth)

                if (entry.isDirectory) {
                    folders.add(
                        AudioItem(
                            id = "smb_dir_${entryUrl.hashCode()}",
                            title = rawName,
                            subtitle = "SMB Folder",
                            uri = entryUrl,
                            source = SourceType.LAN_SMB,
                            isFolder = true,
                            format = "DIR",
                            smbUsername = username,
                            smbPassword = password,
                            smbDomain = domain
                        )
                    )
                } else if (AudioUtils.isAudioFile(rawName)) {
                    val len = runCatching { entry.length() }.getOrDefault(0L)
                    tracks.add(
                        AudioItem(
                            id = "smb_${entryUrl.hashCode()}",
                            title = AudioUtils.stripExtension(rawName),
                            subtitle = "SMB Share" + if (len > 0) " · ${AudioUtils.formatSize(len)}" else "",
                            uri = entryUrl,
                            source = SourceType.LAN_SMB,
                            isFolder = false,
                            format = AudioUtils.formatBadge(rawName),
                            sizeBytes = len,
                            smbUsername = username,
                            smbPassword = password,
                            smbDomain = domain
                        )
                    )
                }
            }

            folders.sortBy { it.title.lowercase() }
            tracks.sortBy { it.title.lowercase() }
            folders + tracks
        }
    }

    /**
     * Browses WebDAV (PROPFIND) or HTTP autoindex directory listings with optional Basic Auth.
     */
    suspend fun browseWebDavOrHttp(
        serverUrl: String,
        username: String = "",
        password: String = ""
    ): Result<List<AudioItem>> = withContext(Dispatchers.IO) {
        val headers = buildBasicAuthHeaders(username, password)
        val normalized = if (serverUrl.endsWith("/")) serverUrl else "$serverUrl/"

        // 1. Try WebDAV PROPFIND first
        val davAttempt = runCatching {
            val xml = httpPropfind(normalized, headers)
            parseWebDavXml(xml, normalized, headers)
        }
        if (davAttempt.isSuccess && davAttempt.getOrNull()?.isNotEmpty() == true) {
            return@withContext davAttempt
        }

        // 2. Fallback to HTTP HTML directory listing or M3U playlist
        runCatching {
            val body = httpGet(serverUrl, headers)
            if (AudioUtils.isPlaylistFile(serverUrl) || body.trimStart().startsWith("#EXTM3U") || body.contains("[playlist]")) {
                return@runCatching parsePlaylistContent(body, serverUrl, headers)
            }
            parseHtmlDirectory(body, normalized, headers)
        }
    }

    /**
     * Parses a direct stream URL or M3U/PLS playlist URL.
     */
    suspend fun loadStreamOrPlaylist(server: SavedNetworkServer): Result<List<AudioItem>> =
        withContext(Dispatchers.IO) {
            val headers = buildBasicAuthHeaders(server.username, server.password)
            if (AudioUtils.isPlaylistFile(server.url)) {
                runCatching {
                    val body = httpGet(server.url, headers)
                    parsePlaylistContent(body, server.url, headers)
                }
            } else {
                Result.success(
                    listOf(
                        AudioItem(
                            id = "stream_${server.id}",
                            title = server.name,
                            subtitle = server.url,
                            uri = server.url,
                            source = SourceType.LAN_STREAM,
                            isFolder = false,
                            format = AudioUtils.formatBadge(server.url).let { if (it == "AUDIO") "LIVE" else it },
                            httpHeaders = headers
                        )
                    )
                )
            }
        }

    private fun parseWebDavXml(xml: String, baseUrl: String, headers: Map<String, String>): List<AudioItem> {
        val baseUri = URI(baseUrl)
        val folders = mutableListOf<AudioItem>()
        val tracks = mutableListOf<AudioItem>()

        val respPattern = Pattern.compile("<(?:[a-zA-Z0-9]+:)?response\\b[^>]*>(.*?)</(?:[a-zA-Z0-9]+:)?response>", Pattern.DOTALL)
        val rm = respPattern.matcher(xml)
        while (rm.find()) {
            val block = rm.group(1) ?: continue
            val href = extractAnyNsXmlTag(block, "href")?.trim() ?: continue
            val resolved = runCatching { baseUri.resolve(href).toString() }.getOrNull() ?: continue
            if (resolved.trimEnd('/') == baseUrl.trimEnd('/')) continue

            val isCollection = block.contains("collection", ignoreCase = true) || resolved.endsWith("/")
            val rawSegment = resolved.trimEnd('/').substringAfterLast('/')
            val displayName = runCatching { URLDecoder.decode(rawSegment, "UTF-8") }.getOrDefault(rawSegment)

            if (isCollection) {
                folders.add(
                    AudioItem(
                        id = "dav_dir_${resolved.hashCode()}",
                        title = displayName,
                        subtitle = "WebDAV Folder",
                        uri = if (resolved.endsWith("/")) resolved else "$resolved/",
                        source = SourceType.LAN_WEBDAV,
                        isFolder = true,
                        format = "DIR",
                        httpHeaders = headers
                    )
                )
            } else if (AudioUtils.isAudioFile(displayName)) {
                val size = extractAnyNsXmlTag(block, "getcontentlength")?.toLongOrNull() ?: 0L
                tracks.add(
                    AudioItem(
                        id = "dav_${resolved.hashCode()}",
                        title = AudioUtils.stripExtension(displayName),
                        subtitle = "WebDAV" + if (size > 0) " · ${AudioUtils.formatSize(size)}" else "",
                        uri = resolved,
                        source = SourceType.LAN_WEBDAV,
                        isFolder = false,
                        format = AudioUtils.formatBadge(displayName),
                        sizeBytes = size,
                        httpHeaders = headers
                    )
                )
            }
        }

        folders.sortBy { it.title.lowercase() }
        tracks.sortBy { it.title.lowercase() }
        return folders + tracks
    }

    private fun parseHtmlDirectory(html: String, baseUrl: String, headers: Map<String, String>): List<AudioItem> {
        val baseUri = URI(baseUrl)
        val folders = mutableListOf<AudioItem>()
        val tracks = mutableListOf<AudioItem>()
        val seen = mutableSetOf<String>()

        val linkPattern = Pattern.compile("<a\\b[^>]*href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)
        val m = linkPattern.matcher(html)
        while (m.find()) {
            val href = m.group(1)?.trim() ?: continue
            if (href.startsWith("?") || href.startsWith("#") || href == "../" || href == "./") continue
            val resolved = runCatching { baseUri.resolve(href).toString() }.getOrNull() ?: continue
            if (resolved.trimEnd('/') == baseUrl.trimEnd('/') || !seen.add(resolved)) continue

            val label = m.group(2)?.replace(Regex("<[^>]+>"), "")?.trim().orEmpty()
            val cleanName = runCatching {
                URLDecoder.decode(resolved.trimEnd('/').substringAfterLast('/'), "UTF-8")
            }.getOrDefault(label).ifBlank { label }

            if (href.endsWith("/")) {
                folders.add(
                    AudioItem(
                        id = "http_dir_${resolved.hashCode()}",
                        title = cleanName.trimEnd('/'),
                        subtitle = "HTTP Folder",
                        uri = resolved,
                        source = SourceType.LAN_WEBDAV,
                        isFolder = true,
                        format = "DIR",
                        httpHeaders = headers
                    )
                )
            } else if (AudioUtils.isAudioFile(cleanName) || AudioUtils.isAudioFile(href)) {
                tracks.add(
                    AudioItem(
                        id = "http_${resolved.hashCode()}",
                        title = AudioUtils.stripExtension(cleanName),
                        subtitle = "Local Network HTTP",
                        uri = resolved,
                        source = SourceType.LAN_WEBDAV,
                        isFolder = false,
                        format = AudioUtils.formatBadge(cleanName),
                        httpHeaders = headers
                    )
                )
            }
        }
        folders.sortBy { it.title.lowercase() }
        tracks.sortBy { it.title.lowercase() }
        return folders + tracks
    }

    private fun parsePlaylistContent(content: String, baseUrl: String, headers: Map<String, String>): List<AudioItem> {
        val baseUri = runCatching { URI(baseUrl) }.getOrNull()
        val items = mutableListOf<AudioItem>()
        var pendingTitle: String? = null

        for (rawLine in content.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTINF:", ignoreCase = true) -> {
                    pendingTitle = line.substringAfter(',', "").trim().ifEmpty { null }
                }
                line.startsWith("Title", ignoreCase = true) && line.contains("=") -> {
                    pendingTitle = line.substringAfter('=').trim().ifEmpty { null }
                }
                line.startsWith("File", ignoreCase = true) && line.contains("=") -> {
                    val target = line.substringAfter('=').trim()
                    val resolved = runCatching { baseUri?.resolve(target)?.toString() ?: target }.getOrDefault(target)
                    val title = pendingTitle ?: AudioUtils.stripExtension(resolved.substringAfterLast('/'))
                    items.add(
                        AudioItem(
                            id = "pls_${resolved.hashCode()}",
                            title = title,
                            subtitle = "Playlist Stream",
                            uri = resolved,
                            source = SourceType.LAN_STREAM,
                            format = AudioUtils.formatBadge(resolved),
                            httpHeaders = headers
                        )
                    )
                    pendingTitle = null
                }
                !line.startsWith("#") && !line.startsWith("[") && !line.startsWith("NumberOfEntries") && !line.startsWith("Version") -> {
                    val resolved = runCatching { baseUri?.resolve(line)?.toString() ?: line }.getOrDefault(line)
                    val title = pendingTitle ?: AudioUtils.stripExtension(resolved.substringAfterLast('/'))
                    items.add(
                        AudioItem(
                            id = "m3u_${resolved.hashCode()}",
                            title = title,
                            subtitle = "Playlist Stream",
                            uri = resolved,
                            source = SourceType.LAN_STREAM,
                            format = AudioUtils.formatBadge(resolved),
                            httpHeaders = headers
                        )
                    )
                    pendingTitle = null
                }
            }
        }
        return items
    }

    private fun buildBasicAuthHeaders(username: String, password: String): Map<String, String> {
        if (username.isBlank()) return emptyMap()
        val token = Base64.encodeToString("$username:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return mapOf("Authorization" to "Basic $token")
    }

    private fun httpGet(urlStr: String, headers: Map<String, String>): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun httpPropfind(urlStr: String, headers: Map<String, String>): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "PROPFIND"
            doOutput = true
            connectTimeout = 8_000
            readTimeout = 12_000
            setRequestProperty("Depth", "1")
            setRequestProperty("Content-Type", "application/xml; charset=utf-8")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        val body = """<?xml version="1.0" encoding="utf-8"?><D:propfind xmlns:D="DAV:"><D:prop><D:resourcetype/><D:getcontentlength/></D:prop></D:propfind>"""
        return try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun extractContentDirectoryControlUrl(xml: String, locationUrl: String): String? {
        val servicePattern = Pattern.compile("<service>(.*?)</service>", Pattern.DOTALL)
        val m = servicePattern.matcher(xml)
        while (m.find()) {
            val block = m.group(1) ?: continue
            if (block.contains("ContentDirectory", ignoreCase = true)) {
                val ctrl = extractXmlTag(block, "controlURL")?.trim() ?: continue
                return runCatching { URI(locationUrl).resolve(ctrl).toString() }.getOrNull()
            }
        }
        return null
    }

    private fun extractXmlTag(xml: String, tag: String): String? {
        val p = Pattern.compile("<$tag(?:\\s[^>]*)?>(.*?)</$tag>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE)
        val m = p.matcher(xml)
        return if (m.find()) m.group(1)?.trim() else null
    }

    private fun extractAnyNsXmlTag(xml: String, localName: String): String? {
        val p = Pattern.compile("<(?:[a-zA-Z0-9]+:)?$localName(?:\\s[^>]*)?>(.*?)</(?:[a-zA-Z0-9]+:)?$localName>", Pattern.DOTALL or Pattern.CASE_INSENSITIVE)
        val m = p.matcher(xml)
        return if (m.find()) m.group(1)?.trim() else null
    }

    private fun unescapeXml(s: String): String {
        return s.replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }
}
