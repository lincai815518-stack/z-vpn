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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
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
import com.zvpn.app.core.LatencyResult
import com.zvpn.app.data.StoredProfile
import com.zvpn.app.model.ProxyMode
import com.zvpn.app.ui.theme.ZColors
import com.zvpn.app.vpn.VpnState
import com.zvpn.app.vpn.VpnStatus
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    profile: StoredProfile,
    vpnState: VpnState,
    isTestingLatency: Boolean,
    latencyResult: LatencyResult?,
    onToggleVpn: () -> Unit,
    onSelectMode: (ProxyMode) -> Unit,
    onOpenConfig: () -> Unit,
    onTestLatency: () -> Unit,
    onDismissError: () -> Unit,
) {
    val isConnected = vpnState.status == VpnStatus.CONNECTED
    val isConnecting = vpnState.status == VpnStatus.CONNECTING
    val isDisconnecting = vpnState.status == VpnStatus.DISCONNECTING
    val isBusy = isConnecting || isDisconnecting
    val isActiveVisual = isConnected || isConnecting

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isConnected, vpnState.connectedSinceMs) {
        if (isConnected && vpnState.connectedSinceMs != null) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }

    val statusAccent by animateColorAsState(
        targetValue = if (isActiveVisual) ZColors.Green else ZColors.Red,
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
                            VpnStatus.CONNECTED -> "保护中"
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
                    VpnStatus.CONNECTED -> "已启动 / 保护中"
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

        val durationText = if (isConnected && vpnState.connectedSinceMs != null) {
            "已连接 ${formatDuration((nowMs - vpnState.connectedSinceMs).coerceAtLeast(0L))}"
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
            selectedMode = profile.proxyMode,
            isVpnActive = isActiveVisual,
            onSelectMode = onSelectMode,
        )

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = profile.proxyMode.description,
            fontSize = 13.sp,
            color = ZColors.TextSecondary,
        )

        Spacer(modifier = Modifier.height(24.dp))

        // Block 3: Node Config Entry Card with One-Tap Latency Test
        NodeConfigCard(
            profile = profile,
            isTestingLatency = isTestingLatency,
            latencyResult = latencyResult,
            onOpenConfig = onOpenConfig,
            onTestLatency = onTestLatency,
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
    val isPulsing = status == VpnStatus.CONNECTED || status == VpnStatus.CONNECTING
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
        // Outer subtle breathing halo
        Box(
            modifier = Modifier
                .size(204.dp)
                .scale(if (isPulsing) haloScale else 1f)
                .clip(CircleShape)
                .background(softTint),
        )

        // Core circular toggle button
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
                if (status == VpnStatus.CONNECTING || status == VpnStatus.DISCONNECTING) {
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
private fun NodeConfigCard(
    profile: StoredProfile,
    isTestingLatency: Boolean,
    latencyResult: LatencyResult?,
    onOpenConfig: () -> Unit,
    onTestLatency: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onOpenConfig),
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
            Column(
                modifier = Modifier.weight(1f),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "当前节点",
                        fontSize = 12.sp,
                        color = ZColors.TextSecondary,
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "编辑节点配置",
                        tint = ZColors.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (profile.isConfigured) profile.nodeName else "未配置节点",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ZColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = profile.parsedConfig?.endpointDisplay ?: "点击导入或粘贴 .conf 配置",
                    fontSize = 13.sp,
                    color = ZColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            val latencyText: String
            val latencyColor: Color
            when {
                isTestingLatency -> {
                    latencyText = "测速中"
                    latencyColor = ZColors.TextSecondary
                }

                latencyResult is LatencyResult.Success -> {
                    latencyText = "${latencyResult.delayMs} ms"
                    latencyColor = when {
                        latencyResult.delayMs <= 150 -> ZColors.Green
                        latencyResult.delayMs <= 350 -> ZColors.Amber
                        else -> ZColors.Red
                    }
                }

                latencyResult is LatencyResult.Failure -> {
                    latencyText = latencyResult.reason
                    latencyColor = ZColors.Red
                }

                else -> {
                    latencyText = "测延迟"
                    latencyColor = ZColors.TextPrimary
                }
            }

            OutlinedButton(
                onClick = onTestLatency,
                enabled = profile.isConfigured && !isTestingLatency,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, ZColors.Border),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = ZColors.Background,
                    contentColor = latencyColor,
                    disabledContainerColor = ZColors.Background.copy(alpha = 0.7f),
                    disabledContentColor = ZColors.TextMuted,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            ) {
                if (isTestingLatency) {
                    CircularProgressIndicator(
                        color = ZColors.TextSecondary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                } else if (latencyResult == null) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = if (profile.isConfigured) ZColors.TextPrimary else ZColors.TextMuted,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                }
                Text(
                    text = latencyText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (profile.isConfigured) latencyColor else ZColors.TextMuted,
                )
            }
        }
    }
}

private fun formatDuration(millis: Long): String {
    val totalSeconds = millis / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return String.format("%02d:%02d:%02d", hours, minutes, seconds)
}
