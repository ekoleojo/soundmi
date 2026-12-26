package com.shiftandchangemedia.soundmi.lyrics

import android.content.Context
import android.net.Uri
import com.shiftandchangemedia.soundmi.model.AudioItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.regex.Pattern

data class LyricLine(
    val timeMs: Long, // -1L for unsynced plain lyrics
    val text: String
)

enum class LyricsOrigin(val label: String) {
    ATTACHED("Attached"),
    SIDECAR("Sidecar .LRC"),
    EMBEDDED("Embedded"),
    ONLINE_SYNCED("Synced"),
    ONLINE_PLAIN("Online"),
    NONE("No Lyrics")
}

data class LyricsDocument(
    val lines: List<LyricLine>,
    val isSynced: Boolean,
    val origin: LyricsOrigin,
    val rawText: String,
    val matchedTitle: String = "",
    val matchedArtist: String = ""
) {
    fun findActiveLineIndex(positionMs: Long): Int {
        if (!isSynced || lines.isEmpty()) return -1
        var active = -1
        for (i in lines.indices) {
            if (lines[i].timeMs <= positionMs + 180L) {
                active = i
            } else {
                break
            }
        }
        return active
    }
}

data class OnlineLyricCandidate(
    val id: Long,
    val trackName: String,
    val artistName: String,
    val albumName: String,
    val durationSec: Double,
    val syncedLyrics: String?,
    val plainLyrics: String?
) {
    val hasSynced: Boolean get() = !syncedLyrics.isNullOrBlank()
    val bestRaw: String get() = syncedLyrics?.takeIf { it.isNotBlank() } ?: plainLyrics.orEmpty()
}

class LyricsEngine(private val context: Context) {

    private val attachedDir: File = File(context.filesDir, "lyrics_attached").apply { mkdirs() }
    private val cacheDir: File = File(context.cacheDir, "lyrics_cache").apply { mkdirs() }

    /**
     * Loads lyrics for a track using priority order:
     * 1. User-attached / saved lyrics for this track
     * 2. Sidecar .lrc or .txt file next to local audio file
     * 3. Embedded audio tags (ID3v2 USLT, FLAC Vorbis LYRICS, MP4/M4A ©lyr)
     * 4. Cached online lookup
     * 5. Automatic LRCLIB internet lookup (synced LRC preferred, plain fallback)
     */
    suspend fun loadLyricsForTrack(track: AudioItem, allowInternet: Boolean = true): LyricsDocument? =
        withContext(Dispatchers.IO) {
            // 1. User-attached lyrics
            loadAttached(track)?.let { return@withContext it }

            // 2. Sidecar .lrc / .txt next to local file
            loadSidecarForLocal(track)?.let { return@withContext it }

            // 3. Embedded tags (MP3 ID3v2 / FLAC / M4A)
            extractEmbeddedLyrics(track)?.let { return@withContext it }

            // 4. Cached online lyrics
            loadCached(track)?.let { return@withContext it }

            // 5. Auto-search LRCLIB online
            if (allowInternet) {
                fetchFromLrcLib(track)?.let { doc ->
                    saveToCache(track, doc)
                    return@withContext doc
                }
            }
            null
        }

    /**
     * Permanently attaches lyrics (LRC or plain text) to a song inside Soundmi,
     * and also writes a sidecar .lrc if the track is on writable local storage.
     */
    suspend fun attachLyricsToTrack(
        track: AudioItem,
        rawText: String,
        writeSidecarIfLocal: Boolean = true
    ): LyricsDocument = withContext(Dispatchers.IO) {
        val cleaned = rawText.trim()
        val parsed = parseLyricsText(cleaned, LyricsOrigin.ATTACHED)

        // Save by URI hash and also by normalized title key
        val uriFile = File(attachedDir, "${keyForUri(track.uri)}.lrc")
        uriFile.writeText(cleaned, Charsets.UTF_8)

        val titleKey = keyForTitle(track)
        if (titleKey.isNotEmpty()) {
            File(attachedDir, "t_$titleKey.lrc").writeText(cleaned, Charsets.UTF_8)
        }

        // Best-effort sidecar .lrc next to writable local file:// track
        if (writeSidecarIfLocal && track.uri.startsWith("file://")) {
            runCatching {
                val audioPath = Uri.parse(track.uri).path
                if (!audioPath.isNullOrBlank()) {
                    val audioFile = File(audioPath)
                    val lrcFile = File(audioFile.parentFile, "${audioFile.nameWithoutExtension}.lrc")
                    if (audioFile.parentFile?.canWrite() == true) {
                        lrcFile.writeText(cleaned, Charsets.UTF_8)
                    }
                }
            }
        }
        parsed
    }

