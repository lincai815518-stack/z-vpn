package com.zvpn.app.core

import com.zvpn.app.model.ProxyMode
import com.zvpn.app.model.WireGuardConfig
import org.json.JSONArray
import org.json.JSONObject

object SingBoxConfigBuilder {

    const val INTRANET_TUNNEL_CIDR = "10.66.66.0/24"
    private const val CN_DNS_SERVER = "223.5.5.5"
    private const val FALLBACK_REMOTE_DNS = "1.1.1.1"
    private const val TAG_WG = "wg-out"
    private const val TAG_DIRECT = "direct"

    fun build(
        wg: WireGuardConfig,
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

        val endpointIpKind = classifyHost(wg.endpointHost)
        val remoteDnsServer = selectRemoteDns(wg)
        val dnsStrategy = if (wg.hasIpv6Address) "prefer_ipv4" else "ipv4_only"

        // 2. DNS (Smart split: CN domains -> fast direct AliDNS, overseas -> remote DNS over wg-out;
        //    Global mode: all domains -> remote DNS over wg-out; endpoint domain -> local DNS for anti-loop)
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
        dnsServers.put(
            JSONObject()
                .put("tag", "dns-remote")
                .put("type", "udp")
                .put("server", remoteDnsServer)
                .put("detour", TAG_WG),
        )

        val dnsRules = JSONArray()
        if (endpointIpKind == HostKind.DOMAIN) {
            dnsRules.put(
                JSONObject()
                    .put("domain", JSONArray().put(wg.endpointHost))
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
        if (wg.hasIpv6Address) {
            tunAddresses.put("fdfe:dcba:9876::1/126")
        }

        // Exclude common LAN subnets & VPS public IP directly at TUN route level.
        // Deliberately do NOT exclude 172.16.0.0/12 (overlaps TUN DNS 172.19.0.2)
        // and do NOT exclude 10.0.0.0/8 (so 10.66.66.0/24 reaches WireGuard while other 10.x goes direct via ip_is_private).
        val tunExcludes = JSONArray()
            .put("192.168.0.0/16")
            .put("169.254.0.0/16")
            .put("224.0.0.0/4")
            .put("255.255.255.255/32")
        if (wg.hasIpv6Address) {
            tunExcludes.put("fe80::/10")
            tunExcludes.put("ff00::/8")
        }
        when (endpointIpKind) {
            HostKind.IPV4 -> tunExcludes.put("${wg.endpointHost}/32")
            HostKind.IPV6 -> if (wg.hasIpv6Address) tunExcludes.put("${wg.endpointHost}/128")
            HostKind.DOMAIN -> Unit
        }

        val tunInbound = JSONObject()
            .put("type", "tun")
            .put("tag", "tun-in")
            .put("address", tunAddresses)
            .put("mtu", wg.mtu)
            .put("auto_route", true)
            .put("strict_route", true)
            .put("stack", "gvisor")
            .put("route_exclude_address", tunExcludes)

        root.put("inbounds", JSONArray().put(tunInbound))

        // 4. Endpoints (WireGuard)
        val effectiveAllowedIps = buildList {
            addAll(wg.allowedIps)
            val coversAllV4 = any { it == "0.0.0.0/0" }
            if (!coversAllV4 && none { it == INTRANET_TUNNEL_CIDR }) {
                add(INTRANET_TUNNEL_CIDR)
            }
        }

        val peerObj = JSONObject()
            .put("address", wg.endpointHost)
            .put("port", wg.endpointPort)
            .put("public_key", wg.publicKey)
            .put("allowed_ips", JSONArray(effectiveAllowedIps))
            .put("persistent_keepalive_interval", wg.persistentKeepalive)
        if (!wg.presharedKey.isNullOrBlank()) {
            peerObj.put("pre_shared_key", wg.presharedKey)
        }

        val wgEndpoint = JSONObject()
            .put("type", "wireguard")
            .put("tag", TAG_WG)
            .put("system", false)
            .put("mtu", wg.mtu)
            .put("address", JSONArray(wg.addresses))
            .put("private_key", wg.privateKey)
            .put("peers", JSONArray().put(peerObj))

        root.put("endpoints", JSONArray().put(wgEndpoint))

        // 5. Outbounds
        root.put(
            "outbounds",
            JSONArray().put(
                JSONObject()
                    .put("type", "direct")
                    .put("tag", TAG_DIRECT),
            ),
        )

        // 6. Route
        val routeRules = JSONArray()
        // Protocol sniffing & DNS hijack
        routeRules.put(JSONObject().put("action", "sniff"))
        routeRules.put(
            JSONObject()
                .put("protocol", "dns")
                .put("action", "hijack-dns"),
        )

        // Anti-loop: always bypass VPS endpoint itself
        when (endpointIpKind) {
            HostKind.IPV4 -> routeRules.put(
                JSONObject()
                    .put("ip_cidr", JSONArray().put("${wg.endpointHost}/32"))
                    .put("outbound", TAG_DIRECT),
            )

            HostKind.IPV6 -> routeRules.put(
                JSONObject()
                    .put("ip_cidr", JSONArray().put("${wg.endpointHost}/128"))
                    .put("outbound", TAG_DIRECT),
            )

            HostKind.DOMAIN -> routeRules.put(
                JSONObject()
                    .put("domain", JSONArray().put(wg.endpointHost))
                    .put("outbound", TAG_DIRECT),
            )
        }

        // Preserve 10.66.66.0/24 intranet reachable through WireGuard tunnel (MUST come before ip_is_private!)
        routeRules.put(
            JSONObject()
                .put("ip_cidr", JSONArray().put(INTRANET_TUNNEL_CIDR))
                .put("outbound", TAG_WG),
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
            .put("final", TAG_WG)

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
        // Prefer an IPv4 DNS from the user's .conf (including VPS intranet DNS like 10.66.66.1),
        // or IPv6 DNS only if the WireGuard tunnel itself has an IPv6 address.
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
