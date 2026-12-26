package com.zvpn.app.core

import com.zvpn.app.model.ParsedNodeConfig
import com.zvpn.app.model.ProxyMode
import com.zvpn.app.model.WireGuardConfig
import org.json.JSONArray
import org.json.JSONObject

object SingBoxConfigBuilder {

    const val INTRANET_TUNNEL_CIDR = "10.66.66.0/24"
    const val TAG_PROXY = "proxy-out"
    private const val TAG_DIRECT = "direct"
    private const val CN_DNS_SERVER = "223.5.5.5"
    private const val FALLBACK_REMOTE_DNS = "1.1.1.1"
    private const val DEFAULT_OUTBOUND_MTU = 1400

    /** Backward-compatible overload for WireGuard configs. */
    fun build(
        wg: WireGuardConfig,
        mode: ProxyMode,
        geositeCnPath: String,
        geoipCnPath: String,
    ): String = build(
        node = ParsedNodeConfig.WireGuard(wg),
        mode = mode,
        geositeCnPath = geositeCnPath,
        geoipCnPath = geoipCnPath,
    )

    fun build(
        node: ParsedNodeConfig,
        mode: ProxyMode,
        geositeCnPath: String,
        geoipCnPath: String,
    ): String {
        val root = JSONObject()

        // 1. Log
        root.put(
            "log",
            JSONObject()
                .put("level", "warn")
                .put("timestamp", true),
        )

        val wg = (node as? ParsedNodeConfig.WireGuard)?.config
        val hasIpv6 = wg?.hasIpv6Address == true
        val tunMtu = wg?.mtu ?: DEFAULT_OUTBOUND_MTU
        val endpointHost = node.serverHost
        val endpointIpKind = classifyHost(endpointHost)
        val dnsStrategy = if (hasIpv6) "prefer_ipv4" else "ipv4_only"

        // 2. DNS
        val dnsServers = JSONArray()
        dnsServers.put(
            JSONObject()
                .put("tag", "dns-local")
                .put("type", "local"),
        )
        if (mode == ProxyMode.SMART) {
            dnsServers.put(
                JSONObject()
                    .put("tag", "dns-cn")
                    .put("type", "udp")
                    .put("server", CN_DNS_SERVER),
            )
        }

        val remoteDnsObj = if (wg != null) {
            // WireGuard supports native UDP and may point to VPS-internal DNS like 10.66.66.1
            JSONObject()
                .put("tag", "dns-remote")
                .put("type", "udp")
                .put("server", selectRemoteDns(wg))
                .put("detour", TAG_PROXY)
        } else {
            // For VLESS/Trojan/SS/Hysteria2, DoH over TCP works reliably even when node UDP relay is limited
            JSONObject()
                .put("tag", "dns-remote")
                .put("type", "https")
                .put("server", FALLBACK_REMOTE_DNS)
                .put("detour", TAG_PROXY)
        }
        dnsServers.put(remoteDnsObj)

        val dnsRules = JSONArray()
        if (endpointIpKind == HostKind.DOMAIN) {
            dnsRules.put(
                JSONObject()
                    .put("domain", JSONArray().put(endpointHost))
                    .put("server", "dns-local"),
            )
        }
        if (mode == ProxyMode.SMART) {
            dnsRules.put(
                JSONObject()
                    .put("rule_set", "geosite-cn")
                    .put("server", "dns-cn"),
            )
        }

        val dnsObj = JSONObject()
            .put("servers", dnsServers)
            .put("final", "dns-remote")
            .put("strategy", dnsStrategy)
        if (dnsRules.length() > 0) {
            dnsObj.put("rules", dnsRules)
        }
        root.put("dns", dnsObj)

        // 3. Inbounds (TUN)
        val tunAddresses = JSONArray().put("172.19.0.1/30")
        if (hasIpv6) {
            tunAddresses.put("fdfe:dcba:9876::1/126")
        }

        // Exclude common LAN subnets & VPS public IP directly at TUN route level.
        // Deliberately do NOT exclude 172.16.0.0/12 (overlaps TUN DNS 172.19.0.2)
        // and do NOT exclude 10.0.0.0/8 (so 10.66.66.0/24 reaches tunnel while other 10.x goes direct via ip_is_private).
        val tunExcludes = JSONArray()
            .put("192.168.0.0/16")
            .put("169.254.0.0/16")
            .put("224.0.0.0/4")
            .put("255.255.255.255/32")
        if (hasIpv6) {
            tunExcludes.put("fe80::/10")
            tunExcludes.put("ff00::/8")
        }
        when (endpointIpKind) {
            HostKind.IPV4 -> tunExcludes.put("$endpointHost/32")
            HostKind.IPV6 -> if (hasIpv6) tunExcludes.put("$endpointHost/128")
            HostKind.DOMAIN -> Unit
        }

        val tunInbound = JSONObject()
            .put("type", "tun")
            .put("tag", "tun-in")
            .put("address", tunAddresses)
            .put("mtu", tunMtu)
            .put("auto_route", true)
            .put("strict_route", true)
            .put("stack", "gvisor")
            .put("route_exclude_address", tunExcludes)

        root.put("inbounds", JSONArray().put(tunInbound))

        // 4 & 5. Endpoints (WireGuard) / Outbounds (Direct + Universal Protocols)
        val outbounds = JSONArray().put(
            JSONObject()
                .put("type", "direct")
                .put("tag", TAG_DIRECT),
        )

        when (node) {
            is ParsedNodeConfig.WireGuard -> {
                val effectiveAllowedIps = buildList {
                    addAll(node.config.allowedIps)
                    val coversAllV4 = any { it == "0.0.0.0/0" }
                    if (!coversAllV4 && none { it == INTRANET_TUNNEL_CIDR }) {
                        add(INTRANET_TUNNEL_CIDR)
                    }
                }
                val peerObj = JSONObject()
                    .put("address", node.config.endpointHost)
                    .put("port", node.config.endpointPort)
                    .put("public_key", node.config.publicKey)
                    .put("allowed_ips", JSONArray(effectiveAllowedIps))
                    .put("persistent_keepalive_interval", node.config.persistentKeepalive)
                if (!node.config.presharedKey.isNullOrBlank()) {
                    peerObj.put("pre_shared_key", node.config.presharedKey)
                }

                val wgEndpoint = JSONObject()
                    .put("type", "wireguard")
                    .put("tag", TAG_PROXY)
                    .put("system", false)
                    .put("mtu", node.config.mtu)
                    .put("address", JSONArray(node.config.addresses))
                    .put("private_key", node.config.privateKey)
                    .put("peers", JSONArray().put(peerObj))

                root.put("endpoints", JSONArray().put(wgEndpoint))
            }

            is ParsedNodeConfig.Outbound -> {
                val cloned = JSONObject(node.outboundJson.toString()).put("tag", TAG_PROXY)
                outbounds.put(cloned)
            }
        }
        root.put("outbounds", outbounds)

        // 6. Route
        val routeRules = JSONArray()
        routeRules.put(JSONObject().put("action", "sniff"))
        routeRules.put(
            JSONObject()
                .put("protocol", "dns")
                .put("action", "hijack-dns"),
        )

        // Anti-loop: always bypass VPS/proxy server itself
        when (endpointIpKind) {
            HostKind.IPV4 -> routeRules.put(
                JSONObject()
                    .put("ip_cidr", JSONArray().put("$endpointHost/32"))
                    .put("outbound", TAG_DIRECT),
            )

            HostKind.IPV6 -> routeRules.put(
                JSONObject()
                    .put("ip_cidr", JSONArray().put("$endpointHost/128"))
                    .put("outbound", TAG_DIRECT),
            )

            HostKind.DOMAIN -> routeRules.put(
                JSONObject()
                    .put("domain", JSONArray().put(endpointHost))
                    .put("outbound", TAG_DIRECT),
            )
        }

        // Preserve 10.66.66.0/24 intranet reachable through tunnel (MUST come before ip_is_private!)
        routeRules.put(
            JSONObject()
                .put("ip_cidr", JSONArray().put(INTRANET_TUNNEL_CIDR))
                .put("outbound", TAG_PROXY),
        )

        // Always allow local LAN / private IPs direct
        routeRules.put(
            JSONObject()
                .put("ip_is_private", true)
                .put("outbound", TAG_DIRECT),
        )

        val routeObj = JSONObject()
            .put("auto_detect_interface", true)
            .put("default_domain_resolver", "dns-local")
            .put("final", TAG_PROXY)

        if (mode == ProxyMode.SMART) {
            val ruleSets = JSONArray()
                .put(
                    JSONObject()
                        .put("tag", "geosite-cn")
                        .put("type", "local")
                        .put("format", "binary")
                        .put("path", geositeCnPath),
                )
                .put(
                    JSONObject()
                        .put("tag", "geoip-cn")
                        .put("type", "local")
                        .put("format", "binary")
                        .put("path", geoipCnPath),
                )
            routeObj.put("rule_set", ruleSets)

            routeRules.put(
                JSONObject()
                    .put("rule_set", JSONArray().put("geosite-cn").put("geoip-cn"))
                    .put("outbound", TAG_DIRECT),
            )
        }

        routeObj.put("rules", routeRules)
        root.put("route", routeObj)

        return root.toString(2)
    }

    private fun selectRemoteDns(wg: WireGuardConfig): String {
        val ipv4Dns = wg.dnsServers.firstOrNull { classifyHost(it) == HostKind.IPV4 }
        if (ipv4Dns != null) return ipv4Dns

        if (wg.hasIpv6Address) {
            val ipv6Dns = wg.dnsServers.firstOrNull { classifyHost(it) == HostKind.IPV6 }
            if (ipv6Dns != null) return ipv6Dns
        }
        return FALLBACK_REMOTE_DNS
    }

    internal enum class HostKind { IPV4, IPV6, DOMAIN }

    internal fun classifyHost(raw: String): HostKind {
        val host = raw.trim().removePrefix("[").removeSuffix("]")
        if (isIpv4Literal(host)) return HostKind.IPV4
        if (host.contains(':') && host.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.' }) {
            return HostKind.IPV6
        }
        return HostKind.DOMAIN
    }

    private fun isIpv4Literal(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } &&
                (part.toIntOrNull() ?: -1) in 0..255
        }
    }
}
