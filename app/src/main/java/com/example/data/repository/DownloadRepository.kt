package com.example.data.repository

import com.example.data.db.DownloadDao
import com.example.data.model.DownloadItem
import com.example.data.model.DownloadSegment
import com.example.data.model.DownloadStatus
import kotlinx.coroutines.flow.Flow

class DownloadRepository(private val dao: DownloadDao) {
    val allDownloads: Flow<List<DownloadItem>> = dao.observeAll()
    val allSegments: Flow<List<DownloadSegment>> = dao.observeAllSegments()

    fun observeById(id: Long): Flow<DownloadItem?> = dao.observeById(id)
    fun observeSegments(downloadId: Long): Flow<List<DownloadSegment>> = dao.observeSegments(downloadId)

    suspend fun getById(id: Long): DownloadItem? = dao.getById(id)
    suspend fun getByInfoHash(hash: String): DownloadItem? = dao.getByInfoHash(hash)
    suspend fun getByStatuses(statuses: List<DownloadStatus>): List<DownloadItem> = dao.getByStatuses(statuses)
    suspend fun getSegments(downloadId: Long): List<DownloadSegment> = dao.getSegments(downloadId)

    suspend fun insert(item: DownloadItem): Long = dao.insert(item)
    suspend fun update(item: DownloadItem) = dao.update(item)
    suspend fun updateStatus(id: Long, status: DownloadStatus, errorMessage: String? = null) =
        dao.updateStatus(id, status, errorMessage)

    suspend fun deleteById(id: Long) = dao.deleteById(id)
    suspend fun deleteAllCompleted() = dao.deleteAllCompleted()

    suspend fun saveSegments(segments: List<DownloadSegment>) = dao.insertSegments(segments)
    suspend fun updateSegment(segment: DownloadSegment) = dao.updateSegment(segment)
    suspend fun deleteSegments(downloadId: Long) = dao.deleteSegments(downloadId)
}
