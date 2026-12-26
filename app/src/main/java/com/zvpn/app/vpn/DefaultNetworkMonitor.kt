package com.zvpn.app.vpn

import android.net.Network
import android.net.NetworkCapabilities
import com.zvpn.app.ZApplication
import io.nekohasekai.libbox.InterfaceUpdateListener
import java.net.NetworkInterface

object DefaultNetworkMonitor {

    @Volatile
    var defaultNetwork: Network? = null
        private set

    @Volatile
    private var listener: InterfaceUpdateListener? = null

    suspend fun start() {
        defaultNetwork = ZApplication.connectivity.activeNetwork
        DefaultNetworkListener.start(this) { network ->
            defaultNetwork = network
            notifyInterfaceUpdate(network)
        }
    }

    suspend fun stop() {
        listener = null
        DefaultNetworkListener.stop(this)
    }

    fun setListener(newListener: InterfaceUpdateListener?) {
        listener = newListener
        if (newListener != null) {
            notifyInterfaceUpdate(defaultNetwork)
        }
    }

    private fun notifyInterfaceUpdate(network: Network?) {
        val currentListener = listener ?: return
        if (network == null) {
            currentListener.updateDefaultInterface("", -1, false, false)
            return
        }

        val cm = ZApplication.connectivity
        val caps = cm.getNetworkCapabilities(network)
        val isExpensive = caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)

        for (attempt in 0 until 10) {
            val linkProperties = cm.getLinkProperties(network)
            val ifName = linkProperties?.interfaceName
            if (!ifName.isNullOrEmpty()) {
                val ifIndex = try {
                    NetworkInterface.getByName(ifName)?.index ?: -1
                } catch (_: Exception) {
                    -1
                }
                if (ifIndex >= 0) {
                    currentListener.updateDefaultInterface(ifName, ifIndex, isExpensive, false)
                    return
                }
            }
            if (attempt < 9) {
                try {
                    Thread.sleep(100)
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }
}
