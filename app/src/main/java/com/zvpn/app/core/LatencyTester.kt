package com.zvpn.app.core

import android.net.NetworkCapabilities
import com.zvpn.app.ZApplication
import com.zvpn.app.model.ProxyNode
import com.zvpn.app.vpn.DefaultNetworkMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.regex.Pattern

sealed class LatencyResult {
    data class Success(val delayMs: Int, val viaProxy: Boolean) : LatencyResult()
    data class Failure(val reason: String) : LatencyResult()
}

object LatencyTester {

    private val PING_TIME_PATTERN = Pattern.compile("time=([0-9.]+)\\s*ms")
    private val PROXY_TEST_URLS = listOf(
        "https://www.gstatic.com/generate_204",
        "https://cp.cloudflare.com/generate_204",
    )

    suspend fun measureNode(
        node: ProxyNode,
        isActiveConnectedNode: Boolean,
    ): LatencyResult = withContext(Dispatchers.IO) {
        if (isActiveConnectedNode) {
            measureViaProxy()
        } else {
            measureDirectToServer(
                host = node.serverHost,
                port = node.serverPort,
                preferIcmp = node.protocol.isUdpBased,
            )
        }
    }

    internal fun validProbe(code: Int) = code == HttpURLConnection.HTTP_NO_CONTENT

    private fun measureViaProxy(): LatencyResult {
        val cm = ZApplication.connectivity
        val vpn = cm.activeNetwork ?: return LatencyResult.Failure("无网络")
        if (cm.getNetworkCapabilities(vpn)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) {
            return LatencyResult.Failure("隧道未就绪")
        }
        var lastError = "超时"
        for (urlStr in PROXY_TEST_URLS) {
            var conn: HttpURLConnection? = null
            try {
                val startNs = System.nanoTime()
                conn = (vpn.openConnection(URL(urlStr)) as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 3500
                    readTimeout = 3500
                    instanceFollowRedirects = false
                    useCaches = false
                    setRequestProperty("Connection", "close")
                }
                val code = conn.responseCode
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)
                if (validProbe(code) && cm.activeNetwork == vpn) {
                    return LatencyResult.Success(delayMs = elapsedMs, viaProxy = true)
                }
                lastError = "异常($code)"
            } catch (_: Exception) {
                lastError = "超时"
            } finally {
                conn?.disconnect()
            }
        }
        return LatencyResult.Failure(lastError)
    }

    private fun measureDirectToServer(
        host: String,
        port: Int,
        preferIcmp: Boolean,
    ): LatencyResult {
        val cleanHost = host.trim().removePrefix("[").removeSuffix("]")
        val defaultNetwork = DefaultNetworkMonitor.defaultNetwork

        val resolvedIp = try {
            val addr = defaultNetwork?.getByName(cleanHost) ?: InetAddress.getByName(cleanHost)
            addr.hostAddress ?: cleanHost
        } catch (_: Exception) {
            return LatencyResult.Failure("解析失败")
        }

        // This measures host/port latency only. Never substitute unrelated TCP ports.
        val ms = if (preferIcmp) runSystemPing(resolvedIp)
            else if (port in 1..65535) runTcpPing(resolvedIp, port) else null
        return if (ms != null) LatencyResult.Success(ms, viaProxy = false)
            else LatencyResult.Failure(if (preferIcmp) "无回显" else "端口超时")
    }

    private fun runSystemPing(ip: String): Int? {
        return try {
            val cmd = if (ip.contains(":")) {
                arrayOf("/system/bin/ping6", "-c", "1", "-W", "2", ip)
            } else {
                arrayOf("/system/bin/ping", "-c", "1", "-W", "2", ip)
            }
            val process = ProcessBuilder(*cmd)
                .redirectErrorStream(true)
                .start()
            val output = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
            val exitCode = process.waitFor()
            if (exitCode == 0) {
                val matcher = PING_TIME_PATTERN.matcher(output)
                if (matcher.find()) {
                    matcher.group(1)?.toDoubleOrNull()?.toInt()?.coerceAtLeast(1)
                } else {
                    null
                }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun runTcpPing(ip: String, port: Int): Int? {
        return try {
            val startNs = System.nanoTime()
            val socket = DefaultNetworkMonitor.defaultNetwork?.socketFactory?.createSocket() ?: Socket()
            socket.use { s ->
                s.connect(InetSocketAddress(ip, port), 2500)
            }
            ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            null
        }
    }
}
