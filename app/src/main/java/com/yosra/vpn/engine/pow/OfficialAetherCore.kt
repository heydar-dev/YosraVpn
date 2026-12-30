// YosraVpn EoW.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// The Aether core itself is a separate, unmodified upstream program run as a
// child process; no Aether source is included in this file.

package com.yosra.vpn.engine.pow

import android.content.Context
import android.os.Build
import android.os.Process as AndroidProcess
import android.os.SystemClock
import com.yosra.vpn.logging.AppLogRepository
import com.yosra.vpn.logging.LogSource
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Runs the official, unmodified Aether core (`libaether.so`) as a child
 * process and exposes its MASQUE/WARP SOCKS listener on
 * [PowCoreConfig.CHAIN_SOCKS_PORT] (127.0.0.1:1820) — exactly where the old
 * in-process native core listened, so Psiphon (`UpstreamProxyURL`), the
 * WARP-only TUN leg and the Xray chained exit keep dialling the same port.
 *
 * The method names deliberately mirror the [the old in-process core] calls the coordinator
 * already makes ([isRunning], [isReady], [lastError], [lastLog]) so the
 * coordinator swap stays small. Unlike [the old in-process core] there is no JNI, no
 * prepare step and no VpnService attach: the child shares this app's uid and
 * the app package is disallowed from its own TUN, so its sockets never enter
 * the tunnel and need no protect() fd passing.
 *
 * Carrier policy: Auto tries MASQUE HTTP/3 first and, only in Auto, falls
 * back to a fresh `--h2` process when H3 does not prove it carries data
 * within the attempt budget. A manual H2/H3 pin is a single attempt and is
 * never flipped here.
 */
