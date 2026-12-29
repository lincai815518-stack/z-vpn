package com.zvpn.app.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.IpPrefix
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.Process
import android.system.OsConstants
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.zvpn.app.MainActivity
import com.zvpn.app.R
import com.zvpn.app.ZApplication
import com.zvpn.app.core.SingBoxConfigBuilder
import com.zvpn.app.core.LatencyTester
import com.zvpn.app.core.LatencyResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import com.zvpn.app.model.ProxyMode
import io.nekohasekai.libbox.BridgeOptions
import io.nekohasekai.libbox.BridgeSession
import io.nekohasekai.libbox.CommandServer
import io.nekohasekai.libbox.CommandServerHandler
import io.nekohasekai.libbox.ConnectionOwner
import io.nekohasekai.libbox.InterfaceUpdateListener
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.LocalDNSTransport
import io.nekohasekai.libbox.NeighborUpdateListener
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.Notification
import io.nekohasekai.libbox.OverrideOptions
import io.nekohasekai.libbox.PlatformInterface
import io.nekohasekai.libbox.PlatformUser
import io.nekohasekai.libbox.RoutePrefix
import io.nekohasekai.libbox.ShellSession
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.SystemProxyStatus
import io.nekohasekai.libbox.TunOptions
import io.nekohasekai.libbox.WIFIState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors
import io.nekohasekai.libbox.NetworkInterface as LibboxNetworkInterface

