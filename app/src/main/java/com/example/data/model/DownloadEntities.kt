package com.example.data.model

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "downloads")
data class DownloadItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val url: String,
    val fileName: String,
    val saveDir: String,
    val localPath: String = "",
    val publicUri: String = "",
    val mimeType: String = "application/octet-stream",
    val type: DownloadType = DownloadType.HTTP,
    val category: FileCategory = FileCategory.OTHER,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val uploadedBytes: Long = 0L,
    val downloadSpeed: Long = 0L,
    val uploadSpeed: Long = 0L,
    val peakSpeed: Long = 0L,
    val averageSpeed: Long = 0L,
    val threadCount: Int = 8,
    val activeThreads: Int = 0,
    val supportsRanges: Boolean = false,
    val infoHash: String = "",
    val torrentFilePath: String = "",
    val seeds: Int = 0,
    val totalSeeds: Int = 0,
    val peers: Int = 0,
    val totalPeers: Int = 0,
    val shareRatio: Float = 0f,
    val piecesTotal: Int = 0,
    val piecesDone: Int = 0,
    val pieceBitmaskHex: String = "",
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val elapsedMs: Long = 0L
) {
    val isTorrent: Boolean
        get() = type == DownloadType.MAGNET || type == DownloadType.TORRENT_FILE

    val isActive: Boolean
        get() = status == DownloadStatus.DOWNLOADING ||
            status == DownloadStatus.PROBING ||
            status == DownloadStatus.MERGING ||
            status == DownloadStatus.SEEDING

    val progressFraction: Float
        get() = when {
            status == DownloadStatus.COMPLETED || status == DownloadStatus.SEEDING -> 1f
            totalBytes > 0L -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            piecesTotal > 0 -> (piecesDone.toFloat() / piecesTotal.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    val etaSeconds: Long?
        get() {
            if (status != DownloadStatus.DOWNLOADING || downloadSpeed <= 0L || totalBytes <= 0L) return null
            val remaining = (totalBytes - downloadedBytes).coerceAtLeast(0L)
            return remaining / downloadSpeed
        }
}

@Entity(
    tableName = "download_segments",
    foreignKeys = [
        ForeignKey(
            entity = DownloadItem::class,
            parentColumns = ["id"],
            childColumns = ["downloadId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("downloadId")]
)
data class DownloadSegment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val downloadId: Long,
    val segmentIndex: Int,
    val startByte: Long,
    val endByte: Long,
    val downloadedBytes: Long = 0L,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val speed: Long = 0L
) {
    val totalBytes: Long
        get() = if (endByte >= startByte && endByte >= 0L) (endByte - startByte + 1L) else -1L

    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f
}

data class TorrentFileEntry(
    val index: Int,
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val downloadedBytes: Long,
    val priority: Int // 0 = skip, 4 = normal, 7 = high
) {
    val isSelected: Boolean get() = priority > 0
    val progressFraction: Float
        get() = if (sizeBytes > 0L) (downloadedBytes.toFloat() / sizeBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class ProbeResult(
    val finalUrl: String,
    val fileName: String,
    val totalBytes: Long,
    val supportsRanges: Boolean,
    val mimeType: String,
    val category: FileCategory,
    val errorMessage: String? = null
)

data class SniffedResource(
    val url: String,
    val title: String,
    val mimeType: String,
    val category: FileCategory,
    val sizeHint: Long = -1L,
    val detectedAt: Long = System.currentTimeMillis()
)
