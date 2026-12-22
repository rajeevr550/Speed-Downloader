package com.example.engine

import android.content.Context
import android.util.Log
import com.example.data.model.DownloadStatus
import com.example.data.model.TorrentFileEntry
import com.example.data.prefs.EngineSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.StateUpdateAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.alerts.TorrentFinishedAlert
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class TorrentTelemetry(
    val infoHash: String,
    val name: String,
    val savePath: String,
    val status: DownloadStatus,
    val totalWanted: Long,
    val totalWantedDone: Long,
    val allTimeUpload: Long,
    val downloadRate: Long,
    val uploadRate: Long,
    val numSeeds: Int,
    val listSeeds: Int,
    val numPeers: Int,
    val listPeers: Int,
    val shareRatio: Float,
    val piecesTotal: Int,
    val piecesDone: Int,
    val pieceBitmaskHex: String,
    val errorMessage: String? = null
)

/**
 * Real BitTorrent/Magnet engine powered by org.libtorrent4j.
 * Supports DHT, PeX, LSD, magnet links, .torrent files, live piece bitfields,
 * and selective per-file download priorities.
 */
class TorrentEngine(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var sessionManager: SessionManager? = null
    private var pollingJob: Job? = null
    private val finishedNotified = ConcurrentHashMap.newKeySet<String>()

    private val _telemetryFlow = MutableSharedFlow<List<TorrentTelemetry>>(extraBufferCapacity = 32)
    val telemetryFlow: SharedFlow<List<TorrentTelemetry>> = _telemetryFlow.asSharedFlow()

    private val _errorsFlow = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 16)
    val errorsFlow: SharedFlow<Pair<String, String>> = _errorsFlow.asSharedFlow()

    @Volatile
    var isAvailable: Boolean = false
        private set

    @Volatile
    var unavailableReason: String? = null
        private set

    private val alertListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.STATE_UPDATE.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.TORRENT_FINISHED.swig(),
            AlertType.TORRENT_ERROR.swig()
        )

        override fun alert(alert: Alert<*>) {
            when (alert) {
                is StateUpdateAlert -> {
                    val snapshots = alert.status().mapNotNull { st -> mapStatus(st) }
                    if (snapshots.isNotEmpty()) {
                        _telemetryFlow.tryEmit(snapshots)
                    }
                }
                is MetadataReceivedAlert -> {
                    val handle = alert.handle()
                    if (handle.isValid) {
                        handle.resume()
                    }
                }
                is TorrentFinishedAlert -> {
                    val handle = alert.handle()
                    if (handle.isValid) {
                        val st = handle.status()
                        val hash = extractHash(st)
                        if (hash.isNotEmpty() && finishedNotified.add(hash)) {
                            mapStatus(st, handle.savePath().orEmpty())?.let { _telemetryFlow.tryEmit(listOf(it)) }
                        }
                    }
                }
                is TorrentErrorAlert -> {
                    val handle = alert.handle()
                    val hash = if (handle.isValid) extractHash(handle.status()) else ""
                    val msg = alert.error().getMessage().ifBlank { "Torrent error" }
                    if (hash.isNotEmpty()) {
                        _errorsFlow.tryEmit(hash to msg)
                    }
                }
            }
        }
    }

    @Synchronized
    fun ensureStarted(settings: EngineSettings): Boolean {
        sessionManager?.let {
            if (it.isRunning) {
                applySettings(settings)
                return true
            }
        }

        return try {
            val sm = SessionManager()
            val pack = buildSettingsPack(settings)
            sm.addListener(alertListener)
            sm.start(SessionParams(pack))
            sessionManager = sm
            isAvailable = true
            unavailableReason = null
            startPolling()
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize libtorrent4j session", t)
            isAvailable = false
            unavailableReason = t.message ?: "BitTorrent native engine unavailable on this device"
            false
        }
    }

    fun applySettings(settings: EngineSettings) {
        val sm = sessionManager ?: return
        if (!sm.isRunning) return
        runCatching {
            val pack = buildSettingsPack(settings)
            sm.applySettings(pack)
        }
    }

    private fun buildSettingsPack(settings: EngineSettings): SettingsPack {
        return SettingsPack().apply {
            setBoolean(settings_pack.bool_types.enable_dht.swigValue(), settings.enableDht)
            setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), settings.enableLsd)
            setInteger(
                settings_pack.int_types.download_rate_limit.swigValue(),
                if (settings.downloadSpeedLimitKbps <= 0) 0 else settings.downloadSpeedLimitKbps * 1024
            )
            setInteger(
                settings_pack.int_types.upload_rate_limit.swigValue(),
                if (settings.uploadSpeedLimitKbps <= 0) 0 else settings.uploadSpeedLimitKbps * 1024
            )
            setInteger(settings_pack.int_types.connections_limit.swigValue(), 250)
            setInteger(settings_pack.int_types.active_downloads.swigValue(), settings.maxConcurrentDownloads.coerceAtLeast(3))
            setString(
                settings_pack.string_types.dht_bootstrap_nodes.swigValue(),
                "router.bittorrent.com:6881,dht.transmissionbt.com:6881,router.utorrent.com:6881,dht.aelitis.com:6881"
            )
        }
    }

    private fun startPolling() {
        pollingJob?.cancel()
        pollingJob = scope.launch {
            while (isActive) {
                runCatching { sessionManager?.postTorrentUpdates() }
                delay(1000L)
            }
        }
    }

    fun addMagnet(magnetUri: String, saveDir: File, settings: EngineSettings): Result<String> {
        if (!ensureStarted(settings)) {
            return Result.failure(IllegalStateException(unavailableReason ?: "Torrent engine unavailable"))
        }
        return runCatching {
            saveDir.mkdirs()
            val sm = sessionManager ?: throw IllegalStateException("Session not initialized")
            val hash = Formatters.extractMagnetHash(magnetUri)
            sm.download(magnetUri, saveDir, TorrentFlags.AUTO_MANAGED)
            hash
        }
    }

    fun addTorrentFile(torrentFile: File, saveDir: File, settings: EngineSettings): Result<Pair<String, String>> {
        if (!ensureStarted(settings)) {
            return Result.failure(IllegalStateException(unavailableReason ?: "Torrent engine unavailable"))
        }
        return runCatching {
            saveDir.mkdirs()
            val sm = sessionManager ?: throw IllegalStateException("Session not initialized")
            val info = TorrentInfo(torrentFile)
            val hash = info.infoHash().toHex().lowercase(Locale.US)
            val name = info.name().ifBlank { torrentFile.nameWithoutExtension }
            sm.download(info, saveDir)
            hash to name
        }
    }

    fun pauseTorrent(infoHash: String) {
        val handle = findHandle(infoHash) ?: return
        runCatching {
            handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
            handle.pause()
        }
    }

    fun resumeTorrent(infoHash: String) {
        val handle = findHandle(infoHash) ?: return
        runCatching {
            handle.setFlags(TorrentFlags.AUTO_MANAGED)
            handle.resume()
        }
    }

    fun removeTorrent(infoHash: String, deleteFiles: Boolean) {
        val sm = sessionManager ?: return
        val handle = findHandle(infoHash) ?: return
        finishedNotified.remove(infoHash.lowercase(Locale.US))
        runCatching {
            if (deleteFiles) {
                sm.remove(handle, SessionHandle.DELETE_FILES)
            } else {
                sm.remove(handle)
            }
        }
    }

    fun getTorrentFiles(infoHash: String): List<TorrentFileEntry> {
        val handle = findHandle(infoHash) ?: return emptyList()
        return runCatching {
            val info = handle.torrentFile() ?: return emptyList()
            val storage = info.files()
            val numFiles = storage.numFiles()
            val priorities = handle.filePriorities()
            val progress = handle.fileProgress()
            val entries = ArrayList<TorrentFileEntry>(numFiles)
            for (i in 0 until numFiles) {
                val prio = priorities.getOrNull(i)?.swig()?.toInt() ?: Priority.DEFAULT.swig().toInt()
                val done = progress.getOrNull(i) ?: 0L
                entries.add(
                    TorrentFileEntry(
                        index = i,
                        path = storage.filePath(i),
                        name = storage.fileName(i),
                        sizeBytes = storage.fileSize(i),
                        downloadedBytes = done,
                        priority = prio
                    )
                )
            }
            entries
        }.getOrDefault(emptyList())
    }

    fun setFilePriority(infoHash: String, fileIndex: Int, download: Boolean) {
        val handle = findHandle(infoHash) ?: return
        runCatching {
            val priority = if (download) Priority.DEFAULT else Priority.IGNORE
            handle.filePriority(fileIndex, priority)
        }
    }

    fun parseTorrentFileInfo(torrentFile: File): Result<Pair<String, Long>> {
        return runCatching {
            val info = TorrentInfo(torrentFile)
            info.name() to info.totalSize()
        }
    }

    fun stop() {
        pollingJob?.cancel()
        pollingJob = null
        runCatching {
            sessionManager?.stop()
        }
        sessionManager = null
    }

    private fun findHandle(infoHash: String): TorrentHandle? {
        val sm = sessionManager ?: return null
        if (infoHash.isBlank()) return null
        return runCatching {
            val sha1 = Sha1Hash.parseHex(infoHash.lowercase(Locale.US))
            val handle = sm.find(sha1)
            if (handle != null && handle.isValid) handle else null
        }.getOrNull()
    }

    private fun extractHash(st: TorrentStatus): String {
        val ih = st.getInfoHashes() ?: return ""
        return runCatching {
            ih.getBest()?.toHex()?.lowercase(Locale.US).orEmpty()
        }.getOrDefault("")
    }

    private fun mapStatus(st: TorrentStatus, savePathOverride: String = ""): TorrentTelemetry? {
        val hash = extractHash(st)
        if (hash.isEmpty()) return null

        val isPaused = st.flags().and_(TorrentFlags.PAUSED).non_zero()
        val errCode = st.errorCode()
        val hasError = errCode != null && errCode.getValue() != 0

        val mappedStatus = when {
            isPaused -> DownloadStatus.PAUSED
            hasError -> DownloadStatus.ERROR
            st.isFinished || st.isSeeding -> DownloadStatus.SEEDING
            st.state() == TorrentStatus.State.CHECKING_FILES ||
                st.state() == TorrentStatus.State.DOWNLOADING_METADATA -> DownloadStatus.PROBING
            st.state() == TorrentStatus.State.DOWNLOADING -> DownloadStatus.DOWNLOADING
            else -> DownloadStatus.QUEUED
        }

        val allTimeUp = st.allTimeUpload()
        val totalDone = st.totalWantedDone()
        val ratio = if (totalDone > 0L) allTimeUp.toFloat() / totalDone.toFloat() else 0f

        val pieces = st.pieces()
        val totalPieces = pieces.size()
        val bitmaskHex = compactBitmaskHex(totalPieces) { idx -> pieces.getBit(idx) }
        val resolvedSavePath = savePathOverride.ifBlank { findHandle(hash)?.savePath().orEmpty() }

        return TorrentTelemetry(
            infoHash = hash,
            name = st.name().orEmpty(),
            savePath = resolvedSavePath,
            status = mappedStatus,
            totalWanted = st.totalWanted(),
            totalWantedDone = totalDone,
            allTimeUpload = allTimeUp,
            downloadRate = st.downloadRate().toLong().coerceAtLeast(0L),
            uploadRate = st.uploadRate().toLong().coerceAtLeast(0L),
            numSeeds = st.numSeeds(),
            listSeeds = st.listSeeds(),
            numPeers = st.numPeers(),
            listPeers = st.listPeers(),
            shareRatio = ratio,
            piecesTotal = totalPieces,
            piecesDone = st.numPieces(),
            pieceBitmaskHex = bitmaskHex,
            errorMessage = if (hasError) errCode?.getMessage() else null
        )
    }

    private fun compactBitmaskHex(totalPieces: Int, isDone: (Int) -> Boolean): String {
        if (totalPieces <= 0) return ""
        val buckets = 128
        val chars = CharArray(buckets)
        for (b in 0 until buckets) {
            val start = (b.toLong() * totalPieces / buckets).toInt()
            val end = (((b + 1).toLong() * totalPieces) / buckets).toInt().coerceAtLeast(start + 1).coerceAtMost(totalPieces)
            var done = 0
            val span = (end - start).coerceAtLeast(1)
            for (i in start until end) {
                if (isDone(i)) done++
            }
            val level = ((done.toFloat() / span) * 15f).toInt().coerceIn(0, 15)
            chars[b] = Integer.toHexString(level)[0]
        }
        return String(chars)
    }

    companion object {
        private const val TAG = "TorrentEngine"
    }
}
