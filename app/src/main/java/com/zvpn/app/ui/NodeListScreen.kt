package com.zvpn.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.zvpn.app.core.BatteryKeepAliveHelper
import com.zvpn.app.core.LatencyResult
import com.zvpn.app.data.AppProfileState
import com.zvpn.app.model.ProxyNode
import com.zvpn.app.ui.theme.ZColors
import com.zvpn.app.vpn.VpnState
import com.zvpn.app.vpn.VpnStatus

@Composable
fun NodeListScreen(
    profileState: AppProfileState,
    vpnState: VpnState,
    latencyMap: Map<String, LatencyResult>,
    testingNodeIds: Set<String>,
    isTestingAll: Boolean,
    onSelectNode: (ProxyNode) -> Unit,
    onAddNode: () -> Unit,
    onEditNode: (ProxyNode) -> Unit,
    onRenameNode: (ProxyNode, String) -> Unit,
    onDeleteNode: (ProxyNode) -> Unit,
    onTestSingleNode: (ProxyNode) -> Unit,
    onTestAllNodes: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var renameTarget by remember { mutableStateOf<ProxyNode?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<ProxyNode?>(null) }

    var isBatteryUnrestricted by remember {
        mutableStateOf(BatteryKeepAliveHelper.isIgnoringBatteryOptimizations(context))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isBatteryUnrestricted = BatteryKeepAliveHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ZColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = ZColors.TextPrimary,
                    )
                }
                Text(
                    text = "节点列表",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ZColors.TextPrimary,
                )
            }

            Button(
                onClick = onAddNode,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ZColors.TextPrimary,
                    contentColor = Color.White,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.padding(end = 10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "添加节点",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // Action row: node count + one-tap test all
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (profileState.nodes.isEmpty()) {
                    "暂无节点"
                } else {
                    "共 ${profileState.nodes.size} 个节点 · 点击即可切换"
                },
                fontSize = 13.sp,
                color = ZColors.TextSecondary,
            )

            if (profileState.nodes.isNotEmpty()) {
                OutlinedButton(
                    onClick = onTestAllNodes,
                    enabled = !isTestingAll,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ZColors.Border),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = ZColors.Surface,
                        contentColor = ZColors.TextPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    if (isTestingAll) {
                        CircularProgressIndicator(
                            color = ZColors.TextSecondary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(13.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("测速中...", fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("全部测速", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Smooth hot-switching status banner
        if (vpnState.status == VpnStatus.SWITCHING && !vpnState.switchingMessage.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ZColors.GreenSoft,
                border = BorderStroke(1.dp, ZColors.Green.copy(alpha = 0.25f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        color = ZColors.Green,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = vpnState.switchingMessage,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = ZColors.Green,
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (profileState.nodes.isEmpty()) {
                item(key = "empty_nodes") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = ZColors.Surface,
                        border = BorderStroke(1.dp, ZColors.Border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "还没有代理节点",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = ZColors.TextPrimary,
                            )
                            Text(
                                text = "支持导入 WireGuard .conf 配置，或直接粘贴 vless://、trojan://、ss://、hysteria2:// 链接",
                                fontSize = 13.sp,
                                color = ZColors.TextSecondary,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Button(
                                onClick = onAddNode,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ZColors.TextPrimary,
                                    contentColor = Color.White,
                                ),
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("添加第一个节点", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            } else {
                items(
                    items = profileState.nodes,
                    key = { it.id },
                ) { node ->
                    val isSelected = node.id == profileState.selectedNode?.id
                    val isTesting = node.id in testingNodeIds
                    NodeItemCard(
                        node = node,
                        isSelected = isSelected,
                        isVpnRunning = vpnState.isRunning,
                        latencyResult = latencyMap[node.id],
                        isTesting = isTesting,
                        onSelect = { onSelectNode(node) },
                        onTestLatency = { onTestSingleNode(node) },
                        onEdit = { onEditNode(node) },
                        onRename = {
                            renameTarget = node
                            renameInput = node.name
                        },
                        onDelete = { deleteTarget = node },
                    )
                }
            }

            // Bottom Background Keep-Alive Card (HyperOS / Battery Unrestricted)
            item(key = "battery_keep_alive") {
                Spacer(modifier = Modifier.height(6.dp))
                BatteryKeepAliveCard(
                    isBatteryUnrestricted = isBatteryUnrestricted,
                    onOpenBatteryOptimization = {
                        BatteryKeepAliveHelper.openIgnoreBatteryOptimization(context)
                    },
                    onOpenHyperOsAutoStart = {
                        BatteryKeepAliveHelper.openHyperOsAutoStart(context)
                    },
                )
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    // Rename Node Dialog
    val currentRenameTarget = renameTarget
    if (currentRenameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = ZColors.Background,
            titleContentColor = ZColors.TextPrimary,
            textContentColor = ZColors.TextPrimary,
            title = {
                Text("重命名节点", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    placeholder = { Text("输入新的节点名称", color = ZColors.TextMuted) },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = ZColors.Surface,
                        unfocusedContainerColor = ZColors.Surface,
                        focusedBorderColor = ZColors.TextPrimary,
                        unfocusedBorderColor = ZColors.Border,
                        focusedTextColor = ZColors.TextPrimary,
                        unfocusedTextColor = ZColors.TextPrimary,
                        cursorColor = ZColors.TextPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (renameInput.isNotBlank()) {
                            onRenameNode(currentRenameTarget, renameInput.trim())
                            renameTarget = null
                        }
                    },
                ) {
                    Text("确定", color = ZColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("取消", color = ZColors.TextSecondary)
                }
            },
        )
    }

    // Delete Confirmation Dialog (extra clear warning if currently connected)
    val currentDeleteTarget = deleteTarget
    if (currentDeleteTarget != null) {
        val isDeletingActiveRunning = vpnState.isRunning &&
            (vpnState.activeNodeId == currentDeleteTarget.id || profileState.selectedNode?.id == currentDeleteTarget.id)

        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = ZColors.Background,
            titleContentColor = ZColors.TextPrimary,
            textContentColor = ZColors.TextSecondary,
            title = {
                Text("删除节点", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            },
            text = {
                Text(
                    text = if (isDeletingActiveRunning) {
                        "「${currentDeleteTarget.name}」正在连接中。删除前将先安全断开当前代理，确定删除吗？"
                    } else {
                        "确定要删除节点「${currentDeleteTarget.name}」吗？删除后无法恢复。"
                    },
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteNode(currentDeleteTarget)
                        deleteTarget = null
                    },
                ) {
                    Text(
                        text = if (isDeletingActiveRunning) "断开并删除" else "删除",
                        color = ZColors.Red,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("取消", color = ZColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
private fun NodeItemCard(
    node: ProxyNode,
    isSelected: Boolean,
    isVpnRunning: Boolean,
    latencyResult: LatencyResult?,
    isTesting: Boolean,
    onSelect: () -> Unit,
    onTestLatency: () -> Unit,
    onEdit: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val cardBg = if (isSelected) ZColors.GreenSoft else ZColors.Surface
    val cardBorder = if (isSelected) ZColors.Green.copy(alpha = 0.55f) else ZColors.Border

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onSelect),
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        border = BorderStroke(1.dp, cardBorder),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Selection indicator (WeChat green check / subtle circle)
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "已选中",
                    tint = ZColors.Green,
                    modifier = Modifier.size(20.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, ZColors.Border, CircleShape)
                        .background(ZColors.Background),
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Node info
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        text = node.name,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ZColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    ProtocolBadge(node.protocol.displayName)
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = buildString {
                        append(node.endpointDisplay)
                        if (isSelected && isVpnRunning) {
                            append(" · 使用中")
                        }
                    },
                    fontSize = 12.5.sp,
                    color = if (isSelected && isVpnRunning) ZColors.Green else ZColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Single-node latency pill (tap to measure this node)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ZColors.Background,
                border = BorderStroke(1.dp, ZColors.Border),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = !isTesting, onClick = onTestLatency),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(
                            color = ZColors.TextSecondary,
                            strokeWidth = 1.8.dp,
                            modifier = Modifier.size(14.dp),
                        )
                    } else if (latencyResult != null) {
                        val (text, color) = formatLatencyDisplay(latencyResult)
                        Text(
                            text = text,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = color,
                        )
                    } else {
                        Text(
                            text = "测速",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = ZColors.TextSecondary,
                        )
                    }
                }
            }

            // Overflow actions menu (Edit / Rename / Delete)
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "更多操作",
                        tint = ZColors.TextSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = ZColors.Background,
                ) {
                    DropdownMenuItem(
                        text = { Text("编辑配置", fontSize = 14.sp, color = ZColors.TextPrimary) },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.Edit,
                                contentDescription = null,
                                tint = ZColors.TextPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("重命名", fontSize = 14.sp, color = ZColors.TextPrimary) },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.DriveFileRenameOutline,
                                contentDescription = null,
                                tint = ZColors.TextPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("删除", fontSize = 14.sp, color = ZColors.Red) },
                        leadingIcon = {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = ZColors.Red,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BatteryKeepAliveCard(
    isBatteryUnrestricted: Boolean,
    onOpenBatteryOptimization: () -> Unit,
    onOpenHyperOsAutoStart: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = ZColors.Surface,
        border = BorderStroke(1.dp, ZColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.BatteryChargingFull,
                        contentDescription = null,
                        tint = ZColors.TextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "后台防杀设置",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ZColors.TextPrimary,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (isBatteryUnrestricted) ZColors.Green else ZColors.Red),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = if (isBatteryUnrestricted) "已开启保活" else "建议开启",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (isBatteryUnrestricted) ZColors.Green else ZColors.Red,
                    )
                }
            }

            Text(
                text = "为防止小米澎湃 OS 或系统休眠断开后台代理，请关闭本应用的省电限制（设为“无限制”）。",
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = ZColors.TextSecondary,
            )

            OutlinedButton(
                onClick = onOpenBatteryOptimization,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, ZColors.Border),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = ZColors.Background,
                    contentColor = ZColors.TextPrimary,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
            ) {
                Text(
                    text = "关闭省电限制",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (BatteryKeepAliveHelper.isXiaomiDevice()) {
                TextButton(
                    onClick = onOpenHyperOsAutoStart,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "打开小米澎湃 OS 后台自启动设置",
                        fontSize = 13.sp,
                        color = ZColors.TextSecondary,
                    )
                }
            }
        }
    }
}
