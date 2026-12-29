package com.zvpn.app.vpn

import com.zvpn.app.model.ProxyMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class Reachability(val label: String) {
    CHECKING("联网检测中"),
    ONLINE("联网检测通过"),
    OFFLINE("等待网络"),
    FAILED("联网检测失败"),
}

enum class VpnStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    SWITCHING,
    DISCONNECTING,
}

data class VpnState(
    val status: VpnStatus = VpnStatus.DISCONNECTED,
    val reachability: Reachability = Reachability.CHECKING,
    val connectedSinceMs: Long? = null,
    val activeMode: ProxyMode = ProxyMode.SMART,
    val activeNodeId: String? = null,
    val activeNodeName: String = "",
    val switchingMessage: String? = null,
    val lastError: String? = null,
) {
    val isRunning: Boolean
        get() = status == VpnStatus.CONNECTED ||
            status == VpnStatus.CONNECTING ||
            status == VpnStatus.SWITCHING
}

object VpnStateHolder {
    private val _state = MutableStateFlow(VpnState())
    val state: StateFlow<VpnState> = _state.asStateFlow()

    fun update(transform: (VpnState) -> VpnState) {
        _state.update(transform)
    }

    fun clearError() {
        _state.update { it.copy(lastError = null) }
    }
}

// One instance per underlying network. A success starts a new outage window.
internal class ProbePolicy {
    private var failures = 0
    val shouldReset: Boolean get() = failures == 2
    val delayMs: Long get() = when (failures) {
        0 -> 300_000L
        1, 2 -> 5_000L
        else -> 120_000L
    }

    fun record(success: Boolean): Reachability {
        failures = if (success) 0 else (failures + 1).coerceAtMost(3)
        return if (success) Reachability.ONLINE else Reachability.FAILED
    }
}
