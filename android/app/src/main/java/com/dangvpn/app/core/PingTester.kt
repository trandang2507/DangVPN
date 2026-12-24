package com.dangvpn.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URL

data class LiveProbeResult(
    val ok: Boolean,
    val latencyMs: Int,
    val exitIp: String,
    val error: String = ""
)

object PingTester {

    /**
     * Measures real HTTP 204 round-trip latency and fetches public exit IP
     * directly through the running Xray local HTTP inbound (127.0.0.1:httpPort).
     */
    suspend fun probeLiveProxy(httpPort: Int): LiveProbeResult = withContext(Dispatchers.IO) {
        val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", httpPort))
        try {
            val t0 = System.nanoTime()
            val conn = (URL("http://www.gstatic.com/generate_204").openConnection(proxy) as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                instanceFollowRedirects = false
                setRequestProperty("Connection", "close")
            }
            val code = conn.responseCode
            conn.disconnect()
            val ms = ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
            if (code !in 200..399) {
                return@withContext LiveProbeResult(false, -1, "", "HTTP $code")
            }

            var ip = ""
            try {
                val ipConn = (URL("http://api.ipify.org").openConnection(proxy) as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    setRequestProperty("Connection", "close")
                }
                if (ipConn.responseCode == 200) {
                    ip = BufferedReader(InputStreamReader(ipConn.inputStream)).use { it.readLine()?.trim().orEmpty() }
                }
                ipConn.disconnect()
            } catch (_: Exception) {
            }

            LiveProbeResult(true, ms, ip)
        } catch (e: Exception) {
            LiveProbeResult(false, -1, "", e.message ?: "Timeout")
        }
    }

    /** Fast TCP connect latency probe (ms) for server list cards. */
    suspend fun tcpPing(host: String, port: Int, timeoutMs: Int = 2500): Int = withContext(Dispatchers.IO) {
        try {
            val t0 = System.nanoTime()
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
            }
            ((System.nanoTime() - t0) / 1_000_000L).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            -1
        }
    }

    /** Downloads a subscription URL (uses live local proxy if VPN is running, falls back to direct). */
    suspend fun fetchSubscription(urlStr: String, useProxyPort: Int?): String = withContext(Dispatchers.IO) {
        val url = URL(urlStr.trim())
        val conn = if (useProxyPort != null) {
            url.openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", useProxyPort)))
        } else {
            url.openConnection()
        } as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 12000
        conn.setRequestProperty("User-Agent", "v2rayNG/1.9 DangVPN/1.0")
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            throw RuntimeException("HTTP $code")
        }
        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        conn.disconnect()
        body
    }
}
