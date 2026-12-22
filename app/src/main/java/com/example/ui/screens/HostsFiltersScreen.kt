package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.engine.FilterListItem
import com.example.engine.Formatters
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.MonoMetricStyle
import com.example.util.FileActions
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HostsFiltersScreen(
    filterLists: List<FilterListItem>,
    totalActiveFilters: Int,
    manualRules: Set<String>,
    isUpdatingAny: Boolean,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onToggleList: (String, Boolean) -> Unit,
    onUpdateList: (String) -> Unit,
    onUpdateAllEnabled: () -> Unit,
    onClearListCache: (String) -> Unit,
    onEnableAll: (Boolean) -> Unit,
    onAddCustomList: (name: String, url: String) -> Unit,
    onRemoveCustomList: (String) -> Unit,
    onAddManualRule: (String) -> Unit,
    onRemoveManualRule: (String) -> Unit,
    onSaveAndApply: () -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showTopMenu by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }
    var showAddCustomListDialog by remember { mutableStateOf(false) }
    var viewingUrlItem by remember { mutableStateOf<FilterListItem?>(null) }

    val numberFormatter = remember { NumberFormat.getIntegerInstance(Locale.US) }
    val dateFormatter = remember { SimpleDateFormat("MMM d, yyyy h:mm a", Locale.US) }

    val visibleLists = remember(filterLists, searchQuery) {
        if (searchQuery.isBlank()) filterLists
        else filterLists.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
                it.url.contains(searchQuery, ignoreCase = true)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Hosts & filters",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("hosts_filters_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            isSearchActive = !isSearchActive
                            if (!isSearchActive) searchQuery = ""
                        },
                        modifier = Modifier.testTag("hosts_filters_search_button")
                    ) {
                        Icon(
                            imageVector = if (isSearchActive) Icons.Filled.Close else Icons.Filled.Search,
                            contentDescription = "Search filter lists"
                        )
                    }
                    IconButton(
                        onClick = onUpdateAllEnabled,
                        enabled = !isUpdatingAny,
                        modifier = Modifier.testTag("hosts_filters_refresh_all_button")
                    ) {
                        if (isUpdatingAny) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = "Update all enabled filter lists")
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { showTopMenu = true },
                            modifier = Modifier.testTag("hosts_filters_more_button")
                        ) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Filter list options")
                        }
                        DropdownMenu(
                            expanded = showTopMenu,
                            onDismissRequest = { showTopMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Add custom filter list") },
                                leadingIcon = { Icon(Icons.Filled.Add, contentDescription = null) },
                                onClick = {
                                    showTopMenu = false
                                    showAddCustomListDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Enable all lists") },
                                onClick = {
                                    showTopMenu = false
                                    onEnableAll(true)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Disable all lists") },
                                onClick = {
                                    showTopMenu = false
                                    onEnableAll(false)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Reset defaults") },
                                onClick = {
                                    showTopMenu = false
                                    onResetDefaults()
                                }
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onSaveAndApply,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = CircleShape,
                modifier = Modifier.testTag("hosts_filters_save_fab")
            ) {
                Icon(Icons.Filled.Save, contentDescription = "Save and apply filter lists")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Total active filters header strip
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Total active filters: ${numberFormatter.format(totalActiveFilters)}",
                        style = MaterialTheme.typography.titleMedium.copy(fontStyle = FontStyle.Italic),
                        color = if (totalActiveFilters > 0) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("total_active_filters_text")
                    )

                    AnimatedVisibility(visible = isSearchActive) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Search filter lists…") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Filled.Close, contentDescription = "Clear search")
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(bottom = 10.dp)
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(visibleLists, key = { it.id }) { item ->
                    FilterListCard(
                        item = item,
                        formattedCount = numberFormatter.format(item.filterCount),
                        formattedUpdated = if (item.lastUpdatedMillis > 0L) {
                            dateFormatter.format(Date(item.lastUpdatedMillis))
                        } else {
                            "N/A"
                        },
                        onToggle = { enabled -> onToggleList(item.id, enabled) },
                        onCardClick = {
                            when {
                                item.isManual -> showManualDialog = true
                                item.url.isNotBlank() -> viewingUrlItem = item
                            }
                        },
                        onUpdateNow = { onUpdateList(item.id) },
                        onEditManual = { showManualDialog = true },
                        onViewUrl = { viewingUrlItem = item },
                        onClearCache = { onClearListCache(item.id) },
                        onRemoveCustom = { onRemoveCustomList(item.id) }
                    )
                }

                item {
                    Text(
                        text = "Tap the refresh button to download live filter rules, then tap Save to apply.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }
        }
    }

    // Manual Filters Editor Dialog
    if (showManualDialog) {
        var newRule by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showManualDialog = false },
            title = { Text("Manual filters (${manualRules.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Add domains to block immediately (e.g. ads.example.com).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newRule,
                            onValueChange = { newRule = it },
                            placeholder = { Text("ads.example.com") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                if (newRule.isNotBlank()) {
                                    onAddManualRule(newRule)
                                    newRule = ""
                                }
                            },
                            modifier = Modifier.testTag("add_manual_rule_button")
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Add manual rule")
                        }
                    }
                    if (manualRules.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            manualRules.sorted().forEach { rule ->
                                InputChip(
                                    selected = true,
                                    onClick = { onRemoveManualRule(rule) },
                                    label = { Text(rule, maxLines = 1) },
                                    trailingIcon = {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = "Remove $rule",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "No manual rules added yet.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showManualDialog = false }) {
                    Text("Done")
                }
            }
        )
    }

    // Add Custom Filter List Dialog
    if (showAddCustomListDialog) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddCustomListDialog = false },
            title = { Text("Add custom filter list") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("List name") },
                        placeholder = { Text("e.g. My Custom Hosts") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("Filter / Hosts URL") },
                        placeholder = { Text("https://example.com/hosts.txt") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (name.isNotBlank() && url.isNotBlank()) {
                            onAddCustomList(name, url)
                            showAddCustomListDialog = false
                        }
                    }
                ) {
                    Text("Add & Update")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddCustomListDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // View Source URL Dialog
    viewingUrlItem?.let { item ->
        AlertDialog(
            onDismissRequest = { viewingUrlItem = null },
            title = { Text(item.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (item.isBuiltIn) {
                            "Built-in BoltShield protection list bundled inside BoltDM."
                        } else {
                            item.url
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!item.errorMessage.isNullOrBlank()) {
                        Text(
                            text = "Last error: ${item.errorMessage}",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberWarning
                        )
                    }
                }
            },
            confirmButton = {
                if (item.url.isNotBlank()) {
                    TextButton(
                        onClick = {
                            FileActions.copyToClipboard(context, "Filter URL", item.url)
                            android.widget.Toast.makeText(context, "URL copied", android.widget.Toast.LENGTH_SHORT).show()
                            viewingUrlItem = null
                        }
                    ) {
                        Text("Copy URL")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { viewingUrlItem = null }) {
                    Text("Close")
                }
            }
        )
    }
}

@Composable
private fun FilterListCard(
    item: FilterListItem,
    formattedCount: String,
    formattedUpdated: String,
    onToggle: (Boolean) -> Unit,
    onCardClick: () -> Unit,
    onUpdateNow: () -> Unit,
    onEditManual: () -> Unit,
    onViewUrl: () -> Unit,
    onClearCache: () -> Unit,
    onRemoveCustom: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val badgeColor = when {
        item.isManual -> MaterialTheme.colorScheme.primary
        item.isBuiltIn -> EmeraldSuccess
        item.enabled -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val sizeLabel = if (item.sizeBytes > 0L) Formatters.formatBytes(item.sizeBytes) else "N/A"

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (item.enabled) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.85f)
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.38f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCardClick)
            .testTag("filter_list_card_${item.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(badgeColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                when {
                    item.isUpdating -> CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    item.isManual -> Icon(
                        Icons.Filled.Edit,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(20.dp)
                    )
                    item.isBuiltIn -> Icon(
                        Icons.Filled.Shield,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(20.dp)
                    )
                    else -> Icon(
                        Icons.Filled.Public,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontStyle = FontStyle.Italic),
                    color = if (item.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Filters: $formattedCount",
                        style = MonoMetricStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!item.isManual && !item.isBuiltIn) {
                        Text(
                            text = "Size: $sizeLabel",
                            style = MonoMetricStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                when {
                    item.isUpdating -> Text(
                        text = "Downloading & parsing…",
                        style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                        color = MaterialTheme.colorScheme.primary
                    )
                    !item.errorMessage.isNullOrBlank() -> Text(
                        text = "Update failed: ${item.errorMessage}",
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberWarning,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    item.isBuiltIn -> Text(
                        text = "Built-in BoltShield rules",
                        style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                        color = EmeraldSuccess
                    )
                    item.isManual -> Text(
                        text = if (item.filterCount > 0) "Tap to edit rules" else "N/A",
                        style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    else -> Text(
                        text = formattedUpdated,
                        style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.width(6.dp))

            Switch(
                checked = item.enabled,
                onCheckedChange = onToggle,
                modifier = Modifier.testTag("filter_switch_${item.id}")
            )

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Options for ${item.name}")
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    if (item.isManual) {
                        DropdownMenuItem(
                            text = { Text("Edit manual rules") },
                            leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onEditManual()
                            }
                        )
                    } else if (!item.isBuiltIn) {
                        DropdownMenuItem(
                            text = { Text("Update now") },
                            leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onUpdateNow()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("View source URL") },
                            leadingIcon = { Icon(Icons.Filled.Public, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onViewUrl()
                            }
                        )
                        if (item.sizeBytes > 0L) {
                            DropdownMenuItem(
                                text = { Text("Clear cached file") },
                                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onClearCache()
                                }
                            )
                        }
                    } else {
                        DropdownMenuItem(
                            text = { Text("About built-in list") },
                            onClick = {
                                menuExpanded = false
                                onViewUrl()
                            }
                        )
                    }
                    if (item.isCustom) {
                        DropdownMenuItem(
                            text = { Text("Remove list") },
                            leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onRemoveCustom()
                            }
                        )
                    }
                }
            }
        }
    }
}
