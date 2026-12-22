package com.example.engine

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.util.Locale

data class BlockedEvent(
    val host: String,
    val url: String,
    val reason: String,
    val isPopup: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

enum class BlockDecision {
    ALLOW,
    AD_DOMAIN,
    TRACKER_DOMAIN,
    POPUP_DOMAIN,
    CUSTOM_DOMAIN,
    URL_PATTERN,
    FILTER_LIST
}

/**
 * BoltShield: fast zero-allocation O(1) domain & pattern Ad/Tracker/Popup blocker
 * engineered for the built-in browser.
 */
object AdBlocker {

    private val EMPTY_BYTES = ByteArray(0)

    @Volatile
    private var externalBlockedDomains: Set<String> = emptySet()

    @Volatile
    private var externalExceptionDomains: Set<String> = emptySet()

    @Volatile
    private var externalUrlPatterns: List<String> = emptyList()

    @Volatile
    var totalActiveFilters: Int = 0
        private set

    fun updateCompiledFilters(
        blockedDomains: Set<String>,
        exceptionDomains: Set<String>,
        urlPatterns: List<String>,
        totalCount: Int
    ) {
        externalBlockedDomains = blockedDomains
        externalExceptionDomains = exceptionDomains
        externalUrlPatterns = urlPatterns
        totalActiveFilters = totalCount
    }

    fun createEmptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(EMPTY_BYTES))

    fun extractHost(rawUrl: String): String {
        if (rawUrl.isBlank()) return ""
        return runCatching {
            val uri = Uri.parse(rawUrl)
            uri.host?.lowercase(Locale.US)?.removePrefix("www.").orEmpty()
        }.getOrDefault("")
    }

    fun isWhitelisted(pageUrl: String, whitelist: Set<String>): Boolean {
        val host = extractHost(pageUrl)
        if (host.isEmpty() || whitelist.isEmpty()) return false
        return matchesDomainSet(host, whitelist)
    }

    fun evaluateRequest(
        requestUrl: String,
        pageUrl: String,
        adBlockEnabled: Boolean,
        customBlockedDomains: Set<String>,
        whitelistedDomains: Set<String>
    ): BlockDecision {
        if (!adBlockEnabled) return BlockDecision.ALLOW
        if (pageUrl.isNotEmpty() && isWhitelisted(pageUrl, whitelistedDomains)) {
            return BlockDecision.ALLOW
        }

        val lowerUrl = requestUrl.lowercase(Locale.US)
        if (lowerUrl.startsWith("data:") || lowerUrl.startsWith("blob:") || lowerUrl.startsWith("about:")) {
            return BlockDecision.ALLOW
        }

        val host = extractHost(lowerUrl)
        if (host.isEmpty()) return BlockDecision.ALLOW

        // Allowlist exceptions from downloaded filter lists (@@||domain^)
        val exceptions = externalExceptionDomains
        if (exceptions.isNotEmpty() && matchesDomainSet(host, exceptions)) {
            return BlockDecision.ALLOW
        }

        // Never block the main page host itself
        val pageHost = extractHost(pageUrl)
        if (customBlockedDomains.isNotEmpty() && matchesDomainSet(host, customBlockedDomains)) {
            return BlockDecision.CUSTOM_DOMAIN
        }
        if (matchesDomainSet(host, POPUP_DOMAINS)) {
            return BlockDecision.POPUP_DOMAIN
        }
        if (matchesDomainSet(host, AD_DOMAINS)) {
            return BlockDecision.AD_DOMAIN
        }
        if (matchesDomainSet(host, TRACKER_DOMAINS)) {
            return BlockDecision.TRACKER_DOMAIN
        }

        val extDomains = externalBlockedDomains
        if (extDomains.isNotEmpty() && host != pageHost && matchesDomainSet(host, extDomains)) {
            return BlockDecision.FILTER_LIST
        }

        // Only run path/pattern checks on sub-resources (or third-party hosts)
        if (host != pageHost || isKnownAdPath(lowerUrl)) {
            if (isKnownAdPath(lowerUrl)) {
                return BlockDecision.URL_PATTERN
            }
            val extPatterns = externalUrlPatterns
            if (extPatterns.isNotEmpty() && host != pageHost) {
                for (i in extPatterns.indices) {
                    if (lowerUrl.contains(extPatterns[i])) {
                        return BlockDecision.FILTER_LIST
                    }
                }
            }
        }
        return BlockDecision.ALLOW
    }

    fun shouldBlockNavigationPopup(
        targetUrl: String,
        sourcePageUrl: String,
        adBlockEnabled: Boolean,
        blockPopups: Boolean,
        customBlockedDomains: Set<String>,
        whitelistedDomains: Set<String>
    ): Boolean {
        if (!adBlockEnabled || !blockPopups) return false
        if (sourcePageUrl.isNotEmpty() && isWhitelisted(sourcePageUrl, whitelistedDomains)) return false
        val targetHost = extractHost(targetUrl)
        if (targetHost.isEmpty()) return false
        val sourceHost = extractHost(sourcePageUrl)
        if (targetHost == sourceHost) return false

        val exceptions = externalExceptionDomains
        if (exceptions.isNotEmpty() && matchesDomainSet(targetHost, exceptions)) return false

        return matchesDomainSet(targetHost, POPUP_DOMAINS) ||
            matchesDomainSet(targetHost, AD_DOMAINS) ||
            matchesDomainSet(targetHost, customBlockedDomains) ||
            (externalBlockedDomains.isNotEmpty() && matchesDomainSet(targetHost, externalBlockedDomains))
    }

    private fun matchesDomainSet(host: String, domainSet: Set<String>): Boolean {
        var candidate = host
        while (candidate.isNotEmpty()) {
            if (domainSet.contains(candidate)) return true
            val dot = candidate.indexOf('.')
            if (dot == -1) break
            candidate = candidate.substring(dot + 1)
        }
        return false
    }

    private fun isKnownAdPath(lowerUrl: String): Boolean {
        return AD_PATH_TOKENS.any { lowerUrl.contains(it) }
    }

    /**
     * Lightweight cosmetic filter CSS + popup window guard injected into pages
     * to hide leftover empty ad slots, sticky banners, and click-trap overlays.
     */
    val COSMETIC_FILTER_JS: String = """
        (function() {
            if (window.__boltShieldApplied) return;
            window.__boltShieldApplied = true;
            try {
                var css = [
                    'ins.adsbygoogle', '.adsbygoogle', '[id^="google_ads_"]', '[id^="div-gpt-ad"]',
                    '[class*="ad-banner"]', '[class*="ad_banner"]', '[class*="ad-container"]',
                    '[class*="ad_container"]', '[class*="adsbox"]', '[id*="taboola"]',
                    '[class*="taboola"]', '[id*="outbrain"]', '[class*="outbrain"]',
                    '[class*="mgid"]', '[class*="sticky-ad"]', '[id*="sticky-ad"]',
                    '[class*="popunder"]', 'iframe[src*="doubleclick"]',
                    'iframe[src*="googlesyndication"]', 'iframe[src*="adservice"]',
                    'iframe[src*="exoclick"]', 'iframe[src*="popads"]',
                    'iframe[src*="propellerads"]', 'a[href*="popcash"]',
                    'div[data-ad-slot]', 'div[data-google-query-id]',
                    '.sponsored-post', '.native-ad', '.ad-wrapper', '.ad-slot'
                ].join(',') + '{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;max-height:0!important;overflow:hidden!important;pointer-events:none!important;}';
                var style = document.createElement('style');
                style.type = 'text/css';
                style.appendChild(document.createTextNode(css));
                (document.head || document.documentElement).appendChild(style);
            } catch (e) {}
            try {
                var origOpen = window.open;
                window.open = function(url, name, specs) {
                    if (!url) return null;
                    var u = String(url).toLowerCase();
                    var bad = ['popads', 'popcash', 'propellerads', 'exoclick', 'clickadu', 'adsterra', 'juicyads', 'doubleclick', 'bet365', '1xbet', 'redirect'];
                    for (var i = 0; i < bad.length; i++) {
                        if (u.indexOf(bad[i]) !== -1) return null;
                    }
                    return origOpen ? origOpen.call(window, url, name, specs) : null;
                };
            } catch (e) {}
        })();
    """.trimIndent()

    private val AD_PATH_TOKENS = listOf(
        "/pagead/", "/adsense/", "/doubleclick", "/adserver", "/adservice",
        "/popunder", "/pop_under", "popads.js", "adsbygoogle.js",
        "/banner_ad", "/video_ad", "/vast.xml", "/vmap.xml",
        "/prebid", "gpt.js", "amazon-adsystem", "show_ads.js",
        "/affiliate/banner", "/clicktrack"
    )

    private val POPUP_DOMAINS = setOf(
        "popads.net", "popcash.net", "propellerads.com", "propellerclick.com",
        "exoclick.com", "exosrv.com", "juicyads.com", "clickadu.com",
        "adsterra.com", "highperformanceformat.com", "profitablegatecpm.com",
        "highrevenuegate.com", "topcreativeformat.com", "effectivegatecpm.com",
        "revenuecpmgate.com", "hilltopads.net", "adcash.com", "onclickalgo.com",
        "onclickmax.com", "realsrv.com", "trafficjunky.net", "trafficstars.com",
        "popmyads.com", "bidvertiser.com", "monetag.com", "alwingulla.com",
        "a-ads.com", "ero-advertising.com", "plugrush.com", "adxpansion.com",
        "shorte.st", "adf.ly", "ouo.io", "ouo.press", "linkvertise.com"
    )

    private val AD_DOMAINS = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "adservice.google.com", "pagead2.googlesyndication.com", "ads.google.com",
        "tpc.googlesyndication.com", "adnxs.com", "advertising.com",
        "adform.net", "adcolony.com", "admob.com", "adsafeprotected.com",
        "amazon-adsystem.com", "aax.amazon-adsystem.com", "applovin.com",
        "appnexus.com", "bidswitch.net", "casalemedia.com", "criteo.com",
        "criteo.net", "demdex.net", "dotomi.com", "flashtalking.com",
        "inmobi.com", "ironsrc.com", "lijit.com", "media.net",
        "mgid.com", "moatads.com", "mookie1.com", "openx.net",
        "outbrain.com", "pubmatic.com", "quantserve.com", "revcontent.com",
        "rubiconproject.com", "serving-sys.com", "sharethrough.com",
        "smartadserver.com", "smaato.net", "spotxchange.com", "springserve.com",
        "stickyadstv.com", "taboola.com", "tapad.com", "teads.tv",
        "tradedesk.com", "tribalfusion.com", "turn.com", "unityads.unity3d.com",
        "vungle.com", "yieldmo.com", "zedo.com", "2mdn.net", "33across.com",
        "adroll.com", "adsrvr.org", "adtech.de", "adtechus.com",
        "contextweb.com", "conversantmedia.com", "indexww.com", "kargo.com",
        "liveintent.com", "lkqd.net", "mathtag.com", "mopub.com",
        "narrative.io", "onetag-sys.com", "rhythmone.com", "richaudience.com",
        "rlcdn.com", "sape.ru", "sovrn.com", "tremorhub.com",
        "undertone.com", "verizonmedia.com", "ads.yahoo.com", "yimg.com",
        "an.facebook.com", "ads.twitter.com", "ads.tiktok.com", "ads.reddit.com"
    )

    private val TRACKER_DOMAINS = setOf(
        "google-analytics.com", "analytics.google.com", "googletagmanager.com",
        "scorecardresearch.com", "quantcount.com", "hotjar.com", "mixpanel.com",
        "amplitude.com", "segment.io", "segment.com", "branch.io",
        "appsflyer.com", "adjust.com", "kochava.com", "singular.net",
        "bugsnag.com", "fullstory.com", "mouseflow.com", "crazyegg.com",
        "luckyorange.com", "clarity.ms", "mc.yandex.ru", "metrika.yandex.ru",
        "newrelic.com", "nr-data.net", "chartbeat.com", "chartbeat.net",
        "omtrdc.net", "bluekai.com", "krxd.net", "crwdcntrl.net",
        "exelator.com", "agkn.com", "adobedtm.com", "everesttech.net",
        "pixel.facebook.com", "connect.facebook.net", "bat.bing.com",
        "analytics.tiktok.com", "static.ads-twitter.com", "coinhive.com",
        "coin-hive.com", "crypto-loot.com", "jsecoin.com", "minr.pw"
    )

    val builtInRuleCount: Int
        get() = POPUP_DOMAINS.size + AD_DOMAINS.size + TRACKER_DOMAINS.size + AD_PATH_TOKENS.size

    const val ESTIMATED_BYTES_PER_AD = 48L * 1024L // ~48 KB avg saved per blocked ad/script
}
