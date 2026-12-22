package com.example.engine

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.data.model.DownloadItem
import com.example.data.model.DownloadSegment
import com.example.data.model.DownloadStatus
import com.example.data.repository.DownloadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * High-throughput multi-threaded HTTP/HTTPS downloader with:
 * - Concurrent positional FileChannel writes (lock-free across disjoint byte ranges)
 * - 256 KB read buffers & 512 KB batched flush writes
 * - Dynamic Work-Stealing: finished threads automatically split the slowest remaining
 *   segment in half so all connections stay saturated until 100% completion
 * - Fast exponential backoff retry & batched Room checkpoints
 */
class SegmentedDownloadEngine(
    private val context: Context,
    private val repository: DownloadRepository,
    private val probeService: HttpProbeService,
    private val speedLimiter: SpeedLimiter,
    private val client: OkHttpClient = HttpProbeService.defaultHttpClient()
) {
    private val activeJobs = ConcurrentHashMap<Long, Job>()

    private class MutableSegment(
        @Volatile var dbId: Long,
        val index: Int,
        val startByte: Long,
        val endByte: AtomicLong,
        val downloadedBytes: AtomicLong,
        val bytesSinceTick: AtomicLong = AtomicLong(0L),
        val speed: AtomicLong = AtomicLong(0L),
        @Volatile var status: DownloadStatus,
        val active: AtomicBoolean = AtomicBoolean(false),
        val finished: AtomicBoolean = AtomicBoolean(false)
    ) {
        val totalBytes: Long
            get() {
                val e = endByte.get()
                return if (e >= startByte && e >= 0L) (e - startByte + 1L) else -1L
            }

        val remainingBytes: Long
            get() {
                val t = totalBytes
                return if (t >= 0L) (t - downloadedBytes.get()).coerceAtLeast(0L) else Long.MAX_VALUE
            }

        fun toEntity(downloadId: Long): DownloadSegment = DownloadSegment(
            id = dbId,
            downloadId = downloadId,
            segmentIndex = index,
            startByte = startByte,
            endByte = endByte.get(),
            downloadedBytes = downloadedBytes.get(),
            status = status,
            speed = speed.get()
        )
    }

    fun isRunning(id: Long): Boolean = activeJobs[id]?.isActive == true

    fun cancelJob(id: Long) {
        activeJobs.remove(id)?.cancel()
    }

    fun cancelAll() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
    }

    suspend fun runDownload(
        itemId: Long,
        autoExportToPublic: Boolean,
        enableWorkStealing: Boolean = true,
        onFinished: suspend (DownloadItem) -> Unit
    ) {
        val currentJob = currentCoroutineContext()[Job]
        if (currentJob != null) {
            activeJobs[itemId] = currentJob
        }
        try {
            execute(itemId, autoExportToPublic, enableWorkStealing, onFinished)
        } finally {
            activeJobs.remove(itemId)
        }
    }

    private suspend fun execute(
        itemId: Long,
        autoExportToPublic: Boolean,
        enableWorkStealing: Boolean,
        onFinished: suspend (DownloadItem) -> Unit
    ) = withContext(Dispatchers.IO) {
        var item = repository.getById(itemId) ?: return@withContext
        val dir = File(item.saveDir).apply { mkdirs() }

        val existingSegments = repository.getSegments(itemId)
        val hasResumableSegments = existingSegments.isNotEmpty() && item.totalBytes > 0L

        val seedEntities: List<DownloadSegment>
        if (!hasResumableSegments) {
            item = item.copy(status = DownloadStatus.PROBING, errorMessage = null, updatedAt = System.currentTimeMillis())
            repository.update(item)

            val probe = probeService.probe(item.url)
            if (probe.errorMessage != null && probe.totalBytes <= 0L) {
                repository.updateStatus(itemId, DownloadStatus.ERROR, probe.errorMessage)
                return@withContext
            }

            val resolvedName = uniqueFileName(dir, item.fileName.ifBlank { probe.fileName })
            val targetFile = File(dir, resolvedName)
            val totalBytes = probe.totalBytes
            val useMultiThread = probe.supportsRanges && totalBytes >= MIN_SEGMENT_TOTAL_BYTES && item.threadCount > 1
            val effectiveThreads = if (useMultiThread) {
                val maxBySize = (totalBytes / MIN_SEGMENT_SIZE_BYTES).toInt().coerceAtLeast(1)
                item.threadCount.coerceIn(1, maxBySize).coerceAtMost(MAX_THREADS)
            } else 1

            val initial = if (useMultiThread) {
                buildSegments(itemId, totalBytes, effectiveThreads)
            } else {
                listOf(
                    DownloadSegment(
                        downloadId = itemId,
                        segmentIndex = 0,
                        startByte = 0L,
                        endByte = if (totalBytes > 0L) totalBytes - 1L else -1L,
                        downloadedBytes = 0L,
                        status = DownloadStatus.QUEUED
                    )
                )
            }

            repository.deleteSegments(itemId)
            repository.saveSegments(initial)
            seedEntities = repository.getSegments(itemId)

            item = item.copy(
                url = probe.finalUrl,
                fileName = resolvedName,
                localPath = targetFile.absolutePath,
                mimeType = probe.mimeType,
                category = Formatters.detectCategory(resolvedName, probe.mimeType),
                totalBytes = totalBytes,
                supportsRanges = probe.supportsRanges,
                threadCount = effectiveThreads,
                status = DownloadStatus.DOWNLOADING,
                errorMessage = null,
                updatedAt = System.currentTimeMillis()
            )
            repository.update(item)
        } else {
            seedEntities = existingSegments
            item = item.copy(status = DownloadStatus.DOWNLOADING, errorMessage = null, updatedAt = System.currentTimeMillis())
            repository.update(item)
        }

        val targetFile = File(item.localPath.ifBlank { File(dir, item.fileName).absolutePath })
        val partFile = File(targetFile.parentFile ?: dir, "${targetFile.name}.part")
        if (!partFile.exists()) {
            partFile.createNewFile()
            if (item.totalBytes > 0L && item.supportsRanges) {
                runCatching {
                    RandomAccessFile(partFile, "rw").use { it.setLength(item.totalBytes) }
                }
            }
        }

        val stealLock = Any()
        val liveSegments = seedEntities.map { s ->
            val alreadyDone = s.totalBytes > 0L && s.downloadedBytes >= s.totalBytes
            MutableSegment(
                dbId = s.id,
                index = s.segmentIndex,
                startByte = s.startByte,
                endByte = AtomicLong(s.endByte),
                downloadedBytes = AtomicLong(s.downloadedBytes),
                status = if (alreadyDone) DownloadStatus.COMPLETED else s.status,
                finished = AtomicBoolean(alreadyDone)
            )
        }.toMutableList()
        val nextSegIndex = AtomicInteger((liveSegments.maxOfOrNull { it.index } ?: -1) + 1)
        val activeThreadCounter = AtomicInteger(0)
        val workerCount = if (item.supportsRanges && item.totalBytes >= MIN_SEGMENT_TOTAL_BYTES) {
            item.threadCount.coerceIn(1, MAX_THREADS)
        } else 1

        val startTimeMs = System.currentTimeMillis()
        val initialElapsedMs = item.elapsedMs
        val peakSpeed = AtomicLong(item.peakSpeed)
        val totalDownloadedAtStart = liveSegments.sumOf { it.downloadedBytes.get() }
        val activeUrl = item.url
        val supportsRanges = item.supportsRanges
        val totalFileBytes = item.totalBytes

        val raf = RandomAccessFile(partFile, "rw")
        val channel: FileChannel = raf.channel

        try {
            coroutineScope {
                // Batched telemetry + Room checkpoint loop (low SQLite contention)
                val tickerJob = launch {
                    var lastTickMs = System.currentTimeMillis()
                    var smoothedSpeed = 0.0
                    var lastSavedCount = seedEntities.size
                    while (isActive) {
                        delay(TICK_INTERVAL_MS)
                        val now = System.currentTimeMillis()
                        val dtSec = ((now - lastTickMs).coerceAtLeast(100L)) / 1000.0
                        lastTickMs = now

                        val snapshot = synchronized(stealLock) { liveSegments.toList() }
                        var tickTotalBytes = 0L
                        var cumulativeDownloaded = 0L
                        val entitiesToSave = ArrayList<DownloadSegment>(snapshot.size)

                        snapshot.forEach { seg ->
                            val delta = seg.bytesSinceTick.getAndSet(0L)
                            val segSpeed = (delta / dtSec).toLong()
                            seg.speed.set(segSpeed)
                            tickTotalBytes += delta
                            cumulativeDownloaded += seg.downloadedBytes.get()
                            entitiesToSave.add(seg.toEntity(itemId))
                        }

                        val rawSpeed = tickTotalBytes / dtSec
                        smoothedSpeed = if (smoothedSpeed == 0.0) rawSpeed else smoothedSpeed * 0.35 + rawSpeed * 0.65
                        val speedLong = smoothedSpeed.toLong().coerceAtLeast(0L)
                        if (speedLong > peakSpeed.get()) peakSpeed.set(speedLong)

                        val elapsedTotal = initialElapsedMs + (now - startTimeMs)
                        val sessionBytes = (cumulativeDownloaded - totalDownloadedAtStart).coerceAtLeast(0L)
                        val sessionSec = ((now - startTimeMs).coerceAtLeast(250L)) / 1000.0
                        val avgSpeed = (sessionBytes / sessionSec).toLong()

                        if (entitiesToSave.any { it.id == 0L } || entitiesToSave.size != lastSavedCount) {
                            repository.deleteSegments(itemId)
                            repository.saveSegments(entitiesToSave)
                            val fresh = repository.getSegments(itemId).associateBy { it.segmentIndex }
                            synchronized(stealLock) {
                                liveSegments.forEach { seg ->
                                    fresh[seg.index]?.id?.let { seg.dbId = it }
                                }
                            }
                            lastSavedCount = entitiesToSave.size
                        } else {
                            repository.saveSegments(entitiesToSave)
                        }
                        val updatedItem = item.copy(
                            downloadedBytes = cumulativeDownloaded,
                            downloadSpeed = speedLong,
                            peakSpeed = peakSpeed.get(),
                            averageSpeed = avgSpeed,
                            activeThreads = activeThreadCounter.get(),
                            elapsedMs = elapsedTotal,
                            status = DownloadStatus.DOWNLOADING,
                            updatedAt = now
                        )
                        item = updatedItem
                        repository.update(updatedItem)
                    }
                }

                // Dynamic worker pool: grabs queued segments OR steals half of the slowest active segment
                val workers = (0 until workerCount).map {
                    async(Dispatchers.IO) {
                        while (currentCoroutineContext().isActive) {
                            val claimed = claimOrStealSegment(
                                itemId = itemId,
                                segments = liveSegments,
                                lock = stealLock,
                                nextSegIndex = nextSegIndex,
                                supportsRanges = supportsRanges,
                                allowSteal = enableWorkStealing && supportsRanges && totalFileBytes > 0L
                            ) ?: break

                            activeThreadCounter.incrementAndGet()
                            claimed.status = DownloadStatus.DOWNLOADING
                            try {
                                downloadSegmentWithRetry(
                                    url = activeUrl,
                                    channel = channel,
                                    segment = claimed,
                                    supportsRanges = supportsRanges
                                )
                                claimed.status = DownloadStatus.COMPLETED
                                claimed.finished.set(true)
                            } catch (ce: CancellationException) {
                                claimed.status = DownloadStatus.PAUSED
                                throw ce
                            } catch (e: Exception) {
                                claimed.status = DownloadStatus.ERROR
                                throw e
                            } finally {
                                claimed.active.set(false)
                                activeThreadCounter.decrementAndGet()
                            }
                        }
                    }
                }

                workers.awaitAll()
                tickerJob.cancel()
            }

            // Ensure all bytes are flushed to disk before rename
            runCatching { channel.force(false) }
            runCatching { channel.close() }
            runCatching { raf.close() }

            if (targetFile.exists()) targetFile.delete()
            val moved = partFile.renameTo(targetFile)
            if (!moved) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }

            val finalSize = targetFile.length().coerceAtLeast(item.totalBytes)
            val finalSegs = synchronized(stealLock) {
                liveSegments.map {
                    it.status = DownloadStatus.COMPLETED
                    it.speed.set(0L)
                    it.toEntity(itemId)
                }
            }
            repository.deleteSegments(itemId)
            repository.saveSegments(finalSegs)

            val publicUri = if (autoExportToPublic) {
                exportToPublicDownloads(targetFile, item.mimeType).orEmpty()
            } else ""

            val now = System.currentTimeMillis()
            val finalElapsed = initialElapsedMs + (now - startTimeMs)
            val completed = item.copy(
                localPath = targetFile.absolutePath,
                publicUri = publicUri,
                totalBytes = finalSize,
                downloadedBytes = finalSize,
                downloadSpeed = 0L,
                activeThreads = 0,
                peakSpeed = peakSpeed.get(),
                status = DownloadStatus.COMPLETED,
                completedAt = now,
                elapsedMs = finalElapsed,
                errorMessage = null,
                updatedAt = now
            )
            repository.update(completed)
            onFinished(completed)
        } catch (ce: CancellationException) {
            runCatching { channel.close() }
            runCatching { raf.close() }

            val snapshot = synchronized(stealLock) { liveSegments.toList() }
            var cumulative = 0L
            val toSave = snapshot.map { seg ->
                val dl = seg.downloadedBytes.get()
                cumulative += dl
                val st = if (seg.totalBytes > 0L && dl >= seg.totalBytes) DownloadStatus.COMPLETED else DownloadStatus.PAUSED
                seg.status = st
                seg.speed.set(0L)
                seg.toEntity(itemId)
            }
            repository.deleteSegments(itemId)
            repository.saveSegments(toSave)
            val latest = repository.getById(itemId)
            if (latest != null && latest.status != DownloadStatus.ERROR) {
                repository.update(
                    latest.copy(
                        downloadedBytes = cumulative,
                        downloadSpeed = 0L,
                        activeThreads = 0,
                        status = DownloadStatus.PAUSED,
                        elapsedMs = initialElapsedMs + (System.currentTimeMillis() - startTimeMs),
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            throw ce
        } catch (e: Exception) {
            runCatching { channel.close() }
            runCatching { raf.close() }

            val snapshot = synchronized(stealLock) { liveSegments.toList() }
            var cumulative = 0L
            val toSave = snapshot.map { seg ->
                cumulative += seg.downloadedBytes.get()
                seg.speed.set(0L)
                seg.toEntity(itemId)
            }
            repository.deleteSegments(itemId)
            repository.saveSegments(toSave)
            val latest = repository.getById(itemId) ?: item
            repository.update(
                latest.copy(
                    downloadedBytes = cumulative,
                    downloadSpeed = 0L,
                    activeThreads = 0,
                    status = DownloadStatus.ERROR,
                    errorMessage = e.message ?: "Download failed",
                    elapsedMs = initialElapsedMs + (System.currentTimeMillis() - startTimeMs),
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    /**
     * Claims the next unstarted segment, or dynamically splits the second half
     * of the slowest active segment with the most remaining bytes (IDM/1DM+ work stealing).
     */
    private suspend fun claimOrStealSegment(
        itemId: Long,
        segments: MutableList<MutableSegment>,
        lock: Any,
        nextSegIndex: AtomicInteger,
        supportsRanges: Boolean,
        allowSteal: Boolean
    ): MutableSegment? {
        synchronized(lock) {
            val unclaimed = segments.firstOrNull { !it.finished.get() && !it.active.get() }
            if (unclaimed != null) {
                unclaimed.active.set(true)
                return unclaimed
            }

            if (!allowSteal || !supportsRanges) return null

            val candidate = segments
                .filter { it.active.get() && !it.finished.get() && it.totalBytes > 0L }
                .maxByOrNull { it.remainingBytes }
                ?: return null

            val remaining = candidate.remainingBytes
            if (remaining < MIN_STEAL_BYTES * 2L) return null

            val curEnd = candidate.endByte.get()
            val curPos = candidate.startByte + candidate.downloadedBytes.get()
            val stealStart = curPos + (remaining / 2L)
            if (stealStart <= curPos + MIN_STEAL_BYTES || stealStart >= curEnd) return null

            // Shrink victim's end boundary atomically
            if (!candidate.endByte.compareAndSet(curEnd, stealStart - 1L)) return null

            val idx = nextSegIndex.getAndIncrement()
            val stolen = MutableSegment(
                dbId = 0L,
                index = idx,
                startByte = stealStart,
                endByte = AtomicLong(curEnd),
                downloadedBytes = AtomicLong(0L),
                status = DownloadStatus.DOWNLOADING
            )
            stolen.active.set(true)
            segments.add(stolen)
            return stolen
        }
    }

    private suspend fun downloadSegmentWithRetry(
        url: String,
        channel: FileChannel,
        segment: MutableSegment,
        supportsRanges: Boolean
    ) {
        var attempt = 0
        val maxRetries = 5
        var lastError: Exception? = null

        while (attempt <= maxRetries) {
            try {
                downloadSegmentOnce(url, channel, segment, supportsRanges)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                lastError = e
                attempt++
                if (attempt > maxRetries) break
                delay((300L * attempt).coerceAtMost(2000L))
            }
        }
        throw lastError ?: IllegalStateException("Segment ${segment.index} failed")
    }

    private suspend fun downloadSegmentOnce(
        url: String,
        channel: FileChannel,
        segment: MutableSegment,
        supportsRanges: Boolean
    ) {
        val currentOffset = segment.downloadedBytes.get()
        val targetEnd = segment.endByte.get()

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", HttpProbeService.USER_AGENT)
            .header("Accept-Encoding", "identity")
            .header("Connection", "keep-alive")

        if (supportsRanges && targetEnd >= segment.startByte) {
            val rangeStart = segment.startByte + currentOffset
            if (rangeStart > targetEnd) return
            reqBuilder.header("Range", "bytes=$rangeStart-$targetEnd")
        } else if (!supportsRanges && currentOffset > 0L) {
            segment.downloadedBytes.set(0L)
        }

        var writePos = if (supportsRanges) segment.startByte + segment.downloadedBytes.get() else 0L

        client.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful && response.code != 206) {
                throw IllegalStateException("HTTP ${response.code}: ${response.message}")
            }
            val body = response.body ?: throw IllegalStateException("Empty response body")
            val readBuffer = ByteArray(READ_BUFFER_SIZE)
            val flushArray = ByteArray(FLUSH_BUFFER_SIZE)
            var flushLen = 0

            fun flushToDisk() {
                if (flushLen <= 0) return
                val buf = ByteBuffer.wrap(flushArray, 0, flushLen)
                var pos = writePos
                while (buf.hasRemaining()) {
                    pos += channel.write(buf, pos)
                }
                writePos = pos
                flushLen = 0
            }

            body.byteStream().use { input ->
                while (currentCoroutineContext().isActive) {
                    val liveEnd = segment.endByte.get()
                    val remainingAllowed = if (supportsRanges && liveEnd >= 0L) {
                        ((liveEnd - (segment.startByte + segment.downloadedBytes.get()) + 1L))
                            .coerceAtLeast(0L)
                    } else Long.MAX_VALUE

                    if (supportsRanges && liveEnd >= 0L && remainingAllowed <= 0L) {
                        // Victim segment was shrunk by work-stealing; finish cleanly!
                        break
                    }

                    val maxToRead = if (remainingAllowed < readBuffer.size) {
                        remainingAllowed.toInt()
                    } else readBuffer.size

                    val read = input.read(readBuffer, 0, maxToRead)
                    if (read == -1) break

                    speedLimiter.acquire(read)

                    var copied = 0
                    while (copied < read) {
                        val space = FLUSH_BUFFER_SIZE - flushLen
                        val take = minOf(space, read - copied)
                        System.arraycopy(readBuffer, copied, flushArray, flushLen, take)
                        flushLen += take
                        copied += take
                        if (flushLen >= FLUSH_BUFFER_SIZE) {
                            flushToDisk()
                        }
                    }

                    segment.downloadedBytes.addAndGet(read.toLong())
                    segment.bytesSinceTick.addAndGet(read.toLong())
                }
                flushToDisk()
            }
        }
    }

    private fun buildSegments(downloadId: Long, totalBytes: Long, threads: Int): List<DownloadSegment> {
        val chunkSize = totalBytes / threads
        val list = mutableListOf<DownloadSegment>()
        for (i in 0 until threads) {
            val start = i * chunkSize
            val end = if (i == threads - 1) totalBytes - 1L else (start + chunkSize - 1L)
            list.add(
                DownloadSegment(
                    downloadId = downloadId,
                    segmentIndex = i,
                    startByte = start,
                    endByte = end,
                    downloadedBytes = 0L,
                    status = DownloadStatus.QUEUED
                )
            )
        }
        return list
    }

    private fun uniqueFileName(dir: File, desired: String): String {
        val clean = Formatters.sanitizeFileName(desired)
        val dot = clean.lastIndexOf('.')
        val base = if (dot > 0) clean.substring(0, dot) else clean
        val ext = if (dot > 0) clean.substring(dot) else ""
        var candidate = clean
        var idx = 1
        while (File(dir, candidate).exists()) {
            candidate = "${base}_($idx)$ext"
            idx++
        }
        return candidate
    }

    private fun exportToPublicDownloads(sourceFile: File, mimeType: String): String? {
        if (!sourceFile.exists()) return null
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, sourceFile.name)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType.ifBlank { "application/octet-stream" })
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/BoltDM")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri.toString()
            } else {
                null
            }
        }.getOrNull()
    }

    companion object {
        private const val MAX_THREADS = 32
        private const val READ_BUFFER_SIZE = 256 * 1024  // 256 KB network read buffer
        private const val FLUSH_BUFFER_SIZE = 512 * 1024 // 512 KB batched disk flush buffer
        private const val MIN_SEGMENT_TOTAL_BYTES = 128L * 1024L
        private const val MIN_SEGMENT_SIZE_BYTES = 64L * 1024L
        private const val MIN_STEAL_BYTES = 256L * 1024L
        private const val TICK_INTERVAL_MS = 650L
    }
}
