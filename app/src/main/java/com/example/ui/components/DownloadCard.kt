package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.DownloadItem
import com.example.data.model.DownloadSegment
import com.example.data.model.DownloadStatus
import com.example.engine.Formatters
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.MonoMetricStyle
import com.example.util.FileActions

@Composable
fun DownloadCard(
    item: DownloadItem,
    segments: List<DownloadSegment>,
    onClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onOpen: () -> Unit,
    onPlayWhileDownloading: () -> Unit = {},
    onShare: () -> Unit,
    onCopyLink: () -> Unit,
    onRequestDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val borderColor = when {
        item.status == DownloadStatus.DOWNLOADING && item.isTorrent ->
            MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
        item.status == DownloadStatus.DOWNLOADING ->
            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("download_card_${item.id}")
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                CategoryIconBadge(category = item.category, isTorrent = item.isTorrent, size = 44.dp)
                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.fileName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusPill(status = item.status)
                        if (item.isTorrent) {
                            Text(
                                text = "S:${item.seeds} P:${item.peers}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (item.supportsRanges && item.threadCount > 1) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Bolt,
                                    contentDescription = "Multi-thread acceleration",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "${if (item.activeThreads > 0) item.activeThreads else item.threadCount}x",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                // Primary action button (48dp touch target)
                IconButton(
                    onClick = {
                        when (item.status) {
                            DownloadStatus.DOWNLOADING,
                            DownloadStatus.PROBING,
                            DownloadStatus.QUEUED,
                            DownloadStatus.SEEDING -> onPause()
                            DownloadStatus.COMPLETED -> onOpen()
                            DownloadStatus.PAUSED,
                            DownloadStatus.ERROR -> onResume()
                            DownloadStatus.MERGING -> {}
                        }
                    },
                    modifier = Modifier.testTag("download_action_${item.id}")
                ) {
                    val icon = when (item.status) {
                        DownloadStatus.DOWNLOADING,
                        DownloadStatus.PROBING,
                        DownloadStatus.QUEUED,
                        DownloadStatus.SEEDING -> Icons.Filled.Pause
                        DownloadStatus.COMPLETED -> Icons.Filled.OpenInNew
                        DownloadStatus.ERROR -> Icons.Filled.Refresh
                        else -> Icons.Filled.PlayArrow
                    }
                    val tint = when (item.status) {
                        DownloadStatus.COMPLETED -> EmeraldSuccess
                        DownloadStatus.ERROR -> MaterialTheme.colorScheme.error
                        else -> if (item.isTorrent) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = "Toggle download",
                        tint = tint,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Filled.MoreVert,
                            contentDescription = "More options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        if (FileActions.isPlayableMedia(item) && item.status != DownloadStatus.COMPLETED) {
                            DropdownMenuItem(
                                text = { Text("Play while downloading") },
                                leadingIcon = { Icon(Icons.Filled.PlayCircle, null, tint = EmeraldSuccess) },
                                onClick = { menuExpanded = false; onPlayWhileDownloading() }
                            )
                        }
                        if (item.status == DownloadStatus.COMPLETED || item.status == DownloadStatus.SEEDING) {
                            DropdownMenuItem(
                                text = { Text("Open file") },
                                leadingIcon = { Icon(Icons.Filled.OpenInNew, null) },
                                onClick = { menuExpanded = false; onOpen() }
                            )
                            DropdownMenuItem(
                                text = { Text("Share") },
                                leadingIcon = { Icon(Icons.Filled.Share, null) },
                                onClick = { menuExpanded = false; onShare() }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Copy link") },
                            leadingIcon = { Icon(Icons.Filled.Link, null) },
                            onClick = { menuExpanded = false; onCopyLink() }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { menuExpanded = false; onRequestDelete() }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            MultiSegmentProgressBar(
                progress = item.progressFraction,
                isTorrent = item.isTorrent,
                status = item.status,
                segments = segments,
                pieceBitmaskHex = item.pieceBitmaskHex,
                height = 7.dp
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val sizeLabel = if (item.totalBytes > 0L) {
                    "${Formatters.formatBytes(item.downloadedBytes)} / ${Formatters.formatBytes(item.totalBytes)}"
                } else {
                    Formatters.formatBytes(item.downloadedBytes)
                }
                Text(
                    text = sizeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                val percent = (item.progressFraction * 100f).toInt()
                when {
                    item.status == DownloadStatus.DOWNLOADING -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "↓ ${Formatters.formatSpeed(item.downloadSpeed)}",
                                style = MonoMetricStyle,
                                color = if (item.isTorrent) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = Formatters.formatEta(item.etaSeconds),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    item.status == DownloadStatus.SEEDING -> {
                        Text(
                            text = "↑ ${Formatters.formatSpeed(item.uploadSpeed)} • R:${Formatters.formatRatio(item.shareRatio)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = EmeraldSuccess
                        )
                    }
                    item.status == DownloadStatus.ERROR && !item.errorMessage.isNullOrBlank() -> {
                        Text(
                            text = item.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    else -> {
                        Text(
                            text = "$percent%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (FileActions.isPlayableMedia(item) && item.status != DownloadStatus.COMPLETED) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = EmeraldSuccess.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(onClick = onPlayWhileDownloading)
                            .testTag("play_while_downloading_${item.id}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PlayCircle,
                                contentDescription = "Play while downloading",
                                tint = EmeraldSuccess,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Play Now",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldSuccess
                            )
                        }
                    }
                }
            }
        }
    }
}
