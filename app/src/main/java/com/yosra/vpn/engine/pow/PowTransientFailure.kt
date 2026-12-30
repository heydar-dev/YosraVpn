package com.yosra.vpn.engine.pow

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Transient vs proven-dead failure (Heydar 31 Dec): a gateway that
 * fails a scan while the network is momentarily down must not be
 * permanently rejected/blacklisted/evicted. It stays eligible and
 * is rechecked in the next scan/recovery; remembered-good gateways
 * are retained. Only a failure while the network is up counts as
 * evidence against the gateway itself.
 */
internal object PowTransientFailure {
    /** No non-VPN network with internet capability right now. */
    fun isNetworkDown(context: Context): Boolean {
        val cm = context.applicationContext
            .getSystemService(ConnectivityManager::class.java) ?: return false
        val any = cm.allNetworks.any { net ->
            val caps = cm.getNetworkCapabilities(net) ?: return@any false
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
        return !any
    }

    /** Pure: timeout/no-answer while network down is transient. */
    fun isTransient(reason: String, networkDown: Boolean): Boolean {
        if (networkDown) return true
        val r = reason.lowercase()
        return "network is unreachable" in r || "no route to host" in r ||
            "network changed" in r || "connection reset" in r && "timeout" in r
    }

    fun backoffMs(cycle: Int): Long = when (cycle) {
        0 -> 5_000L
        1 -> 10_000L
        2 -> 20_000L
        else -> 30_000L
    }

    const val MAX_TRANSIENT_CYCLES = 4
}
