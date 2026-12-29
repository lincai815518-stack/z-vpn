package com.zvpn.app.vpn

import android.net.Network
import android.net.NetworkCapabilities
import com.zvpn.app.ZApplication
import io.nekohasekai.libbox.InterfaceUpdateListener
import java.net.NetworkInterface
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object DefaultNetworkMonitor {

    private val current = MutableStateFlow<Network?>(null)
    val networks = current.asStateFlow()
    val defaultNetwork: Network? get() = current.value
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null
    @Volatile private var started = false

    @Volatile
    private var listener: InterfaceUpdateListener? = null

    suspend fun start() {
        started = true
        DefaultNetworkListener.start(this) { network -> accept(network) }
    }

    @Synchronized
    private fun accept(network: Network?) {
        if (!started) return
        val changed = network != current.value
        current.value = network
        if (changed || pending?.isActive != true) scheduleUpdate()
    }

    suspend fun stop() {
        started = false
        setListener(null)
        current.value = null
        DefaultNetworkListener.stop(this)
    }

    @Synchronized
    fun setListener(newListener: InterfaceUpdateListener?) {
        listener = newListener
        scheduleUpdate()
    }

    private fun scheduleUpdate() {
        pending?.cancel()
        val target = listener ?: return
        val network = current.value
        pending = scope.launch {
            try {
                notifyInterfaceUpdate(network, target)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ZNetwork", "Interface update failed", e)
            }
        }
    }

    private suspend fun notifyInterfaceUpdate(network: Network?, currentListener: InterfaceUpdateListener) {
        currentCoroutineContext().ensureActive()
        if (network == null) {
            currentListener.updateDefaultInterface("", -1, false, false)
            return
        }

        val cm = ZApplication.connectivity
        val caps = cm.getNetworkCapabilities(network)
        val isExpensive = caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)

        for (attempt in 0 until 20) {
            currentCoroutineContext().ensureActive()
            val linkProperties = cm.getLinkProperties(network)
            val ifName = linkProperties?.interfaceName
            if (!ifName.isNullOrEmpty()) {
                val ifIndex = try {
                    NetworkInterface.getByName(ifName)?.index ?: -1
                } catch (_: Exception) {
                    -1
                }
                if (ifIndex >= 0) {
                    currentCoroutineContext().ensureActive()
                    currentListener.updateDefaultInterface(ifName, ifIndex, isExpensive, false)
                    return
                }
            }
            delay(if (attempt < 5) 100L else 500L)
        }
        currentListener.updateDefaultInterface("", -1, false, false)
    }
}
