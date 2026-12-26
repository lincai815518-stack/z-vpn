package com.zvpn.app.model

enum class ProxyMode(
    val key: String,
    val title: String,
    val description: String,
) {
    SMART(
        key = "smart",
        title = "智能分流",
        description = "国内直连省流量，国外自动走 VPS",
    ),
    GLOBAL(
        key = "global",
        title = "全局模式",
        description = "所有网络全部走 VPS",
    );

    companion object {
        fun fromKey(key: String?): ProxyMode =
            entries.firstOrNull { it.key == key } ?: SMART
    }
}
