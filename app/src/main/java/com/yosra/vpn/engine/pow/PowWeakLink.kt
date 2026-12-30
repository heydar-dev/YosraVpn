package com.yosra.vpn.engine.pow

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build

/**
 * Weak-link (mobile data) adaptation. Heydar 31 Dec: run 183 is
 * excellent on home WiFi, terrible on weak mobile data. Cause in
 * code: five standby cores (slot 0 a thorough pool scan), Fast
 * background search, 15s health + standby probes and 2MB speed
 * samples all compete on the weak link, while 6s TLS / 8s data-proof
 * / 12s cached budgets falsely reject slow-but-alive gateways.
 *
 * Auto (default): cellular, or a link reporting low bandwidth /
 * low signal, is weak; WiFi/ethernet keep every current value
 * exactly. Manual on/off in settings overrides detection.
 */
internal object PowWeakLink {
    data class Profile(
        val weak: Boolean,
        val reason: String,
        val standbyTarget: Int,
        val standbyStaggerMs: Long,
        val standbyStartDelayMs: Long,
        val healthIntervalMs: Long,
        val healthStrikes: Int,
        val probeBudgetMs: Long,
        val probeMinBytes: Long,
        val tlsBudgetMs: Long,
        val speedSampleBytes: Long,
        val effectiveMinKbpsCap: Int,
        val poolTarget: Int,
        val poolScanMs: Long,
        val poolIdleMin: Int,
        val poolIdleMs: Long,
        val cachedBudgetMs: Long,
        val cachedTotalMs: Long,
        val dataProofMs: Long,
        val mtuCap: Int,
        val tcpBufferCapKb: Int,
    )

    fun profile(weak: Boolean, reason: String = ""): Profile = if (!weak) {
        Profile(
            weak = false, reason = reason,
            standbyTarget = 5, standbyStaggerMs = 15_000L, standbyStartDelayMs = 0L,
            healthIntervalMs = 15_000L, healthStrikes = 2,
            probeBudgetMs = 6_000L, probeMinBytes = 8_192L, tlsBudgetMs = 6_000L,
            speedSampleBytes = 2_000_000L, effectiveMinKbpsCap = Int.MAX_VALUE,
            poolTarget = 10, poolScanMs = 45_000L, poolIdleMin = 5, poolIdleMs = 10_000L,
            cachedBudgetMs = 6_000L, cachedTotalMs = 12_000L, dataProofMs = 8_000L,
            mtuCap = Int.MAX_VALUE, tcpBufferCapKb = Int.MAX_VALUE,
        )
    } else {
        Profile(
            weak = true, reason = reason,
            // Two prepared tunnels are enough insurance; five cores
            // saturate a weak uplink with keepalives/scans.
            standbyTarget = 2, standbyStaggerMs = 60_000L, standbyStartDelayMs = 45_000L,
            healthIntervalMs = 20_000L, healthStrikes = 3,
            probeBudgetMs = 12_000L, probeMinBytes = 2_048L, tlsBudgetMs = 12_000L,
            speedSampleBytes = 512_000L, effectiveMinKbpsCap = 150,
            poolTarget = 4, poolScanMs = 25_000L, poolIdleMin = 3, poolIdleMs = 6_000L,
            cachedBudgetMs = 12_000L, cachedTotalMs = 24_000L, dataProofMs = 16_000L,
            mtuCap = 1_280, tcpBufferCapKb = 128,
        )
    }

    /** Pure decision, unit-tested. signalStrength: 0..4 or -1 unknown. */
    fun decide(
        mode: String,
        cellular: Boolean,
        wifiOrEthernet: Boolean,
        downstreamKbps: Int,
        upstreamKbps: Int,
        signalStrength: Int,
    ): Profile {
        when (mode.trim().lowercase()) {
            PowEngineSettings.WEAK_LINK_ON -> return profile(true, "manual on")
            PowEngineSettings.WEAK_LINK_OFF -> return profile(false, "manual off")
        }
        if (cellular) return profile(true, "cellular")
        if (!wifiOrEthernet) return profile(false, "unknown transport")
        if (downstreamKbps in 1 until 2_000 || upstreamKbps in 1 until 500) {
            return profile(true, "low reported bandwidth down=${downstreamKbps}kbps up=${upstreamKbps}kbps")
        }
        if (signalStrength in 0..1) return profile(true, "low signal=$signalStrength")
        return profile(false, "wifi/ethernet")
    }

    fun detect(context: Context, settings: PowEngineSettings): Profile {
        val cm = context.applicationContext
            .getSystemService(ConnectivityManager::class.java)
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            ?: cm?.allNetworks?.firstNotNullOfOrNull { net ->
                cm.getNetworkCapabilities(net)?.takeIf { c ->
                    !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                        c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                }
            }
        if (caps == null) {
            return decide(settings.weakLinkMode, false, false, 0, 0, -1)
        }
        val signal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            caps.signalStrength
        } else {
            -1
        }
        return decide(
            mode = settings.weakLinkMode,
            cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
            wifiOrEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
            downstreamKbps = caps.linkDownstreamBandwidthKbps,
            upstreamKbps = caps.linkUpstreamBandwidthKbps,
            signalStrength = signal,
        )
    }
}
