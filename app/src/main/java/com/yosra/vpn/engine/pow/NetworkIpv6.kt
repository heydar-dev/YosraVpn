package com.yosra.vpn.engine.pow

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.os.Build
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Whether the underlying (non-VPN) network traffic will actually use
 * carries IPv6.
 *
 * Field finding (Hamrah Aval): with IPv6 off in the phone APN, MASQUE H2
 * handshakes but carries no data; switching the APN protocol to IPv4/IPv6
 * fixed it. Detection only reads LinkProperties of non-VPN networks, so it
 * needs no extra permission and is not fooled by our own TUN addresses.
 *
 * Selection must match the protected-socket path: sockets bypass our VPN
 * and follow Android's default underlying network, so an unrelated second
 * network having IPv6 must not report ON, and a validated Wi-Fi must not be
 * shadowed by an arbitrary mobile network in allNetworks order. The active
 * underlying network wins outright; once our TUN is the active network, the
 * best validated non-VPN candidate (Wi-Fi/ethernet, unmetered preferred,
 * mirroring Android's default-network preference) is used and the reason is
 * logged without any addresses.
 */
object NetworkIpv6 {
    enum class State { ON, OFF, UNKNOWN }

    enum class Transport { WIFI, MOBILE, ETHERNET, OTHER }

    /** Pure candidate summary, unit-testable without Android. */
    data class Candidate(
        val transport: Transport,
        val isActive: Boolean,
        val validated: Boolean,
        val unmetered: Boolean,
        val hasGlobalV6Address: Boolean,
        val hasDefaultV6Route: Boolean,
        val hasNat64Prefix: Boolean = false,
    ) {
        val hasIpv6: Boolean get() = hasGlobalV6Address || hasDefaultV6Route

        /** Higher wins; active underlying network dominates everything. */
        val score: Int
            get() = (if (isActive) 100 else 0) +
                (if (validated) 20 else 0) +
                (when (transport) {
                    Transport.ETHERNET -> 6
                    Transport.WIFI -> 5
                    Transport.MOBILE -> 1
                    Transport.OTHER -> 0
                }) +
                (if (unmetered) 2 else 0)

        val selectionReason: String
            get() = when {
                isActive -> "active underlying network"
                validated -> "best validated non-VPN network"
                else -> "only non-VPN candidate"
            }
    }

    data class Snapshot(
        val state: State,
        val candidateCount: Int,
        val selected: Candidate?,
    ) {
        /** Privacy-safe diagnostic: no addresses, only yes/no facts. */
        fun detail(): String {
            val c = selected ?: return "candidates=$candidateCount selected=none"
            return "transport=${c.transport.name.lowercase()} " +
                "candidates=$candidateCount " +
                "globalIpv6Address=${if (c.hasGlobalV6Address) "yes" else "no"} " +
                "defaultIpv6Route=${if (c.hasDefaultV6Route) "yes" else "no"} " +
                "nat64=${if (c.hasNat64Prefix) "yes" else "no"} " +
                "selected=${c.selectionReason}"
        }
    }

    /** Pick the candidate protected sockets will use; pure and testable. */
    fun select(candidates: List<Candidate>): Candidate? =
        candidates.maxByOrNull { it.score }

    fun stateOf(candidates: List<Candidate>): Snapshot {
        val selected = select(candidates)
        return Snapshot(
            state = when {
                selected == null -> State.UNKNOWN
                selected.hasIpv6 -> State.ON
                else -> State.OFF
            },
            candidateCount = candidates.size,
            selected = selected,
        )
    }

    /**
     * True only for a usable global IPv6 address. Link-local, loopback,
     * any-local, multicast, site-local and unique-local (fc00::/7) do not
     * prove an IPv6 route to the internet.
     */
    fun isGlobalIpv6(address: InetAddress): Boolean {
        if (address !is Inet6Address) return false
        if (address.isLinkLocalAddress || address.isLoopbackAddress ||
            address.isAnyLocalAddress || address.isMulticastAddress ||
            address.isSiteLocalAddress
        ) return false
        val first = address.address.firstOrNull()?.toInt()?.and(0xff) ?: return false
        if (first == 0xfc || first == 0xfd) return false // unique-local fc00::/7
        return true
    }

    /** Pure check, unit-testable without Android. */
    fun hasIpv6(addresses: List<InetAddress>, hasDefaultV6Route: Boolean): Boolean =
        hasDefaultV6Route || addresses.any { isGlobalIpv6(it) }

    fun snapshot(context: Context): Snapshot = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
            ?: return Snapshot(State.UNKNOWN, 0, null)
        val active = cm.activeNetwork
        val candidates = cm.allNetworks.mapNotNull { network ->
            val caps = cm.getNetworkCapabilities(network) ?: return@mapNotNull null
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ) return@mapNotNull null
            val links = cm.getLinkProperties(network) ?: return@mapNotNull null
            Candidate(
                transport = when {
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Transport.WIFI
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Transport.ETHERNET
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Transport.MOBILE
                    else -> Transport.OTHER
                },
                isActive = network == active,
                validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                hasGlobalV6Address = usableAddresses(links).any { isGlobalIpv6(it) },
                hasDefaultV6Route = links.routes.any { route ->
                    route.destination.prefixLength == 0 &&
                        route.destination.address is Inet6Address
                },
                hasNat64Prefix = nat64Prefix(links) != null,
            )
        }
        stateOf(candidates)
    }.getOrDefault(Snapshot(State.UNKNOWN, 0, null))

    fun state(context: Context): State = snapshot(context).state

    /**
     * Link addresses excluding deprecated/tentative/DAD-failed ones where
     * the platform exposes flags (API 30+); older platforms keep all.
     */
    private fun usableAddresses(links: LinkProperties): List<InetAddress> =
        links.linkAddresses.filter { link ->
            if (Build.VERSION.SDK_INT < 30) {
                true
            } else {
                // IFA_F_TENTATIVE 0x40, IFA_F_DADFAILED 0x08,
                // IFA_F_DEPRECATED 0x20 (linux if_addr.h).
                link.flags and (0x40 or 0x08 or 0x20) == 0
            }
        }.map { it.address }

    private fun nat64Prefix(links: LinkProperties): String? =
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching { links.nat64Prefix?.toString() }.getOrNull()
        } else {
            null
        }
}
