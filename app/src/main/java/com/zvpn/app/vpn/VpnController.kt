package com.zvpn.app.vpn

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

object VpnController {

    fun start(context: Context) {
        val intent = Intent(context, ZVpnService::class.java).apply {
            action = ZVpnService.ACTION_START
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun reload(context: Context, statusMessage: String? = null) {
        if (!VpnStateHolder.state.value.isRunning) return
        val intent = Intent(context, ZVpnService::class.java).apply {
            action = ZVpnService.ACTION_RELOAD
            if (!statusMessage.isNullOrBlank()) {
                putExtra(ZVpnService.EXTRA_SWITCH_MESSAGE, statusMessage)
            }
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun refreshNotification(context: Context) {
        if (!VpnStateHolder.state.value.isRunning) return
        val intent = Intent(context, ZVpnService::class.java).apply {
            action = ZVpnService.ACTION_REFRESH_NOTIFICATION
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun stop(context: Context) {
        val intent = Intent(context, ZVpnService::class.java).apply {
            action = ZVpnService.ACTION_STOP
        }
        context.startService(intent)
    }
}
