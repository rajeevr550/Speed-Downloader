package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.model.DownloadFilter
import com.example.data.model.DownloadItem
import com.example.engine.AdBlocker
import com.example.engine.Formatters
import com.example.ui.components.DownloadCard
import com.example.ui.components.SpeedSparkline
import com.example.ui.state.BoltUiState
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.MonoSpeedHeroStyle

@Composable
fun DownloadsScreen(
    state: BoltUiState,
    onSelectFilter: (DownloadFilter) -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onAddClick: () -> Unit,
    onPickTorrentClick: () -> Unit,
    onItemClick: (DownloadItem) -> Unit,
    onPauseItem: (Long) -> Unit,
    onResumeItem: (Long) -> Unit,
    onOpenItem: (DownloadItem) -> Unit,
    onPlayItem: (DownloadItem) -> Unit,
    onShareItem: (DownloadItem) -> Unit,
    onCopyLink: (DownloadItem) -> Unit,
    onRequestDelete: (DownloadItem) -> Unit,
    onAcceptClipboard: () -> Unit,
    onDismissClipboard: () -> Unit,
    modifier: Modifier = Modifier
) {
    val items = state.activeQueueItems

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "BoltDM",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${state.activeCount} active • ${state.downloads.size} total",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { onToggleSearch(!state.isSearchActive) },
                        modifier = Modifier.testTag("toggle_search_button")
                    ) {
                        Icon(
                            imageVector = if (state.isSearchActive) Icons.Filled.Close else Icons.Filled.Search,
                            contentDescription = "Search downloads"
                        )
                    }
                    IconButton(
                        onClick = onPauseAll,
                        modifier = Modifier.testTag("pause_all_button")
                    ) {
                        Icon(Icons.Filled.Pause, contentDescription = "Pause all")
                    }
                    IconButton(
                        onClick = onResumeAll,
                        modifier = Modifier.testTag("resume_all_button")
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "Resume all")
                    }
                }
            }
        }

        // Expandable search bar
        item {
            AnimatedVisibility(visible = state.isSearchActive) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = { Text("Search filename or URL…") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("search_downloads_input")
                )
            }
        }

        // Smart clipboard detection banner
        item {
            AnimatedVisibility(visible = !state.clipboardSuggestion.isNullOrBlank()) {
                val clip = state.clipboardSuggestion.orEmpty()
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (Formatters.isMagnetLink(clip)) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    border = BorderStroke(
                        1.dp,
                        if (Formatters.isMagnetLink(clip)) MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (Formatters.isMagnetLink(clip)) "Magnet link detected" else "Download link copied",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = Formatters.extractFileNameFromUrl(clip),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        Button(onClick = onAcceptClipboard) {
                            Text("Grab")
                        }
                        IconButton(onClick = onDismissClipboard) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss suggestion")
                        }
                    }
                }
            }
        }

        // Premium Ambient Telemetry Deck + Sparkline + BoltShield Strip
        item {
            val cyanGlow = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
            val violetGlow = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f)
            val totalBlocked = state.settings.totalAdsBlocked + state.settings.totalPopupsBlocked

            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .drawBehind {
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(cyanGlow, Color.Transparent),
                                    center = Offset(size.width * 0.12f, size.height * 0.15f),
                                    radius = size.width * 0.55f
                                )
                            )
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(violetGlow, Color.Transparent),
                                    center = Offset(size.width * 0.9f, size.height * 0.2f),
                                    radius = size.width * 0.5f
                                )
                            )
                        }
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.ArrowDownward,
                                        contentDescription = "Download speed",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = Formatters.formatSpeed(state.totalDownSpeed),
                                    style = MonoSpeedHeroStyle,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = if (state.settings.turboBoost) "TURBO • ${state.settings.defaultThreads}x THREADS" else "DOWN • ${state.settings.defaultThreads}x ENGINE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = Formatters.formatSpeed(state.totalUpSpeed),
                                    style = MonoSpeedHeroStyle,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                                Text(
                                    text = "UP • DHT ${if (state.settings.enableDht) "ON" else "OFF"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Filled.ArrowUpward,
                                        contentDescription = "Upload speed",
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    SpeedSparkline(
                        downHistory = state.downSpeedHistory,
                        upHistory = state.upSpeedHistory,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Live BoltShield Status Strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Shield,
                                contentDescription = "BoltShield status",
                                tint = if (state.settings.adBlockEnabled) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (state.settings.adBlockEnabled) "BoltShield ON • $totalBlocked ads blocked" else "BoltShield OFF",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (state.settings.adBlockEnabled) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (totalBlocked > 0L) {
                            Text(
                                text = "${Formatters.formatBytes(totalBlocked * AdBlocker.ESTIMATED_BYTES_PER_AD)} saved",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Filter Chips
        item {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(DownloadFilter.entries) { filter ->
                    val count = when (filter) {
                        DownloadFilter.ALL -> state.downloads.size
                        DownloadFilter.ACTIVE -> state.downloads.count { it.isActive }
                        DownloadFilter.TORRENTS -> state.downloads.count { it.isTorrent }
                        DownloadFilter.QUEUED -> state.downloads.count { it.status.name == "QUEUED" }
                        DownloadFilter.PAUSED -> state.downloads.count { it.status.name == "PAUSED" }
                        DownloadFilter.ERRORS -> state.downloads.count { it.status.name == "ERROR" }
                    }
                    FilterChip(
                        selected = state.selectedFilter == filter,
                        onClick = { onSelectFilter(filter) },
                        label = {
                            Text(if (count > 0) "${filter.label} ($count)" else filter.label)
                        },
                        modifier = Modifier.testTag("filter_chip_${filter.name.lowercase()}")
                    )
                }
            }
        }

        // List or Empty State
        if (items.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.size(64.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.Bolt,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                        Text(
                            text = if (state.searchQuery.isNotBlank()) "No matching downloads" else "Ready for warp speed",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Add any HTTP/HTTPS link, paste a magnet: URI, pick a .torrent file, or use the built-in Browser sniffer.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onAddClick,
                                modifier = Modifier.testTag("empty_add_button")
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Add Link", fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = onPickTorrentClick,
                                modifier = Modifier.testTag("empty_torrent_button")
                            ) {
                                Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(".torrent")
                            }
                        }
                    }
                }
            }
        } else {
            items(items, key = { it.id }) { item ->
                DownloadCard(
                    item = item,
                    segments = state.segmentsByDownload[item.id].orEmpty(),
                    onClick = { onItemClick(item) },
                    onPause = { onPauseItem(item.id) },
                    onResume = { onResumeItem(item.id) },
                    onOpen = { onOpenItem(item) },
                    onPlayWhileDownloading = { onPlayItem(item) },
                    onShare = { onShareItem(item) },
                    onCopyLink = { onCopyLink(item) },
                    onRequestDelete = { onRequestDelete(item) }
                )
            }
        }

        // Subtle developer attribution footer
        item {
            Text(
                text = "Developed By Er.R.Ranjan",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 4.dp)
                    .testTag("developer_credit_footer")
            )
        }
    }
}
