package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.GppMaybe
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.model.SniffedResource
import com.example.data.prefs.EngineSettings
import com.example.engine.AdBlocker
import com.example.engine.BlockDecision
import com.example.engine.BlockedEvent
import com.example.engine.Formatters
import com.example.ui.components.CategoryIconBadge
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.MonoMetricStyle
import com.example.ui.theme.MonoSpeedHeroStyle

private data class PortalShortcut(val title: String, val subtitle: String, val url: String)

private val LEGAL_PORTALS = listOf(
    PortalShortcut("Ubuntu Torrents", "Official Linux ISO downloads", "https://ubuntu.com/download/alternative-downloads"),
    PortalShortcut("Blender Open Movies", "4K CC video files", "https://studio.blender.org/films/"),
    PortalShortcut("Internet Archive", "Public domain archives", "https://archive.org/details/movies"),
    PortalShortcut("Project Gutenberg", "Free classic eBooks", "https://www.gutenberg.org/")
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    settings: EngineSettings,
    sniffedResources: List<SniffedResource>,
    blockedEvents: List<BlockedEvent>,
    sessionAdsBlocked: Int,
    sessionPopupsBlocked: Int,
    totalActiveFilters: Int,
    onResourceSniffed: (SniffedResource) -> Unit,
    onClearSniffed: () -> Unit,
    onAdBlocked: (BlockedEvent) -> Unit,
    onClearBlockedEvents: () -> Unit,
    onAdBlockEnabledChange: (Boolean) -> Unit,
    onBlockPopupsChange: (Boolean) -> Unit,
    onCosmeticFilterChange: (Boolean) -> Unit,
    onToggleWhitelist: (String) -> Unit,
    onAddCustomDomain: (String) -> Unit,
    onRemoveCustomDomain: (String) -> Unit,
    onOpenHostsFilters: () -> Unit,
    onGrabUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf("") }
    var urlBarText by remember { mutableStateOf("") }
    var pageProgress by remember { mutableIntStateOf(0) }
    var showSnifferSheet by remember { mutableStateOf(false) }
    var showShieldSheet by remember { mutableStateOf(false) }
    var customDomainInput by remember { mutableStateOf("") }

    // Keep fresh settings readable from WebViewClient background thread
    val latestSettings by rememberUpdatedState(settings)
    val latestCurrentUrl by rememberUpdatedState(currentUrl)
    val latestOnAdBlocked by rememberUpdatedState(onAdBlocked)

    val currentHost = remember(currentUrl) { AdBlocker.extractHost(currentUrl) }
    val isCurrentSiteWhitelisted = remember(currentUrl, settings.whitelistedDomains) {
        currentHost.isNotEmpty() && AdBlocker.isWhitelisted(currentUrl, settings.whitelistedDomains)
    }
    val shieldActive = settings.adBlockEnabled && !isCurrentSiteWhitelisted
    val totalSessionBlocked = sessionAdsBlocked + sessionPopupsBlocked
    val totalLifetimeBlocked = settings.totalAdsBlocked + settings.totalPopupsBlocked

    fun navigate(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        if (Formatters.isMagnetLink(trimmed)) {
            onGrabUrl(trimmed)
            return
        }
        val target = when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains(".") && !trimmed.contains(" ") -> "https://$trimmed"
            else -> "https://duckduckgo.com/?q=${java.net.URLEncoder.encode(trimmed, "UTF-8")}"
        }
        currentUrl = target
        urlBarText = target
        webViewRef?.loadUrl(target)
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Premium Browser Bar with live BoltShield button
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { webViewRef?.goBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Browser back")
                        }
                        OutlinedTextField(
                            value = urlBarText,
                            onValueChange = { urlBarText = it },
                            placeholder = { Text("Search or paste URL…", maxLines = 1) },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { navigate(urlBarText) }),
                            trailingIcon = {
                                if (currentUrl.isNotBlank()) {
                                    IconButton(onClick = { webViewRef?.reload() }) {
                                        Icon(Icons.Filled.Refresh, contentDescription = "Reload", modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("browser_url_input")
                        )
                        // BoltShield live badge button
                        IconButton(
                            onClick = { showShieldSheet = true },
                            modifier = Modifier.testTag("browser_shield_button")
                        ) {
                            BadgedBox(
                                badge = {
                                    if (shieldActive && totalSessionBlocked > 0) {
                                        Badge(containerColor = EmeraldSuccess, contentColor = MaterialTheme.colorScheme.background) {
                                            Text(if (totalSessionBlocked > 99) "99+" else totalSessionBlocked.toString())
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (shieldActive) Icons.Filled.GppGood else Icons.Filled.GppMaybe,
                                    contentDescription = "BoltShield Ad Blocker",
                                    tint = if (shieldActive) EmeraldSuccess else AmberWarning,
                                    modifier = Modifier.size(23.dp)
                                )
                            }
                        }
                        IconButton(onClick = {
                            currentUrl = ""
                            urlBarText = ""
                        }) {
                            Icon(Icons.Filled.Home, contentDescription = "Browser home")
                        }
                    }
                    if (pageProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { pageProgress / 100f },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            if (currentUrl.isBlank()) {
                val glowPrimary = EmeraldSuccess.copy(alpha = 0.16f)
                val glowCyan = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Premium BoltShield Hero Protection Banner
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            1.dp,
                            if (shieldActive) EmeraldSuccess.copy(alpha = 0.4f) else AmberWarning.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showShieldSheet = true }
                    ) {
                        Column(
                            modifier = Modifier
                                .drawBehind {
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            colors = listOf(if (shieldActive) glowPrimary else glowCyan, androidx.compose.ui.graphics.Color.Transparent),
                                            center = Offset(size.width * 0.9f, size.height * 0.2f),
                                            radius = size.width * 0.7f
                                        )
                                    )
                                }
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(46.dp)
                                            .clip(CircleShape)
                                            .background(
                                                (if (shieldActive) EmeraldSuccess else AmberWarning).copy(alpha = 0.16f)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Shield,
                                            contentDescription = null,
                                            tint = if (shieldActive) EmeraldSuccess else AmberWarning,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = "BoltShield Protection",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (settings.adBlockEnabled) "Ads, pop-ups & trackers blocked" else "Shield is currently paused",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = (if (settings.adBlockEnabled) EmeraldSuccess else AmberWarning).copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = if (settings.adBlockEnabled) "ON" else "OFF",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (settings.adBlockEnabled) EmeraldSuccess else AmberWarning,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                ShieldMetric("ADS BLOCKED", totalLifetimeBlocked.toString(), EmeraldSuccess)
                                ShieldMetric("POP-UPS", settings.totalPopupsBlocked.toString(), MaterialTheme.colorScheme.primary)
                                ShieldMetric(
                                    "DATA SAVED",
                                    Formatters.formatBytes(totalLifetimeBlocked * AdBlocker.ESTIMATED_BYTES_PER_AD),
                                    MaterialTheme.colorScheme.secondary
                                )
                            }
                        }
                    }

                    // Smart Media Sniffer Info Strip
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                Icons.Filled.Bolt,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                            Text(
                                text = "Ad-free browsing + automatic detection of videos, archives, PDFs, and magnet links.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Text("Open-Source Download Portals", style = MaterialTheme.typography.titleSmall)

                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.height(260.dp)
                    ) {
                        items(LEGAL_PORTALS) { portal ->
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { navigate(portal.url) }
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Filled.Public,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Text(
                                        text = portal.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = portal.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            this.settings.javaScriptEnabled = true
                            this.settings.domStorageEnabled = true
                            this.settings.loadWithOverviewMode = true
                            this.settings.useWideViewPort = true
                            this.settings.builtInZoomControls = true
                            this.settings.displayZoomControls = false
                            this.settings.javaScriptCanOpenWindowsAutomatically = false
                            this.settings.setSupportMultipleWindows(false)

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    pageProgress = newProgress
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    if (!url.isNullOrBlank()) {
                                        urlBarText = url
                                        currentUrl = url
                                    }
                                    val s = latestSettings
                                    if (s.adBlockEnabled && s.cosmeticFiltering &&
                                        !AdBlocker.isWhitelisted(url.orEmpty(), s.whitelistedDomains)
                                    ) {
                                        view?.evaluateJavascript(AdBlocker.COSMETIC_FILTER_JS, null)
                                    }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    val s = latestSettings
                                    if (s.adBlockEnabled && s.cosmeticFiltering &&
                                        !AdBlocker.isWhitelisted(url.orEmpty(), s.whitelistedDomains)
                                    ) {
                                        view?.evaluateJavascript(AdBlocker.COSMETIC_FILTER_JS, null)
                                    }
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val target = request?.url?.toString().orEmpty()
                                    if (Formatters.isMagnetLink(target)) {
                                        onGrabUrl(target)
                                        return true
                                    }
                                    val s = latestSettings
                                    if (AdBlocker.shouldBlockNavigationPopup(
                                            targetUrl = target,
                                            sourcePageUrl = latestCurrentUrl,
                                            adBlockEnabled = s.adBlockEnabled,
                                            blockPopups = s.blockPopups,
                                            customBlockedDomains = s.customBlockedDomains,
                                            whitelistedDomains = s.whitelistedDomains
                                        )
                                    ) {
                                        latestOnAdBlocked(
                                            BlockedEvent(
                                                host = AdBlocker.extractHost(target),
                                                url = target,
                                                reason = "Pop-up / redirect blocked",
                                                isPopup = true
                                            )
                                        )
                                        return true
                                    }
                                    return false
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? {
                                    val reqUrl = request?.url?.toString().orEmpty()
                                    if (reqUrl.isBlank()) return super.shouldInterceptRequest(view, request)

                                    val s = latestSettings
                                    val decision = AdBlocker.evaluateRequest(
                                        requestUrl = reqUrl,
                                        pageUrl = latestCurrentUrl,
                                        adBlockEnabled = s.adBlockEnabled,
                                        customBlockedDomains = s.customBlockedDomains,
                                        whitelistedDomains = s.whitelistedDomains
                                    )
                                    if (decision != BlockDecision.ALLOW) {
                                        val label = when (decision) {
                                            BlockDecision.POPUP_DOMAIN -> "Pop-up ad"
                                            BlockDecision.TRACKER_DOMAIN -> "Tracker"
                                            BlockDecision.CUSTOM_DOMAIN -> "Custom rule"
                                            BlockDecision.URL_PATTERN -> "Ad script"
                                            BlockDecision.FILTER_LIST -> "Filter list"
                                            else -> "Ad network"
                                        }
                                        latestOnAdBlocked(
                                            BlockedEvent(
                                                host = AdBlocker.extractHost(reqUrl),
                                                url = reqUrl,
                                                reason = label,
                                                isPopup = decision == BlockDecision.POPUP_DOMAIN
                                            )
                                        )
                                        return AdBlocker.createEmptyResponse()
                                    }

                                    if (Formatters.isSniffableUrl(reqUrl)) {
                                        val name = Formatters.extractFileNameFromUrl(reqUrl)
                                        val mime = Formatters.guessMimeType(name)
                                        val cat = Formatters.detectCategory(name, mime, Formatters.isMagnetLink(reqUrl))
                                        onResourceSniffed(
                                            SniffedResource(
                                                url = reqUrl,
                                                title = name,
                                                mimeType = mime,
                                                category = cat
                                            )
                                        )
                                    }
                                    return super.shouldInterceptRequest(view, request)
                                }
                            }

                            setDownloadListener(DownloadListener { url, _, _, mimetype, contentLength ->
                                if (!url.isNullOrBlank()) {
                                    val name = Formatters.extractFileNameFromUrl(url, mimetype)
                                    onResourceSniffed(
                                        SniffedResource(
                                            url = url,
                                            title = name,
                                            mimeType = mimetype.orEmpty(),
                                            category = Formatters.detectCategory(name, mimetype.orEmpty()),
                                            sizeHint = contentLength
                                        )
                                    )
                                    onGrabUrl(url)
                                }
                            })

                            loadUrl(currentUrl)
                            webViewRef = this
                        }
                    },
                    update = { webView ->
                        if (webView.url != currentUrl && currentUrl.isNotBlank()) {
                            webView.loadUrl(currentUrl)
                        }
                    }
                )
            }
        }

        // Floating Sniffer Counter Button
        if (sniffedResources.isNotEmpty()) {
            FloatingActionButton(
                onClick = { showSnifferSheet = true },
                containerColor = MaterialTheme.colorScheme.secondary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 16.dp)
                    .testTag("sniffer_fab")
            ) {
                BadgedBox(
                    badge = {
                        Badge { Text(sniffedResources.size.toString()) }
                    }
                ) {
                    Icon(Icons.Filled.Download, contentDescription = "Captured downloadable links")
                }
            }
        }
    }

    // BoltShield Control & Stats Sheet
    if (showShieldSheet) {
        ModalBottomSheet(
            onDismissRequest = { showShieldSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (shieldActive) Icons.Filled.GppGood else Icons.Filled.GppMaybe,
                            contentDescription = null,
                            tint = if (shieldActive) EmeraldSuccess else AmberWarning,
                            modifier = Modifier.size(30.dp)
                        )
                        Column {
                            Text("BoltShield", style = MaterialTheme.typography.headlineSmall)
                            AnimatedContent(targetState = shieldActive, label = "shield_status") { active ->
                                Text(
                                    text = if (active) "Active protection engaged" else "Paused for this view",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (active) EmeraldSuccess else AmberWarning
                                )
                            }
                        }
                    }
                    Switch(
                        checked = settings.adBlockEnabled,
                        onCheckedChange = {
                            onAdBlockEnabledChange(it)
                            webViewRef?.reload()
                        }
                    )
                }

                // Live Stats Deck
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        ShieldMetric("THIS SESSION", totalSessionBlocked.toString(), EmeraldSuccess)
                        ShieldMetric("POP-UPS", settings.totalPopupsBlocked.toString(), MaterialTheme.colorScheme.primary)
                        ShieldMetric(
                            "DATA SAVED",
                            Formatters.formatBytes(totalLifetimeBlocked * AdBlocker.ESTIMATED_BYTES_PER_AD),
                            MaterialTheme.colorScheme.secondary
                        )
                    }
                }

                // Site whitelist button if browsing a website
                if (currentHost.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            onToggleWhitelist(currentHost)
                            webViewRef?.reload()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (isCurrentSiteWhitelisted) Icons.Filled.Shield else Icons.Filled.Block,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (isCurrentSiteWhitelisted) "Enable shield on $currentHost"
                            else "Pause shield on $currentHost"
                        )
                    }
                }

                // Quick Shield Toggles
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Popup & Redirect Guard", style = MaterialTheme.typography.titleSmall)
                                Text("Blocks aggressive pop-unders & ad redirects", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = settings.blockPopups, onCheckedChange = onBlockPopupsChange)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Cosmetic Ad Hiding", style = MaterialTheme.typography.titleSmall)
                                Text("Removes empty banner slots & sticky overlays", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = settings.cosmeticFiltering, onCheckedChange = onCosmeticFilterChange)
                        }
                    }
                }

                // Hosts & Filters Manager button
                OutlinedButton(
                    onClick = {
                        showShieldSheet = false
                        onOpenHostsFilters()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("browser_open_hosts_filters_button")
                ) {
                    Icon(Icons.Filled.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Hosts & filters ($totalActiveFilters active)")
                }

                // Custom Domain Blocker
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Custom Block Rule", style = MaterialTheme.typography.titleSmall)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = customDomainInput,
                            onValueChange = { customDomainInput = it },
                            placeholder = { Text("e.g. ads.example.com") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                if (customDomainInput.isNotBlank()) {
                                    onAddCustomDomain(customDomainInput)
                                    customDomainInput = ""
                                }
                            },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Add block domain")
                        }
                    }
                    if (settings.customBlockedDomains.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            settings.customBlockedDomains.forEach { domain ->
                                InputChip(
                                    selected = true,
                                    onClick = { onRemoveCustomDomain(domain) },
                                    label = { Text(domain) },
                                    trailingIcon = { Icon(Icons.Filled.Close, contentDescription = "Remove rule", modifier = Modifier.size(16.dp)) }
                                )
                            }
                        }
                    }
                }

                // Recent blocked requests log
                if (blockedEvents.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Recent Blocked (${blockedEvents.size})", style = MaterialTheme.typography.titleSmall)
                        TextButton(onClick = onClearBlockedEvents) { Text("Clear") }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        blockedEvents.take(8).forEach { ev ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = ev.host.ifBlank { ev.url },
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = ev.reason,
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
    }

    // Detected Downloadable Resources Sheet
    if (showSnifferSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSnifferSheet = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Detected Links (${sniffedResources.size})",
                        style = MaterialTheme.typography.titleLarge
                    )
                    TextButton(onClick = onClearSniffed) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
                LazyColumn(
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(sniffedResources, key = { it.url }) { res ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CategoryIconBadge(res.category, Formatters.isMagnetLink(res.url), size = 40.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = res.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = res.category.label + if (res.sizeHint > 0) " • ${Formatters.formatBytes(res.sizeHint)}" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Button(
                                    onClick = {
                                        showSnifferSheet = false
                                        onGrabUrl(res.url)
                                    }
                                ) {
                                    Text("Grab")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShieldMetric(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color
) {
    Column(horizontalAlignment = Alignment.Start) {
        Text(text = value, style = MonoSpeedHeroStyle, color = color)
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
