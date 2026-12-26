package com.zvpn.app.vpn

import io.nekohasekai.libbox.NetworkInterface
import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.StringIterator

internal class ListStringIterator(private val items: List<String>) : StringIterator {
    private var index = 0

    override fun hasNext(): Boolean = index < items.size

    override fun len(): Int = items.size

    override fun next(): String = items[index++]
}

internal class ListNetworkInterfaceIterator(
    private val items: List<NetworkInterface>,
) : NetworkInterfaceIterator {
    private var index = 0

    override fun hasNext(): Boolean = index < items.size

    override fun next(): NetworkInterface = items[index++]
}
