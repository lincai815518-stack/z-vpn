package com.zvpn.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zvpn.app.vpn.Reachability
import com.zvpn.app.core.LatencyResult
import com.zvpn.app.data.AppProfileState
import com.zvpn.app.model.ProxyMode
import com.zvpn.app.model.ProxyNode
import com.zvpn.app.ui.theme.ZColors
import com.zvpn.app.vpn.VpnState
import com.zvpn.app.vpn.VpnStatus
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    profileState: AppProfileState,
    vpnState: VpnState,
    selectedNodeLatency: LatencyResult?,
    isTestingSelectedNode: Boolean,
    onToggleVpn: () -> Unit,
    onSelectMode: (ProxyMode) -> Unit,
    onOpenNodeList: () -> Unit,
    onDismissError: () -> Unit,
) {
    val isConnected = vpnState.status == VpnStatus.CONNECTED
    val isConnecting = vpnState.status == VpnStatus.CONNECTING
    val isSwitching = vpnState.status == VpnStatus.SWITCHING
    val isDisconnecting = vpnState.status == VpnStatus.DISCONNECTING
    val isBusy = isConnecting || isSwitching || isDisconnecting
    val isActiveVisual = isConnected && vpnState.reachability == Reachability.ONLINE

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isConnected, isSwitching, vpnState.connectedSinceMs) {
        if ((isConnected || isSwitching) && vpnState.connectedSinceMs != null) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }

    val statusAccent by animateColorAsState(
        targetValue = if (isActiveVisual) ZColors.Green else if (isBusy || (isConnected && vpnState.reachability == Reachability.CHECKING)) ZColors.Amber else ZColors.Red,
        animationSpec = tween(260),
        label = "statusAccent",
    )
    val statusSoftTint by animateColorAsState(
        targetValue = if (isActiveVisual) ZColors.GreenSoft else ZColors.RedSoft,
        animationSpec = tween(260),
        label = "statusSoftTint",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ZColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Minimalist top brand row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Z",
                fontSize = 26.sp,
                fontWeight = FontWeight.Black,
                color = ZColors.TextPrimary,
                letterSpacing = (-0.5).sp,
            )

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = statusSoftTint,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusAccent),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when (vpnState.status) {
                            VpnStatus.CONNECTED -> vpnState.reachability.label
                            VpnStatus.SWITCHING -> "切换中"
                            VpnStatus.CONNECTING -> "启动中"
                            VpnStatus.DISCONNECTING -> "关闭中"
                            VpnStatus.DISCONNECTED -> "已关闭"
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = statusAccent,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f, fill = true).height(24.dp))

        // Block 1: Top Status & Main Circular Switch
        MainPowerButton(
            status = vpnState.status,
            accentColor = statusAccent,
            softTint = statusSoftTint,
            enabled = !isBusy,
            onClick = onToggleVpn,
        )

        Spacer(modifier = Modifier.height(22.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(statusAccent),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = when (vpnState.status) {
                    VpnStatus.CONNECTED -> "已启动 / ${vpnState.reachability.label}"
                    VpnStatus.SWITCHING -> vpnState.switchingMessage ?: "正在切换节点..."
                    VpnStatus.CONNECTING -> "正在启动..."
                    VpnStatus.DISCONNECTING -> "正在关闭..."
                    VpnStatus.DISCONNECTED -> "已关闭 / 点击启动"
                },
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = statusAccent,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        val durationText = if ((isConnected || isSwitching) && vpnState.connectedSinceMs != null) {
            "已运行 ${formatDuration((nowMs - vpnState.connectedSinceMs).coerceAtLeast(0L))}"
        } else {
            "未连接"
        }
        Text(
            text = durationText,
            style = TextStyle(
                fontSize = 14.sp,
                color = ZColors.TextSecondary,
                fontFeatureSettings = "tnum",
            ),
        )

        if (!vpnState.lastError.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ZColors.RedSoft,
                border = BorderStroke(1.dp, ZColors.Red.copy(alpha = 0.25f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onDismissError),
            ) {
                Text(
                    text = vpnState.lastError,
                    fontSize = 13.sp,
                    color = ZColors.Red,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f, fill = true).height(32.dp))

        // Block 2: Mode Switcher (Smart Split vs Global)
        ModeSegmentedSwitch(
            selectedMode = profileState.proxyMode,
            isVpnActive = isActiveVisual,
            onSelectMode = onSelectMode,
        )

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = profileState.proxyMode.description,
            fontSize = 13.sp,
            color = ZColors.TextSecondary,
        )

        Spacer(modifier = Modifier.height(24.dp))

        // Block 3: Current Node Card -> Tap whole card to open Node List
        CurrentNodeCard(
            selectedNode = profileState.selectedNode,
            totalNodes = profileState.nodes.size,
            isVpnActive = isActiveVisual,
            latencyResult = selectedNodeLatency,
            isTestingLatency = isTestingSelectedNode,
            onClick = onOpenNodeList,
        )

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun MainPowerButton(
    status: VpnStatus,
    accentColor: Color,
    softTint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val isPulsing = status == VpnStatus.CONNECTED || status == VpnStatus.CONNECTING || status == VpnStatus.SWITCHING
    val infiniteTransition = rememberInfiniteTransition(label = "haloPulse")
    val haloScale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "haloScale",
    )

    Box(
        modifier = Modifier.size(212.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(204.dp)
                .scale(if (isPulsing) haloScale else 1f)
                .clip(CircleShape)
                .background(softTint),
        )

        Surface(
            modifier = Modifier
                .size(168.dp)
                .clip(CircleShape)
                .clickable(
                    enabled = enabled,
                    onClick = onClick,
                ),
            shape = CircleShape,
            color = accentColor,
            shadowElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (status == VpnStatus.CONNECTING || status == VpnStatus.SWITCHING || status == VpnStatus.DISCONNECTING) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 3.5.dp,
                        modifier = Modifier.size(44.dp),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.PowerSettingsNew,
                        contentDescription = if (status == VpnStatus.CONNECTED) "关闭代理" else "启动代理",
                        tint = Color.White,
                        modifier = Modifier.size(52.dp),
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = when (status) {
                        VpnStatus.CONNECTED -> "点击关闭"
                        VpnStatus.SWITCHING -> "切换中"
                        VpnStatus.CONNECTING -> "启动中"
                        VpnStatus.DISCONNECTING -> "关闭中"
                        VpnStatus.DISCONNECTED -> "点击启动"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
            }
        }
    }
}

@Composable
private fun ModeSegmentedSwitch(
    selectedMode: ProxyMode,
    isVpnActive: Boolean,
    onSelectMode: (ProxyMode) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(ZColors.Surface)
            .border(1.dp, ZColors.Border, RoundedCornerShape(16.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProxyMode.entries.forEach { mode ->
            val selected = mode == selectedMode
            val bgColor by animateColorAsState(
                targetValue = if (selected) ZColors.Background else Color.Transparent,
                animationSpec = tween(200),
                label = "modeBg",
            )
            val textColor by animateColorAsState(
                targetValue = if (selected) ZColors.TextPrimary else ZColors.TextSecondary,
                animationSpec = tween(200),
                label = "modeText",
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp))
                    .background(bgColor)
                    .then(
                        if (selected) {
                            Modifier.border(1.dp, ZColors.Border, RoundedCornerShape(12.dp))
                        } else {
                            Modifier
                        },
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onSelectMode(mode) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (selected) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isVpnActive) ZColors.Green else ZColors.TextPrimary),
                        )
                        Spacer(modifier = Modifier.width(7.dp))
                    }
                    Text(
                        text = mode.title,
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = textColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun CurrentNodeCard(
    selectedNode: ProxyNode?,
    totalNodes: Int,
    isVpnActive: Boolean,
    latencyResult: LatencyResult?,
    isTestingLatency: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = ZColors.Surface,
        border = BorderStroke(1.dp, ZColors.Border),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (totalNodes > 1) "当前节点（共 $totalNodes 个）" else "当前节点",
                        fontSize = 12.sp,
                        color = ZColors.TextSecondary,
                    )
                    if (selectedNode != null) {
                        ProtocolBadge(selectedNode.protocol.displayName)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (selectedNode != null) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isVpnActive) ZColors.Green else ZColors.TextPrimary),
                        )
                    }
                    Text(
                        text = selectedNode?.name ?: "尚未添加节点",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ZColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                if (selectedNode == null) {
                    Text(
                        text = "点击添加 WireGuard 或节点链接",
                        fontSize = 13.sp,
                        color = ZColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when {
                            isTestingLatency -> {
                                CircularProgressIndicator(
                                    color = ZColors.TextSecondary,
                                    strokeWidth = 1.8.dp,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = "测速中...",
                                    fontSize = 13.sp,
                                    color = ZColors.TextSecondary,
                                )
                            }

                            latencyResult != null -> {
                                val (text, color) = formatLatencyDisplay(latencyResult)
                                Text(
                                    text = text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = color,
                                )
                                Text(
                                    text = "·",
                                    fontSize = 13.sp,
                                    color = ZColors.TextMuted,
                                )
                                Text(
                                    text = selectedNode.endpointDisplay,
                                    fontSize = 12.5.sp,
                                    color = ZColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            else -> {
                                Text(
                                    text = selectedNode.endpointDisplay,
                                    fontSize = 13.sp,
                                    color = ZColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (selectedNode != null) "切换节点" else "去添加",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ZColors.TextPrimary,
                )
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "切换节点",
                    tint = ZColors.TextPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun ProtocolBadge(label: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = ZColors.Background,
        border = BorderStroke(1.dp, ZColors.Border),
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = ZColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

internal fun formatLatencyDisplay(result: LatencyResult): Pair<String, Color> = when (result) {
    is LatencyResult.Success -> {
        val color = when {
            result.delayMs < 150 -> ZColors.Green
            result.delayMs <= 300 -> ZColors.Amber
            else -> ZColors.Red
        }
        (if (result.viaProxy) "联网" else "主机") + " ${result.delayMs} ms" to color
    }

    is LatencyResult.Failure -> result.reason to ZColors.Red
}

private fun formatDuration(millis: Long): String {
    val totalSeconds = millis / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return String.format("%02d:%02d:%02d", hours, minutes, seconds)
}
