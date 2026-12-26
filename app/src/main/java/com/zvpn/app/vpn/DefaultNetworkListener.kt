package com.zvpn.app.vpn

import android.annotation.TargetApi
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.zvpn.app.ZApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

object DefaultNetworkListener {

    private sealed class NetworkMessage {
        class Start(val key: Any, val listener: (Network?) -> Unit) : NetworkMessage()
        class Get : NetworkMessage() {
            val response = CompletableDeferred<Network>()
        }
        class Stop(val key: Any) : NetworkMessage()
        class Put(val network: Network) : NetworkMessage()
        class Update(val network: Network) : NetworkMessage()
        class Lost(val network: Network) : NetworkMessage()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val channel = Channel<NetworkMessage>(Channel.UNLIMITED)

    init {
        scope.launch {
            val listeners = mutableMapOf<Any, (Network?) -> Unit>()
            var network: Network? = null
            val pendingRequests = mutableListOf<NetworkMessage.Get>()

            for (message in channel) {
                when (message) {
                    is NetworkMessage.Start -> {
                        if (listeners.isEmpty()) register()
                        listeners[message.key] = message.listener
                        if (network != null) message.listener(network)
                    }

                    is NetworkMessage.Get -> {
                        if (network != null) {
                            message.response.complete(network)
                        } else {
                            pendingRequests += message
                        }
                    }

                    is NetworkMessage.Stop -> {
                        if (listeners.isNotEmpty() &&
                            listeners.remove(message.key) != null &&
                            listeners.isEmpty()
                        ) {
                            network = null
                            unregister()
                        }
                    }

                    is NetworkMessage.Put -> {
                        network = message.network
                        pendingRequests.forEach { it.response.complete(message.network) }
                        pendingRequests.clear()
                        listeners.values.forEach { it(network) }
                    }

                    is NetworkMessage.Update -> {
                        if (network == message.network) {
                            listeners.values.forEach { it(network) }
                        }
                    }

                    is NetworkMessage.Lost -> {
                        if (network == message.network) {
                            network = null
                            listeners.values.forEach { it(null) }
                        }
                    }
                }
            }
        }
    }

    suspend fun start(key: Any, listener: (Network?) -> Unit) {
        channel.send(NetworkMessage.Start(key, listener))
    }

    suspend fun get(): Network {
        if (fallback) {
            return ZApplication.connectivity.activeNetwork
                ?: error("missing default network")
        }
        val req = NetworkMessage.Get()
        channel.send(req)
        return req.response.await()
    }

    suspend fun stop(key: Any) {
        channel.send(NetworkMessage.Stop(key))
    }

    private object Callback : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = runBlocking {
            channel.send(NetworkMessage.Put(network))
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities,
        ) = runBlocking {
            channel.send(NetworkMessage.Update(network))
        }

        override fun onLost(network: Network) = runBlocking {
            channel.send(NetworkMessage.Lost(network))
        }
    }

    private var fallback = false
    private val request = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
        .build()

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun register() {
        val cm = ZApplication.connectivity
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                @TargetApi(31)
                cm.registerBestMatchingNetworkCallback(request, Callback, mainHandler)
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                @TargetApi(28)
                cm.requestNetwork(request, Callback, mainHandler)
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> {
                @TargetApi(26)
                cm.registerDefaultNetworkCallback(Callback, mainHandler)
            }

            else -> {
                try {
                    fallback = false
                    cm.registerDefaultNetworkCallback(Callback)
                } catch (_: RuntimeException) {
                    fallback = true
                }
            }
        }
    }

    private fun unregister() {
        runCatching {
            ZApplication.connectivity.unregisterNetworkCallback(Callback)
        }
    }
}
