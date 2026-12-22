package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.model.ThemeMode
import com.example.data.prefs.EngineSettings
import com.example.engine.AdBlocker
import com.example.engine.Formatters
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.MonoMetricStyle

@Composable
fun SettingsScreen(
    settings: EngineSettings,
    onDefaultThreadsChange: (Int) -> Unit,
    onMaxConcurrentChange: (Int) -> Unit,
    onDlLimitChange: (Int) -> Unit,
    onUlLimitChange: (Int) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onAutoExportChange: (Boolean) -> Unit,
    onClipboardDetectChange: (Boolean) -> Unit,
    onDhtChange: (Boolean) -> Unit,
    onPexChange: (Boolean) -> Unit,
    onLsdChange: (Boolean) -> Unit,
    onSeedAfterChange: (Boolean) -> Unit,
    onTurboBoostChange: (Boolean) -> Unit,
    onAdBlockEnabledChange: (Boolean) -> Unit,
    onBlockPopupsChange: (Boolean) -> Unit,
    onCosmeticFilterChange: (Boolean) -> Unit,
    onResetAdBlockStats: () -> Unit,
    totalActiveFilters: Int,
    onOpenHostsFilters: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 104.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineSmall
            )
        }

        // Speed Engine Section
        item {
            SettingsCard(title = "Turbo Speed Engine (HTTP/HTTPS)") {
                ToggleSettingRow(
                    title = "Turbo Boost Mode",
                    subtitle = "Work-stealing chunks, 256 KB buffers, 500 torrent peers & tracker boost",
                    checked = settings.turboBoost,
                    onCheckedChange = onTurboBoostChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(8 to "Balanced", 16 to "Fast 16x", 32 to "Turbo 32x").forEach { (threads, label) ->
                        FilterChip(
                            selected = settings.defaultThreads == threads,
                            onClick = { onDefaultThreadsChange(threads) },
                            label = { Text(label) }
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SliderSettingRow(
                    title = "Default parallel threads",
                    valueLabel = "${settings.defaultThreads} threads",
                    value = settings.defaultThreads.toFloat(),
                    range = 1f..32f,
                    steps = 30,
                    onChange = { onDefaultThreadsChange(it.toInt()) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SliderSettingRow(
                    title = "Max concurrent downloads",
                    valueLabel = "${settings.maxConcurrentDownloads}",
                    value = settings.maxConcurrentDownloads.toFloat(),
                    range = 1f..8f,
                    steps = 6,
                    onChange = { onMaxConcurrentChange(it.toInt()) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SliderSettingRow(
                    title = "Download speed limit",
                    valueLabel = if (settings.downloadSpeedLimitKbps <= 0) "Unlimited" else "${settings.downloadSpeedLimitKbps} KB/s",
                    value = settings.downloadSpeedLimitKbps.toFloat(),
                    range = 0f..10240f,
                    steps = 19,
                    onChange = { raw ->
                        val snapped = ((raw / 512f).toInt() * 512).coerceAtLeast(0)
                        onDlLimitChange(snapped)
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToggleSettingRow(
                    title = "Wi-Fi only downloads",
                    subtitle = "Pause active transfers on mobile data",
                    checked = settings.wifiOnly,
                    onCheckedChange = onWifiOnlyChange
                )
            }
        }

        // BitTorrent Section
        item {
            SettingsCard(title = "BitTorrent Engine (libtorrent4j)") {
                SliderSettingRow(
                    title = "Upload speed limit",
                    valueLabel = if (settings.uploadSpeedLimitKbps <= 0) "Unlimited" else "${settings.uploadSpeedLimitKbps} KB/s",
                    value = settings.uploadSpeedLimitKbps.toFloat(),
                    range = 0f..4096f,
                    steps = 15,
                    onChange = { raw ->
                        val snapped = ((raw / 256f).toInt() * 256).coerceAtLeast(0)
                        onUlLimitChange(snapped)
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToggleSettingRow(
                    title = "Enable DHT",
                    subtitle = "Trackerless peer discovery across swarm",
                    checked = settings.enableDht,
                    onCheckedChange = onDhtChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToggleSettingRow(
                    title = "Enable PeX",
                    subtitle = "Peer Exchange for faster swarm growth",
                    checked = settings.enablePex,
                    onCheckedChange = onPexChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToggleSettingRow(
                    title = "Local Service Discovery (LSD)",
                    subtitle = "Find peers on the same Wi-Fi LAN",
                    checked = settings.enableLsd,
                    onCheckedChange = onLsdChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToggleSettingRow(
                    title = "Seed after completion",
                    subtitle = "Keep sharing finished torrents with peers",
                    checked = settings.seedAfterComplete,
                    onCheckedChange = onSeedAfterChange
                )
            }
        }

        // BoltShield Ad Blocker Section
        item {
            val totalBlocked = settings.totalAdsBlocked + settings.totalPopupsBlocked
            SettingsCard(title = "BoltShield Ad & Tracker Blocker") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "$totalBlocked blocked • ${Formatters.formatBytes(totalBlocked * AdBlocker.ESTIMATED_BYTES_PER_AD)} saved",
                            style = MonoMetricStyle,
                            color = EmeraldSuccess
                        )
                        Text(
                            text = "${settings.totalPopupsBlocked} pop-ups stopped • ${settings.customBlockedDomains.size} custom rules",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (totalBlocked > 0L) {
                        TextButton(onClick = onResetAdBlockStats) {
                            Text("Reset")
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToggleSettingRow(
                    title = "Enable BoltShield",
                    subtitle = "Block ad networks, analytics & crypto miners",
                    checked = settings.adBlockEnabled,
                    onCheckedChange = onAdBlockEnabledChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToggleSettingRow(
                    title = "Popup & redirect guard",
                    subtitle = "Stop pop-unders and forced ad tabs",
                    checked = settings.blockPopups,
                    onCheckedChange = onBlockPopupsChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToggleSettingRow(
                    title = "Cosmetic ad hiding",
                    subtitle = "Collapse blank ad containers & sticky banners",
                    checked = settings.cosmeticFiltering,
                    onCheckedChange = onCosmeticFilterChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                OutlinedButton(
                    onClick = onOpenHostsFilters,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Hosts & filters ($totalActiveFilters active rules)")
                }
            }
        }

        // Storage & Smart Features
        item {
            SettingsCard(title = "Storage & Smart Tools") {
                ToggleSettingRow(
                    title = "Export to Downloads/BoltDM",
                    subtitle = "Copy completed files to public Downloads folder",
                    checked = settings.autoExportToPublicDownloads,
                    onCheckedChange = onAutoExportChange
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ToggleSettingRow(
                    title = "Clipboard link detector",
                    subtitle = "Suggest grabbing copied HTTP & magnet links",
                    checked = settings.smartClipboardDetect,
                    onCheckedChange = onClipboardDetectChange
                )
            }
        }

        // Appearance
        item {
            SettingsCard(title = "Appearance") {
                Text(
                    text = "Theme Mode",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onThemeModeChange(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }
            }
        }

        // About & Developer Credit
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "BoltDM v1.4 Turbo",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Developed By Er.R.Ranjan",
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Fast Multi-Thread • BitTorrent • BoltShield",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}

@Composable
private fun SliderSettingRow(
    title: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(text = valueLabel, style = MonoMetricStyle, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range),
            onValueChange = onChange,
            valueRange = range,
            steps = steps
        )
    }
}

@Composable
private fun ToggleSettingRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
