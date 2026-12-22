package com.example.engine

import com.example.data.model.ProbeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/**
 * Custom SocketFactory enabling TCP_NODELAY and enlarged socket receive buffers
 * so parallel byte-range downloads saturate high-bandwidth connections.
 */
private class TurboSocketFactory : SocketFactory() {
    private val delegate: SocketFactory = getDefault()

    private fun tune(socket: Socket): Socket {
        runCatching {
            socket.tcpNoDelay = true
            socket.receiveBufferSize = SOCKET_RECV_BUFFER_BYTES
            socket.sendBufferSize = SOCKET_SEND_BUFFER_BYTES
        }
        return socket
    }

    override fun createSocket(): Socket = tune(delegate.createSocket())
    override fun createSocket(host: String?, port: Int): Socket = tune(delegate.createSocket(host, port))
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        tune(delegate.createSocket(host, port, localHost, localPort))
    override fun createSocket(host: InetAddress?, port: Int): Socket = tune(delegate.createSocket(host, port))
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        tune(delegate.createSocket(address, port, localAddress, localPort))

    companion object {
        const val SOCKET_RECV_BUFFER_BYTES = 512 * 1024 // 512 KB kernel receive window
        const val SOCKET_SEND_BUFFER_BYTES = 128 * 1024
    }
}

class HttpProbeService(
    private val client: OkHttpClient = defaultHttpClient()
) {
    suspend fun probe(rawUrl: String): ProbeResult = withContext(Dispatchers.IO) {
        val url = rawUrl.trim()
        try {
            val headReq = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", USER_AGENT)
                .header("Accept-Encoding", "identity")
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

        try {
            val rangeReq = Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", USER_AGENT)
                .header("Accept-Encoding", "identity")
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
                .header("Accept-Encoding", "identity")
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
        const val USER_AGENT = "BoltDM/1.1 Turbo (Android; Multi-Thread Download Engine)"

        /**
         * High-throughput OkHttpClient tuned for up to 32+ parallel connections per host
         * (default OkHttp caps maxRequestsPerHost at 5, which severely throttles multi-thread DMs).
         */
        fun defaultHttpClient(): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = 160
                maxRequestsPerHost = 64
            }
            val pool = ConnectionPool(64, 5, TimeUnit.MINUTES)
            return OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(pool)
                .socketFactory(TurboSocketFactory())
                .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .build()
        }
    }
}
