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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zvpn.app.core.LatencyResult
import com.zvpn.app.core.LatencyTester
import com.zvpn.app.ui.ConfigScreen
import com.zvpn.app.ui.HomeScreen
import com.zvpn.app.ui.theme.ZTheme
import com.zvpn.app.vpn.VpnController
import com.zvpn.app.vpn.VpnStateHolder
import com.zvpn.app.vpn.VpnStatus
import kotlinx.coroutines.launch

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
            // Foreground service works even if user declines notification; proceed cleanly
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
                val profile by repo.profile.collectAsStateWithLifecycle()
                val vpnState by VpnStateHolder.state.collectAsStateWithLifecycle()
                val coroutineScope = rememberCoroutineScope()

                var showConfig by remember { mutableStateOf(false) }
                var isTestingLatency by remember { mutableStateOf(false) }
                var latencyResult by remember { mutableStateOf<LatencyResult?>(null) }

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

                // Clear stale latency badge when node endpoint changes
                LaunchedEffect(profile.parsedConfig?.endpointDisplay) {
                    latencyResult = null
                }

                if (showConfig) {
                    ConfigScreen(
                        profile = profile,
                        importedFileName = importedFileName,
                        importedConfText = importedConfText,
                        onConsumeImported = {
                            importedFileName = null
                            importedConfText = null
                        },
                        onPickConfFile = {
                            filePickerLauncher.launch(arrayOf("*/*"))
                        },
                        onSave = { nodeName, rawConf ->
                            val result = repo.saveNodeConfig(nodeName, rawConf)
                            result.fold(
                                onSuccess = {
                                    Toast.makeText(this, "配置已保存", Toast.LENGTH_SHORT).show()
                                    if (VpnStateHolder.state.value.isRunning) {
                                        VpnController.reload(this)
                                    }
                                    null
                                },
                                onFailure = { err ->
                                    err.message ?: "配置格式有误"
                                },
                            )
                        },
                        onBack = { showConfig = false },
                    )
                } else {
                    HomeScreen(
                        profile = profile,
                        vpnState = vpnState,
                        isTestingLatency = isTestingLatency,
                        latencyResult = latencyResult,
                        onToggleVpn = {
                            if (vpnState.isRunning) {
                                VpnController.stop(this)
                            } else {
                                if (!profile.isConfigured) {
                                    Toast.makeText(
                                        this,
                                        "请先粘贴或导入 WireGuard .conf 配置",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    showConfig = true
                                } else {
                                    requestNotificationPermissionIfNeeded()
                                    startVpnWithPermissionCheck()
                                }
                            }
                        },
                        onSelectMode = { mode ->
                            if (profile.proxyMode != mode) {
                                repo.setProxyMode(mode)
                                if (vpnState.isRunning) {
                                    VpnController.reload(this)
                                }
                            }
                        },
                        onOpenConfig = { showConfig = true },
                        onTestLatency = {
                            val wg = profile.parsedConfig ?: return@HomeScreen
                            if (isTestingLatency) return@HomeScreen
                            isTestingLatency = true
                            coroutineScope.launch {
                                latencyResult = LatencyTester.measure(
                                    endpointHost = wg.endpointHost,
                                    vpnConnected = vpnState.status == VpnStatus.CONNECTED,
                                )
                                isTestingLatency = false
                            }
                        },
                        onDismissError = { VpnStateHolder.clearError() },
                    )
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
