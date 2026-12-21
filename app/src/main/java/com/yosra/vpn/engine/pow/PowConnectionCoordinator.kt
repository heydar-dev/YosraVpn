// YosraVpn EoW.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

package com.yosra.vpn.engine.pow

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.telephony.SubscriptionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.system.Os
import com.yosra.vpn.core.ConnectionStateStore
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import com.yosra.vpn.mci.DomesticDirect
import com.yosra.vpn.settings.NetworkGuardStore
import com.yosra.vpn.settings.AdvancedSettingsData
import com.yosra.vpn.settings.CONNECTION_MODE_PROXY
import com.yosra.vpn.settings.TunBackend
import com.yosra.vpn.vpn.TunStats
import com.yosra.vpn.vpn.VpnPauseStore
import com.yosra.vpn.vpn.NetworkFingerprintResolver
import com.yosra.vpn.engine.exit.ExitProvider
import com.yosra.vpn.engine.exit.GateExit
import java.util.Locale
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

class PowConnectionCoordinator(
    private val service: VpnService,
) {
    private val appContext = service.applicationContext
    private val h2NetworkResolver by lazy { NetworkFingerprintResolver(appContext) }
    private var tunBackend = TunBackend.HEV
    private val store = PowEngineStore.get(appContext)
    private val lifecycle = Mutex()
    private val retuneMutex = Mutex()
    private val probeMutex = Mutex()
    private val networkVerificationMutex = Mutex()
    @Volatile private var qualityScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stopRequested = AtomicBoolean(false)
    private val retuning = AtomicBoolean(false)
    private val innerCallbacksArmed = AtomicBoolean(true)
    private val qualityRetunes = AtomicInteger(0)
    private val crashRecovers = AtomicInteger(0)
    private val sessionGeneration = AtomicInteger(0)
    private val psiphonGeneration = AtomicInteger(0)
    private val psiphonClientGeneration = AtomicInteger(0)
    private val masquePath = PowMasquePath()
    private val txBytes = AtomicLong(0L)
    private val rxBytes = AtomicLong(0L)
    private val txPackets = AtomicLong(0L)
    private val rxPackets = AtomicLong(0L)
    @Volatile private var psiphon: PowPsiphonClient? = null
    @Volatile private var lastPsiphonConfig = ""
    private val sidecar by lazy {
        PowPsiphonSidecar(service) { sent, received ->
            if (sent > 0) {
                txBytes.addAndGet(sent)
                txPackets.incrementAndGet()
            }
            if (received > 0) {
                rxBytes.addAndGet(received)
                rxPackets.incrementAndGet()
            }
        }
    }

    private val ghostInner by lazy {
        PowGhostInner(service) { sent, received ->
            if (sent > 0) {
                txBytes.addAndGet(sent)
                txPackets.incrementAndGet()
            }
            if (received > 0) {
                rxBytes.addAndGet(received)
                rxPackets.incrementAndGet()
            }
        }
    }
    /** True while the relay points at the ghost Psiphon instead of tunnel 1. */
    @Volatile private var ghostServing = false
    private val ghostFinishing = AtomicBoolean(false)

    @Volatile private var tunFd: ParcelFileDescriptor? = null
    @Volatile private var ownsTun = false
    @Volatile private var proxyMode = false
    @Volatile private var socksPort = PowCoreConfig.SOCKS_PORT
    @Volatile private var outerThread: Thread? = null
    @Volatile private var masquePeerSelectedAtMs: Long? = null
    @Volatile private var outerCommitted = false
    @Volatile private var directPsiphon = false
    @Volatile private var warpOnly = false
    /**
     * Chained-exit entry: this coordinator only raises the WARP leg for the
     * Xray Auto exit dialling through it. The VPN service owns connection
     * state, health and recovery, so this mode publishes neither Connected
     * nor its own session watch (watchdog / quality / network restore).
     */
    @Volatile private var chainEntryMode = false
    /** User picked 'Psiphon only': no EoW core/WARP leg at all, for connect and every retune. */
    @Volatile private var psiphonOnly = false
    /** Session exit is Riseup / VPN Gate riding the WARP carrier SOCKS. */
    @Volatile private var gateMode = false
    @Volatile private var gateExit: GateExit? = null
    /** Country the live gate exit verified as; "" until it connects. */
    @Volatile private var gateObservedCountry = ""
    /** Relay the last gate exit used, deprioritised on the next rebuild. */
    @Volatile private var lastGateRelay: String? = null
    @Volatile private var innerReady = false
    @Volatile private var routing = false
    @Volatile private var activeTunnelProtocol = ""
    @Volatile private var regionPhase = false
    @Volatile private var regionPhaseTried = ""
    @Volatile private var regionPhaseBias = false
    @Volatile private var ladderIndex = 0
    @Volatile private var ladderAttempts = 0
    @Volatile private var connectedSignal: CompletableDeferred<Unit>? = null
    @Volatile private var innerAttempt: InnerAttempt? = null
    @Volatile private var currentSettings = PowEngineSettings.DEFAULT
    /** Carrier flipped to after repeated blackhole deaths (auto mode only). */
    @Volatile private var flippedCarrier: String? = null
    @Volatile private var blackholeStrikes = 0
    /** IPv6-off APN hint is shown at most once per connection. */
    @Volatile private var ipv6HintShown = false
    @Volatile private var idleProbeMisses = 0
    @Volatile private var idleIntervals = 0
    @Volatile private var startupSelecting = false
    @Volatile private var sessionMtu = PowTunRelayConfig.DEFAULT_MTU
    @Volatile private var qualityJob: Job? = null
    @Volatile private var watchdogJob: Job? = null
    @Volatile private var passiveJob: Job? = null
    @Volatile private var retuneSignal: CompletableDeferred<Unit>? = null
    @Volatile private var lastOuterProtocol = ""
    @Volatile private var wonTransport = ""
    @Volatile private var wonIp = ""
    @Volatile private var lastRetuneAt = 0L
    @Volatile private var baselineRttMs = 0L
    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile var notificationSink: ((Boolean) -> Unit)? = null
    @Volatile private var recentSamples: MutableList<Long> = mutableListOf()
    @Volatile private var ghostInFlight = AtomicBoolean(false)
    @Volatile private var lastStableAt = SystemClock.elapsedRealtime()
    @Volatile private var restoreJob: Job? = null
    private val restoreWaiting = AtomicBoolean(false)
    private val restoreAttempts = AtomicInteger(0)
    private val restoreFailures = AtomicInteger(0)
    /** Ignore VPN-up / link callbacks as path-loss until first settle after ready. */
    @Volatile private var connectGraceUntilMs = 0L
    @Volatile private var lastRadioIdentity: PowRadioIdentity? = null
    @Volatile private var simSwitchJob: Job? = null
    private val simSwitchInFlight = AtomicBoolean(false)
    private var subscriptionsCallback: SubscriptionManager.OnSubscriptionsChangedListener? = null
    private var watchdogTx = -1L
    private var watchdogRx = -1L
    private var watchdogProcessMisses = 0
    private var watchdogStallStrikes = 0
    private val psiphonTunnelCount = AtomicInteger(0)
    @Volatile private var zeroTunnelJob: Job? = null

    val tunAddress: PowTun2Socks.PrivateAddress
        get() = PowTun2Socks.privateAddress

    fun isRetuning(): Boolean = retuning.get()

    fun isAwaitingNetworkRestore(): Boolean = restoreWaiting.get()

    fun isHealthyPath(): Boolean =
        !stopRequested.get() &&
            innerReady &&
            (warpOnly || (gateMode && gateExit?.isRunning() == true) || psiphonTunnelCount.get() > 0) &&
            (proxyMode || PowTun2Socks.isRunning) &&
            (directPsiphon || (PowNative.isRunning() && PowNative.isReady()))

    fun isRunning(): Boolean {
        if (retuning.get()) {
            return !stopRequested.get() && (proxyMode || PowTun2Socks.isRunning)
        }
        return innerReady &&
            (proxyMode || PowTun2Socks.isRunning) &&
            (directPsiphon || PowNative.isRunning())
    }

    fun isOuterRunning(): Boolean = PowNative.isRunning()

    fun isRelayRunning(): Boolean = proxyMode || PowTun2Socks.isRunning

    fun socksPort(): Int = socksPort

    fun isChainEntry(): Boolean = chainEntryMode

    /** Store settings with the chain-entry WARP-only exit forced (never persisted). */
    private fun effectiveStoreSettings(): PowEngineSettings =
        if (chainEntryMode) {
            store.snapshot().copy(exitMode = PowEngineSettings.EXIT_WARP)
        } else {
            store.snapshot()
        }

    private fun tunByteTotal(): Long = runCatching {
        val stats = tunStats()
        stats.txBytes + stats.rxBytes
    }.getOrDefault(0L)

    fun tunStats(): TunStats {
        if (!proxyMode) {
            val tun = PowTun2Socks.stats()
            if (tun != TunStats.ZERO) return tun
        }
        return TunStats(
            txPackets = txPackets.get(),
            txBytes = txBytes.get(),
            rxPackets = rxPackets.get(),
            rxBytes = rxBytes.get(),
        )
    }

    suspend fun connect(
        settings: AdvancedSettingsData,
        backend: TunBackend,
        establishTun: (PowTun2Socks.PrivateAddress, Int) -> ParcelFileDescriptor?,
        chainEntry: Boolean = false,
    ) {
        stop()
        chainEntryMode = chainEntry
        coroutineContext.ensureActive()
        qualityScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        tunBackend = backend
        DomesticDirect.ensure(appContext)
        val iranOn = NetworkGuardStore.get(appContext).snapshot().iranDirect
        DomesticDirect.applyEnabled(iranOn)
        PowSocksConnectOnly.setDomesticDirect(iranOn)
        PowDnsWarm.resetSchedule()
        stopRequested.set(false)
        sessionGeneration.incrementAndGet()
        txBytes.set(0L)
        rxBytes.set(0L)
        txPackets.set(0L)
        rxPackets.set(0L)
        innerReady = false
        psiphonTunnelCount.set(0)
        cancelZeroTunnelTimeout()
        routing = false
        outerCommitted = false
        warpOnly = false
        directPsiphon = false
        psiphonOnly = false
        gateMode = false
        gateObservedCountry = ""
        lastGateRelay = null
        sessionMtu = PowTunRelayConfig.DEFAULT_MTU
        activeTunnelProtocol = ""
        lastOuterProtocol = ""
        wonTransport = ""
        wonIp = ""
        baselineRttMs = 0L
        recentSamples = mutableListOf()
        lastStableAt = SystemClock.elapsedRealtime()
        lastRetuneAt = 0L
        qualityRetunes.set(0)
        crashRecovers.set(0)
        ipv6HintShown = false
        currentSettings = PowCarrierFlip.effectiveSettings(effectiveStoreSettings(), flippedCarrier)
        startupSelecting = true
        // Chain entry is proxy-only on the native core's own SOCKS port, so
        // Xray dials 127.0.0.1:CHAIN_SOCKS_PORT directly (no relay singleton,
        // no TUN). That port must stay distinct from the Xray SOCKS inbound.
        proxyMode = chainEntryMode || settings.connectionMode == CONNECTION_MODE_PROXY
        socksPort = when {
            chainEntryMode -> PowCoreConfig.CHAIN_SOCKS_PORT
            proxyMode -> settings.socksPort
            else -> PowCoreConfig.SOCKS_PORT
        }
        PowLiveExit.reset()
        armRegionPhase()
        ladderIndex = rememberedLadderStart()
        ladderAttempts = 0
        if (!PowNative.available) {
            error(PowNative.unavailableReason)
        }
        try {
            coroutineScope {
                val expired = PowCoreConfig.expireStalePathMemory(appContext)
                if (expired > 0) {
                    AppLogRepository.info(
                        LogSource.POW,
                        "Dropped $expired stale WARP endpoint cache(s) so the next hop can be measured again",
                    )
                }
                PowStatusStore.update(PowPhase.STARTING, 5, "Starting Yosra EoW")
                // Bounded stabilised sampling: mobile IPv6 was seen
                // flapping ON/OFF between attempts, and a single sample
                // right after the previous TUN teardown can catch the
                // prefix mid-withdrawal. OFF needs two consecutive
                // candidate samples, transient no-network stays UNKNOWN,
                // and every transition is logged.
                val ipv6Stabilised = NetworkIpv6.snapshotStable(appContext) { line ->
                    AppLogRepository.info(LogSource.POW, line)
                }
                val ipv6Snapshot = ipv6Stabilised.snapshot
                val ipv6State = ipv6Snapshot.state
                PowStatusStore.note(
                    "Network IPv6 " + when (ipv6State) {
                        NetworkIpv6.State.ON -> "on"
                        NetworkIpv6.State.OFF -> "off"
                        NetworkIpv6.State.UNKNOWN -> "unknown"
                    } + " · " + ipv6Snapshot.detail(),
                )
                AppLogRepository.info(
                    LogSource.POW,
                    "Network IPv6 state=$ipv6State samples=" +
                        ipv6Stabilised.samples.joinToString(",") { it.state.name } +
                        " " + ipv6Snapshot.detail(),
                )
                val carrierLabel = when (effectiveStoreSettings().validated().carrierChoice) {
                    PowCoreConfig.CHOICE_AUTO -> "auto (H3 first, H2 fallback)"
                    PowCoreConfig.CHOICE_MASQUE_H2 -> "MASQUE HTTP/2"
                    PowCoreConfig.CHOICE_MASQUE_H3 -> "MASQUE HTTP/3"
                    PowCoreConfig.CHOICE_MASQUE_H3_EXPERIMENTAL -> "MASQUE HTTP/3 experimental"
                    PowCoreConfig.CHOICE_MASQUE_H3_OVER_H2 -> "H3-over-H2"
                    PowCoreConfig.CHOICE_WIREGUARD -> "WireGuard"
                    else -> "WARP-in-WARP"
                }
                PowStatusStore.note(
                    "Carrier type $carrierLabel" +
                        if (PowCarrierFlip.autoCarrier(effectiveStoreSettings())) {
                            if (PowCarrierFlip.flipAllowed(effectiveStoreSettings())) " · flip on blackhole" else " · flip off"
                        } else "",
                )
                AppLogRepository.info(
                    LogSource.POW,
                    "Carrier type=$carrierLabel flipOnBlackhole=" +
                        PowCarrierFlip.flipAllowed(effectiveStoreSettings()),
                )
                if (PowCarrierFlip.carrierOfRecipe(currentSettings.linkRecipe) != null) {
                    PowStatusStore.note(
                        "MASQUE data check " +
                            (if (currentSettings.masqueDataCheck) "on (${currentSettings.masqueValidateSecs}s)" else "off") +
                            " · keepalive ${currentSettings.h2KeepaliveSecs}s/${currentSettings.h2KeepaliveTimeoutSecs}s",
                    )
                    AppLogRepository.info(
                        LogSource.POW,
                        "MASQUE data check=${currentSettings.masqueDataCheck} " +
                            "validate=${currentSettings.masqueValidateSecs}s keepalive=" +
                            "${currentSettings.h2KeepaliveSecs}s/${currentSettings.h2KeepaliveTimeoutSecs}s",
                    )
                }
                if (!proxyMode) {
                    PowTun2Socks.selectPrivateAddress()
                    sessionMtu = PowTunRelayConfig.mtuForChain(
                        currentSettings.tunMtu,
                        underlyingLinkMtu(),
                        PowTunRelayConfig.MAX_CUSTOM_MTU,
                    )
                }
                psiphonOnly = currentSettings.exitMode == PowEngineSettings.EXIT_PSIPHON
                gateMode = currentSettings.usesGateExit && !chainEntryMode
                if (gateMode) {
                    AppLogRepository.info(
                        LogSource.POW,
                        "EoW exit: ${gateExitLabel()} over WARP" +
                            gateCountrySuffix(currentSettings.requestedExitCountry),
                    )
                }
                var outer = if (psiphonOnly) {
                    AppLogRepository.info(LogSource.POW, "Exit: Psiphon only - WARP leg skipped")
                    null
                } else {
                    PowNative.attach(service)
                    raiseOuterLeg(
                        scanMode = PowCoreConfig.normalizeScanMode(currentSettings.scanMode),
                    )
                }
                if (outer != null && PowCarrierFlip.autoCarrier(effectiveStoreSettings())) {
                    PowCarrierFlip.carrierOfRecipe(currentSettings.linkRecipe)?.let { carrier ->
                        PowStatusStore.note(
                            "Carrier priority result: ${carrier.uppercase()} carried data",
                        )
                    }
                }
                if (outer == null && chainEntryMode && !psiphonOnly &&
                    !PowCarrierFlip.autoCarrier(effectiveStoreSettings())
                ) {
                    // Chain entry only: the user's manual carrier (e.g.
                    // WireGuard on a UDP-blocking network) must not kill
                    // Xray before config testing. Fall back to the auto
                    // H3-first Auto for the entry leg only; direct EoW
                    // still respects the manual choice.
                    AppLogRepository.warning(
                        LogSource.POW,
                        "Chain entry carrier $carrierLabel did not come up; " +
                            "falling back to auto MASQUE (H3 first) for the WARP entry",
                    )
                    PowStatusStore.note(
                        "Chain entry fallback: $carrierLabel failed, trying auto MASQUE H3 first",
                        true,
                    )
                    flippedCarrier = null
                    currentSettings = effectiveStoreSettings()
                        .copy(carrierChoice = PowCoreConfig.CHOICE_AUTO)
                        .validated()
                    outer = raiseOuterLeg(
                        scanMode = PowCoreConfig.normalizeScanMode(currentSettings.scanMode),
                    )
                    if (outer != null) {
                        PowStatusStore.note("Chain entry fallback result: WARP entry up via auto carrier")
                    }
                }
                if (outer == null && !psiphonOnly &&
                    (PowCarrierFlip.autoCarrier(currentSettings) ||
                        PowCarrierFlip.autoCarrier(effectiveStoreSettings()))
                ) {
                    // H3-first Auto: H3 greeted but carried nothing (or
                    // never came up), so H2 gets the same scan and
                    // data-pass check before giving up. (After a blackhole
                    // flip the order is reversed for that attempt.) The
                    // blackhole flip switch only governs flipping during a
                    // live session, not this initial priority fallback, and
                    // this fallback does not demote H3 on the next connect:
                    // Auto always starts H3-first again.
                    val current = PowCarrierFlip.carrierOfRecipe(currentSettings.linkRecipe)
                    if (current != null) {
                        val other = PowCarrierFlip.autoFallbackCarrier(current)
                        AppLogRepository.warning(
                            LogSource.POW,
                            "MASQUE ${current.uppercase()} carried nothing; trying ${other.uppercase()}",
                        )
                        PowStatusStore.note(
                            "Carrier priority: ${current.uppercase()} carried nothing, trying ${other.uppercase()}",
                        )
                        noteIpv6HintIfNeeded("carrier carried nothing")
                        val autoBase = if (PowCarrierFlip.autoCarrier(currentSettings)) {
                            currentSettings
                        } else {
                            effectiveStoreSettings()
                        }
                        currentSettings = PowCarrierFlip.effectiveSettings(autoBase, other)
                        outer = raiseOuterLeg(
                            scanMode = PowCoreConfig.normalizeScanMode(currentSettings.scanMode),
                        )
                        PowStatusStore.note(
                            if (outer != null) {
                                "Carrier priority result: ${other.uppercase()} carried data"
                            } else {
                                "Carrier priority result: neither H3 nor H2 carried data"
                            },
                        )
                        if (outer != null) blackholeStrikes = 0
                    }
                }
                if (outer != null) rankGatewayThroughput()
                val chain = currentSettings.chainPsiphon
                val carriedH3 = currentSettings.linkRecipe == PowCoreConfig.RECIPE_MASQUE_H3_OVER_H2
                val experimentalH3 = carriedH3 ||
                    currentSettings.linkRecipe == PowCoreConfig.RECIPE_MASQUE_H3_EXPERIMENTAL
                val h3Path = if (carriedH3) "encapsulated H3 over H2" else "native H3"
                if (outer == null && (!chain || (experimentalH3 && !psiphonOnly))) {
                    noteIpv6HintIfNeeded("WARP carried no data")
                    error("WARP did not come up")
                }
                val outerName: String
                if (!chain && gateMode) {
                    // Riseup / VPN Gate exit: OpenVPN dials out through the
                    // WARP carrier SOCKS (CHAIN_SOCKS_PORT) and serves the
                    // session SOCKS itself, exactly where Psiphon would sit.
                    outerName = outer ?: error("WARP did not come up")
                    startGateExit()
                    ensureActive()
                    if (!proxyMode) {
                        openDeviceTun(establishTun)
                        val fd = tunFd ?: error("VPN interface missing")
                        PowStatusStore.update(
                            PowPhase.BRIDGING,
                            90,
                            "Routing device traffic through Yosra EoW · ${gateExitLabel()}" +
                                gateCountrySuffix(gateObservedCountry),
                        )
                        if (!PowSocksConnectOnly.start(PowCoreConfig.TUN_SOCKS_PORT, socksPort)) {
                            error("Could not start whole-device routing")
                        }
                        if (!PowTun2Socks.start(
                                service,
                                fd,
                                PowCoreConfig.TUN_SOCKS_PORT,
                                sessionMtu,
                                tunAddress,
                                tunBackend,
                                udp = false,
                                tcpBufferKb = currentSettings.tunTcpBufferKb,
                            )
                        ) {
                            PowSocksConnectOnly.stop()
                            error("Could not start whole-device routing")
                        }
                        routing = true
                    }
                    PowLiveExit.publish(socksPort, warp = false)
                } else if (!chain) {
                    outerName = outer ?: "WARP"
                    if (!proxyMode) openDeviceTun(establishTun)
                    finishWithoutPsiphon()
                } else {
                directPsiphon = outer == null
                outerName = outer ?: "Psiphon"
                if (directPsiphon && !psiphonOnly) {
                    AppLogRepository.warning(
                        LogSource.POW,
                        "No WARP transport came up; Psiphon will connect on its own",
                    )
                }
                // directPsiphon is only known now: pick the ladder, start
                // strategy and region for this leg.
                armRegionPhase()
                ladderIndex = rememberedLadderStart()
                ladderAttempts = 0
                logPsiphonPlan()
                ensureActive()
                PowStatusStore.update(
                    PowPhase.INNER,
                    55,
                    if (directPsiphon) "Starting Psiphon directly" else "Starting Psiphon through $outerName",
                    outerLabel = outerName,
                )
                if (!connectPsiphonThroughLadder()) {
                    if (experimentalH3 && !directPsiphon) {
                        AppLogRepository.warning(LogSource.POW, "H3 diagnostic: D Psiphon timed out after H3 payload validation")
                    }
                    error("Psiphon did not connect in time")
                }
                if (experimentalH3 && !directPsiphon) {
                    AppLogRepository.info(LogSource.POW, "H3 diagnostic: D Psiphon connected through $h3Path")
                }
                ensureActive()
                selectStartupDownloadPath()
                ensureActive()
                if (!proxyMode) {
                    openDeviceTun(establishTun)
                    val fd = tunFd ?: error("VPN interface missing")
                    PowStatusStore.update(PowPhase.BRIDGING, 90, "Routing device traffic through Yosra EoW")
                    if (!PowSocksConnectOnly.start(PowCoreConfig.TUN_SOCKS_PORT, socksPort)) {
                        error("Could not start whole-device routing")
                    }
                    if (!PowTun2Socks.start(
                            service,
                            fd,
                            PowCoreConfig.TUN_SOCKS_PORT,
                            sessionMtu,
                            tunAddress,
                            tunBackend,
                            udp = false,
                            tcpBufferKb = currentSettings.tunTcpBufferKb,
                        )
                    ) {
                        PowSocksConnectOnly.stop()
                        error("Could not start whole-device routing")
                    }
                    routing = true
                }
                }
                innerReady = true
                startupSelecting = false
                recordLadderWinner()
                maybeStartSidecar()
                if (!chainEntryMode) rememberConnectedMode()
                val ready = readyLine()
                PowStatusStore.update(PowPhase.CONNECTED, 100, ready, outerLabel = outerName)
                AppLogRepository.success(LogSource.POW, ready)
                if (!warpOnly && !gateMode && currentSettings.psiphonStrategy != "auto") {
                    val port = socksPort
                    val client = psiphonClientGeneration.get()
                    qualityScope.launch {
                        val result = PowPathProbe.verifyManualHttps(port)
                        if (client == psiphonClientGeneration.get() && !stopRequested.get()) {
                            AppLogRepository.info(LogSource.POW, "Psiphon HTTPS test: $result")
                        }
                    }
                }
                // Arm before markConnected: VPN-up callbacks race the service's second
                // markConnected and must not treat TUN bring-up as path loss.
                connectGraceUntilMs = SystemClock.elapsedRealtime() + CONNECT_GRACE_MS
                // Chain entry: the Xray exit is not up yet; the service marks
                // Connected only after its own candidate probe passes, and its
                // health monitor owns recovery (no second session watch here).
                if (!chainEntryMode) ConnectionStateStore.markConnected()
            }
            if (!chainEntryMode) startSessionWatch()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { stop() }
            throw cancelled
        } catch (error: Throwable) {
            PowStatusStore.update(
                PowPhase.FAILED,
                0,
                error.message.orEmpty().ifBlank { "Yosra EoW connect failed" },
            )
            withContext(NonCancellable) { stop() }
            throw error
        }
    }

    suspend fun stop() {
        signalStop()
        sessionGeneration.incrementAndGet()
        cancelNetworkRestore()
        cancelQualityWork()
        connectedSignal?.cancel()
        unregisterNetworkCallback()
        qualityScope.coroutineContext[Job]?.cancelAndJoin()
        lifecycle.withLock { stopLocked() }
    }

    /**
     * Non-blocking stop signal. Safe from any thread and idempotent: marks the session as
     * stopping and asks the native core to abort an in-flight prepare (key race / cert
     * renewal) or outer tunnel right away, so loops and joins unwind instead of finishing
     * their current step first.
     */
    fun signalStop() {
        stopRequested.set(true)
        cancelZeroTunnelTimeout()
        psiphonTunnelCount.set(0)
        masquePath.reportUnavailable()
        innerAttempt?.connected?.cancel()
        connectedSignal?.cancel()
        retuneSignal?.cancel()
        runCatching { PowNative.abortPrepare() }
        runCatching { PowNative.stop() }
    }

    fun notifyPathLost(reason: String) {
        beginNetworkRestore(reason)
    }

    suspend fun recoverBehindTun(
        reason: String,
        force: Boolean = false,
        escalateCleanRestart: Boolean = false,
    ): Boolean {
        if (stopRequested.get()) return false
        if (!proxyMode && !PowTun2Socks.isRunning) return false
        return retuneMutex.withLock {
            if (stopRequested.get()) return@withLock false
            if (!force && isHealthyPath()) return@withLock true
            if (
                !restoreWaiting.get() &&
                crashRecovers.incrementAndGet() > PowQualityPolicy.MAX_CRASH_RECOVERS
            ) {
                AppLogRepository.warning(LogSource.POW, "Yosra EoW path refresh limit reached")
                return@withLock false
            }
            if (escalateCleanRestart) {
                // A failed reconnect must not loop on the same half-dead state
                // that a manual disconnect would have cleared: drop the second
                // tunnel, forget cached endpoints and force a full rebuild.
                AppLogRepository.warning(
                    LogSource.POW,
                    "Reconnect failed once — clean restart: clearing caches and rebuilding fully",
                )
                PowStatusStore.note("Reconnect: clean restart after failed attempt")
                runCatching { sidecar.stop() }
                crashRecovers.set(0)
                val forgotten = PowCoreConfig.forgetPathMemory(appContext)
                if (forgotten > 0) {
                    AppLogRepository.info(
                        LogSource.POW,
                        "Cleared $forgotten cached WARP endpoint(s) for clean restart",
                    )
                }
            }
            // Outer must accept SOCKS and actually forward traffic — isRunning alone can be a zombie.
            val outerAlive = !escalateCleanRestart && !psiphonOnly &&
                PowNative.isRunning() &&
                PowNative.isReady() &&
                outerProxyResponsive()
            val recovered = if (outerAlive) {
                AppLogRepository.info(LogSource.POW, "Outer still healthy — inner-only rebuild")
                retuneInnerOnly(reason)
            } else {
                AppLogRepository.info(LogSource.POW, "Outer down or SOCKS dead — full outer then Psiphon rebuild")
                retuneLocked(reason, quality = false)
            }
            if (recovered && currentSettings.optimizedMode) resetWatchdogBaseline()
            recovered
        }
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (
                    !PowNetworkRestore.shouldRetryOnAvailable(
                        waiting = restoreWaiting.get(),
                        stopRequested = stopRequested.get(),
                        pathReady = innerReady,
                    )
                ) {
                    return
                }
                AppLogRepository.info(LogSource.POW, "Network restored — retrying Yosra EoW now")
                restoreAttempts.set(0)
                scheduleRestoreAttempt("network restored", immediate = true)
            }

            override fun onLost(network: Network) {
                if (PowNetworkRestore.shouldVerifyOnLost(
                        sessionLive = sessionSupposedUp(),
                        retuning = retuning.get(),
                        stopRequested = stopRequested.get(),
                        paused = VpnPauseStore.isPaused(),
                    )) {
                    qualityScope.launch { verifyPathAfterNetworkChange() }
                }
            }
        }
        runCatching { cm.registerNetworkCallback(req, cb) }
        networkCallback = cb
        registerSubscriptionListener()
    }

    private fun registerSubscriptionListener() {
        if (subscriptionsCallback != null) return
        // OnSubscriptionsChangedListener() constructs Handler(Looper.myLooper()).
        // connect()/startSessionWatch run on DefaultDispatcher — must build on main.
        if (Looper.myLooper() == Looper.getMainLooper()) {
            registerSubscriptionListenerOnMain()
            return
        }
        val latch = CountDownLatch(1)
        var failure: Throwable? = null
        Handler(Looper.getMainLooper()).post {
            try {
                registerSubscriptionListenerOnMain()
            } catch (error: Throwable) {
                failure = error
            } finally {
                latch.countDown()
            }
        }
        if (!latch.await(5, TimeUnit.SECONDS)) {
            AppLogRepository.debug(LogSource.POW, "Subscription listener register timed out on main")
            return
        }
        failure?.let { throw it }
    }

    private fun registerSubscriptionListenerOnMain() {
        if (subscriptionsCallback != null) return
        val sm = appContext.getSystemService(SubscriptionManager::class.java) ?: return
        val listener = object : SubscriptionManager.OnSubscriptionsChangedListener() {
            override fun onSubscriptionsChanged() {
                if (stopRequested.get() || VpnPauseStore.isPaused() || retuning.get()) return
                val previous = lastRadioIdentity
                val current = PowCarrier.radioIdentity(appContext)
                // VPN bring-up fires this with no baseline — only learn identity, never wipe.
                if (previous == null) {
                    if (sessionSupposedUp()) {
                        lastRadioIdentity = current
                        AppLogRepository.debug(
                            LogSource.POW,
                            "Subscription event — baseline radio ${current.summary()}",
                        )
                    }
                    return
                }
                if (!current.isSimOrOperatorChange(previous)) return
                if (sessionSupposedUp() && !retuning.get() && !stopRequested.get()
                    && !VpnPauseStore.isPaused() && !restoreWaiting.get()
                ) {
                    scheduleSimSwitchReset("subscriptions changed")
                }
            }
        }
        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                sm.addOnSubscriptionsChangedListener(appContext.mainExecutor, listener)
            } else {
                @Suppress("DEPRECATION")
                sm.addOnSubscriptionsChangedListener(listener)
            }
        }
        if (registered.isFailure) {
            AppLogRepository.debug(
                LogSource.POW,
                "Subscription listener unavailable: ${registered.exceptionOrNull()?.message}",
            )
            return
        }
        subscriptionsCallback = listener
    }

    private fun unregisterSubscriptionListener() {
        val listener = subscriptionsCallback ?: return
        subscriptionsCallback = null
        val sm = appContext.getSystemService(SubscriptionManager::class.java) ?: return
        runCatching { sm.removeOnSubscriptionsChangedListener(listener) }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        cancelSimSwitchWork()
        unregisterSubscriptionListener()
        runCatching { appContext.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    /**
     * Record a blackhole death (handshake ok, data dead). After repeated
     * deaths in auto mode the carrier flips for the next reconnect.
     */
    /**
     * MASQUE greeted but carried no data and the network has no IPv6:
     * point at the APN protocol setting, which fixed this on Hamrah Aval.
     * Only when the user explicitly chose IPv6 (or Both) in the MASQUE
     * IP-type setting — on Auto/IPv4 the suggestion stays hidden.
     * Shown once per connection; engine behaviour is unchanged.
     */
    private fun noteIpv6HintIfNeeded(where: String) {
        if (ipv6HintShown) return
        if (!currentSettings.masqueUsesIpv6()) return
        if (NetworkIpv6.state(appContext) != NetworkIpv6.State.OFF) return
        ipv6HintShown = true
        PowStatusStore.note(
            "IPv6 hint: IPv6 is off on this network; suggestion: turning " +
                "IPv6 on in the APN (protocol IPv4/IPv6) may help",
        )
        AppLogRepository.warning(
            LogSource.POW,
            "IPv6 hint: IPv6 is off on the selected underlying network and the " +
                "carrier carried no data ($where). Suggestion: turning IPv6 on " +
                "in the APN (protocol IPv4/IPv6) may help; it is not guaranteed " +
                "to fix the connection. " + NetworkIpv6.snapshot(appContext).detail(),
        )
    }

    private fun noteBlackholeDeath(where: String) {
        noteIpv6HintIfNeeded(where)
        if (!PowCarrierFlip.flipAllowed(store.snapshot())) return
        blackholeStrikes += 1
        val current = wonTransport.takeIf {
            it == PowEngineSettings.CARRIER_H2 || it == PowEngineSettings.CARRIER_H3
        } ?: flippedCarrier
            ?: PowCarrierFlip.carrierOfRecipe(currentSettings.linkRecipe)
        val next = PowCarrierFlip.carrierAfterBlackhole(
            store.snapshot(),
            current,
            blackholeStrikes,
        )
        if (next != null) {
            flippedCarrier = next
            blackholeStrikes = 0
            currentSettings = PowCarrierFlip.effectiveSettings(effectiveStoreSettings(), flippedCarrier)
            AppLogRepository.warning(
                LogSource.POW,
                "MASQUE carrier flipped to ${next.uppercase()} after repeated blackhole ($where)",
            )
            PowStatusStore.note("Carrier flip to ${next.uppercase()}: blackhole ($where)")
        }
    }

    private fun beginNetworkRestore(reason: String) {
        if (stopRequested.get()) return
        if (!restoreWaiting.compareAndSet(false, true)) return
        innerReady = false
        restoreAttempts.set(0)
        restoreFailures.set(0)
        cancelQualityWork()
        publishReconnecting(reason)
        registerNetworkCallback()
        AppLogRepository.warning(LogSource.POW, "Yosra EoW waiting to reconnect: $reason")
        scheduleRestoreAttempt(reason, immediate = false)
    }

    private fun scheduleRestoreAttempt(reason: String, immediate: Boolean) {
        restoreJob?.cancel()
        val delayMs = if (immediate) 0L else PowNetworkRestore.delayMs(restoreAttempts.getAndIncrement())
        val session = sessionGeneration.get()
        restoreJob = qualityScope.launch {
            if (delayMs > 0L) delay(delayMs)
            if (stopRequested.get() || !restoreWaiting.get() || session != sessionGeneration.get()) return@launch
            val recovered = try {
                recoverBehindTun(
                    reason,
                    force = true,
                    escalateCleanRestart = PowNetworkRestore.shouldEscalate(restoreFailures.get()),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                false
            }
            if (stopRequested.get() || session != sessionGeneration.get()) return@launch
            if (recovered) {
                finishNetworkRestore()
            } else {
                restoreFailures.incrementAndGet()
                AppLogRepository.warning(
                    LogSource.POW,
                    "Yosra EoW reconnect missed ($reason); waiting for the next attempt",
                )
                if (!stopRequested.get() && restoreWaiting.get()) {
                    scheduleRestoreAttempt(reason, immediate = false)
                }
            }
        }
    }

    private fun finishNetworkRestore() {
        restoreWaiting.set(false)
        restoreAttempts.set(0)
        restoreFailures.set(0)
        crashRecovers.set(0)
        restoreJob = null
        publishConnected()
    }

    private fun cancelNetworkRestore() {
        restoreWaiting.set(false)
        restoreAttempts.set(0)
        restoreFailures.set(0)
        restoreJob?.cancel()
        restoreJob = null
        cancelSimSwitchWork()
        // The network callback stays registered for the session — push-based, costs nothing.
    }

    private fun publishReconnecting(reason: String) {
        if (stopRequested.get()) return
        if (!chainEntryMode) ConnectionStateStore.markConnecting()
        PowStatusStore.update(
            PowPhase.STARTING,
            8,
            PowNetworkRestore.statusDetail(reason),
        )
        if (!chainEntryMode) notificationSink?.invoke(false)
    }

    private fun publishConnected() {
        if (stopRequested.get()) return
        lastRadioIdentity = PowCarrier.radioIdentity(appContext)
        if (!chainEntryMode) {
            ConnectionStateStore.markConnecting()
            ConnectionStateStore.markConnected()
        }
        val outer = PowStatusStore.status.value.outerLabel.ifBlank {
            PowCoreConfig.outerLabel(lastOuterProtocol.ifBlank { store.rememberedOuterProtocol().orEmpty() })
        }
        val ready = readyLine()
        PowStatusStore.update(PowPhase.CONNECTED, 100, ready, outerLabel = outer)
        if (!chainEntryMode) {
            notificationSink?.invoke(true)
            startSessionWatch()
        }
    }

    private suspend fun retuneInnerOnly(reason: String): Boolean {
        if (stopRequested.get() || warpOnly) return !stopRequested.get() && warpOnly
        if (gateMode) return rebuildGateExit(reason)
        setRetuning(true)
        PowSocksConnectOnly.setFailFast(true)
        AppLogRepository.info(LogSource.POW, "Inner-only rebuild ($reason)")
        dropGhost("inner rebuild")
        innerReady = false
        return try {
            discardPsiphonClient()
            if (stopRequested.get()) return false
            delay(400)
            armRegionPhase(retune = true); ladderIndex = rememberedLadderStart(); ladderAttempts = 0
            val keepExit = PowRegions.egressRegion(currentSettings.exitCountryCode) != null
            if (!connectPsiphonThroughLadder(keepExit, retune = true)) {
                if (psiphonOnly) {
                    AppLogRepository.warning(LogSource.POW, "Psiphon-only rebuild timed out")
                    return false
                }
                AppLogRepository.warning(LogSource.POW, "Inner-only rebuild timeout — escalating to full handover")
                return retuneLocked(reason, quality = false)
            }
            if (stopRequested.get()) return false
            lastRetuneAt = SystemClock.elapsedRealtime()
            val sample = PowPathProbe.measureMsLite(socksPort)
            if (sample > 0L) {
                baselineRttMs = sample
                recordStrategyRtt(sample)
            }
            AppLogRepository.success(
                LogSource.POW,
                "Inner-only path rebuilt" + if (sample > 0L) " ${sample}ms" else "",
            )
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Throwable) {
            AppLogRepository.warning(LogSource.POW, "Inner-only failed: ${e.message}")
            false
        } finally {
            innerCallbacksArmed.set(true)
            PowSocksConnectOnly.setFailFast(false)
            setRetuning(false)
        }
    }

    /** Carrier still healthy: rebuild only the Riseup / VPN Gate exit on it. */
    private suspend fun rebuildGateExit(reason: String): Boolean {
        setRetuning(true)
        PowSocksConnectOnly.setFailFast(true)
        AppLogRepository.info(LogSource.POW, "EoW gate exit rebuild ($reason): ${gateExitLabel()}")
        innerReady = false
        return try {
            withContext(Dispatchers.IO) { stopGateExit() }
            if (stopRequested.get()) return false
            delay(400)
            startGateExit()
            if (stopRequested.get()) return false
            innerReady = true
            lastRetuneAt = SystemClock.elapsedRealtime()
            val sample = PowPathProbe.measureMsLite(socksPort)
            if (sample > 0L) baselineRttMs = sample
            AppLogRepository.success(
                LogSource.POW,
                "EoW gate exit rebuilt: ${gateExitLabel()}" + gateCountrySuffix(gateObservedCountry) +
                    if (sample > 0L) " ${sample}ms" else "",
            )
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            AppLogRepository.warning(LogSource.POW, "EoW gate exit rebuild failed: ${error.message}")
            false
        } finally {
            PowSocksConnectOnly.setFailFast(false)
            setRetuning(false)
        }
    }

    private fun scanPulse(message: String): String {
        val scanning = message.startsWith("Scanning ")
        val body = if (scanning) {
            message.removePrefix("Scanning ").substringBefore(" via")
        } else {
            message.removePrefix("Rejected ").substringBefore(":")
        }
        val why = when {
            scanning -> "trying"
            message.contains("status 400") -> "400"
            message.contains("ACCESS_DENIED") -> "access-denied"
            message.contains("CERTIFICATE") -> "certificate"
            message.contains("timeout") -> "timeout"
            message.contains("reset") -> "reset"
            message.contains("unexpected EOF") -> "eof"
            else -> "other"
        }
        return "Scan $body $why"
    }

    private fun stageLine(message: String): String? = when {
        message.startsWith("Key:") -> message.removePrefix("Key:").trim().let { "Key $it" }
        message.startsWith("${PowCoreConfig.H3_NEW_METHOD_LABEL}: ") -> message
        // Clean-list contents are diagnostic only: raw log, not a step.
        message.startsWith("Clean HTTP/2 list:") -> null
        message.startsWith("Clean HTTP/2 list is empty. Starting") -> "Clean list empty. HTTP/2 scan is starting."
        message.startsWith("Trying saved clean address") -> message
        message.startsWith("Saved clean address accepted") -> message
        message.startsWith("Saved clean address rejected") -> message
        message.startsWith("Every saved address failed. Scan was not started") -> message
        message.startsWith("Every saved address failed. Starting") -> "Saved addresses failed. HTTP/2 scan is starting."
        message.startsWith("Scanning HTTP/2") -> message
        message.startsWith("Saved clean HTTP/2 address") -> message
        message.startsWith("Scanning ") -> scanPulse(message)
        message.startsWith("Rejected ") -> scanPulse(message)
        message.startsWith("HTTP/2 selected") -> "HTTP/2 started"
        message.startsWith("MASQUE accepted") -> message
        message.startsWith("MASQUE start") -> message
        message.startsWith("Tunnel did not stay up") -> message
        message.startsWith("MASQUE: dialing known gateways on UDP/1701") -> "Trying UDP/1701"
        message.startsWith("MASQUE: no known gateway accepted UDP/1701") -> "UDP/1701 did not answer"
        message.startsWith("MASQUE: UDP/1701 did not answer") -> "UDP/1701 did not answer, trying TCP"
        message.startsWith("No usable MASQUE") -> message
        message.startsWith("MASQUE identity refused") -> "Certificate refused. Requesting a new one."
        message.startsWith("Certificate ") -> message
        message.startsWith("Certificate refused during") -> message
        message.startsWith("This certificate was refused") -> message
        message.startsWith("New certificate saved") -> message
        message.startsWith("New MASQUE certificate issued") -> "New certificate issued. Retrying the gateways."
        message.startsWith("Could not refresh the MASQUE certificate") -> message
        message.startsWith("STUN opener") -> message
        message.startsWith("MASQUE scan wave") -> message
        message.startsWith("MASQUE scan continuing") -> message
        message.startsWith("MASQUE scan result") -> message
        message.startsWith("MASQUE known gateways result") -> message
        message.startsWith("MASQUE clean edges result") -> message
        message.startsWith("MASQUE H2 scan") -> message
        message.startsWith("MASQUE HTTP/3 pin") -> message
        message.startsWith("MASQUE H3 experimental scan") -> message
        message.startsWith("WireGuard scan result") -> message
        message.startsWith("WireGuard scan continuing") -> message
        message.startsWith("WireGuard scan failed") -> message
        message.startsWith("H3 New Method scan:") -> message
        else -> null
    }

    fun onNativeEvent(json: String) {
        val event = runCatching { JSONObject(json) }.getOrNull() ?: return
        when (event.optString("type")) {
            "status" -> when (event.optString("status")) {
                "connected" -> if (!stopRequested.get()) masquePath.reportReady()
                "starting", "connecting" -> masquePath.reportUnavailable()
                "masque_peer_selected" -> masquePeerSelectedAtMs = SystemClock.elapsedRealtime()
                "masque_peer_released" -> {
                    masquePeerSelectedAtMs = null
                    masquePath.reportUnavailable()
                }
            }
            "log" -> {
                val message = event.optString("message")
                if (message.isNotBlank()) {
                    if (message.startsWith("Key:") ||
                        message.startsWith("MASQUE H2: TLS fingerprint") || message.startsWith("MASQUE: IP") ||
                        message.startsWith("STUN opener")
                    ) {
                        AppLogRepository.info(LogSource.POW, message.take(500))
                    } else {
                        AppLogRepository.debug(LogSource.POW, message.take(240))
                    }
                    stageLine(message)?.let { line ->
                        if (line.startsWith("Scan ")) {
                            PowStatusStore.scan(line, line.substringAfterLast(' '))
                        } else {
                            val h3Stage = line.startsWith("${PowCoreConfig.H3_NEW_METHOD_LABEL}: ")
                            val failed = line.startsWith("Every saved") ||
                                line.startsWith("Tunnel did not") ||
                                line.startsWith("UDP/1701 did not") ||
                                line.startsWith("No usable MASQUE") ||
                                (h3Stage && line.contains("No usable IP found"))
                            PowStatusStore.note(line, failed, outerStage = h3Stage)
                        }
                    }
                }
            }
        }
    }

    private suspend fun raiseOuterLeg(
        discovery: String = PowCoreConfig.DISCOVERY_CACHE,
        scanMode: String = PowCoreConfig.SCAN_BALANCED,
        silent: Boolean = false,
        retune: Boolean = false,
        recovery: Boolean = false,
        chainPort: Int = PowCoreConfig.CHAIN_SOCKS_PORT,
        forcedPeer: String? = null,
        parallelOverride: Boolean? = null,
    ): String? {
        val plan = PowCoreConfig.outerPlan(currentSettings)
        val ladder = plan.protocols
        val auto = ladder.size > 1 && !plan.fixedOrder
        val remembered = store.rememberedOuterProtocol()
        val ordered = when {
            retune -> PowQualityPolicy.outerOrder(ladder, lastOuterProtocol.ifBlank { remembered.orEmpty() })
            plan.fixedOrder -> ladder
            auto -> {
                val first = ladder.firstOrNull()
                buildList {
                    if (first != null) add(first)
                    if (remembered != null && remembered in ladder && remembered != first) add(remembered)
                    addAll(ladder.filter { it != first && it != remembered })
                }
            }
            else -> ladder
        }
        if (!silent) {
            AppLogRepository.info(
                LogSource.POW,
                "Carrier ${plan.summary} · key ${currentSettings.keyFetch} · " +
                    when (currentSettings.exitMode) {
                        PowEngineSettings.EXIT_WARP -> "WARP only"
                        PowEngineSettings.EXIT_PSIPHON -> "Psiphon only"
                        PowEngineSettings.EXIT_RISEUP -> "RiseupVPN exit over WARP"
                        PowEngineSettings.EXIT_VPNGATE -> "VPN Gate exit over WARP"
                        else -> "Psiphon chain"
                    },
            )
        }
        for ((offset, protocol) in ordered.withIndex()) {
            coroutineContext.ensureActive()
            if (stopRequested.get()) return null
            val label = PowCoreConfig.outerLabel(protocol)
            val scansCarriedH3 = protocol == "masque" && plan.masqueTransport == PowCoreConfig.NATIVE_H3_OVER_H2
            // The user's scan mode sets the budget for every carrier:
            // turbo shortest, thorough longest. Continuation waves make
            // even balanced deeper than the old forced-thorough first wave.
            val attemptScan = scanMode
            val budget = if (forcedPeer != null && !scansCarriedH3) 12_000L else PowCoreConfig.outerBudgetMs(
                protocol,
                retune = retune && !scansCarriedH3,
                scanMode = attemptScan,
                recovery = recovery,
            )
            val peerStartupMs = if (retune && forcedPeer == null && protocol == "masque" && plan.masqueTransport == "h2") {
                MASQUE_H2_PEER_STARTUP_MS
            } else 0L
            val timeBudget = if (peerStartupMs > 0) {
                "${budget / 1000}s scan, up to ${peerStartupMs / 1000}s for selected peer"
            } else "${budget / 1000}s"
            if ((PowNative.isRunning() || outerThread?.isAlive == true) && !stopOuterLeg()) return null
            if (!silent) {
                PowStatusStore.update(
                    PowPhase.OUTER,
                    20 + (offset * 10),
                    "Connecting $label",
                    outerLabel = label,
                )
            }
            AppLogRepository.info(
                LogSource.POW,
                "Outer attempt ${offset + 1}/${ordered.size}: $label ($timeBudget, $attemptScan)" +
                    if (retune) " fresh" else "",
            )
            if ((protocol == "wireguard" || protocol == "gool") && !silent) {
                val requestedIp = PowCoreConfig.ipScanFor(currentSettings, plan, protocol)
                AppLogRepository.info(
                    LogSource.POW,
                    "WireGuard endpoint scan requested=$requestedIp " +
                        "profile=${if (protocol == "gool") "balanced" else "user"} " +
                        "handshake + data check ($timeBudget)",
                )
                PowStatusStore.note("WireGuard endpoint scan requested=$requestedIp")
            }
            val baseConfig = if (chainPort == PowCoreConfig.CHAIN_SOCKS_PORT) {
                PowCoreConfig.chainOuterJson(
                    appContext,
                    protocol,
                    currentSettings,
                    discovery = discovery,
                    scanMode = attemptScan,
                    deepScanContinuation = (!retune || recovery) && forcedPeer == null,
                )
            } else {
                PowGhostHandover.shadowChainJson(appContext, protocol, currentSettings, chainPort)
            }
            val h2Network = if (protocol == "masque" && plan.masqueTransport == "h2") {
                runCatching { h2NetworkResolver.capture() }.getOrNull()?.takeIf { it.networkHandle >= 0 }
            } else null
            val config = if (forcedPeer == null && h2Network == null && parallelOverride == null) baseConfig else JSONObject(baseConfig).apply {
                forcedPeer?.let { put("forced_peer", it) }
                parallelOverride?.let { put("parallel_masque_carriers", it) }
                h2Network?.let { put("pow_h2_network", it.exactStorageKey()) }
            }.toString()
            val prepared = try {
                Result.success(PowNative.prepareCancellable(config))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Result.failure(error)
            }
            if (stopRequested.get()) return null
            if (prepared.isFailure) {
                AppLogRepository.warning(
                    LogSource.POW,
                    "$label could not be prepared: ${PowNative.lastError()}",
                )
                if (!stopOuterLeg()) return null
                continue
            }
            val generation = sessionGeneration.get()
            val thread = Thread({
                try {
                    if (stopRequested.get() || generation != sessionGeneration.get()) return@Thread
                    val result = PowNative.startProxy(config)
                    if (result != 0 && !stopRequested.get() && generation == sessionGeneration.get()) {
                        AppLogRepository.warning(
                            LogSource.POW,
                            "$label ended: ${PowNative.lastError().ifBlank { "exit $result" }}",
                        )
                        qualityScope.launch {
                            if (generation == sessionGeneration.get()) onOuterLegDied(label)
                        }
                    }
                } catch (error: Throwable) {
                    AppLogRepository.warning(LogSource.POW, "$label threw: ${error.message}")
                } finally {
                    if (outerThread === Thread.currentThread()) masquePath.reportUnavailable()
                }
            }, "yosra-pow-outer-$protocol")
            thread.isDaemon = true
            outerThread = thread
            masquePath.reportUnavailable()
            masquePeerSelectedAtMs = null
            val scanStartedAtMs = SystemClock.elapsedRealtime()
            thread.start()
            // Hard cap: a recovery attempt once ran 109s against a 14s
            // budget. Never let the wait itself overrun the budget.
            val outerUp = withTimeoutOrNull(budget + peerStartupMs + 2_000L) {
                awaitOuterProxy(scanStartedAtMs, budget, chainPort, peerStartupMs)
            } ?: false
            if (outerUp) {
                store.saveOuterProtocol(protocol)
                lastOuterProtocol = protocol
                wonTransport = if (protocol == "masque") plan.masqueTransport else ""
                wonIp = PowCoreConfig.ipScanFor(currentSettings, plan, protocol)
                outerCommitted = true
                AppLogRepository.success(LogSource.POW, "$label is carrying the outer leg")
                return label
            }
            if (stopRequested.get()) return null
            val waitedMs = SystemClock.elapsedRealtime() - scanStartedAtMs
            AppLogRepository.warning(LogSource.POW, "$label did not come up after ${waitedMs}ms ($timeBudget)")
            if ((protocol == "wireguard" || protocol == "gool") && !silent) {
                PowStatusStore.note(
                    "WireGuard scan failed at stage outer endpoint scan: " +
                        "no endpoint answered; UDP may be blocked on this network",
                    true,
                )
            }
            if (!stopOuterLeg()) return null
            if (protocol == "masque") {
                AppLogRepository.warning(
                    LogSource.POW,
                    "$label address scan finished. Staying on this method.",
                )
                PowStatusStore.note("Scan finished. Staying on this method.", true)
                return null
            }
        }
        return null
    }

    private fun rememberConnectedMode() {
        val protocol = if (directPsiphon || lastOuterProtocol.isBlank()) "psiphon" else lastOuterProtocol
        PowLiveExit.updatePath {
            it.copy(
                mode = when {
                    warpOnly -> PowEngineSettings.EXIT_WARP
                    gateMode -> currentSettings.exitMode
                    psiphonOnly -> PowEngineSettings.EXIT_PSIPHON
                    directPsiphon -> "direct"
                    else -> PowEngineSettings.EXIT_CHAIN
                },
                mtu = sessionMtu,
                outerProtocol = if (directPsiphon) "" else lastOuterProtocol,
                outerTransport = if (directPsiphon) "" else wonTransport,
            )
        }
        store.saveLastConnect(
            protocol = protocol,
            transport = if (protocol == "masque") wonTransport else "",
            ip = if (protocol == "psiphon") "" else wonIp,
            throughPsiphon = !warpOnly && !gateMode,
            exitMode = when {
                warpOnly -> PowEngineSettings.EXIT_WARP
                gateMode -> currentSettings.exitMode
                psiphonOnly -> PowEngineSettings.EXIT_PSIPHON
                else -> PowEngineSettings.EXIT_CHAIN
            },
        )
    }

    private fun outerFailureMessage(): String =
        if (PowCoreConfig.candidates(currentSettings).size > 1) {
            "No WARP transport could carry Psiphon on this network"
        } else {
            "${PowCoreConfig.outerLabel(PowCoreConfig.candidates(currentSettings).first())} could not carry Psiphon"
        }

    private suspend fun awaitOuterProxy(
        startedAtMs: Long,
        budgetMs: Long,
        chainPort: Int,
        peerStartupMs: Long,
    ): Boolean {
        val scanDeadlineMs = startedAtMs + budgetMs
        while (true) {
            coroutineContext.ensureActive()
            if (stopRequested.get()) return false
            val nowMs = SystemClock.elapsedRealtime()
            val remainingMs = powOuterStartupRemainingMs(nowMs, scanDeadlineMs, masquePeerSelectedAtMs, peerStartupMs)
            if (remainingMs == 0L) return false
            if (nowMs - startedAtMs > OUTER_START_GRACE_MS && !PowNative.isRunning()) return false
            if (PowNative.isReady() && outerProxyAccepts(chainPort, minOf(1_000L, remainingMs).toInt())) return true
            delay(minOf(300L, remainingMs))
        }
    }

    private fun outerProxyAccepts(port: Int = PowCoreConfig.CHAIN_SOCKS_PORT, timeoutMs: Int = 1_000): Boolean = runCatching {
        Socket().use { probe ->
            probe.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
        }
    }.isSuccess

    private suspend fun outerProxyResponsive(port: Int = PowCoreConfig.CHAIN_SOCKS_PORT): Boolean {
        if (!outerProxyAccepts(port)) return false
        val sample = runCatching { PowPathProbe.measureMsLite(port, 2_000) }.getOrDefault(-1L)
        return sample > 0L
    }

    private suspend fun stopOuterLeg(waitForExit: Boolean = false): Boolean {
        outerCommitted = false
        masquePath.reportUnavailable()
        PowNative.abortPrepare()
        PowNative.stop()
        val thread = outerThread
        val deadline = SystemClock.elapsedRealtime() + OUTER_STOP_GRACE_MS
        var reportedBusy = false
        while (PowNative.isRunning() || thread?.isAlive == true) {
            if (!reportedBusy && SystemClock.elapsedRealtime() >= deadline) {
                AppLogRepository.warning(LogSource.POW, "EoW native worker still stopping; keeping the route paused")
                if (!waitForExit) return false
                reportedBusy = true
            }
            // The outer thread may not have entered the native core yet when the first
            // stop was sent (the native stop call ignores a core that is not RUNNING), so repeat it.
            PowNative.stop()
            delay(if (reportedBusy) 1_000L else 200L)
        }
        if (outerThread === thread) outerThread = null
        return true
    }

    private fun openDeviceTun(
        establishTun: (PowTun2Socks.PrivateAddress, Int) -> ParcelFileDescriptor?,
    ) {
        if (tunFd != null) return
        PowStatusStore.update(PowPhase.BRIDGING, 88, "Creating device VPN interface")
        tunFd = establishTun(tunAddress, sessionMtu) ?: error("Android could not establish the VPN interface")
        ownsTun = true
    }

    private fun gateProvider(): ExitProvider =
        if (currentSettings.exitMode == PowEngineSettings.EXIT_RISEUP) {
            ExitProvider.RISEUP
        } else {
            ExitProvider.VPN_GATE
        }

    private fun gateExitLabel(): String =
        if (currentSettings.exitMode == PowEngineSettings.EXIT_RISEUP) "RiseupVPN" else "VPN Gate"

    /** " (Netherlands)" for a country code, or the automatic wording.
     *  Canonical English only; the UI renders it in the chosen language. */
    private fun gateCountrySuffix(code: String): String {
        val clean = PowRegions.normalize(code)
        return if (clean.isEmpty()) {
            " (automatic country)"
        } else {
            " (${PowRegions.name(clean)})"
        }
    }

    private fun readyLine(): String = when {
        chainEntryMode ->
            "WARP chain entry ready · SOCKS 127.0.0.1:$socksPort (Xray exit behind WARP)"
        gateMode -> "Yosra EoW ready · ${gateExitLabel()} over WARP" +
            gateCountrySuffix(gateObservedCountry) +
            if (proxyMode) " · Proxy SOCKS 127.0.0.1:$socksPort" else ""
        proxyMode -> "Yosra EoW ready · Proxy SOCKS 127.0.0.1:$socksPort"
        warpOnly -> "Yosra EoW ready · Tunnel VPN through WARP"
        directPsiphon -> "Yosra EoW ready · Tunnel VPN through Psiphon"
        else -> "Yosra EoW ready · Tunnel VPN through Psiphon over WARP"
    }

    /**
     * Raise the Riseup / VPN Gate exit on the WARP carrier: OpenVPN dials
     * its relay through the carrier SOCKS (CHAIN_SOCKS_PORT) and the exit serves
     * the session SOCKS on [socksPort]. GateExit verifies the exit IP and
     * country changed before this returns.
     */
    private suspend fun startGateExit() {
        check(socksPort != PowCoreConfig.CHAIN_SOCKS_PORT) {
            "EoW exit SOCKS port clashes with the WARP carrier port"
        }
        val country = currentSettings.requestedExitCountry
        PowStatusStore.update(
            PowPhase.INNER,
            55,
            "Starting ${gateExitLabel()} exit over WARP${gateCountrySuffix(country)}",
        )
        AppLogRepository.info(
            LogSource.POW,
            "EoW gate exit starting: ${gateExitLabel()}" + gateCountrySuffix(country) +
                " upstream=127.0.0.1:${PowCoreConfig.CHAIN_SOCKS_PORT} socks=127.0.0.1:$socksPort",
        )
        val exit = GateExit(appContext, gateProvider())
        gateExit = exit
        try {
            val observed = exit.start(
                PowCoreConfig.CHAIN_SOCKS_PORT,
                socksPort,
                country,
                currentSettings.gateCacheHours,
                lastGateRelay,
                null,
            )
            gateObservedCountry = observed
            lastGateRelay = exit.activeRelay
            PowStatusStore.update(
                PowPhase.INNER,
                80,
                "${gateExitLabel()} exit verified: requested" +
                    gateCountrySuffix(country) + ", actual" + gateCountrySuffix(observed),
                exitRegion = observed.uppercase(Locale.US),
            )
            PowStatusStore.note(
                "Exit country requested" + gateCountrySuffix(country) +
                    " · actual" + gateCountrySuffix(observed),
            )
            AppLogRepository.success(
                LogSource.POW,
                "EoW gate exit verified: ${gateExitLabel()}" + gateCountrySuffix(observed),
            )
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { stopGateExit() }
            throw cancelled
        } catch (error: Throwable) {
            stopGateExit()
            AppLogRepository.warning(
                LogSource.POW,
                "EoW gate exit failed: ${gateExitLabel()}" + gateCountrySuffix(country) +
                    ": ${error.message}",
            )
            PowStatusStore.note(
                "${gateExitLabel()} exit failed for requested country" +
                    gateCountrySuffix(country) + ": ${error.message}",
                true,
            )
            throw error
        }
    }

    private fun stopGateExit() {
        val exit = gateExit ?: return
        gateExit = null
        gateObservedCountry = ""
        runCatching { exit.stop() }
    }

    private suspend fun finishWithoutPsiphon() {
        warpOnly = true
        directPsiphon = false
        val warpSocks = PowCoreConfig.CHAIN_SOCKS_PORT
        if (proxyMode) {
            if (socksPort != warpSocks && !PowSocksConnectOnly.start(socksPort, warpSocks)) {
                error("Could not expose the WARP proxy")
            }
        } else {
            val fd = tunFd ?: error("VPN interface missing")
            PowStatusStore.update(PowPhase.BRIDGING, 90, "Routing device traffic through WARP")
            if (!PowTun2Socks.start(service, fd, warpSocks, sessionMtu, tunAddress, tunBackend, udp = true, tcpBufferKb = currentSettings.tunTcpBufferKb)) {
                error("Could not start whole-device routing")
            }
            routing = true
            socksPort = warpSocks
        }
        if (!chainEntryMode) PowLiveExit.publish(socksPort, warp = true)
    }

/**
     * Gateway throughput ranking: extension of the existing startup
     * download probe/picker (previously MASQUE H2 + Psiphon auto only).
     * Now, when enabled, it runs for every EoW exit on MASQUE H3/H2
     * before the exit starts, measuring through the carrier SOCKS with
     * the same PowStartupDownloadProbe sample, trying up to two other
     * healthy peers sequentially (core is a singleton) and restoring the
     * fastest. Winner is cached per network/transport for 6 hours.
     * Parallel carriers are off during trials and restored on the winner.
     */
    private suspend fun rankGatewayThroughput() {
        if (!currentSettings.gatewayThroughputRanking || chainEntryMode || psiphonOnly) return
        if (directPsiphon || lastOuterProtocol != "masque") return
        if (wonTransport !in setOf("h2", "h3")) return
        val initial = runCatching {
            PowPathMemory.parseTomlPeer(PowCoreConfig.lastconnPath(appContext).readText())
        }.getOrNull()?.takeIf(PowStartupSpeedPicker::validPeer) ?: return
        val memory = appContext.getSharedPreferences("pow_gateway_ranking_v1", Context.MODE_PRIVATE)
        val key = "${PowNetworkScoreboard.networkKey(appContext)}|$wonTransport|" +
            "${currentSettings.masqueIpVersion}|${currentSettings.masqueH2Sni}"
        val remembered = runCatching {
            val entry = JSONObject(memory.getString(key, "")!!)
            if (System.currentTimeMillis() - entry.getLong("at") !in 0..PowStartupSpeedPicker.MEMORY_TTL_MS) null
            else entry.getString("peer")
        }.getOrNull()
        val peers = buildList {
            if (wonTransport == "h2") addAll(PowCoreConfig.cleanH2Peers(appContext))
            addAll(
                PowPathMemory.parseMasqueGateways(
                    runCatching { PowCoreConfig.masqueCachePath(appContext).readText() }.getOrNull(),
                ),
            )
        }
        if (remembered == initial) {
            AppLogRepository.info(LogSource.POW, "Gateway ranking: cached winner $initial for this network; skipping sample")
            PowStatusStore.note("Gateway ranking: cached fastest gateway")
            return
        }
        val candidates = PowStartupSpeedPicker.gatewayCandidates(initial, peers, remembered)
        if (candidates.isEmpty()) {
            AppLogRepository.info(LogSource.POW, "Gateway ranking: no other healthy gateway known; keeping $initial")
            return
        }
        suspend fun measure(): PowStartupSpeedPicker.Sample? {
            coroutineContext.ensureActive()
            if (stopRequested.get()) throw CancellationException("Session stopped")
            PowStatusStore.update(PowPhase.OUTER, 45, "Ranking gateways by download speed")
            return PowStartupDownloadProbe.measure(PowCoreConfig.CHAIN_SOCKS_PORT, diagnostic = {
                AppLogRepository.debug(LogSource.POW, "Gateway ranking probe: $it")
            })
        }
        val baseline = measure() ?: run {
            AppLogRepository.info(LogSource.POW, "Gateway ranking: baseline sample unavailable; keeping $initial")
            return
        }
        AppLogRepository.info(
            LogSource.POW,
            "Gateway ranking: $initial ${baseline.bitsPerSecond / 1000} kbit/s; trying ${candidates.size} other gateway(s)",
        )
        var bestPeer = initial
        var bestSample = baseline
        var livePeer: String? = initial
        for (candidate in candidates) {
            coroutineContext.ensureActive()
            livePeer = null
            if (raiseOuterLeg(silent = true, forcedPeer = candidate, parallelOverride = false) == null) {
                AppLogRepository.info(LogSource.POW, "Gateway ranking: $candidate did not come up")
                break
            }
            livePeer = candidate
            val sample = measure()
            if (sample == null) {
                AppLogRepository.info(LogSource.POW, "Gateway ranking: $candidate sample unavailable")
            } else {
                AppLogRepository.info(
                    LogSource.POW,
                    "Gateway ranking: $candidate ${sample.bitsPerSecond / 1000} kbit/s",
                )
                if (PowStartupSpeedPicker.better(sample, bestSample)) {
                    bestPeer = candidate
                    bestSample = sample
                }
            }
        }
        val parallelFinal = currentSettings.parallelMasqueCarriers
        if (livePeer != bestPeer || parallelFinal) {
            var restored = false
            for (peer in listOf(bestPeer, initial).distinct()) {
                if (raiseOuterLeg(silent = true, forcedPeer = peer, parallelOverride = parallelFinal) != null) {
                    bestPeer = peer
                    restored = true
                    break
                }
            }
            if (!restored) error("Gateway ranking: previously working gateway could not reconnect")
        }
        memory.edit().putString(
            key,
            JSONObject().put("peer", bestPeer).put("at", System.currentTimeMillis())
                .put("bits_per_second", bestSample.bitsPerSecond).toString(),
        ).apply()
        PowStatusStore.note(
            "Gateway ranking: fastest of ${candidates.size + 1} · ${bestSample.bitsPerSecond / 1000} kbit/s",
        )
        AppLogRepository.success(
            LogSource.POW,
            "Gateway ranking selected $bestPeer (${bestSample.bitsPerSecond / 1000} kbit/s)",
        )
    }

    /** Bounded startup-only comparison of existing H2 peers and Psiphon strategies. */
    private suspend fun selectStartupDownloadPath() {
        if (!currentSettings.startupSpeedTest || currentSettings.psiphonStrategy != "auto") return
        if (directPsiphon || lastOuterProtocol != "masque" || wonTransport != "h2") return
        val peer = runCatching {
            PowPathMemory.parseTomlPeer(PowCoreConfig.lastconnPath(appContext).readText())
        }.getOrNull()?.takeIf(PowStartupSpeedPicker::validPeer) ?: return
        val initial = PowStartupSpeedPicker.Route(peer, activeLadder()[winnerIndex()].name)
        // Keep the actual connected country's scope identical for every trial.
        val country = JSONObject(lastPsiphonConfig).optString("EgressRegion").ifBlank { null }
        val memory = appContext.getSharedPreferences("pow_startup_download_v1", Context.MODE_PRIVATE)
        val key = "${PowNetworkScoreboard.networkKey(appContext)}|${currentSettings.exitCountryCode}|${currentSettings.masqueIpVersion}|${currentSettings.h2Fingerprint}|${currentSettings.masqueH2Sni}"
        val remembered = runCatching {
            val entry = JSONObject(memory.getString(key, "")!!)
            if (System.currentTimeMillis() - entry.getLong("at") !in 0..PowStartupSpeedPicker.MEMORY_TTL_MS) null
            else PowStartupSpeedPicker.Route(entry.getString("peer"), entry.getString("strategy"))
        }.getOrNull()
        val candidates = PowStartupSpeedPicker.candidates(
            initial, PowCoreConfig.cleanH2Peers(appContext), activeLadder().map { it.name }, remembered,
        )
        if (candidates.isEmpty()) return
        // Separate datastores retain each candidate's Psiphon server affinity.
        // In particular, testing an alternative must not overwrite the baseline's server cache.
        val configs = mutableMapOf(initial to lastPsiphonConfig)
        candidates.forEachIndexed { slot, route ->
            val strategy = activeLadder().first { it.name == route.strategy }
            configs[route] = PowPsiphonProtocols.buildConfig(
                socksPort = socksPort,
                dataDirectory = appContext.getDir("yosra-pow-startup-$slot", 0).absolutePath,
                preferredRegion = country,
                strategy = strategy,
                optimizedMode = currentSettings.optimizedMode,
                direct = false,
                warpChain = true,
            )
        }
        AppLogRepository.info(LogSource.POW, "Startup download pick: ${candidates.size + 1} existing path recipes; no new scan")
        val choice = PowStartupSpeedPicker.select(
            initial = initial,
            candidates = candidates,
            now = SystemClock::elapsedRealtime,
            activate = { route, budget -> activateStartupRoute(route, configs.getValue(route), budget) },
            measure = {
                coroutineContext.ensureActive()
                if (stopRequested.get()) throw CancellationException("Session stopped")
                PowStatusStore.update(PowPhase.INNER, 75, "Measuring download speed before connecting")
                PowStartupDownloadProbe.measure(socksPort, diagnostic = {
                    AppLogRepository.debug(LogSource.POW, "Startup download probe: $it")
                })
            },
            report = { AppLogRepository.info(LogSource.POW, "Startup download pick: $it") },
        )
        if (choice.sample != null) {
            memory.edit().putString(key, JSONObject().put("peer", choice.route.peer)
                .put("strategy", choice.route.strategy).put("at", System.currentTimeMillis())
                .put("bits_per_second", choice.sample.bitsPerSecond).toString()).apply()
        }
        AppLogRepository.success(LogSource.POW,
            "Startup download pick finished; ${choice.route.peer} ${choice.route.strategy}; no periodic speed tests")
    }

    private suspend fun activateStartupRoute(
        route: PowStartupSpeedPicker.Route,
        routeConfig: String,
        budgetMs: Long,
    ): Boolean {
        return withTimeoutOrNull(budgetMs) {
            coroutineContext.ensureActive()
            if (stopRequested.get()) throw CancellationException("Session stopped")
            val index = activeLadder().indexOfFirst { it.name == route.strategy }
            if (index < 0) return@withTimeoutOrNull false
            innerReady = false
            psiphonGeneration.set(-1)
            cancelZeroTunnelTimeout()
            discardPsiphonClient()
            // The old Android service destroys its process on unbind.
            delay(1_200)
            psiphonTunnelCount.set(0)
            val livePeer = runCatching {
                PowPathMemory.parseTomlPeer(PowCoreConfig.lastconnPath(appContext).readText())
            }.getOrNull()
            if (!PowNative.isReady() || livePeer != route.peer) {
                if (raiseOuterLeg(silent = true, forcedPeer = route.peer) == null) return@withTimeoutOrNull false
                val actual = runCatching {
                    PowPathMemory.parseTomlPeer(PowCoreConfig.lastconnPath(appContext).readText())
                }.getOrNull()
                if (actual != route.peer) return@withTimeoutOrNull false
            }
            ladderIndex = index
            activeTunnelProtocol = ""
            regionPhase = false
            regionPhaseBias = false
            val config = JSONObject(routeConfig).put("LocalSocksProxyPort", socksPort).toString()
            val signal = CompletableDeferred<Unit>()
            connectedSignal = signal
            lastPsiphonConfig = config
            psiphonGeneration.set(sessionGeneration.get())
            innerCallbacksArmed.set(true)
            if (!innerClient().start(config) { !stopRequested.get() && PowNative.isReady() }) {
                discardPsiphonClient()
                return@withTimeoutOrNull false
            }
            signal.await()
            psiphonTunnelCount.get() > 0 && PowNative.isReady()
        } ?: false
    }

    private suspend fun startPsiphonTunnel(
        keepExit: Boolean = false,
        mayStart: () -> Boolean = { !stopRequested.get() },
    ): Boolean {
        val generation = sessionGeneration.get()
        val ladder = activeLadder()
        val strategy = ladder.getOrElse(ladderIndex) { ladder.first() }
        val bias = regionPhase && regionPhaseBias
        val preferred = when {
            bias -> PowRegions.egressRegion(regionPhaseTried)
            regionPhase || keepExit -> PowRegions.egressRegion(currentSettings.exitCountryCode)
            else -> null
        }
        val configJson = PowPsiphonProtocols.buildConfig(
            socksPort = socksPort,
            dataDirectory = innerDataDirectory(),
            preferredRegion = preferred,
            strategy = strategy,
            optimizedMode = currentSettings.optimizedMode,
            direct = directPsiphon,
            regionBias = bias,
            warpChain = !directPsiphon,
        )
        psiphonGeneration.set(generation)
        lastPsiphonConfig = configJson
        if (!innerClient().start(configJson, mayStart)) return false
        AppLogRepository.info(LogSource.POW, "Starting Psiphon inner hop in :yosrapow")
        AppLogRepository.info(
            LogSource.POW,
            "Psiphon tunnels: " + if (sidecarWanted()) "2 (each service pinned to one tunnel)" else "1",
        )
        val config = runCatching { JSONObject(configJson) }.getOrNull()
        val protocolList = config?.optJSONArray("LimitTunnelProtocols")?.toString().orEmpty()
        val workerCap = config?.optInt("ConnectionWorkerPoolMaxSize", 0) ?: 0
        AppLogRepository.info(
            LogSource.POW,
            "Psiphon starting strategy ${strategy.name} (${strategy.label})" +
                (
                    when {
                        preferred == null -> " region=any"
                        bias -> " region=$preferred (nearby, ${strategy.timeoutSeconds}s then any)"
                        else -> " region=$preferred"
                    }
                    ) +
                (if (workerCap > 0) " establishWorkers<=$workerCap" else "") +
                (if (protocolList.isNotBlank()) " protocols=$protocolList" else ""),
        )
        return true
    }

    private fun innerDataDirectory(): String {
        val dir = appContext.getDir("yosra-pow-inner", 0)
        return dir.absolutePath
    }

    private class InnerAttempt(val path: PowMasquePath.Lease?) {
        val connected = CompletableDeferred<Boolean>()
    }

    private suspend fun connectPsiphonThroughLadder(keepExit: Boolean = false, retune: Boolean = false): Boolean {
        val usesMasque = !directPsiphon && lastOuterProtocol == "masque"
        if (retune && !usesMasque) return runPsiphonLadder(usesMasque, keepExit, retune)
        val retuneMs = PowQualityPolicy.INNER_RETUNE_TIMEOUT_MS
        val totalMs = if (retune) retuneMs * 2 + MASQUE_PATH_RECOVERY_MS else INNER_CONNECT_TIMEOUT_MS
        return withTimeoutOrNull(totalMs) { runPsiphonLadder(usesMasque, keepExit, retune) } ?: false
    }

    private suspend fun runPsiphonLadder(usesMasque: Boolean, keepExit: Boolean, retune: Boolean): Boolean {
        while (!stopRequested.get()) {
            val path = if (usesMasque) {
                masquePath.awaitRecovery(
                    scanMs = MASQUE_PATH_RECOVERY_MS,
                    peerStartupMs = if (wonTransport == "h2") MASQUE_H2_PEER_STARTUP_MS else 0L,
                    nowMs = SystemClock::elapsedRealtime,
                    peerSelectedAtMs = { masquePeerSelectedAtMs },
                    verify = { PowNative.isReady() && outerProxyAccepts(timeoutMs = 250) },
                ) ?: run {
                    AppLogRepository.warning(LogSource.POW, "MASQUE did not validate within the recovery window; Psiphon remains stopped")
                    if (!retune) error("WARP MASQUE path did not recover in time")
                    return false
                }
            } else null
            val attemptStarted = SystemClock.elapsedRealtime()
            val attempt = InnerAttempt(path)
            val timeoutMs = if (retune) PowQualityPolicy.INNER_RETUNE_TIMEOUT_MS else psiphonStrategyTimeoutMs()
            innerAttempt = attempt
            innerCallbacksArmed.set(true)
            val connect: suspend () -> Boolean = {
                startPsiphonTunnel(keepExit) { canUseInnerPath(path) } &&
                    (withTimeoutOrNull(timeoutMs) { attempt.connected.await() } ?: false)
            }
            var accepted = false
            val result = try {
                val connected = if (path == null) connect() else masquePath.runWhileCurrent(path, connect)
                coroutineContext.ensureActive()
                if (connected == true && canUseInnerPath(path)) {
                    if (currentSettings.psiphonStrategy != "auto") {
                        val won = activeLadder().getOrNull(ladderIndex)?.name ?: currentSettings.psiphonStrategy
                        val via = if (won == currentSettings.psiphonStrategy) {
                            "Manual method $won"
                        } else {
                            "Manual method ${currentSettings.psiphonStrategy} fell back to $won, which"
                        }
                        AppLogRepository.info(LogSource.POW, "$via established in ${SystemClock.elapsedRealtime() - attemptStarted}ms")
                    }
                    publishPsiphonConnected()
                    accepted = true
                    return true
                }
                connected
            } finally {
                if (!accepted) discardPsiphonClient()
                if (innerAttempt === attempt) innerAttempt = null
            }
            if (stopRequested.get()) return false
            if (path != null && (result == null || !canUseInnerPath(path))) {
                AppLogRepository.info(LogSource.POW, "MASQUE path interrupted; Psiphon will retry the same strategy after validation")
            } else {
                if (retune) return false
                advancePsiphonLadder()
            }
            // The previous Psiphon Android service tears down its process on unbind.
            delay(1_200)
        }
        return false
    }

    private fun canUseInnerPath(path: PowMasquePath.Lease?): Boolean =
        !stopRequested.get() && (path == null || masquePath.isCurrent(path) && PowNative.isReady())

    private fun psiphonStrategyTimeoutMs(): Long {
        val strategy = activeLadder()[ladderIndex]
        val nearby = regionPhase && regionPhaseBias
        val seconds = when {
            nearby -> strategy.timeoutSeconds
            regionPhase && PowRegions.egressRegion(currentSettings.exitCountryCode) != null ->
                PowPsiphonProtocols.REGION_PHASE_TIMEOUT_SECONDS
            directPsiphon && strategy.preferredProtocols.all { it.startsWith("FRONTED-") } -> 90
            else -> strategy.timeoutSeconds
        }
        return (seconds.toLong() + if (nearby) 3L else 8L) * 1_000L
    }

    private fun advancePsiphonLadder() {
        val ladder = activeLadder()
        if (regionPhase && regionPhaseBias) {
            // Automatic nearby head start only: then any country may win.
            regionPhase = false
            regionPhaseBias = false
            AppLogRepository.info(
                LogSource.POW,
                "Nearby country ${PowRegions.name(regionPhaseTried)} did not connect — trying all countries",
            )
            return
        }
        if (regionPhase) {
            // A country the user picked is strict: keep EgressRegion pinned
            // across strategies and fail clearly instead of silently
            // exiting from another country.
            ladderAttempts += 1
            if (ladderAttempts >= ladder.size) {
                error(
                    "Psiphon: no server connected in requested country " +
                        "${PowRegions.name(regionPhaseTried)} ($regionPhaseTried); " +
                        "not connecting via another country " +
                        "(سروری در کشور انتخابی وصل نشد)",
                )
            }
            ladderIndex = (ladderIndex + 1) % ladder.size
            val next = ladder[ladderIndex]
            AppLogRepository.info(
                LogSource.POW,
                "Psiphon requested country ${PowRegions.name(regionPhaseTried)} " +
                    "did not connect yet; trying strategy ${next.name} in the same country",
            )
            PowStatusStore.note(
                "Psiphon country ${PowRegions.name(regionPhaseTried)} not connected yet; " +
                    "retrying same country",
                true,
            )
            if (!retuning.get()) {
                PowStatusStore.update(PowPhase.INNER, 60, "Trying ${next.label}")
            }
            return
        }
        ladderAttempts += 1
        if (ladderAttempts >= ladder.size) {
            if (currentSettings.psiphonStrategy != "auto") {
                val tried = if (currentSettings.psiphonFallback) {
                    "method ${currentSettings.psiphonStrategy} and its fallbacks"
                } else {
                    "method ${currentSettings.psiphonStrategy}"
                }
                error("Psiphon $tried: no tunnel established within its attempt budget")
            }
            error("Could not connect on this carrier. Try Wi-Fi or another SIM.")
        }
        ladderIndex = (ladderIndex + 1) % ladder.size
        val next = ladder[ladderIndex]
        AppLogRepository.info(LogSource.POW, "Trying strategy ${next.name} (${next.label})")
        if (!retuning.get()) {
            PowStatusStore.update(PowPhase.INNER, 60, "Trying ${next.label}")
        }
    }

    private suspend fun discardPsiphonClient() {
        innerCallbacksArmed.set(false)
        psiphonClientGeneration.incrementAndGet()
        val old = psiphon
        psiphon = null
        psiphonTunnelCount.set(0)
        withContext(Dispatchers.IO + NonCancellable) {
            try { runCatching { old?.stop() } } finally { old?.close() }
        }
    }

    /** Name warm-up for TUN mode only: proxy clients do their own lookups. */
    private fun kickDnsWarm(traffic: TrafficSnapshot) {
        if (proxyMode || networkVerificationMutex.isLocked) return
        val session = sessionGeneration.get()
        PowDnsWarm.kick(
            qualityScope,
            appContext,
            qualityProbePort(),
            optimized = currentSettings.optimizedMode,
            exitLabel = if (warpOnly) "WARP" else if (gateMode) gateExitLabel() else "Psiphon",
        ) {
            session == sessionGeneration.get() &&
                !networkVerificationMutex.isLocked &&
                !probeMutex.isLocked &&
                allowsOptionalQualityWork(traffic, trafficSnapshot())
        }
    }

    private fun winnerIndex(): Int {
        val protocol = activeTunnelProtocol
        val ladder = activeLadder()
        val matches = ladder.indices.filter { index ->
            ladder[index].preferredProtocols.contains(protocol)
        }
        return when {
            matches.size == 1 -> matches[0]
            matches.contains(ladderIndex) -> ladderIndex
            matches.isNotEmpty() -> matches[0]
            else -> ladderIndex
        }
    }

    private fun recordLadderWinner() {
        if (startupSelecting || warpOnly || gateMode || currentSettings.psiphonStrategy != "auto") return
        // The auto+H2 ladder (native, A, F) is not the F/A ladder the
        // remembered index describes; saving its index would start the
        // other ladder (or this one) at the wrong strategy.
        if (usesMasqueH2()) return
        if (activeLadder().size == 1) return
        val winner = winnerIndex()
        val shape = PowPsiphonProtocols.signature(directPsiphon)
        val rtt = baselineRttMs
        if (rtt > 0) store.saveStrategyWinnerWithRtt(winner, shape, rtt)
        else store.saveStrategyWinner(winner, shape)
    }

    private fun usesMasqueH2(): Boolean = !directPsiphon && lastOuterProtocol == "masque" && wonTransport == "h2"

    private fun activeLadder(): List<PowPsiphonStrategy> =
        PowPsiphonProtocols.selectedLadder(
            directPsiphon,
            currentSettings.psiphonStrategy,
            masqueH2 = usesMasqueH2(),
            fallback = currentSettings.psiphonFallback,
        )

    // RTTs are kept per leg: "c" behind WARP, "d" direct.
    private fun rttKey(strategy: String): String = (if (directPsiphon) "d" else "c") + strategy

    /** Remembered winner for this network, or the lower-RTT strategy when both were measured. */
    private fun rememberedLadderStart(): Int {
        if (currentSettings.psiphonStrategy != "auto") return 0
        // Auto behind MASQUE H2 always starts with the native window; the
        // remembered F/A index must not skip it for a fallback method.
        if (usesMasqueH2()) return 0
        val ladder = activeLadder()
        if (ladder.size == 1) return 0
        val remembered = store.rememberedStrategyIndex(PowPsiphonProtocols.signature(directPsiphon), ladder.size)
        val saved = store.strategyRtts(ladder.map { rttKey(it.name) })
        val rtts = ladder.mapNotNull { strategy -> saved[rttKey(strategy.name)]?.let { strategy.name to it } }.toMap()
        return PowPsiphonProtocols.startIndex(ladder, remembered, rtts)
    }

    private fun recordStrategyRtt(rttMs: Long) {
        if (currentSettings.psiphonStrategy != "auto" || rttMs <= 0L || warpOnly || gateMode || !innerReady) return
        val strategy = activeLadder().getOrNull(winnerIndex()) ?: return
        if (strategy.name == "native") return
        store.saveStrategyRtt(rttKey(strategy.name), rttMs)
    }

    /**
     * Region for the next Psiphon start. A country the user picked keeps the
     * old strict phase (25s, then any country). Automatic behind WARP gets a
     * short head start in a nearby country: the one that worked on this
     * network, else the nearest Psiphon advertises. A retune only reuses a
     * remembered country. Direct Psiphon is left unbiased.
     */
    private fun armRegionPhase(retune: Boolean = false) {
        val explicit = PowRegions.egressRegion(currentSettings.exitCountryCode)
        if (explicit != null) {
            regionPhase = true
            regionPhaseBias = false
            regionPhaseTried = currentSettings.exitCountryCode
            return
        }
        val bias = if (directPsiphon || (usesMasqueH2() && currentSettings.psiphonStrategy == "auto")) {
            null
        } else {
            PowRegions.autoBiasRegion(
                store.rememberedRegion(),
                store.availableRegions(),
                rememberedOnly = retune,
            )
        }
        regionPhase = bias != null
        regionPhaseBias = bias != null
        regionPhaseTried = bias.orEmpty()
    }

    private fun logPsiphonPlan() {
        val ladder = activeLadder()
        val start = ladder.getOrNull(ladderIndex)?.name ?: "?"
        AppLogRepository.info(
            LogSource.POW,
            "Psiphon selection=${currentSettings.psiphonStrategy}; strategy order (" + (if (directPsiphon) "direct" else "behind WARP") + "): " +
                ladder.joinToString(" -> ") { "${it.name} ${it.label} ${it.timeoutSeconds}s" } +
                "; starting at $start",
        )
        AppLogRepository.info(
            LogSource.POW,
            when {
                directPsiphon && proxyMode -> "Split: Psiphon sends IR destinations direct (SplitTunnelRegions=IR)"
                directPsiphon -> "Split: Psiphon sends IR destinations direct; .ir names go direct from the TUN relay"
                proxyMode -> "Split: off in proxy mode behind WARP (Psiphon own-region split would exit via WARP)"
                else -> "Split: .ir names go direct over the phone network; Psiphon region split stays off behind WARP"
            },
        )
        AppLogRepository.info(
            LogSource.POW,
            when {
                regionPhase && regionPhaseBias -> {
                    val remembered = store.rememberedRegion()?.equals(regionPhaseTried, ignoreCase = true) == true
                    "Psiphon region: Automatic -> nearby ${PowRegions.name(regionPhaseTried)} ($regionPhaseTried" +
                        (if (remembered) ", remembered" else "") +
                        ") for ${ladder.getOrNull(ladderIndex)?.timeoutSeconds ?: PowPsiphonProtocols.CHAINED_LIGHT_TIMEOUT_SECONDS}s, then any country"
                }
                regionPhase -> "Psiphon region: user choice ${PowRegions.name(regionPhaseTried)}"
                else -> "Psiphon region: any country"
            },
        )
    }

    private suspend fun stopLocked() {
        stopRequested.set(true)
        startupSelecting = false
        cancelZeroTunnelTimeout()
        psiphonTunnelCount.set(0)
        cancelQualityWork()
        PowLiveExit.reset()
        runCatching { PowDnsWarm.persist(appContext) }
        unregisterNetworkCallback()
        ghostInFlight.set(false)
        innerAttempt?.connected?.cancel()
        innerAttempt = null
        connectedSignal?.cancel()
        connectedSignal = null
        innerReady = false
        setRetuning(false)
        innerCallbacksArmed.set(false)
        PowSocksConnectOnly.setFailFast(false)
        withContext(Dispatchers.IO + NonCancellable) {
            stopGateExit()
            runCatching { sidecar.stop() }
            ghostServing = false
            runCatching { ghostInner.release("session stopped") }
            discardPsiphonClient()
            PowTun2Socks.stop()
            PowSocksConnectOnly.stop()
            stopOuterLeg(waitForExit = true)
            PowNative.detach()
        }
        if (ownsTun) {
            runCatching { tunFd?.close() }
        }
        tunFd = null
        ownsTun = false
        routing = false
        regionPhase = PowRegions.egressRegion(store.snapshot().exitCountryCode) != null
        regionPhaseBias = false
        regionPhaseTried = currentSettings.exitCountryCode
        ladderIndex = rememberedLadderStart()
        ladderAttempts = 0
        recentSamples = mutableListOf()
        if (PowStatusStore.status.value.phase != PowPhase.FAILED) {
            PowStatusStore.reset()
        }
        chainEntryMode = false
    }

    private fun sidecarWanted(): Boolean =
        currentSettings.psiphonTunnelPool && !proxyMode && !warpOnly && !gateMode && !stopRequested.get()

    /** Tunnel 2 follows tunnel 1: started (or re-routed) each time tunnel 1 connects. */
    private fun maybeStartSidecar() {
        if (startupSelecting || !sidecarWanted()) return
        val config = lastPsiphonConfig.ifBlank { return }
        sidecar.ensure(config, directPsiphon)
    }

    private fun innerClient(): PowPsiphonClient {
        return psiphon ?: PowPsiphonClient(service, PsiphonCallbacks(psiphonClientGeneration.incrementAndGet()))
            .also { psiphon = it }
    }

    private fun scheduleZeroTunnelTimeout(reason: String) {
        if (zeroTunnelJob?.isActive == true) return
        zeroTunnelJob = qualityScope.launch {
            delay(10_000L)
            if (stopRequested.get() || retuning.get() || !innerReady || restoreWaiting.get()) return@launch
            if (psiphonTunnelCount.get() <= 0) {
                AppLogRepository.warning(
                    LogSource.POW,
                    "Psiphon tunnel dropped and failed to recover in 10s ($reason); recovering path",
                )
                notifyPathLost("psiphon tunnel dropped ($reason)")
            }
        }
    }

    private fun cancelZeroTunnelTimeout() {
        zeroTunnelJob?.cancel()
        zeroTunnelJob = null
    }

    private fun publishPsiphonConnected() {
        cancelZeroTunnelTimeout()
        psiphonTunnelCount.set(1)
        if (regionPhase) {
            regionPhase = false
            AppLogRepository.info(
                LogSource.POW,
                (if (regionPhaseBias) "Connected in nearby country " else "Connected in preferred country ") +
                    PowRegions.name(regionPhaseTried),
            )
        }
        innerReady = true
        connectedSignal?.complete(Unit)
        retuneSignal?.complete(Unit)
        if (ghostServing) qualityScope.launch { finishGhost() }
        AppLogRepository.success(
            LogSource.POW,
            if (directPsiphon) "Psiphon connected" else "Psiphon connected through WARP",
        )
        maybeStartSidecar()
    }

    private inner class PsiphonCallbacks(private val clientGeneration: Int) : PowPsiphonClient.Callbacks {
        private fun current(): Boolean = clientGeneration == psiphonClientGeneration.get() &&
            psiphonGeneration.get() == sessionGeneration.get()

        override fun onConnecting() {
            if (!current()) return
            if (!innerCallbacksArmed.get()) return
            AppLogRepository.info(LogSource.POW, "Psiphon connecting")
            if (!startupSelecting && innerReady && !retuning.get() && !stopRequested.get() && !restoreWaiting.get()) {
                scheduleZeroTunnelTimeout("psiphon reconnecting")
            }
        }

        override fun onConnected() {
            if (!current() || !innerCallbacksArmed.get() || stopRequested.get()) return
            val attempt = innerAttempt
            if (attempt == null) publishPsiphonConnected()
            else if (canUseInnerPath(attempt.path)) attempt.connected.complete(true)
        }

        override fun onExiting() {
            if (!current()) return
            val attempt = innerAttempt
            if (attempt != null && innerCallbacksArmed.get() && !stopRequested.get()) {
                attempt.connected.complete(false)
                return
            }
            if (startupSelecting) return
            cancelZeroTunnelTimeout()
            psiphonTunnelCount.set(0)
            if (stopRequested.get() || retuning.get() || !innerCallbacksArmed.get()) return
            if (innerReady) {
                AppLogRepository.warning(LogSource.POW, "Psiphon tunnel stopped; waiting to reconnect")
                notifyPathLost("psiphon exited")
            }
        }

        override fun onListeningSocksProxyPort(port: Int) {
            if (!current()) return
            socksPort = port
            // While the ghost carries traffic, tunnel 1 must not take the relay back before it connects.
            if (!ghostServing) PowSocksConnectOnly.setUpstreamPort(port)
            AppLogRepository.info(LogSource.POW, "Psiphon SOCKS listening on $port")
        }

        override fun onDiagnosticMessage(message: String) {
            if (!current()) return
            val text = message.ifBlank { return }
            if (text.startsWith("Tunnels:")) {
                runCatching {
                    val count = JSONObject(text.substringAfter("Tunnels:").trim()).optInt("count", 0)
                    psiphonTunnelCount.set(count)
                    if (count > 0) {
                        cancelZeroTunnelTimeout()
                    } else if (!startupSelecting && innerReady && !retuning.get() && !stopRequested.get() && !restoreWaiting.get()) {
                        scheduleZeroTunnelTimeout("0 active tunnels")
                    }
                }
            }
            if (text.startsWith("ActiveTunnel:")) {
                runCatching {
                    activeTunnelProtocol = JSONObject(text.substringAfter("ActiveTunnel:").trim())
                        .optString("protocol")
                    PowLiveExit.updatePath { it.copy(psiphonProtocol = activeTunnelProtocol) }
                }
            }
            AppLogRepository.info(LogSource.POW, text.take(300))
            if (!text.contains("updated server")) {
                runCatching {
                    java.io.File(appContext.filesDir, "pow-diag.log").appendText(text.take(500) + "\n")
                }
            }
        }

        override fun onBytesTransferred(sent: Long, received: Long) {
            if (!current()) return
            if (sent > 0) {
                txBytes.addAndGet(sent)
                txPackets.incrementAndGet()
            }
            if (received > 0) {
                rxBytes.addAndGet(received)
                rxPackets.incrementAndGet()
            }
        }

        override fun onClientRegion(region: String) {
            AppLogRepository.debug(LogSource.POW, "Psiphon client region $region")
        }

        override fun onConnectedServerRegion(region: String) {
            if (!current() || !innerCallbacksArmed.get() || !canUseInnerPath(innerAttempt?.path)) return
            PowStatusStore.update(
                PowStatusStore.status.value.phase,
                PowStatusStore.status.value.progressPercent,
                PowStatusStore.status.value.detail,
                exitRegion = region.uppercase(),
            )
            AppLogRepository.info(LogSource.POW, "Exit country ${PowRegions.name(region)} ($region)")
            PowStatusStore.note(
                "Psiphon exit country requested" +
                    gateCountrySuffix(currentSettings.exitCountryCode) +
                    " · actual" + gateCountrySuffix(region),
            )
            recordLadderWinner()
            val code = region.trim().uppercase()
            if (!directPsiphon &&
                PowRegions.egressRegion(currentSettings.exitCountryCode) == null &&
                code in PowRegions.NEARBY &&
                store.rememberedRegion() != code
            ) {
                store.saveRegion(code)
                AppLogRepository.info(
                    LogSource.POW,
                    "Remembered exit ${PowRegions.name(code)} ($code) for this network; next Automatic connect tries it first",
                )
            }
        }

        override fun onAvailableEgressRegions(regions: List<String>) {
            if (regions.isEmpty()) return
            PowRegions.remember(appContext, regions)
        }

        override fun onClientAddress(address: String) {
            AppLogRepository.info(LogSource.POW, "Psiphon exit IP $address")
        }

        override fun onStartFailed(message: String) {
            if (!current() || !innerCallbacksArmed.get() || stopRequested.get()) return
            val attempt = innerAttempt
            if (attempt != null) {
                if (canUseInnerPath(attempt.path)) attempt.connected.completeExceptionally(IllegalStateException(message))
                return
            }
            connectedSignal?.completeExceptionally(IllegalStateException(message))
            retuneSignal?.completeExceptionally(IllegalStateException(message))
        }
    }

    init {
        regionPhase = PowRegions.egressRegion(store.snapshot().exitCountryCode) != null
        regionPhaseTried = store.snapshot().exitCountryCode
        ladderIndex = rememberedLadderStart()
    }

    private fun underlyingLinkMtu(): Int = runCatching {
        val connectivity = service.getSystemService(ConnectivityManager::class.java) ?: return 0
        val network = connectivity.activeNetwork ?: return 0
        connectivity.getLinkProperties(network)?.mtu ?: 0
    }.getOrDefault(0)

    private fun isScreenOn(): Boolean = runCatching {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isInteractive ?: true
    }.getOrDefault(true)

    private fun isPowerSave(): Boolean = runCatching {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        pm?.isPowerSaveMode ?: false
    }.getOrDefault(false)

    private fun processesAlive(): Boolean {
        if (stopRequested.get() || !innerReady) return false
        if (!proxyMode && !PowTun2Socks.isRunning) return false
        if (directPsiphon) return true
        if (gateMode && gateExit?.isRunning() != true) return false
        return PowNative.isRunning()
    }

    private fun resetWatchdogBaseline() {
        val stats = tunStats()
        watchdogTx = stats.txBytes
        watchdogRx = stats.rxBytes
        watchdogProcessMisses = 0
        watchdogStallStrikes = 0
    }

    private fun startSessionWatch() {
        // Push-based and free: keep the network callback for the whole session so a
        // Wi-Fi/cell handoff is verified in seconds instead of waiting on the poll.
        registerNetworkCallback()
        if (currentSettings.optimizedMode) {
            startWatchdog()
            startPassiveWatch()
        } else {
            startQualityWatch()
        }
    }

    private fun startWatchdog() {
        qualityJob?.cancel()
        qualityJob = null
        // Liveness poll reads local byte counters only — never touches the radio.
        watchdogJob?.cancel()
        watchdogTx = -1L
        watchdogRx = -1L
        watchdogProcessMisses = 0
        watchdogStallStrikes = 0
        watchdogJob = qualityScope.launch {
            try {
                watchLiveness()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                AppLogRepository.debug(LogSource.POW, "Watchdog ended: ${error.message}")
            }
        }
    }

    private fun startQualityWatch() {
        watchdogJob?.cancel()
        watchdogJob = null
        qualityJob?.cancel()
        qualityJob = qualityScope.launch {
            try {
                watchQuality()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                AppLogRepository.debug(LogSource.POW, "Quality watch ended: ${error.message}")
            }
        }
    }

    private fun cancelQualityWork() {
        PowDnsWarm.cancel()
        passiveJob?.cancel()
        passiveJob = null
        qualityJob?.cancel()
        qualityJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        innerAttempt?.connected?.cancel()
        retuneSignal?.cancel()
        retuneSignal = null
    }
    /** Optimized mode prefers first-payload timing from independent windows of user traffic. */
    private fun startPassiveWatch() {
        passiveJob?.cancel()
        passiveJob = qualityScope.launch {
            try {
                watchPassiveQuality()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                AppLogRepository.debug(LogSource.POW, "Passive watch ended: ${error.message}")
            }
        }
    }

    private data class TrafficSnapshot(val bytes: Long, val atMs: Long) {
        fun rateSince(before: TrafficSnapshot): Long =
            PowQualityPolicy.bytesPerSecond(bytes - before.bytes, atMs - before.atMs)
    }

    private fun hasRelayTelemetry(): Boolean =
        if (proxyMode) warpOnly && socksPort != PowCoreConfig.CHAIN_SOCKS_PORT else !warpOnly

    private fun trafficSnapshot(): TrafficSnapshot = TrafficSnapshot(
        if (hasRelayTelemetry()) PowSocksConnectOnly.relayedPayloadBytes() else tunByteTotal(),
        SystemClock.elapsedRealtime(),
    )

    private fun qualityProbePort(): Int = when {
        warpOnly -> PowCoreConfig.CHAIN_SOCKS_PORT
        ghostServing -> PowSocksConnectOnly.activeUpstreamPort()
        else -> socksPort
    }

    private fun allowsOptionalQualityWork(
        before: TrafficSnapshot,
        now: TrafficSnapshot,
        rate: Long = now.rateSince(before),
    ): Boolean {
        if (!innerReady || stopRequested.get() || retuning.get() ||
            restoreWaiting.get() || VpnPauseStore.isPaused()
        ) return false
        val recentlyActive = if (hasRelayTelemetry()) {
            PowSocksConnectOnly.msSinceLastActivity() <= PowQualityPolicy.RECENT_ACTIVITY_MS
        } else {
            now.bytes > before.bytes && now.atMs - before.atMs <= PowQualityPolicy.RECENT_ACTIVITY_MS
        }
        return PowQualityPolicy.allowsOptionalWork(
            isScreenOn(), isPowerSave(), recentlyActive, rate, PowSocksConnectOnly.activeStreamCount(),
        )
    }

    private suspend fun lightTrafficWindow(before: TrafficSnapshot, after: TrafficSnapshot): TrafficSnapshot? {
        val intervalRate = after.rateSince(before)
        if (!allowsOptionalQualityWork(before, after, intervalRate)) return null
        delay(PowQualityPolicy.BUSY_SPOT_WINDOW_MS)
        val now = trafficSnapshot()
        val rate = maxOf(intervalRate, now.rateSince(after))
        return now.takeIf { allowsOptionalQualityWork(before, it, rate) }
    }

    private suspend fun watchPassiveQuality() {
        var interval = PowQualityPolicy.SETTLE_MS
        var lastTraffic = trafficSnapshot()
        var badStreak = 0
        var lastSampleAt = 0L
        while (!stopRequested.get()) {
            val before = lastTraffic
            delay(interval)
            interval = if (isScreenOn() && !isPowerSave()) PowQualityPolicy.PASSIVE_INTERVAL_MS
            else PowQualityPolicy.PASSIVE_INTERVAL_IDLE_MS
            lastTraffic = trafficSnapshot()
            val traffic = lightTrafficWindow(before, lastTraffic)
            if (traffic == null) {
                badStreak = 0
                PowSocksConnectOnly.discardPassiveSamples()
                continue
            }
            lastTraffic = traffic
            val samples = PowSocksConnectOnly.takeRecentLatencies()
            val sample = when {
                samples.isNotEmpty() -> PowQualityPolicy.p25(samples)
                hasRelayTelemetry() -> null
                else -> measureOptionalQualityProbe(before, lite = true)
            }
            if (sample == null) {
                kickDnsWarm(traffic)
                continue
            }
            if (traffic.atMs - lastSampleAt > PowQualityPolicy.PASSIVE_SAMPLE_MAX_AGE_MS) badStreak = 0
            lastSampleAt = traffic.atMs
            val jitterHigh = PowQualityPolicy.isJitterHigh(samples)
            PowAdaptiveObfuscation.onProbe(sample > 0L, jitterHigh)
            if (jitterHigh && sample > 0L) {
                PowAdaptiveObfuscation.shouldEnableFragmentation(appContext, true)
            } else {
                PowAdaptiveObfuscation.shouldDisableFragmentation(
                    appContext,
                    SystemClock.elapsedRealtime() - lastStableAt,
                )
            }

            when {
                sample <= 0L -> badStreak += 1
                baselineRttMs <= 0L -> {
                    baselineRttMs = sample
                    badStreak = 0
                    lastStableAt = SystemClock.elapsedRealtime()
                }
                PowQualityPolicy.isDegraded(baselineRttMs, sample) -> badStreak += 1
                else -> {
                    badStreak = 0
                    lastStableAt = SystemClock.elapsedRealtime()
                    if (sample < baselineRttMs) {
                        baselineRttMs = (baselineRttMs * 3L + sample) / 4L
                    }
                }
            }

            if (badStreak < PowQualityPolicy.PASSIVE_BAD_STREAK) {
                if (badStreak == 0) kickDnsWarm(traffic)
                continue
            }
            val elapsed = SystemClock.elapsedRealtime() - lastRetuneAt
            if (lastRetuneAt > 0L && elapsed < PowQualityPolicy.RETUNE_COOLDOWN_MS) continue
            if (qualityRetunes.get() >= PowQualityPolicy.PASSIVE_MAX_RETUNES) continue
            badStreak = 0
            if (samples.isNotEmpty()) {
                // A slow origin can raise user TTFB while the tunnel is healthy.
                val verification = measureOptionalQualityProbe(before, lite = true) ?: continue
                if (!PowQualityPolicy.isDegraded(baselineRttMs, verification)) continue
            }
            if (!allowsOptionalQualityWork(before, trafficSnapshot())) continue
            requestQualityRetune(
                "quality sample ${sample}ms vs ${baselineRttMs}ms, ${PowQualityPolicy.PASSIVE_BAD_STREAK} strikes",
            )
        }
    }

    private suspend fun measureOptionalQualityProbe(before: TrafficSnapshot, lite: Boolean): Long? {
        if (networkVerificationMutex.isLocked || PowDnsWarm.isWarming() || !probeMutex.tryLock()) return null
        return try {
            if (networkVerificationMutex.isLocked || PowDnsWarm.isWarming() ||
                !allowsOptionalQualityWork(before, trafficSnapshot())
            ) return null
            measureQualityProbe(lite)
        } finally {
            probeMutex.unlock()
        }
    }

    private suspend fun measureQualityProbe(lite: Boolean): Long {
        PowUiProbeGate.beginEngineProbe()
        return try {
            val port = qualityProbePort()
            if (lite) PowPathProbe.measureMsLite(port) else PowPathProbe.measureMs(port)
        } finally {
            PowUiProbeGate.endEngineProbe()
        }
    }

    private suspend fun measureQualityProbeLite(): Long =
        probeMutex.withLock { measureQualityProbe(lite = true) }

    /** True while Engine-3 is supposed to be serving traffic (not paused / idle). */
    private fun sessionSupposedUp(): Boolean {
        if (stopRequested.get() || VpnPauseStore.isPaused()) return false
        if (restoreWaiting.get()) return false
        return innerReady || isRunning()
    }

    private fun scheduleSimSwitchReset(reason: String) {
        if (stopRequested.get() || VpnPauseStore.isPaused()) return
        if (!sessionSupposedUp() && !restoreWaiting.get()) return
        simSwitchJob?.cancel()
        simSwitchJob = qualityScope.launch {
            delay(PowNetworkRestore.SIM_SWITCH_DEBOUNCE_MS)
            if (stopRequested.get() || VpnPauseStore.isPaused()) return@launch
            runSimSwitchReset(reason)
        }
    }

    /**
     * Irancell ↔ MCI (or any default-data SIM change): ordered rebuild —
     * stop Psiphon → tear MASQUE → re-attach/protect on NEW radio → raise
     * outer successfully → only then start Psiphon. Never leave Psiphon
     * dialing a dead upstream SOCKS.
     */
    private suspend fun runSimSwitchReset(reason: String) {
        if (!simSwitchInFlight.compareAndSet(false, true)) return
        try {
            if (stopRequested.get() || VpnPauseStore.isPaused()) return

            val previous = lastRadioIdentity
            val current = PowCarrier.radioIdentity(appContext)
            if (previous == null) {
                lastRadioIdentity = current
                AppLogRepository.info(LogSource.POW, "SIM reset skipped - no radio baseline yet")
                return
            }
            if (!current.isSimOrOperatorChange(previous)) {
                AppLogRepository.info(
                    LogSource.POW,
                    "SIM reset skipped - same radio ${current.summary()}",
                )
                return
            }

            AppLogRepository.warning(
                LogSource.POW,
                "SIM/operator switch - ordered outer→Psiphon reset ($reason) " +
                    "${previous.summary()} → ${current.summary()}",
            )
            publishSimSwitchReconnecting()

            val carrierFlip = current.isConfirmedCarrierFlip(previous)

            PowSocksConnectOnly.setFailFast(true)
            PowSocksConnectOnly.dropRelays()
            dropGhost("sim switch")
            innerReady = false
            cancelQualityWork()

            // 1) Stop Psiphon first so it cannot hammer a dying outer SOCKS.
            discardPsiphonClient()
            // 2) Tear outer MASQUE/WARP.
            if (!stopOuterLeg()) {
                beginNetworkRestore("sim-switch:$reason")
                return
            }

            val forgotten = PowCoreConfig.forgetPathMemory(appContext)
            var keyDropped = false
            if (carrierFlip) {
                keyDropped = PowIdentityStatus.forget(appContext)
            }
            AppLogRepository.info(
                LogSource.POW,
                "SIM switch cleared path cache=$forgotten identityDropped=$keyDropped " +
                    "(carrierFlip=$carrierFlip)",
            )

            // 3) Re-bind VpnService.protect to the NEW active network.
            runCatching { PowNative.attach(service) }
            delay(500)
            if (stopRequested.get() || VpnPauseStore.isPaused()) return

            // 4) Full rebuild: raise outer, then Psiphon (retuneLocked order).
            val recovered = try {
                retuneMutex.withLock {
                    if (stopRequested.get()) return@withLock false
                    retuneLocked("sim-switch:$reason", quality = false)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                AppLogRepository.warning(LogSource.POW, "SIM switch rebuild failed: ${error.message}")
                false
            } finally {
                PowSocksConnectOnly.setFailFast(false)
            }

            if (stopRequested.get() || VpnPauseStore.isPaused()) return
            if (recovered && outerProxyAccepts()) {
                val check = measureQualityProbeLite()
                if (check > 0L) {
                    lastRadioIdentity = PowCarrier.radioIdentity(appContext)
                    publishConnected()
                    AppLogRepository.success(LogSource.POW, "SIM switch reconnect ok (${check}ms)")
                    return
                }
            }

            if (!carrierFlip && !stopRequested.get() && !VpnPauseStore.isPaused()) {
                AppLogRepository.info(LogSource.POW, "SIM switch retry with fresh identity/key")
                PowIdentityStatus.forget(appContext)
                PowCoreConfig.forgetPathMemory(appContext)
                runCatching { PowNative.attach(service) }
                val retry = try {
                    retuneMutex.withLock {
                        if (stopRequested.get()) return@withLock false
                        retuneLocked("sim-switch-retry:$reason", quality = false)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    false
                }
                if (retry && outerProxyAccepts()) {
                    val check = measureQualityProbeLite()
                    if (check > 0L) {
                        lastRadioIdentity = PowCarrier.radioIdentity(appContext)
                        publishConnected()
                        AppLogRepository.success(LogSource.POW, "SIM switch retry ok (${check}ms)")
                        return
                    }
                }
            }

            beginNetworkRestore("sim switch reconnect failed")
        } finally {
            simSwitchInFlight.set(false)
            PowSocksConnectOnly.setFailFast(false)
        }
    }

    /**
     * MASQUE/WARP died while the session should still be up. Cancel Psiphon
     * establish against the dead SOCKS and rebuild outer first, then Psiphon.
     */
    private suspend fun onOuterLegDied(label: String) {
        if (startupSelecting) return
        if (stopRequested.get() || VpnPauseStore.isPaused()) return
        if (retuning.get() || simSwitchInFlight.get() || restoreWaiting.get()) return
        if (!sessionSupposedUp() && !innerReady) return
        AppLogRepository.warning(
            LogSource.POW,
            "$label died mid-session - stopping Psiphon and rebuilding from outer",
        )
        publishReconnecting("$label ended")
        PowSocksConnectOnly.setFailFast(true)
        PowSocksConnectOnly.dropRelays()
        innerReady = false
        cancelQualityWork()
        discardPsiphonClient()
        if (!stopOuterLeg()) {
            beginNetworkRestore("outer-died:$label")
            return
        }
        runCatching { PowNative.attach(service) }
        delay(500)
        if (stopRequested.get() || VpnPauseStore.isPaused()) return
        val ok = try {
            retuneMutex.withLock {
                if (stopRequested.get()) return@withLock false
                retuneLocked("outer-died:$label", quality = false)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            AppLogRepository.warning(LogSource.POW, "Outer-died rebuild failed: ${error.message}")
            false
        } finally {
            PowSocksConnectOnly.setFailFast(false)
        }
        if (stopRequested.get() || VpnPauseStore.isPaused()) return
        if (ok && outerProxyAccepts()) {
            publishConnected()
        } else {
            beginNetworkRestore("$label ended")
        }
    }

    private fun publishSimSwitchReconnecting() {
        if (stopRequested.get()) return
        if (!chainEntryMode) ConnectionStateStore.markConnecting()
        PowStatusStore.update(
            PowPhase.STARTING,
            20,
            PowNetworkRestore.simSwitchDetail(),
        )
        if (!chainEntryMode) notificationSink?.invoke(false)
    }

    private fun cancelSimSwitchWork() {
        simSwitchJob?.cancel()
        simSwitchJob = null
        simSwitchInFlight.set(false)
    }

    /**
     * onLost is not proof the tunnel died — the default network may simply have
     * changed. Probe once; only enter the restore waiter if the path is dead.
     */
    private suspend fun verifyPathAfterNetworkChange() {
        if (SystemClock.elapsedRealtime() < connectGraceUntilMs) {
            AppLogRepository.debug(LogSource.POW, "Network change ignored during connect grace")
            return
        }
        if (!networkVerificationMutex.tryLock()) return
        try {
            val session = sessionGeneration.get()
            val sample = probeMutex.withLock {
                if (session != sessionGeneration.get() || !sessionSupposedUp() || retuning.get()) return
                if (!isHealthyPath()) {
                    beginNetworkRestore("network changed")
                    return
                }
                measureQualityProbe(lite = true)
            }
            if (sample <= 0L && session == sessionGeneration.get() &&
                sessionSupposedUp() && !retuning.get()
            ) {
                // Handover blackhole: greeted after the network change but
                // carries nothing — count it toward a carrier flip.
                PowStatusStore.note("Network handover: path carries nothing; checking carrier flip")
                AppLogRepository.warning(LogSource.POW, "Network handover blackhole; counting toward carrier flip")
                noteBlackholeDeath("network handover")
                beginNetworkRestore("network lost")
            }
        } finally {
            networkVerificationMutex.unlock()
        }
    }

    private suspend fun watchLiveness() {
        delay(PowWatchdog.SETTLE_MS)
        if (stopRequested.get() || !innerReady) return
        while (!stopRequested.get()) {
            delay(PowWatchdog.intervalMs(isScreenOn(), PowSocksConnectOnly.activeStreamCount()))
            if (stopRequested.get() || retuning.get() || !innerReady) continue
            val stats = tunStats()
            when (
                val verdict = PowWatchdog.judge(
                    processesAlive = processesAlive(),
                    txBytes = stats.txBytes,
                    rxBytes = stats.rxBytes,
                    previousTx = watchdogTx,
                    previousRx = watchdogRx,
                    processMisses = watchdogProcessMisses,
                    stallStrikes = watchdogStallStrikes,
                )
            ) {
                is PowWatchdog.Verdict.Healthy -> {
                    watchdogProcessMisses = 0
                    watchdogStallStrikes = 0
                    val idle = stats.txBytes == watchdogTx && stats.rxBytes == watchdogRx
                    watchdogTx = stats.txBytes
                    watchdogRx = stats.rxBytes
                    if (!idle) {
                        blackholeStrikes = 0
                        idleProbeMisses = 0
                        idleIntervals = 0
                    } else if (currentSettings.idleBridgeCheck && !retuning.get()) {
                        // Idle bridge proof: socket state is not proof the
                        // tunnel carries; do a real round trip now and then.
                        idleIntervals += 1
                        val every = if (isScreenOn()) 4 else 2
                        if (idleIntervals >= every) {
                            idleIntervals = 0
                            val sample = try {
                                PowPathProbe.measureMsLite(socksPort)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                -1L
                            }
                            if (sample > 0L) {
                                idleProbeMisses = 0
                                AppLogRepository.debug(
                                    LogSource.POW,
                                    "Idle bridge round trip ok (${sample}ms)",
                                )
                            } else {
                                idleProbeMisses += 1
                                AppLogRepository.warning(
                                    LogSource.POW,
                                    "Idle bridge round trip failed ($idleProbeMisses)",
                                )
                                PowStatusStore.note(
                                    "Idle bridge proof failed ($idleProbeMisses)",
                                    failed = idleProbeMisses >= 2,
                                )
                                if (idleProbeMisses >= 2) {
                                    idleProbeMisses = 0
                                    noteBlackholeDeath("idle bridge check")
                                    notifyPathLost("idle bridge round trip failed")
                                }
                            }
                        }
                    }
                }
                is PowWatchdog.Verdict.Strike -> {
                    if (verdict.reason == "engine process exited") {
                        watchdogProcessMisses = verdict.nextStrikes
                    } else {
                        watchdogProcessMisses = 0
                        watchdogStallStrikes = verdict.nextStrikes
                    }
                    watchdogTx = stats.txBytes
                    watchdogRx = stats.rxBytes
                    AppLogRepository.debug(
                        LogSource.POW,
                        "Watchdog strike ${verdict.nextStrikes}: ${verdict.reason}",
                    )
                }
                is PowWatchdog.Verdict.Dead -> {
                    watchdogProcessMisses = 0
                    watchdogStallStrikes = 0
                    watchdogTx = stats.txBytes
                    watchdogRx = stats.rxBytes
                    AppLogRepository.warning(LogSource.POW, "Watchdog: ${verdict.reason}")
                    if (verdict.reason.contains("answered nothing")) {
                        noteBlackholeDeath("watchdog")
                    }
                    notifyPathLost(verdict.reason)
                }
            }
        }
    }

    private fun setRetuning(active: Boolean) {
        retuning.set(active)
        PowSocksConnectOnly.discardPassiveSamples()
        if (active) PowDnsWarm.cancel()
        PowUiProbeGate.setRetuning(active)
        PowLiveExit.updatePath { it.copy(retuning = active) }
    }

    private suspend fun watchQuality() {
        var interval = PowQualityPolicy.SETTLE_MS
        var lastTraffic = trafficSnapshot()
        var badStreak = 0
        var lastSampleAt = 0L
        while (!stopRequested.get()) {
            val before = lastTraffic
            delay(interval)
            interval = PowQualityPolicy.adaptiveIntervalMs(isScreenOn(), isPowerSave())
            lastTraffic = trafficSnapshot()
            val traffic = lightTrafficWindow(before, lastTraffic)
            if (traffic == null) {
                badStreak = 0
                recentSamples = mutableListOf()
                continue
            }
            lastTraffic = traffic
            val sample = measureOptionalQualityProbe(before, lite = false) ?: continue
            if (!allowsOptionalQualityWork(before, trafficSnapshot())) continue
            if (traffic.atMs - lastSampleAt > PowQualityPolicy.PASSIVE_SAMPLE_MAX_AGE_MS) {
                badStreak = 0
                recentSamples = mutableListOf()
            }
            lastSampleAt = traffic.atMs
            // Adaptive obfuscation check
            val elapsedStable = SystemClock.elapsedRealtime() - lastStableAt
            PowAdaptiveObfuscation.shouldDisableFragmentation(appContext, elapsedStable)
            val jitterHigh = PowQualityPolicy.isJitterHigh(recentSamples + sample)
            PowAdaptiveObfuscation.onProbe(sample > 0L, jitterHigh)
            if (jitterHigh && sample > 0L) {
                PowAdaptiveObfuscation.shouldEnableFragmentation(appContext, true)
            }
            recentSamples.add(sample)
            if (recentSamples.size > 4) recentSamples.removeAt(0)
            val degraded = if (baselineRttMs > 0L) {
                PowQualityPolicy.isDegraded(baselineRttMs, sample)
            } else {
                sample <= 0L
            }
            if (!degraded && sample > 0L) {
                badStreak = 0
                lastStableAt = SystemClock.elapsedRealtime()
                if (baselineRttMs <= 0L) {
                    baselineRttMs = sample
                    AppLogRepository.info(LogSource.POW, "Yosra EoW path baseline ${sample}ms")
                    recordStrategyRtt(sample)
                } else if (sample < baselineRttMs) {
                    baselineRttMs = (baselineRttMs * 3L + sample) / 4L
                }
                kickDnsWarm(traffic)
                continue
            }
            badStreak += 1
            val required = PowQualityPolicy.requiredBadStreak(recentSamples)
            if (badStreak < required) continue
            val elapsed = SystemClock.elapsedRealtime() - lastRetuneAt
            if (lastRetuneAt > 0L && elapsed < PowQualityPolicy.RETUNE_COOLDOWN_MS) continue
            if (qualityRetunes.get() >= PowQualityPolicy.MAX_QUALITY_RETUNES) continue
            badStreak = 0
            val detail = if (sample <= 0L) "probe failed streak=$required" else "rtt ${sample}ms vs ${baselineRttMs}ms jitter=$jitterHigh"
            requestQualityRetune(detail)
        }
    }

    private suspend fun requestQualityRetune(reason: String) {
        if (!retuneMutex.tryLock()) return
        try {
            if (stopRequested.get() || ghostServing || qualityRetunes.get() >= PowQualityPolicy.MAX_QUALITY_RETUNES) return
            qualityRetunes.incrementAndGet()
            // Make-before-break: a second Psiphon comes up beside the live one. If it
            // fails, the live tunnel is kept as is and the ladder is not restarted.
            if (ghostEligible() && ghostInFlight.compareAndSet(false, true)) {
                try {
                    ghostInnerHandover(reason)
                    return
                } finally {
                    ghostInFlight.set(false)
                }
            }
            // Level C: try ghost handover first for zero-downtime, fallback to hard retune.
            if (!proxyMode && PowTun2Socks.isRunning && ghostInFlight.compareAndSet(false, true)) {
                try {
                    val ghostOk = tryGhostHandover(reason)
                    if (ghostOk) return
                } finally {
                    ghostInFlight.set(false)
                }
            }
            retuneLocked(reason, quality = true)
        } finally {
            retuneMutex.unlock()
        }
    }

    private fun ghostEligible(): Boolean =
        currentSettings.ghostHandover &&
            !currentSettings.psiphonTunnelPool &&
            !proxyMode && !warpOnly && !gateMode && !stopRequested.get() &&
            PowTun2Socks.isRunning && innerReady &&
            lastPsiphonConfig.isNotBlank() &&
            isScreenOn()

    /** Returns true when traffic moved to a new tunnel; false keeps the old one untouched. */
    private suspend fun ghostInnerHandover(reason: String): Boolean {
        AppLogRepository.info(LogSource.POW, "Ghost handover ($reason)")
        setRetuning(true)
        try {
            val port = ghostInner.warm(lastPsiphonConfig, PowQualityPolicy.GHOST_HANDOVER_TIMEOUT_MS)
            if (port <= 0 || stopRequested.get()) {
                if (port > 0) ghostInner.release("session stopping")
                AppLogRepository.warning(LogSource.POW, "Ghost handover failed; keeping the current tunnel")
                return false
            }
            val ghostMs = PowPathProbe.measureMsLite(port)
            if (ghostMs <= 0L) {
                ghostInner.release("probe failed")
                AppLogRepository.warning(LogSource.POW, "Ghost tunnel did not answer a probe; keeping the current tunnel")
                return false
            }
            ghostServing = true
            PowSocksConnectOnly.setUpstreamPort(port)
            AppLogRepository.success(LogSource.POW, "Ghost handover: traffic moved to the new tunnel (${ghostMs}ms)")
            // Rebuild tunnel 1 while the ghost serves; when it connects, onConnected flips back.
            innerReady = false
            discardPsiphonClient()
            if (stopRequested.get()) return true
            delay(400)
            val keepExit = PowRegions.egressRegion(currentSettings.exitCountryCode) != null
            val connected = CompletableDeferred<Unit>()
            retuneSignal = connected
            innerCallbacksArmed.set(true)
            startPsiphonTunnel(keepExit = keepExit)
            val back = withTimeoutOrNull(PowQualityPolicy.INNER_RETUNE_TIMEOUT_MS) { connected.await(); true } ?: false
            if (back) {
                finishGhost()
            } else {
                // No ladder restart: the ghost keeps serving and tunnel 1 keeps trying;
                // its onConnected hands traffic back later.
                AppLogRepository.warning(LogSource.POW, "Tunnel 1 not back yet; the ghost tunnel keeps serving")
            }
            lastRetuneAt = SystemClock.elapsedRealtime()
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            AppLogRepository.warning(LogSource.POW, "Ghost handover error: ${error.message}")
            return false
        } finally {
            retuneSignal = null
            setRetuning(false)
        }
    }

    /** Tunnel 1 is connected again: move the relay back and stop the ghost. */
    private suspend fun finishGhost() {
        if (!ghostServing || !ghostFinishing.compareAndSet(false, true)) return
        try {
            val session = sessionGeneration.get()
            val primaryPort = socksPort
            val switched = PowGhostHandover.verifiedHandback(
                primaryPort = primaryPort,
                isCurrent = {
                    ghostServing && innerReady && psiphonTunnelCount.get() > 0 && !stopRequested.get() &&
                        !VpnPauseStore.isPaused() && sessionGeneration.get() == session &&
                        socksPort == primaryPort
                },
                probe = { port -> PowPathProbe.measureMsLite(port) },
                switch = { port, sample ->
                    PowSocksConnectOnly.setUpstreamPort(port)
                    ghostServing = false
                    baselineRttMs = sample
                    recordStrategyRtt(sample)
                    AppLogRepository.success(
                        LogSource.POW, "Ghost handover done; tunnel 1 verified ($sample ms)",
                    )
                },
            )
            if (!switched) {
                if (ghostServing && sessionGeneration.get() == session) {
                    AppLogRepository.debug(LogSource.POW, "Tunnel 1 failed verification; keeping the working ghost")
                }
                return
            }
            // Give streams opened on the ghost a moment before it goes.
            delay(GHOST_DRAIN_MS)
            if (!ghostServing && sessionGeneration.get() == session) ghostInner.release("handover finished")
        } finally {
            ghostFinishing.set(false)
        }
    }

    /** Any other rebuild owns tunnel 1 again: drop the ghost and point the relay at tunnel 1. */
    private suspend fun dropGhost(reason: String) {
        if (!ghostServing && !ghostInner.active) return
        ghostServing = false
        PowSocksConnectOnly.setUpstreamPort(socksPort)
        ghostInner.release(reason)
    }

    private suspend fun tryGhostHandover(reason: String): Boolean {
        AppLogRepository.info(LogSource.POW, "Ghost handover attempt ($reason)")
        setRetuning(true)
        // Warm shadow outer on 1821 — does not disturb live 1820.
        val shadowOuter = runCatching {
            // We cannot truly run two PowNative instances simultaneously (native singleton),
            // so ghost handover degrades to inner-only if outer is singleton-locked.
            // Attempt inner-only ghost: keep outer, rebuild inner on shadow port.
            null as String?
        }.getOrNull()
        // Fallback path: inner shadow handover (outer stays, inner flips port)
        return try {
            retuneInnerOnly("ghost:$reason")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) { false }
        finally { setRetuning(false) }
    }

    private suspend fun retuneLocked(reason: String, quality: Boolean): Boolean {
        if (stopRequested.get()) return false
        if (!proxyMode && !PowTun2Socks.isRunning) return false
        // Psiphon only: there is no WARP hop to refresh; rebuild Psiphon alone.
        if (psiphonOnly) return retuneInnerOnly("psiphon-only:$reason")
        dropGhost("full retune")
        val optimized = currentSettings.optimizedMode
        setRetuning(true)
        PowSocksConnectOnly.setFailFast(true)
        // A quality retune always lets open relays finish gracefully; only
        // recovery (hard failure) drops them at once.
        if (quality) PowSocksConnectOnly.drainRelaysGracefully(600)
        else PowSocksConnectOnly.dropRelays()
        AppLogRepository.info(
            LogSource.POW,
            "Refreshing Yosra EoW path behind the VPN ($reason, ${if (quality) "quality" else "recovery"})",
        )
        innerReady = false
        return try {
            if (!optimized || !quality) {
                // The cached WARP endpoint may be why the path died — forget it so the
                // reconnect cannot land back on the same dead hop.
                val forgotten = PowCoreConfig.forgetPathMemory(appContext)
                if (forgotten > 0) {
                    AppLogRepository.info(LogSource.POW, "Cleared $forgotten cached WARP endpoint(s) for a fresh hop")
                }
            }
            discardPsiphonClient()
            withContext(Dispatchers.IO) { stopGateExit() }
            delay(350)
            if (stopRequested.get()) return false
            if (!stopOuterLeg()) return false
            // Re-bind VpnService.protect to the active network after tearing
            // the outer leg (SIM switch / radio change / mid-session death).
            runCatching { PowNative.attach(service) }
            if (stopRequested.get()) return false
            val outer = if (optimized && quality) {
                raiseOuterLeg(
                    discovery = PowCoreConfig.DISCOVERY_CACHE,
                    scanMode = PowCoreConfig.normalizeScanMode(currentSettings.scanMode),
                    silent = true,
                    retune = true,
                )
            } else {
                // Recovery = reconnect: same scan mode, deep waves and
                // budget as a manual connect, manual carrier pin kept.
                raiseOuterLeg(
                    discovery = PowCoreConfig.DISCOVERY_FRESH,
                    scanMode = PowCoreConfig.normalizeScanMode(currentSettings.scanMode),
                    silent = true,
                    retune = true,
                    recovery = true,
                )
            }
            if (outer == null) {
                AppLogRepository.warning(LogSource.POW, "Could not raise a fresh WARP hop")
                return false
            }
            if (stopRequested.get()) return false
            if (warpOnly) {
                // WARP-only (incl. chain entry): the fresh outer leg is the
                // whole path; never rebuild a Psiphon inner behind it.
                innerReady = true
                lastRetuneAt = SystemClock.elapsedRealtime()
                AppLogRepository.success(
                    LogSource.POW,
                    "WARP-only path refreshed via $outer",
                )
                return true
            }
            if (gateMode) {
                // Fresh carrier is up: re-raise the Riseup / VPN Gate exit
                // on it; the session SOCKS port (and TUN relay) is unchanged.
                startGateExit()
                if (stopRequested.get()) return false
                innerReady = true
                lastRetuneAt = SystemClock.elapsedRealtime()
                val sample = PowPathProbe.measureMsLite(socksPort)
                if (sample > 0L) {
                    baselineRttMs = sample
                    recentSamples = mutableListOf(sample)
                    lastStableAt = SystemClock.elapsedRealtime()
                }
                AppLogRepository.success(
                    LogSource.POW,
                    "Yosra EoW path refreshed via $outer · ${gateExitLabel()} exit" +
                        gateCountrySuffix(gateObservedCountry) +
                        if (sample > 0L) " (${sample}ms)" else "",
                )
                return true
            }
            armRegionPhase(retune = true)
            ladderIndex = rememberedLadderStart()
            ladderAttempts = 0
            val keepExit = PowRegions.egressRegion(currentSettings.exitCountryCode) != null
            if (!connectPsiphonThroughLadder(keepExit, retune = true)) {
                AppLogRepository.warning(LogSource.POW, "Psiphon did not reconnect through the new hop in time")
                return false
            }
            if (stopRequested.get()) return false
            lastRetuneAt = SystemClock.elapsedRealtime()
            delay(400)
            val sample = PowPathProbe.measureMsLite(socksPort)
            if (sample > 0L) {
                baselineRttMs = sample
                recordStrategyRtt(sample)
                recentSamples = mutableListOf(sample)
                lastStableAt = SystemClock.elapsedRealtime()
            }
            AppLogRepository.success(
                LogSource.POW,
                "Yosra EoW path refreshed via $outer" + if (sample > 0L) " (${sample}ms)" else "",
            )
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            AppLogRepository.warning(LogSource.POW, "Yosra EoW path refresh failed: ${error.message}")
            false
        } finally {
            innerCallbacksArmed.set(true)
            PowSocksConnectOnly.setFailFast(false)
            setRetuning(false)
        }
    }

    private suspend fun <T> withRetuneHunt(block: suspend () -> T): T {
        val previousScan = runCatching { Os.getenv("AETHER_SCAN") }.getOrNull()
        val previousQuick = runCatching { Os.getenv("AETHER_QUICK_RECONNECT") }.getOrNull()
        try {
            runCatching { Os.setenv("AETHER_SCAN", "turbo", true) }
            runCatching { Os.setenv("AETHER_QUICK_RECONNECT", "0", true) }
            return block()
        } finally {
            restoreEnv("AETHER_SCAN", previousScan)
            restoreEnv("AETHER_QUICK_RECONNECT", previousQuick)
        }
    }

    private fun restoreEnv(key: String, previous: String?) {
        runCatching {
            if (previous == null) {
                Os.unsetenv(key)
            } else {
                Os.setenv(key, previous, true)
            }
        }
    }

    companion object {
        private const val CONNECT_GRACE_MS = 8_000L
        private const val OUTER_START_GRACE_MS = 4_000L
        // The native H2 setup timeout is 10s; leave room for handing off to SOCKS.
        private const val MASQUE_H2_PEER_STARTUP_MS = 12_000L
        private const val MASQUE_PATH_RECOVERY_MS = 45_000L
        private const val OUTER_STOP_GRACE_MS = 4_000L
        private const val INNER_CONNECT_TIMEOUT_MS = 8 * 60_000L
        private const val GHOST_DRAIN_MS = 3_000L
    }
}

internal fun powOuterStartupRemainingMs(
    nowMs: Long,
    scanDeadlineMs: Long,
    peerSelectedAtMs: Long?,
    peerStartupMs: Long,
): Long {
    val deadlineMs = if (peerSelectedAtMs != null && peerSelectedAtMs <= scanDeadlineMs) {
        maxOf(scanDeadlineMs, peerSelectedAtMs + peerStartupMs)
    } else scanDeadlineMs
    return (deadlineMs - nowMs).coerceAtLeast(0L)
}
