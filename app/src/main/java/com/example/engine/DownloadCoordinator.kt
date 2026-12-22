package com.example.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Environment
import com.example.data.model.DownloadItem
import com.example.data.model.DownloadStatus
import com.example.data.model.DownloadType
import com.example.data.model.FileCategory
import com.example.data.model.ProbeResult
import com.example.data.model.TorrentFileEntry
import com.example.data.prefs.AppPreferences
import com.example.data.prefs.EngineSettings
import com.example.data.repository.DownloadRepository
import com.example.service.DownloadService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Central orchestrator for HTTP multi-threaded downloads, BitTorrent sessions,
 * queue concurrency, speed limit enforcement, and live speed sparkline telemetry.
 */
class DownloadCoordinator(
    private val context: Context,
    val repository: DownloadRepository,
    val preferences: AppPreferences,
    val probeService: HttpProbeService = HttpProbeService(),
    private val speedLimiter: SpeedLimiter = SpeedLimiter(),
    val torrentEngine: TorrentEngine = TorrentEngine(context)
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueMutex = Mutex()
    private val httpEngine = SegmentedDownloadEngine(context, repository, probeService, speedLimiter)

    val settingsFlow: StateFlow<EngineSettings> = preferences.settingsFlow
        .stateIn(scope, SharingStarted.Eagerly, EngineSettings())

    private val _downSpeedHistory = MutableStateFlow(List(30) { 0L })
    val downSpeedHistory: StateFlow<List<Long>> = _downSpeedHistory.asStateFlow()

    private val _upSpeedHistory = MutableStateFlow(List(30) { 0L })
    val upSpeedHistory: StateFlow<List<Long>> = _upSpeedHistory.asStateFlow()

    private val _totalDownSpeed = MutableStateFlow(0L)
    val totalDownSpeed: StateFlow<Long> = _totalDownSpeed.asStateFlow()

    private val _totalUpSpeed = MutableStateFlow(0L)
    val totalUpSpeed: StateFlow<Long> = _totalUpSpeed.asStateFlow()

    private val _activeCount = MutableStateFlow(0)
    val activeCount: StateFlow<Int> = _activeCount.asStateFlow()

    private val _toastEvents = MutableStateFlow<String?>(null)
    val toastEvents: StateFlow<String?> = _toastEvents.asStateFlow()

    init {
        observeSettings()
        observeTorrentTelemetry()
        observeDownloadsForTelemetry()
        recoverInterruptedDownloads()
    }

    fun consumeToast() {
        _toastEvents.value = null
    }

    fun defaultDownloadDir(): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        return File(base, "BoltDM").apply { mkdirs() }
    }

    fun defaultTorrentDir(): File {
        val base = context.getExternalFilesDir("Torrents") ?: File(context.filesDir, "Torrents")
        return base.apply { mkdirs() }
    }

    suspend fun probeUrl(url: String): ProbeResult = probeService.probe(url)

    suspend fun enqueueHttpDownload(
        url: String,
        customFileName: String? = null,
        category: FileCategory? = null,
        threadCount: Int? = null,
        totalBytesHint: Long = -1L,
        mimeTypeHint: String = "",
        supportsRangesHint: Boolean = false,
        startImmediately: Boolean = true
    ): Long {
        val settings = settingsFlow.value
        val fileName = Formatters.sanitizeFileName(
            customFileName?.takeIf { it.isNotBlank() }
                ?: Formatters.extractFileNameFromUrl(url, mimeTypeHint)
        )
        val mime = mimeTypeHint.ifBlank { Formatters.guessMimeType(fileName) }
        val resolvedCategory = category ?: Formatters.detectCategory(fileName, mime)
        val saveDir = defaultDownloadDir()
        val item = DownloadItem(
            url = url.trim(),
            fileName = fileName,
            saveDir = saveDir.absolutePath,
            mimeType = mime,
            type = DownloadType.HTTP,
            category = resolvedCategory,
            status = if (startImmediately) DownloadStatus.QUEUED else DownloadStatus.PAUSED,
            totalBytes = totalBytesHint,
            supportsRanges = supportsRangesHint,
            threadCount = (threadCount ?: settings.defaultThreads).coerceIn(1, 32)
        )
        val id = repository.insert(item)
        if (startImmediately) {
            dispatchQueue()
            startForegroundServiceIfNeeded()
        }
        return id
    }

    suspend fun enqueueMagnet(
        magnetUri: String,
        customName: String? = null,
        startImmediately: Boolean = true
    ): Result<Long> {
        val trimmed = magnetUri.trim()
        val hash = Formatters.extractMagnetHash(trimmed)
        if (hash.isNotEmpty()) {
            val existing = repository.getByInfoHash(hash)
            if (existing != null) {
                return Result.success(existing.id)
            }
        }
        val settings = settingsFlow.value
        val saveDir = defaultTorrentDir()
        val name = Formatters.sanitizeFileName(
            customName?.takeIf { it.isNotBlank() } ?: Formatters.extractMagnetDisplayName(trimmed)
        )
        val item = DownloadItem(
            url = trimmed,
            fileName = name,
            saveDir = saveDir.absolutePath,
            mimeType = "application/x-bittorrent",
            type = DownloadType.MAGNET,
            category = FileCategory.TORRENT,
            status = if (startImmediately) DownloadStatus.PROBING else DownloadStatus.PAUSED,
            infoHash = hash,
            threadCount = 1
        )
        val id = repository.insert(item)

        if (startImmediately) {
            if (settings.wifiOnly && !isOnWifi()) {
                repository.updateStatus(id, DownloadStatus.PAUSED, "Waiting for Wi-Fi connection")
                return Result.success(id)
            }
            val res = torrentEngine.addMagnet(trimmed, saveDir, settings)
            if (res.isFailure) {
                val err = res.exceptionOrNull()?.message ?: "Unable to start magnet download"
                repository.updateStatus(id, DownloadStatus.ERROR, err)
                _toastEvents.value = err
                return Result.failure(res.exceptionOrNull() ?: IllegalStateException(err))
            }
            startForegroundServiceIfNeeded()
        }
        return Result.success(id)
    }

    suspend fun enqueueTorrentFile(
        torrentFile: File,
        startImmediately: Boolean = true
    ): Result<Long> {
        val settings = settingsFlow.value
        val saveDir = defaultTorrentDir()
        val parsed = torrentEngine.parseTorrentFileInfo(torrentFile)
        val torrentName = parsed.getOrNull()?.first?.takeIf { it.isNotBlank() } ?: torrentFile.nameWithoutExtension
        val totalSize = parsed.getOrNull()?.second ?: -1L

        val item = DownloadItem(
            url = torrentFile.toURI().toString(),
            fileName = Formatters.sanitizeFileName(torrentName),
            saveDir = saveDir.absolutePath,
            mimeType = "application/x-bittorrent",
            type = DownloadType.TORRENT_FILE,
            category = FileCategory.TORRENT,
            status = if (startImmediately) DownloadStatus.PROBING else DownloadStatus.PAUSED,
            totalBytes = totalSize,
            torrentFilePath = torrentFile.absolutePath,
            threadCount = 1
        )
        val id = repository.insert(item)

        if (startImmediately) {
            val res = torrentEngine.addTorrentFile(torrentFile, saveDir, settings)
            if (res.isSuccess) {
                val (hash, name) = res.getOrThrow()
                val existing = repository.getById(id)
                if (existing != null) {
                    repository.update(existing.copy(infoHash = hash, fileName = name))
                }
                startForegroundServiceIfNeeded()
            } else {
                val err = res.exceptionOrNull()?.message ?: "Failed to load .torrent file"
                repository.updateStatus(id, DownloadStatus.ERROR, err)
                _toastEvents.value = err
                return Result.failure(res.exceptionOrNull() ?: IllegalStateException(err))
            }
        }
        return Result.success(id)
    }

    fun pauseDownload(id: Long) {
        scope.launch {
            val item = repository.getById(id) ?: return@launch
            if (item.isTorrent) {
                torrentEngine.pauseTorrent(item.infoHash)
                repository.updateStatus(id, DownloadStatus.PAUSED)
            } else {
                httpEngine.cancelJob(id)
                repository.updateStatus(id, DownloadStatus.PAUSED)
            }
            dispatchQueue()
        }
    }

    fun resumeDownload(id: Long) {
        scope.launch {
            val item = repository.getById(id) ?: return@launch
            val settings = settingsFlow.value
            if (settings.wifiOnly && !isOnWifi()) {
                _toastEvents.value = "Wi-Fi Only mode is enabled"
                repository.updateStatus(id, DownloadStatus.PAUSED, "Waiting for Wi-Fi connection")
                return@launch
            }
            if (item.isTorrent) {
                val saveDir = File(item.saveDir).apply { mkdirs() }
                if (item.infoHash.isNotEmpty() && torrentEngine.isAvailable) {
                    torrentEngine.resumeTorrent(item.infoHash)
                    repository.updateStatus(id, DownloadStatus.DOWNLOADING)
                } else if (item.type == DownloadType.MAGNET) {
                    torrentEngine.addMagnet(item.url, saveDir, settings)
                        .onFailure { repository.updateStatus(id, DownloadStatus.ERROR, it.message) }
                } else if (item.torrentFilePath.isNotEmpty()) {
                    val tf = File(item.torrentFilePath)
                    if (tf.exists()) {
                        torrentEngine.addTorrentFile(tf, saveDir, settings)
                            .onFailure { repository.updateStatus(id, DownloadStatus.ERROR, it.message) }
                    } else {
                        repository.updateStatus(id, DownloadStatus.ERROR, ".torrent source file missing")
                    }
                }
                startForegroundServiceIfNeeded()
            } else {
                repository.updateStatus(id, DownloadStatus.QUEUED)
                dispatchQueue()
                startForegroundServiceIfNeeded()
            }
        }
    }

    fun pauseAll() {
        scope.launch {
            val active = repository.getByStatuses(
                listOf(
                    DownloadStatus.DOWNLOADING,
                    DownloadStatus.PROBING,
                    DownloadStatus.QUEUED,
                    DownloadStatus.SEEDING
                )
            )
            httpEngine.cancelAll()
            active.forEach { item ->
                if (item.isTorrent && item.infoHash.isNotEmpty()) {
                    torrentEngine.pauseTorrent(item.infoHash)
                }
                repository.updateStatus(item.id, DownloadStatus.PAUSED)
            }
        }
    }

    fun resumeAll() {
        scope.launch {
            val paused = repository.getByStatuses(listOf(DownloadStatus.PAUSED, DownloadStatus.ERROR))
            paused.forEach { item ->
                resumeDownload(item.id)
            }
        }
    }

    fun deleteDownload(id: Long, deleteFile: Boolean) {
        scope.launch {
            val item = repository.getById(id) ?: return@launch
            if (item.isTorrent) {
                torrentEngine.removeTorrent(item.infoHash, deleteFile)
                if (deleteFile && item.torrentFilePath.isNotEmpty()) {
                    runCatching { File(item.torrentFilePath).delete() }
                }
            } else {
                httpEngine.cancelJob(id)
                if (deleteFile && item.localPath.isNotEmpty()) {
                    runCatching { File(item.localPath).delete() }
                    runCatching { File("${item.localPath}.part").delete() }
                }
            }
            repository.deleteSegments(id)
            repository.deleteById(id)
            dispatchQueue()
        }
    }

    fun clearCompleted() {
        scope.launch { repository.deleteAllCompleted() }
    }

    fun getTorrentFiles(infoHash: String): List<TorrentFileEntry> = torrentEngine.getTorrentFiles(infoHash)

    fun setTorrentFilePriority(infoHash: String, fileIndex: Int, download: Boolean) {
        torrentEngine.setFilePriority(infoHash, fileIndex, download)
    }

    fun enableSequentialTorrent(infoHash: String) {
        torrentEngine.enableSequentialDownload(infoHash)
    }

    private fun dispatchQueue() {
        scope.launch {
            queueMutex.withLock {
                val settings = settingsFlow.value
                if (settings.wifiOnly && !isOnWifi()) return@withLock

                val activeHttp = repository.getByStatuses(
                    listOf(DownloadStatus.DOWNLOADING, DownloadStatus.PROBING)
                ).count { !it.isTorrent && httpEngine.isRunning(it.id) }

                val availableSlots = (settings.maxConcurrentDownloads - activeHttp).coerceAtLeast(0)
                if (availableSlots == 0) return@withLock

                val queued = repository.getByStatuses(listOf(DownloadStatus.QUEUED))
                    .filter { !it.isTorrent && !httpEngine.isRunning(it.id) }
                    .take(availableSlots)

                queued.forEach { item ->
                    scope.launch {
                        httpEngine.runDownload(
                            itemId = item.id,
                            autoExportToPublic = settings.autoExportToPublicDownloads,
                            enableWorkStealing = settings.turboBoost,
                            onFinished = { done ->
                                _toastEvents.value = "Completed: ${done.fileName}"
                                DownloadService.notifyCompleted(context, done.fileName)
                                dispatchQueue()
                            }
                        )
                    }
                }
                if (queued.isNotEmpty()) {
                    startForegroundServiceIfNeeded()
                }
            }
        }
    }

    private fun observeSettings() {
        scope.launch {
            preferences.settingsFlow.collectLatest { settings ->
                speedLimiter.setLimitKbps(settings.downloadSpeedLimitKbps)
                torrentEngine.applySettings(settings)
            }
        }
    }

    private fun observeTorrentTelemetry() {
        scope.launch {
            torrentEngine.telemetryFlow.collect { batch ->
                val seedAfter = settingsFlow.value.seedAfterComplete
                batch.forEach { tel ->
                    val existing = repository.getByInfoHash(tel.infoHash) ?: return@forEach
                    val newStatus = when {
                        tel.status == DownloadStatus.SEEDING && !seedAfter -> {
                            torrentEngine.pauseTorrent(tel.infoHash)
                            DownloadStatus.COMPLETED
                        }
                        else -> tel.status
                    }
                    val newlyCompleted = existing.status != DownloadStatus.COMPLETED &&
                        existing.status != DownloadStatus.SEEDING &&
                        (newStatus == DownloadStatus.COMPLETED || newStatus == DownloadStatus.SEEDING)

                    val now = System.currentTimeMillis()
                    val peak = maxOf(existing.peakSpeed, tel.downloadRate)
                    val resolvedName = tel.name.ifBlank { existing.fileName }
                    val localPath = if (tel.savePath.isNotBlank() && resolvedName.isNotBlank()) {
                        File(tel.savePath, resolvedName).absolutePath
                    } else existing.localPath

                    repository.update(
                        existing.copy(
                            fileName = resolvedName,
                            localPath = localPath,
                            status = newStatus,
                            totalBytes = if (tel.totalWanted > 0L) tel.totalWanted else existing.totalBytes,
                            downloadedBytes = tel.totalWantedDone,
                            uploadedBytes = tel.allTimeUpload,
                            downloadSpeed = tel.downloadRate,
                            uploadSpeed = tel.uploadRate,
                            peakSpeed = peak,
                            seeds = tel.numSeeds,
                            totalSeeds = tel.listSeeds,
                            peers = tel.numPeers,
                            totalPeers = tel.listPeers,
                            shareRatio = tel.shareRatio,
                            piecesTotal = tel.piecesTotal,
                            piecesDone = tel.piecesDone,
                            pieceBitmaskHex = tel.pieceBitmaskHex,
                            errorMessage = tel.errorMessage,
                            completedAt = if (newlyCompleted) now else existing.completedAt,
                            updatedAt = now
                        )
                    )
                    if (newlyCompleted) {
                        _toastEvents.value = "Torrent finished: $resolvedName"
                        DownloadService.notifyCompleted(context, resolvedName)
                    }
                }
            }
        }

        scope.launch {
            torrentEngine.errorsFlow.collect { (hash, msg) ->
                val existing = repository.getByInfoHash(hash) ?: return@collect
                repository.updateStatus(existing.id, DownloadStatus.ERROR, msg)
            }
        }
    }

    private fun observeDownloadsForTelemetry() {
        scope.launch {
            repository.allDownloads.collectLatest { items ->
                val active = items.filter { it.isActive }
                val downSum = active.sumOf { it.downloadSpeed }
                val upSum = active.sumOf { it.uploadSpeed }
                _totalDownSpeed.value = downSum
                _totalUpSpeed.value = upSum
                _activeCount.value = active.size
            }
        }

        scope.launch {
            while (isActive) {
                delay(1000L)
                val down = _totalDownSpeed.value
                val up = _totalUpSpeed.value
                _downSpeedHistory.value = (_downSpeedHistory.value.drop(1) + down)
                _upSpeedHistory.value = (_upSpeedHistory.value.drop(1) + up)
            }
        }
    }

    private fun recoverInterruptedDownloads() {
        scope.launch {
            // Mark previously mid-flight HTTP downloads as PAUSED so user can resume cleanly
            val stale = repository.getByStatuses(
                listOf(DownloadStatus.DOWNLOADING, DownloadStatus.PROBING, DownloadStatus.MERGING)
            )
            stale.forEach { item ->
                if (!item.isTorrent && !httpEngine.isRunning(item.id)) {
                    repository.updateStatus(item.id, DownloadStatus.PAUSED)
                }
            }
        }
    }

    private fun startForegroundServiceIfNeeded() {
        runCatching { DownloadService.start(context) }
    }

    private fun isOnWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun shutdown() {
        httpEngine.cancelAll()
        torrentEngine.stop()
    }
}
