package com.khayali.kni.dns

import android.net.Network
import java.net.DatagramSocket
import java.net.Socket

/**
 * Supplies an explicitly selected non-VPN network for KNI-owned DNS traffic.
 *
 * With no provider installed, existing Proxy Mode behavior keeps using the
 * Android default network. VPN Capture installs a provider that fails closed
 * when no usable physical underlay is present, preventing DNS recursion into
 * KNI's own TUN DNS route.
 */
class DnsNetworkBinding {
    @Volatile
    private var provider: (() -> Network?)? = null

    fun install(networkProvider: (() -> Network?)?) {
        provider = networkProvider
    }

    fun currentNetwork(): Network? {
        val resolver = provider ?: return null
        return resolver() ?: throw DnsProtocolException(
            "No usable non-VPN underlay network is available for KNI DNS",
        )
    }

    fun bind(socket: Socket) {
        currentNetwork()?.bindSocket(socket)
    }

    fun bind(socket: DatagramSocket) {
        currentNetwork()?.bindSocket(socket)
    }

    fun isExplicitlyBound(): Boolean = provider != null
}
