package com.zvpn.app.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zvpn.app.core.NodeParser
import com.zvpn.app.model.NodeProtocol
import com.zvpn.app.model.ParsedNodeConfig
import com.zvpn.app.model.ProxyNode
import com.zvpn.app.ui.theme.ZColors

private enum class NodeInputType(val title: String) {
    WIREGUARD("WireGuard 配置"),
    SHARE_LINK("通用节点链接"),
}

@Composable
fun NodeEditorScreen(
    editingNode: ProxyNode?,
    importedFileName: String?,
    importedConfText: String?,
    onConsumeImported: () -> Unit,
    onPickConfFile: () -> Unit,
    onSave: (nodeId: String?, nodeName: String, rawContent: String, isWireGuard: Boolean) -> String?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val isEditing = editingNode != null

    var inputType by remember(editingNode?.id) {
        mutableStateOf(
            if (editingNode != null && editingNode.protocol != NodeProtocol.WIREGUARD) {
                NodeInputType.SHARE_LINK
            } else {
                NodeInputType.WIREGUARD
            },
        )
    }
    var nodeName by remember(editingNode?.id) { mutableStateOf(editingNode?.name.orEmpty()) }
    var rawContent by remember(editingNode?.id) { mutableStateOf(editingNode?.rawContent.orEmpty()) }
    var saveError by remember { mutableStateOf<String?>(null) }

    // Apply file imported via Android Storage Access Framework
    if (importedConfText != null) {
        inputType = NodeInputType.WIREGUARD
        rawContent = importedConfText
        saveError = null
        if (!importedFileName.isNullOrBlank()) {
            val cleanName = importedFileName.substringBeforeLast('.').trim()
            if (cleanName.isNotEmpty()) {
                nodeName = cleanName
            }
        }
        onConsumeImported()
    }

    val liveParseResult = remember(rawContent, inputType) {
        if (rawContent.isBlank()) {
            null
        } else if (inputType == NodeInputType.WIREGUARD) {
            NodeParser.parseWireGuard(rawContent)
        } else {
            NodeParser.parseShareLink(rawContent)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ZColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Minimalist Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = ZColors.TextPrimary,
                )
            }
            Text(
                text = if (isEditing) "编辑节点" else "添加节点",
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                color = ZColors.TextPrimary,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Type Switcher (WireGuard vs Share Link)
            if (!isEditing) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ZColors.Surface)
                        .border(1.dp, ZColors.Border, RoundedCornerShape(14.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    NodeInputType.entries.forEach { tab ->
                        val selected = tab == inputType
                        val bgColor by animateColorAsState(
                            targetValue = if (selected) ZColors.Background else Color.Transparent,
                            animationSpec = tween(180),
                            label = "tabBg",
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize()
                                .clip(RoundedCornerShape(10.dp))
                                .background(bgColor)
                                .then(
                                    if (selected) {
                                        Modifier.border(1.dp, ZColors.Border, RoundedCornerShape(10.dp))
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {
                                        if (inputType != tab) {
                                            inputType = tab
                                            rawContent = ""
                                            saveError = null
                                        }
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = tab.title,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) ZColors.TextPrimary else ZColors.TextSecondary,
                            )
                        }
                    }
                }
            }

            // Node Name Input
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "节点名称（留空则自动识别）",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ZColors.TextPrimary,
                )
                OutlinedTextField(
                    value = nodeName,
                    onValueChange = { nodeName = it },
                    singleLine = true,
                    placeholder = {
                        Text("例如：日本 VPS / 香港节点 / 新加坡", color = ZColors.TextMuted, fontSize = 14.sp)
                    },
                    shape = RoundedCornerShape(14.dp),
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
            }

            // Content Input (WireGuard .conf OR Share Link)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (inputType == NodeInputType.WIREGUARD) {
                        "WireGuard 配置（.conf）"
                    } else {
                        "通用节点链接"
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ZColors.TextPrimary,
                )

                if (inputType == NodeInputType.SHARE_LINK) {
                    Text(
                        text = "支持直接粘贴 vless://、trojan://、ss://、hysteria2:// 单节点分享链接",
                        fontSize = 12.5.sp,
                        color = ZColors.TextSecondary,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (inputType == NodeInputType.WIREGUARD) {
                        OutlinedButton(
                            onClick = onPickConfFile,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, ZColors.Border),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = ZColors.Surface,
                                contentColor = ZColors.TextPrimary,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FileOpen,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("导入文件", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (!clipText.isNullOrBlank()) {
                                val trimmed = clipText.trim()
                                // Auto-switch tab if user pasted a share link while on WireGuard tab (only when adding)
                                if (!isEditing && looksLikeShareLink(trimmed)) {
                                    inputType = NodeInputType.SHARE_LINK
                                }
                                rawContent = trimmed
                                saveError = null
                                // Auto-fill node name from #remark if name box is currently empty
                                if (nodeName.isBlank()) {
                                    val autoName = NodeParser.parseAuto(trimmed).getOrNull()?.suggestedName
                                    if (!autoName.isNullOrBlank()) {
                                        nodeName = autoName
                                    }
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, ZColors.Border),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = ZColors.Surface,
                            contentColor = ZColors.TextPrimary,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentPaste,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (inputType == NodeInputType.WIREGUARD) "粘贴" else "粘贴链接",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    if (rawContent.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                rawContent = ""
                                saveError = null
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, ZColors.Border),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = ZColors.Surface,
                                contentColor = ZColors.TextSecondary,
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("清空", fontSize = 13.sp)
                        }
                    }
                }

                OutlinedTextField(
                    value = rawContent,
                    onValueChange = {
                        rawContent = it
                        saveError = null
                    },
                    minLines = if (inputType == NodeInputType.WIREGUARD) 9 else 5,
                    maxLines = 14,
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = ZColors.TextPrimary,
                    ),
                    placeholder = {
                        Text(
                            text = if (inputType == NodeInputType.WIREGUARD) {
                                "[Interface]\nPrivateKey = ...\nAddress = 10.66.66.2/32\nDNS = 1.1.1.1\n\n[Peer]\nPublicKey = ...\nEndpoint = 1.2.3.4:51820\nAllowedIPs = 0.0.0.0/0, ::/0"
                            } else {
                                "vless://uuid@example.com:443?security=reality&sni=...#日本节点\n或 trojan:// / ss:// / hysteria2:// 链接"
                            },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = ZColors.TextMuted,
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = ZColors.Surface,
                        unfocusedContainerColor = ZColors.Surface,
                        focusedBorderColor = ZColors.TextPrimary,
                        unfocusedBorderColor = ZColors.Border,
                        cursorColor = ZColors.TextPrimary,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                // Live parsed preview or validation error
                if (saveError != null) {
                    Text(
                        text = saveError!!,
                        fontSize = 13.sp,
                        color = ZColors.Red,
                    )
                } else if (liveParseResult != null) {
                    val parsed = liveParseResult.getOrNull()
                    if (parsed != null) {
                        val summary = when (parsed) {
                            is ParsedNodeConfig.WireGuard ->
                                "识别成功 · WireGuard · ${parsed.config.endpointDisplay} · MTU ${parsed.config.mtu}"

                            is ParsedNodeConfig.Outbound ->
                                "识别成功 · ${parsed.protocol.displayName} · ${parsed.serverHost}:${parsed.serverPort}"
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ZColors.GreenSoft,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = ZColors.Green,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = summary,
                                    fontSize = 12.5.sp,
                                    color = ZColors.Green,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    } else {
                        val err = liveParseResult.exceptionOrNull()?.message
                        if (!err.isNullOrBlank()) {
                            Text(
                                text = err,
                                fontSize = 12.5.sp,
                                color = ZColors.Red,
                            )
                        }
                    }
                }
            }

            // Primary Save Button
            Button(
                onClick = {
                    val error = onSave(
                        editingNode?.id,
                        nodeName,
                        rawContent,
                        inputType == NodeInputType.WIREGUARD,
                    )
                    if (error != null) {
                        saveError = error
                    } else {
                        onBack()
                    }
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ZColors.TextPrimary,
                    contentColor = Color.White,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                Text(
                    text = if (isEditing) "保存修改" else "保存节点",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

private fun looksLikeShareLink(text: String): Boolean {
    val lower = text.lowercase()
    return lower.startsWith("vless://") ||
        lower.startsWith("trojan://") ||
        lower.startsWith("ss://") ||
        lower.startsWith("hysteria2://") ||
        lower.startsWith("hy2://")
}
