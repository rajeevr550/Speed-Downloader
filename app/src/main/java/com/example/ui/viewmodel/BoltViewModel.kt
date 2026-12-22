package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BoltDmApp
import com.example.data.model.AppTab
import com.example.data.model.DownloadFilter
import com.example.data.model.FileCategory
import com.example.data.model.SniffedResource
import com.example.data.model.ThemeMode
import com.example.engine.BlockedEvent
import com.example.engine.Formatters
import com.example.ui.state.AddDialogState
import com.example.ui.state.BoltUiState
import com.example.util.FileActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BoltViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as BoltDmApp
    private val coordinator = app.coordinator
    private val repository = app.repository
    private val prefs = app.preferences
    private val filterListManager = app.filterListManager

    private val _uiState = MutableStateFlow(BoltUiState())
    val uiState: StateFlow<BoltUiState> = _uiState.asStateFlow()

    val toastEvents: StateFlow<String?> = coordinator.toastEvents

    private val _localMessage = MutableStateFlow<String?>(null)
    val localMessage: StateFlow<String?> = _localMessage.asStateFlow()

    private var probeJob: Job? = null
    private var torrentFilesJob: Job? = null
    private var lastDismissedClipboard: String? = null
    private var pendingAdsPersist = 0L
    private var pendingPopupsPersist = 0L
    private var flushStatsJob: Job? = null

    init {
        viewModelScope.launch {
            combine(
                repository.allDownloads,
                repository.allSegments,
                coordinator.settingsFlow,
                coordinator.totalDownSpeed,
                coordinator.totalUpSpeed
            ) { downloads, segments, settings, downSpeed, upSpeed ->
                val segMap = segments.groupBy { it.downloadId }
                _uiState.update { cur ->
                    cur.copy(
                        downloads = downloads,
                        segmentsByDownload = segMap,
                        settings = settings,
                        totalDownSpeed = downSpeed,
                        totalUpSpeed = upSpeed,
                        activeCount = downloads.count { it.isActive }
                    )
                }
            }.collect {}
        }

        viewModelScope.launch {
            combine(
                coordinator.downSpeedHistory,
                coordinator.upSpeedHistory
            ) { downHist, upHist -> downHist to upHist }
                .collect { (downHist, upHist) ->
                    _uiState.update { it.copy(downSpeedHistory = downHist, upSpeedHistory = upHist) }
                }
        }

        viewModelScope.launch {
            combine(
                filterListManager.filterLists,
                filterListManager.totalActiveFilters,
                filterListManager.isUpdatingAny
            ) { lists, total, updating -> Triple(lists, total, updating) }
                .collect { (lists, total, updating) ->
                    _uiState.update {
                        it.copy(
                            filterLists = lists,
                            totalActiveFilters = total,
                            isUpdatingAnyFilter = updating
                        )
                    }
                }
        }

        viewModelScope.launch {
            coordinator.settingsFlow.collect { settings ->
                filterListManager.syncManualRules(settings.customBlockedDomains)
            }
        }
    }

    fun consumeToast() {
        coordinator.consumeToast()
        _localMessage.value = null
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(currentTab = tab) }
    }

    fun selectFilter(filter: DownloadFilter) {
        _uiState.update { it.copy(selectedFilter = filter) }
    }

    fun selectCompletedCategory(category: FileCategory?) {
        _uiState.update { it.copy(completedCategoryFilter = category) }
    }

    fun setSearchActive(active: Boolean) {
        _uiState.update {
            it.copy(
                isSearchActive = active,
                searchQuery = if (active) it.searchQuery else ""
            )
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun openDetail(downloadId: Long) {
        _uiState.update { it.copy(selectedDetailId = downloadId, torrentFiles = emptyList()) }
        torrentFilesJob?.cancel()
        torrentFilesJob = viewModelScope.launch {
            while (isActive) {
                val item = _uiState.value.downloads.firstOrNull { it.id == downloadId }
                if (item != null && item.isTorrent && item.infoHash.isNotEmpty()) {
                    val files = withContext(Dispatchers.IO) {
                        coordinator.getTorrentFiles(item.infoHash)
                    }
                    _uiState.update { it.copy(torrentFiles = files) }
                }
                delay(1500L)
            }
        }
    }

    fun closeDetail() {
        torrentFilesJob?.cancel()
        torrentFilesJob = null
        _uiState.update { it.copy(selectedDetailId = null, torrentFiles = emptyList()) }
    }

    fun toggleTorrentFile(infoHash: String, fileIndex: Int, download: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            coordinator.setTorrentFilePriority(infoHash, fileIndex, download)
            val updated = coordinator.getTorrentFiles(infoHash)
            _uiState.update { it.copy(torrentFiles = updated) }
        }
    }

    fun prepareSequentialPlay(infoHash: String) {
        if (infoHash.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                coordinator.enableSequentialTorrent(infoHash)
            }
        }
    }

    // Add Download Sheet
    fun showAddDialog(prefillUrl: String = "") {
        val defaultThreads = _uiState.value.settings.defaultThreads
        val cleaned = prefillUrl.trim()
        val initialName = if (cleaned.isNotEmpty()) Formatters.extractFileNameFromUrl(cleaned) else ""
        val initialCategory = if (Formatters.isMagnetLink(cleaned)) {
            FileCategory.TORRENT
        } else {
            Formatters.detectCategory(initialName)
        }
        _uiState.update {
            it.copy(
                addDialog = AddDialogState(
                    isVisible = true,
                    urlInput = cleaned,
                    fileNameInput = initialName,
                    threadCount = defaultThreads,
                    selectedCategory = initialCategory
                )
            )
        }
        if (Formatters.isHttpUrl(cleaned)) {
            probeCurrentInput()
        }
    }

    fun dismissAddDialog() {
        probeJob?.cancel()
        _uiState.update { it.copy(addDialog = AddDialogState()) }
    }

    fun updateAddUrl(url: String) {
        val trimmed = url.trim()
        val autoName = if (trimmed.isNotEmpty() && Formatters.isDownloadableInput(trimmed)) {
            Formatters.extractFileNameFromUrl(trimmed)
        } else _uiState.value.addDialog.fileNameInput
        val autoCat = if (Formatters.isMagnetLink(trimmed)) {
            FileCategory.TORRENT
        } else {
            Formatters.detectCategory(autoName)
        }
        _uiState.update {
            it.copy(
                addDialog = it.addDialog.copy(
                    urlInput = url,
                    fileNameInput = autoName,
                    selectedCategory = autoCat,
                    probeResult = null,
                    errorText = null
                )
            )
        }
    }

    fun updateAddFileName(name: String) {
        _uiState.update { it.copy(addDialog = it.addDialog.copy(fileNameInput = name)) }
    }

    fun updateAddThreads(threads: Int) {
        _uiState.update { it.copy(addDialog = it.addDialog.copy(threadCount = threads.coerceIn(1, 32))) }
    }

    fun updateAddCategory(category: FileCategory) {
        _uiState.update { it.copy(addDialog = it.addDialog.copy(selectedCategory = category)) }
    }

    fun probeCurrentInput() {
        val url = _uiState.value.addDialog.urlInput.trim()
        if (!Formatters.isHttpUrl(url)) return
        probeJob?.cancel()
        probeJob = viewModelScope.launch {
            _uiState.update { it.copy(addDialog = it.addDialog.copy(isProbing = true, errorText = null)) }
            val result = coordinator.probeUrl(url)
            _uiState.update { cur ->
                cur.copy(
                    addDialog = cur.addDialog.copy(
                        isProbing = false,
                        probeResult = result,
                        fileNameInput = result.fileName.ifBlank { cur.addDialog.fileNameInput },
                        selectedCategory = result.category,
                        errorText = result.errorMessage
                    )
                )
            }
        }
    }

    fun submitAddDownload(startImmediately: Boolean) {
        val dialog = _uiState.value.addDialog
        val rawUrl = dialog.urlInput.trim()
        if (!Formatters.isDownloadableInput(rawUrl)) {
            _uiState.update {
                it.copy(addDialog = it.addDialog.copy(errorText = "Enter a valid http://, https://, or magnet: link"))
            }
            return
        }

        dismissAddDialog()
        _uiState.update { it.copy(currentTab = AppTab.DOWNLOADS) }

        viewModelScope.launch {
            if (Formatters.isMagnetLink(rawUrl)) {
                coordinator.enqueueMagnet(
                    magnetUri = rawUrl,
                    customName = dialog.fileNameInput.takeIf { it.isNotBlank() },
                    startImmediately = startImmediately
                ).onSuccess {
                    _localMessage.value = if (startImmediately) "Magnet added to torrent engine" else "Magnet added paused"
                }
            } else {
                val probe = dialog.probeResult
                coordinator.enqueueHttpDownload(
                    url = probe?.finalUrl ?: rawUrl,
                    customFileName = dialog.fileNameInput.takeIf { it.isNotBlank() },
                    category = dialog.selectedCategory,
                    threadCount = dialog.threadCount,
                    totalBytesHint = probe?.totalBytes ?: -1L,
                    mimeTypeHint = probe?.mimeType.orEmpty(),
                    supportsRangesHint = probe?.supportsRanges ?: false,
                    startImmediately = startImmediately
                )
                _localMessage.value = if (startImmediately) "Download started (${dialog.threadCount} threads)" else "Added to queue"
            }
        }
    }

    fun handlePickedTorrentUri(uri: Uri) {
        viewModelScope.launch {
            val copyResult = withContext(Dispatchers.IO) {
                FileActions.copyContentUriToTorrentFile(app, uri)
            }
            copyResult.onSuccess { file ->
                coordinator.enqueueTorrentFile(file, startImmediately = true)
                    .onSuccess {
                        _uiState.update { it.copy(currentTab = AppTab.DOWNLOADS) }
                        _localMessage.value = "Torrent loaded: ${file.name}"
                    }
                    .onFailure {
                        _localMessage.value = it.message ?: "Unable to start torrent"
                    }
            }.onFailure {
                _localMessage.value = it.message ?: "Failed to read .torrent file"
            }
        }
    }

    // Download actions
    fun pauseDownload(id: Long) = coordinator.pauseDownload(id)
    fun resumeDownload(id: Long) = coordinator.resumeDownload(id)
    fun pauseAll() = coordinator.pauseAll()
    fun resumeAll() = coordinator.resumeAll()
    fun clearCompleted() = coordinator.clearCompleted()

    fun deleteDownload(id: Long, deleteFile: Boolean) {
        if (_uiState.value.selectedDetailId == id) {
            closeDetail()
        }
        coordinator.deleteDownload(id, deleteFile)
    }

    // Browser Resource Sniffer
    fun onResourceSniffed(resource: SniffedResource) {
        _uiState.update { cur ->
            if (cur.sniffedResources.any { it.url == resource.url }) cur
            else cur.copy(sniffedResources = (listOf(resource) + cur.sniffedResources).take(40))
        }
    }

    fun clearSniffedResources() {
        _uiState.update { it.copy(sniffedResources = emptyList()) }
    }

    // BoltShield Ad & Popup Blocker events (batched persistence to avoid DataStore churn)
    fun onAdBlocked(event: BlockedEvent) {
        _uiState.update { cur ->
            val nextEvents = (listOf(event) + cur.blockedEvents).take(50)
            cur.copy(
                blockedEvents = nextEvents,
                sessionAdsBlocked = cur.sessionAdsBlocked + if (event.isPopup) 0 else 1,
                sessionPopupsBlocked = cur.sessionPopupsBlocked + if (event.isPopup) 1 else 0
            )
        }
        synchronized(this) {
            if (event.isPopup) pendingPopupsPersist++ else pendingAdsPersist++
        }
        scheduleStatsFlush()
    }

    private fun scheduleStatsFlush() {
        if (flushStatsJob?.isActive == true) return
        flushStatsJob = viewModelScope.launch {
            delay(1500L)
            val ads: Long
            val popups: Long
            synchronized(this@BoltViewModel) {
                ads = pendingAdsPersist
                popups = pendingPopupsPersist
                pendingAdsPersist = 0L
                pendingPopupsPersist = 0L
            }
            if (ads > 0L || popups > 0L) {
                prefs.incrementAdBlockStats(ads, popups)
            }
        }
    }

    fun clearBlockedEvents() {
        _uiState.update { it.copy(blockedEvents = emptyList(), sessionAdsBlocked = 0, sessionPopupsBlocked = 0) }
    }

    fun setAdBlockEnabled(enabled: Boolean) = viewModelScope.launch { prefs.updateAdBlockEnabled(enabled) }
    fun setBlockPopups(enabled: Boolean) = viewModelScope.launch { prefs.updateBlockPopups(enabled) }
    fun setCosmeticFiltering(enabled: Boolean) = viewModelScope.launch { prefs.updateCosmeticFiltering(enabled) }
    fun toggleWhitelistDomain(domain: String) = viewModelScope.launch { prefs.toggleWhitelistedDomain(domain) }
    fun addCustomBlockedDomain(domain: String) = viewModelScope.launch { prefs.addCustomBlockedDomain(domain) }
    fun removeCustomBlockedDomain(domain: String) = viewModelScope.launch { prefs.removeCustomBlockedDomain(domain) }
    fun resetAdBlockStats() = viewModelScope.launch {
        prefs.resetAdBlockStats()
        _uiState.update { it.copy(sessionAdsBlocked = 0, sessionPopupsBlocked = 0, blockedEvents = emptyList()) }
    }

    // Hosts & Filters actions
    fun toggleFilterList(id: String, enabled: Boolean) {
        filterListManager.toggleList(id, enabled)
    }

    fun setAllFilterListsEnabled(enabled: Boolean) {
        filterListManager.setAllEnabled(enabled)
    }

    fun updateFilterList(id: String) = viewModelScope.launch {
        val result = filterListManager.updateSingleList(id)
        result.fold(
            onSuccess = { count -> _localMessage.value = "Updated ($count rules)" },
            onFailure = { err -> _localMessage.value = "Update failed: ${err.message ?: "Network error"}" }
        )
    }

    fun updateAllEnabledFilterLists() = viewModelScope.launch {
        val (ok, fail) = filterListManager.updateAllEnabled()
        _localMessage.value = when {
            ok == 0 && fail == 0 -> "No remote filter lists enabled"
            fail == 0 -> "Updated $ok filter lists (${_uiState.value.totalActiveFilters} active rules)"
            else -> "Updated $ok lists • $fail failed"
        }
    }

    fun clearFilterListCache(id: String) = viewModelScope.launch {
        filterListManager.clearListCache(id)
        _localMessage.value = "Cleared cached filter file"
    }

    fun addCustomFilterList(name: String, url: String) = viewModelScope.launch {
        filterListManager.addCustomList(name, url)
            .onSuccess { _localMessage.value = "Added ${it.name}" }
            .onFailure { _localMessage.value = it.message ?: "Invalid filter URL" }
    }

    fun removeCustomFilterList(id: String) = viewModelScope.launch {
        filterListManager.removeCustomList(id)
        _localMessage.value = "Removed custom filter list"
    }

    fun saveAndApplyFilterLists() = viewModelScope.launch {
        filterListManager.saveAndApply(_uiState.value.settings.customBlockedDomains)
        _localMessage.value = "Saved ${_uiState.value.totalActiveFilters} active filters"
    }

    fun resetFilterListsToDefault() = viewModelScope.launch {
        filterListManager.resetToDefaults()
        _localMessage.value = "Filter lists reset to defaults"
    }

    // Smart clipboard banner
    fun checkClipboard() {
        if (!_uiState.value.settings.smartClipboardDetect) return
        val clip = FileActions.readClipboardText(app) ?: return
        if (clip == lastDismissedClipboard) return
        if (Formatters.isDownloadableInput(clip) && _uiState.value.downloads.none { it.url == clip }) {
            _uiState.update { it.copy(clipboardSuggestion = clip) }
        }
    }

    fun dismissClipboardSuggestion() {
        lastDismissedClipboard = _uiState.value.clipboardSuggestion
        _uiState.update { it.copy(clipboardSuggestion = null) }
    }

    fun acceptClipboardSuggestion() {
        val url = _uiState.value.clipboardSuggestion ?: return
        lastDismissedClipboard = url
        _uiState.update { it.copy(clipboardSuggestion = null) }
        showAddDialog(url)
    }

    // Settings updates
    fun setDefaultThreads(v: Int) = viewModelScope.launch { prefs.updateDefaultThreads(v) }
    fun setMaxConcurrent(v: Int) = viewModelScope.launch { prefs.updateMaxConcurrent(v) }
    fun setDownloadSpeedLimit(kbps: Int) = viewModelScope.launch { prefs.updateDownloadSpeedLimit(kbps) }
    fun setUploadSpeedLimit(kbps: Int) = viewModelScope.launch { prefs.updateUploadSpeedLimit(kbps) }
    fun setWifiOnly(v: Boolean) = viewModelScope.launch { prefs.updateWifiOnly(v) }
    fun setAutoExport(v: Boolean) = viewModelScope.launch { prefs.updateAutoExport(v) }
    fun setClipboardDetect(v: Boolean) = viewModelScope.launch { prefs.updateClipboardDetect(v) }
    fun setDht(v: Boolean) = viewModelScope.launch { prefs.updateDht(v) }
    fun setPex(v: Boolean) = viewModelScope.launch { prefs.updatePex(v) }
    fun setLsd(v: Boolean) = viewModelScope.launch { prefs.updateLsd(v) }
    fun setSeedAfter(v: Boolean) = viewModelScope.launch { prefs.updateSeedAfter(v) }
    fun setTurboBoost(v: Boolean) = viewModelScope.launch { prefs.updateTurboBoost(v) }
    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { prefs.updateThemeMode(mode) }
}
