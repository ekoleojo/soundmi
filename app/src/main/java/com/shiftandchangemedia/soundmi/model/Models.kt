package com.shiftandchangemedia.soundmi.model

import org.json.JSONObject

enum class SourceType(val badge: String) {
    LOCAL("LOCAL"),
    GOOGLE_DRIVE("DRIVE"),
    LAN_DLNA("DLNA"),
    LAN_SMB("SMB"),
    LAN_WEBDAV("WEBDAV"),
    LAN_STREAM("STREAM"),
    WIFI_CAST("WI-FI"),
    BLUETOOTH("BT")
}

data class AudioItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val uri: String,
    val source: SourceType,
    val isFolder: Boolean = false,
    val durationMs: Long = 0L,
    val format: String = "",
    val sizeBytes: Long = 0L,
    val artworkUri: String? = null,
    val httpHeaders: Map<String, String> = emptyMap(),
    val smbUsername: String? = null,
    val smbPassword: String? = null,
    val smbDomain: String? = null,
    val extraId: String? = null // e.g., Drive file/folder ID or DLNA objectId
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("subtitle", subtitle)
        put("uri", uri)
        put("source", source.name)
        put("isFolder", isFolder)
        put("durationMs", durationMs)
        put("format", format)
        put("sizeBytes", sizeBytes)
        if (artworkUri != null) put("artworkUri", artworkUri)
        if (extraId != null) put("extraId", extraId)
    }

    companion object {
        fun fromJson(obj: JSONObject): AudioItem = AudioItem(
            id = obj.optString("id"),
            title = obj.optString("title", "Untitled"),
            subtitle = obj.optString("subtitle", ""),
            uri = obj.optString("uri"),
            source = runCatching { SourceType.valueOf(obj.optString("source", "LOCAL")) }
                .getOrDefault(SourceType.LOCAL),
            isFolder = obj.optBoolean("isFolder", false),
            durationMs = obj.optLong("durationMs", 0L),
            format = obj.optString("format", ""),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            artworkUri = obj.optString("artworkUri", "").ifEmpty { null },
            extraId = obj.optString("extraId", "").ifEmpty { null }
        )
    }
}

enum class NetworkServerType(val label: String) {
    SMB("SMB / NAS"),
    WEBDAV("WebDAV / HTTP"),
    STREAM("Stream / M3U")
}

data class SavedNetworkServer(
    val id: String,
    val name: String,
    val type: NetworkServerType,
    val url: String, // e.g. smb://192.168.1.5/Music/ or http://192.168.1.5:8080/music/
    val username: String = "",
    val password: String = "",
    val domain: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("type", type.name)
        put("url", url)
        put("username", username)
        put("password", password)
        put("domain", domain)
    }

    companion object {
        fun fromJson(obj: JSONObject): SavedNetworkServer = SavedNetworkServer(
            id = obj.optString("id"),
            name = obj.optString("name", "Network Share"),
            type = runCatching { NetworkServerType.valueOf(obj.optString("type", "WEBDAV")) }
                .getOrDefault(NetworkServerType.WEBDAV),
            url = obj.optString("url"),
            username = obj.optString("username", ""),
            password = obj.optString("password", ""),
            domain = obj.optString("domain", "")
        )
    }
}

data class SavedDriveLink(
    val id: String,
    val name: String,
    val driveId: String,
    val isFolder: Boolean
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("driveId", driveId)
        put("isFolder", isFolder)
    }

    companion object {
        fun fromJson(obj: JSONObject): SavedDriveLink = SavedDriveLink(
            id = obj.optString("id"),
            name = obj.optString("name", "Drive Item"),
            driveId = obj.optString("driveId"),
            isFolder = obj.optBoolean("isFolder", false)
        )
    }
}
