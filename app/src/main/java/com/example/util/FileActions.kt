package com.example.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.example.data.model.DownloadItem
import com.example.engine.Formatters
import java.io.File

object FileActions {
    fun openDownload(context: Context, item: DownloadItem): Result<Unit> = runCatching {
        val uri = resolveUri(context, item) ?: throw IllegalStateException("Downloaded file not found")
        val mime = item.mimeType.ifBlank { Formatters.guessMimeType(item.fileName) }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Open ${item.fileName}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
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
