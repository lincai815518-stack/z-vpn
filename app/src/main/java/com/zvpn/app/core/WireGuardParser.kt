package com.zvpn.app.core

import com.zvpn.app.model.WireGuardConfig
import java.util.Base64

object WireGuardParser {

    private const val DEFAULT_MTU = 1280
    private const val DEFAULT_KEEPALIVE = 25

    fun parse(rawText: String): Result<WireGuardConfig> {
        val cleaned = rawText.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("配置内容为空，请粘贴或导入 WireGuard .conf 文件"))
        }

        var section = ""
        var seenPeer = false
        var suggestedName: String? = null

        var privateKey: String? = null
        val addresses = mutableListOf<String>()
        val dnsServers = mutableListOf<String>()
        var mtu: Int? = null

        var publicKey: String? = null
        var presharedKey: String? = null
        var endpointRaw: String? = null
        val allowedIps = mutableListOf<String>()
        var persistentKeepalive: Int? = null

        val lines = cleaned.lineSequence().toList()
        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            if (trimmed.startsWith("#") || trimmed.startsWith(";")) {
                if (suggestedName == null && section.isEmpty()) {
                    val comment = trimmed.drop(1).trim()
                    if (comment.startsWith("Name:", ignoreCase = true)) {
                        val candidate = comment.substringAfter(":").trim()
                        if (candidate.isNotEmpty()) suggestedName = candidate
                    }
                }
                continue
            }

            // Strip inline comments (# or ;)
            val noComment = stripInlineComment(trimmed).trim()
            if (noComment.isEmpty()) continue

            if (noComment.startsWith("[") && noComment.endsWith("]")) {
                section = noComment.substring(1, noComment.length - 1).trim().lowercase()
                if (section == "peer") {
                    if (seenPeer) return Result.failure(IllegalArgumentException("每个节点仅支持一个 [Peer]，请拆分后分别导入"))
                    seenPeer = true
                }
                continue
            }

            val eqIdx = noComment.indexOf('=')
            if (eqIdx <= 0) continue

            val key = noComment.substring(0, eqIdx).trim().lowercase()
            val value = noComment.substring(eqIdx + 1).trim()
            if (value.isEmpty()) continue

            when (section) {
                "interface" -> when (key) {
                    "privatekey" -> privateKey = value
                    "address" -> addresses += splitCsv(value).map(::normalizeCidr)
                    "dns" -> dnsServers += splitCsv(value)
                    "mtu" -> {
                        val parsedMtu = value.toIntOrNull()
                            ?: return Result.failure(IllegalArgumentException("MTU 格式不正确：$value"))
                        if (parsedMtu !in 576..9000) {
                            return Result.failure(IllegalArgumentException("MTU 数值超出合理范围（576-9000）：$parsedMtu"))
                        }
                        mtu = parsedMtu
                    }
                }

                "peer" -> when (key) {
                    "publickey" -> publicKey = value
                    "presharedkey" -> presharedKey = value
                    "endpoint" -> endpointRaw = value
                    "allowedips" -> allowedIps += splitCsv(value).map(::normalizeCidr)
                    "persistentkeepalive" -> {
                        val keepalive = value.toIntOrNull()
                        if (keepalive == null || keepalive !in 0..65535) {
                            return Result.failure(IllegalArgumentException("PersistentKeepalive 应为 0 到 65535 秒"))
                        }
                        persistentKeepalive = keepalive
                    }
                }
            }
        }

        val finalPrivateKey = privateKey?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalArgumentException("缺少 [Interface] 中的 PrivateKey"))
        if (!isValidWireGuardKey(finalPrivateKey)) {
            return Result.failure(IllegalArgumentException("PrivateKey 格式无效（应为 32 字节 Base64 密钥）"))
        }

        if (addresses.isEmpty()) {
            return Result.failure(IllegalArgumentException("缺少 [Interface] 中的 Address"))
        }

        val finalPublicKey = publicKey?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalArgumentException("缺少 [Peer] 中的 PublicKey"))
        if (!isValidWireGuardKey(finalPublicKey)) {
            return Result.failure(IllegalArgumentException("PublicKey 格式无效（应为 32 字节 Base64 密钥）"))
        }

        val finalPresharedKey = presharedKey?.takeIf { it.isNotBlank() }
        if (finalPresharedKey != null && !isValidWireGuardKey(finalPresharedKey)) {
            return Result.failure(IllegalArgumentException("PresharedKey 格式无效（应为 32 字节 Base64 密钥）"))
        }

        val finalEndpoint = endpointRaw?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalArgumentException("缺少 [Peer] 中的 Endpoint"))
        val (host, port) = parseEndpoint(finalEndpoint)
            ?: return Result.failure(IllegalArgumentException("Endpoint 格式无效，应为 IP:端口 或 域名:端口"))

        val finalAllowedIps = if (allowedIps.isEmpty()) {
            listOf("0.0.0.0/0", "::/0")
        } else {
            allowedIps.distinct()
        }

        // Default keepalive to 25s if omitted so mobile NAT does not drop idle WireGuard sessions
        val finalKeepalive = persistentKeepalive ?: DEFAULT_KEEPALIVE

        return Result.success(
            WireGuardConfig(
                privateKey = finalPrivateKey,
                addresses = addresses.distinct(),
                dnsServers = dnsServers.distinct(),
                mtu = mtu ?: DEFAULT_MTU,
                publicKey = finalPublicKey,
                presharedKey = finalPresharedKey,
                endpointHost = host,
                endpointPort = port,
                allowedIps = finalAllowedIps,
                persistentKeepalive = finalKeepalive,
                suggestedName = suggestedName,
            ),
        )
    }

    private fun stripInlineComment(line: String): String {
        val hashIdx = line.indexOf('#')
        val semiIdx = line.indexOf(';')
        val cut = when {
            hashIdx >= 0 && semiIdx >= 0 -> minOf(hashIdx, semiIdx)
            hashIdx >= 0 -> hashIdx
            semiIdx >= 0 -> semiIdx
            else -> -1
        }
        return if (cut >= 0) line.substring(0, cut) else line
    }

    private fun splitCsv(value: String): List<String> =
        value.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun normalizeCidr(raw: String): String {
        if (raw.contains('/')) return raw
        return if (raw.contains(':')) "$raw/128" else "$raw/32"
    }

    private fun parseEndpoint(raw: String): Pair<String, Int>? {
        val trimmed = raw.trim()
        val host: String
        val portStr: String
        if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx < 0 || closeIdx + 2 >= trimmed.length || trimmed[closeIdx + 1] != ':') {
                return null
            }
            host = trimmed.substring(1, closeIdx).trim()
            portStr = trimmed.substring(closeIdx + 2).trim()
        } else {
            val lastColon = trimmed.lastIndexOf(':')
            if (lastColon <= 0 || lastColon == trimmed.lastIndex) return null
            host = trimmed.substring(0, lastColon).trim()
            portStr = trimmed.substring(lastColon + 1).trim()
            if (host.contains(':')) return null
        }

        val port = portStr.toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return host to port
    }

    private fun isValidWireGuardKey(key: String): Boolean {
        return try {
            val decoded = Base64.getDecoder().decode(key)
            decoded.size == 32
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
