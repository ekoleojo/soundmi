package com.shiftandchangemedia.soundmi.sources

import java.util.Locale

object AudioUtils {
    val AUDIO_EXTENSIONS = setOf(
        "mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma",
        "aiff", "aif", "alac", "amr", "mid", "midi", "mp2", "mka", "weba"
    )

    val PLAYLIST_EXTENSIONS = setOf("m3u", "m3u8", "pls")

    fun isAudioFile(name: String): Boolean {
        val ext = extensionOf(name)
        return ext in AUDIO_EXTENSIONS
    }

    fun isPlaylistFile(name: String): Boolean {
        val ext = extensionOf(name)
        return ext in PLAYLIST_EXTENSIONS
    }

    fun extensionOf(name: String): String {
        val clean = name.substringBefore('?').substringBefore('#')
        val dot = clean.lastIndexOf('.')
        if (dot < 0 || dot == clean.lastIndex) return ""
        return clean.substring(dot + 1).lowercase(Locale.US)
    }

    fun formatBadge(nameOrMime: String): String {
        val ext = extensionOf(nameOrMime)
        if (ext.isNotEmpty() && ext.length <= 5) return ext.uppercase(Locale.US)
        val lower = nameOrMime.lowercase(Locale.US)
        return when {
            lower.contains("mpeg") || lower.contains("mp3") -> "MP3"
            lower.contains("flac") -> "FLAC"
            lower.contains("wav") -> "WAV"
            lower.contains("aac") || lower.contains("mp4") || lower.contains("m4a") -> "AAC"
            lower.contains("opus") -> "OPUS"
            lower.contains("ogg") -> "OGG"
            else -> "AUDIO"
        }
    }

    fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "--:--"
        val totalSec = ms / 1000
        val hours = totalSec / 3600
        val mins = (totalSec % 3600) / 60
        val secs = totalSec % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return when {
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }

    fun parseDurationString(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val parts = raw.trim().substringBefore('.').split(":")
        return runCatching {
            when (parts.size) {
                3 -> (parts[0].toLong() * 3600 + parts[1].toLong() * 60 + parts[2].toLong()) * 1000L
                2 -> (parts[0].toLong() * 60 + parts[1].toLong()) * 1000L
                1 -> parts[0].toLong() * 1000L
                else -> 0L
            }
        }.getOrDefault(0L)
    }

    fun stripExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }
}
