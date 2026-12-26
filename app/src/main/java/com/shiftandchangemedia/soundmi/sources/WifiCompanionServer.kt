package com.shiftandchangemedia.soundmi.sources

import android.content.Context
import android.net.Uri
import com.shiftandchangemedia.soundmi.model.AudioItem
import com.shiftandchangemedia.soundmi.model.NetworkServerType
import com.shiftandchangemedia.soundmi.model.SavedNetworkServer
import com.shiftandchangemedia.soundmi.model.SourceType
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.UUID
import kotlin.concurrent.thread

interface CompanionCallbacks {
    fun getNowPlayingJson(): JSONObject
    fun onRemoteCommand(cmd: String)
    fun onRemoteAudioUploaded(item: AudioItem)
    fun onRemoteDriveLinkAdded(url: String, name: String)
    fun onRemoteLanServerAdded(server: SavedNetworkServer)
    fun onRemoteLyricsAttached(rawLyrics: String)
}

/**
 * Tiny zero-dependency embedded HTTP server so users can open http://<tv-ip>:8765 on their phone/PC
 * to cast local audio files, paste Google Drive or NAS links, and control playback on Fire TV Stick.
 */
class WifiCompanionServer(
    private val context: Context,
    private val callbacks: CompanionCallbacks
) {
    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null
    var port: Int = 8765
        private set

    fun start(): String? {
        if (running) return getAddressUrl()
        val ports = listOf(8765, 8766, 8767, 8889)
        for (p in ports) {
            val sock = runCatching { ServerSocket(p) }.getOrNull()
            if (sock != null) {
                serverSocket = sock
                port = p
                running = true
                thread(name = "SoundmiCompanion", isDaemon = true) {
                    while (running) {
                        val client = runCatching { sock.accept() }.getOrNull() ?: break
                        thread(isDaemon = true) { handleClient(client) }
                    }
                }
                return getAddressUrl()
            }
        }
        return null
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    fun getLocalIpAddress(): String? {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress
                        if (!ip.isNullOrBlank()) return ip
                    }
                }
            }
            null
        }.getOrNull()
    }

    fun getAddressUrl(): String? {
        val ip = getLocalIpAddress() ?: return null
        return "http://$ip:$port"
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 30_000
            val input = BufferedInputStream(s.getInputStream())
            val output = s.getOutputStream()

            val requestLine = readLineCrLf(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val fullPath = parts[1]
            val path = fullPath.substringBefore('?')
            val query = fullPath.substringAfter('?', "")

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLineCrLf(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }
            val contentLength = headers["content-length"]?.toLongOrNull() ?: 0L

            when {
                method == "GET" && (path == "/" || path == "/index.html") -> {
                    sendResponse(output, 200, "text/html; charset=utf-8", COMPANION_HTML.toByteArray())
                }
                method == "GET" && path == "/api/status" -> {
                    val json = callbacks.getNowPlayingJson().toString()
                    sendResponse(output, 200, "application/json", json.toByteArray())
                }
                method == "POST" && path == "/api/cmd" -> {
                    val body = readBytes(input, contentLength).toString(Charsets.UTF_8)
                    val cmd = runCatching { JSONObject(body).optString("cmd") }.getOrDefault("")
                    if (cmd.isNotBlank()) callbacks.onRemoteCommand(cmd)
                    sendResponse(output, 200, "application/json", """{"ok":true}""".toByteArray())
                }
                method == "POST" && path == "/api/drive" -> {
                    val body = readBytes(input, contentLength).toString(Charsets.UTF_8)
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    val url = json?.optString("url").orEmpty()
                    val name = json?.optString("name").orEmpty()
                    if (url.isNotBlank()) {
                        callbacks.onRemoteDriveLinkAdded(url, name)
                        sendResponse(output, 200, "application/json", """{"ok":true}""".toByteArray())
                    } else {
                        sendResponse(output, 400, "application/json", """{"error":"Missing url"}""".toByteArray())
                    }
                }
                method == "POST" && path == "/api/lan" -> {
                    val body = readBytes(input, contentLength).toString(Charsets.UTF_8)
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    val url = json?.optString("url").orEmpty().trim()
                    val name = json?.optString("name").orEmpty().trim().ifEmpty { "Network Source" }
                    val typeStr = json?.optString("type", "WEBDAV") ?: "WEBDAV"
                    val type = runCatching { NetworkServerType.valueOf(typeStr) }
                        .getOrDefault(NetworkServerType.WEBDAV)
                    if (url.isNotBlank()) {
                        callbacks.onRemoteLanServerAdded(
                            SavedNetworkServer(
                                id = UUID.randomUUID().toString(),
                                name = name,
                                type = type,
                                url = url,
                                username = json?.optString("username").orEmpty(),
                                password = json?.optString("password").orEmpty()
                            )
                        )
                        sendResponse(output, 200, "application/json", """{"ok":true}""".toByteArray())
                    } else {
                        sendResponse(output, 400, "application/json", """{"error":"Missing url"}""".toByteArray())
                    }
                }
                method == "POST" && path == "/api/upload" -> {
                    val rawName = parseQueryParam(query, "name") ?: "cast_${System.currentTimeMillis()}.mp3"
                    val safeName = rawName.replace(Regex("[^a-zA-Z0-9._ -]"), "_")
                    val dir = File(context.filesDir, "wifi_cast").apply { mkdirs() }
                    val outFile = File(dir, safeName)
                    var written = 0L
                    FileOutputStream(outFile).use { fos ->
                        val buf = ByteArray(16384)
                        var remaining = contentLength
                        while (remaining > 0) {
                            val toRead = minOf(buf.size.toLong(), remaining).toInt()
                            val n = input.read(buf, 0, toRead)
                            if (n <= 0) break
                            fos.write(buf, 0, n)
                            remaining -= n
                            written += n
                        }
                    }
                    val item = AudioItem(
                        id = "wifi_${outFile.name.hashCode()}_${System.currentTimeMillis()}",
                        title = AudioUtils.stripExtension(safeName),
                        subtitle = "Wi-Fi Cast · ${AudioUtils.formatSize(written)}",
                        uri = Uri.fromFile(outFile).toString(),
                        source = SourceType.WIFI_CAST,
                        format = AudioUtils.formatBadge(safeName),
                        sizeBytes = written
                    )
                    callbacks.onRemoteAudioUploaded(item)
                    sendResponse(output, 200, "application/json", """{"ok":true,"bytes":$written}""".toByteArray())
                }
                method == "POST" && path == "/api/lyrics" -> {
                    val body = readBytes(input, contentLength).toString(Charsets.UTF_8)
                    val lyrics = runCatching { JSONObject(body).optString("lyrics") }
                        .getOrDefault(body)
                        .trim()
                    if (lyrics.isNotBlank()) {
                        callbacks.onRemoteLyricsAttached(lyrics)
                        sendResponse(output, 200, "application/json", """{"ok":true}""".toByteArray())
                    } else {
                        sendResponse(output, 400, "application/json", """{"error":"Empty lyrics"}""".toByteArray())
                    }
                }
                else -> {
                    sendResponse(output, 404, "text/plain", "Not Found".toByteArray())
                }
            }
        }
    }

    private fun readLineCrLf(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString("UTF-8")
            }
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            baos.write(b)
            prev = b
        }
    }

    private fun readBytes(input: BufferedInputStream, length: Long): ByteArray {
        val cap = length.coerceIn(0, 1024 * 1024).toInt()
        val out = ByteArray(cap)
        var read = 0
        while (read < cap) {
            val n = input.read(out, read, cap - read)
            if (n <= 0) break
            read += n
        }
        return out
    }

    private fun parseQueryParam(query: String, key: String): String? {
        for (pair in query.split("&")) {
            val idx = pair.indexOf('=')
            if (idx > 0 && pair.substring(0, idx) == key) {
                return runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrNull()
            }
        }
        return null
    }

    private fun sendResponse(out: OutputStream, status: Int, contentType: String, body: ByteArray) {
        val statusText = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            else -> "Not Found"
        }
        val header = "HTTP/1.1 $status $statusText\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        out.write(header.toByteArray())
        out.write(body)
        out.flush()
    }

    companion object {
        private val COMPANION_HTML = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>Soundmi Wi-Fi Remote</title>
            <style>
              body{margin:0;font-family:-apple-system,system-ui,sans-serif;background:#0b0f17;color:#eef2ff;padding:18px;max-width:560px;margin:auto}
              h1{font-size:20px;margin:0 0 4px;color:#38bdf8}
              p.sub{margin:0 0 16px;color:#94a3b8;font-size:13px}
              .card{background:#141b27;border:1px solid #243044;border-radius:14px;padding:16px;margin-bottom:14px}
              h2{font-size:15px;margin:0 0 10px;color:#e2e8f0}
              .row{display:flex;gap:8px;flex-wrap:wrap}
              button{background:#1e293b;color:#f8fafc;border:1px solid #334155;border-radius:10px;padding:10px 14px;font-size:14px;font-weight:600;cursor:pointer;flex:1}
              button.primary{background:#0284c7;border-color:#38bdf8}
              input,select,textarea{width:100%;box-sizing:border-box;background:#0b0f17;color:#f8fafc;border:1px solid #334155;border-radius:10px;padding:10px;margin-bottom:8px;font-size:14px}
              #nowTitle{font-weight:700;font-size:16px}
              #nowSub{color:#94a3b8;font-size:13px;margin-top:2px}
              .status{font-size:12px;color:#38bdf8;margin-top:6px;min-height:16px}
            </style>
            </head>
            <body>
              <h1>Soundmi Wi-Fi Companion</h1>
              <p class="sub">Control your TV / Tablet, send music &amp; attach lyrics over local Wi-Fi</p>

              <div class="card">
                <div id="nowTitle">Ready</div>
                <div id="nowSub">Waiting for playback...</div>
                <div class="row" style="margin-top:12px">
                  <button onclick="cmd('prev')">Prev</button>
                  <button class="primary" onclick="cmd('toggle')">Play / Pause</button>
                  <button onclick="cmd('next')">Next</button>
                </div>
                <div class="row" style="margin-top:8px">
                  <button onclick="cmd('vol_down')">Vol -</button>
                  <button onclick="cmd('vol_up')">Vol +</button>
                  <button onclick="cmd('theater')">Theater Mode</button>
                </div>
              </div>

              <div class="card">
                <h2>Attach Lyrics (.lrc or Plain Text) to Current Song</h2>
                <input type="file" id="lrcFile" accept=".lrc,.txt,text/plain" onchange="loadLrcFile()">
                <textarea id="lrcText" rows="5" placeholder="Paste synced [00:12.34] .lrc lyrics or plain lyrics here..."></textarea>
                <button class="primary" style="width:100%" onclick="sendLyrics()">Attach &amp; Save to Current Song</button>
                <div class="status" id="lrcStatus"></div>
              </div>

              <div class="card">
                <h2>Cast Audio File to TV / Tablet</h2>
                <input type="file" id="audioFile" accept="audio/*">
                <button class="primary" style="width:100%" onclick="uploadAudio()">Send &amp; Play Now</button>
                <div class="status" id="upStatus"></div>
              </div>

              <div class="card">
                <h2>Send Google Drive Link</h2>
                <input id="driveName" placeholder="Label (e.g. Chill Mix)">
                <input id="driveUrl" placeholder="Paste Google Drive file or folder link">
                <button class="primary" style="width:100%" onclick="addDrive()">Add to Soundmi</button>
                <div class="status" id="driveStatus"></div>
              </div>

              <div class="card">
                <h2>Add Local Network Source (SMB / WebDAV / Stream)</h2>
                <select id="lanType">
                  <option value="SMB">SMB / Windows / NAS Share</option>
                  <option value="WEBDAV">WebDAV / HTTP Folder</option>
                  <option value="STREAM">Direct Stream / M3U Radio</option>
                </select>
                <input id="lanName" placeholder="Server Name (e.g. Home NAS)">
                <input id="lanUrl" placeholder="smb://192.168.1.10/Music or http://...">
                <input id="lanUser" placeholder="Username (optional)">
                <input id="lanPass" type="password" placeholder="Password (optional)">
                <button class="primary" style="width:100%" onclick="addLan()">Save Network Source</button>
                <div class="status" id="lanStatus"></div>
              </div>

            <script>
              async function refresh(){
                try{
                  const r = await fetch('/api/status');
                  const d = await r.json();
                  document.getElementById('nowTitle').textContent = d.title || 'Nothing Playing';
                  document.getElementById('nowSub').textContent = (d.subtitle || '') + (d.playing ? ' • Playing' : ' • Paused');
                }catch(e){}
              }
              async function cmd(c){
                await fetch('/api/cmd',{method:'POST',body:JSON.stringify({cmd:c})});
                setTimeout(refresh,250);
              }
              function loadLrcFile(){
                const f = document.getElementById('lrcFile').files[0];
                if(!f) return;
                const reader = new FileReader();
                reader.onload = () => { document.getElementById('lrcText').value = reader.result || ''; };
                reader.readAsText(f);
              }
              async function sendLyrics(){
                const txt = document.getElementById('lrcText').value.trim();
                const st = document.getElementById('lrcStatus');
                if(!txt){ st.textContent='Paste lyrics or choose a .lrc file first.'; return; }
                const r = await fetch('/api/lyrics',{method:'POST',body:JSON.stringify({lyrics:txt})});
                st.textContent = r.ok ? 'Lyrics attached & saved to song!' : 'Failed to attach lyrics';
              }
              async function uploadAudio(){
                const inp = document.getElementById('audioFile');
                const st = document.getElementById('upStatus');
                if(!inp.files.length){ st.textContent='Choose an audio file first.'; return; }
                const f = inp.files[0];
                st.textContent='Uploading '+f.name+'...';
                const r = await fetch('/api/upload?name='+encodeURIComponent(f.name),{method:'POST',body:f});
                st.textContent = r.ok ? 'Sent & playing on Soundmi!' : 'Upload failed';
                setTimeout(refresh,500);
              }
              async function addDrive(){
                const url = document.getElementById('driveUrl').value.trim();
                const name = document.getElementById('driveName').value.trim();
                const st = document.getElementById('driveStatus');
                if(!url){ st.textContent='Paste a Drive URL first.'; return; }
                const r = await fetch('/api/drive',{method:'POST',body:JSON.stringify({url,name})});
                st.textContent = r.ok ? 'Added to Google Drive tab!' : 'Invalid link';
              }
              async function addLan(){
                const payload = {
                  type: document.getElementById('lanType').value,
                  name: document.getElementById('lanName').value.trim(),
                  url: document.getElementById('lanUrl').value.trim(),
                  username: document.getElementById('lanUser').value.trim(),
                  password: document.getElementById('lanPass').value
                };
                const st = document.getElementById('lanStatus');
                if(!payload.url){ st.textContent='Enter server URL first.'; return; }
                const r = await fetch('/api/lan',{method:'POST',body:JSON.stringify(payload)});
                st.textContent = r.ok ? 'Saved to Local Network tab!' : 'Failed to save';
              }
              refresh();
              setInterval(refresh, 3000);
            </script>
            </body>
            </html>
        """.trimIndent()
    }
}
