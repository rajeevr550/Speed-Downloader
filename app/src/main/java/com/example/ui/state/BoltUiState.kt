package com.example.ui.state

import com.example.data.model.AppTab
import com.example.data.model.DownloadFilter
import com.example.data.model.DownloadItem
import com.example.data.model.DownloadSegment
import com.example.data.model.FileCategory
import com.example.data.model.ProbeResult
import com.example.data.model.SniffedResource
import com.example.data.model.TorrentFileEntry
import com.example.data.prefs.EngineSettings
import com.example.engine.BlockedEvent
import com.example.engine.FilterListItem

data class AddDialogState(
    val isVisible: Boolean = false,
    val urlInput: String = "",
    val fileNameInput: String = "",
    val threadCount: Int = 16,
    val selectedCategory: FileCategory = FileCategory.OTHER,
    val isProbing: Boolean = false,
    val probeResult: ProbeResult? = null,
    val errorText: String? = null
)

data class BoltUiState(
    val currentTab: AppTab = AppTab.DOWNLOADS,
    val downloads: List<DownloadItem> = emptyList(),
    val segmentsByDownload: Map<Long, List<DownloadSegment>> = emptyMap(),
    val selectedFilter: DownloadFilter = DownloadFilter.ALL,
    val completedCategoryFilter: FileCategory? = null,
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val selectedDetailId: Long? = null,
    val torrentFiles: List<TorrentFileEntry> = emptyList(),
    val settings: EngineSettings = EngineSettings(),
    val downSpeedHistory: List<Long> = List(30) { 0L },
    val upSpeedHistory: List<Long> = List(30) { 0L },
    val totalDownSpeed: Long = 0L,
    val totalUpSpeed: Long = 0L,
    val activeCount: Int = 0,
    val addDialog: AddDialogState = AddDialogState(),
    val sniffedResources: List<SniffedResource> = emptyList(),
    val blockedEvents: List<BlockedEvent> = emptyList(),
    val sessionAdsBlocked: Int = 0,
    val sessionPopupsBlocked: Int = 0,
    val clipboardSuggestion: String? = null,
    val filterLists: List<FilterListItem> = emptyList(),
    val totalActiveFilters: Int = 0,
    val isUpdatingAnyFilter: Boolean = false
) {
    val activeQueueItems: List<DownloadItem>
        get() = downloads.filter { item ->
            when (selectedFilter) {
                DownloadFilter.ALL -> true
                DownloadFilter.ACTIVE -> item.isActive
                DownloadFilter.TORRENTS -> item.isTorrent
                DownloadFilter.QUEUED -> item.status.name == "QUEUED"
                DownloadFilter.PAUSED -> item.status.name == "PAUSED"
                DownloadFilter.ERRORS -> item.status.name == "ERROR"
            }
        }.filter { item ->
            if (searchQuery.isBlank()) true
            else item.fileName.contains(searchQuery, ignoreCase = true) ||
                item.url.contains(searchQuery, ignoreCase = true)
        }

    val completedItems: List<DownloadItem>
        get() = downloads.filter { it.status.name == "COMPLETED" || it.status.name == "SEEDING" }
            .filter { completedCategoryFilter == null || it.category == completedCategoryFilter }

    val totalDownloadedBytes: Long
        get() = completedItems.sumOf { it.totalBytes.coerceAtLeast(it.downloadedBytes) }

    val selectedDetailItem: DownloadItem?
        get() = selectedDetailId?.let { id -> downloads.firstOrNull { it.id == id } }
}
