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
    private var tunBackend = TunBackend.HEV
    private val store = PowEngineStore.get(appContext)
    private val lifecycle = Mutex()
    private val retuneMutex = Mutex()
    private val probeMutex = Mutex()
    private val networkVerificationMutex = Mutex()
    @Volatile private var sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stopRequested = AtomicBoolean(false)
    private val retuning = AtomicBoolean(false)
    private val innerCallbacksArmed = AtomicBoolean(true)
    private val crashRecovers = AtomicInteger(0)
    private val sessionGeneration = AtomicInteger(0)
    private val psiphonGeneration = AtomicInteger(0)
    private val psiphonClientGeneration = AtomicInteger(0)
    private val masquePath = PowMasquePath()
    /** Official unmodified Aether core, child process on CHAIN_SOCKS_PORT. */
    private val aetherCore = OfficialAetherCore(service).also { core ->
        core.onProcessDied = { label ->
            sessionScope.launch { onOuterLegDied(label) }
        }
    }
    /**
     * Second, independent core for the Fast-ranking background search:
     * own SOCKS port and work directory, silent steps, no death
     * callback — scanning/measuring candidates never touches the live
     * leg on [CHAIN_SOCKS_PORT]. Created lazily on first use.
     */
    @Volatile private var candidateCore: OfficialAetherCore? = null
    private fun candidateCore(): OfficialAetherCore =
        candidateCore ?: OfficialAetherCore(
            service,
            socksPort = CANDIDATE_SOCKS_PORT,
            workDirName = "aether-candidate",
        ).also { core ->
            // Scan candidates from the background search are shown
            // like any other scanned address; other candidate-core
            // steps stay silent so the live connection's steps are
            // not overwritten.
            core.onStep = { text, _ ->
                when {
                    text.startsWith("Gateway scan progress") -> PowStatusStore.progress(text)
                    text.startsWith("Scan ") ->
                        PowStatusStore.scan(text, text.substringAfterLast(' '))
                    text.startsWith("IPv6 unavailable") ->
                        PowStatusStore.note(text)
                }
            }
            core.onRawLog = { line ->
                AppLogRepository.debug(LogSource.POW, "Aether candidate: ${line.take(500)}")
            }
            core.onProcessDied = null
            candidateCore = core
        }
    // Live Psiphon trouble during the Fast background search:
    // port-forward failures count 1, an SSH keepalive timeout
    // counts 3. The background search abandons itself at 3 so the
    // candidate core stops competing with a struggling live path.
    private val psiphonTroubleEvents = AtomicInteger(0)
    @Volatile private var fastRankJob: Job? = null
    private val fastRankRoundStarted = AtomicBoolean(false)
    private val fastRankSwitches = AtomicInteger(0)
    private val txBytes = AtomicLong(0L)
    private val rxBytes = AtomicLong(0L)
    private val txPackets = AtomicLong(0L)
    private val rxPackets = AtomicLong(0L)
    @Volatile private var psiphon: PowPsiphonClient? = null
    @Volatile private var lastPsiphonConfig = ""
    /** Temporary handshake-helper Psiphon; separate from exit and tunnel 2. */
    private val handshakeHelper by lazy { PowHandshakeHelper(service) }
    private val sidecar by lazy {
        PowPsiphonSidecar(service, { sent, received ->
            if (sent > 0) {
                txBytes.addAndGet(sent)
                txPackets.incrementAndGet()
            }
            if (received > 0) {
                rxBytes.addAndGet(received)
                rxPackets.incrementAndGet()
            }
        })
    }

    @Volatile private var tunFd: ParcelFileDescriptor? = null
    @Volatile private var ownsTun = false
    @Volatile private var proxyMode = false
    @Volatile private var socksPort = SOCKS_PORT
    @Volatile private var outerCommitted = false
    @Volatile private var directPsiphon = false
    @Volatile private var warpOnly = false
    /**
     * Chained-exit entry: this coordinator only raises the WARP leg for the
     * Xray Auto exit dialling through it. The VPN service owns connection
     * state, health and recovery, so this mode publishes neither Connected
     * nor its own session watch (watchdog / network restore).
     */
    @Volatile private var chainEntryMode = false
    @Volatile private var xrayExitActive = false
    @Volatile private var fastSwitchExitActive = false
    @Volatile private var xrayExitCountry = ""
    /** User picked 'Psiphon only': no EoW core/WARP leg at all, for connect and every retune. */
    @Volatile private var psiphonOnly = false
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
    /** IPv6-off APN hint is shown at most once per connection. */
    @Volatile private var ipv6HintShown = false
    @Volatile private var connectInProgress = false
    @Volatile private var sessionMtu = PowTunRelayConfig.DEFAULT_MTU
    @Volatile private var watchdogJob: Job? = null
    @Volatile private var retuneSignal: CompletableDeferred<Unit>? = null
    @Volatile private var lastOuterProtocol = ""
    @Volatile private var wonTransport = ""
    @Volatile private var wonIp = ""
    @Volatile private var lastRetuneAt = 0L
    @Volatile private var baselineRttMs = 0L
    @Volatile private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile var notificationSink: ((Boolean) -> Unit)? = null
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
    private val healthEvictGateway = AtomicBoolean(false)
    // Five prepared standby gool/WARP cores (Heydar): distinct
    // gateway IPs, own port/identity/folder, data+exit verified,
    // ready for an instant relay-upstream switch on stall.
    private class Standby(val slot: Int, val port: Int, var core: OfficialAetherCore) {
        @Volatile var gateway: String? = null
        @Volatile var ready: Boolean = false
        /** Ready Psiphon exit through this core (Psiphon-exit mode). */
        @Volatile var psiphon: PowPsiphonSidecar? = null
        @Volatile var exitPort: Int = port
    }
    /** Standby core/Psiphon detached into live service after a switch. */
    private val liveStandbyCores = mutableListOf<OfficialAetherCore>()
    private val liveStandbyPsiphons = mutableListOf<PowPsiphonSidecar>()
    private val standbys = mutableListOf<Standby>()
    @Volatile private var standbyJob: Job? = null
    private var standbyProbeIndex = 0
    @Volatile private var lastStandbyProbeAtMs = 0L
    private val psiphonTunnelCount = AtomicInteger(0)
    private val outerGeneration = AtomicInteger(0)
    /**
     * True when the last [raiseOuterLeg] failed its gate with ranking
     * on (Best: TLS/speed; Fast: TLS): Psiphon must not start (not
     * even directly) and no extra fallback round may bypass the cap.
     */
    @Volatile private var outerGateFailed = false
    @Volatile private var zeroTunnelJob: Job? = null

    val tunAddress: PowTun2Socks.PrivateAddress
        get() = PowTun2Socks.privateAddress

    fun isRetuning(): Boolean = retuning.get()

    fun isAwaitingNetworkRestore(): Boolean = restoreWaiting.get()

    fun isHealthyPath(): Boolean =
        !stopRequested.get() &&
            innerReady &&
            (warpOnly || psiphonTunnelCount.get() > 0 ||
                
                (fastSwitchExitActive && sidecar.isSwitchPrepared())) &&
            (proxyMode || PowTun2Socks.isRunning) &&
            (directPsiphon || (aetherCore.isRunning() && aetherCore.isReady()))

    fun isRunning(): Boolean {
        if (retuning.get()) {
            return !stopRequested.get() && (proxyMode || PowTun2Socks.isRunning)
        }
        return innerReady &&
            (proxyMode || PowTun2Socks.isRunning) &&
            (directPsiphon || aetherCore.isRunning())
    }

    fun isOuterRunning(): Boolean = aetherCore.isRunning()

    fun isRelayRunning(): Boolean = proxyMode || PowTun2Socks.isRunning

    fun socksPort(): Int = socksPort

    fun isChainEntry(): Boolean = chainEntryMode

    /** Store settings with the chain-entry WARP-only exit forced (never persisted). */
    private fun effectiveStoreSettings(): PowEngineSettings =
        if (chainEntryMode) {
            // Chain entry is a plain WARP entry for Xray: the gool
            // carrier is a WARP-only user choice and must not slow or
            // re-route the entry leg, so the entry uses auto MASQUE.
            store.snapshot().let { snapshot ->
                snapshot.copy(
                    exitMode = PowEngineSettings.EXIT_WARP,
                    carrierChoice = if (
                        snapshot.carrierChoice == PowCoreConfig.CHOICE_GOOL
                    ) {
                        PowCoreConfig.CHOICE_AUTO
                    } else {
                        snapshot.carrierChoice
                    },
                    handshakeExitMode = PowEngineSettings.HANDSHAKE_OFF,
                )
            }
        } else {
            store.snapshot()
        }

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
        sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        tunBackend = backend
        DomesticDirect.ensure(appContext)
        val iranOn = NetworkGuardStore.get(appContext).snapshot().iranDirect
        DomesticDirect.applyEnabled(iranOn)
        PowSocksConnectOnly.setDomesticDirect(iranOn)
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
        sessionMtu = PowTunRelayConfig.DEFAULT_MTU
        activeTunnelProtocol = ""
        lastOuterProtocol = ""
        wonTransport = ""
        wonIp = ""
        baselineRttMs = 0L
        lastRetuneAt = 0L
        crashRecovers.set(0)
        outerGateFailed = false
        fastRankRoundStarted.set(false)
        fastRankSwitches.set(0)
        ipv6HintShown = false
        currentSettings = effectiveStoreSettings().validated()
        connectInProgress = true
        // Chain entry is proxy-only on the official core's own SOCKS port, so
        // Xray dials 127.0.0.1:CHAIN_SOCKS_PORT directly (no relay singleton,
        // no TUN). That port must stay distinct from the Xray SOCKS inbound.
        proxyMode = chainEntryMode || settings.connectionMode == CONNECTION_MODE_PROXY
        socksPort = when {
            chainEntryMode -> CHAIN_SOCKS_PORT
            proxyMode -> settings.socksPort
            else -> SOCKS_PORT
        }
        PowLiveExit.reset()
        armRegionPhase()
        ladderIndex = rememberedLadderStart()
        ladderAttempts = 0
        if (currentSettings.exitMode != PowEngineSettings.EXIT_PSIPHON) {
            aetherCore.availabilityError()?.let { error(it) }
        }
        try {
            coroutineScope {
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
                // validated() has already migrated removed carriers:
                // only Auto / MASQUE H2 / MASQUE H3 can remain. Auto is
                // H3 first with H2 fallback inside the official core; a
                // manual H2/H3 pin is a single attempt, never switched.
                val carrierLabel = when (currentSettings.carrierChoice) {
                    "masque-h2" -> "MASQUE HTTP/2"
                    "masque-h3" -> "MASQUE HTTP/3"
                    PowCoreConfig.CHOICE_GOOL ->
                        "gool foreign WARP exit ${currentSettings.goolCountryCode ?: "auto"}"
                    else -> "auto (H3 first, H2 fallback)"
                }
                PowStatusStore.note("Carrier type $carrierLabel")
                AppLogRepository.info(LogSource.POW, "Carrier type=$carrierLabel")
                weakProfile().takeIf { it.weak }?.let { profile ->
                    AppLogRepository.info(
                        LogSource.POW,
                        "Weak-link mode active (${profile.reason}): standby " +
                            "${profile.standbyTarget} deferred " +
                            "${profile.standbyStartDelayMs / 1000}s, Fast background " +
                            "search off, health ${profile.healthStrikes} strikes, " +
                            "speed sample ${profile.speedSampleBytes / 1000}KB, " +
                            "effective minimum ${effectiveMinKbps()}kbps",
                    )
                    PowStatusStore.note("Weak network: gentle mode on")
                }
                // The opener choice is a user setting, so it shows in the
                // steps like the carrier; the raw log keeps the exact flag.
                val openerMode = currentSettings.masqueOpenerMode
                PowStatusStore.note("STUN opener $openerMode")
                AppLogRepository.info(
                    LogSource.POW,
                    "MASQUE opener mode=$openerMode (--opener $openerMode on HTTP/3 attempts)",
                )
                // Gool is a carrier type now: when chosen it IS the
                // foreign WARP exit (shown in the carrier step above);
                // the raw log keeps the exact flags and strict country.
                if (currentSettings.goolActive) {
                    val goolLabel = currentSettings.goolCountryCode ?: "auto"
                    AppLogRepository.info(
                        LogSource.POW,
                        "Carrier gool country=${currentSettings.goolExitMode} " +
                            "(--gool --nat64 $goolLabel" +
                            (currentSettings.goolCountryCode?.let { " --exit-loc $it" } ?: "") +
                            "); foreign WARP exit, two tunnels, slower than WARP alone; " +
                            "no Psiphon/handshake exit stacked",
                    )
                }
                // Handshake helper: same honesty — active, or inactive
                // with the exact reason, never silently stacked.
                val handshakeMode = currentSettings.handshakeExitMode
                if (currentSettings.handshakeActive) {
                    val country = currentSettings.handshakeCountryCode.orEmpty()
                    PowStatusStore.note("Handshake helper $country")
                    AppLogRepository.info(
                        LogSource.POW,
                        "Handshake helper country=$country (own temporary Psiphon, " +
                            "direct, SOCKS ${PowCoreConfig.HANDSHAKE_SOCKS_PORT}); " +
                            "HTTP/3 only, no HTTP/2 fallback in this mode",
                    )
                } else if (handshakeMode != PowEngineSettings.HANDSHAKE_OFF) {
                    val reason = when {
                        currentSettings.carrierChoice == PowCoreConfig.CHOICE_GOOL ->
                            "gool carrier selected"
                        currentSettings.carrierChoice != PowCoreConfig.CHOICE_MASQUE_H3 ->
                            "MASQUE HTTP/3 carrier not selected"
                        currentSettings.exitMode != PowEngineSettings.EXIT_WARP ->
                            "Psiphon exit selected"
                        else -> "not WARP-only"
                    }
                    PowStatusStore.note("Handshake helper off ($reason)")
                    AppLogRepository.info(
                        LogSource.POW,
                        "Handshake helper mode=$handshakeMode inactive: $reason",
                    )
                }
                if (!proxyMode) {
                    PowTun2Socks.selectPrivateAddress()
                    sessionMtu = PowTunRelayConfig.mtuForChain(
                        minOf(currentSettings.tunMtu, weakProfile().mtuCap),
                        underlyingLinkMtu(),
                        PowTunRelayConfig.MAX_CUSTOM_MTU,
                    )
                }
                psiphonOnly = currentSettings.exitMode == PowEngineSettings.EXIT_PSIPHON
                var outer = if (psiphonOnly) {
                    AppLogRepository.info(LogSource.POW, "Exit: Psiphon only - WARP leg skipped")
                    null
                } else {
                    raiseOuterLeg()
                }
                if (outer == null && chainEntryMode && !psiphonOnly &&
                    currentSettings.carrierChoice != "auto" && !outerGateFailed
                ) {
                    // Chain entry only: the user's manual carrier pin must
                    // not kill Xray before config testing. Fall back to
                    // Auto (H3 first, H2 fallback) for the entry leg only;
                    // direct EoW still respects the manual pin.
                    AppLogRepository.warning(
                        LogSource.POW,
                        "Chain entry carrier $carrierLabel did not come up; " +
                            "falling back to auto MASQUE (H3 first) for the WARP entry",
                    )
                    PowStatusStore.note(
                        "Chain entry fallback: $carrierLabel failed, trying auto MASQUE H3 first",
                        true,
                    )
                    currentSettings = effectiveStoreSettings()
                        .copy(carrierChoice = "auto")
                        .validated()
                    outer = raiseOuterLeg()
                    if (outer != null) {
                        PowStatusStore.note("Chain entry fallback result: WARP entry up via auto carrier")
                    }
                }
                val chain = currentSettings.chainPsiphon
                if (outer == null && !chain) {
                    noteIpv6HintIfNeeded("WARP carried no data")
                    error("WARP did not come up")
                }
                val outerName: String
                if (!chain) {
                    outerName = outer ?: "WARP"
                    if (!proxyMode) openDeviceTun(establishTun)
                    finishWithoutPsiphon()
                } else {
                // Speed/TLS gate failed with ranking on: Psiphon must
                // not start at all, not even directly around the gate.
                if (outer == null && outerGateFailed && !psiphonOnly) {
                    error(
                        "No gateway passed the TLS/speed check; " +
                            "Psiphon was not started",
                    )
                }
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
                if (!connectPsiphon()) {
                    error("Psiphon did not connect in time")
                }
                ensureActive()
                if (!proxyMode) {
                    openDeviceTun(establishTun)
                    val fd = tunFd ?: error("VPN interface missing")
                    PowStatusStore.update(PowPhase.BRIDGING, 90, "Routing device traffic through Yosra EoW")
                    if (!PowSocksConnectOnly.start(TUN_SOCKS_PORT, socksPort)) {
                        error("Could not start whole-device routing")
                    }
                    if (!PowTun2Socks.start(
                            service,
                            fd,
                            TUN_SOCKS_PORT,
                            sessionMtu,
                            tunAddress,
                            tunBackend,
                            udp = false,
                            tcpBufferKb = minOf(currentSettings.tunTcpBufferKb, weakProfile().tcpBufferCapKb),
                        )
                    ) {
                        PowSocksConnectOnly.stop()
                        error("Could not start whole-device routing")
                    }
                    routing = true
                }
                }
                innerReady = true
                connectInProgress = false
                recordLadderWinner()
                maybeStartSidecar()
                if (!chainEntryMode) rememberConnectedMode()
                val ready = readyLine()
                PowStatusStore.update(PowPhase.CONNECTED, 100, ready, outerLabel = outerName)
                AppLogRepository.success(LogSource.POW, ready)
                if (!warpOnly && currentSettings.psiphonStrategy != "auto") {
                    val port = socksPort
                    val client = psiphonClientGeneration.get()
                    sessionScope.launch {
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
                // Best: TLS + speed gate already ran in raiseOuterLeg,
                // before Psiphon/the exit started. Fast: connected
                // without a speed check; the faster-carrier search
                // starts now, in the background.
                maybeStartFastBackgroundRanking()
            }
            if (!chainEntryMode) startSessionWatch()
            startStandbyPool()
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
        cancelWatchWork()
        connectedSignal?.cancel()
        unregisterNetworkCallback()
        sessionScope.coroutineContext[Job]?.cancelAndJoin()
        lifecycle.withLock { stopLocked() }
    }

    /**
     * Non-blocking stop signal. Safe from any thread and idempotent: marks the session as
     * stopping and asks the official core process to end right away, so loops and joins
     * unwind instead of finishing their current step first.
     */
    fun signalStop() {
        stopRequested.set(true)
        cancelZeroTunnelTimeout()
        psiphonTunnelCount.set(0)
        masquePath.reportUnavailable()
        innerAttempt?.connected?.cancel()
        connectedSignal?.cancel()
        retuneSignal?.cancel()
        runCatching { aetherCore.signalStop() }
        runCatching { candidateCore?.signalStop() }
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
                crashRecovers.incrementAndGet() > MAX_CRASH_RECOVERS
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
            }
            // Outer must accept SOCKS and actually forward traffic — isRunning alone can be a zombie.
            val evictDead = healthEvictGateway.getAndSet(false) &&
                !PowTransientFailure.isNetworkDown(appContext)
            if (evictDead) {
                AppLogRepository.warning(
                    LogSource.POW,
                    "EoW health: evicting dead gateway ${aetherCore.selectedGateway}; fresh scan, cached gateway skipped",
                )
            }
            val outerAlive = !evictDead && !escalateCleanRestart && !psiphonOnly &&
                aetherCore.isRunning() &&
                aetherCore.isReady() &&
                outerProxyResponsive()
            val recovered = if (outerAlive) {
                AppLogRepository.info(LogSource.POW, "Outer still healthy — inner-only rebuild")
                retuneInnerOnly(reason)
            } else {
                AppLogRepository.info(LogSource.POW, "Outer down or SOCKS dead — full outer then Psiphon rebuild")
                retuneLocked(reason, freshScan = escalateCleanRestart || evictDead)
            }
            if (recovered) resetWatchdogBaseline()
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
                    sessionScope.launch { verifyPathAfterNetworkChange() }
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

    private fun beginNetworkRestore(reason: String) {
        if (stopRequested.get()) return
        if (!restoreWaiting.compareAndSet(false, true)) return
        innerReady = false
        restoreAttempts.set(0)
        restoreFailures.set(0)
        cancelWatchWork()
        publishReconnecting(reason)
        registerNetworkCallback()
        AppLogRepository.warning(LogSource.POW, "Yosra EoW waiting to reconnect: $reason")
        scheduleRestoreAttempt(reason, immediate = false)
    }

    private fun scheduleRestoreAttempt(reason: String, immediate: Boolean) {
        restoreJob?.cancel()
        val delayMs = if (immediate) 0L else PowNetworkRestore.delayMs(restoreAttempts.getAndIncrement())
        val session = sessionGeneration.get()
        restoreJob = sessionScope.launch {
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
        // beginNetworkRestore cancelled the watchdog; restart the
        // health monitor or the recovered session is unguarded.
        resetWatchdogBaseline()
        startWatchdog()
        startStandbyPool()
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
        val outer = PowStatusStore.status.value.outerLabel.ifBlank { "MASQUE" }
        val ready = readyLine()
        PowStatusStore.update(PowPhase.CONNECTED, 100, ready, outerLabel = outer)
        if (!chainEntryMode) {
            notificationSink?.invoke(true)
            startSessionWatch()
        }
    }

    private suspend fun retuneInnerOnly(reason: String): Boolean {
        if (stopRequested.get() || warpOnly) return !stopRequested.get() && warpOnly
        setRetuning(true)
        stopStandbys()
        PowSocksConnectOnly.setFailFast(true)
        AppLogRepository.info(LogSource.POW, "Inner-only rebuild ($reason)")
        innerReady = false
        return try {
            stopXrayExit()
            discardPsiphonClient()
            if (stopRequested.get()) return false
            delay(400)
            armRegionPhase(retune = true); ladderIndex = rememberedLadderStart(); ladderAttempts = 0
            val keepExit = PowRegions.egressRegion(currentSettings.exitCountryCode) != null
            if (!connectPsiphon(keepExit, retune = true)) {
                if (psiphonOnly) {
                    AppLogRepository.warning(LogSource.POW, "Psiphon-only rebuild timed out")
                    return false
                }
                AppLogRepository.warning(LogSource.POW, "Inner-only rebuild timeout — escalating to full handover")
                return retuneLocked(reason)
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

    /** One outer-leg attempt plan; ranking scans/pins override fields. */
    private data class OuterAttemptPlan(
        val settings: PowEngineSettings,
        val budgetMs: Long,
        val quickReconnect: Boolean = true,
        val peerGateway: String? = null,
        /** Balanced choice: app-layer pool scan (see core). */
        val balancedPoolScan: Boolean = false,
    )

    private data class BestGateway(
        val gateway: String?,
        val carrier: String,
        val kbps: Int,
    )

    /**
     * Raise the WARP leg: one official Aether MASQUE process on
     * [CHAIN_SOCKS_PORT] (127.0.0.1:1820). Auto/gool try H3 then H2
     * inside [OfficialAetherCore.start]; a manual H2/H3 pin is a
     * single attempt and is never switched to the other carrier here.
     *
     * Connection order (Heydar):
     * - Every mode first verifies the real TLS handshake + real data
     *   through the tunnel ([PowGatewaySpeedProbe.verifyTls]). A TLS
     *   failure rejects the gateway in every mode.
     * - Best speed: the first scan follows the user's chosen
     *   search mode — thorough walks all candidates, turbo runs
     *   the core's real turbo scan (first healthy gateway; the
     *   TLS + speed gate below is the real verification), and
     *   balanced always runs the app-layer pool scan (every
     *   ranking mode, Heydar): a thorough core scan stopped at
     *   10 accepted gateways or ~45s, because the core's own
     *   balanced caps H3 at 2 accepted. Every
     *   gateway that one scan accepted forms the candidate pool
     *   (selected first, then best probe RTT). Speed is measured
     *   only on pool members, pinned one by one; a replacement is
     *   never rescanned. At most 3 gateways are measured (2 when
     *   silent/reconnecting), so a thorough pool cannot delay the
     *   connection without bound. A cached gateway that answers
     *   but fails TLS/speed earns exactly one scan in the chosen
     *   mode to build the pool; after that, only the pool. Pool
     *   empty or cap hit fails clearly; Psiphon/the final exit
     *   never starts unmeasured or below the minimum. Turbo is the
     *   exception (Heydar): its pool is small, so when no pool
     *   candidate remains it scans again, within the same attempt
     *   cap and a bounded rescan-cycle cap. Every gateway rejected
     *   in this connection try — slow speed, TLS failure, invalid/
     *   stalled measurement, dead cached — stays eligible
     *   (Heydar): if a later scan in this try returns it again, it
     *   is verified from scratch, because it may answer now. No
     *   same-attempt permanent rejected set skips a gateway a fresh
     *   scan returned; only the existing attempt/cycle caps bound
     *   rechecks, each recheck counts toward them, and a cycle
     *   returning only gateways already rechecked and failed again
     *   escalates once to the bigger pool instead of cycling.
     *   An invalid
     *   measurement retries the same gateway up to
     *   [GATEWAY_SPEED_MEASURE_TRIES] times before rejecting it.
     * - Fast: NO speed check before connecting. The first
     *   TLS-verified gateway is committed at once and Psiphon/the
     *   exit starts; afterwards [maybeStartFastBackgroundRanking]
     *   measures the current gateway and searches for a clearly
     *   faster carrier on a second core, switching at most once.
     *   Only a TLS failure (gateway passes no data) moves on, at
     *   most [FAST_RANK_MAX_CANDIDATES] attempts, so a dead gateway
     *   never becomes the connection. With the balanced choice the
     *   replacement is the next member of the same pool; other
     *   scan modes rescan as before.
     * - Off: TLS-verified leg committed, no speed measurement ever.
     *   With the balanced choice the pool is built the same way
     *   and a TLS failure takes the next pool member.
     */
    private suspend fun raiseOuterLeg(
        silent: Boolean = false,
        plan: OuterAttemptPlan? = null,
    ): String? {
        if (stopRequested.get()) return null
        outerGateFailed = false
        val rankingMode = currentSettings.gatewaySpeedRankingMode
        val ranking = rankingMode != PowEngineSettings.GATEWAY_SPEED_OFF
        val bestMode = rankingMode == PowEngineSettings.GATEWAY_SPEED_BEST
        // Balanced always gets the bigger app-layer pool, in every
        // ranking mode (Heydar: not only in Best speed), and a
        // replacement comes from that pool, never a rescan.
        val balancedPool =
            currentSettings.scanMode == PowCoreConfig.SCAN_BALANCED
        val originalPlan = (plan ?: OuterAttemptPlan(
            settings = currentSettings,
            budgetMs = OfficialAetherCore.defaultAttemptTimeoutMs(currentSettings),
        )).let { base ->
            if (balancedPool && base.peerGateway == null) {
                base.copy(
                    balancedPoolScan = true,
                    budgetMs = BALANCED_POOL_SCAN_BUDGET_MS,
                )
            } else {
                base
            }
        }
        // Distinct-gateway attempt cap. Best speed measures pool
        // members until one passes or the pool is exhausted (up
        // to the 10-gateway pool; the old cap of 3 failed with 7
        // pool members unmeasured in the 24 Dec log). Turbo gets
        // 6 distinct gateways within its rescan cycles. Recovery
        // (silent) uses the same caps as a manual connect — it
        // used to get 2 and never connect. Rechecks of previously
        // rejected gateways do not burn this distinct budget.
        val maxAttempts = when {
            !ranking && !balancedPool -> 1
            !bestMode -> FAST_RANK_MAX_CANDIDATES
            currentSettings.scanMode == PowCoreConfig.SCAN_TURBO ->
                BEST_TURBO_MAX_DISTINCT
            else -> OfficialAetherCore.BALANCED_POOL_TARGET
        }
        var attemptPlan = originalPlan
        var attemptsUsed = 0
        // Best-speed pool: accepted gateways of the one scan,
        // selected first then best RTT, consumed by pinning.
        val pool = ArrayDeque<BestGateway>()
        var poolBuilt = false
        var scanAfterCacheUsed = false
        var turboRescanCycles = 0
        // A turbo rescan that returns only already-rejected
        // gateways must not repeat (run-109 log: 5 cycles of the
        // same two gateways, ~20s each). It escalates once to a
        // bigger-pool (balanced) scan for a fresh candidate, and
        // after that the gate fails clearly instead of looping.
        var turboRescanNoFresh = false
        var balancedEscalationUsed = false
        val triedGateways = mutableSetOf<String>()
        // Rejected in THIS connection try, exact ip:port -> reason
        // (speed / tls / invalid / dead). NOT a permanent skip set
        // (Heydar): if a later scan returns one again it is
        // verified from scratch — it may answer now — and the
        // recheck counts toward the same attempt cap. A fresh user
        // connect starts clean.
        val rejectedReasons = mutableMapOf<String, String>()
        // Gateways already rechecked once after a rejection in this
        // try. A rescan cycle returning only these (failed again)
        // escalates to the one bigger-pool scan instead of cycling.
        val recheckedGateways = mutableSetOf<String>()
        var rechecksUsed = 0
        // Previously rejected gateways deferred behind distinct
        // candidates; rechecked only when no distinct candidate
        // or scan remains (distinct-first, Heydar 24 Dec log:
        // the same gateway burned attempt 3/3 and disconnected).
        val deferredRechecks = ArrayDeque<BestGateway>()
        var transientCycles = 0
        val turboScan = bestMode &&
            currentSettings.scanMode == PowCoreConfig.SCAN_TURBO
        val gateFailNote = if (bestMode) {
            "No gateway passed the speed check; connection not started"
        } else {
            "No gateway passed verification; connection not started"
        }

        fun poolHasNext(): Boolean =
            pool.any { it.gateway !in triedGateways } ||
                (deferredRechecks.isNotEmpty() &&
                    rechecksUsed < MAX_GATEWAY_RECHECKS) ||
                pool.any {
                    it.gateway in triedGateways &&
                        it.gateway !in recheckedGateways &&
                        rechecksUsed < MAX_GATEWAY_RECHECKS
                } ||
                ((bestMode || balancedPool) && !poolBuilt && !scanAfterCacheUsed) ||
                (turboScan && !balancedEscalationUsed &&
                    (turboRescanCycles < MAX_TURBO_RESCAN_CYCLES ||
                        turboRescanNoFresh))

        /**
         * Next Best attempt without a replacement rescan: the next
         * untried pool candidate pinned by address, or — only when
         * a cached/pinned gateway failed before any scan ran — the
         * one scan in the user's chosen mode that builds the pool.
         * Null when the pool is exhausted or the cap is hit.
         */
        fun nextBestPlan(ready: OfficialAetherCore.Ready): OuterAttemptPlan? {
            // Distinct-first: an untried pool member always goes
            // before any previously rejected gateway. Rejected
            // pool members stay queued as deferred rechecks.
            val distinct = if (attemptsUsed < maxAttempts) {
                pool.firstOrNull {
                    it.gateway != null && it.gateway !in triedGateways
                }
            } else {
                null
            }
            if (distinct != null) {
                pool.remove(distinct)
                val candidate = distinct
                AppLogRepository.info(
                    LogSource.POW,
                    "Gateway speed gate: next candidate ${candidate.gateway} " +
                        "from the same scan pool (no new scan), " +
                        "attempt ${attemptsUsed + 1}/$maxAttempts",
                )
                if (!silent) {
                    PowStatusStore.note(
                        "Gateway from same scan pool ${candidate.gateway}; no new scan",
                    )
                }
                return gatewayPinPlan(candidate)
            }
            if (attemptsUsed < maxAttempts && (bestMode || balancedPool) && !poolBuilt && !scanAfterCacheUsed) {
                scanAfterCacheUsed = true
                AppLogRepository.info(
                    LogSource.POW,
                    "Gateway speed gate: cached/pinned gateway failed before " +
                        "any scan; running the one chosen-mode scan " +
                        "(scan=${currentSettings.scanMode} " +
                        "effective=${OfficialAetherCore.effectiveScanMode(currentSettings, balancedPool)}) " +
                        "to build the candidate pool",
                )
                if (!silent) {
                    PowStatusStore.note(
                        "Cached gateway failed; scanning once to build the candidate pool",
                    )
                }
                val scanPlan = gatewayRescanPlan(
                    ready,
                    budgetMs = 0L,
                    scanMode = currentSettings.scanMode,
                )
                return if (balancedPool) {
                    scanPlan.copy(
                        balancedPoolScan = true,
                        budgetMs = BALANCED_POOL_SCAN_BUDGET_MS,
                    )
                } else {
                    scanPlan.copy(
                        budgetMs = OfficialAetherCore.defaultAttemptTimeoutMs(
                            scanPlan.settings,
                        ),
                    )
                }
            }
            if (attemptsUsed < maxAttempts && turboScan && !balancedEscalationUsed &&
                (turboRescanNoFresh ||
                    turboRescanCycles >= MAX_TURBO_RESCAN_CYCLES)
            ) {
                // The turbo rescan returned only gateways already
                // rechecked in this try and failed again (or its
                // cycles are spent): repeating it would rediscover
                // the same addresses every ~20s. One bigger-pool
                // scan instead, then only that pool; previously
                // rejected gateways in it are rechecked like
                // everywhere else.
                balancedEscalationUsed = true
                AppLogRepository.info(
                    LogSource.POW,
                    "Gateway speed gate: turbo scan returned only " +
                        "rejected gateways; one bigger-pool scan " +
                        "(balanced pool, attempt ${attemptsUsed + 1}/$maxAttempts, " +
                        "rejected=${rejectedReasons.keys.joinToString(",")})",
                )
                if (!silent) {
                    PowStatusStore.note(
                        "Bigger-pool scan: fast scan returned only rejected gateways",
                    )
                }
                val turboPlan = gatewayRescanPlan(
                    ready,
                    budgetMs = 0L,
                    scanMode = PowCoreConfig.SCAN_TURBO,
                )
                return turboPlan.copy(
                    budgetMs = OfficialAetherCore.defaultAttemptTimeoutMs(
                        turboPlan.settings,
                    ),
                )
            }
            if (attemptsUsed < maxAttempts && turboScan && !balancedEscalationUsed &&
                turboRescanCycles < MAX_TURBO_RESCAN_CYCLES
            ) {
                // Turbo exception: small pool, so scan again.
                // Bounded cycles; previously rejected gateways
                // returned again are rechecked from scratch, and a
                // cycle returning only already-rechecked failures
                // escalates to the bigger pool above.
                turboRescanCycles++
                AppLogRepository.info(
                    LogSource.POW,
                    "Gateway speed gate: turbo scan again " +
                        "(cycle $turboRescanCycles/$MAX_TURBO_RESCAN_CYCLES, " +
                        "attempt ${attemptsUsed + 1}/$maxAttempts, " +
                        "rejected=${rejectedReasons.keys.joinToString(",")})",
                )
                if (!silent) {
                    PowStatusStore.note(
                        "Turbo scan again: previous gateway did not pass",
                    )
                }
                val scanPlan = gatewayRescanPlan(
                    ready,
                    budgetMs = 0L,
                    scanMode = PowCoreConfig.SCAN_TURBO,
                )
                return scanPlan.copy(
                    budgetMs = OfficialAetherCore.defaultAttemptTimeoutMs(
                        scanPlan.settings,
                    ),
                )
            }
            // No distinct candidate and no scan left: now a
            // previously rejected gateway may be rechecked (it
            // may answer now), bounded and never counted against
            // the distinct-attempt budget.
            if (rechecksUsed < MAX_GATEWAY_RECHECKS) {
                val deferred = deferredRechecks.removeFirstOrNull()
                    ?: pool.firstOrNull {
                        it.gateway != null &&
                            it.gateway in triedGateways &&
                            it.gateway !in recheckedGateways
                    }?.also { pool.remove(it) }
                if (deferred?.gateway != null) {
                    AppLogRepository.info(
                        LogSource.POW,
                        "Gateway gate: no distinct candidate left; " +
                            "rechecking previously rejected " +
                            "gateway=${deferred.gateway}",
                    )
                    return gatewayPinPlan(deferred)
                }
            }
            return null
        }

        while (true) {
            if (stopRequested.get()) return null
            // Network momentarily down: do not scan (every gateway
            // would "fail"), do not reject/evict anything. Back off
            // and retry the same candidates/cached gateway.
            if (PowTransientFailure.isNetworkDown(appContext) &&
                transientCycles < PowTransientFailure.MAX_TRANSIENT_CYCLES
            ) {
                val waitMs = PowTransientFailure.backoffMs(transientCycles)
                transientCycles++
                AppLogRepository.warning(
                    LogSource.POW,
                    "Transient failure: network down, no gateway rejected; " +
                        "backing off ${waitMs / 1000}s then retrying same " +
                        "candidates (cycle $transientCycles/" +
                        "${PowTransientFailure.MAX_TRANSIENT_CYCLES})",
                )
                if (!silent) {
                    PowStatusStore.note(
                        "Network down; waiting, gateways not rejected",
                        true,
                    )
                }
                var waited = 0L
                while (waited < waitMs && !stopRequested.get() &&
                    PowTransientFailure.isNetworkDown(appContext)
                ) {
                    delay(1_000L); waited += 1_000L
                }
                continue
            }
            val ready = startOuterOnce(attemptPlan, silent)
            if (ready == null) {
                if (PowTransientFailure.isNetworkDown(appContext) &&
                    transientCycles < PowTransientFailure.MAX_TRANSIENT_CYCLES
                ) {
                    // Failure during a network drop is not evidence
                    // against any gateway: clear this try's
                    // rejections, retain remembered-good/cached,
                    // back off and recheck the same candidates.
                    transientCycles++
                    val waitMs = PowTransientFailure.backoffMs(transientCycles - 1)
                    AppLogRepository.warning(
                        LogSource.POW,
                        "Transient failure: scan failed while network down; " +
                            "rejections cleared, candidates re-eligible, " +
                            "backing off ${waitMs / 1000}s (cycle " +
                            "$transientCycles/${PowTransientFailure.MAX_TRANSIENT_CYCLES})",
                    )
                    rejectedReasons.clear(); recheckedGateways.clear()
                    triedGateways.clear(); deferredRechecks.clear()
                    rechecksUsed = 0; attemptsUsed = 0; poolBuilt = false
                    scanAfterCacheUsed = false; turboRescanCycles = 0
                    attemptPlan = originalPlan
                    delay(waitMs)
                    continue
                }
                // Core never came up on this attempt (scan/handshake
                // inside the core failed): no TLS verify, no speed
                // check, no Psiphon on this gateway.
                if (poolBuilt) {
                    // A pinned pool candidate did not come up: it
                    // counts as an attempt; try the next pool member
                    // within the cap, still without rescanning.
                    attemptsUsed++
                    val pinnedGateway = attemptPlan.peerGateway
                    if (pinnedGateway != null) {
                        triedGateways += pinnedGateway
                        rejectedReasons[pinnedGateway] = "dead"
                    }
                    AppLogRepository.warning(
                        LogSource.POW,
                        "Gateway pool candidate $pinnedGateway did not come up " +
                            "(attempt $attemptsUsed/$maxAttempts); " +
                            "next from the same scan pool, no new scan",
                    )
                    if (!silent && pinnedGateway != null) {
                        PowStatusStore.scan("Scan $pinnedGateway rejected", "rejected")
                    }
                    val next = nextBestPlan(
                        OfficialAetherCore.Ready(
                            label = "MASQUE",
                            carrier = aetherCore.activeCarrier,
                            gateway = pinnedGateway,
                            exitLocation = null,
                            elapsedMs = 0L,
                        ),
                    )
                    if (next == null || stopRequested.get()) {
                        outerGateFailed = true
                        if (!silent) {
                            PowStatusStore.note(
                                gateFailNote,
                                true,
                            )
                        }
                        return null
                    }
                    attemptPlan = next
                    continue
                }
                if (balancedPool && !poolBuilt && !scanAfterCacheUsed &&
                    attemptPlan.peerGateway == null &&
                    !attemptPlan.balancedPoolScan
                ) {
                    // A cached gateway never came up before any scan
                    // ran: the one balanced pool scan builds the pool.
                    scanAfterCacheUsed = true
                    AppLogRepository.warning(
                        LogSource.POW,
                        "Cached gateway did not come up; running the one " +
                            "balanced pool scan to build the candidate pool",
                    )
                    attemptPlan = gatewayRescanPlan(
                        OfficialAetherCore.Ready(
                            label = "MASQUE",
                            carrier = aetherCore.activeCarrier,
                            gateway = aetherCore.selectedGateway,
                            exitLocation = null,
                            elapsedMs = 0L,
                        ),
                        budgetMs = 0L,
                        scanMode = PowCoreConfig.SCAN_BALANCED,
                    ).copy(
                        balancedPoolScan = true,
                        budgetMs = BALANCED_POOL_SCAN_BUDGET_MS,
                    )
                    continue
                }
                if (attemptsUsed == 0 || attemptsUsed >= maxAttempts ||
                    bestMode || balancedPool
                ) {
                    // The scan itself (or the cached gateway) never
                    // came up; there is no pool and no second scan
                    // for a replacement.
                    outerGateFailed = ranking
                    return null
                }
                attemptsUsed++
                AppLogRepository.warning(
                    LogSource.POW,
                    "Gateway attempt $attemptsUsed of $maxAttempts did not come up; rescanning",
                )
                attemptPlan = gatewayRescanPlan(
                    OfficialAetherCore.Ready(
                        label = "MASQUE",
                        carrier = aetherCore.activeCarrier,
                        gateway = aetherCore.selectedGateway,
                        exitLocation = null,
                        elapsedMs = 0L,
                    ),
                    FAST_RANK_SCAN_BUDGET_MS,
                )
                continue
            }
            // Dead cached gateways from this attempt are recorded
            // with their reason; a later scan returning one again
            // rechecks it from scratch like any other rejection.
            ready.rejectedGateways.forEach { gateway ->
                rejectedReasons[gateway] = "dead"
            }
            if (ready.poolOnly) {
                // Balanced pool scan stopped early: no tunnel yet.
                // The pool is every accepted gateway, best RTT
                // first; pin them one by one (at most maxAttempts
                // tried/measured), never rescan for a replacement.
                // Every ranking mode consumes the pool this way.
                poolBuilt = true
                val ordered = ready.scanCandidates.sortedWith(
                    compareBy { it.rttMs ?: Long.MAX_VALUE },
                )
                ordered.forEach { candidate ->
                    // Distinct-first: a previously rejected pool
                    // member keeps its tried mark and is deferred
                    // behind untried candidates.
                    if (pool.none { it.gateway == candidate.gateway }) {
                        pool.addLast(BestGateway(candidate.gateway, ready.carrier, 0))
                    }
                }
                AppLogRepository.info(
                    LogSource.POW,
                    "Gateway speed gate: balanced pool scan stopped " +
                        "(${ready.poolStopReason}); candidate pool " +
                        "size=${ordered.size} " +
                        "pool=${ordered.joinToString(",") { it.gateway }} " +
                        "selectedMode=balanced effective=thorough-stopped-early " +
                        "ranking=$rankingMode; pool members only, no rescan",
                )
                if (!silent) {
                    PowStatusStore.note(
                        "Balanced pool scan stopped: ${ready.poolStopReason}",
                    )
                    PowStatusStore.note(
                        "Gateway pool ready: ${ordered.size} candidates from this scan",
                    )
                }
                attemptPlan = nextBestPlan(ready) ?: run {
                    outerGateFailed = true
                    if (!silent) {
                        PowStatusStore.note(
                            gateFailNote,
                            true,
                        )
                    }
                    return null
                }
                continue
            }
            // Gool must exit abroad: no NAT64 answered -> core dials
            // WireGuard directly and exits IR (30 Dec log). That is
            // not a foreign exit; reject and try the next gateway.
            val goolExit = ready.exitLocation?.uppercase()
            val goolWanted = currentSettings.goolCountryCode
            if (currentSettings.goolActive && goolExit != null &&
                (goolExit == "IR" || (goolWanted != null && goolExit != goolWanted))
            ) {
                attemptsUsed++
                if (ready.gateway != null) {
                    rejectedReasons[ready.gateway] = "gool-exit-$goolExit"
                    triedGateways += ready.gateway
                    PowStatusStore.scan("Scan ${ready.gateway} rejected", "rejected")
                }
                AppLogRepository.warning(
                    LogSource.POW,
                    "Gool exit mismatch gateway=${ready.gateway} exit=$goolExit " +
                        "wanted=${goolWanted ?: "foreign"} attempt=$attemptsUsed/$maxAttempts; " +
                        "gateway rejected, trying next",
                )
                if (!silent) {
                    PowStatusStore.note(
                        "Gool exit was $goolExit, not foreign; trying another gateway",
                        true,
                    )
                }
                if (!stopOuterLeg() || stopRequested.get()) return null
                if (attemptsUsed >= maxAttempts && !poolHasNext()) {
                    outerGateFailed = true
                    if (!silent) PowStatusStore.note(gateFailNote, true)
                    return null
                }
                attemptPlan = nextBestPlan(ready) ?: gatewayRescanPlan(
                    ready,
                    OfficialAetherCore.defaultAttemptTimeoutMs(currentSettings),
                )
                continue
            }
            if ((bestMode || balancedPool) && ready.scanned &&
                (!poolBuilt || turboScan)
            ) {
                // Build the pool from this scan: selected first,
                // then the other accepted gateways by best RTT.
                // Turbo rescans add their accepted gateways too;
                // balanced/thorough build the pool exactly once.
                poolBuilt = true
                val ordered = ready.scanCandidates
                    .sortedWith(
                        compareBy(
                            { it.gateway != ready.gateway },
                            { it.rttMs ?: Long.MAX_VALUE },
                        ),
                    )
                ordered.forEach { candidate ->
                    if (candidate.gateway != ready.gateway) {
                        if (pool.none { it.gateway == candidate.gateway }) {
                            pool.addLast(
                                BestGateway(candidate.gateway, ready.carrier, 0),
                            )
                        }
                    }
                }
                AppLogRepository.info(
                    LogSource.POW,
                    "Gateway speed gate: candidate pool from this scan " +
                        "size=${ordered.size} selected=${ready.gateway} " +
                        "pool=${ordered.joinToString(",") { it.gateway }} " +
                        "scan=${OfficialAetherCore.effectiveScanMode(attemptPlan.settings, attemptPlan.balancedPoolScan)} " +
                        "selectedMode=${currentSettings.scanMode}; " +
                        "replacements come from this pool only, no rescan",
                )
                if (!silent) {
                    PowStatusStore.note(
                        "Gateway pool ready: ${ordered.size} candidates from this scan",
                    )
                }
            }
            if (ready.gateway != null &&
                ready.gateway in rejectedReasons &&
                ready.gateway in recheckedGateways &&
                !balancedEscalationUsed &&
                attemptsUsed < maxAttempts &&
                pool.none { it.gateway !in recheckedGateways } &&
                ready.scanCandidates.none {
                    it.gateway !in recheckedGateways
                }
            ) {
                // This cycle returned only gateways already
                // rechecked in this try and failed again: do not
                // cycle on them forever. One bigger-pool scan for
                // other candidates; previously rejected gateways
                // in that pool are still rechecked, not skipped.
                // A FIRST return of a rejected gateway never lands
                // here — it is rechecked below.
                turboRescanNoFresh = true
                AppLogRepository.info(
                    LogSource.POW,
                    "Gateway gate: scan returned only already-rechecked " +
                        "gateways; one bigger-pool scan " +
                        "(rejected=${rejectedReasons.keys.joinToString(",")})",
                )
                if (!silent) {
                    PowStatusStore.note(
                        "Bigger-pool scan: fast scan returned only rejected gateways",
                    )
                }
                if (!stopOuterLeg() || stopRequested.get()) return null
                attemptPlan = (if (bestMode || balancedPool) {
                    nextBestPlan(ready)
                } else {
                    balancedEscalationUsed = true
                    val turboPlan = gatewayRescanPlan(
                        ready,
                        budgetMs = 0L,
                        scanMode = currentSettings.scanMode,
                    )
                    turboPlan.copy(
                        budgetMs = OfficialAetherCore.defaultAttemptTimeoutMs(
                            turboPlan.settings,
                        ),
                    )
                }) ?: run {
                    outerGateFailed = true
                    if (!silent) {
                        PowStatusStore.note(gateFailNote, true)
                    }
                    return null
                }
                continue
            }
            // Already rechecked once and rejected again: never
            // measure it a third time in this try. Distinct pool
            // members still go first; otherwise fail clearly.
            if (bestMode && ready.gateway != null &&
                ready.gateway in rejectedReasons &&
                ready.gateway in recheckedGateways
            ) {
                if (!stopOuterLeg() || stopRequested.get()) return null
                val distinctPlan = if (
                    pool.any { it.gateway !in triedGateways }
                ) {
                    nextBestPlan(ready)
                } else {
                    null
                }
                if (distinctPlan != null) {
                    attemptPlan = distinctPlan
                    continue
                }
                outerGateFailed = true
                if (!silent) PowStatusStore.note(gateFailNote, true)
                return null
            }
            // Distinct-first deferral: a scan returned a gateway
            // already rejected in this try while distinct
            // candidates or scans remain. Do not burn an attempt
            // re-measuring it now (24 Dec log: same gateway was
            // attempt 1 and attempt 3, then disconnect); queue it
            // as a deferred recheck and find a distinct gateway.
            if (bestMode && ready.gateway != null &&
                ready.gateway in rejectedReasons &&
                ready.gateway !in recheckedGateways &&
                attemptsUsed < maxAttempts &&
                (pool.any { it.gateway !in triedGateways } ||
                    (turboScan && !balancedEscalationUsed))
            ) {
                if (deferredRechecks.none { it.gateway == ready.gateway }) {
                    deferredRechecks.addLast(
                        BestGateway(ready.gateway, ready.carrier, 0),
                    )
                }
                AppLogRepository.info(
                    LogSource.POW,
                    "Gateway gate: previously rejected " +
                        "gateway=${ready.gateway} returned again; " +
                        "deferred behind distinct candidates",
                )
                if (!stopOuterLeg() || stopRequested.get()) return null
                val distinctPlan = nextBestPlan(ready)
                if (distinctPlan != null) {
                    attemptPlan = distinctPlan
                    continue
                }
                // Nothing distinct after all: fall through and
                // recheck it now.
                deferredRechecks.removeAll { it.gateway == ready.gateway }
            }
            val isRecheck = ready.gateway != null &&
                ready.gateway in rejectedReasons
            if (isRecheck) {
                rechecksUsed++
            } else {
                attemptsUsed++
            }
            ready.gateway?.let { triedGateways += it }
            if (ready.gateway != null &&
                ready.gateway in rejectedReasons
            ) {
                // Returned by a later scan after an earlier
                // rejection (any reason): verify again from
                // scratch; it may answer now. Counts as this
                // attempt, so rechecks stay bounded by the caps.
                val reason = rejectedReasons.remove(ready.gateway)
                recheckedGateways += ready.gateway
                AppLogRepository.info(
                    LogSource.POW,
                    "Gateway gate: previously rejected " +
                        "gateway=${ready.gateway} (reason=$reason) " +
                        "returned by a later scan; verifying again " +
                        "(recheck $rechecksUsed/$MAX_GATEWAY_RECHECKS, " +
                            "distinct attempts $attemptsUsed/$maxAttempts)",
                    )
                if (!silent) {
                    PowStatusStore.note(
                        "Previously rejected gateway rechecked " +
                            "${ready.gateway} ($reason)",
                    )
                }
            }
            // Step 1: TLS handshake + real data, before speed/Psiphon.
            val tlsFailure = verifyTlsWithRetry(CHAIN_SOCKS_PORT, ready.gateway)
            if (stopRequested.get()) {
                stopOuterLeg()
                return null
            }
            if (tlsFailure.isNotEmpty()) {
                AppLogRepository.warning(
                    LogSource.POW,
                    "Carrier TLS verification failed gateway=${ready.gateway} " +
                        "carrier=${ready.carrier} attempt=$attemptsUsed/$maxAttempts " +
                        "reason=$tlsFailure; gateway rejected, no speed check",
                )
                if (ready.gateway != null) {
                    rejectedReasons[ready.gateway] = "tls"
                    PowStatusStore.scan("Scan ${ready.gateway} rejected", "rejected")
                }
                if (!silent) {
                    PowStatusStore.note(
                        "Gateway rejected (TLS/zero data) ${ready.gateway.orEmpty()}; " +
                            if (bestMode && turboScan) {
                                "scanning again (turbo)"
                            } else if (bestMode || balancedPool) {
                                "trying the next gateway from the same scan pool"
                            } else {
                                "searching for another gateway"
                            },
                        true,
                    )
                }
                if (!stopOuterLeg() || stopRequested.get()) return null
                if (!ranking || (attemptsUsed >= maxAttempts && !poolHasNext())) {
                    outerGateFailed = ranking
                    if (!silent) {
                        PowStatusStore.note(
                            "Carrier TLS handshake not verified; connection not started",
                            true,
                        )
                    }
                    return null
                }
                attemptPlan = if (bestMode || balancedPool) {
                    nextBestPlan(ready) ?: run {
                        outerGateFailed = true
                        if (!silent) {
                            PowStatusStore.note(
                                gateFailNote,
                                true,
                            )
                        }
                        return null
                    }
                } else {
                    gatewayRescanPlan(
                        ready,
                        OfficialAetherCore.defaultAttemptTimeoutMs(currentSettings),
                    )
                }
                continue
            }
            AppLogRepository.success(
                LogSource.POW,
                "Carrier TLS handshake verified gateway=${ready.gateway} " +
                    "carrier=${ready.carrier}",
            )
            if (!silent) {
                PowStatusStore.note("Carrier TLS handshake verified ${ready.gateway.orEmpty()}")
            }
            if (!bestMode) {
                // Fast connects without a speed check (the search for
                // a faster carrier runs afterwards, in the
                // background); Off never measures. Either way the
                // TLS-verified leg is committed now.
                if (!silent && rankingMode == PowEngineSettings.GATEWAY_SPEED_FAST) {
                    PowStatusStore.note(
                        if (chainEntryMode || currentSettings.handshakeActive) {
                            "Fast ranking: connected without a speed check"
                        } else {
                            "Fast ranking: connected without a speed check; " +
                                "searching for a faster carrier in background"
                        },
                    )
                    AppLogRepository.info(
                        LogSource.POW,
                        "Fast ranking: gateway=${ready.gateway} carrier=${ready.carrier} " +
                            "committed after TLS verification, no pre-connect speed " +
                            "check; background faster-carrier search follows",
                    )
                }
                return commitOuterReady(ready, attemptPlan.settings)
            }
            // Best speed, step 2: single-endpoint speed gate before
            // Psiphon/exit, measured only on this scan's pool members.
            val result = measureGatewaySpeedGated(silent)
            if (stopRequested.get()) {
                stopOuterLeg()
                return null
            }
            val decision = PowGatewaySpeedProbe.decide(
                result = result,
                minKbps = effectiveMinKbps(),
                attemptsUsed = if (poolHasNext()) {
                    minOf(attemptsUsed, maxAttempts - 1)
                } else {
                    attemptsUsed
                },
                maxAttempts = maxAttempts,
                poolHasNext = poolHasNext(),
            )
            when (decision) {
                PowGatewaySpeedProbe.Decision.ACCEPT -> {
                    if (ready.gateway != null) {
                        PowStatusStore.scan(
                            "Scan ${ready.gateway} accepted ${formatMbps(result.kbps)} MB/s",
                            "accepted",
                        )
                    }
                    if (!silent) {
                        PowStatusStore.note(
                            if (result.speedUnknown) {
                                "Gateway speed unknown (endpoint blocked); " +
                                    "data verified, accepted " + ready.gateway.orEmpty()
                            } else {
                                "Gateway speed accepted (${formatMbps(result.kbps)} MB/s) " +
                                    ready.gateway.orEmpty()
                            },
                        )
                    }
                    return commitOuterReady(ready, attemptPlan.settings)
                }
                PowGatewaySpeedProbe.Decision.NEXT_FROM_POOL -> {
                    if (ready.gateway != null) {
                        rejectedReasons[ready.gateway] =
                            if (result.valid && !result.stalled) {
                                "speed"
                            } else {
                                "invalid"
                            }
                        PowStatusStore.scan(
                            if (result.valid) {
                                "Scan ${ready.gateway} rejected ${formatMbps(result.kbps)} MB/s"
                            } else {
                                "Scan ${ready.gateway} rejected"
                            },
                            "rejected",
                        )
                    }
                    if (!silent) {
                        PowStatusStore.note(
                            if (result.valid) {
                                "Gateway slow (${formatMbps(result.kbps)} MB/s) " +
                                    "${ready.gateway.orEmpty()}; " +
                                    if (turboScan) {
                                        "scanning again (turbo)"
                                    } else {
                                        "trying the next gateway from the same scan pool"
                                    }
                            } else {
                                "Gateway speed check failed; " +
                                    if (turboScan) {
                                        "scanning again (turbo)"
                                    } else {
                                        "trying the next gateway from the same scan pool"
                                    }
                            },
                            !result.valid,
                        )
                    }
                    if (!stopOuterLeg() || stopRequested.get()) return null
                    attemptPlan = nextBestPlan(ready) ?: run {
                        outerGateFailed = true
                        if (!silent) {
                            PowStatusStore.note(
                                "No gateway passed the speed check; connection not started",
                                true,
                            )
                        }
                        return null
                    }
                }
                PowGatewaySpeedProbe.Decision.REJECT -> {
                    if (ready.gateway != null) {
                        rejectedReasons[ready.gateway] =
                            if (result.valid && !result.stalled) {
                                "speed"
                            } else {
                                "invalid"
                            }
                        PowStatusStore.scan(
                            if (result.valid) {
                                "Scan ${ready.gateway} rejected ${formatMbps(result.kbps)} MB/s"
                            } else {
                                "Scan ${ready.gateway} rejected"
                            },
                            "rejected",
                        )
                    }
                    outerGateFailed = true
                    AppLogRepository.warning(
                        LogSource.POW,
                        "Gateway speed gate exhausted attempts=$attemptsUsed/$maxAttempts " +
                            "poolBuilt=$poolBuilt poolLeft=${pool.size} " +
                            "lastKbps=${result.kbps} valid=${result.valid} " +
                            "stalled=${result.stalled} " +
                            "minKbps=${effectiveMinKbps()}; " +
                            "no rescan, Psiphon/final exit not started",
                    )
                    stopOuterLeg()
                    if (!silent) {
                        PowStatusStore.note(
                            "No gateway passed the speed check; connection not started",
                            true,
                        )
                    }
                    return null
                }
            }
        }
    }

    /** Single core start; null on failure (logged/noted as before). */
    private suspend fun startOuterOnce(
        plan: OuterAttemptPlan,
        silent: Boolean,
    ): OfficialAetherCore.Ready? {
        if (stopRequested.get()) return null
        if (aetherCore.isRunning() && !stopOuterLeg()) return null
        if (!silent) {
            PowStatusStore.update(PowPhase.OUTER, 20, "Connecting MASQUE", outerLabel = "MASQUE")
            AppLogRepository.info(
                LogSource.POW,
                "Outer attempt: MASQUE official core (${plan.budgetMs / 1000}s per carrier, " +
                    "scan=${OfficialAetherCore.effectiveScanMode(plan.settings, plan.balancedPoolScan)}" +
                    (if (plan.balancedPoolScan) " balancedPoolScan=true" else "") +
                    " selected=${plan.settings.scanMode}" +
                    " ipRequested=${OfficialAetherCore.ipFlag(plan.settings, OfficialAetherCore.Protocol.MASQUE)}" +
                    (plan.peerGateway?.let { ", peer=$it" } ?: "") +
                    (if (!plan.quickReconnect && plan.peerGateway == null) {
                        ", no-quick-reconnect"
                    } else {
                        ""
                    }) + ")",
            )
        }
        masquePath.reportUnavailable()
        val previousStep = aetherCore.onStep
        if (silent) aetherCore.onStep = { _, _ -> }
        if (!silent && plan.balancedPoolScan) {
            PowStatusStore.note(
                "Balanced pool scan: stopping after " +
                    "${OfficialAetherCore.BALANCED_POOL_TARGET} accepted or " +
                    "${OfficialAetherCore.BALANCED_POOL_SCAN_MS / 1000}s",
            )
        }
        val startCore: suspend (String?) -> OfficialAetherCore.Ready = { handshakeViaUrl ->
            aetherCore.start(
                plan.settings,
                plan.budgetMs,
                quickReconnect = plan.quickReconnect,
                peerGateway = plan.peerGateway,
                handshakeViaUrl = handshakeViaUrl,
                balancedPoolScan = plan.balancedPoolScan,
            )
        }
        val ready = try {
            if (plan.settings.handshakeActive) {
                // HTTP/3 only: a manual HTTP/2 pin conflicts with the
                // handshake move, so fail clearly instead of flipping
                // either setting silently.
                if (plan.settings.carrierChoice == PowCoreConfig.CHOICE_MASQUE_H2) {
                    val message = "Foreign exit via handshake needs HTTP/3; " +
                        "HTTP/2 is pinned, so it was not started"
                    AppLogRepository.warning(LogSource.POW, message)
                    if (!silent) PowStatusStore.note(message, true)
                    return null
                }
                val country = plan.settings.handshakeCountryCode.orEmpty()
                // Fresh helper for every core start (first connect,
                // ranking rescan and peer pin alike); withHelper always
                // stops it afterwards, success or failure. Helper time
                // is outside the core budget, and the step says what
                // we are waiting for.
                handshakeHelper.withHelper(
                    country = country,
                    onWaiting = {
                        if (!silent) {
                            PowStatusStore.note("Waiting for handshake helper $country")
                        }
                    },
                ) { socksUrl -> startCore(socksUrl) }
            } else {
                startCore(null)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: PowHandshakeHelper.Failure) {
            val failureMessage = failure.message ?: "Handshake helper failed"
            AppLogRepository.warning(LogSource.POW, failureMessage)
            if (!silent) PowStatusStore.note(failureMessage, true)
            return null
        } catch (failure: OfficialAetherCore.Failure) {
            val failureMessage = failure.message ?: "Official Aether core failed"
            AppLogRepository.warning(LogSource.POW, failureMessage)
            if (!silent) PowStatusStore.note(failureMessage, true)
            return null
        } finally {
            if (silent) aetherCore.onStep = previousStep
        }
        if (stopRequested.get()) {
            stopOuterLeg()
            return null
        }
        return ready
    }

    private fun commitOuterReady(
        ready: OfficialAetherCore.Ready,
        settingsUsed: PowEngineSettings,
    ): String {
        store.saveOuterProtocol("masque")
        lastOuterProtocol = "masque"
        wonTransport = ready.carrier
        wonIp = ready.ipFamily.ifBlank {
            OfficialAetherCore.ipFlag(
                settingsUsed,
                OfficialAetherCore.Protocol.MASQUE,
            )
        }
        outerCommitted = true
        outerGeneration.incrementAndGet()
        masquePath.reportReady()
        AppLogRepository.success(LogSource.POW, "${ready.label} is carrying the outer leg")
        return ready.label
    }

    /**
     * IP family for an internal rescan/pin plan: the same family the
     * first attempt used. Pinning the carrier internally must not
     * silently change it (run-102 log: first attempt dual-stack,
     * replacement IPv4-only, because the internal H3 pin implied
     * v4). An explicit user choice always stays exactly as chosen.
     */
    private fun preservedIpVersion(): String =
        if (currentSettings.masqueIpVersion == PowEngineSettings.MASQUE_IP_AUTO) {
            OfficialAetherCore.ipFlag(
                currentSettings,
                OfficialAetherCore.Protocol.MASQUE,
            )
        } else {
            currentSettings.masqueIpVersion
        }

    /**
     * Fresh-scan plan for this attempt only (never saved), no cached
     * gateway, budget capped by the caller. The user's selected scan
     * mode governs every attempt, retry and fallback: turbo stays
     * turbo, never a silent thorough scan (Heydar 25 Dec). The carrier is pinned to the
     * one that just worked so an Auto session does not waste the
     * scan re-trying the other carrier; a manual user pin is kept
     * exactly and never flipped.
     */
    private fun gatewayRescanPlan(
        ready: OfficialAetherCore.Ready,
        budgetMs: Long,
        scanMode: String = currentSettings.scanMode,
    ): OuterAttemptPlan {
        val pinnedChoice = when (currentSettings.carrierChoice) {
            // Manual pins and the gool carrier stay exactly as chosen;
            // only Auto is narrowed to the carrier that just worked.
            PowCoreConfig.CHOICE_MASQUE_H2, PowCoreConfig.CHOICE_MASQUE_H3,
            PowCoreConfig.CHOICE_GOOL -> currentSettings.carrierChoice
            else -> when (ready.carrier) {
                "h2" -> PowCoreConfig.CHOICE_MASQUE_H2
                "h3" -> PowCoreConfig.CHOICE_MASQUE_H3
                else -> currentSettings.carrierChoice
            }
        }
        return OuterAttemptPlan(
            settings = currentSettings.copy(
                scanMode = scanMode,
                carrierChoice = pinnedChoice,
                masqueIpVersion = preservedIpVersion(),
            ).validated(),
            budgetMs = budgetMs,
            quickReconnect = false,
        )
    }

    /** Pin one known gateway (pool candidate / Fast switch): no scan. */
    private fun gatewayPinPlan(best: BestGateway): OuterAttemptPlan {
        val pinnedChoice = when (currentSettings.carrierChoice) {
            PowCoreConfig.CHOICE_MASQUE_H2, PowCoreConfig.CHOICE_MASQUE_H3,
            PowCoreConfig.CHOICE_GOOL -> currentSettings.carrierChoice
            else -> when (best.carrier) {
                "h2" -> PowCoreConfig.CHOICE_MASQUE_H2
                "h3" -> PowCoreConfig.CHOICE_MASQUE_H3
                else -> currentSettings.carrierChoice
            }
        }
        return OuterAttemptPlan(
            settings = currentSettings.copy(
                carrierChoice = pinnedChoice,
                masqueIpVersion = preservedIpVersion(),
            ).validated(),
            budgetMs = GATEWAY_SPEED_PIN_BUDGET_MS,
            quickReconnect = true,
            peerGateway = best.gateway,
        )
    }

    private fun formatMbps(kbps: Int): String =
        String.format(java.util.Locale.US, "%.1f", kbps / 1000.0)

    /**
     * TLS verification with ONE bounded retry: a gateway the core
     * already validated with real HTTP must not be discarded for a
     * single transient timeout (run-102 log: core-verified
     * gateway, exit IR, then one 6s SocketTimeout rejected it
     * unmeasured). Two attempts total, each reason logged; the
     * TLS -> speed -> Psiphon order is unchanged.
     */
    private suspend fun verifyTlsWithRetry(port: Int, gateway: String?): String {
        // Live step + start log: this stage used to be silent
        // until it failed, which read as a hang after WARP exit.
        PowStatusStore.note(
            "Verifying carrier TLS handshake ${gateway.orEmpty()}".trim(),
        )
        AppLogRepository.info(
            LogSource.POW,
            "Carrier TLS verification started gateway=$gateway port=$port",
        )
        // One call tries Cloudflare then Hetzner fallback (6s each);
        // the old 2x retry wasted ~37s on good gool gateways.
        val result = PowGatewaySpeedProbe.verifyTls(port, weakProfile().weak)
        if (result.isNotEmpty() && !stopRequested.get()) {
            AppLogRepository.warning(
                LogSource.POW,
                "Carrier TLS verification failed gateway=$gateway " +
                    "reason=$result; gateway rejected",
            )
        }
        return result
    }

    /**
     * Single-endpoint measurement, retried on the SAME gateway up to
     * [GATEWAY_SPEED_MEASURE_TRIES] times while the result is invalid
     * (each failure reason logged). A valid slow or stalled result
     * is evidence and is not retried here; the caller decides.
     * [port] is the main leg for Best/current-gateway measurement
     * and the candidate core's port for Fast background candidates.
     */
    private suspend fun measureGatewaySpeedGated(
        silent: Boolean,
        port: Int = CHAIN_SOCKS_PORT,
        gatewayLabel: String? = null,
        carrierLabel: String? = null,
    ): PowGatewaySpeedProbe.Result {
        if (!silent) {
            PowStatusStore.note("Checking gateway speed before connecting")
        }
        AppLogRepository.info(
            LogSource.POW,
            "Gateway speed measurement started " +
                "gateway=${gatewayLabel ?: aetherCore.selectedGateway} port=$port",
        )
        var result = PowGatewaySpeedProbe.measure(port, weakProfile().weak)
        var tries = 1
        while (true) {
            AppLogRepository.info(
                LogSource.POW,
                "Gateway speed probe: kbps=${result.kbps} bytes=${result.bytes} elapsedMs=${result.elapsedMs} cap=4s/2MB " +
                    "stalled=${result.stalled} valid=${result.valid} " +
                    "gateway=${gatewayLabel ?: aetherCore.selectedGateway} " +
                    "carrier=${carrierLabel ?: aetherCore.activeCarrier} port=$port " +
                    "minKbps=${effectiveMinKbps()} " +
                    "mode=${currentSettings.gatewaySpeedRankingMode} " +
                    "try=$tries/$GATEWAY_SPEED_MEASURE_TRIES speedUnknown=${result.speedUnknown} reason=${result.reason}",
            )
            if (result.valid || result.speedUnknown || tries >= GATEWAY_SPEED_MEASURE_TRIES ||
                stopRequested.get()
            ) {
                return result
            }
            tries++
            if (!silent) {
                PowStatusStore.note("Gateway speed check failed; retrying", true)
            }
            result = PowGatewaySpeedProbe.measure(port, weakProfile().weak)
        }
    }

    /**
     * Fast ranking, second half: the connection is already delivered
     * (no pre-connect speed check); now measure the current gateway
     * and search for a clearly faster carrier in the background.
     * Candidates come from a balanced-style pool scan (stopped at
     * 10 accepted or ~45s) and are pinned/measured one by one on a
     * second core instance with its own identity, so the
     * live connection keeps running untouched during the search.
     * At most [FAST_RANK_MAX_CANDIDATES] candidates are measured and
     * at most [FAST_RANK_MAX_SWITCHES] switch happens per session;
     * the switch itself is one controlled retune pinned to the
     * measured candidate gateway (brief reconnect), with a normal
     * Fast rebuild as fallback if the pin fails. No candidate
     * clearly faster ([PowGatewaySpeedProbe.shouldSwitchFast]) means
     * staying on the current connection, undisturbed.
     *
     * Skipped for the Xray chain entry (switching would break the
     * Xray exit behind WARP), Psiphon-only/direct sessions (no WARP
     * leg) and handshake-via (the helper must never be mixed into a
     * second search); each skip is logged with its reason.
     */
    private fun maybeStartFastBackgroundRanking() {
        if (currentSettings.gatewaySpeedRankingMode !=
            PowEngineSettings.GATEWAY_SPEED_FAST
        ) {
            return
        }
        val skipReason = when {
            chainEntryMode -> "Xray chain entry"
            psiphonOnly || directPsiphon -> "no WARP leg"
            currentSettings.handshakeActive -> "handshake helper active"
            xrayExitActive -> "Xray exit active"
            !outerCommitted || !aetherCore.isReady() -> "outer leg not ready"
            weakProfile().weak -> "weak link (background scan would saturate mobile data)"
            else -> null
        }
        if (skipReason != null) {
            AppLogRepository.info(
                LogSource.POW,
                "Fast ranking background search skipped: $skipReason",
            )
            return
        }
        if (!fastRankRoundStarted.compareAndSet(false, true)) return
        val session = sessionGeneration.get()
        fastRankJob = sessionScope.launch {
            try {
                runFastBackgroundRanking(session)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                AppLogRepository.warning(
                    LogSource.POW,
                    "Fast ranking background search ended: ${error.message}",
                )
            } finally {
                withContext(NonCancellable) {
                    runCatching { candidateCore?.stop() }
                }
            }
        }
    }

    private fun fastRankSessionLive(session: Int): Boolean =
        !stopRequested.get() &&
            session == sessionGeneration.get() &&
            innerReady &&
            !restoreWaiting.get() &&
            !VpnPauseStore.isPaused()

    private suspend fun runFastBackgroundRanking(session: Int) {
        delay(FAST_RANK_START_DELAY_MS)
        if (!fastRankSessionLive(session) || retuning.get()) return
        val minKbps = effectiveMinKbps()
        val currentGateway = aetherCore.selectedGateway
        val currentCarrier = aetherCore.activeCarrier
        val current = measureGatewaySpeedGated(
            silent = true,
            gatewayLabel = currentGateway,
            carrierLabel = currentCarrier,
        )
        if (!fastRankSessionLive(session)) return
        if (current.speedUnknown) {
            AppLogRepository.info(
                LogSource.POW,
                "Fast ranking: speed endpoint blocked on this exit " +
                    "(speedUnknown=true); background search skipped, " +
                    "staying on data-verified gateway=$currentGateway",
            )
            PowStatusStore.note(
                "Fast ranking: speed unknown; staying on current connection",
            )
            return
        }
        // Live-path trouble baseline: failures from here on count
        // against the background search, which abandons itself
        // rather than compete with a struggling live tunnel.
        val troubleBaseline = psiphonTroubleEvents.get()
        fun liveTrouble(): Boolean =
            psiphonTroubleEvents.get() - troubleBaseline >=
                FAST_RANK_TROUBLE_LIMIT
        // Watchdog: if the live Psiphon tunnel shows port-forward
        // failures / keepalive trouble mid-scan, stop the candidate
        // core at once instead of letting its scan storm share the
        // carrier with the live path (run-111 log).
        val troubleWatchdog = sessionScope.launch {
            while (true) {
                delay(2_000L)
                if (!fastRankSessionLive(session)) return@launch
                if (liveTrouble()) {
                    AppLogRepository.warning(
                        LogSource.POW,
                        "Fast ranking background search abandoned: live " +
                            "Psiphon tunnel shows port-forward/keepalive " +
                            "trouble; candidate core stopped so it does " +
                            "not compete with the live connection",
                    )
                    PowStatusStore.note(
                        "Fast ranking: background search stopped; live connection is struggling",
                        true,
                    )
                    runCatching { candidateCore?.signalStop() }
                    return@launch
                }
            }
        }
        try {
            AppLogRepository.info(
                LogSource.POW,
                "Fast ranking: current gateway=$currentGateway carrier=$currentCarrier " +
                    "kbps=${current.kbps} valid=${current.valid} stalled=${current.stalled} " +
                    "minKbps=$minKbps; searching for a faster carrier in background " +
                    "(balanced pool scan stopping at " +
                    "${OfficialAetherCore.BALANCED_POOL_TARGET} accepted or " +
                    "${OfficialAetherCore.BALANCED_POOL_SCAN_MS / 1000}s, at most " +
                    "$FAST_RANK_MAX_CANDIDATES candidates measured, own candidate " +
                    "identity, second core on 127.0.0.1:$CANDIDATE_SOCKS_PORT, " +
                    "live connection untouched)",
            )
            PowStatusStore.note(
                if (current.valid) {
                    "Fast ranking: current gateway ${formatMbps(current.kbps)} MB/s; " +
                        "searching for a faster carrier in background"
                } else {
                    "Fast ranking: searching for a faster carrier in background"
                },
            )
            val triedGateways = mutableSetOf<String>()
            if (currentGateway != null) triedGateways += currentGateway
            // Candidates rejected only for a valid speed below the
            // minimum stay eligible: if a later background scan
            // returns one again, TLS and speed are measured from
            // scratch (the speed may have improved). The candidate
            // cap still bounds the search; TLS/invalid/stalled and
            // the live gateway stay excluded here.
            val rejectedCandidateReasons = mutableMapOf<String, String>()
            var candidatesMeasured = 0
            var poolScans = 0
            while (candidatesMeasured < FAST_RANK_MAX_CANDIDATES &&
                poolScans < FAST_RANK_MAX_CANDIDATES
            ) {
                if (!fastRankSessionLive(session) || retuning.get() ||
                    liveTrouble()
                ) {
                    return
                }
                poolScans++
                // Balanced-style pool scan on the candidate core:
                // thorough core scan stopped at 10 accepted or ~45s,
                // never the full ~50s thorough walk per candidate.
                // Carrier pinned to the one carrying the live leg
                // (manual pin/gool kept exactly by the plan).
                val backgroundPoolScan =
                    currentSettings.scanMode != PowCoreConfig.SCAN_TURBO
                val plan = gatewayRescanPlan(
                    OfficialAetherCore.Ready(
                        label = "MASQUE",
                        carrier = aetherCore.activeCarrier,
                        gateway = aetherCore.selectedGateway,
                        exitLocation = null,
                        elapsedMs = 0L,
                    ),
                    if (backgroundPoolScan) {
                        FAST_RANK_SCAN_BUDGET_MS
                    } else {
                        OfficialAetherCore.defaultAttemptTimeoutMs(currentSettings)
                    },
                )
                val poolReady = try {
                    // Own identity only: a seeded copy of the live
                    // leg's identity is removed so the candidate
                    // provisions its own; provisioning failure ends
                    // this search with a logged reason, never a
                    // shared identity.
                    candidateCore().discardSharedIdentityFrom(
                        OfficialAetherCore.WORK_DIR_NAME,
                    )
                    candidateCore().start(
                        plan.settings,
                        plan.budgetMs,
                        quickReconnect = false,
                        balancedPoolScan = backgroundPoolScan,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: OfficialAetherCore.Failure) {
                    if (liveTrouble()) return
                    AppLogRepository.warning(
                        LogSource.POW,
                        "Fast ranking candidate pool scan failed: ${failure.message}",
                    )
                    candidatesMeasured++
                    continue
                } finally {
                    withContext(NonCancellable) {
                        runCatching { candidateCore?.stop() }
                    }
                }
                // Distinct IP first: same IP on another port is
                // the same path (log: .2:4443/:8095/:443 measured
                // three times). Rejected candidates are not
                // re-verified inside this same background search.
                fun gatewayIp(g: String) = g.substringBeforeLast(':')
                    .removeSurrounding("[", "]")
                val triedIps = triedGateways.map { gatewayIp(it) }.toSet()
                val pool = poolReady.scanCandidates
                    .map { it.gateway }
                    .filter { gateway ->
                        gateway != currentGateway &&
                            gateway !in triedGateways &&
                            gatewayIp(gateway) !in triedIps
                    }
                    .distinctBy { gatewayIp(it) }
                AppLogRepository.info(
                    LogSource.POW,
                    "Fast ranking candidate pool scan $poolScans: " +
                        "${poolReady.scanCandidates.size} accepted, " +
                        "${pool.size} eligible (live gateway excluded), " +
                        "pool=${pool.joinToString(",")}",
                )
                if (pool.isEmpty()) {
                    candidatesMeasured++
                    continue
                }
                for (gateway in pool) {
                    if (candidatesMeasured >= FAST_RANK_MAX_CANDIDATES) break
                    if (!fastRankSessionLive(session) || retuning.get() ||
                        liveTrouble()
                    ) {
                        return
                    }
                    if (gateway in rejectedCandidateReasons) {
                        val reason = rejectedCandidateReasons.remove(gateway)
                        AppLogRepository.info(
                            LogSource.POW,
                            "Fast ranking candidate gateway=$gateway was " +
                                "previously rejected (reason=$reason) and " +
                                "returned by a later scan; verifying again",
                        )
                        PowStatusStore.note(
                            "Previously rejected gateway rechecked $gateway ($reason)",
                        )
                    }
                    triedGateways += gateway
                    candidatesMeasured++
                    val ready = try {
                        candidateCore().start(
                            plan.settings,
                            GATEWAY_SPEED_PIN_BUDGET_MS,
                            quickReconnect = true,
                            peerGateway = gateway,
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: OfficialAetherCore.Failure) {
                        if (liveTrouble()) return
                        AppLogRepository.warning(
                            LogSource.POW,
                            "Fast ranking candidate gateway=$gateway did " +
                                "not come up: ${failure.message}",
                        )
                        rejectedCandidateReasons[gateway] = "dead"
                        PowStatusStore.scan("Scan $gateway rejected", "rejected")
                        continue
                    }
                    try {
                        if (!fastRankSessionLive(session) || liveTrouble()) return
                        val tlsFailure = verifyTlsWithRetry(
                            CANDIDATE_SOCKS_PORT, gateway,
                        )
                        if (tlsFailure.isNotEmpty()) {
                            AppLogRepository.warning(
                                LogSource.POW,
                                "Fast ranking candidate gateway=$gateway TLS " +
                                    "verification failed reason=$tlsFailure; " +
                                    "candidate rejected",
                            )
                            rejectedCandidateReasons[gateway] = "tls"
                            PowStatusStore.scan("Scan $gateway rejected", "rejected")
                            continue
                        }
                        val candidate = measureGatewaySpeedGated(
                            silent = true,
                            port = CANDIDATE_SOCKS_PORT,
                            gatewayLabel = gateway,
                            carrierLabel = ready.carrier,
                        )
                        AppLogRepository.info(
                            LogSource.POW,
                            "Fast ranking candidate gateway=$gateway " +
                                "carrier=${ready.carrier} kbps=${candidate.kbps} " +
                                "valid=${candidate.valid} " +
                                "stalled=${candidate.stalled} " +
                                "currentKbps=${current.kbps} minKbps=$minKbps",
                        )
                        if (!PowGatewaySpeedProbe.shouldSwitchFast(
                                current, candidate, minKbps,
                            )
                        ) {
                            // Any rejection reason stays eligible if a
                            // later background scan returns it again;
                            // the candidate cap bounds rechecks.
                            rejectedCandidateReasons[gateway] =
                                if (candidate.valid && !candidate.stalled) {
                                    "speed"
                                } else {
                                    "invalid"
                                }
                            PowStatusStore.scan("Scan $gateway rejected", "rejected")
                            continue
                        }
                        PowStatusStore.scan("Scan $gateway accepted", "accepted")
                        if (fastRankSwitches.get() >= FAST_RANK_MAX_SWITCHES) return
                        if (liveTrouble()) return
                        // Clearly faster, really measured. Keep the
                        // candidate core alive: dual-tunnel switch
                        // prepares a second Psiphon through it.
                        switchToFasterGateway(
                            session, gateway, ready.carrier, candidate.kbps,
                            previousGateway = currentGateway,
                            previousCarrier = currentCarrier,
                        )
                        return
                    } finally {
                        if (!fastSwitchExitActive) {
                            withContext(NonCancellable) {
                                runCatching { candidateCore?.stop() }
                            }
                        }
                    }
                }
            }
            if (fastRankSessionLive(session) && !liveTrouble()) {
                AppLogRepository.info(
                    LogSource.POW,
                    "Fast ranking: no clearly faster carrier found in " +
                        "$candidatesMeasured candidate(s); staying on " +
                        "gateway=$currentGateway",
                )
                PowStatusStore.note(
                    "Fast ranking: no faster carrier found; staying on current connection",
                )
            }
        } finally {
            troubleWatchdog.cancel()
        }
    }

    /**
     * The one Fast switch: a normal retune whose outer leg is pinned
     * to the measured candidate gateway. This is the only
     * interruption in Fast mode (core restart + Psiphon rebuild,
     * seconds); the search before it never touched the live leg.
     * If the pin fails, a normal Fast rebuild restores the
     * connection instead of leaving it down.
     */
    /**
     * Dual-tunnel Fast switch (Heydar 25 Dec): candidate core
     * (1825, own folder/identity, pinned measured gateway) plus a
     * second Psiphon exit through it (1823, own data/identity,
     * same config = same strict country and method order) is fully
     * connected and data-verified while the live tunnel keeps
     * serving the TUN. Switch = repoint relay upstream to 1823;
     * old tunnel stays alive for a short rollback window, then is
     * closed. Any failure before the repoint leaves the live
     * tunnel untouched. TUN mode only; skipped when the permanent
     * dual-tunnel setting already owns tunnel 2.
     */
    private suspend fun tryDualTunnelSwitch(
        session: Int,
        gateway: String,
        carrier: String,
        kbps: Int,
    ): Boolean {
        if (proxyMode || warpOnly || psiphonOnly || directPsiphon ||
            chainEntryMode || sidecarWanted() || lastPsiphonConfig.isBlank()
        ) {
            return false
        }
        PowStatusStore.note(
            "Fast ranking: preparing a second tunnel on the faster " +
                "carrier (${formatMbps(kbps)} MB/s); current connection stays up",
        )
        AppLogRepository.info(
            LogSource.POW,
            "Fast dual switch: candidate core 127.0.0.1:$CANDIDATE_SOCKS_PORT " +
                "gateway=$gateway, second Psiphon SOCKS " +
                "${PowCoreConfig.SIDECAR_SOCKS_PORT} through it",
        )
        val prepared = withTimeoutOrNull(FAST_RANK_SWITCH_BUDGET_MS) {
            sidecar.prepareSwitch(lastPsiphonConfig, CANDIDATE_SOCKS_PORT)
        } ?: false
        if (!prepared || !fastRankSessionLive(session)) {
            PowStatusStore.note(
                "Fast ranking: second tunnel did not connect; staying " +
                    "on the current connection",
                true,
            )
            runCatching { sidecar.stop() }
            return false
        }
        // Data verification through the candidate exit before switch.
        val sample = PowPathProbe.measureMsLite(
            PowCoreConfig.SIDECAR_SOCKS_PORT, timeoutMs = 8_000,
        )
        if (sample <= 0L || !fastRankSessionLive(session)) {
            PowStatusStore.note(
                "Fast ranking: second tunnel passed no data; staying " +
                    "on the current connection",
                true,
            )
            runCatching { sidecar.stop() }
            return false
        }
        // Near-instant switch: repoint relay, drop old splices.
        val previousPort = socksPort
        socksPort = PowCoreConfig.SIDECAR_SOCKS_PORT
        PowSocksConnectOnly.setUpstreamPort(PowCoreConfig.SIDECAR_SOCKS_PORT)
        PowSocksConnectOnly.setSecondaryPort(0)
        PowSocksConnectOnly.dropRelays()
        fastSwitchExitActive = true
        PowLiveExit.publish(PowCoreConfig.SIDECAR_SOCKS_PORT, false)
        fastRankSwitches.incrementAndGet()
        PowStatusStore.note(
            "Fast ranking: switched to the faster carrier; previous " +
                "tunnel kept briefly for rollback",
        )
        publishConnected()
        // Rollback window: verify the new exit still passes data;
        // on failure repoint to the still-alive old tunnel.
        delay(FAST_RANK_ROLLBACK_WINDOW_MS)
        if (stopRequested.get() || session != sessionGeneration.get()) return true
        val verify = PowPathProbe.measureMsLite(
            PowCoreConfig.SIDECAR_SOCKS_PORT, timeoutMs = 8_000,
        )
        if (verify <= 0L) {
            socksPort = previousPort
            PowSocksConnectOnly.setUpstreamPort(previousPort)
            PowSocksConnectOnly.dropRelays()
            fastSwitchExitActive = false
            PowLiveExit.publish(previousPort, false)
            PowStatusStore.note(
                "Fast ranking: new tunnel failed verification; rolled " +
                    "back to the previous tunnel",
                true,
            )
            runCatching { sidecar.stop() }
            runCatching { candidateCore?.stop() }
            publishConnected()
            return true
        }
        // Verified: close the old tunnel (main Psiphon + main core).
        // Candidate core + tunnel 2 are the session exit now; any
        // later retune/stop tears them down and rebuilds normally.
        discardPsiphonClient()
        runCatching { stopOuterLeg(waitForExit = false) }
        PowStatusStore.note("Fast ranking: faster tunnel verified; old tunnel closed")
        return true
    }

    private suspend fun switchToFasterGateway(
        session: Int,
        gateway: String,
        carrier: String,
        kbps: Int,
        previousGateway: String?,
        previousCarrier: String,
    ) {
        if (!fastRankSessionLive(session) || retuning.get()) return
        if (tryDualTunnelSwitch(session, gateway, carrier, kbps)) return
        runCatching { candidateCore?.stop() }
        // Make-before-break limit (audited 25 Dec): the candidate
        // gateway was already verified on the second core (TLS +
        // measured speed) before anything live is dropped, but the
        // Psiphon exit is a single service process bound to the
        // main core SOCKS, so a second verified Psiphon exit cannot
        // be prepared in parallel. Fastest safe path: bounded
        // pinned retune, then bounded rollback pinned to the
        // previous gateway, then a normal rebuild — never left
        // disconnected without a restore path running.
        AppLogRepository.info(
            LogSource.POW,
            "Fast ranking: switching to faster gateway=$gateway carrier=$carrier " +
                "measured ${formatMbps(kbps)} MB/s (bounded " +
                "${FAST_RANK_SWITCH_BUDGET_MS / 1000}s, rollback to " +
                "previous gateway=${previousGateway ?: "unknown"})",
        )
        PowStatusStore.note(
            "Fast ranking: switching to a faster carrier (${formatMbps(kbps)} MB/s)",
        )
        if (!chainEntryMode) ConnectionStateStore.markConnecting()
        val switched = retuneMutex.withLock {
            if (!fastRankSessionLive(session)) {
                false
            } else {
                withTimeoutOrNull(FAST_RANK_SWITCH_BUDGET_MS) {
                    retuneLocked(
                        "fast-ranking-switch",
                        outerPlan = gatewayPinPlan(BestGateway(gateway, carrier, kbps)),
                    )
                } ?: false
            }
        }
        if (stopRequested.get() || session != sessionGeneration.get()) return
        if (switched) {
            fastRankSwitches.incrementAndGet()
            PowStatusStore.note("Fast ranking: switched to the faster carrier")
            publishConnected()
            return
        }
        // Rollback: pin the previous gateway that was carrying the
        // live tunnel minutes ago, bounded the same way.
        PowStatusStore.note(
            "Fast ranking: switch did not connect in time; rolling back " +
                "to the previous gateway",
            true,
        )
        AppLogRepository.warning(
            LogSource.POW,
            "Fast ranking switch failed/timed out; rolling back to " +
                "previous gateway=${previousGateway ?: "unknown"}",
        )
        val rolledBack = retuneMutex.withLock {
            if (stopRequested.get() || session != sessionGeneration.get()) {
                false
            } else if (previousGateway != null) {
                withTimeoutOrNull(FAST_RANK_SWITCH_BUDGET_MS) {
                    retuneLocked(
                        "fast-ranking-rollback",
                        outerPlan = gatewayPinPlan(
                            BestGateway(previousGateway, previousCarrier, 0),
                        ),
                    )
                } ?: false
            } else {
                false
            }
        }
        if (stopRequested.get() || session != sessionGeneration.get()) return
        if (rolledBack) {
            PowStatusStore.note(
                "Fast ranking: back on the previous gateway; connection restored",
            )
            publishConnected()
            return
        }
        PowStatusStore.note(
            "Fast ranking: rollback pin failed; rebuilding the connection normally",
            true,
        )
        val rebuilt = retuneMutex.withLock {
            if (stopRequested.get() || session != sessionGeneration.get()) {
                false
            } else {
                withTimeoutOrNull(FAST_RANK_REBUILD_BUDGET_MS) {
                    retuneLocked("fast-ranking-switch-fallback")
                } ?: false
            }
        }
        if (stopRequested.get() || session != sessionGeneration.get()) return
        if (rebuilt) {
            publishConnected()
        } else {
            PowStatusStore.note(
                "Fast ranking: switch and rollback failed; automatic " +
                    "reconnect is running",
                true,
            )
            beginNetworkRestore("fast ranking switch failed")
        }
    }

    private fun rememberConnectedMode() {
        val protocol = if (directPsiphon || lastOuterProtocol.isBlank()) "psiphon" else lastOuterProtocol
        PowLiveExit.updatePath {
            it.copy(
                mode = when {
                    warpOnly -> PowEngineSettings.EXIT_WARP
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
            throughPsiphon = !warpOnly,
            exitMode = when {
                warpOnly -> PowEngineSettings.EXIT_WARP
                psiphonOnly -> PowEngineSettings.EXIT_PSIPHON
                else -> PowEngineSettings.EXIT_CHAIN
            },
        )
    }

    private fun outerProxyAccepts(port: Int = CHAIN_SOCKS_PORT, timeoutMs: Int = 1_000): Boolean = runCatching {
        Socket().use { probe ->
            probe.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
        }
    }.isSuccess

    private suspend fun outerProxyResponsive(port: Int = CHAIN_SOCKS_PORT): Boolean {
        if (!outerProxyAccepts(port)) return false
        val sample = runCatching { PowPathProbe.measureMsLite(port, 2_000) }.getOrDefault(-1L)
        return sample > 0L
    }

    private suspend fun stopOuterLeg(waitForExit: Boolean = false): Boolean {
        outerCommitted = false
        masquePath.reportUnavailable()
        val stopped = aetherCore.stop()
        return stopped || !aetherCore.isRunning()
    }

    private fun openDeviceTun(
        establishTun: (PowTun2Socks.PrivateAddress, Int) -> ParcelFileDescriptor?,
    ) {
        if (tunFd != null) return
        PowStatusStore.update(PowPhase.BRIDGING, 88, "Creating device VPN interface")
        tunFd = establishTun(tunAddress, sessionMtu) ?: error("Android could not establish the VPN interface")
        ownsTun = true
    }

    /** " (Netherlands)" for a country code, or the automatic wording.
     *  Canonical English only; the UI renders it in the chosen language. */
    private fun countrySuffix(code: String): String {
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
        proxyMode -> "Yosra EoW ready · Proxy SOCKS 127.0.0.1:$socksPort"
        warpOnly -> "Yosra EoW ready · Tunnel VPN through WARP"
        directPsiphon -> "Yosra EoW ready · Tunnel VPN through Psiphon"
        else -> "Yosra EoW ready · Tunnel VPN through Psiphon over WARP"
    }

    private suspend fun finishWithoutPsiphon() {
        warpOnly = true
        directPsiphon = false
        val warpSocks = CHAIN_SOCKS_PORT
        if (proxyMode) {
            if (socksPort != warpSocks && !PowSocksConnectOnly.start(socksPort, warpSocks)) {
                error("Could not expose the WARP proxy")
            }
        } else {
            val fd = tunFd ?: error("VPN interface missing")
            PowStatusStore.update(PowPhase.BRIDGING, 90, "Routing device traffic through WARP")
            // TUN -> relay (1818) -> core (1820/standby): upstream
            // can switch instantly to a prepared standby tunnel.
            if (!PowSocksConnectOnly.start(TUN_SOCKS_PORT, warpSocks)) {
                error("Could not start whole-device routing")
            }
            if (!PowTun2Socks.start(service, fd, TUN_SOCKS_PORT, sessionMtu, tunAddress, tunBackend, udp = true, tcpBufferKb = currentSettings.tunTcpBufferKb)) {
                PowSocksConnectOnly.stop()
                error("Could not start whole-device routing")
            }
            routing = true
            socksPort = TUN_SOCKS_PORT
        }
        if (!chainEntryMode) PowLiveExit.publish(socksPort, warp = true)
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
        return appContext.getDir("yosra-pow-inner", 0).absolutePath
    }

    private class InnerAttempt(val path: PowMasquePath.Lease?) {
        val connected = CompletableDeferred<Boolean>()
    }

    private suspend fun connectPsiphonThroughLadder(keepExit: Boolean = false, retune: Boolean = false): Boolean {
        val usesMasque = !directPsiphon && lastOuterProtocol == "masque"
        if (retune && !usesMasque) return runPsiphonLadder(usesMasque, keepExit, retune)
        // Exhaustive ladder, no total time cap (Heydar 25 Dec):
        // every Psiphon method is tried once per cycle before
        // failure; only per-method establish timeouts bound a
        // single dead method.
        return runPsiphonLadder(usesMasque, keepExit, retune)
    }

    /**
     * Psiphon connect through the method ladder.
     */
    private suspend fun connectPsiphon(
        keepExit: Boolean = false,
        retune: Boolean = false,
    ): Boolean = connectPsiphonThroughLadder(keepExit, retune)

    private suspend fun stopXrayExit() {
        if (!xrayExitActive) return
        xrayExitActive = false
        xrayExitCountry = ""
        if (!proxyMode) {
            socksPort = SOCKS_PORT
            PowSocksConnectOnly.setUpstreamPort(SOCKS_PORT)
            PowLiveExit.publish(SOCKS_PORT, false)
        }
    }

    private suspend fun runPsiphonLadder(usesMasque: Boolean, keepExit: Boolean, retune: Boolean): Boolean {
        while (!stopRequested.get()) {
            val path = if (usesMasque) {
                masquePath.awaitRecovery(
                    scanMs = MASQUE_PATH_RECOVERY_MS,
                    peerStartupMs = if (wonTransport == "h2") MASQUE_H2_PEER_STARTUP_MS else 0L,
                    nowMs = SystemClock::elapsedRealtime,
                    peerSelectedAtMs = { null },
                    verify = { aetherCore.isReady() && outerProxyAccepts(timeoutMs = 250) },
                ) ?: run {
                    AppLogRepository.warning(LogSource.POW, "MASQUE did not validate within the recovery window; Psiphon remains stopped")
                    if (!retune) error("WARP MASQUE path did not recover in time")
                    return false
                }
            } else null
            val attemptStarted = SystemClock.elapsedRealtime()
            val attempt = InnerAttempt(path)
            val timeoutMs = if (retune) INNER_RETUNE_TIMEOUT_MS else psiphonStrategyTimeoutMs()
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
        !stopRequested.get() && (path == null || masquePath.isCurrent(path) && aetherCore.isReady())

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
        val failed = ladder[ladderIndex]
        PowStatusStore.note(
            "Psiphon method ${failed.name} (${failed.label}) did not connect; " +
                "trying the next method",
            true,
        )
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
        if (connectInProgress || warpOnly || currentSettings.psiphonStrategy != "auto") return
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
        // Auto attempts strictly fastest-to-slowest F -> S -> A -> U
        // (Heydar 25 Dec): remembered winner/RTT never reorders it.
        return 0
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
        if (currentSettings.psiphonStrategy != "auto" || rttMs <= 0L || warpOnly || !innerReady) return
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
        connectInProgress = false
        cancelZeroTunnelTimeout()
        psiphonTunnelCount.set(0)
        cancelWatchWork()
        PowLiveExit.reset()
        unregisterNetworkCallback()
        innerAttempt?.connected?.cancel()
        innerAttempt = null
        connectedSignal?.cancel()
        connectedSignal = null
        innerReady = false
        setRetuning(false)
        innerCallbacksArmed.set(false)
        PowSocksConnectOnly.setFailFast(false)
        withContext(Dispatchers.IO + NonCancellable) {
            fastSwitchExitActive = false
            stopXrayExit()
            runCatching { sidecar.stop() }
            discardPsiphonClient()
            PowTun2Socks.stop()
            PowSocksConnectOnly.stop()
            runCatching { candidateCore?.stop() }
            stopStandbys()
            stopOuterLeg(waitForExit = true)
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
        if (PowStatusStore.status.value.phase != PowPhase.FAILED) {
            PowStatusStore.reset()
        }
        chainEntryMode = false
    }

    private fun sidecarWanted(): Boolean =
        currentSettings.psiphonTunnelPool &&
            !proxyMode && !warpOnly && !stopRequested.get()

    /** Tunnel 2 follows tunnel 1: started (or re-routed) each time tunnel 1 connects. */
    private fun maybeStartSidecar() {
        if (connectInProgress || !sidecarWanted()) return
        val config = lastPsiphonConfig.ifBlank { return }
        sidecar.ensure(config, directPsiphon)
    }

    private fun innerClient(): PowPsiphonClient {
        return psiphon ?: PowPsiphonClient(service, PsiphonCallbacks(psiphonClientGeneration.incrementAndGet()))
            .also { psiphon = it }
    }

    private fun scheduleZeroTunnelTimeout(reason: String) {
        if (zeroTunnelJob?.isActive == true) return
        zeroTunnelJob = sessionScope.launch {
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
        runCatching {
            val won = activeLadder().getOrNull(winnerIndex())
            if (won != null && won.name != "native") {
                val slow = won.name in setOf("A", "U")
                PowStatusStore.note(
                    "Psiphon method ${won.name} connected" +
                        if (slow && currentSettings.psiphonStrategy == "auto") {
                            " (slower method; the fast method did not connect)"
                        } else {
                            ""
                        },
                    slow && currentSettings.psiphonStrategy == "auto",
                )
                AppLogRepository.info(
                    LogSource.POW,
                    "Psiphon connected via method ${won.name} (${won.label})" +
                        if (slow) " — slower method" else " — fast method",
                )
            }
        }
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
            if (!connectInProgress && innerReady && !retuning.get() && !stopRequested.get() && !restoreWaiting.get()) {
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
            if (connectInProgress) return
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
            PowSocksConnectOnly.setUpstreamPort(port)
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
                    } else if (!connectInProgress && innerReady && !retuning.get() && !stopRequested.get() && !restoreWaiting.get()) {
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
            // Hundreds of "updated server" lines flood the raw log
            // and carry server entries; count them silently instead
            // of logging each one.
            if ("port forward failures" in text) {
                psiphonTroubleEvents.incrementAndGet()
            }
            if ("sendSshKeepAlive" in text && "timed out" in text) {
                psiphonTroubleEvents.addAndGet(3)
            }
            if (text.contains("updated server")) return
            AppLogRepository.info(LogSource.POW, text.take(300))
            runCatching {
                java.io.File(appContext.filesDir, "pow-diag.log").appendText(text.take(500) + "\n")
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
                    countrySuffix(currentSettings.exitCountryCode) +
                    " · actual" + countrySuffix(region),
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

    private fun processesAlive(): Boolean {
        if (stopRequested.get() || !innerReady) return false
        if (!proxyMode && !PowTun2Socks.isRunning) return false
        if (directPsiphon) return true
        return aetherCore.isRunning()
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
        startWatchdog()
    }

    private fun startWatchdog() {
        // Liveness poll reads local byte counters only — never touches the radio.
        watchdogJob?.cancel()
        watchdogTx = -1L
        watchdogRx = -1L
        watchdogProcessMisses = 0
        watchdogStallStrikes = 0
        watchdogJob = sessionScope.launch {
            try {
                watchLiveness()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                AppLogRepository.debug(LogSource.POW, "Watchdog ended: ${error.message}")
            }
        }
    }

    private fun cancelWatchWork() {
        fastRankJob?.cancel()
        fastRankJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        innerAttempt?.connected?.cancel()
        retuneSignal?.cancel()
        retuneSignal = null
    }

    /** One real round trip through the session SOCKS; <= 0 means no data. */
    private suspend fun measurePathProbe(): Long {
        PowUiProbeGate.beginEngineProbe()
        return try {
            PowPathProbe.measureMsLite(socksPort)
        } finally {
            PowUiProbeGate.endEngineProbe()
        }
    }

    private suspend fun measurePathProbeLite(): Long =
        probeMutex.withLock { measurePathProbe() }

    /** True while EoW is supposed to be serving traffic (not paused). */
    private fun sessionSupposedUp(): Boolean {
        if (stopRequested.get() || VpnPauseStore.isPaused()) return false
        if (restoreWaiting.get()) return false
        return innerReady || isRunning()
    }

    private fun scheduleSimSwitchReset(reason: String) {
        if (stopRequested.get() || VpnPauseStore.isPaused()) return
        if (!sessionSupposedUp() && !restoreWaiting.get()) return
        simSwitchJob?.cancel()
        simSwitchJob = sessionScope.launch {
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

            PowSocksConnectOnly.setFailFast(true)
            PowSocksConnectOnly.dropRelays()
            innerReady = false
            cancelWatchWork()

            // 1) Stop Psiphon first so it cannot hammer a dying outer SOCKS.
            discardPsiphonClient()
            // 2) Tear outer MASQUE/WARP.
            if (!stopOuterLeg()) {
                beginNetworkRestore("sim-switch:$reason")
                return
            }

            // 3) Re-bind VpnService.protect to the NEW active network.
            delay(500)
            if (stopRequested.get() || VpnPauseStore.isPaused()) return

            // 4) Full rebuild: raise outer, then Psiphon (retuneLocked order).
            val recovered = try {
                retuneMutex.withLock {
                    if (stopRequested.get()) return@withLock false
                    retuneLocked("sim-switch:$reason")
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
                val check = measurePathProbeLite()
                if (check > 0L) {
                    lastRadioIdentity = PowCarrier.radioIdentity(appContext)
                    publishConnected()
                    AppLogRepository.success(LogSource.POW, "SIM switch reconnect ok (${check}ms)")
                    return
                }
            }

            if (!stopRequested.get() && !VpnPauseStore.isPaused()) {
                AppLogRepository.info(LogSource.POW, "SIM switch retry")
                val retry = try {
                    retuneMutex.withLock {
                        if (stopRequested.get()) return@withLock false
                        retuneLocked("sim-switch-retry:$reason")
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    false
                }
                if (retry && outerProxyAccepts()) {
                    val check = measurePathProbeLite()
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
        if (connectInProgress) return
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
        cancelWatchWork()
        discardPsiphonClient()
        if (!stopOuterLeg()) {
            beginNetworkRestore("outer-died:$label")
            return
        }
        delay(500)
        if (stopRequested.get() || VpnPauseStore.isPaused()) return
        val ok = try {
            retuneMutex.withLock {
                if (stopRequested.get()) return@withLock false
                retuneLocked("outer-died:$label")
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
                measurePathProbe()
            }
            if (sample <= 0L && session == sessionGeneration.get() &&
                sessionSupposedUp() && !retuning.get()
            ) {
                PowStatusStore.note("Network handover: path carries nothing")
                AppLogRepository.warning(LogSource.POW, "Network handover: path carries nothing")
                noteIpv6HintIfNeeded("network handover")
                beginNetworkRestore("network lost")
            }
        } finally {
            networkVerificationMutex.unlock()
        }
    }


    private fun standbyEligible(): Boolean =
        !proxyMode && !chainEntryMode && !stopRequested.get() && innerReady &&
            (warpOnly || (!psiphonOnly && !directPsiphon &&
                currentSettings.chainPsiphon && lastPsiphonConfig.isNotBlank()))

    private fun standbyReadyCount(): Int = synchronized(standbys) { standbys.count { it.ready } }

    private fun weakProfile(): PowWeakLink.Profile =
        PowWeakLink.detect(appContext, currentSettings)

    private fun effectiveMinKbps(): Int =
        minOf(currentSettings.gatewaySpeedMinKbps, weakProfile().effectiveMinKbpsCap)

    private fun startStandbyPool() {
        if (!standbyEligible()) return
        if (standbyJob?.isActive == true) return
        val session = sessionGeneration.get()
        val profile = weakProfile()
        val target = profile.standbyTarget
        standbyJob = sessionScope.launch {
            if (profile.standbyStartDelayMs > 0L) {
                AppLogRepository.info(
                    LogSource.POW,
                    "Standby pool: weak link, deferring $target tunnels " +
                        "${profile.standbyStartDelayMs / 1000}s so the live link settles",
                )
                delay(profile.standbyStartDelayMs)
                if (stopRequested.get() || session != sessionGeneration.get() ||
                    !standbyEligible()
                ) return@launch
            }
            AppLogRepository.info(
                LogSource.POW,
                "Standby pool: preparing up to $target tunnels in background (staggered)",
            )
            PowStatusStore.note("Preparing standby tunnels in background")
            var poolGateways: List<String> = emptyList()
            for (slot in 0 until target) {
                if (stopRequested.get() || session != sessionGeneration.get() ||
                    retuning.get() || !standbyEligible()
                ) return@launch
                if (slot > 0) delay(profile.standbyStaggerMs)
                val standby = synchronized(standbys) {
                    standbys.firstOrNull { it.slot == slot } ?: Standby(
                        slot, STANDBY_BASE_PORT + slot,
                        OfficialAetherCore(
                            service,
                            socksPort = STANDBY_BASE_PORT + slot,
                            workDirName = "aether-standby${slot + 1}",
                        ).also { core ->
                            core.onStep = { _, _ -> }
                            core.onRawLog = { line ->
                                AppLogRepository.debug(
                                    LogSource.POW,
                                    "Aether standby${slot + 1}: ${line.take(300)}",
                                )
                            }
                            core.onProcessDied = null
                        },
                    ).also { standbys += it }
                }
                if (standby.ready && standby.core.isRunning()) continue
                val pin = poolGateways.getOrNull(slot)
                val ready = prepareStandby(standby, pin, balancedScan = slot == 0 && !profile.weak)
                if (slot == 0 && ready != null) {
                    val liveIp = gatewayIp(aetherCore.selectedGateway.orEmpty())
                    poolGateways = ready.scanCandidates.map { it.gateway }
                        .distinctBy { gatewayIp(it) }
                        .filter { gatewayIp(it) != liveIp }
                    AppLogRepository.info(
                        LogSource.POW,
                        "Standby pool candidates distinctIPs=${poolGateways.size} " +
                            "pool=${poolGateways.joinToString(",")}",
                    )
                }
                AppLogRepository.info(
                    LogSource.POW,
                    "Standby pool ready=${standbyReadyCount()}/${weakProfile().standbyTarget}",
                )
                PowStatusStore.note(
                    "Standby tunnels ready ${standbyReadyCount()}/${weakProfile().standbyTarget}",
                )
            }
        }
    }

    private fun gatewayIp(gateway: String): String =
        gateway.substringBeforeLast(':').removeSurrounding("[", "]")

    private suspend fun prepareStandby(
        standby: Standby,
        pinGateway: String?,
        balancedScan: Boolean,
    ): OfficialAetherCore.Ready? {
        standby.ready = false
        return try {
            standby.core.discardSharedIdentityFrom(OfficialAetherCore.WORK_DIR_NAME)
            val ready = standby.core.start(
                if (weakProfile().weak) {
                    currentSettings.copy(scanMode = PowCoreConfig.SCAN_TURBO)
                } else {
                    currentSettings
                },
                OfficialAetherCore.defaultAttemptTimeoutMs(currentSettings),
                quickReconnect = false,
                peerGateway = pinGateway,
                balancedPoolScan = balancedScan,
            )
            val gateway = ready.gateway ?: standby.core.selectedGateway
            val usedIps = synchronized(standbys) {
                standbys.filter { it !== standby && it.ready }
                    .mapNotNull { it.gateway?.let(::gatewayIp) }.toSet()
            } + gatewayIp(aetherCore.selectedGateway.orEmpty())
            if (gateway == null || gatewayIp(gateway) in usedIps) {
                AppLogRepository.warning(
                    LogSource.POW,
                    "Standby ${standby.slot + 1} gateway=$gateway not distinct; discarded",
                )
                runCatching { standby.core.stop() }
                return null
            }
            val exit = ready.exitLocation?.uppercase() ?: standby.core.exitLocation?.uppercase()
            val wanted = currentSettings.goolCountryCode
            if (currentSettings.goolActive && exit != null &&
                (exit == "IR" || (wanted != null && exit != wanted))
            ) {
                AppLogRepository.warning(
                    LogSource.POW,
                    "Standby ${standby.slot + 1} gool exit mismatch exit=$exit wanted=${wanted ?: "foreign"}; discarded",
                )
                runCatching { standby.core.stop() }
                return null
            }
            if (!PowGatewaySpeedProbe.probeData(standby.port, weakProfile().weak)) {
                AppLogRepository.warning(
                    LogSource.POW,
                    "Standby ${standby.slot + 1} gateway=$gateway passed no data; discarded",
                )
                runCatching { standby.core.stop() }
                return null
            }
            if (!warpOnly) {
                // Psiphon exit mode: standby is only ready with a
                // connected, data-verified Psiphon exit through this
                // core, so the switch is truly instant.
                val sidecar = PowPsiphonSidecar(
                    service,
                    { sent, received ->
                        if (sent > 0) txBytes.addAndGet(sent)
                        if (received > 0) rxBytes.addAndGet(received)
                    },
                    serviceClass = PowPsiphonIpc.STANDBY_SERVICE_CLASSES[standby.slot],
                    socksPort = STANDBY_PSIPHON_BASE_PORT + standby.slot,
                    dataRootName = "psiphon-standby${standby.slot + 1}",
                    label = "standby${standby.slot + 1}",
                )
                val prepared = withTimeoutOrNull(75_000L) {
                    sidecar.prepareSwitch(lastPsiphonConfig, standby.port)
                } ?: false
                if (!prepared ||
                    !PowGatewaySpeedProbe.probeData(sidecar.socksPort, weakProfile().weak)
                ) {
                    AppLogRepository.warning(
                        LogSource.POW,
                        "Standby ${standby.slot + 1} Psiphon exit not ready; discarded",
                    )
                    runCatching { sidecar.stop() }
                    runCatching { standby.core.stop() }
                    return null
                }
                standby.psiphon = sidecar
                standby.exitPort = sidecar.socksPort
            } else {
                standby.exitPort = standby.port
            }
            standby.gateway = gateway
            standby.ready = true
            AppLogRepository.success(
                LogSource.POW,
                "Standby ${standby.slot + 1} ready gateway=$gateway exit=${exit ?: "?"} " +
                    "port=${standby.port} exitPort=${standby.exitPort} " +
                    "psiphonExit=${standby.psiphon != null} data-verified",
            )
            ready
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            AppLogRepository.warning(
                LogSource.POW,
                "Standby ${standby.slot + 1} preparation failed: ${error.message}",
            )
            runCatching { standby.core.stop() }
            null
        }
    }

    private suspend fun probeOneStandby() {
        val ready = synchronized(standbys) { standbys.filter { it.ready } }
        if (ready.isEmpty()) return
        val standby = ready[standbyProbeIndex++ % ready.size]
        if (PowTransientFailure.isNetworkDown(appContext)) {
            AppLogRepository.info(
                LogSource.POW,
                "Standby health probe skipped: network down (transient); " +
                    "standby retained for recheck",
            )
            return
        }
        if (!standby.core.isRunning() || !PowGatewaySpeedProbe.probeData(standby.exitPort, weakProfile().weak)) {
            AppLogRepository.warning(
                LogSource.POW,
                "Standby ${standby.slot + 1} health probe failed gateway=${standby.gateway}; replenishing",
            )
            standby.ready = false
            runCatching { standby.psiphon?.stop() }; standby.psiphon = null
            runCatching { standby.core.stop() }
            startStandbyPool()
        } else {
            AppLogRepository.debug(
                LogSource.POW,
                "Standby ${standby.slot + 1} health probe ok ready=${standbyReadyCount()}/${weakProfile().standbyTarget}",
            )
        }
    }

    /** Instant switch to a prepared standby; false = none worked. */
    private suspend fun switchToStandby(): Boolean {
        if (!standbyEligible()) return false
        val candidates = synchronized(standbys) { standbys.filter { it.ready } }
        if (candidates.isEmpty()) {
            AppLogRepository.warning(
                LogSource.POW,
                "Standby switch: none ready (0/${weakProfile().standbyTarget}); falling back to reconnect",
            )
            return false
        }
        val oldPort = PowSocksConnectOnly.activeUpstreamPort()
        for (standby in candidates) {
            val startedAt = SystemClock.elapsedRealtime()
            PowStatusStore.note("Switching to a prepared standby tunnel", true)
            PowSocksConnectOnly.setUpstreamPort(standby.exitPort)
            PowSocksConnectOnly.dropRelays()
            val ok = PowGatewaySpeedProbe.probeData(socksPort, weakProfile().weak)
            val switchMs = SystemClock.elapsedRealtime() - startedAt
            if (ok && !stopRequested.get()) {
                standby.ready = false
                if (!warpOnly) {
                    socksPort = standby.exitPort
                    fastSwitchExitActive = true
                    PowLiveExit.publish(standby.exitPort, false)
                }
                AppLogRepository.success(
                    LogSource.POW,
                    "Standby switch ok gateway=${standby.gateway} port=${standby.exitPort} " +
                        "switchMs=$switchMs (probe included) ready=${standbyReadyCount()}/${weakProfile().standbyTarget}",
                )
                PowStatusStore.note("Switched to standby tunnel; preparing a new standby")
                publishConnected()
                // Detach live core/Psiphon: replenishing this slot
                // must never restart the tunnel now serving traffic.
                synchronized(liveStandbyCores) { liveStandbyCores += standby.core }
                standby.psiphon?.let {
                    synchronized(liveStandbyPsiphons) { liveStandbyPsiphons += it }
                }
                standby.psiphon = null
                standby.core = OfficialAetherCore(
                    service,
                    socksPort = standby.port,
                    workDirName = "aether-standby${standby.slot + 1}",
                ).also { core ->
                    core.onStep = { _, _ -> }
                    core.onRawLog = { line ->
                        AppLogRepository.debug(
                            LogSource.POW,
                            "Aether standby${standby.slot + 1}: ${line.take(300)}",
                        )
                    }
                    core.onProcessDied = null
                }
                if (oldPort == CHAIN_SOCKS_PORT || !warpOnly) {
                    discardPsiphonClient()
                    runCatching { stopOuterLeg(waitForExit = false) }
                }
                // Replenish the used slot in background.
                sessionScope.launch {
                    delay(weakProfile().standbyStaggerMs)
                    if (standbyEligible()) {
                        prepareStandby(standby, null, balancedScan = false)
                        AppLogRepository.info(
                            LogSource.POW,
                            "Standby pool ready=${standbyReadyCount()}/${weakProfile().standbyTarget}",
                        )
                    }
                }
                return true
            }
            AppLogRepository.warning(
                LogSource.POW,
                "Standby switch to gateway=${standby.gateway} failed verification; rolling back",
            )
            standby.ready = false
            runCatching { standby.core.stop() }
            PowSocksConnectOnly.setUpstreamPort(oldPort)
            PowSocksConnectOnly.dropRelays()
        }
        return false
    }

    private fun stopStandbys() {
        standbyJob?.cancel()
        standbyJob = null
        synchronized(standbys) {
            standbys.forEach { standby ->
                standby.ready = false
                standby.psiphon?.forceRelease(); standby.psiphon = null
                runCatching { standby.core.signalStop() }
            }
        }
        synchronized(liveStandbyPsiphons) {
            liveStandbyPsiphons.forEach { it.forceRelease() }
            liveStandbyPsiphons.clear()
        }
        synchronized(liveStandbyCores) {
            liveStandbyCores.forEach { runCatching { it.signalStop() } }
            liveStandbyCores.clear()
        }
    }

    private suspend fun watchLiveness() {
        delay(PowWatchdog.SETTLE_MS)
        if (stopRequested.get() || !innerReady) return
        AppLogRepository.info(
            LogSource.POW,
            "EoW health monitor active: probe every ${PowWatchdog.INTERVAL_MS / 1000}s " +
                "through SOCKS $socksPort, 2 failed probes with flat rx reconnects",
        )
        while (!stopRequested.get()) {
            delay(
                maxOf(
                    PowWatchdog.intervalMs(isScreenOn(), PowSocksConnectOnly.activeStreamCount()),
                    if (weakProfile().weak) weakProfile().healthIntervalMs else 0L,
                ),
            )
            if (stopRequested.get() || retuning.get() || !innerReady) continue
            if (VpnPauseStore.isPaused() || restoreWaiting.get()) continue
            val stats = tunStats()
            val rxDelta = if (watchdogRx < 0L) Long.MAX_VALUE else stats.rxBytes - watchdogRx
            val txDelta = if (watchdogTx < 0L) 0L else stats.txBytes - watchdogTx
            if (!processesAlive()) {
                watchdogProcessMisses++
                AppLogRepository.warning(
                    LogSource.POW,
                    "EoW health probe: engine process missing strike=$watchdogProcessMisses/2",
                )
                if (watchdogProcessMisses >= 2) {
                    watchdogProcessMisses = 0
                    healthEvictGateway.set(true)
                    PowStatusStore.note("Reconnecting: scanning for a gateway", true)
                    notifyPathLost("engine process exited (health monitor)")
                }
                watchdogTx = stats.txBytes; watchdogRx = stats.rxBytes
                continue
            }
            watchdogProcessMisses = 0
            // Data flowing: healthy, no probe traffic needed.
            if (rxDelta >= HEALTH_RX_FLOW_BYTES) {
                if (watchdogStallStrikes > 0) {
                    AppLogRepository.info(LogSource.POW, "EoW health recovered: rxDelta=$rxDelta")
                }
                watchdogStallStrikes = 0
                watchdogTx = stats.txBytes; watchdogRx = stats.rxBytes
                if (!weakProfile().weak ||
                    SystemClock.elapsedRealtime() - lastStandbyProbeAtMs >= 80_000L
                ) {
                    lastStandbyProbeAtMs = SystemClock.elapsedRealtime()
                    probeOneStandby()
                }
                continue
            }
            // Flat rx: prove the path with real bytes (gool stall
            // 30 Dec: connected, worked, then no data and no log).
            val probeOk = PowGatewaySpeedProbe.probeData(socksPort, weakProfile().weak)
            if (stopRequested.get() || retuning.get()) continue
            if (probeOk) {
                if (watchdogStallStrikes > 0) {
                    AppLogRepository.info(
                        LogSource.POW,
                        "EoW health probe ok after strike; rxDelta=$rxDelta txDelta=$txDelta",
                    )
                } else {
                    AppLogRepository.debug(
                        LogSource.POW,
                        "EoW health probe ok rxDelta=$rxDelta txDelta=$txDelta",
                    )
                }
                watchdogStallStrikes = 0
            } else {
                watchdogStallStrikes++
                AppLogRepository.warning(
                    LogSource.POW,
                    "EoW health probe failed strike=$watchdogStallStrikes/${weakProfile().healthStrikes} " +
                        "rxDelta=$rxDelta txDelta=$txDelta gateway=${aetherCore.selectedGateway}",
                )
                PowStatusStore.note("Reconnecting: scanning for a gateway", true)
                if (watchdogStallStrikes >= weakProfile().healthStrikes) {
                    watchdogStallStrikes = 0
                    healthEvictGateway.set(true)
                    AppLogRepository.warning(
                        LogSource.POW,
                        "EoW health stall confirmed (flat rx, probes failed); " +
                            "evicting gateway=${aetherCore.selectedGateway} and reconnecting same settings",
                    )
                    if (switchToStandby()) {
                        watchdogTx = stats.txBytes; watchdogRx = stats.rxBytes
                        continue
                    }
                    notifyPathLost("EoW health stall: no data through tunnel")
                }
            }
            watchdogTx = stats.txBytes; watchdogRx = stats.rxBytes
        }
    }

    private fun setRetuning(active: Boolean) {
        retuning.set(active)
        PowUiProbeGate.setRetuning(active)
        PowLiveExit.updatePath { it.copy(retuning = active) }
    }

    private suspend fun retuneLocked(
        reason: String,
        outerPlan: OuterAttemptPlan? = null,
        freshScan: Boolean = false,
    ): Boolean {
        if (stopRequested.get()) return false
        if (!proxyMode && !PowTun2Socks.isRunning) return false
        // Psiphon only: there is no WARP hop to refresh; rebuild Psiphon alone.
        if (psiphonOnly) return retuneInnerOnly("psiphon-only:$reason")
        setRetuning(true)
        PowSocksConnectOnly.setFailFast(true)
        PowSocksConnectOnly.dropRelays()
        AppLogRepository.info(
            LogSource.POW,
            "Refreshing Yosra EoW path behind the VPN ($reason)",
        )
        innerReady = false
        return try {
            stopXrayExit()
            discardPsiphonClient()
            delay(350)
            if (stopRequested.get()) return false
            if (!stopOuterLeg()) return false
            // Re-bind VpnService.protect to the active network after tearing
            // the outer leg (SIM switch / radio change / mid-session death).
            if (stopRequested.get()) return false
            // Recovery = reconnect: same scan mode and budget as a
            // manual connect, manual carrier pin kept. After a
            // network change the cached gateways belong to the old
            // network, and on a clean restart they are exactly what
            // just failed: scan fresh, cached gateways not checked
            // at all. (Everywhere else the cached phase is capped
            // in the core wrapper, so dead cache cannot eat ~20s.)
            val effectivePlan = outerPlan ?: if (
                freshScan || reason.startsWith("sim-switch") ||
                reason.startsWith("network")
            ) {
                AppLogRepository.info(
                    LogSource.POW,
                    "Fresh scan ($reason): cached gateways skipped",
                )
                OuterAttemptPlan(
                    settings = currentSettings,
                    budgetMs = OfficialAetherCore.defaultAttemptTimeoutMs(currentSettings),
                    quickReconnect = false,
                )
            } else {
                null
            }
            // Recovery shows the same live steps and uses the
            // same scan mode, ranking, pool and distinct-first
            // gate as a manual connect. It used to run silent
            // with a 2-attempt cap and 120s thorough cycles, and
            // never reconnected (Heydar, 24 Dec).
            AppLogRepository.info(
                LogSource.POW,
                "Reconnect: scan=${currentSettings.scanMode} " +
                    "ranking=${currentSettings.gatewaySpeedRankingMode} " +
                    "carrier=${currentSettings.carrierChoice}",
            )
            PowStatusStore.note("Reconnecting: scanning for a gateway")
            val outer = raiseOuterLeg(silent = false, plan = effectivePlan)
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
                if (!proxyMode) {
                    PowSocksConnectOnly.setUpstreamPort(CHAIN_SOCKS_PORT)
                    socksPort = TUN_SOCKS_PORT
                }
                AppLogRepository.success(
                    LogSource.POW,
                    "WARP-only path refreshed via $outer",
                )
                return true
            }
            armRegionPhase(retune = true)
            ladderIndex = rememberedLadderStart()
            ladderAttempts = 0
            val keepExit = PowRegions.egressRegion(currentSettings.exitCountryCode) != null
            if (!connectPsiphon(keepExit, retune = true)) {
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

    companion object {
        /** Session SOCKS (Psiphon) in TUN mode. */
        internal const val SOCKS_PORT = 1819
        /** TUN relay SOCKS, forwarded to the session SOCKS. */
        internal const val TUN_SOCKS_PORT = 1818
        /** Official Aether WARP carrier SOCKS; Psiphon dials through it. */
        internal const val CHAIN_SOCKS_PORT = 1820
        private const val CONNECT_GRACE_MS = 8_000L
        private const val HEALTH_RX_FLOW_BYTES = 8_192L
        private const val STANDBY_TARGET = 5
        private const val STANDBY_BASE_PORT = 1831
        private const val STANDBY_PSIPHON_BASE_PORT = 1841
        private const val STANDBY_STAGGER_MS = 15_000L
        // The H2 setup timeout is 10s; leave room for handing off to SOCKS.
        private const val MASQUE_H2_PEER_STARTUP_MS = 12_000L
        private const val MASQUE_PATH_RECOVERY_MS = 45_000L
        private const val INNER_CONNECT_TIMEOUT_MS = 8 * 60_000L
        private const val INNER_RETUNE_TIMEOUT_MS = 20_000L
        private const val MAX_CRASH_RECOVERS = 4
        // Gateway speed gate caps: an invalid measurement retries
        // the same gateway at most this many times before the
        // gateway is rejected. Best-speed measures at most 3 pool
        // gateways (2 silent) and never rescans for a replacement;
        // its one scan uses the chosen mode's own budget.
        private const val GATEWAY_SPEED_MEASURE_TRIES = 3
        private const val GATEWAY_SPEED_PIN_BUDGET_MS = 30_000L
        // Balanced pool scan budget: the scan stops at 10 accepted
        // or ~45s with a non-empty pool; this caps the empty-pool
        // case so it cannot hang like a full thorough scan.
        private const val BALANCED_POOL_SCAN_BUDGET_MS = 75_000L
        // Turbo Best-speed rescans: bounded cycles so repeated
        // rejected gateways cannot loop forever.
        private const val MAX_TURBO_RESCAN_CYCLES = 5
        // Best-speed turbo: distinct gateways tried before giving
        // up (rechecks of rejected gateways are separate, below).
        private const val BEST_TURBO_MAX_DISTINCT = 6
        private const val MAX_GATEWAY_RECHECKS = 3
        // Fast mode: background candidate search on a second core.
        // Balanced-style pool scan (stops at 10 accepted or ~45s);
        // this budget only caps the empty-pool/provisioning case.
        // At most this many measured candidates and at most one
        // switch per session.
        private const val CANDIDATE_SOCKS_PORT = 1825
        private const val FAST_RANK_SCAN_BUDGET_MS = 90_000L
        // Live Psiphon trouble that abandons the background search:
        // 3 port-forward failures, or one keepalive timeout (=3).
        private const val FAST_RANK_TROUBLE_LIMIT = 3
        private const val FAST_RANK_MAX_CANDIDATES = 3
        private const val FAST_RANK_MAX_SWITCHES = 1
        private const val FAST_RANK_START_DELAY_MS = 5_000L
        // Bounded Fast switch/rollback: a pinned retune that has
        // not connected in this window is abandoned for rollback
        // instead of hanging disconnected (Heydar 25 Dec).
        private const val FAST_RANK_SWITCH_BUDGET_MS = 75_000L
        private const val FAST_RANK_REBUILD_BUDGET_MS = 120_000L
        private const val FAST_RANK_ROLLBACK_WINDOW_MS = 15_000L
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
