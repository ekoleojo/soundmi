package com.shiftandchangemedia.soundmi.sources

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.shiftandchangemedia.soundmi.model.AudioItem
import com.shiftandchangemedia.soundmi.model.SourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class LocalAudioSource(private val context: Context) {

    suspend fun scanMediaStore(): List<AudioItem> = withContext(Dispatchers.IO) {
        val result = mutableListOf<AudioItem>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DISPLAY_NAME
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} > 5000"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        id
                    )
                    val title = cursor.getString(titleCol).orEmpty().ifBlank {
                        AudioUtils.stripExtension(cursor.getString(nameCol).orEmpty())
                    }
                    val artist = cursor.getString(artistCol).orEmpty()
                        .let { if (it == "<unknown>") "" else it }
                    val album = cursor.getString(albumCol).orEmpty()
                    val albumId = cursor.getLong(albumIdCol)
                    val duration = cursor.getLong(durationCol)
                    val size = cursor.getLong(sizeCol)
                    val displayName = cursor.getString(nameCol).orEmpty()

                    val subtitle = listOf(artist, album).filter { it.isNotBlank() }
                        .joinToString(" · ")
                        .ifBlank { "Local Library" }

                    val artUri = if (albumId > 0) {
                        ContentUris.withAppendedId(
                            Uri.parse("content://media/external/audio/albumart"),
                            albumId
                        ).toString()
                    } else null

                    result.add(
                        AudioItem(
                            id = "local_$id",
                            title = title,
                            subtitle = subtitle,
                            uri = contentUri.toString(),
                            source = SourceType.LOCAL,
                            isFolder = false,
                            durationMs = duration,
                            format = AudioUtils.formatBadge(displayName),
                            sizeBytes = size,
                            artworkUri = artUri
                        )
                    )
                }
            }
        }
        result
    }

    /**
     * Lists root storage volumes including Internal Storage and USB OTG / SD drives (great for Fire TV Stick).
     */
    suspend fun getStorageRoots(): List<AudioItem> = withContext(Dispatchers.IO) {
        val roots = mutableListOf<AudioItem>()
        val seen = mutableSetOf<String>()

        fun addRoot(file: File, label: String, subtitle: String) {
            if (file.exists() && file.canRead() && seen.add(file.absolutePath)) {
                roots.add(
                    AudioItem(
                        id = "dir_${file.absolutePath}",
                        title = label,
                        subtitle = subtitle,
                        uri = file.absolutePath,
                        source = SourceType.LOCAL,
                        isFolder = true,
                        format = "DIR"
                    )
                )
            }
        }

        val extDir = Environment.getExternalStorageDirectory()
        if (extDir != null) {
            addRoot(File(extDir, "Music"), "Music Folder", "${extDir.absolutePath}/Music")
            addRoot(File(extDir, "Download"), "Downloads", "${extDir.absolutePath}/Download")
            addRoot(extDir, "Internal Storage", extDir.absolutePath)
        }

        // Check USB / SD mounts under /storage and /mnt
        listOf(File("/storage"), File("/mnt/media_rw"), File("/mnt/usb")).forEach { mountParent ->
            mountParent.listFiles()?.forEach { child ->
                val name = child.name
                if (child.isDirectory && name != "emulated" && name != "self" && child.canRead()) {
                    addRoot(child, "USB / External ($name)", child.absolutePath)
                }
            }
        }

        // Also app-specific Wi-Fi received folder
        val receivedDir = File(context.filesDir, "wifi_cast")
        if (receivedDir.exists() && (receivedDir.listFiles()?.isNotEmpty() == true)) {
            addRoot(receivedDir, "Wi-Fi Cast Uploads", "Received via Companion Web UI")
        }

        roots
    }

    suspend fun browseDirectory(path: String): List<AudioItem> = withContext(Dispatchers.IO) {
        val dir = File(path)
        if (!dir.exists() || !dir.isDirectory) return@withContext emptyList()
        val entries = dir.listFiles() ?: return@withContext emptyList()

        val folders = mutableListOf<AudioItem>()
        val files = mutableListOf<AudioItem>()

        for (f in entries) {
            if (f.name.startsWith(".")) continue
            if (f.isDirectory && f.canRead()) {
                val count = runCatching { f.list()?.size ?: 0 }.getOrDefault(0)
                folders.add(
                    AudioItem(
                        id = "dir_${f.absolutePath}",
                        title = f.name,
                        subtitle = "$count items",
                        uri = f.absolutePath,
                        source = SourceType.LOCAL,
                        isFolder = true,
                        format = "DIR"
                    )
                )
            } else if (f.isFile && AudioUtils.isAudioFile(f.name)) {
                files.add(
                    AudioItem(
                        id = "file_${f.absolutePath}",
                        title = AudioUtils.stripExtension(f.name),
                        subtitle = dir.name + if (f.length() > 0) " · ${AudioUtils.formatSize(f.length())}" else "",
                        uri = Uri.fromFile(f).toString(),
                        source = SourceType.LOCAL,
                        isFolder = false,
                        format = AudioUtils.formatBadge(f.name),
                        sizeBytes = f.length()
                    )
                )
            }
        }

        folders.sortBy { it.title.lowercase() }
        files.sortBy { it.title.lowercase() }
        folders + files
    }

    /**
     * Browse a Storage Access Framework (SAF) tree URI chosen via Android folder picker.
     */
    suspend fun browseSafTree(treeUriStr: String, parentDocId: String? = null): List<AudioItem> =
        withContext(Dispatchers.IO) {
            val treeUri = Uri.parse(treeUriStr)
            val docId = parentDocId ?: DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )

            val folders = mutableListOf<AudioItem>()
            val files = mutableListOf<AudioItem>()

            runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                    val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)

                    while (c.moveToNext()) {
                        val childId = c.getString(idIdx) ?: continue
                        val name = c.getString(nameIdx) ?: continue
                        val mime = c.getString(mimeIdx) ?: ""
                        val size = if (sizeIdx >= 0 && !c.isNull(sizeIdx)) c.getLong(sizeIdx) else 0L

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            folders.add(
                                AudioItem(
                                    id = "saf_dir_$childId",
                                    title = name,
                                    subtitle = "Folder",
                                    uri = treeUriStr,
                                    source = SourceType.LOCAL,
                                    isFolder = true,
                                    format = "DIR",
                                    extraId = childId
                                )
                            )
                        } else if (mime.startsWith("audio/") || AudioUtils.isAudioFile(name)) {
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            files.add(
                                AudioItem(
                                    id = "saf_$childId",
                                    title = AudioUtils.stripExtension(name),
                                    subtitle = AudioUtils.formatSize(size).ifEmpty { "Selected Folder" },
                                    uri = fileUri.toString(),
                                    source = SourceType.LOCAL,
                                    isFolder = false,
                                    format = AudioUtils.formatBadge(name),
                                    sizeBytes = size
                                )
                            )
                        }
                    }
                }
            }

            folders.sortBy { it.title.lowercase() }
            files.sortBy { it.title.lowercase() }
            folders + files
        }

    /**
     * Scans standard Android Bluetooth received directories for audio files sent over Bluetooth OPP.
     */
    suspend fun scanBluetoothReceivedFiles(): List<AudioItem> = withContext(Dispatchers.IO) {
        val ext = Environment.getExternalStorageDirectory() ?: return@withContext emptyList()
        val candidateDirs = listOf(
            File(ext, "bluetooth"),
            File(ext, "Bluetooth"),
            File(ext, "Download/bluetooth"),
            File(ext, "Download/Bluetooth")
        )
        val result = mutableListOf<AudioItem>()
        for (dir in candidateDirs) {
            if (!dir.exists() || !dir.isDirectory || !dir.canRead()) continue
            dir.listFiles()?.forEach { f ->
                if (f.isFile && AudioUtils.isAudioFile(f.name)) {
                    result.add(
                        AudioItem(
                            id = "bt_file_${f.absolutePath}",
                            title = AudioUtils.stripExtension(f.name),
                            subtitle = "Bluetooth Received · ${AudioUtils.formatSize(f.length())}",
                            uri = Uri.fromFile(f).toString(),
                            source = SourceType.BLUETOOTH,
                            isFolder = false,
                            format = AudioUtils.formatBadge(f.name),
                            sizeBytes = f.length()
                        )
                    )
                }
            }
        }
        result.sortedByDescending { File(Uri.parse(it.uri).path ?: "").lastModified() }
    }
}
