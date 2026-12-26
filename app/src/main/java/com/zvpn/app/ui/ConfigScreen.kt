package com.zvpn.app.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.zvpn.app.core.BatteryKeepAliveHelper
import com.zvpn.app.core.WireGuardParser
import com.zvpn.app.data.StoredProfile
import com.zvpn.app.ui.theme.ZColors

@Composable
fun ConfigScreen(
    profile: StoredProfile,
    importedFileName: String?,
    importedConfText: String?,
    onConsumeImported: () -> Unit,
    onPickConfFile: () -> Unit,
    onSave: (nodeName: String, rawConf: String) -> String?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var nodeName by remember { mutableStateOf(profile.nodeName) }
    var rawConf by remember { mutableStateOf(profile.rawConf) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var isBatteryUnrestricted by remember {
        mutableStateOf(BatteryKeepAliveHelper.isIgnoringBatteryOptimizations(context))
    }

    // Apply file imported via Android Storage Access Framework
    if (importedConfText != null) {
        rawConf = importedConfText
        saveError = null
        if (!importedFileName.isNullOrBlank()) {
            val cleanName = importedFileName
                .substringBeforeLast('.')
                .trim()
            if (cleanName.isNotEmpty()) {
                nodeName = cleanName
            }
        }
        onConsumeImported()
    }

    // Refresh battery optimization badge whenever user returns from system settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isBatteryUnrestricted = BatteryKeepAliveHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val liveParseResult = remember(rawConf) {
        if (rawConf.isBlank()) null else WireGuardParser.parse(rawConf)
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
                text = "节点配置",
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
            // Node Name Input
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "节点名称",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ZColors.TextPrimary,
                )
                OutlinedTextField(
                    value = nodeName,
                    onValueChange = { nodeName = it },
                    singleLine = true,
                    placeholder = {
                        Text("例如：日本 VPS / 香港节点", color = ZColors.TextMuted, fontSize = 14.sp)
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

            // WireGuard .conf Input + Import/Paste actions
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "WireGuard 配置（.conf）",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ZColors.TextPrimary,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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

                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                            if (!clipText.isNullOrBlank()) {
                                rawConf = clipText
                                saveError = null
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
                        Text("粘贴", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }

                    if (rawConf.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                rawConf = ""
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
                    value = rawConf,
                    onValueChange = {
                        rawConf = it
                        saveError = null
                    },
                    minLines = 9,
                    maxLines = 14,
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = ZColors.TextPrimary,
                    ),
                    placeholder = {
                        Text(
                            text = "[Interface]\nPrivateKey = ...\nAddress = 10.66.66.2/32\nDNS = 1.1.1.1\n\n[Peer]\nPublicKey = ...\nEndpoint = 1.2.3.4:51820\nAllowedIPs = 0.0.0.0/0, ::/0",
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

                // Live parsed preview or validation message
                if (saveError != null) {
                    Text(
                        text = saveError!!,
                        fontSize = 13.sp,
                        color = ZColors.Red,
                    )
                } else if (liveParseResult != null) {
                    val parsed = liveParseResult.getOrNull()
                    if (parsed != null) {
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
                                    text = "识别成功 · ${parsed.endpointDisplay} · MTU ${parsed.mtu}",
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
                    val error = onSave(nodeName, rawConf)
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
                    text = "保存配置",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            // Xiaomi HyperOS / Background Keep-Alive Card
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
                        onClick = { BatteryKeepAliveHelper.openIgnoreBatteryOptimization(context) },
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
                            onClick = { BatteryKeepAliveHelper.openHyperOsAutoStart(context) },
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

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
