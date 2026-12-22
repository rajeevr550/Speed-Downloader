package com.example.engine

import com.example.data.model.ProbeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

class HttpProbeService(
    private val client: OkHttpClient = defaultHttpClient()
) {
    suspend fun probe(rawUrl: String): ProbeResult = withContext(Dispatchers.IO) {
        val url = rawUrl.trim()
        try {
            // Try HEAD first
            val headReq = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", USER_AGENT)
                .build()

            client.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val finalUrl = resp.request.url.toString()
                    val length = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    val acceptRanges = resp.header("Accept-Ranges")
                        ?.contains("bytes", ignoreCase = true) == true
                    val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()
                        ?: Formatters.guessMimeType(finalUrl)
                    val cdName = Formatters.parseFileNameFromHeader(resp.header("Content-Disposition"))
                    val fileName = cdName ?: Formatters.extractFileNameFromUrl(finalUrl, mime)
                    val cat = Formatters.detectCategory(fileName, mime)

                    // Some servers hide Accept-Ranges on HEAD; confirm via range GET if size > 0
                    val confirmedRanges = if (acceptRanges) {
                        true
                    } else if (length > 1024L) {
                        probeRangeSupport(finalUrl)
                    } else false

                    return@withContext ProbeResult(
                        finalUrl = finalUrl,
                        fileName = fileName,
                        totalBytes = length,
                        supportsRanges = confirmedRanges,
                        mimeType = mime,
                        category = cat
                    )
                }
            }
        } catch (_: Exception) {
            // Fall through to GET range probe
        }

        // Fallback: GET with Range: bytes=0-0
        try {
            val rangeReq = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", USER_AGENT)
                .header("Range", "bytes=0-0")
                .build()

            client.newCall(rangeReq).execute().use { resp ->
                val finalUrl = resp.request.url.toString()
                val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()
                    ?: Formatters.guessMimeType(finalUrl)
                val cdName = Formatters.parseFileNameFromHeader(resp.header("Content-Disposition"))
                val fileName = cdName ?: Formatters.extractFileNameFromUrl(finalUrl, mime)
                val cat = Formatters.detectCategory(fileName, mime)

                if (resp.code == 206) {
                    val total = parseTotalFromContentRange(resp.header("Content-Range"))
                    return@withContext ProbeResult(
                        finalUrl = finalUrl,
                        fileName = fileName,
                        totalBytes = total,
                        supportsRanges = total > 0L,
                        mimeType = mime,
                        category = cat
                    )
                }

                if (resp.isSuccessful) {
                    val total = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    return@withContext ProbeResult(
                        finalUrl = finalUrl,
                        fileName = fileName,
                        totalBytes = total,
                        supportsRanges = false,
                        mimeType = mime,
                        category = cat
                    )
                }

                return@withContext ProbeResult(
                    finalUrl = finalUrl,
                    fileName = fileName,
                    totalBytes = -1L,
                    supportsRanges = false,
                    mimeType = mime,
                    category = cat,
                    errorMessage = "HTTP ${resp.code}: ${resp.message}"
                )
            }
        } catch (e: Exception) {
            val fallbackName = Formatters.extractFileNameFromUrl(url)
            return@withContext ProbeResult(
                finalUrl = url,
                fileName = fallbackName,
                totalBytes = -1L,
                supportsRanges = false,
                mimeType = Formatters.guessMimeType(fallbackName),
                category = Formatters.detectCategory(fallbackName),
                errorMessage = e.message ?: "Unable to inspect URL"
            )
        }
    }

    private fun probeRangeSupport(url: String): Boolean {
        return try {
            val req = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", USER_AGENT)
                .header("Range", "bytes=0-0")
                .build()
            client.newCall(req).execute().use { it.code == 206 }
        } catch (_: Exception) {
            false
        }
    }

    private fun parseTotalFromContentRange(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val totalPart = header.substringAfter('/', "").trim()
        return if (totalPart == "*") -1L else totalPart.toLongOrNull() ?: -1L
    }

    companion object {
        const val USER_AGENT = "BoltDM/1.0 (Android; Multi-Thread Download Manager)"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(35, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }
}
