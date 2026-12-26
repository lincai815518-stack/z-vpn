package com.zvpn.app.core

import com.zvpn.app.model.NodeProtocol
import com.zvpn.app.model.ParsedNodeConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

object ProxyLinkParser {

    fun parse(rawInput: String): Result<ParsedNodeConfig.Outbound> {
        val link = rawInput.trim()
        if (link.isEmpty()) {
            return Result.failure(IllegalArgumentException("节点链接为空，请粘贴分享链接"))
        }
        val scheme = link.substringBefore("://", "").lowercase()
        return when (scheme) {
            "vless" -> parseVless(link)
            "trojan" -> parseTrojan(link)
            "ss" -> parseShadowsocks(link)
            "hysteria2", "hy2" -> parseHysteria2(link)
            else -> Result.failure(
                IllegalArgumentException("暂不支持该链接格式，支持 vless://、trojan://、ss://、hysteria2://"),
            )
        }
    }

    private fun parseVless(link: String): Result<ParsedNodeConfig.Outbound> {
        val parts = parseStandardUri(link)
            ?: return Result.failure(IllegalArgumentException("VLESS 链接格式无效"))
        val uuid = parts.userInfo.ifBlank {
            return Result.failure(IllegalArgumentException("VLESS 链接缺少用户 UUID"))
        }
        val params = parts.params
        val outbound = JSONObject()
            .put("type", "vless")
            .put("tag", SingBoxConfigBuilder.TAG_PROXY)
            .put("server", parts.host)
            .put("server_port", parts.port)
            .put("uuid", uuid)
            .put("packet_encoding", "xudp")

        val flow = params["flow"].orEmpty().trim()
        if (flow.isNotEmpty()) {
            outbound.put("flow", flow)
        }

        val security = params["security"]?.lowercase().orEmpty()
        if (security == "tls" || security == "reality") {
            val tls = buildTlsObject(
                defaultServerName = parts.host,
                params = params,
                isReality = security == "reality",
            ).getOrElse { return Result.failure(it) }
            outbound.put("tls", tls)
        }

        buildTransportObject(params)?.let { outbound.put("transport", it) }

        return Result.success(
            ParsedNodeConfig.Outbound(
                protocol = NodeProtocol.VLESS,
                serverHost = parts.host,
                serverPort = parts.port,
                suggestedName = parts.fragment,
                outboundJson = outbound,
            ),
        )
    }

    private fun parseTrojan(link: String): Result<ParsedNodeConfig.Outbound> {
        val parts = parseStandardUri(link)
            ?: return Result.failure(IllegalArgumentException("Trojan 链接格式无效"))
        val password = parts.userInfo.ifBlank {
            return Result.failure(IllegalArgumentException("Trojan 链接缺少密码"))
        }
        val params = parts.params
        val outbound = JSONObject()
            .put("type", "trojan")
            .put("tag", SingBoxConfigBuilder.TAG_PROXY)
            .put("server", parts.host)
            .put("server_port", parts.port)
            .put("password", password)

        val security = params["security"]?.lowercase().orEmpty()
        if (security != "none") {
            val tls = buildTlsObject(
                defaultServerName = parts.host,
                params = params,
                isReality = security == "reality",
            ).getOrElse { return Result.failure(it) }
            outbound.put("tls", tls)
        }

        buildTransportObject(params)?.let { outbound.put("transport", it) }

        return Result.success(
            ParsedNodeConfig.Outbound(
                protocol = NodeProtocol.TROJAN,
                serverHost = parts.host,
                serverPort = parts.port,
                suggestedName = parts.fragment,
                outboundJson = outbound,
            ),
        )
    }

