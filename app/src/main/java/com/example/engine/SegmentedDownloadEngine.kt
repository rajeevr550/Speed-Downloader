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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-threaded segmented HTTP/HTTPS downloader.
 * Writes parallel byte ranges directly into offset positions of a single `.part` file
 * using per-thread RandomAccessFile handles so pause/resume is instant and safe.
 */
class SegmentedDownloadEngine(
    private val context: Context,
    private val repository: DownloadRepository,
    private val probeService: HttpProbeService,
    private val speedLimiter: SpeedLimiter,
    private val client: OkHttpClient = HttpProbeService.defaultHttpClient()
) {
    private val activeJobs = ConcurrentHashMap<Long, Job>()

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
        onFinished: suspend (DownloadItem) -> Unit
    ) {
        val currentJob = currentCoroutineContext()[Job]
        if (currentJob != null) {
            activeJobs[itemId] = currentJob
        }
        try {
            execute(itemId, autoExportToPublic, onFinished)
        } finally {
            activeJobs.remove(itemId)
        }
    }

    private suspend fun execute(
        itemId: Long,
        autoExportToPublic: Boolean,
        onFinished: suspend (DownloadItem) -> Unit
    ) = withContext(Dispatchers.IO) {
        var item = repository.getById(itemId) ?: return@withContext
        val dir = File(item.saveDir).apply { mkdirs() }

        // Check existing segments for resume
        var segments = repository.getSegments(itemId)
        val hasResumableSegments = segments.isNotEmpty() && item.totalBytes > 0L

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
                item.threadCount.coerceIn(1, maxBySize).coerceAtMost(32)
            } else 1

            segments = if (useMultiThread) {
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
            repository.saveSegments(segments)
            segments = repository.getSegments(itemId)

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
            item = item.copy(status = DownloadStatus.DOWNLOADING, errorMessage = null, updatedAt = System.currentTimeMillis())
            repository.update(item)
        }

        val targetFile = File(item.localPath.ifBlank { File(dir, item.fileName).absolutePath })
        val partFile = File(targetFile.parentFile ?: dir, "${targetFile.name}.part")
        if (!partFile.exists()) {
            partFile.createNewFile()
            if (item.totalBytes > 0L && item.supportsRanges) {
                // Pre-allocate length safely without filling zeroes slowly
                runCatching {
                    RandomAccessFile(partFile, "rw").use { it.setLength(item.totalBytes) }
                }
            }
        }

        val segDownloadedMap = ConcurrentHashMap<Int, AtomicLong>()
        val segSpeedMap = ConcurrentHashMap<Int, AtomicLong>()
        val segStatusMap = ConcurrentHashMap<Int, DownloadStatus>()
        val segBytesSinceTick = ConcurrentHashMap<Int, AtomicLong>()
        val activeThreadCounter = AtomicInteger(0)

        segments.forEach { seg ->
            segDownloadedMap[seg.segmentIndex] = AtomicLong(seg.downloadedBytes)
            segSpeedMap[seg.segmentIndex] = AtomicLong(0L)
            segBytesSinceTick[seg.segmentIndex] = AtomicLong(0L)
            segStatusMap[seg.segmentIndex] = seg.status
        }

        val startTimeMs = System.currentTimeMillis()
        val initialElapsedMs = item.elapsedMs
        val peakSpeed = AtomicLong(item.peakSpeed)
        val totalDownloadedAtStart = segments.sumOf { it.downloadedBytes }

        try {
            coroutineScope {
                // Periodic telemetry + Room checkpoint loop
                val tickerJob = launch {
                    var lastTickMs = System.currentTimeMillis()
                    var smoothedSpeed = 0.0
                    while (isActive) {
                        delay(500L)
                        val now = System.currentTimeMillis()
                        val dtSec = ((now - lastTickMs).coerceAtLeast(100L)) / 1000.0
                        lastTickMs = now

                        var tickTotalBytes = 0L
                        var cumulativeDownloaded = 0L
                        segments.forEach { seg ->
                            val delta = segBytesSinceTick[seg.segmentIndex]?.getAndSet(0L) ?: 0L
                            val segSpeed = (delta / dtSec).toLong()
                            segSpeedMap[seg.segmentIndex]?.set(segSpeed)
                            tickTotalBytes += delta
                            val dl = segDownloadedMap[seg.segmentIndex]?.get() ?: seg.downloadedBytes
                            cumulativeDownloaded += dl

                            repository.updateSegment(
                                seg.copy(
                                    downloadedBytes = dl,
                                    status = segStatusMap[seg.segmentIndex] ?: seg.status,
                                    speed = segSpeed
                                )
                            )
                        }

                        val rawSpeed = tickTotalBytes / dtSec
                        smoothedSpeed = if (smoothedSpeed == 0.0) rawSpeed else smoothedSpeed * 0.45 + rawSpeed * 0.55
                        val speedLong = smoothedSpeed.toLong().coerceAtLeast(0L)
                        if (speedLong > peakSpeed.get()) peakSpeed.set(speedLong)

                        val elapsedTotal = initialElapsedMs + (now - startTimeMs)
                        val sessionBytes = (cumulativeDownloaded - totalDownloadedAtStart).coerceAtLeast(0L)
                        val sessionSec = ((now - startTimeMs).coerceAtLeast(250L)) / 1000.0
                        val avgSpeed = (sessionBytes / sessionSec).toLong()

                        val latest = repository.getById(itemId) ?: break
                        repository.update(
                            latest.copy(
                                downloadedBytes = cumulativeDownloaded,
                                downloadSpeed = speedLong,
                                peakSpeed = peakSpeed.get(),
                                averageSpeed = avgSpeed,
                                activeThreads = activeThreadCounter.get(),
                                elapsedMs = elapsedTotal,
                                status = DownloadStatus.DOWNLOADING,
                                updatedAt = now
                            )
                        )
                    }
                }

                // Parallel worker coroutines for each incomplete segment
                val jobs = segments.map { seg ->
                    async(Dispatchers.IO) {
                        val alreadyDone = seg.totalBytes > 0L && seg.downloadedBytes >= seg.totalBytes
                        if (alreadyDone) {
                            segStatusMap[seg.segmentIndex] = DownloadStatus.COMPLETED
                            return@async
                        }

                        activeThreadCounter.incrementAndGet()
                        segStatusMap[seg.segmentIndex] = DownloadStatus.DOWNLOADING
                        try {
                            downloadSegmentWithRetry(
                                url = item.url,
                                partFile = partFile,
                                segment = seg,
                                supportsRanges = item.supportsRanges,
                                downloadedCounter = segDownloadedMap.getValue(seg.segmentIndex),
                                deltaCounter = segBytesSinceTick.getValue(seg.segmentIndex)
                            )
                            segStatusMap[seg.segmentIndex] = DownloadStatus.COMPLETED
                        } catch (ce: CancellationException) {
                            segStatusMap[seg.segmentIndex] = DownloadStatus.PAUSED
                            throw ce
                        } catch (e: Exception) {
                            segStatusMap[seg.segmentIndex] = DownloadStatus.ERROR
                            throw e
                        } finally {
                            activeThreadCounter.decrementAndGet()
                        }
                    }
                }

                jobs.awaitAll()
                tickerJob.cancel()
            }

            // All segments complete! Finalize file.
            if (targetFile.exists()) targetFile.delete()
            val moved = partFile.renameTo(targetFile)
            if (!moved) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }

            val finalSize = targetFile.length().coerceAtLeast(item.totalBytes)
            segments.forEach { seg ->
                val dl = segDownloadedMap[seg.segmentIndex]?.get() ?: seg.downloadedBytes
                repository.updateSegment(
                    seg.copy(downloadedBytes = dl, status = DownloadStatus.COMPLETED, speed = 0L)
                )
            }

            val publicUri = if (autoExportToPublic) {
                exportToPublicDownloads(targetFile, item.mimeType).orEmpty()
            } else ""

            val now = System.currentTimeMillis()
            val finalElapsed = initialElapsedMs + (now - startTimeMs)
            val completed = (repository.getById(itemId) ?: item).copy(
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
            // Persist exact downloaded progress on pause/cancel
            var cumulative = 0L
            segments.forEach { seg ->
                val dl = segDownloadedMap[seg.segmentIndex]?.get() ?: seg.downloadedBytes
                cumulative += dl
                val st = if (seg.totalBytes > 0L && dl >= seg.totalBytes) DownloadStatus.COMPLETED else DownloadStatus.PAUSED
                repository.updateSegment(seg.copy(downloadedBytes = dl, status = st, speed = 0L))
            }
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
            var cumulative = 0L
            segments.forEach { seg ->
                val dl = segDownloadedMap[seg.segmentIndex]?.get() ?: seg.downloadedBytes
                cumulative += dl
                val st = segStatusMap[seg.segmentIndex] ?: DownloadStatus.ERROR
                repository.updateSegment(seg.copy(downloadedBytes = dl, status = st, speed = 0L))
            }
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

    private suspend fun downloadSegmentWithRetry(
        url: String,
        partFile: File,
        segment: DownloadSegment,
        supportsRanges: Boolean,
        downloadedCounter: AtomicLong,
        deltaCounter: AtomicLong
    ) {
        var attempt = 0
        val maxRetries = 4
        var lastError: Exception? = null

        while (attempt <= maxRetries) {
            try {
                downloadSegmentOnce(url, partFile, segment, supportsRanges, downloadedCounter, deltaCounter)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                lastError = e
                attempt++
                if (attempt > maxRetries) break
                delay(1000L * attempt)
            }
        }
        throw lastError ?: IllegalStateException("Segment ${segment.segmentIndex} failed")
    }

    private suspend fun downloadSegmentOnce(
        url: String,
        partFile: File,
        segment: DownloadSegment,
        supportsRanges: Boolean,
        downloadedCounter: AtomicLong,
        deltaCounter: AtomicLong
    ) {
        val currentOffset = downloadedCounter.get()
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", HttpProbeService.USER_AGENT)

        if (supportsRanges && segment.endByte >= segment.startByte) {
            val rangeStart = segment.startByte + currentOffset
            if (rangeStart > segment.endByte) return
            reqBuilder.header("Range", "bytes=$rangeStart-${segment.endByte}")
        } else if (!supportsRanges && currentOffset > 0L) {
            // Cannot resume non-range streams; restart from byte 0
            downloadedCounter.set(0L)
        }

        val writeStartPos = if (supportsRanges) segment.startByte + downloadedCounter.get() else 0L

        client.newCall(reqBuilder.build()).execute().use { response ->
            if (!response.isSuccessful && response.code != 206) {
                throw IllegalStateException("HTTP ${response.code}: ${response.message}")
            }
            val body = response.body ?: throw IllegalStateException("Empty response body")
            val buffer = ByteArray(BUFFER_SIZE)

            RandomAccessFile(partFile, "rw").use { raf ->
                raf.seek(writeStartPos)
                body.byteStream().use { input ->
                    while (currentCoroutineContext().isActive) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        speedLimiter.acquire(read)
                        raf.write(buffer, 0, read)
                        downloadedCounter.addAndGet(read.toLong())
                        deltaCounter.addAndGet(read.toLong())
                    }
                }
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
        private const val BUFFER_SIZE = 32 * 1024 // 32 KB buffer for fast throughput
        private const val MIN_SEGMENT_TOTAL_BYTES = 256L * 1024L // 256 KB
        private const val MIN_SEGMENT_SIZE_BYTES = 128L * 1024L  // 128 KB
    }
}
