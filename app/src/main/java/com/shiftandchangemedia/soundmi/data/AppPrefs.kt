package com.shiftandchangemedia.soundmi.data

import android.content.Context
import android.content.SharedPreferences
import com.shiftandchangemedia.soundmi.model.AudioItem
import com.shiftandchangemedia.soundmi.model.SavedDriveLink
import com.shiftandchangemedia.soundmi.model.SavedNetworkServer
import org.json.JSONArray

class AppPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("soundmi_prefs", Context.MODE_PRIVATE)

    // --- Equalizer ---
    var eqPresetIndex: Int
        get() = prefs.getInt("eq_preset", 0)
        set(value) = prefs.edit().putInt("eq_preset", value).apply()

    // --- Lyrics ---
    var autoSearchLyricsOnline: Boolean
        get() = prefs.getBoolean("auto_search_lyrics_online", true)
        set(value) = prefs.edit().putBoolean("auto_search_lyrics_online", value).apply()

    // --- Google Drive OAuth & API settings ---
    var driveClientId: String
        get() = prefs.getString("drive_client_id", "") ?: ""
        set(value) = prefs.edit().putString("drive_client_id", value.trim()).apply()

    var driveClientSecret: String
        get() = prefs.getString("drive_client_secret", "") ?: ""
        set(value) = prefs.edit().putString("drive_client_secret", value.trim()).apply()

    var driveAccessToken: String
        get() = prefs.getString("drive_access_token", "") ?: ""
        set(value) = prefs.edit().putString("drive_access_token", value.trim()).apply()

    var driveRefreshToken: String
        get() = prefs.getString("drive_refresh_token", "") ?: ""
        set(value) = prefs.edit().putString("drive_refresh_token", value.trim()).apply()

    var driveTokenExpiryMs: Long
        get() = prefs.getLong("drive_token_expiry_ms", 0L)
        set(value) = prefs.edit().putLong("drive_token_expiry_ms", value).apply()

    var driveApiKey: String
        get() = prefs.getString("drive_api_key", "") ?: ""
        set(value) = prefs.edit().putString("drive_api_key", value.trim()).apply()

    var driveAccountEmail: String
        get() = prefs.getString("drive_account_email", "") ?: ""
        set(value) = prefs.edit().putString("drive_account_email", value.trim()).apply()

    fun clearDriveAuth() {
        prefs.edit()
            .remove("drive_access_token")
            .remove("drive_refresh_token")
            .remove("drive_token_expiry_ms")
            .remove("drive_account_email")
            .apply()
    }

    // --- Saved Google Drive Links ---
    fun getDriveLinks(): MutableList<SavedDriveLink> {
        val raw = prefs.getString("drive_links", "[]") ?: "[]"
        val list = mutableListOf<SavedDriveLink>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list.add(SavedDriveLink.fromJson(arr.getJSONObject(i)))
            }
        }
        return list
    }

    fun saveDriveLinks(links: List<SavedDriveLink>) {
        val arr = JSONArray()
        links.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("drive_links", arr.toString()).apply()
    }

    fun addDriveLink(link: SavedDriveLink) {
        val current = getDriveLinks()
        current.removeAll { it.driveId == link.driveId }
        current.add(0, link)
        saveDriveLinks(current)
    }

    fun removeDriveLink(id: String) {
        val current = getDriveLinks()
        current.removeAll { it.id == id }
        saveDriveLinks(current)
    }

    // --- Saved Local Network Servers ---
    fun getNetworkServers(): MutableList<SavedNetworkServer> {
        val raw = prefs.getString("lan_servers", "[]") ?: "[]"
        val list = mutableListOf<SavedNetworkServer>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list.add(SavedNetworkServer.fromJson(arr.getJSONObject(i)))
            }
        }
        return list
    }

    fun saveNetworkServers(servers: List<SavedNetworkServer>) {
        val arr = JSONArray()
        servers.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("lan_servers", arr.toString()).apply()
    }

    fun addNetworkServer(server: SavedNetworkServer) {
        val current = getNetworkServers()
        current.removeAll { it.url == server.url }
        current.add(0, server)
        saveNetworkServers(current)
    }

    fun removeNetworkServer(id: String) {
        val current = getNetworkServers()
        current.removeAll { it.id == id }
        saveNetworkServers(current)
    }

    // --- Favorites ---
    fun getFavorites(): MutableList<AudioItem> {
        val raw = prefs.getString("favorites", "[]") ?: "[]"
        val list = mutableListOf<AudioItem>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list.add(AudioItem.fromJson(arr.getJSONObject(i)))
            }
        }
        return list
    }

    fun isFavorite(uri: String): Boolean = getFavorites().any { it.uri == uri }

    fun toggleFavorite(item: AudioItem): Boolean {
        val current = getFavorites()
        val existed = current.removeAll { it.uri == item.uri }
        if (!existed) {
            current.add(0, item)
        }
        val arr = JSONArray()
        current.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("favorites", arr.toString()).apply()
        return !existed
    }

    // --- Saved Local SAF Folder URI ---
    var lastLocalFolderUri: String
        get() = prefs.getString("last_local_folder_uri", "") ?: ""
        set(value) = prefs.edit().putString("last_local_folder_uri", value).apply()
}
