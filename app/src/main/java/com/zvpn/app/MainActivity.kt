package com.zvpn.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zvpn.app.core.LatencyResult
import com.zvpn.app.core.LatencyTester
import com.zvpn.app.model.ProxyNode
import com.zvpn.app.ui.HomeScreen
import com.zvpn.app.ui.NodeEditorScreen
import com.zvpn.app.ui.NodeListScreen
import com.zvpn.app.ui.theme.ZTheme
import com.zvpn.app.vpn.VpnController
import com.zvpn.app.vpn.VpnStateHolder
import com.zvpn.app.vpn.VpnStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

private sealed class ZScreen {
    data object Home : ZScreen()
    data object NodeList : ZScreen()
    data class NodeEditor(val editingNode: ProxyNode?) : ZScreen()
}

class MainActivity : ComponentActivity() {

    private var pendingStartAfterPermission: (() -> Unit)? = null

    private val vpnPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                pendingStartAfterPermission?.invoke()
            } else {
                Toast.makeText(this, "需要允许 VPN 权限才能启动代理", Toast.LENGTH_SHORT).show()
            }
            pendingStartAfterPermission = null
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            // Foreground service continues cleanly regardless of notification toggle
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(
                android.graphics.Color.WHITE,
                android.graphics.Color.WHITE,
            ),
            navigationBarStyle = SystemBarStyle.light(
                android.graphics.Color.WHITE,
                android.graphics.Color.WHITE,
            ),
        )
        super.onCreate(savedInstanceState)

        val repo = ZApplication.instance.configRepository

        setContent {
            ZTheme {
                val profileState by repo.state.collectAsStateWithLifecycle()
                val vpnState by VpnStateHolder.state.collectAsStateWithLifecycle()
                val coroutineScope = rememberCoroutineScope()

                var currentScreen by remember { mutableStateOf<ZScreen>(ZScreen.Home) }
                var latencyMap by remember { mutableStateOf<Map<String, LatencyResult>>(emptyMap()) }
                var testingNodeIds by remember { mutableStateOf<Set<String>>(emptySet()) }
                var isTestingAll by remember { mutableStateOf(false) }

                var importedFileName by remember { mutableStateOf<String?>(null) }
                var importedConfText by remember { mutableStateOf<String?>(null) }

                val filePickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument(),
                ) { uri: Uri? ->
                    if (uri != null) {
                        val content = readTextFromUri(uri)
                        if (content != null) {
                            importedFileName = queryDisplayName(uri)
                            importedConfText = content
                        } else {
                            Toast.makeText(this, "读取配置文件失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                // Handle Android back button across Home -> NodeList -> NodeEditor
                BackHandler(enabled = currentScreen != ZScreen.Home) {
                    currentScreen = when (currentScreen) {
                        is ZScreen.NodeEditor -> ZScreen.NodeList
                        ZScreen.NodeList -> ZScreen.Home
                        ZScreen.Home -> ZScreen.Home
                    }
                }

                fun testSingleNode(node: ProxyNode) {
                    if (node.id in testingNodeIds) return
                    testingNodeIds = testingNodeIds + node.id
                    coroutineScope.launch {
                        val isActiveConnected = vpnState.status == VpnStatus.CONNECTED &&
                            (vpnState.activeNodeId == node.id || profileState.selectedNode?.id == node.id)
                        val result = LatencyTester.measureNode(
                            node = node,
                            isActiveConnectedNode = isActiveConnected,
                        )
                        latencyMap = latencyMap + (node.id to result)
                        testingNodeIds = testingNodeIds - node.id
                    }
                }

                fun testAllNodes() {
                    val allNodes = profileState.nodes
                    if (allNodes.isEmpty() || isTestingAll) return
                    isTestingAll = true
                    testingNodeIds = testingNodeIds + allNodes.map { it.id }
                    coroutineScope.launch {
                        val jobs = allNodes.map { node ->
                            async {
                                val isActiveConnected = vpnState.status == VpnStatus.CONNECTED &&
                                    (vpnState.activeNodeId == node.id || profileState.selectedNode?.id == node.id)
                                val result = LatencyTester.measureNode(
                                    node = node,
                                    isActiveConnectedNode = isActiveConnected,
                                )
                                latencyMap = latencyMap + (node.id to result)
                                testingNodeIds = testingNodeIds - node.id
                            }
                        }
                        jobs.awaitAll()
                        isTestingAll = false
                    }
                }

                when (val screen = currentScreen) {
                    ZScreen.Home -> {
                        val selectedNode = profileState.selectedNode
                        HomeScreen(
                            profileState = profileState,
                            vpnState = vpnState,
                            selectedNodeLatency = selectedNode?.let { latencyMap[it.id] },
                            isTestingSelectedNode = selectedNode?.id in testingNodeIds,
                            onToggleVpn = {
                                if (vpnState.isRunning) {
                                    VpnController.stop(this)
                                } else {
                                    if (!profileState.isConfigured) {
                                        Toast.makeText(
                                            this,
                                            "请先添加一个节点配置",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        currentScreen = ZScreen.NodeEditor(editingNode = null)
                                    } else {
                                        requestNotificationPermissionIfNeeded()
                                        startVpnWithPermissionCheck()
                                    }
                                }
                            },
                            onSelectMode = { mode ->
                                if (profileState.proxyMode != mode) {
                                    repo.setProxyMode(mode)
                                    if (vpnState.isRunning) {
                                        VpnController.reload(
                                            context = this,
                                            statusMessage = "正在切换至 ${mode.title}...",
                                        )
                                    }
                                }
                            },
                            onOpenNodeList = { currentScreen = ZScreen.NodeList },
                            onDismissError = { VpnStateHolder.clearError() },
                        )
                    }

                    ZScreen.NodeList -> {
                        NodeListScreen(
                            profileState = profileState,
                            vpnState = vpnState,
                            latencyMap = latencyMap,
                            testingNodeIds = testingNodeIds,
                            isTestingAll = isTestingAll,
                            onSelectNode = { node ->
                                val wasSameNode = profileState.selectedNode?.id == node.id
                                repo.selectNode(node.id)
                                if (vpnState.isRunning && !wasSameNode) {
                                    Toast.makeText(
                                        this,
                                        "正在切换至 ${node.name}...",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    VpnController.reload(
                                        context = this,
                                        statusMessage = "正在切换至 ${node.name}...",
                                    )
                                }
                            },
                            onAddNode = { currentScreen = ZScreen.NodeEditor(editingNode = null) },
                            onEditNode = { node -> currentScreen = ZScreen.NodeEditor(editingNode = node) },
                            onRenameNode = { node, newName ->
                                repo.renameNode(node.id, newName).onSuccess {
                                    if (vpnState.isRunning && profileState.selectedNode?.id == node.id) {
                                        VpnController.refreshNotification(this)
                                    }
                                    Toast.makeText(this, "已重命名为 $newName", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onDeleteNode = { node ->
                                val isActiveRunning = vpnState.isRunning &&
                                    (vpnState.activeNodeId == node.id || profileState.selectedNode?.id == node.id)
                                if (isActiveRunning) {
                                    VpnController.stop(this)
                                }
                                repo.deleteNode(node.id)
                                latencyMap = latencyMap - node.id
                                Toast.makeText(this, "已删除 ${node.name}", Toast.LENGTH_SHORT).show()
                            },
                            onTestSingleNode = ::testSingleNode,
                            onTestAllNodes = ::testAllNodes,
                            onBack = { currentScreen = ZScreen.Home },
                        )
                    }

                    is ZScreen.NodeEditor -> {
                        NodeEditorScreen(
                            editingNode = screen.editingNode,
                            importedFileName = importedFileName,
                            importedConfText = importedConfText,
                            onConsumeImported = {
                                importedFileName = null
                                importedConfText = null
                            },
                            onPickConfFile = {
                                filePickerLauncher.launch(arrayOf("*/*"))
                            },
                            onSave = { nodeId, nodeName, rawContent, isWireGuard ->
                                val result = if (nodeId == null) {
                                    repo.addNode(
                                        customName = nodeName,
                                        rawContent = rawContent,
                                        isWireGuard = isWireGuard,
                                    )
                                } else {
                                    repo.updateNode(
                                        nodeId = nodeId,
                                        customName = nodeName,
                                        rawContent = rawContent,
                                        isWireGuard = isWireGuard,
                                    )
                                }
                                result.fold(
                                    onSuccess = { savedNode ->
                                        latencyMap = latencyMap - savedNode.id
                                        Toast.makeText(
                                            this,
                                            if (nodeId == null) "已添加节点「${savedNode.name}」" else "已保存修改",
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                        if (nodeId != null &&
                                            vpnState.isRunning &&
                                            profileState.selectedNode?.id == savedNode.id
                                        ) {
                                            VpnController.reload(
                                                context = this,
                                                statusMessage = "正在重载 ${savedNode.name}...",
                                            )
                                        }
                                        null
                                    },
                                    onFailure = { err ->
                                        err.message ?: "节点配置格式有误"
                                    },
                                )
                            },
                            onBack = { currentScreen = ZScreen.NodeList },
                        )
                    }
                }
            }
        }
    }

    private fun startVpnWithPermissionCheck() {
        val prepareIntent: Intent? = VpnService.prepare(this)
        if (prepareIntent != null) {
            pendingStartAfterPermission = { VpnController.start(this) }
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            VpnController.start(this)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun readTextFromUri(uri: Uri): String? {
        return try {
            contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        } catch (_: Exception) {
            null
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}
