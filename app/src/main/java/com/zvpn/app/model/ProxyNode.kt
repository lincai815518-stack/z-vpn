package com.zvpn.app.model

import org.json.JSONObject

enum class NodeProtocol(
    val key: String,
    val displayName: String,
    val isUdpBased: Boolean,
) {
    WIREGUARD("wireguard", "WireGuard", true),
    VLESS("vless", "VLESS", false),
    TROJAN("trojan", "Trojan", false),
    SHADOWSOCKS("shadowsocks", "SS", false),
    HYSTERIA2("hysteria2", "Hysteria2", true);

    companion object {
        fun fromKey(key: String?): NodeProtocol =
            entries.firstOrNull { it.key == key } ?: WIREGUARD
    }
}

sealed class ParsedNodeConfig {
    abstract val protocol: NodeProtocol
    abstract val serverHost: String
    abstract val serverPort: Int
    abstract val suggestedName: String?

    data class WireGuard(
        val config: WireGuardConfig,
    ) : ParsedNodeConfig() {
        override val protocol: NodeProtocol = NodeProtocol.WIREGUARD
        override val serverHost: String = config.endpointHost
        override val serverPort: Int = config.endpointPort
        override val suggestedName: String? = config.suggestedName
    }

    data class Outbound(
        override val protocol: NodeProtocol,
        override val serverHost: String,
        override val serverPort: Int,
        override val suggestedName: String?,
        val outboundJson: JSONObject,
    ) : ParsedNodeConfig()
}

data class ProxyNode(
    val id: String,
    val name: String,
    val protocol: NodeProtocol,
    val rawContent: String,
    val serverHost: String,
    val serverPort: Int,
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    val endpointDisplay: String
        get() = if (serverHost.contains(":") && !serverHost.startsWith("[")) {
            "[$serverHost]:$serverPort"
        } else {
            "$serverHost:$serverPort"
        }
}