class OfficialAetherCore(
    context: Context,
    /**
     * SOCKS listener port. The main leg uses
     * [PowCoreConfig.CHAIN_SOCKS_PORT]; the Fast-ranking background
     * search runs a second, independent instance on its own port and
     * work directory so the live connection is never disturbed while
     * candidates are scanned and measured.
     */
    private val socksPort: Int = PowCoreConfig.CHAIN_SOCKS_PORT,
    private val workDirName: String = WORK_DIR_NAME,
) {

    private val appContext = context.applicationContext

    /**
     * Concise one-language connection step; detail stays in the raw log.
     * Per-candidate scan steps ("Scan <ip:port> accepted/rejected") go
     * through [PowStatusStore.scan] so every scanned address stays as
     * its own step instead of replacing the previous one.
     */
    var onStep: (text: String, failed: Boolean) -> Unit = { text, failed ->
        if (text.startsWith("Gateway scan progress")) {
            PowStatusStore.progress(text)
        } else if (text.startsWith("Scan ")) {
            PowStatusStore.scan(text, text.substringAfterLast(' '))
        } else {
            PowStatusStore.note(text, failed)
        }
    }

    /** Every raw core line, unmapped. */
    var onRawLog: (line: String) -> Unit = { line ->
        AppLogRepository.debug(LogSource.POW, "Aether: ${line.take(500)}")
    }

    /**
     * The core process ended on its own (not via [stop]/[signalStop]).
     * [label] is the same outer label the coordinator logs today, e.g.
     * "MASQUE". Called from the log-reader thread.
     */
    var onProcessDied: ((label: String) -> Unit)? = null

    private val lifecycle = Mutex()
    private val generation = AtomicInteger(0)
    private val stopping = AtomicBoolean(false)
    private val ready = AtomicBoolean(false)

    @Volatile private var process: Process? = null
    @Volatile private var logThread: Thread? = null
    @Volatile private var lastStep: String = ""

    // Live scan counters for the progress step: total candidates
    // from the core's scan-started line, outcomes as they arrive.
    @Volatile private var scanTotal: Int = 0
    @Volatile private var scanDone: Int = 0
    @Volatile private var scanAccepted: Int = 0
    private val scanSeen = mutableSetOf<String>()

    // Accepted gateways of the current attempt's scan, with probe
    // RTT when the core log carries it. Best-speed ranking consumes
    // exactly this pool (selected first, then best RTT) instead of
    // rescanning for a replacement.
    private val scanPool = mutableMapOf<String, Long?>()
    // Cached gateways the core reported dead this attempt; the
    // coordinator excludes them for the rest of the connection try.
    private val deadCachedGateways = mutableSetOf<String>()
    @Volatile private var scanStartedAttempt: Boolean = false
    @Volatile private var cachedTryingAttempt: Boolean = false
    @Volatile private var cachedTryingStartedAtMs: Long = 0L
    // When the core started verifying the cached gateway it is on
    // now (reset per cached gateway, so each gets a fair window),
    // and whether a cached gateway already answered / the tunnel
    // is validating — then the dead-cache budget must never kill
    // it (run-111 log: cached gateway answered, connect-ip 200,
    // and the 6s budget still restarted the core).
    @Volatile private var cachedCurrentStartedAtMs: Long = 0L
    @Volatile private var cachedAnsweringAttempt: Boolean = false
    @Volatile private var scanStartedAtMs: Long = 0L
    @Volatile private var lastAcceptedAtMs: Long = 0L
    @Volatile private var noUsableScanCount: Int = 0
    // Core said the host has no IPv6 route during this attempt:
    // awaitReady fails at once so start() can restart on IPv4
    // instead of riding the core's 2s rescanning loop (run-110
    // log: ~66s of it in turbo, ~28s in balanced).
    @Volatile private var noIpv6RouteSeen: Boolean = false
    @Volatile private var activeIpFamily: String = ""
    @Volatile private var weakProfile: PowWeakLink.Profile = PowWeakLink.profile(false)

    /** "h3" / "h2" while a MASQUE attempt is live, "" otherwise. */
    @Volatile var activeCarrier: String = ""
        private set

    /** Last gateway the core reported selecting, e.g. "162.159.198.2:443". */
    @Volatile var selectedGateway: String? = null
        private set

    /** Last WARP exit location the core reported, e.g. "DE". */
    @Volatile var exitLocation: String? = null
        private set

    @Volatile private var lastErrorLine: String = ""
    @Volatile private var lastLogLine: String = ""

    val binaryFile: File
        get() = File(appContext.applicationInfo.nativeLibraryDir, BINARY_NAME)

    /** Null when EoW can run here; otherwise the clear, user-facing reason. */
    fun availabilityError(): String? =
        sdkAvailabilityError(Build.VERSION.SDK_INT)
            ?: if (binaryFile.isFile && binaryFile.length() > 0L) {
                null
            } else {
                "EoW core ($BINARY_NAME) is not packaged for this device"
            }

    val available: Boolean get() = availabilityError() == null

    val unavailableReason: String get() = availabilityError().orEmpty()

    fun isRunning(): Boolean = process?.let(::isAlive) == true

    /**
     * True only after the SOCKS greeting answered and a real HTTP round
     * trip passed through the tunnel.
     * Cleared on stop and on process death.
     */
    fun isReady(): Boolean = ready.get() && isRunning()

    fun lastError(): String = lastErrorLine

    fun lastLog(): String = lastLogLine

    /**
     * The Fast-ranking candidate core must run with its OWN WARP
     * identity, never a copy of the live leg's: two cores sharing
     * one device identity compete for the same Cloudflare session
     * (run-111 log: both cores logged the same device id while the
     * live Psiphon tunnel accumulated port-forward failures).
     * Earlier builds seeded the candidate identity from the main
     * leg; if this instance's identity file is still byte-identical
     * to the source instance's, delete it so the core provisions
     * its own on next start. A different existing identity is this
     * instance's own and is kept. Provisioning happens inside the
     * background candidate start, off the live path; if it cannot
     * provision, that search fails with a logged reason instead of
     * sharing the live identity.
     */
    fun discardSharedIdentityFrom(sourceWorkDirName: String): Boolean {
        if (sourceWorkDirName == workDirName) return false
        val sourceDir = File(appContext.filesDir, sourceWorkDirName)
        val targetDir = workDir()
        var discarded = false
        for (name in listOf(MASQUE_CONFIG_FILE, GOOL_CONFIG_FILE)) {
            val source = File(sourceDir, name)
            val target = File(targetDir, name)
            if (!source.isFile || !target.isFile ||
                source.length() == 0L ||
                source.length() != target.length()
            ) {
                continue
            }
            val identical = runCatching {
                source.readBytes().contentEquals(target.readBytes())
            }.getOrDefault(false)
            if (identical && target.delete()) discarded = true
        }
        if (discarded) {
            AppLogRepository.info(
                LogSource.POW,
                "Candidate core had a copy of the main leg WARP " +
                    "identity; removed it so the candidate provisions " +
                    "its own identity (live leg untouched)",
            )
        }
        return discarded
    }

    /** One gateway the scan accepted, with its probe RTT if logged. */
    data class ScanCandidate(
        val gateway: String,
        val rttMs: Long?,
    )

    data class Ready(
        /** Coordinator outer label: always "MASQUE". */
        val label: String,
        /** "h3" / "h2". */
        val carrier: String,
        val gateway: String?,
        val exitLocation: String?,
        val elapsedMs: Long,
        /**
         * Every gateway this attempt's scan accepted, best RTT
         * first (unknown RTT last). Empty when no scan ran (cached
         * gateway or peer pin): Best-speed then has no pool yet.
         */
        val scanCandidates: List<ScanCandidate> = emptyList(),
        /** True when a scan actually ran in this attempt. */
        val scanned: Boolean = false,
        /** True when the core tried a cached/saved gateway first. */
        val cachedGateway: Boolean = false,
        /**
         * Balanced pool scan only: the core was stopped early with
         * a candidate pool and no tunnel is up yet; the coordinator
         * pins pool members one by one. [gateway] is the best-RTT
         * pool member, not a connected gateway.
         */
        val poolOnly: Boolean = false,
        /** Why the balanced pool scan stopped, e.g. "10 accepted". */
        val poolStopReason: String = "",
        /** Cached gateways reported dead during this attempt. */
        val rejectedGateways: List<String> = emptyList(),
        /** IP family actually passed to the core ("v4"/"v6"/"both"). */
        val ipFamily: String = "",
    )

    enum class FailureKind {
        UNSUPPORTED_ANDROID, MISSING_BINARY, EXITED, TIMEOUT, NO_DATA,
        /** Cached gateways ate their whole budget; restart with a fresh scan. */
        CACHED_TIMEOUT,
        /** Core reported no IPv6 route; restart this carrier on IPv4. */
        NO_IPV6_ROUTE,
    }

    class Failure(
        val kind: FailureKind,
        message: String,
    ) : Exception(message)

    /**
     * Starts the core and waits until it proves it carries data.
     *
     * [attemptTimeoutMs] is the budget for one carrier attempt; Auto may
     * spend it twice (H3, then H2). The default follows the existing scan
     * budgets ([PowCoreConfig.outerBudgetMs]). Throws [Failure] with a clear
     * reason, or [CancellationException] after killing the child.
     *
     * [balancedPoolScan] is the balanced choice in any ranking
     * mode: the core's own balanced scan caps H3 at 2 accepted
     * gateways, too small a pool to measure from, so a thorough
     * core scan runs instead and the app stops it as soon as
     * [BALANCED_POOL_TARGET] gateways are accepted or about
     * [BALANCED_POOL_SCAN_MS] of scanning passed (pool non-empty),
     * returning a pool-only [Ready] for the coordinator to pin.
     * Real verification is the app layer's TLS check (plus the
     * speed gate in Best speed), so no scan mode is overridden.
     */
    /**
     * Opener ladder for Auto (Heydar 25 Dec, MCI evidence): the
     * core's own `--opener auto` tries stun+quic-v2 first and
     * quic-v2-only as alternate — pure STUN is never tried, and on
     * Hamrah Aval that never connects while Always STUN works.
     * App-level Auto is a real fallback ladder instead: pure STUN
     * first, then core auto, then off, each bounded by the attempt
     * budget and shown in steps. Always/manual modes pass through
     * unchanged (Always means always, no no-STUN fallback).
     */
    suspend fun start(
        settings: PowEngineSettings,
        attemptTimeoutMs: Long = defaultAttemptTimeoutMs(settings),
        quickReconnect: Boolean = true,
        peerGateway: String? = null,
        handshakeViaUrl: String? = null,
        balancedPoolScan: Boolean = false,
    ): Ready {
        val validated = settings.validated()
        if (validated.masqueOpenerMode != PowEngineSettings.OPENER_AUTO ||
            validated.carrierChoice == PowCoreConfig.CHOICE_MASQUE_H2
        ) {
            return startInternal(
                settings, attemptTimeoutMs, quickReconnect,
                peerGateway, handshakeViaUrl, balancedPoolScan,
            )
        }
        var lastFailure: Failure? = null
        for (opener in listOf(
            PowEngineSettings.OPENER_STUN,
            PowEngineSettings.OPENER_AUTO,
            PowEngineSettings.OPENER_OFF,
        )) {
            onStep("STUN opener auto: trying $opener", false)
            AppLogRepository.info(
                LogSource.POW,
                "STUN opener auto ladder: attempt opener=$opener",
            )
            try {
                return startInternal(
                    validated.copy(masqueOpenerMode = opener),
                    attemptTimeoutMs, quickReconnect,
                    peerGateway, handshakeViaUrl, balancedPoolScan,
                )
            } catch (failure: Failure) {
                lastFailure = failure
                onStep(
                    "STUN opener $opener did not connect; trying next opener",
                    true,
                )
            }
        }
        throw lastFailure ?: Failure(FailureKind.NO_DATA, "STUN opener auto failed")
    }

    private suspend fun startInternal(
        settings: PowEngineSettings,
        attemptTimeoutMs: Long = defaultAttemptTimeoutMs(settings),
        quickReconnect: Boolean = true,
        peerGateway: String? = null,
        handshakeViaUrl: String? = null,
        balancedPoolScan: Boolean = false,
    ): Ready = lifecycle.withLock {
        withContext<Ready>(Dispatchers.IO) {
            val startedAtMs = SystemClock.elapsedRealtime()
            val validated = settings.validated()
            weakProfile = PowWeakLink.detect(appContext, validated)
            if (weakProfile.weak) {
                AppLogRepository.info(
                    LogSource.POW,
                    "Weak-link mode active (${weakProfile.reason}): pool target " +
                        "${weakProfile.poolTarget}, cached budget " +
                        "${weakProfile.cachedBudgetMs / 1000}s/${weakProfile.cachedTotalMs / 1000}s, " +
                        "data proof ${weakProfile.dataProofMs / 1000}s, thorough scan runs balanced",
                )
            }
            availabilityError()?.let { reason ->
                val kind = if (Build.VERSION.SDK_INT < MIN_SDK) {
                    FailureKind.UNSUPPORTED_ANDROID
                } else {
                    FailureKind.MISSING_BINARY
                }
                onStep(reason, true)
                throw Failure(kind, reason)
            }
            // A chosen handshake country must never silently degrade to
            // plain WARP: without the helper's SOCKS URL there is no start.
            if (validated.handshakeActive && handshakeViaUrl.isNullOrBlank()) {
                val reason = "Foreign WARP exit needs the handshake helper; not started"
                onStep(reason, true)
                throw Failure(FailureKind.NO_DATA, reason)
            }
            check(binaryFile.canExecute() || binaryFile.setExecutable(true, false)) {
                "EoW core ($BINARY_NAME) is not executable"
            }
            stopProcessLocked()
            reapLeftovers(exceptPid = null)
            val protocol = protocolFor(validated)
            // Effective IP family vs the real network, checked on
            // every start (first connect, rescan, pool pin, Fast
            // background candidate, gool, handshake): a stored v6
            // (or both) on a network with no global IPv6 address
            // and no default IPv6 route makes the core scan
            // nothing and loop "no IPv6 route / rescanning" every
            // 2s for the whole budget (run-110 log). Downgrade
            // only the effective family to IPv4; the stored user
            // choice is untouched and applies again wherever IPv6
            // really exists. UNKNOWN keeps the choice (transient
            // sampling must not override a manual pin); the core's
            // own no-route line below is the reactive backstop.
            var effectiveSettings = validated
            val requestedIp = ipFlag(validated, protocol)
            // Only a family that asks for IPv6 needs the check;
            // IPv4 starts (the common case) pay no sampling delay.
            val ipv6Snapshot = if (requestedIp == "v4") {
                null
            } else {
                NetworkIpv6.snapshotStable(appContext) { line ->
                    AppLogRepository.info(LogSource.POW, line)
                }.snapshot
            }
            val effectiveIp = ipv6Snapshot?.let {
                effectiveIpFamily(requestedIp, it.state)
            } ?: requestedIp
            if (effectiveIp != requestedIp) {
                effectiveSettings = validated.copy(
                    masqueIpVersion = effectiveIp,
                ).validated()
                AppLogRepository.warning(
                    LogSource.POW,
                    "IPv6 unavailable on this network " +
                        "(${ipv6Snapshot?.detail()}); requested ip=$requestedIp, " +
                        "scanning with IPv4 instead (stored choice kept)",
                )
                onStep(
                    "IPv6 unavailable on this network; scanning with IPv4",
                    false,
                )
            }
            var lastFailure: Failure? = null
            // Cached ring family: the core verifies its remembered
            // gateways even when they are IPv4 and this scan is
            // IPv6-only (24 Dec log: ~10s of IPv4 cache checks on
            // every IPv6 attempt). The app cannot see the ring, so
            // an IPv6-only scan skips the cached phase entirely;
            // the IPv4 fallback below re-enables it, where the
            // remembered IPv4 gateways match the scan family.
            var quickReconnectForAttempt = quickReconnect &&
                !(effectiveIp == "v6" && peerGateway == null)
            if (quickReconnect && !quickReconnectForAttempt) {
                AppLogRepository.info(
                    LogSource.POW,
                    "Saved gateways skipped: cached ring does not match " +
                        "the IPv6 scan family",
                )
            }
            var ipv6FallbackUsed = false
            familyLoop@ while (true) {
            val attempts = carrierAttempts(effectiveSettings)
            var cachedRestartUsed = false
            var ipv6RestartUsed = false
            var cachedWasTried = false
            var preservedDeadCachedGateways: List<String> = emptyList()
            for ((index, carrier) in attempts.withIndex()) {
                // A stop signal during the H3 attempt must not let the Auto
                // fallback launch a fresh H2 process behind the teardown.
                if (index > 0 && stopping.get()) throw CancellationException("Session stopped")
                val attemptLabel = labelFor(protocol, carrier)
                while (true) {
                try {
                    val child = launchProcess(
                        effectiveSettings, protocol, carrier, quickReconnectForAttempt,
                        peerGateway, handshakeViaUrl, balancedPoolScan,
                    )
                    val poolStopReason = awaitReady(
                        child, attemptTimeoutMs, attemptLabel, balancedPoolScan,
                        cachedBudgetApplies =
                            quickReconnectForAttempt && peerGateway == null,
                    )
                    if (poolStopReason != null) {
                        // Balanced pool scan stopped early by design:
                        // no tunnel yet, the coordinator pins pool
                        // members from here. Stop the core cleanly
                        // before returning the pool.
                        val pool = capBalancedPool(scanPoolSnapshot(), weakProfile)
                        val wasCached = cachedWasTried || cachedTryingAttempt
                        stopProcessLocked()
                        AppLogRepository.info(
                            LogSource.POW,
                            "Balanced pool scan stopped: $poolStopReason; " +
                                "pool=${pool.joinToString(",") { it.gateway }}",
                        )
                        return@withContext Ready(
                            label = PowCoreConfig.outerLabel(protocol.coreName),
                            carrier = carrier?.flagValue.orEmpty(),
                            gateway = pool.firstOrNull()?.gateway,
                            exitLocation = null,
                            elapsedMs = SystemClock.elapsedRealtime() - startedAtMs,
                            scanCandidates = pool,
                            scanned = true,
                            cachedGateway = wasCached,
                            poolOnly = true,
                            poolStopReason = poolStopReason,
                            rejectedGateways = (
                                preservedDeadCachedGateways +
                                    synchronized(deadCachedGateways) {
                                        deadCachedGateways.toList()
                                    }
                                ).distinct(),
                            ipFamily = ipFlag(effectiveSettings, protocol),
                        )
                    }
                    ready.set(true)
                    onStep("$attemptLabel ready", false)
                    AppLogRepository.success(
                        LogSource.POW,
                        "Official Aether core ready: $attemptLabel" +
                            (selectedGateway?.let { " gateway=$it" } ?: "") +
                            (exitLocation?.let { " exit=$it" } ?: "") +
                            " socks=127.0.0.1:$socksPort",
                    )
                    return@withContext Ready(
                        label = PowCoreConfig.outerLabel(protocol.coreName),
                        carrier = carrier?.flagValue.orEmpty(),
                        gateway = selectedGateway,
                        exitLocation = exitLocation,
                        elapsedMs = SystemClock.elapsedRealtime() - startedAtMs,
                        scanCandidates = scanPoolSnapshot(),
                        scanned = scanStartedAttempt,
                        cachedGateway = cachedWasTried || cachedTryingAttempt,
                        rejectedGateways = (
                            preservedDeadCachedGateways +
                                synchronized(deadCachedGateways) {
                                    deadCachedGateways.toList()
                                }
                            ).distinct(),
                        ipFamily = ipFlag(effectiveSettings, protocol),
                    )
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) { stopProcessLocked() }
                    throw cancelled
                } catch (failure: Failure) {
                    if (failure.kind == FailureKind.NO_IPV6_ROUTE &&
                        peerGateway == null && !ipv6RestartUsed &&
                        !stopping.get()
                    ) {
                        // The network lost (or never had) its IPv6
                        // route after the pre-check: restart this
                        // same carrier at once on IPv4 with a fresh
                        // scan, never ride the core's rescanning
                        // loop to the budget end.
                        ipv6RestartUsed = true
                        stopProcessLocked()
                        effectiveSettings = effectiveSettings.copy(
                            masqueIpVersion = "v4",
                        ).validated()
                        quickReconnectForAttempt = false
                        AppLogRepository.warning(
                            LogSource.POW,
                            "Core reported no IPv6 route; restarting " +
                                "$attemptLabel with IPv4 fresh scan",
                        )
                        onStep(
                            "IPv6 unavailable on this network; scanning with IPv4",
                            false,
                        )
                        continue
                    }
                    if ((failure.kind == FailureKind.CACHED_TIMEOUT ||
                        (failure.kind == FailureKind.NO_DATA &&
                            cachedTryingAttempt && !scanStartedAttempt)) &&
                        quickReconnectForAttempt && peerGateway == null &&
                        !cachedRestartUsed && !stopping.get()
                    ) {
                        // The core verifies its cached ring serially
                        // (5s each, up to 8). Do not let dead cache
                        // eat the start: restart this same carrier
                        // once with a fresh scan instead. Dead cached
                        // gateways stay rejected for this try.
                        cachedRestartUsed = true
                        cachedWasTried = true
                        preservedDeadCachedGateways =
                            synchronized(deadCachedGateways) {
                                deadCachedGateways.toList()
                            }
                        stopProcessLocked()
                        quickReconnectForAttempt = false
                        AppLogRepository.warning(
                            LogSource.POW,
                            "Cached gateway evicted (no data/timeout); " +
                                "restarting $attemptLabel with a fresh scan " +
                                "(no cached gateways)",
                        )
                        onStep(
                            "Saved gateways did not answer; scanning fresh",
                            false,
                        )
                        continue
                    }
                    lastFailure = failure
                    stopProcessLocked()
                    val hasFallback = index < attempts.lastIndex
                    AppLogRepository.warning(
                        LogSource.POW,
                        "Official Aether core $attemptLabel failed: ${failure.message}" +
                            if (hasFallback) "; trying HTTP/2" else "",
                    )
                    if (hasFallback) {
                        // Auto only: attempts has a second entry solely for
                        // the Auto carrier choice, never for a manual pin.
                        onStep("MASQUE HTTP/3 did not carry data, trying HTTP/2", false)
                    }
                    break
                }
                }
            }
            if (shouldFallbackToIpv4(
                    ipFlag(effectiveSettings, protocol),
                    peerGateway == null,
                    ipv6FallbackUsed,
                ) && !stopping.get()
            ) {
                // IPv6 route exists on paper but no IPv6 gateway
                // answered on either carrier (24 Dec Wi-Fi log:
                // H3 and H2 IPv6 scans empty, repeatedly). Fall
                // back to an IPv4 scan in this same attempt; the
                // stored IPv6 choice is kept for networks where
                // IPv6 gateways answer. Cached IPv4 gateways match
                // again, so quick-reconnect is restored.
                ipv6FallbackUsed = true
                effectiveSettings = effectiveSettings.copy(
                    masqueIpVersion = "v4",
                ).validated()
                quickReconnectForAttempt = quickReconnect
                cachedRestartUsed = false
                cachedWasTried = false
                AppLogRepository.warning(
                    LogSource.POW,
                    "IPv6 scan found no usable gateway; falling back " +
                        "to IPv4 scan in this attempt (stored choice kept)",
                )
                onStep(
                    "IPv6 scan found no gateway; scanning with IPv4",
                    false,
                )
                continue@familyLoop
            }
            throw lastFailure ?: Failure(FailureKind.TIMEOUT, "WARP did not come up")
            }
            @Suppress("UNREACHABLE_CODE")
            throw Failure(FailureKind.TIMEOUT, "WARP did not come up")
        }
    }

    /**
     * Non-blocking stop signal for `signalStop()` paths: asks the child to
     * end now so polling loops unwind; [stop] does the clean wait.
     */
    fun signalStop() {
        stopping.set(true)
        ready.set(false)
        generation.incrementAndGet()
        runCatching { process?.destroy() }
    }

    /** Clean stop: destroy, wait 2s, destroyForcibly, wait 2s, reap leftovers. */
    suspend fun stop(): Boolean = lifecycle.withLock {
        withContext(Dispatchers.IO + NonCancellable) { stopProcessLocked() }
    }

    /** Same as [stop] for callers already on a background thread. */
    fun stopBlocking(): Boolean {
        // lifecycle is only contended by start/stop; a blocking caller here
        // is the coordinator's IO teardown, which must not deadlock behind a
        // start that signalStop() has already asked to unwind.
        return stopProcessLocked()
    }

    // ------------------------------------------------------------------ run

    private fun launchProcess(
        settings: PowEngineSettings,
        protocol: Protocol,
        carrier: Carrier?,
        quickReconnect: Boolean = true,
        peerGateway: String? = null,
        handshakeViaUrl: String? = null,
        balancedPoolScan: Boolean = false,
    ): Process {
        val workDir = workDir().apply { mkdirs() }
        val tmpDir = File(workDir, "tmp").apply { mkdirs() }
        val configFile = File(workDir, CONFIG_FILE)
        val arguments = buildArguments(
            binaryPath = binaryFile.absolutePath,
            configPath = configFile.absolutePath,
            settings = settings,
            protocol = protocol,
            carrier = carrier,
            quickReconnect = quickReconnect,
            peerGateway = peerGateway,
            handshakeViaUrl = handshakeViaUrl,
            socksPort = socksPort,
            balancedPoolScan = balancedPoolScan,
            weak = weakProfile.weak,
        )
        AppLogRepository.info(
            LogSource.POW,
            "Starting official Aether core: ${arguments.drop(1).joinToString(" ")}",
        )
        stopping.set(false)
        ready.set(false)
        activeCarrier = carrier?.flagValue.orEmpty()
        selectedGateway = null
        exitLocation = null
        lastErrorLine = ""
        synchronized(scanPool) { scanPool.clear() }
        synchronized(deadCachedGateways) { deadCachedGateways.clear() }
        scanStartedAttempt = false
        cachedTryingAttempt = false
        cachedTryingStartedAtMs = 0L
        cachedCurrentStartedAtMs = 0L
        cachedAnsweringAttempt = false
        scanStartedAtMs = 0L
        lastAcceptedAtMs = 0L
        noUsableScanCount = 0
        noIpv6RouteSeen = false
        activeIpFamily = ipFlag(settings, protocol)
        val builder = ProcessBuilder(arguments)
            .directory(workDir)
            .redirectErrorStream(true)
        builder.environment().apply {
            put("HOME", workDir.absolutePath)
            put("TMPDIR", tmpDir.absolutePath)
            put("LD_LIBRARY_PATH", appContext.applicationInfo.nativeLibraryDir)
            // Lets a later app process recognise (and reap) a core whose
            // owner died; the core itself ignores unknown variables.
            put(OWNER_ENV, AndroidProcess.myPid().toString())
            // Identity/config locations for the core to manage itself; no
            // key material is created or read by this layer.
            // Rejected scan probes are trace-only in the core; raise
            // only the prober modules to trace so every scanned
            // address can be shown in the steps, without flooding
            // the raw log with the rest of the core's trace output.
            put("RUST_LOG", "info,aether::prober=trace,aether::wg_prober=trace")
            put("AETHER_CONFIG", configFile.absolutePath)
            put("AETHER_MASQUE_CONFIG", File(workDir, MASQUE_CONFIG_FILE).absolutePath)
            certificateDirectories()?.let { put("SSL_CERT_DIR", it) }
        }
        val child = builder.start()
        process = child
        // The core never reads stdin; closing it keeps a stray prompt from
        // holding the session and gives it EOF if it ever asks.
        runCatching { child.outputStream.close() }
        val gen = generation.incrementAndGet()
        val label = PowCoreConfig.outerLabel(protocol.coreName)
        logThread = Thread({ pumpLog(child, gen, label) }, "yosra-aether-log").apply {
            isDaemon = true
            start()
        }
        return child
    }

    private fun pumpLog(child: Process, gen: Int, label: String) {
        runCatching {
            child.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { raw -> handleLogLine(raw, gen) }
            }
        }
        val exitCode = runCatching { child.waitFor() }.getOrNull()
        if (gen != generation.get()) return
        ready.set(false)
        if (process === child) process = null
        activeCarrier = ""
        if (!stopping.get()) {
            val reason = lastErrorLine.ifBlank { "exit ${exitCode ?: "?"}" }
            AppLogRepository.warning(LogSource.POW, "Official Aether core $label ended: $reason")
            onProcessDied?.invoke(label)
        }
    }

    private fun handleLogLine(raw: String, gen: Int) {
        val line = raw.trim()
        if (line.isEmpty() || gen != generation.get()) return
        lastLogLine = line
        val message = logMessage(line)
        // Rejected-probe trace lines become scan steps; writing all
        // of them to the raw log too would flood it on a thorough
        // scan, so the step list is their record.
        if (!isProbeTraceLine(message)) onRawLog(line)
        trackScanPool(message)
        gatewayOf(message)?.let { selectedGateway = it }
        exitLocationOf(message)?.let { exitLocation = it }
        if (isErrorLine(message)) lastErrorLine = message.take(300)
        if (isNoIpv6RouteLine(message)) noIpv6RouteSeen = true
        if ("no usable" in message.lowercase() && "gateway found" in message.lowercase()) {
            noUsableScanCount++
        }
        val step = stepForLogLine(message)
        if (step != null && step.text != lastStep) {
            lastStep = step.text
            onStep(step.text, step.failed)
        }
        trackScanProgress(message, step)
    }

    /**
     * Collects this attempt's accepted scan gateways (the pool
     * every ranking mode consumes from, no rescan) and whether a
     * scan or only a cached gateway ran.
     */
    private fun trackScanPool(message: String) {
        val lower = message.lowercase()
        if ("scan" in lower && ("candidates" in lower || "mode" in lower)) {
            if (!scanStartedAttempt) {
                scanStartedAtMs = SystemClock.elapsedRealtime()
            }
            scanStartedAttempt = true
        }
        if (CACHED_GATEWAY_REGEX.containsMatchIn(message)) {
            val nowMs = SystemClock.elapsedRealtime()
            if (!cachedTryingAttempt) {
                cachedTryingStartedAtMs = nowMs
            }
            // Each cached gateway gets its own fair window from
            // when the core starts verifying it; the bounded total
            // in awaitReady still caps the whole cached ring.
            cachedCurrentStartedAtMs = nowMs
            cachedTryingAttempt = true
        }
        if (cachedTryingAttempt && isCachedAnsweringLine(message)) {
            // The cached gateway answered / the tunnel is
            // validating: the dead-cache budget is cancelled for
            // this attempt and must never kill this gateway.
            if (!cachedAnsweringAttempt) {
                AppLogRepository.info(
                    LogSource.POW,
                    "Cached gateway answered; dead-cache budget " +
                        "cancelled for this attempt",
                )
            }
            cachedAnsweringAttempt = true
        }
        CACHED_DEAD_REGEX.find(message)?.let { match ->
            synchronized(deadCachedGateways) {
                deadCachedGateways += match.groupValues[1].trimEnd(',', ';')
            }
        }
        val candidate = scanCandidateOf(message)
            // The selected gateway belongs to the pool when a scan
            // ran, even if its candidate line shape ever changes.
            ?: gatewayOf(message)
                ?.takeIf { scanStartedAttempt }
                ?.let { ScanCandidate(it, parseRttMs(message)) }
            ?: return
        synchronized(scanPool) {
            val known = scanPool[candidate.gateway]
            if (known == null && candidate.gateway !in scanPool) {
                lastAcceptedAtMs = SystemClock.elapsedRealtime()
            }
            scanPool[candidate.gateway] = when {
                known == null -> candidate.rttMs
                candidate.rttMs == null -> known
                else -> minOf(known, candidate.rttMs)
            }
        }
    }

    /** Pool snapshot, best RTT first; unknown RTT keeps log order last. */
    private fun scanPoolSnapshot(): List<ScanCandidate> =
        synchronized(scanPool) {
            scanPool.entries
                .map { (gateway, rttMs) -> ScanCandidate(gateway, rttMs) }
                .sortedWith(compareBy(nullsLast()) { it.rttMs })
        }

    /**
     * Counts candidate outcomes as the core reports them and emits
     * an in-place progress step, so a thorough scan visibly moves
     * candidate by candidate instead of looking stopped.
     */
    private fun trackScanProgress(message: String, step: Step?) {
        if (step != null && step.text.startsWith("Gateway scan started")) {
            scanTotal = CANDIDATES_REGEX.find(message)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            scanDone = 0
            scanAccepted = 0
            synchronized(scanSeen) { scanSeen.clear() }
            if (scanTotal > 0) {
                onStep("Gateway scan progress 0/$scanTotal · 0 accepted", false)
            }
            return
        }
        if (step == null || !step.text.startsWith("Scan ")) return
        val address = step.text.removePrefix("Scan ").substringBefore(' ')
        val outcome = step.text.substringAfterLast(' ')
        if (outcome == "trying") return
        synchronized(scanSeen) {
            if (!scanSeen.add(address)) return
        }
        scanDone++
        if (outcome == "accepted") scanAccepted++
        if (scanTotal > 0) {
            onStep(
                "Gateway scan progress $scanDone/$scanTotal · $scanAccepted accepted",
                false,
            )
        }
    }

    /**
     * Waits for data proof; returns the balanced-pool stop reason
     * when the pool scan is stopped early, null on a normal ready.
     */
    private suspend fun awaitReady(
        child: Process,
        timeoutMs: Long,
        attemptLabel: String,
        balancedPoolScan: Boolean = false,
        cachedBudgetApplies: Boolean = false,
    ): String? {
        val deadlineMs = SystemClock.elapsedRealtime() + timeoutMs.coerceAtLeast(1_000L)
        var greetingAnswered = false
        var greetingSinceMs = 0L
        var exitSeenSinceMs = 0L
        while (true) {
            val remainingMs = deadlineMs - SystemClock.elapsedRealtime()
            if (remainingMs <= 0L) {
                throw Failure(
                    if (greetingAnswered) FailureKind.NO_DATA else FailureKind.TIMEOUT,
                    if (greetingAnswered) {
                        "$attemptLabel answered SOCKS but carried no data in ${timeoutMs / 1000}s"
                    } else {
                        "$attemptLabel did not come up in ${timeoutMs / 1000}s"
                    },
                )
            }
            if (!isAlive(child)) {
                throw Failure(
                    FailureKind.EXITED,
                    "$attemptLabel ended: ${lastErrorLine.ifBlank { "exit ${exitCodeOf(child)}" }}",
                )
            }
            if (noIpv6RouteSeen && activeIpFamily != "v4") {
                throw Failure(
                    FailureKind.NO_IPV6_ROUTE,
                    "$attemptLabel scan has no IPv6 route on this network",
                )
            }
            val nowMs = SystemClock.elapsedRealtime()
            if (exitLocation != null && exitSeenSinceMs == 0L) {
                exitSeenSinceMs = nowMs
            }
            if (cachedBudgetApplies && cachedTryingAttempt &&
                !cachedAnsweringAttempt &&
                !scanStartedAttempt && selectedGateway == null &&
                !greetingAnswered && cachedTryingStartedAtMs > 0L &&
                nowMs > minOf(
                    cachedTryingStartedAtMs + weakProfile.cachedTotalMs,
                    cachedCurrentStartedAtMs + weakProfile.cachedBudgetMs,
                )
            ) {
                // The core checks its cached ring one by one (5s
                // each, up to 8 = ~40s of dead cache in the worst
                // case; ~20s in the run-109 log). Each cached
                // gateway gets a fair 6s window from its own
                // verification start (the second one used to get
                // ~1s), bounded by a 12s total for the ring; past
                // it, start() restarts this carrier with a fresh
                // scan instead of verifying more cache. A gateway
                // that answered cancels this budget entirely
                // (cachedAnsweringAttempt), so it is never killed
                // mid-validation.
                throw Failure(
                    FailureKind.CACHED_TIMEOUT,
                    "$attemptLabel cached gateways did not answer in " +
                        "${weakProfile.cachedTotalMs / 1000}s",
                )
            }
            if (attemptLabel.contains("HTTP/2") && scanStartedAttempt &&
                !greetingAnswered && scanStartedAtMs > 0L &&
                nowMs - scanStartedAtMs > if (weakProfile.weak) 150_000L else 90_000L
            ) {
                throw Failure(
                    FailureKind.NO_DATA,
                    "$attemptLabel scan carried no data in 90s (bounded H2 check)",
                )
            }
            if (greetingAnswered && exitLocation == null &&
                nowMs - greetingSinceMs > weakProfile.dataProofMs
            ) {
                // Checked outside the greeting probe too: SOCKS may
                // answer once and then go silent, and the 8s cap
                // must still fire instead of the whole attempt
                // budget (the Fast candidate core burned 180s this
                // way in the run-109 log). Same cap, main leg and
                // background candidate alike.
                throw Failure(
                    FailureKind.NO_DATA,
                    "$attemptLabel answered SOCKS but carried no data " +
                        "in ${weakProfile.dataProofMs / 1000}s",
                )
            }
            if (!greetingAnswered && exitSeenSinceMs > 0L &&
                nowMs - exitSeenSinceMs > weakProfile.dataProofMs
            ) {
                // Exit report arrived (data proof) but the SOCKS
                // listener never answered its greeting: fail this
                // gateway in 8s, not after the full scan budget.
                throw Failure(
                    FailureKind.NO_DATA,
                    "$attemptLabel reported its WARP exit but SOCKS " +
                        "did not answer in ${weakProfile.dataProofMs / 1000}s",
                )
            }
            if (activeIpFamily == "v6" && noUsableScanCount >= 2 &&
                synchronized(scanPool) { scanPool.isEmpty() }
            ) {
                // Two full IPv6 scan cycles found nothing: fail
                // this carrier now so Auto tries the other carrier
                // and then the IPv4 fallback, instead of riding
                // the core's rescanning loop to the budget end.
                throw Failure(
                    FailureKind.NO_DATA,
                    "$attemptLabel IPv6 scan found no usable gateway",
                )
            }
            if (balancedPoolScan && scanStartedAttempt) {
                // App-layer balanced: stop the thorough core scan
                // once the pool is big enough or the scan window
                // passed, whichever first. An empty pool keeps
                // scanning until the attempt budget — there is
                // nothing to pin yet.
                val poolSize = synchronized(scanPool) { scanPool.size }
                val scanElapsedMs =
                    SystemClock.elapsedRealtime() - scanStartedAtMs
                val idleMs = if (lastAcceptedAtMs > 0L) {
                    SystemClock.elapsedRealtime() - lastAcceptedAtMs
                } else {
                    0L
                }
                balancedPoolStopReason(poolSize, scanElapsedMs, idleMs, weakProfile)
                    ?.let { return it }
                if (poolSize == 0 && scanElapsedMs >= BALANCED_POOL_EMPTY_MS) {
                    // Empty pool: do not ride the thorough core
                    // scan's internal rescans to a 120s budget
                    // (recovery log: repeated 120s cycles finding
                    // nothing). Fail this carrier so Auto falls
                    // back and recovery cycles stay bounded.
                    throw Failure(
                        FailureKind.NO_DATA,
                        "$attemptLabel balanced pool scan found no " +
                            "gateway in ${BALANCED_POOL_EMPTY_MS / 1000}s",
                    )
                }
            }
            if (socksGreetingAnswers(minOf(PROBE_TIMEOUT_MS, remainingMs).toInt())) {
                if (!greetingAnswered) {
                    greetingSinceMs = SystemClock.elapsedRealtime()
                    // Live step + log: the wait for data proof must
                    // never be silent (run-107 log stopped here).
                    onStep("Verifying WARP data path", false)
                    AppLogRepository.info(
                        LogSource.POW,
                        "Official Aether core $attemptLabel SOCKS answering; " +
                            "waiting for data proof (exit report or probe, " +
                            "max ${weakProfile.dataProofMs / 1000}s)",
                    )
                }
                greetingAnswered = true
                if (exitLocation == null &&
                    SystemClock.elapsedRealtime() - greetingSinceMs >
                    weakProfile.dataProofMs
                ) {
                    // SOCKS answers but no data proof arrived: fail
                    // this gateway clearly instead of silently
                    // waiting out the whole carrier budget (210s).
                    // The coordinator rejects it and moves to the
                    // next pool candidate / turbo rescan.
                    throw Failure(
                        FailureKind.NO_DATA,
                        "$attemptLabel answered SOCKS but carried no data " +
                            "in ${weakProfile.dataProofMs / 1000}s",
                    )
                }
                // The core reporting an exit location already proved
                // real data through the tunnel (its own trace lookup);
                // do not spend seconds re-proving it with an app probe
                // before the coordinator's TLS verification.
                if (exitLocation != null) return null
                // Same data-plane proof the coordinator already trusts for
                // the outer leg: a real HTTP round trip through the SOCKS.
                val probeTimeoutMs = minOf(DATA_PROBE_TIMEOUT_MS, remainingMs).toInt()
                if (probeTimeoutMs > 0 &&
                    PowPathProbe.measureMsLite(socksPort, probeTimeoutMs) > 0L
                ) {
                    return null
                }
            }
            delay(minOf(READY_POLL_MS, remainingMs.coerceAtLeast(1L)))
        }
    }

    /** SOCKS5 greeting (no-auth) against the core listener; never queued. */
    private fun socksGreetingAnswers(timeoutMs: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.tcpNoDelay = true
            socket.soTimeout = timeoutMs.coerceAtLeast(1)
            socket.connect(
                InetSocketAddress("127.0.0.1", socksPort),
                timeoutMs.coerceAtLeast(1),
            )
            val output = socket.getOutputStream()
            output.write(byteArrayOf(0x05, 0x01, 0x00))
            output.flush()
            val input = socket.getInputStream()
            val first = input.read()
            val second = input.read()
            first == 0x05 && second == 0x00
        }
    }.getOrDefault(false)

    // ----------------------------------------------------------------- stop

    private fun stopProcessLocked(): Boolean {
        stopping.set(true)
        ready.set(false)
        generation.incrementAndGet()
        val child = process
        process = null
        activeCarrier = ""
        var exited = child == null
        if (child != null) {
            runCatching { child.destroy() }
            exited = awaitExit(child, STOP_GRACE_MS)
            if (!exited) {
                runCatching { child.destroyForcibly() }
                exited = awaitExit(child, STOP_GRACE_MS)
            }
            if (!exited) {
                AppLogRepository.warning(
                    LogSource.POW,
                    "Official Aether core did not end after destroyForcibly; reaping by pid",
                )
            }
        }
        reapLeftovers(exceptPid = null)
        return exited
    }

    private fun awaitExit(child: Process, waitMs: Long): Boolean {
        val deadlineMs = SystemClock.elapsedRealtime() + waitMs
        while (isAlive(child) && SystemClock.elapsedRealtime() < deadlineMs) {
            runCatching { Thread.sleep(EXIT_POLL_MS) }
        }
        return !isAlive(child)
    }

    private fun isAlive(child: Process): Boolean = try {
        child.exitValue()
        false
    } catch (_: IllegalThreadStateException) {
        true
    }

    private fun exitCodeOf(child: Process): String =
        runCatching { child.exitValue().toString() }.getOrDefault("?")

    /**
     * Kills leftover cores of this app found in /proc: same binary path, and
     * either holding our SOCKS bind or owned by a dead/other app process.
     * Android may kill the app without its child following; a survivor on
     * 127.0.0.1:1820 would make every later start fail. Same-uid processes
     * are readable; anything unreadable is left alone.
     */
    private fun reapLeftovers(exceptPid: Long?) {
        val binaryPath = binaryFile.absolutePath
        val bind = "127.0.0.1:$socksPort"
        val entries = runCatching { File("/proc").listFiles() }.getOrNull() ?: return
        val stale = mutableListOf<Int>()
        for (entry in entries) {
            val pid = entry.name.toIntOrNull() ?: continue
            if (pid == AndroidProcess.myPid() || pid.toLong() == exceptPid) continue
            val argv = readNulSeparated(File(entry, "cmdline")) ?: continue
            if (argv.firstOrNull() != binaryPath) continue
            val owner = readNulSeparated(File(entry, "environ"))
                ?.firstOrNull { it.startsWith("$OWNER_ENV=") }
                ?.substringAfter('=')
                ?.toIntOrNull()
            val holdsBind = argv.contains(bind)
            val ownerGone = owner == null || !File("/proc", owner.toString()).isDirectory
            val oursButUntracked = owner == AndroidProcess.myPid() && process == null
            if (holdsBind && (ownerGone || oursButUntracked || owner != AndroidProcess.myPid())) {
                stale += pid
            } else if (ownerGone) {
                stale += pid
            }
        }
        if (stale.isEmpty()) return
        AppLogRepository.warning(
            LogSource.POW,
            "Reaping ${stale.size} leftover Aether core process(es): $stale",
        )
        stale.forEach { AndroidProcess.sendSignal(it, SIGTERM) }
        val deadlineMs = SystemClock.elapsedRealtime() + STOP_GRACE_MS
        while (SystemClock.elapsedRealtime() < deadlineMs &&
            stale.any { File("/proc", it.toString()).isDirectory }
        ) {
            runCatching { Thread.sleep(EXIT_POLL_MS) }
        }
        stale.filter { File("/proc", it.toString()).isDirectory }
            .forEach { AndroidProcess.killProcess(it) }
    }

    private fun readNulSeparated(file: File): List<String>? = runCatching {
        file.readBytes()
            .toString(Charsets.UTF_8)
            .split('\u0000')
            .filter { it.isNotEmpty() }
    }.getOrNull()

    private fun workDir(): File = File(appContext.filesDir, workDirName)

    private fun certificateDirectories(): String? =
        ANDROID_CERT_DIRS.filter { File(it).isDirectory }
            .takeIf { it.isNotEmpty() }
            ?.joinToString(":")

    // ------------------------------------------------------------- settings

    enum class Protocol(val coreName: String, val flagValue: String) {
        MASQUE("masque", "masque"),
    }

    enum class Carrier(val flagValue: String, val label: String) {
        HTTP3("h3", "MASQUE HTTP/3"),
        HTTP2("h2", "MASQUE HTTP/2"),
    }

    data class Step(val text: String, val failed: Boolean = false)

    companion object {
        const val BINARY_NAME = "libaether.so"
        const val MIN_SDK = 29
        const val WORK_DIR_NAME = "aether-official"
        const val CONFIG_FILE = "aether.toml"
        const val MASQUE_CONFIG_FILE = "aether-masque.toml"
        const val GOOL_CONFIG_FILE = "aether-masque-gool.toml"
        const val OWNER_ENV = "YOSRA_AETHER_OWNER"
        /** Balanced pool scan: stop at this many accepted. */
        const val BALANCED_POOL_TARGET = 10
        /** Balanced pool scan window before stopping with the pool so far. */
        const val BALANCED_POOL_SCAN_MS = 45_000L
        /** Idle stop: enough pool and no new accepted for this long. */
        const val BALANCED_POOL_IDLE_MIN = 5
        const val BALANCED_POOL_IDLE_MS = 10_000L
        /** Empty-pool cap: fail the carrier instead of scanning on. */
        const val BALANCED_POOL_EMPTY_MS = 60_000L

        /**
         * Balanced pool stop decision (pure): target reached, scan
         * window passed with a non-empty pool, or idle — at least
         * [BALANCED_POOL_IDLE_MIN] accepted and no new accepted
         * for [BALANCED_POOL_IDLE_MS] (mobile log: 9 accepted in
         * ~12s, then the full 45s window waited out). Null keeps
         * scanning.
         */
        fun balancedPoolStopReason(
            poolSize: Int,
            scanElapsedMs: Long,
            idleMs: Long,
            profile: PowWeakLink.Profile = PowWeakLink.profile(false),
        ): String? = when {
            poolSize >= profile.poolTarget ->
                "${profile.poolTarget} accepted"
            poolSize >= profile.poolIdleMin &&
                idleMs >= profile.poolIdleMs ->
                "no new gateway for ${profile.poolIdleMs / 1000}s, " +
                    "$poolSize accepted"
            poolSize > 0 && scanElapsedMs >= profile.poolScanMs ->
                "${profile.poolScanMs / 1000}s scan window, " +
                    "$poolSize accepted"
            else -> null
        }

        /**
         * Cap a balanced pool to the best [BALANCED_POOL_TARGET]
         * by RTT (batch arrivals overshot to 21/12/14 accepted
         * before the stop check ran). Input is RTT-sorted.
         */
        fun capBalancedPool(
            pool: List<ScanCandidate>,
            profile: PowWeakLink.Profile = PowWeakLink.profile(false),
        ): List<ScanCandidate> = pool.take(profile.poolTarget)

        /** Address family of a gateway ip:port ("v6" contains colons in host). */
        fun gatewayFamily(gateway: String): String {
            val value = gateway.trim().removePrefix("[")
            val host = value.substringBefore("]").let {
                if (":" in it && it.count { c -> c == ':' } > 1) {
                    it
                } else {
                    it.substringBeforeLast(':')
                }
            }
            return if (host.count { it == ':' } >= 2) "v6" else "v4"
        }

        /** Cached gateway usable for this scan family? "both" takes either. */
        fun cachedMatchesFamily(gateway: String, family: String): Boolean =
            family == "both" || gatewayFamily(gateway) == family

        /** IPv6 scan found nothing: one IPv4 fallback in the same attempt. */
        fun shouldFallbackToIpv4(
            effectiveFamily: String,
            noPeerPin: Boolean,
            fallbackUsed: Boolean,
        ): Boolean = effectiveFamily == "v6" && noPeerPin && !fallbackUsed
        const val READY_POLL_MS = 500L
        const val PROBE_TIMEOUT_MS = 1_000L
        const val DATA_PROBE_TIMEOUT_MS = 2_500L

        /**
         * After the SOCKS greeting first answers, data proof (the
         * core's exit report or the app probe) must arrive within
         * this window; the scan itself keeps the full attempt
         * budget. Bounds the silent hang after "socks5 listening".
         * The core validates the tunnel itself and its exit report
         * normally lands within a few seconds of SOCKS answering
         * (about 4.4s in the run-107 log), so a longer wait only
         * stalls on a gateway that is not carrying data.
         */
        const val weakProfile.dataProofMs = 8_000L

        /**
         * Fair window for ONE cached gateway's verification before
         * a fresh scan replaces the cached ring. One cached check
         * can take 5s in the core, so 6s lets a gateway prove
         * itself; the window restarts per cached gateway instead
         * of the second one inheriting ~1s of a shared budget.
         * Cancelled entirely once a cached gateway answers.
         */
        const val CACHED_GATEWAY_BUDGET_MS = 6_000L

        /**
         * Bounded total for the whole serial cached ring (dead
         * cache cost ~20s before scanning in the run-109 log):
         * two fair windows, then a fresh scan.
         */
        const val CACHED_GATEWAY_TOTAL_BUDGET_MS = 12_000L
        const val STOP_GRACE_MS = 2_000L
        private const val EXIT_POLL_MS = 50L
        private const val SIGTERM = 15

        /**
         * Automatic MASQUE SNI list, chess.com first (the default name),
         * then the rest of the user's list as fallbacks, so a blocked
         * name no longer ends the search. The core takes the whole
         * comma list with no cap (sni.rs parse). A manual SNI Scanner
         * choice replaces this list exactly.
         */
        val AUTO_SNI_LIST = listOf(
            "chess.com",
            "chatgpt.com",
            "www.chatgpt.com",
            "chat.openai.com",
            "ws.chatgpt.com",
            "android.chat.openai.com",
            "tcr9i.chat.openai.com",
            "cloudflareinsights.com",
            "grok.com",
            "elsevier.com",
            "qaraati.ir",
            "iranva.ir",
            "app.hubspot.com",
            "masterwow.ir",
            "ilovepdf.com",
            "tgju.org",
            "hcaptcha.com",
            "github.com",
            "sciencedirect.com",
            "researchgate.net",
            "hyundai.com",
            "verizon.com",
            "scopus.com",
            "sourceforge.net",
            "speedtest.net",
            "npmjs.com",
            "tandfonline.com",
            "speedtest.org",
            "yahoo.com",
        )

        private val ANDROID_CERT_DIRS = listOf(
            "/apex/com.android.conscrypt/cacerts",
            "/system/etc/security/cacerts",
        )

        /** Clear gate for Android < 10: EoW is unavailable, Xray/Tor remain. */
        fun sdkAvailabilityError(sdkInt: Int): String? =
            if (sdkInt >= MIN_SDK) {
                null
            } else {
                "EoW needs Android 10 or newer (this device is Android API $sdkInt); " +
                    "use Xray or Tor on this device"
            }

        // Official-core migration: MASQUE is the only carrier. Legacy
        // WireGuard/WoW/H3-over-H2 choices are migrated to Auto/H3 in
        // PowEngineSettings.validated(), never silently dialled here.
        fun protocolFor(settings: PowEngineSettings): Protocol = Protocol.MASQUE

        /**
         * Carrier attempts in order. Auto is the only choice with a second
         * attempt (H3, then H2); every manual pin — including the removed
         * experimental / H3-over-H2 choices, which now mean plain H3 — is a
         * single attempt that is never flipped.
         */
        fun carrierAttempts(settings: PowEngineSettings): List<Carrier?> {
            val validated = settings.validated()
            // Handshake-via moves the QUIC connection, so HTTP/3 only and
            // no HTTP/2 fallback in this mode, whatever the carrier choice.
            if (validated.handshakeActive) return listOf(Carrier.HTTP3)
            return when (validated.carrierChoice) {
                // Gool rides MASQUE like Auto: H3 first, H2 fallback,
                // foreign-exit tunnel inside either.
                PowCoreConfig.CHOICE_AUTO, PowCoreConfig.CHOICE_GOOL ->
                    listOf(Carrier.HTTP3, Carrier.HTTP2)
                PowCoreConfig.CHOICE_MASQUE_H2 -> listOf(Carrier.HTTP2)
                else -> listOf(Carrier.HTTP3)
            }
        }

        fun labelFor(protocol: Protocol, carrier: Carrier?): String =
            carrier?.label ?: PowCoreConfig.outerLabel(protocol.coreName)

        /**
         * The scan mode the core actually runs for these settings:
         * the user's chosen mode, exactly. Turbo runs the core's
         * turbo scan (high concurrency, first healthy gateway) —
         * it used to be silently replaced by ironclad (concurrency
         * 4, 15s per probe, 2-gateway target), so "fast" took
         * 15-20s on mobile in the run-109 log. Real verification
         * is the app layer's job in every mode: TLS handshake with
         * real data before connecting, plus the measured speed
         * gate in Best speed. Balanced runs the app-layer pool
         * scan (a thorough core scan stopped at 10 accepted or
         * ~45s, because the core's own balanced caps H3 at 2
         * healthy gateways); thorough walks all candidates. The
         * Fast background search sets thorough itself.
         */
        fun effectiveScanMode(
            settings: PowEngineSettings,
            balancedPoolScan: Boolean = false,
            weak: Boolean = false,
        ): String {
            // Weak link: thorough (20 concurrent, all candidates)
            // saturates mobile data; core balanced is gentler and
            // the app pool stop still bounds it. Turbo stays: first
            // healthy gateway wins and scanning stops.
            if (weak && (balancedPoolScan ||
                    PowCoreConfig.normalizeScanMode(settings.validated().scanMode) ==
                    PowCoreConfig.SCAN_THOROUGH)
            ) return PowCoreConfig.SCAN_BALANCED
            if (balancedPoolScan) return PowCoreConfig.SCAN_THOROUGH
            return PowCoreConfig.normalizeScanMode(settings.validated().scanMode)
        }

        /** Existing scan budgets, per carrier attempt. */
        fun defaultAttemptTimeoutMs(settings: PowEngineSettings): Long {
            val validated = settings.validated()
            // Budget follows the scan that actually runs, so the app
            // never cuts a scan before the core's own deadline
            // (thorough 300s in the official core).
            return PowCoreConfig.outerBudgetMs(
                protocol = protocolFor(validated).coreName,
                scanMode = validated.scanMode,
            )
        }

        /**
         * IP family for `--ip`: an explicit user choice always wins;
         * "auto" keeps the old plan's family (Auto/H2 both, manual H3 v4).
         */
        fun ipFlag(settings: PowEngineSettings, protocol: Protocol): String {
            val validated = settings.validated()
            val explicit = validated.masqueIpVersion
                .takeIf { it != PowEngineSettings.MASQUE_IP_AUTO }
            if (explicit != null) return explicit
            return PowCoreConfig.outerPlan(validated).ipFor(protocol.coreName)
        }

        /**
         * Family actually given to the core: on a network proven
         * to have no IPv6 (no global address, no default route)
         * v6/both can only loop the core's rescanning, so the
         * effective family is IPv4. The stored choice is not
         * changed; ON and UNKNOWN keep the requested family.
         */
        fun effectiveIpFamily(
            requested: String,
            ipv6State: NetworkIpv6.State,
        ): String = if (
            ipv6State == NetworkIpv6.State.OFF &&
            requested.trim().lowercase() in setOf("v6", "both")
        ) {
            "v4"
        } else {
            requested
        }

        /** The core's clear no-IPv6-route scan error. */
        fun isNoIpv6RouteLine(message: String): Boolean =
            "no ipv6 route" in message.lowercase()

        /**
         * `--masque-sni` value: the user's own list exactly as chosen, or
         * the automatic list with chess.com first.
         */
        fun sniFlag(settings: PowEngineSettings): String {
            val chosen = settings.validated().masqueH2Sni
            return if (chosen == PowEngineSettings.MASQUE_SNI_AUTO) {
                AUTO_SNI_LIST.joinToString(",")
            } else {
                chosen
            }
        }

        /**
         * `--peer` value for a pinned gateway. The core parses a
         * socket address, so an IPv6 gateway must be bracketed:
         * the scan pool carries it unbracketed exactly as the core
         * log prints it (2606:...:443), and passing that through
         * made the core exit with "bad peer address" for every
         * IPv6 pool candidate (24 Dec log). IPv4 stays as-is and
         * an already-bracketed value is untouched. Internal
         * identity keys keep the core's own unbracketed form.
         */
        fun formatPeerGateway(gateway: String): String {
            val value = gateway.trim()
            if (value.startsWith("[")) return value
            val lastColon = value.lastIndexOf(':')
            if (lastColon <= 0) return value
            val host = value.substring(0, lastColon)
            val port = value.substring(lastColon + 1)
            if (':' !in host || port.toIntOrNull() == null) return value
            return "[$host]:$port"
        }

        /**
         * Full argv for one attempt. Flag names follow the official core
         * CLI as observed in the PattNG research report; see the migration
         * report for which still need confirmation against the v2.5.0
         * source. No key, token or server config is ever passed here.
         */
        fun buildArguments(
            binaryPath: String,
            configPath: String,
            settings: PowEngineSettings,
            protocol: Protocol,
            carrier: Carrier?,
            quickReconnect: Boolean = true,
            peerGateway: String? = null,
            handshakeViaUrl: String? = null,
            socksPort: Int = PowCoreConfig.CHAIN_SOCKS_PORT,
            balancedPoolScan: Boolean = false,
            weak: Boolean = false,
        ): List<String> {
            val validated = settings.validated()
            return buildList {
                add(binaryPath)
                add("--config")
                add(configPath)
                add("--bind")
                add("127.0.0.1:$socksPort")
                add("--protocol")
                add(protocol.flagValue)
                add("--scan")
                add(effectiveScanMode(validated, balancedPoolScan, weak))
                add("--ip")
                add(ipFlag(validated, protocol))
                if (protocol == Protocol.MASQUE) {
                    add("--masque-sni")
                    add(sniFlag(validated))
                    // Explicit carrier: without it the official core may
                    // prompt on a terminal stdin (cli.rs --h2/--h3).
                    add(if (carrier == Carrier.HTTP2) "--h2" else "--h3")
                    if (carrier == Carrier.HTTP2 &&
                        validated.h2FragmentMode == PowEngineSettings.H2_FRAG_ON
                    ) {
                        add("--fragment")
                    }
                    // The user's opener choice reaches every H3 attempt
                    // (first connect, ranking rescan and peer pin alike,
                    // since all of them build argv here). H2 is TCP/TLS
                    // and gets no opener flag. Official values, opener.rs:
                    // auto tries STUN+QUIC-v2 and no-STUN in the scan,
                    // stun/quic-v2 send that one alone, off sends neither.
                    if (carrier == Carrier.HTTP3) {
                        add("--opener")
                        add(validated.masqueOpenerMode)
                    }
                    if (validated.goolActive) {
                        // Foreign WARP exit (official core v2.5.0 cli.rs):
                        // --gool runs a WireGuard WARP tunnel inside this
                        // MASQUE tunnel and dials it through a public
                        // NAT64; it must come after --protocol masque so
                        // it wins. --nat64 names the country (or auto);
                        // a chosen country also gets a strict --exit-loc
                        // so a tunnel that came out elsewhere is refused
                        // instead of silently used. Never --gool-classic
                        // (WireGuard outside, exposed to UDP filtering).
                        // Every attempt builds argv here, so H3/H2
                        // fallback, ranking rescan and peer pin keep it.
                        add("--gool")
                        add("--nat64")
                        add(validated.goolCountryCode ?: "auto")
                        validated.goolCountryCode?.let { country ->
                            add("--exit-loc")
                            add(country)
                        }
                    }
                    if (validated.handshakeActive && carrier == Carrier.HTTP3 &&
                        !handshakeViaUrl.isNullOrBlank()
                    ) {
                        // Foreign exit via our own helper Psiphon: the
                        // value is its SOCKS URL, never a country code,
                        // so the core never looks for its pt binary (we
                        // do not ship it). Strict --exit-loc with the
                        // chosen country refuses a tunnel that came out
                        // elsewhere. HTTP/3 only; ranking rescan and
                        // peer pin rebuild argv here and keep the flag.
                        add("--handshake-via")
                        add(handshakeViaUrl)
                        validated.handshakeCountryCode?.let { country ->
                            add("--exit-loc")
                            add(country)
                        }
                    }
                }
                if (peerGateway != null) {
                    // Pin one known gateway: the core skips scan/probe and
                    // retries this peer only, so no quick-reconnect flag.
                    add("--peer")
                    add(formatPeerGateway(peerGateway))
                } else if (quickReconnect) {
                    // Saved/last healthy gateway first, then scan continues.
                    add("--quick-reconnect")
                } else {
                    // Fresh scan: do not read the cached gateway at all.
                    add("--no-quick-reconnect")
                }
                add("--log-level")
                add("info")
            }
        }

        // ------------------------------------------------------ log mapping

        /** Strips a leading "[time LEVEL ...]" header when present. */
        fun logMessage(line: String): String {
            val text = line.trim().removePrefix("[+]").removePrefix("[-]").trim()
            if (!text.startsWith("[")) return text
            val headerEnd = text.indexOf(']')
            return if (headerEnd > 0) text.substring(headerEnd + 1).trim() else text
        }

        // Every shape that names the gateway the core is actually
        // using: scan selection, cached gateway that still works,
        // forced peer pin, and the edge line that follows all of
        // them. Cached/peer paths used to log gateway=null in the
        // TLS/speed lines because only the scan shape was parsed.
        private val GATEWAY_REGEX = Regex(
            """(?:selected MASQUE gateway|cached gateway|using forced peer|using cloudflare edge)\s+(\S+)""",
            RegexOption.IGNORE_CASE,
        )
        private val EXIT_LOCATION_REGEX =
            Regex("""exit location ([A-Za-z]{2})\b""", RegexOption.IGNORE_CASE)

        // Normal (no exit policy) core report, spawned after SOCKS
        // is exposed: "[+] masque exit: 104.28.214.168, IR via ARN,
        // 4377ms to cloudflare, warp on". The "exit location XX
        // accepted" shape only appears with an exit policy
        // (gool/handshake), so without this the app never learned
        // the exit and awaitReady waited on its own data probe.
        private val EXIT_REPORT_REGEX = Regex(
            """\bexit:\s*\S+,\s*([A-Za-z]{2})\s+via\b""",
            RegexOption.IGNORE_CASE,
        )
        private val SCAN_MODE_REGEX =
            Regex("""scan(?: mode)?[=:\s]+(turbo|balanced|thorough|verified|ironclad)""", RegexOption.IGNORE_CASE)
        private val CANDIDATES_REGEX =
            Regex("""candidates[=:\s]+(\d+)""", RegexOption.IGNORE_CASE)

        // Per-candidate scan outcomes. Accepted probes are info in
        // the core ("candidate ok", "ironclad verified"); rejected
        // probes are trace-only and reach us because RUST_LOG raises
        // the prober modules (see launchProcess).
        private val CANDIDATE_OK_REGEX = Regex(
            """(?:candidate ok|ironclad(?: wg)? verified|ironclad verified wg)\s+(\S+?)(?:\s|$)""",
            RegexOption.IGNORE_CASE,
        )
        // Core RTT is a Rust Duration debug value: rtt=465ms,
        // rtt=2.013s, or "(rtt 84ms)" on the selected line.
        private val RTT_REGEX = Regex(
            """rtt[=\s(]+([0-9]+(?:\.[0-9]+)?)\s*(ns|µs|us|ms|s)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val PROBE_REJECTED_REGEX = Regex(
            """(?:ironclad(?: wg)?\s+(\S+?)\s+failed|(?:h2 |wg )?probe\s+(\S+?)\s+->)""",
            RegexOption.IGNORE_CASE,
        )
        private val CACHED_GATEWAY_REGEX = Regex(
            """(?:verifying cached gateway|retrying last known-good gateway)\s+(\S+)""",
            RegexOption.IGNORE_CASE,
        )
        private val CACHED_DEAD_REGEX = Regex(
            """cached gateway\s+(\S+?)\s+no longer answers""",
            RegexOption.IGNORE_CASE,
        )

        /** Trace lines that exist only to report a rejected probe. */
        fun isProbeTraceLine(message: String): Boolean =
            PROBE_REJECTED_REGEX.containsMatchIn(message)

        fun gatewayOf(message: String): String? {
            // "cached gateway X no longer answers" names a dead
            // gateway, not the one in use.
            if (CACHED_DEAD_REGEX.containsMatchIn(message)) return null
            if ("verifying cached gateway" in message.lowercase()) return null
            return GATEWAY_REGEX.find(message)?.groupValues?.get(1)
                ?.trimEnd(',', ';')
        }

        /**
         * Core lines proving a cached gateway answered and the
         * tunnel is validating/up: still-works, edge in use,
         * connect-ip accepted, data-plane validation, tunnel
         * validated, SOCKS listening. Any of them cancels the
         * dead-cache budget for the attempt.
         */
        fun isCachedAnsweringLine(message: String): Boolean {
            val lower = message.lowercase()
            return "still works" in lower ||
                "using cloudflare edge" in lower ||
                "connect-ip status: 200" in lower ||
                "validating masque data-plane" in lower ||
                "validating data-plane" in lower ||
                "tunnel validated" in lower ||
                ("listening" in lower && "socks" in lower)
        }

        /** Probe RTT from a core log line, in milliseconds. */
        fun parseRttMs(message: String): Long? {
            val match = RTT_REGEX.find(message) ?: return null
            val value = match.groupValues[1].toDoubleOrNull() ?: return null
            val factor = when (match.groupValues[2].lowercase()) {
                "s" -> 1_000.0
                "ms" -> 1.0
                "µs", "us" -> 0.001
                else -> 0.000_001
            }
            return (value * factor).toLong()
        }

        /** Accepted scan gateway from a core log line, if it is one. */
        fun scanCandidateOf(message: String): ScanCandidate? {
            val match = CANDIDATE_OK_REGEX.find(message) ?: return null
            return ScanCandidate(
                gateway = match.groupValues[1].trimEnd(',', ';'),
                rttMs = parseRttMs(message),
            )
        }

        fun exitLocationOf(message: String): String? =
            (EXIT_LOCATION_REGEX.find(message)
                ?: EXIT_REPORT_REGEX.find(message))
                ?.groupValues?.get(1)?.uppercase()

        fun isErrorLine(message: String): Boolean {
            val lower = message.lowercase()
            return lower.startsWith("error") ||
                "identity refused" in lower ||
                "no usable" in lower ||
                "scan failed" in lower ||
                "failed to" in lower
        }

        /**
         * Maps one machine log line to a concise canonical-English step
         * (the UI renders it in the chosen language, as with the existing
         * coordinator steps), or null when the line is raw-log detail only.
         */
        fun stepForLogLine(message: String): Step? {
            val lower = message.lowercase()
            CANDIDATE_OK_REGEX.find(message)?.let { match ->
                return Step("Scan ${match.groupValues[1].trimEnd(',', ';')} accepted")
            }
            PROBE_REJECTED_REGEX.find(message)?.let { match ->
                val address = match.groupValues[1].ifBlank { match.groupValues[2] }
                return Step("Scan ${address.trimEnd(',', ';')} rejected", failed = true)
            }
            CACHED_DEAD_REGEX.find(message)?.let { match ->
                return Step("Scan ${match.groupValues[1].trimEnd(',', ';')} rejected", failed = true)
            }
            CACHED_GATEWAY_REGEX.find(message)?.let { match ->
                return Step("Scan ${match.groupValues[1].trimEnd(',', ';')} trying")
            }
            gatewayOf(message)?.let { gateway ->
                return Step("MASQUE gateway selected $gateway")
            }
            exitLocationOf(message)?.let { location ->
                return if ("rejected" in lower) {
                    Step("WARP exit location $location rejected", failed = true)
                } else {
                    Step("WARP exit location $location")
                }
            }
            return when {
                "identity refused" in lower ->
                    Step("WARP identity refused. Requesting a new one.", failed = true)
                "provisioning" in lower && "identity" in lower ||
                    "no masque identity" in lower ->
                    Step("Registering WARP identity")
                "register" in lower && ("identity" in lower || "key" in lower || "warp" in lower) ->
                    Step("Registering WARP identity")
                ("identity" in lower || "certificate" in lower) &&
                    ("ready" in lower || "saved" in lower || "issued" in lower) ->
                    Step("WARP identity ready")
                "quick-reconnect" in lower || "last gateway" in lower ||
                    ("saved" in lower && "gateway" in lower) ->
                    Step("Trying saved gateway")
                "scan" in lower && ("candidates" in lower || "mode" in lower || "starting" in lower) -> {
                    val mode = SCAN_MODE_REGEX.find(message)?.groupValues?.get(1)?.lowercase()
                    val candidates = CANDIDATES_REGEX.find(message)?.groupValues?.get(1)
                    Step(
                        buildString {
                            append("Gateway scan started")
                            if (mode != null) append(" · $mode")
                            if (candidates != null) append(" · $candidates candidates")
                        },
                    )
                }
                "no usable" in lower || "scan failed" in lower || "no gateway" in lower ->
                    Step("No usable gateway found", failed = true)
                ("tunnel" in lower && ("established" in lower || "connected" in lower || "is up" in lower)) ||
                    "masque accepted" in lower ->
                    Step("WARP tunnel established")
                "listening" in lower && "socks" in lower ->
                    Step("WARP SOCKS listening")
                else -> null
            }
        }
    }
}