class ZVpnService :
    VpnService(),
    PlatformInterface,
    CommandServerHandler {

    private val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "z-vpn-worker")
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + workerExecutor.asCoroutineDispatcher())

    @Volatile
    private var commandServer: CommandServer? = null

    @Volatile
    private var tunPfd: ParcelFileDescriptor? = null

    @Volatile private var healthJob: Job? = null

    private fun reportHealth(result: Reachability) {
        val state = VpnStateHolder.state.value
        if (state.status != VpnStatus.CONNECTED || state.reachability == result) return
        VpnStateHolder.update { if (it === state) it.copy(reachability = result) else it }
        promoteToForeground(result.label, state.activeMode, state.activeNodeName)
    }

    private var idleReceiverRegistered = false
    private val idleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED) {
                val isIdle = ZApplication.powerManager.isDeviceIdleMode
                serviceScope.launch {
                    runCatching {
                        if (isIdle) commandServer?.pause() else commandServer?.wake()
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        val profileState = ZApplication.instance.configRepository.state.value
        val selectedName = profileState.selectedNode?.name ?: "未命名节点"

        when (action) {
            ACTION_STOP -> {
                serviceScope.launch { stopVpnInternal(errorMessage = null) }
            }

            ACTION_REFRESH_NOTIFICATION -> {
                if (VpnStateHolder.state.value.isRunning) {
                    VpnStateHolder.update {
                        it.copy(
                            activeNodeName = selectedName,
                            activeMode = profileState.proxyMode,
                        )
                    }
                    promoteToForeground(
                        statusText = VpnStateHolder.state.value.reachability.label,
                        mode = profileState.proxyMode,
                        nodeName = selectedName,
                    )
                }
            }

            ACTION_RELOAD -> {
                val switchMsg = intent?.getStringExtra(EXTRA_SWITCH_MESSAGE)
                    ?: "正在切换至 $selectedName..."
                promoteToForeground(
                    statusText = switchMsg,
                    mode = profileState.proxyMode,
                    nodeName = selectedName,
                )
                serviceScope.launch {
                    startOrReloadVpnInternal(isReload = true, switchMessage = switchMsg)
                }
            }

            else -> {
                promoteToForeground(
                    statusText = "正在启动...",
                    mode = profileState.proxyMode,
                    nodeName = selectedName,
                )
                serviceScope.launch {
                    startOrReloadVpnInternal(isReload = false, switchMessage = null)
                }
            }
        }
        return START_STICKY
    }

    override fun onRevoke() {
        runBlocking {
            stopVpnInternal(errorMessage = null)
        }
        super.onRevoke()
    }

    override fun onDestroy() {
        unregisterIdleReceiver()
        runBlocking {
            stopVpnInternal(errorMessage = null, callStopSelf = false)
        }
        serviceScope.cancel()
        workerExecutor.shutdownNow()
        super.onDestroy()
    }

    private suspend fun startOrReloadVpnInternal(
        isReload: Boolean,
        switchMessage: String?,
    ) {
        val app = ZApplication.instance
        val repo = app.configRepository
        val profileState = repo.state.value
        val selectedNode = profileState.selectedNode
        if (selectedNode == null) {
            stopVpnInternal(errorMessage = "请先添加至少一个节点配置")
            return
        }

        val parsedNode = repo.parseNode(selectedNode).getOrElse { err ->
            stopVpnInternal(errorMessage = err.message ?: "节点配置格式有误")
            return
        }

        if (prepare(this) != null) {
            stopVpnInternal(errorMessage = "缺少系统 VPN 权限，请重新点击启动并允许")
            return
        }

        healthJob?.cancel()
        val previousConnectedSince = VpnStateHolder.state.value.connectedSinceMs
        VpnStateHolder.update {
            it.copy(
                status = if (isReload) VpnStatus.SWITCHING else VpnStatus.CONNECTING,
                activeMode = profileState.proxyMode,
                activeNodeId = selectedNode.id,
                activeNodeName = selectedNode.name,
                switchingMessage = if (isReload) (switchMessage ?: "正在切换至 ${selectedNode.name}...") else null,
                lastError = null,
            )
        }

        try {
            val configJson = SingBoxConfigBuilder.build(
                node = parsedNode,
                mode = profileState.proxyMode,
                geositeCnPath = app.geositeCnFile.absolutePath,
                geoipCnPath = app.geoipCnFile.absolutePath,
            )

            if (commandServer == null) {
                DefaultNetworkMonitor.start()
                registerIdleReceiver()
                val server = Libbox.newCommandServer(this, this)
                server.start()
                commandServer = server
            }

            val server = commandServer ?: error("核心服务未初始化")
            server.startOrReloadService(configJson, OverrideOptions())

            val connectedSince = if (isReload && previousConnectedSince != null) {
                previousConnectedSince
            } else {
                System.currentTimeMillis()
            }

            VpnStateHolder.update {
                it.copy(
                    status = VpnStatus.CONNECTED,
                    reachability = Reachability.CHECKING,
                    connectedSinceMs = connectedSince,
                    activeMode = profileState.proxyMode,
                    activeNodeId = selectedNode.id,
                    activeNodeName = selectedNode.name,
                    switchingMessage = null,
                    lastError = null,
                )
            }

            promoteToForeground(
                statusText = Reachability.CHECKING.label,
                mode = profileState.proxyMode,
                nodeName = selectedNode.name,
            )
            healthJob = serviceScope.launch {
                DefaultNetworkMonitor.networks.collectLatest { network ->
                    if (network == null) {
                        reportHealth(Reachability.OFFLINE)
                        return@collectLatest
                    }
                    reportHealth(Reachability.CHECKING)
                    delay(1200L)
                    val policy = ProbePolicy()
                    while (isActive && commandServer === server) {
                        val result = LatencyTester.measureNode(selectedNode, true)
                        if (!isActive || network != DefaultNetworkMonitor.defaultNetwork) break
                        reportHealth(policy.record(result is LatencyResult.Success))
                        if (policy.shouldReset) {
                            runCatching { server.resetNetwork() }
                                .onFailure { Log.w(TAG, "Network reset failed", it) }
                        }
                        delay(policy.delayMs)
                    }
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to start/reload sing-box", e)
            val msg = friendlyErrorMessage(e)
            stopVpnInternal(errorMessage = msg)
        }
    }

    private suspend fun stopVpnInternal(
        errorMessage: String?,
        callStopSelf: Boolean = true,
    ) {
        VpnStateHolder.update {
            it.copy(
                status = VpnStatus.DISCONNECTING,
                switchingMessage = null,
            )
        }

        healthJob?.cancel()
        healthJob = null
        unregisterIdleReceiver()

        val server = commandServer
        commandServer = null
        if (server != null) {
            runCatching { server.closeService() }
            runCatching { server.close() }
        }

        val pfd = tunPfd
        tunPfd = null
        if (pfd != null) {
            runCatching { pfd.close() }
        }

        runCatching { DefaultNetworkMonitor.stop() }

        VpnStateHolder.update {
            it.copy(
                status = VpnStatus.DISCONNECTED,
                connectedSinceMs = null,
                activeNodeId = null,
                switchingMessage = null,
                lastError = errorMessage,
            )
        }

        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        if (callStopSelf) {
            stopSelf()
        }
    }

    private fun friendlyErrorMessage(e: Throwable): String {
        val raw = e.message?.trim().orEmpty()
        return when {
            raw.contains("permission", ignoreCase = true) -> "未获得 VPN 权限，请重试"
            raw.contains("wireguard", ignoreCase = true) -> "WireGuard 参数有误，请检查配置文件"
            raw.isNotEmpty() -> "启动失败：$raw"
            else -> "启动失败，请检查配置和网络"
        }
    }

    private fun registerIdleReceiver() {
        if (idleReceiverRegistered) return
        val filter = IntentFilter(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        ContextCompat.registerReceiver(
            this,
            idleReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        idleReceiverRegistered = true
    }

    private fun unregisterIdleReceiver() {
        if (!idleReceiverRegistered) return
        runCatching { unregisterReceiver(idleReceiver) }
        idleReceiverRegistered = false
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "Z 代理运行状态",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "保持后台代理持续运行，防止系统休眠断开"
                setShowBadge(false)
            }
            ZApplication.notificationManager.createNotificationChannel(channel)
        }
    }

    private fun promoteToForeground(
        statusText: String,
        mode: ProxyMode,
        nodeName: String,
    ) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, ZVpnService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_z)
            .setColor(0xFF07C160.toInt())
            .setColorized(false)
            .setContentTitle("Z · $statusText")
            .setContentText("${mode.title} · $nodeName")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPending)
            .addAction(0, "断开", stopPending)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // =========================================================================
    // CommandServerHandler implementation
    // =========================================================================

    override fun serviceStop() {
        serviceScope.launch { stopVpnInternal(errorMessage = null) }
    }

    override fun serviceReload() {
        serviceScope.launch { startOrReloadVpnInternal(isReload = true, switchMessage = null) }
    }

    override fun getSystemProxyStatus(): SystemProxyStatus = SystemProxyStatus().apply {
        available = false
        enabled = false
    }

    override fun setSystemProxyEnabled(enabled: Boolean) {
        // Not used
    }

    override fun writeDebugMessage(message: String) {
        Log.d(TAG, message)
    }

    override fun connectSSHAgent(): Int = -1

    override fun triggerNativeCrash() {
        // Not used
    }

    // =========================================================================
    // PlatformInterface implementation (exact libbox 1.14.11 contract)
    // =========================================================================

    override fun usePlatformAutoDetectInterfaceControl(): Boolean = true

    override fun autoDetectInterfaceControl(fd: Int) {
        check(protect(fd)) { "无法将出站连接排除在 VPN 外" }
    }

    override fun openTun(options: TunOptions): Int {
        if (prepare(this) != null) error("android: missing vpn permission")

        val builder = Builder()
            .setSession("Z")
            .setMtu(options.mtu)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        val inet4Address = options.inet4Address
        var hasInet4 = false
        while (inet4Address.hasNext()) {
            val addr = inet4Address.next()
            builder.addAddress(addr.address(), addr.prefix())
            hasInet4 = true
        }

        val inet6Address = options.inet6Address
        var hasInet6 = false
        while (inet6Address.hasNext()) {
            val addr = inet6Address.next()
            builder.addAddress(addr.address(), addr.prefix())
            hasInet6 = true
        }

        if (options.autoRoute) {
            val dnsMode = options.dnsMode?.value
            if (dnsMode != Libbox.DNSModeDisabled) {
                val dnsIter = options.dnsServerAddress
                while (dnsIter.hasNext()) {
                    builder.addDnsServer(dnsIter.next())
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val inet4Route = options.inet4RouteAddress
                var hasV4Routes = false
                while (inet4Route.hasNext()) {
                    builder.addRoute(inet4Route.next().toIpPrefix())
                    hasV4Routes = true
                }
                if (!hasV4Routes && hasInet4) {
                    builder.addRoute("0.0.0.0", 0)
                }

                val inet6Route = options.inet6RouteAddress
                var hasV6Routes = false
                while (inet6Route.hasNext()) {
                    builder.addRoute(inet6Route.next().toIpPrefix())
                    hasV6Routes = true
                }
                if (!hasV6Routes && hasInet6) {
                    builder.addRoute("::", 0)
                }

                val inet4Exclude = options.inet4RouteExcludeAddress
                while (inet4Exclude.hasNext()) {
                    builder.excludeRoute(inet4Exclude.next().toIpPrefix())
                }

                val inet6Exclude = options.inet6RouteExcludeAddress
                while (inet6Exclude.hasNext()) {
                    builder.excludeRoute(inet6Exclude.next().toIpPrefix())
                }
            } else {
                val inet4Range = options.inet4RouteRange
                while (inet4Range.hasNext()) {
                    val addr = inet4Range.next()
                    builder.addRoute(addr.address(), addr.prefix())
                }

                val inet6Range = options.inet6RouteRange
                while (inet6Range.hasNext()) {
                    val addr = inet6Range.next()
                    builder.addRoute(addr.address(), addr.prefix())
                }
            }

            val includePackages = options.includePackage
            while (includePackages.hasNext()) {
                val pkg = includePackages.next()
                try {
                    builder.addAllowedApplication(pkg)
                } catch (_: PackageManager.NameNotFoundException) {
                }
            }

            val excludePackages = options.excludePackage
            while (excludePackages.hasNext()) {
                val pkg = excludePackages.next()
                try {
                    builder.addDisallowedApplication(pkg)
                } catch (_: PackageManager.NameNotFoundException) {
                }
            }
        }

        val pfd = builder.establish()
            ?: error("android: failed to establish VPN interface")
        val oldPfd = tunPfd
        tunPfd = pfd
        if (oldPfd != null && oldPfd !== pfd) {
            runCatching { oldPfd.close() }
        }
        return pfd.fd
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun RoutePrefix.toIpPrefix(): IpPrefix =
        IpPrefix(InetAddress.getByName(address()), prefix())

    override fun startDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        DefaultNetworkMonitor.setListener(listener)
    }

    override fun closeDefaultInterfaceMonitor(listener: InterfaceUpdateListener) {
        DefaultNetworkMonitor.setListener(null)
    }

    override fun getInterfaces(): NetworkInterfaceIterator {
        val cm = ZApplication.connectivity
        @Suppress("DEPRECATION")
        val networks = cm.allNetworks
        val sysInterfaces = runCatching { NetworkInterface.getNetworkInterfaces().toList() }
            .getOrDefault(emptyList())
        val result = mutableListOf<LibboxNetworkInterface>()

        for (network in networks) {
            val linkProperties = cm.getLinkProperties(network) ?: continue
            val caps = cm.getNetworkCapabilities(network) ?: continue
            val ifName = linkProperties.interfaceName ?: continue
            val sysIf = sysInterfaces.find { it.name == ifName } ?: continue

            val boxIf = LibboxNetworkInterface().apply {
                name = ifName
                index = sysIf.index
                runCatching { mtu = sysIf.mtu }
                dnsServer = ListStringIterator(
                    linkProperties.dnsServers.mapNotNull { it.hostAddress },
                )
                type = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Libbox.InterfaceTypeWIFI
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Libbox.InterfaceTypeCellular
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Libbox.InterfaceTypeEthernet
                    else -> Libbox.InterfaceTypeOther
                }
                addresses = ListStringIterator(
                    sysIf.interfaceAddresses.map { it.toCidrPrefix() },
                )
                var dumpFlags = 0
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    dumpFlags = OsConstants.IFF_UP or OsConstants.IFF_RUNNING
                }
                if (sysIf.isLoopback) dumpFlags = dumpFlags or OsConstants.IFF_LOOPBACK
                if (sysIf.isPointToPoint) dumpFlags = dumpFlags or OsConstants.IFF_POINTOPOINT
                if (sysIf.supportsMulticast()) dumpFlags = dumpFlags or OsConstants.IFF_MULTICAST
                flags = dumpFlags
                metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            }
            result.add(boxIf)
        }
        return ListNetworkInterfaceIterator(result)
    }

    override fun findConnectionOwner(
        ipProtocol: Int,
        sourceAddress: String,
        sourcePort: Int,
        destinationAddress: String,
        destinationPort: Int,
    ): ConnectionOwner {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            error("findConnectionOwner requires Android 10+")
        }
        val uid = ZApplication.connectivity.getConnectionOwnerUid(
            ipProtocol,
            InetSocketAddress(sourceAddress, sourcePort),
            InetSocketAddress(destinationAddress, destinationPort),
        )
        if (uid == Process.INVALID_UID) error("android: connection owner not found")
        val packages = packageManager.getPackagesForUid(uid)?.toList().orEmpty()
        return ConnectionOwner().apply {
            userId = uid
            userName = packages.firstOrNull().orEmpty()
            setAndroidPackageNames(ListStringIterator(packages))
        }
    }

    override fun localDNSTransport(): LocalDNSTransport = LocalResolver

    override fun underNetworkExtension(): Boolean = false

    override fun includeAllNetworks(): Boolean = false

    override fun clearDNSCache() {
        // No-op
    }

    override fun readWIFIState(): WIFIState? = null

    override fun sendNotification(notification: Notification) {
        // Managed by our clean foreground keep-alive notification
    }

    override fun cancelNotification(identifier: String, typeID: Int) {
        // No-op
    }

    override fun registerMyInterface(name: String) {
        // No-op
    }

    override fun startNeighborMonitor(listener: NeighborUpdateListener) {
        // Not used
    }

    override fun closeNeighborMonitor(listener: NeighborUpdateListener) {
        // Not used
    }

    override fun underAppStore(): Boolean = false

    override fun tailscaleHostname(): String = ""

    override fun usePlatformBridge(): Boolean = false

    override fun createBridge(options: BridgeOptions): BridgeSession {
        error("platform bridge unsupported")
    }

    override fun usePlatformShell(): Boolean = false

    override fun checkPlatformShell() {
        error("platform shell unsupported")
    }

    override fun lookupSFTPServer(): String {
        error("sftp unsupported")
    }

    override fun lookupUser(username: String): PlatformUser {
        error("lookupUser unsupported")
    }

    override fun openShellSession(
        user: PlatformUser,
        command: String,
        environ: StringIterator,
        term: String,
        rows: Int,
        cols: Int,
    ): ShellSession {
        error("shell session unsupported")
    }

    override fun readSystemSSHHostKey(): String {
        error("ssh host key unsupported")
    }

    private fun InterfaceAddress.toCidrPrefix(): String {
        val host = if (address is Inet6Address) {
            Inet6Address.getByAddress(address.address).hostAddress
        } else {
            address.hostAddress
        }
        return "$host/$networkPrefixLength"
    }

    companion object {
        private const val TAG = "ZVpnService"
        private const val NOTIFICATION_CHANNEL_ID = "z_vpn_running"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.zvpn.app.action.START"
        const val ACTION_STOP = "com.zvpn.app.action.STOP"
        const val ACTION_RELOAD = "com.zvpn.app.action.RELOAD"
        const val ACTION_REFRESH_NOTIFICATION = "com.zvpn.app.action.REFRESH_NOTIFICATION"
        const val EXTRA_SWITCH_MESSAGE = "extra_switch_message"
    }
}
