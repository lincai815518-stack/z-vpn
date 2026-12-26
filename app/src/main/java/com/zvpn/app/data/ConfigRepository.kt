package com.zvpn.app.data

import android.content.Context
import com.zvpn.app.core.WireGuardParser
import com.zvpn.app.model.ProxyMode
import com.zvpn.app.model.WireGuardConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class StoredProfile(
    val nodeName: String,
    val rawConf: String,
    val parsedConfig: WireGuardConfig?,
    val proxyMode: ProxyMode,
) {
    val isConfigured: Boolean
        get() = parsedConfig != null
}

class ConfigRepository(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _profile = MutableStateFlow(load())
    val profile: StateFlow<StoredProfile> = _profile.asStateFlow()

    private fun load(): StoredProfile {
        val nodeName = prefs.getString(KEY_NODE_NAME, DEFAULT_NODE_NAME).orEmpty()
            .ifBlank { DEFAULT_NODE_NAME }
        val rawConf = prefs.getString(KEY_RAW_CONF, "").orEmpty()
        val parsed = if (rawConf.isNotBlank()) WireGuardParser.parse(rawConf).getOrNull() else null
        val mode = ProxyMode.fromKey(prefs.getString(KEY_PROXY_MODE, ProxyMode.SMART.key))
        return StoredProfile(
            nodeName = nodeName,
            rawConf = rawConf,
            parsedConfig = parsed,
            proxyMode = mode,
        )
    }

    fun saveNodeConfig(nodeName: String, rawConf: String): Result<WireGuardConfig> {
        val parsedResult = WireGuardParser.parse(rawConf)
        val parsed = parsedResult.getOrElse { return Result.failure(it) }
        val finalName = nodeName.trim()
            .ifBlank { parsed.suggestedName?.takeIf { it.isNotBlank() } ?: DEFAULT_NODE_NAME }

        prefs.edit()
            .putString(KEY_NODE_NAME, finalName)
            .putString(KEY_RAW_CONF, rawConf.trim())
            .apply()

        _profile.value = _profile.value.copy(
            nodeName = finalName,
            rawConf = rawConf.trim(),
            parsedConfig = parsed,
        )
        return Result.success(parsed)
    }

    fun setProxyMode(mode: ProxyMode) {
        if (_profile.value.proxyMode == mode) return
        prefs.edit()
            .putString(KEY_PROXY_MODE, mode.key)
            .apply()
        _profile.value = _profile.value.copy(proxyMode = mode)
    }

    companion object {
        private const val PREFS_NAME = "z_vpn_config"
        private const val KEY_NODE_NAME = "node_name"
        private const val KEY_RAW_CONF = "raw_wireguard_conf"
        private const val KEY_PROXY_MODE = "proxy_mode"
        const val DEFAULT_NODE_NAME = "我的 VPS"
    }
}
