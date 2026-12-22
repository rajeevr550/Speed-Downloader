package com.example.engine

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.FileReader
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

data class FilterListItem(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean,
    val filterCount: Int = 0,
    val sizeBytes: Long = 0L,
    val lastUpdatedMillis: Long = 0L,
    val isBuiltIn: Boolean = false,
    val isManual: Boolean = false,
    val isCustom: Boolean = false,
    val isUpdating: Boolean = false,
    val errorMessage: String? = null
)

private data class ParsedListStats(
    val count: Int,
    val sizeBytes: Long
)

/**
 * Manages built-in, subscription (EasyList, uBlock, AdGuard, OISD, Fanboy, Peter Lowe,
 * Anti-Adblock, regional lists), and user-added Hosts & AdBlock filter lists.
 *
 * All downloads and parsing run on Dispatchers.IO; compiled domain sets are pushed
 * as immutable @Volatile snapshots to [AdBlocker] for zero-lock O(1) request filtering.
 */
class FilterListManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val storageDir: File = File(context.filesDir, "filter_lists").apply { mkdirs() }
    private val metadataFile: File = File(storageDir, "metadata.json")
    private val rebuildMutex = Mutex()
    private val downloadSemaphore = Semaphore(4)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val _filterLists = MutableStateFlow<List<FilterListItem>>(defaultFilterLists())
    val filterLists: StateFlow<List<FilterListItem>> = _filterLists.asStateFlow()

    private val _totalActiveFilters = MutableStateFlow(AdBlocker.builtInRuleCount)
    val totalActiveFilters: StateFlow<Int> = _totalActiveFilters.asStateFlow()

    private val _isUpdatingAny = MutableStateFlow(false)
    val isUpdatingAny: StateFlow<Boolean> = _isUpdatingAny.asStateFlow()

    @Volatile
    private var lastManualRules: Set<String> = emptySet()

    fun initialize() {
        scope.launch {
            val loaded = loadMetadata()
            _filterLists.value = loaded
            rebuildActiveFiltersInternal(lastManualRules)
        }
    }

    fun syncManualRules(rules: Set<String>) {
        lastManualRules = rules
        _filterLists.update { list ->
            list.map { item ->
                if (item.isManual) item.copy(filterCount = rules.size) else item
            }
        }
        recalculateTotalCount()
    }

    fun toggleList(id: String, enabled: Boolean) {
        _filterLists.update { list ->
            list.map { if (it.id == id) it.copy(enabled = enabled, errorMessage = null) else it }
        }
        recalculateTotalCount()
    }

    fun setAllEnabled(enabled: Boolean) {
        _filterLists.update { list ->
            list.map { it.copy(enabled = enabled, errorMessage = null) }
        }
        recalculateTotalCount()
    }

    suspend fun saveAndApply(manualRules: Set<String> = lastManualRules) {
        lastManualRules = manualRules
        withContext(Dispatchers.IO) {
            saveMetadata(_filterLists.value)
            rebuildActiveFiltersInternal(manualRules)
        }
    }

    suspend fun addCustomList(name: String, url: String): Result<FilterListItem> =
        withContext(Dispatchers.IO) {
            val cleanName = name.trim()
            val cleanUrl = url.trim()
            if (cleanName.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Enter a list name"))
            }
            if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) {
                return@withContext Result.failure(IllegalArgumentException("URL must start with https:// or http://"))
            }
            val item = FilterListItem(
                id = "custom_${UUID.randomUUID().toString().take(8)}",
                name = cleanName,
                url = cleanUrl,
                enabled = true,
                isCustom = true
            )
            _filterLists.update { it + item }
            saveMetadata(_filterLists.value)
            updateSingleList(item.id)
            Result.success(item)
        }

    suspend fun removeCustomList(id: String) = withContext(Dispatchers.IO) {
        val target = _filterLists.value.firstOrNull { it.id == id && it.isCustom } ?: return@withContext
        listFile(target.id).delete()
        _filterLists.update { list -> list.filterNot { it.id == id } }
        saveMetadata(_filterLists.value)
        rebuildActiveFiltersInternal(lastManualRules)
    }

    suspend fun clearListCache(id: String) = withContext(Dispatchers.IO) {
        val target = _filterLists.value.firstOrNull { it.id == id } ?: return@withContext
        if (target.isBuiltIn || target.isManual) return@withContext
        listFile(target.id).delete()
        _filterLists.update { list ->
            list.map {
                if (it.id == id) it.copy(filterCount = 0, sizeBytes = 0L, lastUpdatedMillis = 0L, errorMessage = null)
                else it
            }
        }
        saveMetadata(_filterLists.value)
        rebuildActiveFiltersInternal(lastManualRules)
    }

    suspend fun resetToDefaults() = withContext(Dispatchers.IO) {
        val current = _filterLists.value
        current.filter { it.isCustom }.forEach { listFile(it.id).delete() }
        val defaults = defaultFilterLists().map { def ->
            when {
                def.isManual -> def.copy(filterCount = lastManualRules.size)
                def.isBuiltIn -> def.copy(filterCount = AdBlocker.builtInRuleCount)
                else -> {
                    val f = listFile(def.id)
                    if (f.exists() && f.length() > 0L) {
                        val stats = countRulesInFile(f)
                        def.copy(
                            filterCount = stats.count,
                            sizeBytes = stats.sizeBytes,
                            lastUpdatedMillis = f.lastModified()
                        )
                    } else def
                }
            }
        }
        _filterLists.value = defaults
        saveMetadata(defaults)
        rebuildActiveFiltersInternal(lastManualRules)
    }

    suspend fun updateSingleList(id: String): Result<Int> = withContext(Dispatchers.IO) {
        val item = _filterLists.value.firstOrNull { it.id == id }
            ?: return@withContext Result.failure(IllegalArgumentException("Filter list not found"))
        if (item.isBuiltIn || item.isManual || item.url.isBlank()) {
            rebuildActiveFiltersInternal(lastManualRules)
            return@withContext Result.success(item.filterCount)
        }

        setItemUpdating(id, true, null)
        val result = downloadSemaphore.withPermit { downloadAndParseList(item) }
        result.fold(
            onSuccess = { stats ->
                _filterLists.update { list ->
                    list.map {
                        if (it.id == id) it.copy(
                            filterCount = stats.count,
                            sizeBytes = stats.sizeBytes,
                            lastUpdatedMillis = System.currentTimeMillis(),
                            isUpdating = false,
                            errorMessage = null
                        ) else it
                    }
                }
                saveMetadata(_filterLists.value)
                rebuildActiveFiltersInternal(lastManualRules)
                Result.success(stats.count)
            },
            onFailure = { err ->
                setItemUpdating(id, false, err.message ?: "Download failed")
                Result.failure(err)
            }
        )
    }

    suspend fun updateAllEnabled(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val targets = _filterLists.value.filter { it.enabled && !it.isBuiltIn && !it.isManual && it.url.isNotBlank() }
        if (targets.isEmpty()) {
            rebuildActiveFiltersInternal(lastManualRules)
            return@withContext 0 to 0
        }

        _isUpdatingAny.value = true
        var succeeded = 0
        var failed = 0
        try {
            coroutineScope {
                val results = targets.map { item ->
                    async {
                        setItemUpdating(item.id, true, null)
                        val r = downloadSemaphore.withPermit { downloadAndParseList(item) }
                        r.fold(
                            onSuccess = { stats ->
                                _filterLists.update { list ->
                                    list.map {
                                        if (it.id == item.id) it.copy(
                                            filterCount = stats.count,
                                            sizeBytes = stats.sizeBytes,
                                            lastUpdatedMillis = System.currentTimeMillis(),
                                            isUpdating = false,
                                            errorMessage = null
                                        ) else it
                                    }
                                }
                                true
                            },
                            onFailure = { err ->
                                setItemUpdating(item.id, false, err.message ?: "Failed")
                                false
                            }
                        )
                    }
                }.awaitAll()
                succeeded = results.count { it }
                failed = results.count { !it }
            }
            saveMetadata(_filterLists.value)
            rebuildActiveFiltersInternal(lastManualRules)
        } finally {
            _isUpdatingAny.value = false
        }
        succeeded to failed
    }

    private fun downloadAndParseList(item: FilterListItem): Result<ParsedListStats> = runCatching {
        val req = Request.Builder()
            .url(item.url)
            .header("User-Agent", "BoltDM/1.4 Android FilterUpdater")
            .header("Accept", "text/plain,*/*")
            .build()

        val targetFile = listFile(item.id)
        val tmpFile = File(storageDir, "${item.id}.tmp")

        httpClient.newCall(req).execute().use { response ->
            if (!response.isSuccessful) {
                error("HTTP ${response.code}")
            }
            val body = response.body ?: error("Empty response")
            FileOutputStream(tmpFile).use { out ->
                body.byteStream().copyTo(out, bufferSize = 32 * 1024)
            }
        }

        if (tmpFile.length() == 0L) {
            tmpFile.delete()
            error("Empty filter file")
        }

        if (targetFile.exists()) targetFile.delete()
        if (!tmpFile.renameTo(targetFile)) {
            tmpFile.copyTo(targetFile, overwrite = true)
            tmpFile.delete()
        }

        countRulesInFile(targetFile)
    }

    private fun countRulesInFile(file: File): ParsedListStats {
        var count = 0
        runCatching {
            BufferedReader(FileReader(file), 32 * 1024).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val parsed = parseRuleLine(line)
                    if (parsed != null) count++
                }
            }
        }
        return ParsedListStats(count = count, sizeBytes = file.length())
    }

    private suspend fun rebuildActiveFiltersInternal(manualRules: Set<String>) {
        rebuildMutex.withLock {
            val blockedDomains = HashSet<String>(4096)
            val exceptionDomains = HashSet<String>(256)
            val urlPatterns = HashSet<String>(512)
            var totalCount = 0

            val snapshot = _filterLists.value
            for (item in snapshot) {
                if (!item.enabled) continue
                when {
                    item.isManual -> {
                        totalCount += manualRules.size
                    }
                    item.isBuiltIn -> {
                        totalCount += AdBlocker.builtInRuleCount
                    }
                    else -> {
                        val file = listFile(item.id)
                        if (!file.exists() || file.length() == 0L) continue
                        var fileRules = 0
                        runCatching {
                            BufferedReader(FileReader(file), 32 * 1024).use { reader ->
                                while (true) {
                                    val line = reader.readLine() ?: break
                                    val rule = parseRuleLine(line) ?: continue
                                    fileRules++
                                    when (rule.kind) {
                                        RuleKind.BLOCK_DOMAIN -> blockedDomains.add(rule.value)
                                        RuleKind.ALLOW_DOMAIN -> exceptionDomains.add(rule.value)
                                        RuleKind.URL_PATTERN -> {
                                            if (urlPatterns.size < MAX_COMPILED_URL_PATTERNS) {
                                                urlPatterns.add(rule.value)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        totalCount += fileRules
                    }
                }
            }

            AdBlocker.updateCompiledFilters(
                blockedDomains = blockedDomains,
                exceptionDomains = exceptionDomains,
                urlPatterns = urlPatterns.toList(),
                totalCount = totalCount
            )
            _totalActiveFilters.value = totalCount
        }
    }

    private fun recalculateTotalCount() {
        val total = _filterLists.value.filter { it.enabled }.sumOf { it.filterCount }
        _totalActiveFilters.value = total
    }

    private fun setItemUpdating(id: String, updating: Boolean, error: String?) {
        _filterLists.update { list ->
            list.map {
                if (it.id == id) it.copy(isUpdating = updating, errorMessage = error) else it
            }
        }
    }

    private fun listFile(id: String): File {
        val safe = id.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(storageDir, "$safe.txt")
    }

    private fun loadMetadata(): List<FilterListItem> {
        val defaults = defaultFilterLists()
        if (!metadataFile.exists()) return defaults

        return runCatching {
            val arr = JSONArray(metadataFile.readText())
            val savedMap = mutableMapOf<String, JSONObject>()
            val customItems = mutableListOf<FilterListItem>()

            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.optString("id")
                if (id.isEmpty()) continue
                if (obj.optBoolean("isCustom", false)) {
                    customItems.add(
                        FilterListItem(
                            id = id,
                            name = obj.optString("name", "Custom list"),
                            url = obj.optString("url"),
                            enabled = obj.optBoolean("enabled", true),
                            filterCount = obj.optInt("filterCount", 0),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            lastUpdatedMillis = obj.optLong("lastUpdatedMillis", 0L),
                            isCustom = true
                        )
                    )
                } else {
                    savedMap[id] = obj
                }
            }

            val mergedDefaults = defaults.map { def ->
                val saved = savedMap[def.id]
                val file = listFile(def.id)
                when {
                    def.isManual -> def.copy(
                        enabled = saved?.optBoolean("enabled", def.enabled) ?: def.enabled,
                        filterCount = lastManualRules.size
                    )
                    def.isBuiltIn -> def.copy(
                        enabled = saved?.optBoolean("enabled", def.enabled) ?: def.enabled,
                        filterCount = AdBlocker.builtInRuleCount
                    )
                    saved != null -> def.copy(
                        enabled = saved.optBoolean("enabled", def.enabled),
                        filterCount = if (file.exists()) saved.optInt("filterCount", 0) else 0,
                        sizeBytes = if (file.exists()) file.length() else 0L,
                        lastUpdatedMillis = if (file.exists()) saved.optLong("lastUpdatedMillis", 0L) else 0L
                    )
                    else -> def
                }
            }

            mergedDefaults + customItems
        }.getOrDefault(defaults)
    }

    private fun saveMetadata(items: List<FilterListItem>) {
        runCatching {
            val arr = JSONArray()
            for (item in items) {
                arr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("name", item.name)
                        put("url", item.url)
                        put("enabled", item.enabled)
                        put("filterCount", item.filterCount)
                        put("sizeBytes", item.sizeBytes)
                        put("lastUpdatedMillis", item.lastUpdatedMillis)
                        put("isCustom", item.isCustom)
                    }
                )
            }
            val tmp = File(storageDir, "metadata.tmp")
            tmp.writeText(arr.toString())
            if (metadataFile.exists()) metadataFile.delete()
            if (!tmp.renameTo(metadataFile)) {
                tmp.copyTo(metadataFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    private enum class RuleKind { BLOCK_DOMAIN, ALLOW_DOMAIN, URL_PATTERN }
    private data class ParsedRule(val kind: RuleKind, val value: String)

    /**
     * Parses Hosts files, plain domain lists, and AdBlock Plus / uBlock filter rules.
     * Cosmetic lines (##, #@#, #$#) and comments (!, #, [Adblock) are skipped safely.
     */
    private fun parseRuleLine(rawLine: String): ParsedRule? {
        val line = rawLine.trim()
        if (line.isEmpty() || line.length < 4) return null
        val first = line[0]
        if (first == '!' || first == '#' || first == '[' || first == ';') return null
        if (line.contains("##") || line.contains("#@#") || line.contains("#?#") || line.contains("#$#")) {
            return null
        }

        // Hosts format: 0.0.0.0 domain.com or 127.0.0.1 domain.com
        if (line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ") ||
            line.startsWith("0.0.0.0\t") || line.startsWith("127.0.0.1\t")
        ) {
            val domain = line.substringAfter(' ').substringAfter('\t')
                .substringBefore('#').trim().lowercase(Locale.US).removePrefix("www.")
            if (isValidDomain(domain)) {
                return ParsedRule(RuleKind.BLOCK_DOMAIN, domain)
            }
            return null
        }

        // Exception / allowlist rule: @@||domain.com^
        if (line.startsWith("@@||")) {
            val body = line.removePrefix("@@||").substringBefore('$').substringBefore('^')
            val domain = body.substringBefore('/').lowercase(Locale.US).removePrefix("www.")
            if (isValidDomain(domain) && !body.contains('/')) {
                return ParsedRule(RuleKind.ALLOW_DOMAIN, domain)
            }
            return null
        }

        // ABP domain anchor rule: ||domain.com^ or ||domain.com/ads^
        if (line.startsWith("||")) {
            val body = line.removePrefix("||").substringBefore('$').substringBefore('^')
            val lower = body.lowercase(Locale.US)
            if (!lower.contains('/') && !lower.contains('*')) {
                val domain = lower.removePrefix("www.")
                if (isValidDomain(domain)) {
                    return ParsedRule(RuleKind.BLOCK_DOMAIN, domain)
                }
            } else if (lower.length in 8..80 && !lower.contains('*')) {
                return ParsedRule(RuleKind.URL_PATTERN, lower)
            }
            return null
        }

        // Skip complex regex or option-only rules
        if (first == '/' || first == '$' || first == '|' || first == '@' || line.contains('*')) {
            return null
        }

        // Plain domain line (e.g. OISD / Peter Lowe plain domain lists)
        val clean = line.substringBefore('$').substringBefore('^').lowercase(Locale.US).removePrefix("www.")
        if (isValidDomain(clean)) {
            return ParsedRule(RuleKind.BLOCK_DOMAIN, clean)
        }
        return null
    }

    private fun isValidDomain(domain: String): Boolean {
        if (domain.length < 4 || domain.length > 253) return false
        if (domain == "localhost" || domain == "local" || !domain.contains('.')) return false
        if (domain.contains(' ') || domain.contains('/') || domain.contains(':')) return false
        for (ch in domain) {
            val ok = (ch in 'a'..'z') || (ch in '0'..'9') || ch == '.' || ch == '-'
            if (!ok) return false
        }
        return !domain.startsWith('.') && !domain.endsWith('.')
    }

    companion object {
        private const val MAX_COMPILED_URL_PATTERNS = 4000

        /**
         * Complete catalog of 28 built-in + popular community filter lists matching 1DM+-style Hosts & filters.
         */
        fun defaultFilterLists(): List<FilterListItem> = listOf(
            FilterListItem(
                id = "manual",
                name = "Manual filters",
                url = "",
                enabled = true,
                isManual = true
            ),
            FilterListItem(
                id = "boltdm_core",
                name = "BoltDM filters",
                url = "",
                enabled = true,
                filterCount = AdBlocker.builtInRuleCount,
                isBuiltIn = true
            ),
            FilterListItem(
                id = "easylist",
                name = "EasyList",
                url = "https://easylist.to/easylist/easylist.txt",
                enabled = true
            ),
            FilterListItem(
                id = "ublock_filters",
                name = "uBlock filters",
                url = "https://ublockorigin.github.io/uAssets/filters/filters.txt",
                enabled = true
            ),
            FilterListItem(
                id = "adguard_base",
                name = "AdGuard Base filter",
                url = "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
                enabled = true
            ),
            FilterListItem(
                id = "easyprivacy",
                name = "EasyPrivacy",
                url = "https://easylist.to/easylist/easyprivacy.txt",
                enabled = true
            ),
            FilterListItem(
                id = "peter_lowe",
                name = "Peter Lowe's Ad and tracking server list",
                url = "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
                enabled = true
            ),
            FilterListItem(
                id = "aaklist",
                name = "AakList (Anti-Adblock Killer)",
                url = "https://raw.githubusercontent.com/reek/anti-adblock-killer/master/anti-adblock-killer-filters.txt",
                enabled = true
            ),
            FilterListItem(
                id = "adblock_warning",
                name = "Adblock Warning Removal List",
                url = "https://easylist-downloads.adblockplus.org/antiadblockfilters.txt",
                enabled = true
            ),
            FilterListItem(
                id = "ublock_unbreak",
                name = "uBlock filters – Unbreak",
                url = "https://ublockorigin.github.io/uAssets/filters/unbreak.txt",
                enabled = true
            ),
            FilterListItem(
                id = "adguard_mobile",
                name = "AdGuard Mobile Ads filter",
                url = "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_11_Mobile/filter.txt",
                enabled = true
            ),
            FilterListItem(
                id = "ublock_badware",
                name = "uBlock filters – Badware risks",
                url = "https://ublockorigin.github.io/uAssets/filters/badware.txt",
                enabled = false
            ),
            FilterListItem(
                id = "ublock_privacy",
                name = "uBlock filters – Privacy",
                url = "https://ublockorigin.github.io/uAssets/filters/privacy.txt",
                enabled = false
            ),
            FilterListItem(
                id = "ublock_resource_abuse",
                name = "uBlock filters – Resource abuse",
                url = "https://ublockorigin.github.io/uAssets/filters/resource-abuse.txt",
                enabled = true
            ),
            FilterListItem(
                id = "malicious_url",
                name = "Online Malicious URL Blocklist",
                url = "https://malware-filter.gitlab.io/malware-filter/urlhaus-filter-online.txt",
                enabled = false
            ),
            FilterListItem(
                id = "adguard_annoyances",
                name = "AdGuard Annoyances",
                url = "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_14_Annoyances/filter.txt",
                enabled = true
            ),
            FilterListItem(
                id = "fanboy_annoyances",
                name = "Fanboy's Annoyance List",
                url = "https://secure.fanboy.co.nz/fanboy-annoyance.txt",
                enabled = true
            ),
            FilterListItem(
                id = "ublock_annoyances",
                name = "uBlock filters – Annoyances",
                url = "https://ublockorigin.github.io/uAssets/filters/annoyances.txt",
                enabled = true
            ),
            FilterListItem(
                id = "easylist_cookie",
                name = "Easylist Cookie List",
                url = "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt",
                enabled = false
            ),
            FilterListItem(
                id = "one_hosts_lite",
                name = "1Hosts (Lite)",
                url = "https://raw.githubusercontent.com/badmojr/1Hosts/master/Lite/adblock.txt",
                enabled = false
            ),
            FilterListItem(
                id = "fanboy_indian",
                name = "Fanboy's Indian filter",
                url = "https://easylist-downloads.adblockplus.org/indianlist.txt",
                enabled = true
            ),
            FilterListItem(
                id = "adguard_turkish",
                name = "AdGuard Turkish filter",
                url = "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_13_Turkish/filter.txt",
                enabled = true
            ),
            FilterListItem(
                id = "abpindo",
                name = "ABPindo Indonesian filter",
                url = "https://raw.githubusercontent.com/ABPindo/indonesianadblockrules/master/subscriptions/abpindo.txt",
                enabled = true
            ),
            FilterListItem(
                id = "adguard_russian",
                name = "AdGuard Russian filter",
                url = "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_1_Russian/filter.txt",
                enabled = true
            ),
            FilterListItem(
                id = "adguard_spanish",
                name = "AdGuard Spanish/Portuguese filter",
                url = "https://raw.githubusercontent.com/AdguardTeam/FiltersRegistry/master/filters/filter_9_Spanish/filter.txt",
                enabled = true
            ),
            FilterListItem(
                id = "easylist_german",
                name = "EasyList German filter",
                url = "https://easylist.to/easylistgermany/easylistgermany.txt",
                enabled = true
            ),
            FilterListItem(
                id = "oisd_abp_full",
                name = "OISD Abp Full",
                url = "https://big.oisd.nl/",
                enabled = true
            ),
            FilterListItem(
                id = "ffadblock",
                name = "FFAdblock (Anti-Adblock Killer)",
                url = "https://raw.githubusercontent.com/bogachenko/fuckfuckadblock/master/fuckfuckadblock.txt",
                enabled = true
            )
        )
    }
}
