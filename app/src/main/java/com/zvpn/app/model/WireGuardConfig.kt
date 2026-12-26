package com.zvpn.app.model

data class WireGuardConfig(
    val privateKey: String,
    val addresses: List<String>,
    val dnsServers: List<String>,
    val mtu: Int,
    val publicKey: String,
    val presharedKey: String?,
    val endpointHost: String,
    val endpointPort: Int,
    val allowedIps: List<String>,
    val persistentKeepalive: Int,
    val suggestedName: String? = null,
) {
    val endpointDisplay: String
        get() = if (endpointHost.contains(":") && !endpointHost.startsWith("[")) {
            "[$endpointHost]:$endpointPort"
        } else {
            "$endpointHost:$endpointPort"
        }

    val hasIpv6Address: Boolean
        get() = addresses.any { it.contains(":") }
}
