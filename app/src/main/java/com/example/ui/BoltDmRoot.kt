package com.example.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AppTab
import com.example.data.model.DownloadItem
import com.example.ui.components.AddDownloadSheet
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.CompletedScreen
import com.example.ui.screens.DownloadDetailScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.HostsFiltersScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.viewmodel.BoltViewModel
import com.example.util.FileActions

@Composable
fun BoltDmRoot(viewModel: BoltViewModel) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val toastMsg by viewModel.toastEvents.collectAsStateWithLifecycle()
    val localMsg by viewModel.localMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingDeleteItem by remember { mutableStateOf<DownloadItem?>(null) }
    var deleteLocalFile by remember { mutableStateOf(true) }
    var showHostsFilters by remember { mutableStateOf(false) }

    // Zero-permission SAF picker for .torrent files
    val torrentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.handlePickedTorrentUri(uri)
        }
    }

    // Android 13+ notification runtime permission
    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(toastMsg, localMsg) {
        val msg = localMsg ?: toastMsg
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeToast()
        }
    }

    fun openFile(item: DownloadItem) {
        FileActions.openDownload(context, item).onFailure {
            android.widget.Toast.makeText(context, it.message ?: "Unable to open file", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun playWhileDownloading(item: DownloadItem) {
        if (item.isTorrent && item.infoHash.isNotBlank()) {
            viewModel.prepareSequentialPlay(item.infoHash)
        }
        FileActions.playWhileDownloading(context, item).onFailure {
            android.widget.Toast.makeText(
                context,
                it.message ?: "Unable to start playback yet — wait for initial data",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun shareFile(item: DownloadItem) {
        FileActions.shareDownload(context, item).onFailure {
            android.widget.Toast.makeText(context, it.message ?: "Unable to share file", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun copyLink(item: DownloadItem) {
        FileActions.copyToClipboard(context, "BoltDM Link", item.url)
        android.widget.Toast.makeText(context, "Link copied", android.widget.Toast.LENGTH_SHORT).show()
    }

    val detailItem = state.selectedDetailItem
    if (showHostsFilters) {
        HostsFiltersScreen(
            filterLists = state.filterLists,
            totalActiveFilters = state.totalActiveFilters,
            manualRules = state.settings.customBlockedDomains,
            isUpdatingAny = state.isUpdatingAnyFilter,
            snackbarHostState = snackbarHostState,
            onBack = { showHostsFilters = false },
            onToggleList = viewModel::toggleFilterList,
            onUpdateList = viewModel::updateFilterList,
            onUpdateAllEnabled = viewModel::updateAllEnabledFilterLists,
            onClearListCache = viewModel::clearFilterListCache,
            onEnableAll = viewModel::setAllFilterListsEnabled,
            onAddCustomList = viewModel::addCustomFilterList,
            onRemoveCustomList = viewModel::removeCustomFilterList,
            onAddManualRule = viewModel::addCustomBlockedDomain,
            onRemoveManualRule = viewModel::removeCustomBlockedDomain,
            onSaveAndApply = viewModel::saveAndApplyFilterLists,
            onResetDefaults = viewModel::resetFilterListsToDefault
        )
    } else if (detailItem != null) {
        DownloadDetailScreen(
            item = detailItem,
            segments = state.segmentsByDownload[detailItem.id].orEmpty(),
            torrentFiles = state.torrentFiles,
            onBack = { viewModel.closeDetail() },
            onPause = { viewModel.pauseDownload(detailItem.id) },
            onResume = {
                ensureNotificationPermission()
                viewModel.resumeDownload(detailItem.id)
            },
            onOpen = { openFile(detailItem) },
            onPlayWhileDownloading = { playWhileDownloading(detailItem) },
            onShare = { shareFile(detailItem) },
            onCopyLink = { copyLink(detailItem) },
            onRequestDelete = {
                deleteLocalFile = true
                pendingDeleteItem = detailItem
            },
            onToggleTorrentFile = { hash, idx, dl ->
                viewModel.toggleTorrentFile(hash, idx, dl)
            }
        )
    } else {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                floatingActionButton = {
                    if (state.currentTab == AppTab.DOWNLOADS) {
                        FloatingActionButton(
                            onClick = { viewModel.showAddDialog() },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.testTag("add_download_fab")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Add download or magnet link")
                        }
                    }
                },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            AppTab.entries.forEach { tab ->
                                val selected = state.currentTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = {
                                        Icon(
                                            imageVector = tabIcon(tab, selected),
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label, maxLines = 1) },
                                    modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(
                            modifier = Modifier
                                .fillMaxHeight()
                                .windowInsetsPadding(WindowInsets.safeDrawing),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ) {
                            Spacer(modifier = Modifier.height(12.dp))
                            AppTab.entries.forEach { tab ->
                                val selected = state.currentTab == tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(tab) },
                                    icon = {
                                        Icon(
                                            imageVector = tabIcon(tab, selected),
                                            contentDescription = tab.label
                                        )
                                    },
                                    label = { Text(tab.label, maxLines = 1) }
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        when (state.currentTab) {
                            AppTab.DOWNLOADS -> DownloadsScreen(
                                state = state,
                                onSelectFilter = viewModel::selectFilter,
                                onToggleSearch = viewModel::setSearchActive,
                                onSearchQueryChange = viewModel::updateSearchQuery,
                                onPauseAll = viewModel::pauseAll,
                                onResumeAll = {
                                    ensureNotificationPermission()
                                    viewModel.resumeAll()
                                },
                                onAddClick = { viewModel.showAddDialog() },
                                onPickTorrentClick = {
                                    torrentPicker.launch(arrayOf("application/x-bittorrent", "*/*"))
                                },
                                onItemClick = { viewModel.openDetail(it.id) },
                                onPauseItem = viewModel::pauseDownload,
                                onResumeItem = { id ->
                                    ensureNotificationPermission()
                                    viewModel.resumeDownload(id)
                                },
                                onOpenItem = ::openFile,
                                onPlayItem = ::playWhileDownloading,
                                onShareItem = ::shareFile,
                                onCopyLink = ::copyLink,
                                onRequestDelete = { item ->
                                    deleteLocalFile = true
                                    pendingDeleteItem = item
                                },
                                onAcceptClipboard = viewModel::acceptClipboardSuggestion,
                                onDismissClipboard = viewModel::dismissClipboardSuggestion
                            )
                            AppTab.BROWSER -> BrowserScreen(
                                settings = state.settings,
                                sniffedResources = state.sniffedResources,
                                blockedEvents = state.blockedEvents,
                                sessionAdsBlocked = state.sessionAdsBlocked,
                                sessionPopupsBlocked = state.sessionPopupsBlocked,
                                totalActiveFilters = state.totalActiveFilters,
                                onResourceSniffed = viewModel::onResourceSniffed,
                                onClearSniffed = viewModel::clearSniffedResources,
                                onAdBlocked = viewModel::onAdBlocked,
                                onClearBlockedEvents = viewModel::clearBlockedEvents,
                                onAdBlockEnabledChange = viewModel::setAdBlockEnabled,
                                onBlockPopupsChange = viewModel::setBlockPopups,
                                onCosmeticFilterChange = viewModel::setCosmeticFiltering,
                                onToggleWhitelist = viewModel::toggleWhitelistDomain,
                                onAddCustomDomain = viewModel::addCustomBlockedDomain,
                                onRemoveCustomDomain = viewModel::removeCustomBlockedDomain,
                                onOpenHostsFilters = { showHostsFilters = true },
                                onGrabUrl = { url -> viewModel.showAddDialog(url) }
                            )
                            AppTab.COMPLETED -> CompletedScreen(
                                state = state,
                                onSelectCategory = viewModel::selectCompletedCategory,
                                onClearCompleted = viewModel::clearCompleted,
                                onItemClick = { viewModel.openDetail(it.id) },
                                onOpenItem = ::openFile,
                                onShareItem = ::shareFile,
                                onCopyLink = ::copyLink,
                                onRequestDelete = { item ->
                                    deleteLocalFile = true
                                    pendingDeleteItem = item
                                }
                            )
                            AppTab.SETTINGS -> SettingsScreen(
                                settings = state.settings,
                                onDefaultThreadsChange = viewModel::setDefaultThreads,
                                onMaxConcurrentChange = viewModel::setMaxConcurrent,
                                onDlLimitChange = viewModel::setDownloadSpeedLimit,
                                onUlLimitChange = viewModel::setUploadSpeedLimit,
                                onWifiOnlyChange = viewModel::setWifiOnly,
                                onAutoExportChange = viewModel::setAutoExport,
                                onClipboardDetectChange = viewModel::setClipboardDetect,
                                onDhtChange = viewModel::setDht,
                                onPexChange = viewModel::setPex,
                                onLsdChange = viewModel::setLsd,
                                onSeedAfterChange = viewModel::setSeedAfter,
                                onTurboBoostChange = viewModel::setTurboBoost,
                                onAdBlockEnabledChange = viewModel::setAdBlockEnabled,
                                onBlockPopupsChange = viewModel::setBlockPopups,
                                onCosmeticFilterChange = viewModel::setCosmeticFiltering,
                                onResetAdBlockStats = viewModel::resetAdBlockStats,
                                totalActiveFilters = state.totalActiveFilters,
                                onOpenHostsFilters = { showHostsFilters = true },
                                onThemeModeChange = viewModel::setThemeMode
                            )
                        }
                    }
                }
            }
        }
    }

    // Add Download / Magnet Modal Sheet
    if (state.addDialog.isVisible) {
        AddDownloadSheet(
            state = state.addDialog,
            onDismiss = viewModel::dismissAddDialog,
            onUrlChange = viewModel::updateAddUrl,
            onFileNameChange = viewModel::updateAddFileName,
            onThreadsChange = viewModel::updateAddThreads,
            onCategoryChange = viewModel::updateAddCategory,
            onProbe = viewModel::probeCurrentInput,
            onPickTorrentFile = {
                torrentPicker.launch(arrayOf("application/x-bittorrent", "*/*"))
            },
            onSubmit = { startNow ->
                if (startNow) ensureNotificationPermission()
                viewModel.submitAddDownload(startNow)
            }
        )
    }

    // Delete Confirmation Dialog
    pendingDeleteItem?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDeleteItem = null },
            title = { Text("Remove Download?") },
            text = {
                Column {
                    Text(item.fileName, style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Checkbox(
                            checked = deleteLocalFile,
                            onCheckedChange = { deleteLocalFile = it }
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Also delete downloaded file from device")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteDownload(item.id, deleteLocalFile)
                        pendingDeleteItem = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteItem = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

private fun tabIcon(tab: AppTab, selected: Boolean) = when (tab) {
    AppTab.DOWNLOADS -> if (selected) Icons.Filled.Download else Icons.Outlined.Download
    AppTab.BROWSER -> if (selected) Icons.Filled.Public else Icons.Outlined.Public
    AppTab.COMPLETED -> if (selected) Icons.Filled.CheckCircle else Icons.Outlined.CheckCircle
    AppTab.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
}
