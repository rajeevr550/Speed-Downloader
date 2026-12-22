package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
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

    suspend fun updateThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }
}