    private fun parseShadowsocks(link: String): Result<ParsedNodeConfig.Outbound> {
        val withoutScheme = link.substringAfter("://")
        val fragmentRaw = withoutScheme.substringAfter("#", "")
        val fragment = urlDecode(fragmentRaw).takeIf { it.isNotBlank() }
        val mainPart = withoutScheme.substringBefore("#").substringBefore("?")

        val method: String
        val password: String
        val host: String
        val port: Int

        if (mainPart.contains("@")) {
            // SIP002 format: ss://BASE64(method:password)@host:port or method:password@host:port
            val userPart = mainPart.substringBeforeLast("@")
            val hostPortPart = mainPart.substringAfterLast("@").substringBefore("/")
            val decodedUser = if (userPart.contains(":")) {
                urlDecode(userPart)
            } else {
                decodeBase64Flexible(userPart)
                    ?: return Result.failure(IllegalArgumentException("Shadowsocks 密钥 Base64 解码失败"))
            }
            val colonIdx = decodedUser.indexOf(':')
            if (colonIdx <= 0) {
                return Result.failure(IllegalArgumentException("Shadowsocks 缺少加密方式或密码"))
            }
            method = decodedUser.substring(0, colonIdx).trim()
            password = decodedUser.substring(colonIdx + 1)
            val hp = parseHostPort(hostPortPart)
                ?: return Result.failure(IllegalArgumentException("Shadowsocks 服务器地址或端口无效"))
            host = hp.first
            port = hp.second
        } else {
            // Legacy format: ss://BASE64(method:password@host:port)
            val decoded = decodeBase64Flexible(mainPart)
                ?: return Result.failure(IllegalArgumentException("Shadowsocks 链接 Base64 解码失败"))
            val atIdx = decoded.lastIndexOf('@')
            if (atIdx <= 0) {
                return Result.failure(IllegalArgumentException("Shadowsocks 链接格式无效"))
            }
            val userPart = decoded.substring(0, atIdx)
            val hostPortPart = decoded.substring(atIdx + 1)
            val colonIdx = userPart.indexOf(':')
            if (colonIdx <= 0) {
                return Result.failure(IllegalArgumentException("Shadowsocks 缺少加密方式或密码"))
            }
            method = userPart.substring(0, colonIdx).trim()
            password = userPart.substring(colonIdx + 1)
            val hp = parseHostPort(hostPortPart)
                ?: return Result.failure(IllegalArgumentException("Shadowsocks 服务器地址或端口无效"))
            host = hp.first
            port = hp.second
        }

        if (method.isEmpty() || password.isEmpty()) {
            return Result.failure(IllegalArgumentException("Shadowsocks 加密方式或密码不能为空"))
        }

        val outbound = JSONObject()
            .put("type", "shadowsocks")
            .put("tag", SingBoxConfigBuilder.TAG_PROXY)
            .put("server", host)
            .put("server_port", port)
            .put("method", method)
            .put("password", password)

        return Result.success(
            ParsedNodeConfig.Outbound(
                protocol = NodeProtocol.SHADOWSOCKS,
                serverHost = host,
                serverPort = port,
                suggestedName = fragment,
                outboundJson = outbound,
            ),
        )
    }

    private fun parseHysteria2(link: String): Result<ParsedNodeConfig.Outbound> {
        val parts = parseStandardUri(link)
            ?: return Result.failure(IllegalArgumentException("Hysteria2 链接格式无效"))
        val password = parts.userInfo.ifBlank {
            return Result.failure(IllegalArgumentException("Hysteria2 链接缺少认证密码"))
        }
        val params = parts.params
        val outbound = JSONObject()
            .put("type", "hysteria2")
            .put("tag", SingBoxConfigBuilder.TAG_PROXY)
            .put("server", parts.host)
            .put("server_port", parts.port)
            .put("password", password)

        val obfsType = params["obfs"].orEmpty().trim()
        val obfsPass = params["obfs-password"].orEmpty().trim()
        if (obfsType.equals("salamander", ignoreCase = true) && obfsPass.isNotEmpty()) {
            outbound.put(
                "obfs",
                JSONObject()
                    .put("type", "salamander")
                    .put("password", obfsPass),
            )
        }

        val sni = params["sni"]?.takeIf { it.isNotBlank() } ?: parts.host
        val insecure = isTruthy(params["insecure"]) || isTruthy(params["allowInsecure"])
        val tls = JSONObject()
            .put("enabled", true)
            .put("server_name", sni)
            .put("insecure", insecure)

        val alpnList = params["alpn"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
        if (!alpnList.isNullOrEmpty()) {
            tls.put("alpn", JSONArray(alpnList))
        }
        outbound.put("tls", tls)

        return Result.success(
            ParsedNodeConfig.Outbound(
                protocol = NodeProtocol.HYSTERIA2,
                serverHost = parts.host,
                serverPort = parts.port,
                suggestedName = parts.fragment,
                outboundJson = outbound,
            ),
        )
    }

    private fun buildTlsObject(
        defaultServerName: String,
        params: Map<String, String>,
        isReality: Boolean,
    ): Result<JSONObject> {
        val sni = params["sni"]?.takeIf { it.isNotBlank() }
            ?: params["peer"]?.takeIf { it.isNotBlank() }
            ?: defaultServerName
        val tls = JSONObject()
            .put("enabled", true)
            .put("server_name", sni)

        if (isTruthy(params["allowInsecure"]) || isTruthy(params["insecure"])) {
            tls.put("insecure", true)
        }

        val alpnList = params["alpn"]?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
        if (!alpnList.isNullOrEmpty()) {
            tls.put("alpn", JSONArray(alpnList))
        }

        val fp = params["fp"]?.takeIf { it.isNotBlank() }
        if (isReality) {
            val pbk = params["pbk"]?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalArgumentException("Reality 链接缺少 pbk（公钥）参数"))
            val sid = params["sid"].orEmpty()
            tls.put(
                "utls",
                JSONObject()
                    .put("enabled", true)
                    .put("fingerprint", fp ?: "chrome"),
            )
            val reality = JSONObject()
                .put("enabled", true)
                .put("public_key", pbk)
            if (sid.isNotBlank()) {
                reality.put("short_id", sid)
            }
            tls.put("reality", reality)
        } else if (fp != null) {
            tls.put(
                "utls",
                JSONObject()
                    .put("enabled", true)
                    .put("fingerprint", fp),
            )
        }

        return Result.success(tls)
    }

