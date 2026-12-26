package com.zvpn.app.core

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
        "http://cp.cloudflare.com/generate_204",
    )

    suspend fun measure(
        endpointHost: String,
        vpnConnected: Boolean,
    ): LatencyResult = withContext(Dispatchers.IO) {
        if (vpnConnected) {
            measureViaProxy()
        } else {
            measureDirectToVps(endpointHost)
        }
    }

    private fun measureViaProxy(): LatencyResult {
        var lastError = "连接超时"
        for (urlStr in PROXY_TEST_URLS) {
            var conn: HttpURLConnection? = null
            try {
                val startNs = System.nanoTime()
                conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4000
                    readTimeout = 4000
                    instanceFollowRedirects = false
                    useCaches = false
                    setRequestProperty("Connection", "close")
                }
                val code = conn.responseCode
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)
                if (code in 200..399) {
                    return LatencyResult.Success(delayMs = elapsedMs, viaProxy = true)
                }
                lastError = "状态异常 ($code)"
            } catch (e: Exception) {
                lastError = "超时"
            } finally {
                conn?.disconnect()
            }
        }
        return LatencyResult.Failure(lastError)
    }

    private fun measureDirectToVps(endpointHost: String): LatencyResult {
        val cleanHost = endpointHost.trim().removePrefix("[").removeSuffix("]")
        val resolvedIp = try {
            InetAddress.getByName(cleanHost).hostAddress ?: cleanHost
        } catch (_: Exception) {
            return LatencyResult.Failure("域名解析失败")
        }

        // 1. Try system ping (works on Android for ICMP RTT to VPS)
        val icmpMs = runSystemPing(resolvedIp)
        if (icmpMs != null) {
            return LatencyResult.Success(delayMs = icmpMs, viaProxy = false)
        }

        // 2. Fallback: TCP connect timing to common VPS ports (in case VPS drops ICMP)
        for (port in intArrayOf(443, 80, 22)) {
            val tcpMs = runTcpPing(resolvedIp, port)
            if (tcpMs != null) {
                return LatencyResult.Success(delayMs = tcpMs, viaProxy = false)
            }
        }

        return LatencyResult.Failure("超时")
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
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), 2000)
            }
            ((System.nanoTime() - startNs) / 1_000_000L).toInt().coerceAtLeast(1)
        } catch (_: Exception) {
            null
        }
    }
}
