package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "boltdm_prefs")

data class EngineSettings(
    val defaultThreads: Int = 16,
    val maxConcurrentDownloads: Int = 4,
    val downloadSpeedLimitKbps: Int = 0, // 0 = unlimited
    val uploadSpeedLimitKbps: Int = 0,   // 0 = unlimited
    val wifiOnly: Boolean = false,
    val autoExportToPublicDownloads: Boolean = true,
    val smartClipboardDetect: Boolean = true,
    val enableDht: Boolean = true,
    val enablePex: Boolean = true,
    val enableLsd: Boolean = true,
    val seedAfterComplete: Boolean = true,
    val turboBoost: Boolean = true,
    // BoltShield Ad Blocker settings & lifetime telemetry
    val adBlockEnabled: Boolean = true,
    val blockPopups: Boolean = true,
    val cosmeticFiltering: Boolean = true,
    val whitelistedDomains: Set<String> = emptySet(),
    val customBlockedDomains: Set<String> = emptySet(),
    val totalAdsBlocked: Long = 0L,
    val totalPopupsBlocked: Long = 0L,
    val themeMode: ThemeMode = ThemeMode.DARK
)

class AppPreferences(private val context: Context) {
    private object Keys {
        val DEFAULT_THREADS = intPreferencesKey("default_threads")
        val MAX_CONCURRENT = intPreferencesKey("max_concurrent")
        val DL_LIMIT_KBPS = intPreferencesKey("dl_limit_kbps")
        val UL_LIMIT_KBPS = intPreferencesKey("ul_limit_kbps")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val AUTO_EXPORT = booleanPreferencesKey("auto_export")
        val CLIPBOARD_DETECT = booleanPreferencesKey("clipboard_detect")
        val ENABLE_DHT = booleanPreferencesKey("enable_dht")
        val ENABLE_PEX = booleanPreferencesKey("enable_pex")
        val ENABLE_LSD = booleanPreferencesKey("enable_lsd")
        val SEED_AFTER = booleanPreferencesKey("seed_after")
        val TURBO_BOOST = booleanPreferencesKey("turbo_boost")
        val ADBLOCK_ENABLED = booleanPreferencesKey("adblock_enabled")
        val BLOCK_POPUPS = booleanPreferencesKey("block_popups")
        val COSMETIC_FILTER = booleanPreferencesKey("cosmetic_filter")
        val WHITELIST_DOMAINS = stringSetPreferencesKey("whitelist_domains")
        val CUSTOM_BLOCK_DOMAINS = stringSetPreferencesKey("custom_block_domains")
        val TOTAL_ADS_BLOCKED = longPreferencesKey("total_ads_blocked")
        val TOTAL_POPUPS_BLOCKED = longPreferencesKey("total_popups_blocked")
        val THEME_MODE = stringPreferencesKey("theme_mode")
    }

    val settingsFlow: Flow<EngineSettings> = context.dataStore.data.map { prefs ->
        EngineSettings(
            defaultThreads = (prefs[Keys.DEFAULT_THREADS] ?: 16).coerceIn(1, 32),
            maxConcurrentDownloads = (prefs[Keys.MAX_CONCURRENT] ?: 4).coerceIn(1, 8),
            downloadSpeedLimitKbps = (prefs[Keys.DL_LIMIT_KBPS] ?: 0).coerceAtLeast(0),
            uploadSpeedLimitKbps = (prefs[Keys.UL_LIMIT_KBPS] ?: 0).coerceAtLeast(0),
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
            autoExportToPublicDownloads = prefs[Keys.AUTO_EXPORT] ?: true,
            smartClipboardDetect = prefs[Keys.CLIPBOARD_DETECT] ?: true,
            enableDht = prefs[Keys.ENABLE_DHT] ?: true,
            enablePex = prefs[Keys.ENABLE_PEX] ?: true,
            enableLsd = prefs[Keys.ENABLE_LSD] ?: true,
            seedAfterComplete = prefs[Keys.SEED_AFTER] ?: true,
            turboBoost = prefs[Keys.TURBO_BOOST] ?: true,
            adBlockEnabled = prefs[Keys.ADBLOCK_ENABLED] ?: true,
            blockPopups = prefs[Keys.BLOCK_POPUPS] ?: true,
            cosmeticFiltering = prefs[Keys.COSMETIC_FILTER] ?: true,
            whitelistedDomains = prefs[Keys.WHITELIST_DOMAINS] ?: emptySet(),
            customBlockedDomains = prefs[Keys.CUSTOM_BLOCK_DOMAINS] ?: emptySet(),
            totalAdsBlocked = (prefs[Keys.TOTAL_ADS_BLOCKED] ?: 0L).coerceAtLeast(0L),
            totalPopupsBlocked = (prefs[Keys.TOTAL_POPUPS_BLOCKED] ?: 0L).coerceAtLeast(0L),
            themeMode = prefs[Keys.THEME_MODE]?.let { name ->
                runCatching { ThemeMode.valueOf(name) }.getOrNull()
            } ?: ThemeMode.DARK
        )
    }