    private fun buildTransportObject(params: Map<String, String>): JSONObject? {
        val type = params["type"]?.lowercase()?.trim().orEmpty()
        val path = params["path"]?.takeIf { it.isNotBlank() } ?: "/"
        val host = params["host"]?.takeIf { it.isNotBlank() }

        return when (type) {
            "ws" -> JSONObject().apply {
                put("type", "ws")
                put("path", path)
                if (host != null) {
                    put("headers", JSONObject().put("Host", host))
                }
            }

            "grpc" -> JSONObject().apply {
                put("type", "grpc")
                val svc = params["serviceName"]?.takeIf { it.isNotBlank() }
                    ?: params["service_name"]?.takeIf { it.isNotBlank() }
                    ?: ""
                if (svc.isNotEmpty()) {
                    put("service_name", svc)
                }
            }

            "httpupgrade" -> JSONObject().apply {
                put("type", "httpupgrade")
                put("path", path)
                if (host != null) {
                    put("host", host)
                }
            }

            "http", "h2" -> JSONObject().apply {
                put("type", "http")
                put("path", path)
                if (host != null) {
                    put("host", JSONArray().put(host))
                }
            }

            else -> null
        }
    }

    private data class UriParts(
        val userInfo: String,
        val host: String,
        val port: Int,
        val params: Map<String, String>,
        val fragment: String?,
    )

    private fun parseStandardUri(link: String): UriParts? {
        val afterScheme = link.substringAfter("://", "")
        if (afterScheme.isEmpty()) return null

        val fragmentRaw = afterScheme.substringAfter("#", "")
        val fragment = urlDecode(fragmentRaw).takeIf { it.isNotBlank() }
        val withoutFragment = afterScheme.substringBefore("#")

        val queryRaw = withoutFragment.substringAfter("?", "")
        val authorityAndPath = withoutFragment.substringBefore("?")
        val authority = authorityAndPath.substringBefore("/")

        val atIdx = authority.lastIndexOf('@')
        if (atIdx <= 0) return null

        val userInfo = urlDecode(authority.substring(0, atIdx))
        val hostPortRaw = authority.substring(atIdx + 1)
        val hp = parseHostPort(hostPortRaw) ?: return null

        val params = mutableMapOf<String, String>()
        if (queryRaw.isNotEmpty()) {
            for (pair in queryRaw.split('&')) {
                if (pair.isBlank()) continue
                val eqIdx = pair.indexOf('=')
                if (eqIdx > 0) {
                    val k = urlDecode(pair.substring(0, eqIdx))
                    val v = urlDecode(pair.substring(eqIdx + 1))
                    params[k] = v
                }
            }
        }

        return UriParts(
            userInfo = userInfo,
            host = hp.first,
            port = hp.second,
            params = params,
            fragment = fragment,
        )
    }

    private fun parseHostPort(raw: String): Pair<String, Int>? {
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

    private fun urlDecode(value: String): String {
        if (value.isEmpty()) return ""
        return try {
            URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            value
        }
    }

    private fun decodeBase64Flexible(raw: String): String? {
        val cleaned = raw.trim().replace('-', '+').replace('_', '/')
        val pad = (4 - cleaned.length % 4) % 4
        val padded = cleaned + "=".repeat(pad)
        return try {
            String(Base64.getDecoder().decode(padded), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    private fun isTruthy(value: String?): Boolean {
        val v = value?.trim()?.lowercase() ?: return false
        return v == "1" || v == "true" || v == "yes"
    }
}

object NodeParser {
    fun parseWireGuard(rawConf: String): Result<ParsedNodeConfig.WireGuard> =
        WireGuardParser.parse(rawConf).map { ParsedNodeConfig.WireGuard(it) }

    fun parseShareLink(rawLink: String): Result<ParsedNodeConfig.Outbound> =
        ProxyLinkParser.parse(rawLink)

    fun parseAuto(raw: String): Result<ParsedNodeConfig> {
        val trimmed = raw.trim()
        val lower = trimmed.lowercase()
        return if (
            lower.startsWith("vless://") ||
            lower.startsWith("trojan://") ||
            lower.startsWith("ss://") ||
            lower.startsWith("hysteria2://") ||
            lower.startsWith("hy2://")
        ) {
            ProxyLinkParser.parse(trimmed)
        } else {
            parseWireGuard(trimmed)
        }
    }
}
