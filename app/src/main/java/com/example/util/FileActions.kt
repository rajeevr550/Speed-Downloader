package com.example.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.data.model.DownloadItem
import com.example.data.model.FileCategory
import com.example.engine.Formatters
import java.io.File

object FileActions {
    fun isPlayableMedia(item: DownloadItem): Boolean {
        return item.category == FileCategory.VIDEO ||
            item.category == FileCategory.AUDIO ||
            item.mimeType.startsWith("video/", ignoreCase = true) ||
            item.mimeType.startsWith("audio/", ignoreCase = true) ||
            item.isTorrent
    }

    fun openDownload(context: Context, item: DownloadItem): Result<Unit> = runCatching {
        val uri = resolveUri(context, item) ?: throw IllegalStateException("Downloaded file not found")
        val mime = item.mimeType.ifBlank { Formatters.guessMimeType(item.fileName) }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Open ${item.fileName}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * Play media while it is actively downloading:
     * - For HTTP/HTTPS video & audio: streams directly from the source URL for instant playback & seeking.
     * - For torrents: locates the largest playable media file on disk and launches it via FileProvider
     *   (caller enables sequential download priority so beginning pieces arrive first).
     */
    fun playWhileDownloading(context: Context, item: DownloadItem): Result<Unit> = runCatching {
        val guessedMime = when {
            item.mimeType.startsWith("video/", ignoreCase = true) || item.category == FileCategory.VIDEO -> "video/*"
            item.mimeType.startsWith("audio/", ignoreCase = true) || item.category == FileCategory.AUDIO -> "audio/*"
            else -> Formatters.guessMimeType(item.fileName)
        }

        if (!item.isTorrent && Formatters.isHttpUrl(item.url)) {
            val streamIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(item.url), guessedMime)
                putExtra("title", item.fileName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val started = runCatching {
                context.startActivity(
                    Intent.createChooser(streamIntent, "Play ${item.fileName}")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            if (started.isSuccess) return@runCatching
        }

        // Fallback / Torrent: open partial or downloaded media file on device
        val localUri = resolvePlayableLocalOrPartUri(context, item)
            ?: throw IllegalStateException(
                if (item.isTorrent) "Buffering first pieces… please wait a moment and tap Play again"
                else "No compatible media player found for streaming"
            )
        val fileIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(localUri, guessedMime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(
            Intent.createChooser(fileIntent, "Play ${item.fileName}")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun shareDownload(context: Context, item: DownloadItem): Result<Unit> = runCatching {
        val uri = resolveUri(context, item) ?: throw IllegalStateException("Downloaded file not found")
        val mime = item.mimeType.ifBlank { Formatters.guessMimeType(item.fileName) }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Share ${item.fileName}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun readClipboardText(context: Context): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun copyContentUriToTorrentFile(context: Context, uri: Uri): Result<File> = runCatching {
        val targetDir = File(context.cacheDir, "torrents").apply { mkdirs() }
        val name = queryDisplayName(context, uri) ?: "picked_${System.currentTimeMillis()}.torrent"
        val outFile = File(targetDir, Formatters.sanitizeFileName(name))
        context.contentResolver.openInputStream(uri)?.use { input ->
            outFile.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("Unable to read selected .torrent file")
        outFile
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun resolvePlayableLocalOrPartUri(context: Context, item: DownloadItem): Uri? {
        if (item.localPath.isNotBlank()) {
            val file = File(item.localPath)
            if (file.exists()) {
                val target = if (file.isDirectory) {
                    file.walkTopDown()
                        .filter { it.isFile && it.length() > 0L }
                        .maxByOrNull { f ->
                            val isMedia = Formatters.detectCategory(f.name) in setOf(FileCategory.VIDEO, FileCategory.AUDIO)
                            (if (isMedia) 1_000_000_000_000L else 0L) + f.length()
                        } ?: return null
                } else file
                return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
            }
            val partFile = File("${item.localPath}.part")
            if (partFile.exists() && partFile.length() > 0L) {
                return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", partFile)
            }
        }
        return null
    }

    private fun resolveUri(context: Context, item: DownloadItem): Uri? {
        if (item.publicUri.isNotBlank()) {
            return runCatching { Uri.parse(item.publicUri) }.getOrNull()
        }
        if (item.localPath.isNotBlank()) {
            val file = File(item.localPath)
            if (file.exists()) {
                return if (file.isDirectory) {
                    val firstChild = file.listFiles()?.firstOrNull { it.isFile } ?: return null
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", firstChild)
                } else {
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }
            }
        }
        return null
    }
}
