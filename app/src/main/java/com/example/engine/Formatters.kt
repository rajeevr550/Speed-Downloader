package com.example.engine

import android.net.Uri
import android.webkit.MimeTypeMap
import com.example.data.model.FileCategory
import java.util.Locale
import java.util.regex.Pattern

object Formatters {
    private val CONTENT_DISPOSITION_UTF8 = Pattern.compile("filename\\*=UTF-8''([^;\\r\\n]+)", Pattern.CASE_INSENSITIVE)
    private val CONTENT_DISPOSITION_STD = Pattern.compile("filename=\"?([^\";\\r\\n]+)\"?", Pattern.CASE_INSENSITIVE)
    private val BTIH_PATTERN = Pattern.compile("xt=urn:btih:([a-fA-F0-9]{40}|[a-zA-Z2-7]{32})", Pattern.CASE_INSENSITIVE)

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "Unknown"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 B/s"
        return "${formatBytes(bytesPerSec)}/s"
    }

    fun formatEta(seconds: Long?): String {
        if (seconds == null || seconds < 0L) return "--:--"
        val h = seconds / 3600L
        val m = (seconds % 3600L) / 60L
        val s = seconds % 60L
        return when {
            h > 99L -> ">99h"
            h > 0L -> String.format(Locale.US, "%dh %02dm", h, m)
            m > 0L -> String.format(Locale.US, "%dm %02ds", m, s)
            else -> String.format(Locale.US, "%ds", s)
        }
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        return formatEta(totalSec)
    }

    fun formatRatio(ratio: Float): String = String.format(Locale.US, "%.2f", ratio.coerceAtLeast(0f))

    fun isMagnetLink(text: String): Boolean = text.trim().startsWith("magnet:?", ignoreCase = true)

    fun isHttpUrl(text: String): Boolean {
        val t = text.trim()
        return t.startsWith("http://", ignoreCase = true) || t.startsWith("https://", ignoreCase = true)
    }

    fun isDownloadableInput(text: String): Boolean = isMagnetLink(text) || isHttpUrl(text)

    fun extractMagnetHash(magnet: String): String {
        val m = BTIH_PATTERN.matcher(magnet)
        return if (m.find()) m.group(1)?.lowercase(Locale.US).orEmpty() else ""
    }

    fun extractMagnetDisplayName(magnet: String): String {
        val uri = runCatching { Uri.parse(magnet) }.getOrNull()
        val dn = uri?.getQueryParameter("dn")
        if (!dn.isNullOrBlank()) return sanitizeFileName(Uri.decode(dn))
        val hash = extractMagnetHash(magnet)
        return if (hash.isNotEmpty()) "Torrent_${hash.take(8)}" else "Magnet_Torrent"
    }

    fun parseFileNameFromHeader(contentDisposition: String?): String? {
        if (contentDisposition.isNullOrBlank()) return null
        val utf8Matcher = CONTENT_DISPOSITION_UTF8.matcher(contentDisposition)
        if (utf8Matcher.find()) {
            val raw = utf8Matcher.group(1)
            if (!raw.isNullOrBlank()) return sanitizeFileName(Uri.decode(raw))
        }
        val stdMatcher = CONTENT_DISPOSITION_STD.matcher(contentDisposition)
        if (stdMatcher.find()) {
            val raw = stdMatcher.group(1)
            if (!raw.isNullOrBlank()) return sanitizeFileName(raw.trim())
        }
        return null
    }

    fun extractFileNameFromUrl(url: String, mimeType: String? = null): String {
        if (isMagnetLink(url)) return extractMagnetDisplayName(url)
        val uri = runCatching { Uri.parse(url) }.getOrNull()
        val last = uri?.lastPathSegment?.takeIf { it.isNotBlank() }?.let { Uri.decode(it) }
        val baseName = last ?: "download_${System.currentTimeMillis()}"
        val sanitized = sanitizeFileName(baseName)
        if (!sanitized.contains('.') && !mimeType.isNullOrBlank()) {
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType.substringBefore(';').trim())
            if (!ext.isNullOrBlank()) return "$sanitized.$ext"
        }
        return sanitized
    }

    fun sanitizeFileName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trim('.')
        return if (cleaned.isBlank()) "download_${System.currentTimeMillis()}" else cleaned.take(180)
    }

    fun detectCategory(fileName: String, mimeType: String = "", isTorrent: Boolean = false): FileCategory {
        if (isTorrent) return FileCategory.TORRENT
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        val mime = mimeType.substringBefore(';').lowercase(Locale.US)

        return when {
            ext in VIDEO_EXTS || mime.startsWith("video/") -> FileCategory.VIDEO
            ext in AUDIO_EXTS || mime.startsWith("audio/") -> FileCategory.AUDIO
            ext in DOC_EXTS || mime.startsWith("application/pdf") || mime.startsWith("text/") -> FileCategory.DOCUMENT
            ext in ARCHIVE_EXTS || mime.contains("zip") || mime.contains("compressed") || mime.contains("tar") -> FileCategory.ARCHIVE
            ext in APP_EXTS || mime == "application/vnd.android.package-archive" -> FileCategory.APP
            ext in IMAGE_EXTS || mime.startsWith("image/") -> FileCategory.IMAGE
            ext == "torrent" || mime == "application/x-bittorrent" -> FileCategory.TORRENT
            else -> FileCategory.OTHER
        }
    }

    fun guessMimeType(fileName: String): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    fun isSniffableUrl(url: String, mimeType: String = ""): Boolean {
        val lower = url.lowercase(Locale.US).substringBefore('?')
        if (lower.startsWith("magnet:?")) return true
        val ext = lower.substringAfterLast('.', "")
        if (ext in SNIFFABLE_EXTS) return true
        val mime = mimeType.substringBefore(';').lowercase(Locale.US)
        return mime.startsWith("video/") ||
            mime.startsWith("audio/") ||
            mime == "application/pdf" ||
            mime == "application/zip" ||
            mime == "application/x-bittorrent" ||
            mime == "application/vnd.android.package-archive" ||
            mime == "application/x-rar-compressed" ||
            mime == "application/x-7z-compressed"
    }

    private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "avi", "mov", "flv", "wmv", "m4v", "ts", "m3u8")
    private val AUDIO_EXTS = setOf("mp3", "flac", "wav", "aac", "m4a", "ogg", "opus", "wma")
    private val DOC_EXTS = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "epub", "csv", "md")
    private val ARCHIVE_EXTS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso", "img")
    private val APP_EXTS = setOf("apk", "apks", "xapk", "exe", "dmg", "deb", "rpm", "msi")
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "svg", "heic")
    private val SNIFFABLE_EXTS = VIDEO_EXTS + AUDIO_EXTS + DOC_EXTS + ARCHIVE_EXTS + APP_EXTS + setOf("torrent")
}
