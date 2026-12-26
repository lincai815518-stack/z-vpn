package com.zvpn.app.data

import android.content.Context
import android.content.SharedPreferences
import com.zvpn.app.core.NodeParser
import com.zvpn.app.model.NodeProtocol
import com.zvpn.app.model.ParsedNodeConfig
import com.zvpn.app.model.ProxyMode
import com.zvpn.app.model.ProxyNode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AppProfileState(
    val nodes: List<ProxyNode>,
    val selectedNodeId: String?,
    val proxyMode: ProxyMode,
) {
    val selectedNode: ProxyNode?
        get() = nodes.firstOrNull { it.id == selectedNodeId } ?: nodes.firstOrNull()

    val isConfigured: Boolean
        get() = selectedNode != null
}

/**
 * Pure serialization & v1.0.0 -> v1.1.0 migration engine (kept Android-free for direct JVM unit testing).
 */
object NodeStorageCodec {
    fun encodeNodes(nodes: List<ProxyNode>): String {
        val arr = JSONArray()
        for (node in nodes) {
            arr.put(
                JSONObject()
                    .put("id", node.id)
                    .put("name", node.name)
                    .put("protocol", node.protocol.key)
                    .put("rawContent", node.rawContent)
                    .put("serverHost", node.serverHost)
                    .put("serverPort", node.serverPort)
                    .put("createdAtMs", node.createdAtMs),
            )
        }
        return arr.toString()
    }

    fun decodeNodes(json: String?): List<ProxyNode> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val rawContent = obj.optString("rawContent", "")
                    if (rawContent.isBlank()) continue
                    add(
                        ProxyNode(
                            id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                            name = obj.optString("name").ifBlank { ConfigRepository.DEFAULT_NODE_NAME },
                            protocol = NodeProtocol.fromKey(obj.optString("protocol")),
                            rawContent = rawContent,
                            serverHost = obj.optString("serverHost"),
                            serverPort = obj.optInt("serverPort", 0),
                            createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Migrates v1.0.0 single WireGuard node (node_name + raw_wireguard_conf) into the v1.1.0 multi-node list.
     */
    fun migrateLegacySingleNode(
        legacyName: String?,
        legacyRawConf: String?,
    ): ProxyNode? {
        val raw = legacyRawConf?.trim().orEmpty()
        if (raw.isEmpty()) return null

        val parsed = NodeParser.parseWireGuard(raw).getOrNull()
        val finalName = legacyName?.trim().orEmpty()
            .ifBlank { parsed?.suggestedName?.takeIf { it.isNotBlank() } ?: ConfigRepository.DEFAULT_NODE_NAME }

        return ProxyNode(
            id = UUID.randomUUID().toString(),
            name = finalName,
            protocol = NodeProtocol.WIREGUARD,
            rawContent = raw,
            serverHost = parsed?.serverHost.orEmpty(),
            serverPort = parsed?.serverPort ?: 0,
            createdAtMs = System.currentTimeMillis(),
        )
    }
}

class ConfigRepository(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(loadAndMigrateIfNeeded())
    val state: StateFlow<AppProfileState> = _state.asStateFlow()

    private fun loadAndMigrateIfNeeded(): AppProfileState {
        val mode = ProxyMode.fromKey(prefs.getString(KEY_PROXY_MODE, ProxyMode.SMART.key))
        var nodes = NodeStorageCodec.decodeNodes(prefs.getString(KEY_NODES_JSON, null))
        var selectedId = prefs.getString(KEY_SELECTED_NODE_ID, null)
        val migrated = prefs.getBoolean(KEY_MIGRATED_V2, false)

        if (!migrated && nodes.isEmpty()) {
            val legacyName = prefs.getString(KEY_LEGACY_NODE_NAME, null)
            val legacyConf = prefs.getString(KEY_LEGACY_RAW_CONF, null)
            val migratedNode = NodeStorageCodec.migrateLegacySingleNode(legacyName, legacyConf)
            if (migratedNode != null) {
                nodes = listOf(migratedNode)
                selectedId = migratedNode.id
                prefs.edit()
                    .putString(KEY_NODES_JSON, NodeStorageCodec.encodeNodes(nodes))
                    .putString(KEY_SELECTED_NODE_ID, selectedId)
                    .putBoolean(KEY_MIGRATED_V2, true)
                    .apply()
            } else {
                prefs.edit().putBoolean(KEY_MIGRATED_V2, true).apply()
            }
        }

        val resolvedSelectedId = if (nodes.any { it.id == selectedId }) {
            selectedId
        } else {
            nodes.firstOrNull()?.id
        }

        return AppProfileState(
            nodes = nodes,
            selectedNodeId = resolvedSelectedId,
            proxyMode = mode,
        )
    }

    fun parseNode(node: ProxyNode): Result<ParsedNodeConfig> {
        return when (node.protocol) {
            NodeProtocol.WIREGUARD -> NodeParser.parseWireGuard(node.rawContent)
            else -> NodeParser.parseShareLink(node.rawContent)
        }
    }

    fun addNode(
        customName: String,
        rawContent: String,
        isWireGuard: Boolean,
    ): Result<ProxyNode> {
        val parsed = if (isWireGuard) {
            NodeParser.parseWireGuard(rawContent)
        } else {
            NodeParser.parseShareLink(rawContent)
        }.getOrElse { return Result.failure(it) }

        val finalName = customName.trim()
            .ifBlank { parsed.suggestedName?.takeIf { it.isNotBlank() } ?: defaultNameFor(parsed) }

        val newNode = ProxyNode(
            id = UUID.randomUUID().toString(),
            name = finalName,
            protocol = parsed.protocol,
            rawContent = rawContent.trim(),
            serverHost = parsed.serverHost,
            serverPort = parsed.serverPort,
        )

        val updatedNodes = _state.value.nodes + newNode
        val updatedSelected = _state.value.selectedNodeId ?: newNode.id
        persistNodes(updatedNodes, updatedSelected)
        return Result.success(newNode)
    }

    fun updateNode(
        nodeId: String,
        customName: String,
        rawContent: String,
        isWireGuard: Boolean,
    ): Result<ProxyNode> {
        val existing = _state.value.nodes.firstOrNull { it.id == nodeId }
            ?: return Result.failure(IllegalArgumentException("未找到该节点"))

        val parsed = if (isWireGuard) {
            NodeParser.parseWireGuard(rawContent)
        } else {
            NodeParser.parseShareLink(rawContent)
        }.getOrElse { return Result.failure(it) }

        val finalName = customName.trim()
            .ifBlank { parsed.suggestedName?.takeIf { it.isNotBlank() } ?: defaultNameFor(parsed) }

        val updated = existing.copy(
            name = finalName,
            protocol = parsed.protocol,
            rawContent = rawContent.trim(),
            serverHost = parsed.serverHost,
            serverPort = parsed.serverPort,
        )

        val updatedNodes = _state.value.nodes.map { if (it.id == nodeId) updated else it }
        persistNodes(updatedNodes, _state.value.selectedNodeId)
        return Result.success(updated)
    }

    fun renameNode(nodeId: String, newName: String): Result<ProxyNode> {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("节点名称不能为空"))
        }
        var renamed: ProxyNode? = null
        val updatedNodes = _state.value.nodes.map { node ->
            if (node.id == nodeId) {
                node.copy(name = trimmed).also { renamed = it }
            } else {
                node
            }
        }
        val target = renamed ?: return Result.failure(IllegalArgumentException("未找到该节点"))
        persistNodes(updatedNodes, _state.value.selectedNodeId)
        return Result.success(target)
    }