    suspend fun updateDefaultThreads(value: Int) {
        context.dataStore.edit { it[Keys.DEFAULT_THREADS] = value.coerceIn(1, 32) }
    }

    suspend fun updateMaxConcurrent(value: Int) {
        context.dataStore.edit { it[Keys.MAX_CONCURRENT] = value.coerceIn(1, 8) }
    }

    suspend fun updateDownloadSpeedLimit(kbps: Int) {
        context.dataStore.edit { it[Keys.DL_LIMIT_KBPS] = kbps.coerceAtLeast(0) }
    }

    suspend fun updateUploadSpeedLimit(kbps: Int) {
        context.dataStore.edit { it[Keys.UL_LIMIT_KBPS] = kbps.coerceAtLeast(0) }
    }

    suspend fun updateWifiOnly(enabled: Boolean) {
        context.dataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun updateAutoExport(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_EXPORT] = enabled }
    }

    suspend fun updateClipboardDetect(enabled: Boolean) {
        context.dataStore.edit { it[Keys.CLIPBOARD_DETECT] = enabled }
    }

    suspend fun updateDht(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ENABLE_DHT] = enabled }
    }

    suspend fun updatePex(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ENABLE_PEX] = enabled }
    }

    suspend fun updateLsd(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ENABLE_LSD] = enabled }
    }

    suspend fun updateSeedAfter(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SEED_AFTER] = enabled }
    }

    suspend fun updateTurboBoost(enabled: Boolean) {
        context.dataStore.edit { it[Keys.TURBO_BOOST] = enabled }
    }

    suspend fun updateAdBlockEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ADBLOCK_ENABLED] = enabled }
    }

    suspend fun updateBlockPopups(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BLOCK_POPUPS] = enabled }
    }

    suspend fun updateCosmeticFiltering(enabled: Boolean) {
        context.dataStore.edit { it[Keys.COSMETIC_FILTER] = enabled }
    }

    suspend fun toggleWhitelistedDomain(domain: String) {
        val clean = domain.trim().lowercase().removePrefix("www.")
        if (clean.isEmpty()) return
        context.dataStore.edit { prefs ->
            val current = (prefs[Keys.WHITELIST_DOMAINS] ?: emptySet()).toMutableSet()
            if (!current.add(clean)) current.remove(clean)
            prefs[Keys.WHITELIST_DOMAINS] = current
        }
    }

    suspend fun addCustomBlockedDomain(domain: String) {
        val clean = domain.trim().lowercase().removePrefix("https://").removePrefix("http://").substringBefore('/').removePrefix("www.")
        if (clean.isEmpty() || !clean.contains('.')) return
        context.dataStore.edit { prefs ->
            val current = (prefs[Keys.CUSTOM_BLOCK_DOMAINS] ?: emptySet()).toMutableSet()
            current.add(clean)
            prefs[Keys.CUSTOM_BLOCK_DOMAINS] = current
        }
    }

    suspend fun removeCustomBlockedDomain(domain: String) {
        context.dataStore.edit { prefs ->
            val current = (prefs[Keys.CUSTOM_BLOCK_DOMAINS] ?: emptySet()).toMutableSet()
            current.remove(domain)
            prefs[Keys.CUSTOM_BLOCK_DOMAINS] = current
        }
    }

    suspend fun incrementAdBlockStats(adsDelta: Long, popupsDelta: Long) {
        if (adsDelta <= 0L && popupsDelta <= 0L) return
        context.dataStore.edit { prefs ->
            if (adsDelta > 0L) {
                prefs[Keys.TOTAL_ADS_BLOCKED] = (prefs[Keys.TOTAL_ADS_BLOCKED] ?: 0L) + adsDelta
            }
            if (popupsDelta > 0L) {
                prefs[Keys.TOTAL_POPUPS_BLOCKED] = (prefs[Keys.TOTAL_POPUPS_BLOCKED] ?: 0L) + popupsDelta
            }
        }
    }

    suspend fun resetAdBlockStats() {
        context.dataStore.edit { prefs ->
            prefs[Keys.TOTAL_ADS_BLOCKED] = 0L
            prefs[Keys.TOTAL_POPUPS_BLOCKED] = 0L
        }
    }

    suspend fun updateThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }
}
