package com.zvpn.app.vpn

import com.zvpn.app.model.ProxyMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VpnStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    SWITCHING,
    DISCONNECTING,
}

data class VpnState(
    val status: VpnStatus = VpnStatus.DISCONNECTED,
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
        _state.value = transform(_state.value)
    }

    fun clearError() {
        _state.value = _state.value.copy(lastError = null)
    }
}
