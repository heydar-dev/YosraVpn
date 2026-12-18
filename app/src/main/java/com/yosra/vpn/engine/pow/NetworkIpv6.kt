package com.yosra.vpn.engine.pow

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Whether the underlying (non-VPN) network carries IPv6.
 *
 * Field finding (Hamrah Aval): with IPv6 off in the phone APN, MASQUE H2
 * handshakes but carries no data; switching the APN protocol to IPv4/IPv6
 * fixed it. Detection only reads LinkProperties of non-VPN networks, so it
 * needs no extra permission and is not fooled by our own TUN addresses.
 */
object NetworkIpv6 {
    enum class State { ON, OFF, UNKNOWN }

    /** Pure check, unit-testable without Android. */
    fun hasIpv6(addresses: List<InetAddress>, hasDefaultV6Route: Boolean): Boolean =
        hasDefaultV6Route || addresses.any { address ->
            address is Inet6Address &&
                !address.isLinkLocalAddress &&
                !address.isLoopbackAddress &&
                !address.isAnyLocalAddress
        }

    fun state(context: Context): State = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
            ?: return State.UNKNOWN
        val candidates = cm.allNetworks.filter { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@filter false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
        if (candidates.isEmpty()) return State.UNKNOWN
        // Prefer the active underlying network; once our TUN is up the
        // active network is the VPN itself, so fall back to any validated
        // non-VPN network.
        val ordered = candidates.sortedByDescending { network ->
            val caps = cm.getNetworkCapabilities(network)
            (if (network == cm.activeNetwork) 2 else 0) +
                (if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) 1 else 0)
        }
        val primary = ordered.first()
        val links = cm.getLinkProperties(primary) ?: return State.UNKNOWN
        val hasDefaultV6Route = links.routes.any { route ->
            route.destination.prefixLength == 0 && route.destination.address is Inet6Address
        }
        if (hasIpv6(links.linkAddresses.map { it.address }, hasDefaultV6Route)) {
            State.ON
        } else {
            State.OFF
        }
    }.getOrDefault(State.UNKNOWN)
}