    suspend fun removeAttachedLyrics(track: AudioItem) = withContext(Dispatchers.IO) {
        runCatching { File(attachedDir, "${keyForUri(track.uri)}.lrc").delete() }
        val titleKey = keyForTitle(track)
        if (titleKey.isNotEmpty()) {
            runCatching { File(attachedDir, "t_$titleKey.lrc").delete() }
        }
        runCatching { File(cacheDir, "${keyForUri(track.uri)}.json").delete() }
    }

    /**
     * Searches LRCLIB online for matching synced or plain lyrics.
     */
    suspend fun searchOnline(query: String): Result<List<OnlineLyricCandidate>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty()) return@runCatching emptyList()
            val url = "https://lrclib.net/api/search?q=${URLEncoder.encode(cleanQuery, "UTF-8")}"
            val resp = httpGet(url)
            val arr = JSONArray(resp)
            val list = mutableListOf<OnlineLyricCandidate>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val synced = obj.optString("syncedLyrics", "").ifBlank { null }
                val plain = obj.optString("plainLyrics", "").ifBlank { null }
                if (synced == null && plain == null) continue
                list.add(
                    OnlineLyricCandidate(
                        id = obj.optLong("id", i.toLong()),
                        trackName = obj.optString("trackName", "Unknown"),
                        artistName = obj.optString("artistName", ""),
                        albumName = obj.optString("albumName", ""),
                        durationSec = obj.optDouble("duration", 0.0),
                        syncedLyrics = synced,
                        plainLyrics = plain
                    )
                )
            }
            // Prioritize synced results first
            list.sortedByDescending { it.hasSynced }
        }
    }

    fun buildSearchQueryForTrack(track: AudioItem): String {
        val (artist, title) = extractArtistAndTitle(track)
        return listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ").trim()
    }

    // --- Parsing (.lrc & plain) ---

    fun parseLyricsText(raw: String, origin: LyricsOrigin, title: String = "", artist: String = ""): LyricsDocument {
        val text = raw.replace("\r\n", "\n").replace("\r", "\n").trim()
        if (text.isEmpty()) {
            return LyricsDocument(emptyList(), false, LyricsOrigin.NONE, "")
        }

        // Check for LRC offset tag e.g. [offset:500]
        var offsetMs = 0L
        val offsetMatcher = Pattern.compile("\\[offset:([+-]?\\d+)]", Pattern.CASE_INSENSITIVE).matcher(text)
        if (offsetMatcher.find()) {
            offsetMs = offsetMatcher.group(1)?.toLongOrNull() ?: 0L
        }

        val tsPattern = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]")
        val syncedLines = mutableListOf<LyricLine>()

        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val matcher = tsPattern.matcher(line)
            val timestamps = mutableListOf<Long>()
            var lastEnd = 0
            while (matcher.find()) {
                val min = matcher.group(1)?.toLongOrNull() ?: 0L
                val sec = matcher.group(2)?.toLongOrNull() ?: 0L
                val fracRaw = matcher.group(3) ?: "0"
                val millis = when (fracRaw.length) {
                    1 -> fracRaw.toLong() * 100L
                    2 -> fracRaw.toLong() * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                val total = (min * 60_000L + sec * 1_000L + millis - offsetMs).coerceAtLeast(0L)
                timestamps.add(total)
                lastEnd = matcher.end()
            }
            if (timestamps.isNotEmpty()) {
                val lyricBody = line.substring(lastEnd).trim()
                if (lyricBody.isNotEmpty()) {
                    for (t in timestamps) {
                        syncedLines.add(LyricLine(t, lyricBody))
                    }
                }
            }
        }

        if (syncedLines.size >= 2) {
            syncedLines.sortBy { it.timeMs }
            val finalOrigin = if (origin == LyricsOrigin.ONLINE_PLAIN) LyricsOrigin.ONLINE_SYNCED else origin
            return LyricsDocument(
                lines = syncedLines,
                isSynced = true,
                origin = finalOrigin,
                rawText = text,
                matchedTitle = title,
                matchedArtist = artist
            )
        }

        // Plain unsynced lyrics
        val plainLines = text.lines()
            .map { it.trim() }
            .filter { !it.matches(Regex("^\\[[a-zA-Z]{2,6}:.*]$")) }
            .map { LyricLine(-1L, it) }
        return LyricsDocument(
            lines = plainLines,
            isSynced = false,
            origin = origin,
            rawText = text,
            matchedTitle = title,
            matchedArtist = artist
        )
    }

    // --- Internal Lookup Stages ---

    private fun loadAttached(track: AudioItem): LyricsDocument? {
        val byUri = File(attachedDir, "${keyForUri(track.uri)}.lrc")
        if (byUri.exists() && byUri.length() > 0) {
            return parseLyricsText(byUri.readText(Charsets.UTF_8), LyricsOrigin.ATTACHED)
        }
        val titleKey = keyForTitle(track)
        if (titleKey.isNotEmpty()) {
            val byTitle = File(attachedDir, "t_$titleKey.lrc")
            if (byTitle.exists() && byTitle.length() > 0) {
                return parseLyricsText(byTitle.readText(Charsets.UTF_8), LyricsOrigin.ATTACHED)
            }
        }
        return null
    }

    private fun loadSidecarForLocal(track: AudioItem): LyricsDocument? {
        if (!track.uri.startsWith("file://")) return null
        val path = Uri.parse(track.uri).path ?: return null
        val audioFile = File(path)
        val parent = audioFile.parentFile ?: return null
        val base = audioFile.nameWithoutExtension
        for (ext in listOf("lrc", "LRC", "txt")) {
            val sidecar = File(parent, "$base.$ext")
            if (sidecar.exists() && sidecar.canRead() && sidecar.length() in 1..512_000) {
                val txt = runCatching { sidecar.readText(Charsets.UTF_8) }.getOrNull()
                if (!txt.isNullOrBlank()) {
                    return parseLyricsText(txt, LyricsOrigin.SIDECAR)
                }
            }
        }
        return null
    }

    private fun loadCached(track: AudioItem): LyricsDocument? {
        val file = File(cacheDir, "${keyForUri(track.uri)}.json")
        if (!file.exists()) return null
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val raw = obj.optString("raw", "")
            val origin = runCatching { LyricsOrigin.valueOf(obj.optString("origin", "ONLINE_PLAIN")) }
                .getOrDefault(LyricsOrigin.ONLINE_PLAIN)
            if (raw.isBlank()) null
            else parseLyricsText(
                raw,
                origin,
                obj.optString("title", ""),
                obj.optString("artist", "")
            )
        }.getOrNull()
    }

    private fun saveToCache(track: AudioItem, doc: LyricsDocument) {
        runCatching {
            val obj = JSONObject().apply {
                put("raw", doc.rawText)
                put("origin", doc.origin.name)
                put("title", doc.matchedTitle)
                put("artist", doc.matchedArtist)
            }
            File(cacheDir, "${keyForUri(track.uri)}.json").writeText(obj.toString(), Charsets.UTF_8)
        }
    }

    private fun fetchFromLrcLib(track: AudioItem): LyricsDocument? {
        val (artist, title) = extractArtistAndTitle(track)
        if (title.isBlank()) return null

        // 1. Try exact /api/get when we have artist + title
        if (artist.isNotBlank()) {
            val exact = runCatching {
                val url = buildString {
                    append("https://lrclib.net/api/get?track_name=")
                    append(URLEncoder.encode(title, "UTF-8"))
                    append("&artist_name=")
                    append(URLEncoder.encode(artist, "UTF-8"))
                    if (track.durationMs > 5_000L) {
                        append("&duration=").append(track.durationMs / 1000L)
                    }
                }
                val resp = httpGet(url)
                val obj = JSONObject(resp)
                val synced = obj.optString("syncedLyrics", "").ifBlank { null }
                val plain = obj.optString("plainLyrics", "").ifBlank { null }
                when {
                    synced != null -> parseLyricsText(
                        synced,
                        LyricsOrigin.ONLINE_SYNCED,
                        obj.optString("trackName", title),
                        obj.optString("artistName", artist)
                    )
                    plain != null -> parseLyricsText(
                        plain,
                        LyricsOrigin.ONLINE_PLAIN,
                        obj.optString("trackName", title),
                        obj.optString("artistName", artist)
                    )
                    else -> null
                }
            }.getOrNull()
            if (exact != null) return exact
        }

        // 2. Fallback to /api/search?q=...
        val query = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ")
        return runCatching {
            val url = "https://lrclib.net/api/search?q=${URLEncoder.encode(query, "UTF-8")}"
            val resp = httpGet(url)
            val arr = JSONArray(resp)
            var bestPlain: LyricsDocument? = null
            val targetSec = track.durationMs / 1000.0
            for (i in 0 until minOf(arr.length(), 8)) {
                val obj = arr.getJSONObject(i)
                val dur = obj.optDouble("duration", 0.0)
                if (targetSec > 10.0 && dur > 10.0 && kotlin.math.abs(dur - targetSec) > 25.0) {
                    continue
                }
                val synced = obj.optString("syncedLyrics", "").ifBlank { null }
                val plain = obj.optString("plainLyrics", "").ifBlank { null }
                if (synced != null) {
                    return@runCatching parseLyricsText(
                        synced,
                        LyricsOrigin.ONLINE_SYNCED,
                        obj.optString("trackName", title),
                        obj.optString("artistName", artist)
                    )
                }
                if (bestPlain == null && plain != null) {
                    bestPlain = parseLyricsText(
                        plain,
                        LyricsOrigin.ONLINE_PLAIN,
                        obj.optString("trackName", title),
                        obj.optString("artistName", artist)
                    )
                }
            }
            bestPlain
        }.getOrNull()
    }

    // --- Lightweight Embedded Tag Extractor (MP3 ID3v2 USLT, FLAC Vorbis LYRICS, MP4/M4A ©lyr) ---

    private fun extractEmbeddedLyrics(track: AudioItem): LyricsDocument? {
        val rawBytes: ByteArray = when {
            track.uri.startsWith("file://") -> {
                val f = Uri.parse(track.uri).path?.let { File(it) } ?: return null
                if (!f.exists() || !f.canRead()) return null
                runCatching {
                    RandomAccessFile(f, "r").use { raf ->
                        val cap = minOf(raf.length(), 512L * 1024L).toInt()
                        ByteArray(cap).also { raf.readFully(it) }
                    }
                }.getOrNull() ?: return null
            }
            track.uri.startsWith("content://") -> {
                runCatching {
                    context.contentResolver.openInputStream(Uri.parse(track.uri))?.use { ins ->
                        val buf = ByteArray(512 * 1024)
                        var total = 0
                        while (total < buf.size) {
                            val n = ins.read(buf, total, buf.size - total)
                            if (n <= 0) break
                            total += n
                        }
                        buf.copyOf(total)
                    }
                }.getOrNull() ?: return null
            }
            else -> return null
        }

        if (rawBytes.size < 16) return null

        // MP3 ID3v2 header
        if (rawBytes[0] == 'I'.code.toByte() && rawBytes[1] == 'D'.code.toByte() && rawBytes[2] == '3'.code.toByte()) {
            parseId3v2Uslt(rawBytes)?.let { return parseLyricsText(it, LyricsOrigin.EMBEDDED) }
        }
        // FLAC fLaC header
        if (rawBytes[0] == 'f'.code.toByte() && rawBytes[1] == 'L'.code.toByte() &&
            rawBytes[2] == 'a'.code.toByte() && rawBytes[3] == 'C'.code.toByte()
        ) {
            parseFlacLyrics(rawBytes)?.let { return parseLyricsText(it, LyricsOrigin.EMBEDDED) }
        }
        // MP4 / M4A ©lyr atom
        parseMp4LyricsAtom(rawBytes)?.let { return parseLyricsText(it, LyricsOrigin.EMBEDDED) }

        return null
    }

    private fun parseId3v2Uslt(data: ByteArray): String? {
        val majorVer = data[3].toInt() and 0xFF
        val tagSize = syncsafeInt(data, 6)
        val end = minOf(data.size, 10 + tagSize)
        var pos = 10
        // Skip extended header if present
        if ((data[5].toInt() and 0x40) != 0 && pos + 4 <= end) {
            val extSize = if (majorVer >= 4) syncsafeInt(data, pos) else bigEndianInt(data, pos)
            pos += extSize
        }
        while (pos + 10 <= end) {
            val frameId = String(data, pos, 4, Charsets.ISO_8859_1)
            if (frameId[0].code == 0) break
            val frameSize = if (majorVer >= 4) syncsafeInt(data, pos + 4) else bigEndianInt(data, pos + 4)
            if (frameSize <= 0 || pos + 10 + frameSize > end) break
            if (frameId == "USLT" && frameSize > 5) {
                val encoding = data[pos + 10].toInt() and 0xFF
                var bodyPos = pos + 14 // skip encoding (1) + language (3)
                val bodyEnd = pos + 10 + frameSize
                // Skip null-terminated content descriptor
                if (encoding == 1 || encoding == 2) {
                    while (bodyPos + 1 < bodyEnd && !(data[bodyPos] == 0.toByte() && data[bodyPos + 1] == 0.toByte())) {
                        bodyPos += 2
                    }
                    bodyPos += 2
                } else {
                    while (bodyPos < bodyEnd && data[bodyPos] != 0.toByte()) bodyPos++
                    bodyPos += 1
                }
                if (bodyPos < bodyEnd) {
                    val charset: Charset = when (encoding) {
                        1 -> Charsets.UTF_16
                        2 -> Charsets.UTF_16BE
                        3 -> Charsets.UTF_8
                        else -> Charsets.ISO_8859_1
                    }
                    val text = String(data, bodyPos, bodyEnd - bodyPos, charset).trim('\u0000', ' ', '\n', '\r')
                    if (text.isNotBlank()) return text
                }
            }
            pos += 10 + frameSize
        }
        return null
    }

    private fun parseFlacLyrics(data: ByteArray): String? {
        var pos = 4
        while (pos + 4 <= data.size) {
            val header = data[pos].toInt() and 0xFF
            val isLast = (header and 0x80) != 0
            val blockType = header and 0x7F
            val len = ((data[pos + 1].toInt() and 0xFF) shl 16) or
                ((data[pos + 2].toInt() and 0xFF) shl 8) or
                (data[pos + 3].toInt() and 0xFF)
            pos += 4
            if (pos + len > data.size) break
            if (blockType == 4) { // VORBIS_COMMENT
                var p = pos
                if (p + 4 > pos + len) break
                val vendorLen = littleEndianInt(data, p)
                p += 4 + vendorLen
                if (p + 4 > pos + len) break
                val commentCount = littleEndianInt(data, p)
                p += 4
                for (i in 0 until commentCount) {
                    if (p + 4 > pos + len) break
                    val cLen = littleEndianInt(data, p)
                    p += 4
                    if (cLen < 0 || p + cLen > pos + len) break
                    val comment = String(data, p, cLen, Charsets.UTF_8)
                    val eq = comment.indexOf('=')
                    if (eq > 0) {
                        val key = comment.substring(0, eq).uppercase()
                        if (key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "SYNCEDLYRICS") {
                            val value = comment.substring(eq + 1).trim()
                            if (value.isNotBlank()) return value
                        }
                    }
                    p += cLen
                }
            }
            pos += len
            if (isLast) break
        }
        return null
    }

    private fun parseMp4LyricsAtom(data: ByteArray): String? {
        // Scan for ©lyr (0xA9 'l' 'y' 'r') followed by 'data' atom
        for (i in 4 until data.size - 24) {
            if (data[i] == 0xA9.toByte() &&
                data[i + 1] == 'l'.code.toByte() &&
                data[i + 2] == 'y'.code.toByte() &&
                data[i + 3] == 'r'.code.toByte()
            ) {
                val dataAtomStart = i + 4
                if (dataAtomStart + 16 < data.size &&
                    data[dataAtomStart + 4] == 'd'.code.toByte() &&
                    data[dataAtomStart + 5] == 'a'.code.toByte() &&
                    data[dataAtomStart + 6] == 't'.code.toByte() &&
                    data[dataAtomStart + 7] == 'a'.code.toByte()
                ) {
                    val atomSize = bigEndianInt(data, dataAtomStart)
                    val textLen = atomSize - 16
                    if (textLen > 0 && dataAtomStart + 16 + textLen <= data.size) {
                        val text = String(data, dataAtomStart + 16, textLen, Charsets.UTF_8).trim()
                        if (text.isNotBlank()) return text
                    }
                }
            }
        }
        return null
    }

    private fun extractArtistAndTitle(track: AudioItem): Pair<String, String> {
        var rawTitle = track.title
            .replace(Regex("\\[(?:Official|Lyrics|Audio|HD|HQ|FLAC|MP3|Video).*?]", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\((?:Official|Lyrics|Audio|HD|HQ|Video).*?\\)", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^\\d{1,3}\\s*[.-]\\s*"), "") // strip leading track number "01 - "
            .trim()

        // If title contains "Artist - Song", split cleanly
        var artist = ""
        val dashIdx = rawTitle.indexOf(" - ")
        if (dashIdx > 0) {
            artist = rawTitle.substring(0, dashIdx).trim()
            rawTitle = rawTitle.substring(dashIdx + 3).trim()
        }

        if (artist.isBlank()) {
            val sub = track.subtitle.substringBefore(" · ").trim()
            val genericSubs = setOf(
                "local library", "google drive", "shared google drive", "dlna media server",
                "smb share", "webdav", "local network http", "playlist stream", "opened externally",
                "selected folder", "bluetooth received", "wi-fi cast"
            )
            if (sub.isNotBlank() && sub.lowercase() !in genericSubs && !sub.startsWith("http", true)) {
                artist = sub
            }
        }
        return artist to rawTitle
    }

    private fun keyForUri(uri: String): String = sha256(uri).take(24)

    private fun keyForTitle(track: AudioItem): String {
        val (artist, title) = extractArtistAndTitle(track)
        val norm = "${artist.lowercase()}_${title.lowercase()}".replace(Regex("[^a-z0-9]+"), "_").trim('_')
        return if (norm.length < 3) "" else sha256(norm).take(20)
    }

    private fun sha256(input: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private fun syncsafeInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7F) shl 21) or
            ((b[o + 1].toInt() and 0x7F) shl 14) or
            ((b[o + 2].toInt() and 0x7F) shl 7) or
            (b[o + 3].toInt() and 0x7F)

    private fun bigEndianInt(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or
            ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or
            (b[o + 3].toInt() and 0xFF)

    private fun littleEndianInt(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 12_000
            setRequestProperty("User-Agent", "Soundmi/1.0 (Android TV)")
            setRequestProperty("Accept", "application/json")
        }
        return try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