    fun selectNode(nodeId: String): ProxyNode? {
        val target = _state.value.nodes.firstOrNull { it.id == nodeId } ?: return null
        if (_state.value.selectedNodeId != target.id) {
            prefs.edit().putString(KEY_SELECTED_NODE_ID, target.id).apply()
            _state.value = _state.value.copy(selectedNodeId = target.id)
        }
        return target
    }

    fun deleteNode(nodeId: String) {
        val remaining = _state.value.nodes.filterNot { it.id == nodeId }
        val nextSelected = if (_state.value.selectedNodeId == nodeId) {
            remaining.firstOrNull()?.id
        } else {
            _state.value.selectedNodeId
        }
        persistNodes(remaining, nextSelected)
    }

    fun setProxyMode(mode: ProxyMode) {
        if (_state.value.proxyMode == mode) return
        prefs.edit().putString(KEY_PROXY_MODE, mode.key).apply()
        _state.value = _state.value.copy(proxyMode = mode)
    }

    private fun persistNodes(nodes: List<ProxyNode>, selectedId: String?) {
        prefs.edit()
            .putString(KEY_NODES_JSON, NodeStorageCodec.encodeNodes(nodes))
            .putString(KEY_SELECTED_NODE_ID, selectedId)
            .putBoolean(KEY_MIGRATED_V2, true)
            .apply()
        _state.value = _state.value.copy(
            nodes = nodes,
            selectedNodeId = selectedId,
        )
    }

    private fun defaultNameFor(parsed: ParsedNodeConfig): String = when (parsed.protocol) {
        NodeProtocol.WIREGUARD -> DEFAULT_NODE_NAME
        else -> "${parsed.protocol.displayName} 节点"
    }

    companion object {
        private const val PREFS_NAME = "z_vpn_config"
        // v1.0.0 legacy keys (kept intact for lossless migration)
        private const val KEY_LEGACY_NODE_NAME = "node_name"
        private const val KEY_LEGACY_RAW_CONF = "raw_wireguard_conf"
        private const val KEY_PROXY_MODE = "proxy_mode"

        // v1.1.0 multi-node keys
        private const val KEY_NODES_JSON = "nodes_v2_json"
        private const val KEY_SELECTED_NODE_ID = "selected_node_id"
        private const val KEY_MIGRATED_V2 = "migrated_v2"

        const val DEFAULT_NODE_NAME = "我的 VPS"
    }
}
