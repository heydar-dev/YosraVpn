use std::collections::HashSet;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::sync::Arc;
use std::time::{Duration, Instant};

use futures::stream::{FuturesUnordered, StreamExt};
use rand::Rng;

use crate::aethernoize::AetherNoizeConfig;
use crate::error::{AetherError, Result};
use crate::prober::IpScan;
use crate::wireguard;

#[derive(Debug, Clone, Copy)]
pub struct WgProbeResult {
    pub ip: IpAddr,
    pub port: u16,
    pub rtt: Duration,
}

/// Why a probe failed, kept distinct because the three cases mean opposite
/// things in the field and used to be collapsed into "no handshake reply":
/// a silent timeout suggests UDP/WireGuard filtering, an ICMP refusal proves
/// the edge was reachable but that IP:port is not listening, and a data-plane
/// failure proves the handshake *did* answer (so UDP is not blocked at all).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum WgFailureKind {
    /// No reply before the per-probe deadline (silent drop).
    NoReply,
    /// ICMP port/host unreachable delivered to the connected UDP socket.
    Refused,
    /// Handshake completed but the data-plane (or ironclad HTTP) check failed.
    HandshakeNoData,
    /// Local/other error: bind, socket-protect, connect or send failure.
    Other,
}

fn classify_wg_failure(error: &AetherError) -> WgFailureKind {
    match error {
        AetherError::Io(io) => match io.kind() {
            std::io::ErrorKind::ConnectionRefused
            | std::io::ErrorKind::ConnectionReset
            | std::io::ErrorKind::HostUnreachable
            | std::io::ErrorKind::NetworkUnreachable => WgFailureKind::Refused,
            std::io::ErrorKind::TimedOut => WgFailureKind::NoReply,
            _ => WgFailureKind::Other,
        },
        AetherError::Other(message) if message.contains("dataplane") => {
            WgFailureKind::HandshakeNoData
        }
        AetherError::Other(message) if message.contains("verify timeout") => {
            WgFailureKind::NoReply
        }
        _ => WgFailureKind::Other,
    }
}

/// Completed no-reply/refused probes after which launching more candidates
/// stops. In-flight probes are still drained (see hunt loop): a working
/// endpoint with data-check enabled answers *slower* than a fast ICMP
/// refusal, so aborting at the 80th fast failure discarded exactly the
/// probes most likely to succeed.
/// Default cutoff when a strategy does not set one (kept for the unit test
/// that pins the drain behaviour).
const WG_NO_REPLY_CUTOFF: usize = 80;

fn should_stop_launching(no_handshake_failures: usize, found: usize, handshake_no_data: usize) -> bool {
    should_stop_launching_at(no_handshake_failures, found, handshake_no_data, WG_NO_REPLY_CUTOFF)
}

fn should_stop_launching_at(
    no_handshake_failures: usize,
    found: usize,
    handshake_no_data: usize,
    cutoff: usize,
) -> bool {
    // A completed handshake proves UDP reaches a WireGuard server, so the
    // "UDP likely blocked" fast-fail rationale no longer applies; keep
    // scanning for an endpoint whose data plane also passes, until the
    // normal deadline/target rules end the scan.
    found == 0 && handshake_no_data == 0 && no_handshake_failures >= cutoff
}

/// Tried ports in the caller's priority order (2408 first), not numeric
/// order. Numeric sorting truncated to the first 12 hid 2408/1701/4500
/// behind smaller fallback ports and made it look as if the documented
/// priority ports had never been tried.
fn ports_in_priority_order(priority: &[u16], tried: &HashSet<u16>) -> Vec<u16> {
    let mut ordered: Vec<u16> = priority
        .iter()
        .copied()
        .filter(|port| tried.contains(port))
        .collect();
    let mut rest: Vec<u16> = tried
        .iter()
        .copied()
        .filter(|port| !priority.contains(port))
        .collect();
    rest.sort_unstable();
    ordered.extend(rest);
    ordered
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum WgScanMode {
    Turbo,
    Balanced,
    Thorough,
    Stealth,
    Ironclad,
}

impl WgScanMode {
    pub fn parse(s: &str) -> WgScanMode {
        match s.trim().to_lowercase().as_str() {
            "turbo" | "fast" => WgScanMode::Turbo,
            "thorough" | "deep" | "pro" => WgScanMode::Thorough,
            "stealth" | "quiet" => WgScanMode::Stealth,
            "ironclad" | "real" | "verify" | "guaranteed" => WgScanMode::Ironclad,
            _ => WgScanMode::Balanced,
        }
    }

    pub fn label(&self) -> &'static str {
        match self {
            WgScanMode::Turbo => "turbo",
            WgScanMode::Balanced => "balanced",
            WgScanMode::Thorough => "thorough",
            WgScanMode::Stealth => "stealth",
            WgScanMode::Ironclad => "ironclad",
        }
    }

    fn strategy(&self) -> WgStrategy {
        match self {
            WgScanMode::Turbo => WgStrategy {
                concurrency: 24,
                per_probe_timeout: Duration::from_millis(1800),
                overall_deadline: Duration::from_secs(30),
                quiet_after_first: Duration::from_secs(0),
                target_successes: 1,
                early_exit_first: true,
                full_subnet: false,
                sample_per_cidr: 80,
                anchor_port_count: 8,
                pool_port_waves: 4,
                no_reply_cutoff: 240,
            },
            WgScanMode::Balanced => WgStrategy {
                concurrency: 20,
                per_probe_timeout: Duration::from_millis(2500),
                overall_deadline: Duration::from_secs(60),
                quiet_after_first: Duration::from_millis(800),
                target_successes: 2,
                early_exit_first: false,
                full_subnet: false,
                sample_per_cidr: 160,
                anchor_port_count: 8,
                pool_port_waves: 6,
                no_reply_cutoff: 400,
            },
            WgScanMode::Thorough => WgStrategy {
                concurrency: 24,
                per_probe_timeout: Duration::from_millis(3500),
                overall_deadline: Duration::from_secs(120),
                quiet_after_first: Duration::from_secs(2),
                target_successes: 3,
                early_exit_first: false,
                full_subnet: false,
                sample_per_cidr: 254,
                anchor_port_count: 12,
                pool_port_waves: 8,
                no_reply_cutoff: 800,
            },
            WgScanMode::Stealth => WgStrategy {
                concurrency: 3,
                per_probe_timeout: Duration::from_millis(10000),
                overall_deadline: Duration::from_secs(300),
                quiet_after_first: Duration::from_secs(20),
                target_successes: 3,
                early_exit_first: false,
                full_subnet: false,
                sample_per_cidr: 120,
                anchor_port_count: 8,
                pool_port_waves: 4,
                no_reply_cutoff: 400,
            },
            WgScanMode::Ironclad => WgStrategy {
                concurrency: 4,
                per_probe_timeout: Duration::from_millis(15000),
                overall_deadline: Duration::from_secs(300),
                quiet_after_first: Duration::from_secs(15),
                target_successes: 3,
                early_exit_first: false,
                full_subnet: false,
                sample_per_cidr: 200,
                anchor_port_count: 12,
                pool_port_waves: 6,
                no_reply_cutoff: 300,
            },
        }
    }
}

const WG_IRONCLAD_TCPING_TIMEOUT: Duration = Duration::from_secs(10);

struct WgStrategy {
    concurrency: usize,
    per_probe_timeout: Duration,
    overall_deadline: Duration,
    quiet_after_first: Duration,
    target_successes: usize,
    early_exit_first: bool,
    full_subnet: bool,
    sample_per_cidr: usize,
    anchor_port_count: usize,
    pool_port_waves: usize,
    /// Completed no-handshake failures before launching stops (in-flight
    /// probes still drain). Raised per mode so the scan keeps going through
    /// materially more endpoints instead of stopping at 80.
    no_reply_cutoff: usize,
}

/// Exact counts from the most recent WireGuard hunt.
#[derive(Debug, Clone, Default)]
pub struct WgScanStats {
    pub candidates: usize,
    pub launched: usize,
    pub completed: usize,
    pub found: usize,
    pub budget_secs: u64,
    pub elapsed_secs: u64,
    pub stop_stage: &'static str,
    pub tried: std::collections::HashSet<SocketAddr>,
}

static LAST_WG_STATS: std::sync::Mutex<Option<WgScanStats>> = std::sync::Mutex::new(None);

fn store_wg_stats(stats: WgScanStats) {
    *LAST_WG_STATS.lock().unwrap() = Some(stats);
}

pub fn last_wg_scan_stats() -> WgScanStats {
    LAST_WG_STATS.lock().unwrap().clone().unwrap_or_default()
}

/// Total hunt budget for one profile scan in this mode.
pub fn wg_budget_secs(mode: WgScanMode) -> u64 {
    mode.strategy().overall_deadline.as_secs()
}

#[derive(Clone)]
pub struct WgProbe {
    pub private_key: Arc<[u8; 32]>,
    pub peer_public_key: Arc<[u8; 32]>,
    pub client_id: [u8; 3],
    pub local_ipv4: Ipv4Addr,
    pub aethernoize: AetherNoizeConfig,
    /// Profile name actually used for this scan; WoW outer scan must match
    /// the outer tunnel profile, not the user's WireGuard profile.
    pub profile_name: String,
    pub data_check: bool,
    pub ports: Vec<u16>,
    pub ip: IpScan,
    pub excluded: HashSet<SocketAddr>,
    /// Shared remaining budget across obfuscation profiles; None = mode budget.
    pub deadline_override: Option<Duration>,
}

/// Family actually scanned. Strict IPv6 on a network with no IPv6 route
/// falls back to IPv4 (same documented fallback as MASQUE) instead of
/// instant-failing with no scan at all; the caller logs the fallback.
pub fn effective_wg_family(requested: IpScan, host_v6: bool) -> IpScan {
    if requested.want_v6() && !host_v6 {
        IpScan::V4
    } else {
        requested
    }
}

pub async fn hunt_best_wg_endpoint(probe: &WgProbe, mode: WgScanMode) -> Result<WgProbeResult> {
    let hunt_started = Instant::now();
    let mut st = mode.strategy();
    if let Some(budget) = probe.deadline_override {
        st.overall_deadline = budget;
    }
    st.concurrency = crate::sysprofile::cap_concurrency(st.concurrency);
    let timeout = st.per_probe_timeout;
    let host_v6 = if probe.ip.want_v6() {
        crate::prober::host_has_ipv6().await
    } else {
        true
    };
    let effective_ip = effective_wg_family(probe.ip, host_v6);
    if effective_ip != probe.ip {
        log::warn!(
            "[-] host has no IPv6 route; WireGuard scan requested {} but falling back to IPv4",
            probe.ip.label()
        );
        crate::ffi::record_log(format!(
            "WireGuard IPv6 fallback: requested {} but this network has no IPv6 route; scanning IPv4 instead",
            probe.ip.label()
        ));
    }
    let candidates = build_wg_candidates(&st, &probe.ports, effective_ip, &probe.excluded);
    let candidate_count = candidates.len();
    let first_ports: Vec<String> = probe.ports.iter().take(8).map(|p| p.to_string()).collect();

    crate::ffi::record_log(format!(
        "WireGuard endpoint scan: requested={} used={} profile={} candidates={} ports={} concurrency={} per-probe={:?} budget={:?} cutoff={}",
        probe.ip.label(),
        effective_ip.label(),
        probe.profile_name,
        candidates.len(),
        first_ports.join("/"),
        st.concurrency,
        st.per_probe_timeout,
        st.overall_deadline,
        st.no_reply_cutoff
    ));
    log::info!(
        "[*] wireguard scan mode={} ip={} candidates={} ports={:?} concurrency={} per_probe={:?} budget={:?}",
        mode.label(),
        effective_ip.label(),
        candidates.len(),
        probe.ports,
        st.concurrency,
        st.per_probe_timeout,
        st.overall_deadline,
    );

    let ironclad = mode == WgScanMode::Ironclad;

    // Manual FuturesUnordered instead of buffer_unordered so the no-reply
    // cutoff can stop *launching* new candidates while still draining the
    // probes already in flight. buffer_unordered offered no such control:
    // breaking out dropped up to concurrency-1 in-flight probes, and with
    // data-check a working endpoint finishes slower than a fast refusal.
    let mut pending = candidates.into_iter();
    let mut in_flight = FuturesUnordered::new();
    let mut launched = 0usize;
    let mut tried: HashSet<SocketAddr> = HashSet::new();
    let mut stop_stage = "exhausted";
    let mut launched_ports: HashSet<u16> = HashSet::new();
    let mut stop_launching = false;
    let mut cutoff_logged = false;

    let deadline = Instant::now() + st.overall_deadline;
    let mut best: Option<WgProbeResult> = None;
    let mut found = 0usize;
    let mut completed = 0usize;
    let mut no_reply = 0usize;
    let mut refused = 0usize;
    let mut handshake_no_data = 0usize;
    let mut other_failures = 0usize;
    let mut quiet_until: Option<Instant> = None;

    loop {
        while !stop_launching && in_flight.len() < st.concurrency.max(1) {
            let Some((ip, port)) = pending.next() else {
                break;
            };
            launched += 1;
            tried.insert(SocketAddr::new(ip, port));
            launched_ports.insert(port);
            in_flight.push(async move {
                (port, verify_one_wg(probe, ip, port, timeout, ironclad).await)
            });
        }
        if in_flight.is_empty() {
            stop_stage = if stop_launching {
                "cutoff"
            } else if best.is_some() && quiet_until.is_some() {
                "quiet"
            } else {
                "exhausted"
            };
            break;
        }

        let effective = match quiet_until {
            Some(q) => q.min(deadline),
            None => deadline,
        };
        let remaining = effective.saturating_duration_since(Instant::now());
        if remaining.is_zero() {
            stop_stage = if best.is_some() && quiet_until.is_some() {
                "quiet"
            } else {
                "deadline"
            };
            if best.is_some() {
                if quiet_until.is_some() {
                    log::info!("[+] no new endpoints recently, finalizing selection");
                } else {
                    log::warn!("[-] scan deadline reached");
                }
            } else {
                log::warn!("[-] scan deadline reached with no endpoint");
            }
            break;
        }

        tokio::select! {
            item = in_flight.next() => {
                match item {
                    None => break,
                    Some((_port, Err(kind))) => {
                        completed += 1;
                        match kind {
                            WgFailureKind::NoReply => no_reply += 1,
                            WgFailureKind::Refused => refused += 1,
                            WgFailureKind::HandshakeNoData => handshake_no_data += 1,
                            WgFailureKind::Other => other_failures += 1,
                        }
                        if kind == WgFailureKind::HandshakeNoData && stop_launching {
                            // A drained probe proved the handshake answers;
                            // resume launching to find a data-passing endpoint.
                            stop_launching = false;
                            crate::ffi::record_log(
                                "WireGuard: a drained probe completed the handshake but not the data plane; resuming scan",
                            );
                        }
                        if should_stop_launching_at(
                            no_reply + refused + other_failures,
                            found,
                            handshake_no_data,
                            st.no_reply_cutoff,
                        ) && !stop_launching
                        {
                            stop_launching = true;
                            if !cutoff_logged {
                                cutoff_logged = true;
                                crate::ffi::record_log(format!(
                                    "WireGuard: {} endpoints completed with no handshake reply ({} silent, {} refused, {} other); not launching more, draining {} in-flight probe(s)",
                                    no_reply + refused + other_failures,
                                    no_reply,
                                    refused,
                                    other_failures,
                                    in_flight.len()
                                ));
                            }
                        }
                        continue;
                    }
                    Some((_port, Ok(pr))) => {
                        completed += 1;
                        crate::ffi::record_log(format!("WireGuard handshake OK {}:{} rtt={:?}", pr.ip, pr.port, pr.rtt));
                        log::info!("[+] wg candidate ok {}:{} rtt={:?}", pr.ip, pr.port, pr.rtt);
                        if st.early_exit_first {
                            store_wg_stats(WgScanStats {
                                candidates: candidate_count,
                                launched,
                                completed,
                                found: 1,
                                budget_secs: st.overall_deadline.as_secs(),
                                elapsed_secs: hunt_started.elapsed().as_secs(),
                                stop_stage: "first",
                                tried: tried.clone(),
                            });
                            crate::ffi::record_log(format!(
                                "WireGuard scan result: candidates={candidate_count} tried={launched} found=1 elapsed={}s budget={}s stop=first",
                                hunt_started.elapsed().as_secs(),
                                st.overall_deadline.as_secs()
                            ));
                            return Ok(pr);
                        }
                        best = Some(match best {
                            Some(cur) if cur.rtt <= pr.rtt => cur,
                            _ => pr,
                        });
                        found += 1;
                        if quiet_until.is_none() && !st.quiet_after_first.is_zero() {
                            quiet_until = Some(Instant::now() + st.quiet_after_first);
                            log::info!(
                                "[+] first wg endpoint in {:?}; ranking for {:?}",
                                pr.rtt,
                                st.quiet_after_first
                            );
                        }
                        if st.target_successes > 0 && found >= st.target_successes {
                            stop_stage = "target";
                            log::info!(
                                "[+] reached target of {} endpoints, selecting best",
                                st.target_successes
                            );
                            break;
                        }
                    }
                }
            }
            _ = tokio::time::sleep(remaining) => {
                stop_stage = if best.is_some() && quiet_until.is_some() {
                    "quiet"
                } else {
                    "deadline"
                };
                if best.is_some() {
                    if quiet_until.is_some() {
                        log::info!("[+] no new endpoints recently, finalizing selection");
                    } else {
                        log::warn!("[-] scan deadline reached");
                    }
                } else {
                    log::warn!("[-] scan deadline reached with no endpoint");
                }
                break;
            }
        }
    }

    store_wg_stats(WgScanStats {
        candidates: candidate_count,
        launched,
        completed,
        found,
        budget_secs: st.overall_deadline.as_secs(),
        elapsed_secs: hunt_started.elapsed().as_secs(),
        stop_stage,
        tried,
    });
    match best {
        Some(pr) => {
            log::info!(
                "[+] best wg endpoint {}:{} rtt={:?}",
                pr.ip,
                pr.port,
                pr.rtt
            );
            crate::ffi::record_log(format!(
                "WireGuard scan result: candidates={candidate_count} tried={launched} found={found} elapsed={}s budget={}s stop={stop_stage}",
                hunt_started.elapsed().as_secs(),
                st.overall_deadline.as_secs()
            ));
            Ok(pr)
        }
        None => {
            let ports = ports_in_priority_order(&probe.ports, &launched_ports);
            let verdict = if handshake_no_data > 0 {
                "handshake answered but the data plane did not pass; UDP is not blocked"
            } else if refused > 0 && no_reply == 0 {
                "every completed probe was refused/unreachable; those IP:port pairs are not listening"
            } else if other_failures > 0 && no_reply + refused == 0 {
                "probes failed locally (bind/protect/connect/send), not on the network"
            } else {
                "none answered; UDP/WireGuard may be blocked or filtered on this network"
            };
            crate::ffi::record_log(format!(
                "WireGuard scan failed at stage outer endpoint scan: candidates={candidate_count} tried={launched} completed={completed} elapsed={}s budget={}s stop={stop_stage} on {} ports ({}); silent={no_reply} refused={refused} handshake-no-data={handshake_no_data} other={other_failures}; {verdict}",
                hunt_started.elapsed().as_secs(),
                st.overall_deadline.as_secs(),
                ports.len(),
                ports.iter().take(12).map(|p| p.to_string()).collect::<Vec<_>>().join("/")
            ));
            Err(AetherError::NoCleanEndpoint)
        }
    }
}

async fn verify_one_wg(
    probe: &WgProbe,
    ip: IpAddr,
    port: u16,
    timeout: Duration,
    ironclad: bool,
) -> std::result::Result<WgProbeResult, WgFailureKind> {
    let peer = SocketAddr::new(ip, port);

    let (rtt, session) = match wireguard::verify_endpoint_keep_session(
        peer,
        *probe.private_key,
        *probe.peer_public_key,
        probe.client_id,
        probe.local_ipv4,
        &probe.aethernoize,
        probe.data_check,
        timeout,
        None,
    )
    .await
    {
        Ok(v) => v,
        Err(e) => {
            log::trace!("wg probe {ip}:{port} -> {e}");
            return Err(classify_wg_failure(&e));
        }
    };

    if !ironclad {
        return Ok(WgProbeResult { ip, port, rtt });
    }

    let params = crate::tunnelping::WgPingParams {
        local_ipv4: probe.local_ipv4,
        local_ipv6: "::1".parse().unwrap(),
        aethernoize: probe.aethernoize.clone(),
    };
    match crate::tunnelping::wg_http_ping_established(session, &params, WG_IRONCLAD_TCPING_TIMEOUT)
        .await
    {
        Ok(http_rtt) => {
            log::info!(
                "[+] ironclad verified wg {ip}:{port} real http round trip rtt={:?}",
                http_rtt
            );
            Ok(WgProbeResult {
                ip,
                port,
                rtt: http_rtt,
            })
        }
        Err(e) => {
            log::trace!("[-] ironclad wg {ip}:{port} failed real http check: {e}");
            // Handshake (and data-check, when enabled) already passed.
            Err(WgFailureKind::HandshakeNoData)
        }
    }
}

fn build_wg_candidates(
    st: &WgStrategy,
    ports: &[u16],
    ip: IpScan,
    excluded: &HashSet<SocketAddr>,
) -> Vec<(IpAddr, u16)> {
    let ports: Vec<u16> = {
        let mut seen_port: HashSet<u16> = HashSet::new();
        let deduped: Vec<u16> = ports
            .iter()
            .copied()
            .filter(|p| seen_port.insert(*p))
            .collect();
        if deduped.is_empty() {
            vec![2408]
        } else {
            deduped
        }
    };

    let mut anchors: Vec<IpAddr> = Vec::new();
    let mut pool_v4: Vec<IpAddr> = Vec::new();
    let mut pool_v6: Vec<IpAddr> = Vec::new();

    if ip.want_v4() {
        for s in wireguard::wg_seeds_v4() {
            if let Ok(a) = s.parse::<Ipv4Addr>() {
                anchors.push(IpAddr::V4(a));
            }
        }
        let cidr_hosts: Vec<Vec<Ipv4Addr>> = wireguard::wg_prefixes_v4()
            .iter()
            .map(|c| {
                if st.full_subnet {
                    enumerate_cidr_v4(c)
                } else {
                    sample_cidr_v4(c, st.sample_per_cidr)
                }
            })
            .collect();
        let max_len = cidr_hosts.iter().map(|v| v.len()).max().unwrap_or(0);
        for i in 0..max_len {
            for hosts in &cidr_hosts {
                if let Some(a) = hosts.get(i) {
                    pool_v4.push(IpAddr::V4(*a));
                }
            }
        }
    }

    if ip.want_v6() {
        for s in wireguard::WG_SEEDS_V6 {
            if let Ok(a) = s.parse::<Ipv6Addr>() {
                anchors.push(IpAddr::V6(a));
            }
        }
        let per = if st.sample_per_cidr == 0 {
            80
        } else {
            st.sample_per_cidr
        };
        let cidr6: Vec<Vec<Ipv6Addr>> = wireguard::wg_prefixes_v6()
            .iter()
            .map(|c| sample_cidr_v6(c, per, wireguard::WG_PREFIXES_V4))
            .collect();
        let max6 = cidr6.iter().map(|v| v.len()).max().unwrap_or(0);
        for i in 0..max6 {
            for hosts in &cidr6 {
                if let Some(a) = hosts.get(i) {
                    pool_v6.push(IpAddr::V6(*a));
                }
            }
        }
    }

    // Dual-stack must interleave the families in the sampled pool. Appending
    // all IPv6 pool addresses after all IPv4 ones put every sampled IPv6
    // candidate beyond the no-reply cutoff, so a dual-stack scan in practice
    // only ever sampled IPv4 (anchors aside).
    let mut pool: Vec<IpAddr> = Vec::with_capacity(pool_v4.len() + pool_v6.len());
    let mut v4_iter = pool_v4.into_iter();
    let mut v6_iter = pool_v6.into_iter();
    loop {
        let mut progressed = false;
        if let Some(ip) = v4_iter.next() {
            pool.push(ip);
            progressed = true;
        }
        if let Some(ip) = v6_iter.next() {
            pool.push(ip);
            progressed = true;
        }
        if !progressed {
            break;
        }
    }

    let mut out: Vec<(IpAddr, u16)> = Vec::new();
    let mut seen: HashSet<(IpAddr, u16)> = HashSet::new();
    let port_count = ports.len();

    let mut push = |ip: IpAddr, port: u16| {
        if !excluded.contains(&SocketAddr::new(ip, port)) && seen.insert((ip, port)) {
            out.push((ip, port));
        }
    };

    // First-wave diversity. The old order was every anchor on 2408, then
    // every anchor on 500, 1701, 4500, 854, and only then the sampled pool:
    // the first concurrency-sized wave (20-24 probes) touched just those
    // five ports, so if a carrier silently drops the well-known ports, no
    // fallback port was even attempted until the first per-probe timeouts
    // expired, and fast refusals from later pool probes could reach the
    // cutoff before fallback ports had a fair chance.
    //
    // Now: all anchors on the first priority port (2408) still lead, then
    // the remaining anchor/priority-port pairs alternate 1:1 with sampled
    // pool wave 0, whose rotated ports cover the whole port list. The
    // candidate *set* and total count are unchanged; only launch order is.
    let anchor_ports = &ports[..st.anchor_port_count.max(1).min(port_count)];
    if let Some(first_port) = anchor_ports.first() {
        for anchor in &anchors {
            push(*anchor, *first_port);
        }
    }
    let remaining_anchors: Vec<(IpAddr, u16)> = anchor_ports
        .iter()
        .skip(1)
        .flat_map(|port| anchors.iter().map(move |anchor| (*anchor, *port)))
        .collect();
    // Offset pool wave 0 past the anchor priority ports so its first
    // candidates add fallback ports instead of duplicating 2408/500/...
    // already covered by the anchors in the same wave.
    let pool_port_offset = anchor_ports.len() % port_count;
    let pool_wave0: Vec<(IpAddr, u16)> = pool
        .iter()
        .enumerate()
        .map(|(idx, candidate_ip)| {
            (
                *candidate_ip,
                ports[(idx + pool_port_offset) % port_count],
            )
        })
        .collect();
    let mut anchor_iter = remaining_anchors.into_iter();
    let mut pool_iter = pool_wave0.into_iter();
    loop {
        let mut progressed = false;
        if let Some((ip, port)) = anchor_iter.next() {
            push(ip, port);
            progressed = true;
        }
        if let Some((ip, port)) = pool_iter.next() {
            push(ip, port);
            progressed = true;
        }
        if !progressed {
            break;
        }
    }

    // Later pool waves: every address gets another attempt on a rotated
    // port. Wave 0 was already emitted above, interleaved with anchors.
    for wave in 1..st.pool_port_waves.max(1) {
        for (idx, candidate_ip) in pool.iter().enumerate() {
            let port = ports[(idx + wave) % port_count];
            push(*candidate_ip, port);
        }
    }

    out
}

fn parse_cidr_v4(cidr: &str) -> Option<(u32, u8)> {
    let (ip, prefix) = cidr.split_once('/')?;
    Some((
        u32::from(ip.parse::<Ipv4Addr>().ok()?),
        prefix.parse().ok()?,
    ))
}

fn enumerate_cidr_v4(cidr: &str) -> Vec<Ipv4Addr> {
    let (base, prefix) = match parse_cidr_v4(cidr) {
        Some(v) => v,
        None => return Vec::new(),
    };
    let host_bits = 32u32.saturating_sub(prefix as u32);
    if host_bits == 0 {
        return vec![Ipv4Addr::from(base)];
    }
    if host_bits > 12 {
        return Vec::new();
    }
    let size = 1u32 << host_bits;
    (1..size.saturating_sub(1))
        .map(|off| Ipv4Addr::from(base + off))
        .collect()
}

fn sample_cidr_v4(cidr: &str, n: usize) -> Vec<Ipv4Addr> {
    let (base, prefix) = match parse_cidr_v4(cidr) {
        Some(v) => v,
        None => return Vec::new(),
    };
    let host_bits = 32u32.saturating_sub(prefix as u32);
    let size = if host_bits >= 32 {
        u32::MAX
    } else {
        1u32 << host_bits
    };
    if size <= 2 {
        return vec![Ipv4Addr::from(base)];
    }

    let usable = size - 2;
    let want = (n as u32).min(usable);
    let mut rng = rand::thread_rng();
    let mut chosen: HashSet<u32> = HashSet::with_capacity(want as usize);
    let mut out = Vec::with_capacity(want as usize);

    while (out.len() as u32) < want {
        let off = 1 + rng.gen_range(0..usable);
        if chosen.insert(off) {
            out.push(Ipv4Addr::from(base + off));
        }
    }

    out
}

fn parse_cidr_v6(cidr: &str) -> Option<(u128, u8)> {
    let (ip, prefix) = cidr.split_once('/')?;
    Some((
        u128::from(ip.parse::<Ipv6Addr>().ok()?),
        prefix.parse().ok()?,
    ))
}

fn sample_cidr_v6(cidr: &str, n: usize, v4_cidrs: &[&str]) -> Vec<Ipv6Addr> {
    let (base, prefix) = match parse_cidr_v6(cidr) {
        Some(v) => v,
        None => return Vec::new(),
    };
    if 128u32.saturating_sub(prefix as u32) == 0 {
        return vec![Ipv6Addr::from(base)];
    }

    let v4: Vec<(u32, u8)> = v4_cidrs.iter().filter_map(|c| parse_cidr_v4(c)).collect();
    let mut rng = rand::thread_rng();
    let mut out = Vec::with_capacity(n);
    for _ in 0..n {
        let embedded = if v4.is_empty() {
            rng.gen::<u32>() as u128
        } else {
            let (b, p) = v4[rng.gen_range(0..v4.len())];
            let host_bits = 32u32.saturating_sub(p as u32);
            let host = if host_bits == 0 {
                0
            } else {
                rng.gen::<u32>() & ((1u32 << host_bits) - 1)
            };
            (b | host) as u128
        };
        out.push(Ipv6Addr::from(base | embedded));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    #[test]
    fn connect_scan_modes_finish_fast_enough_for_android() {
        let turbo = WgScanMode::Turbo.strategy();
        let balanced = WgScanMode::Balanced.strategy();
        let thorough = WgScanMode::Thorough.strategy();

        assert!(turbo.early_exit_first);
        assert!(!balanced.early_exit_first);
        assert!(!thorough.full_subnet);
        assert!(balanced.quiet_after_first <= Duration::from_secs(3));
        assert!(thorough.quiet_after_first <= Duration::from_secs(8));
        // Continuation budgets: turbo shortest, thorough longest, finite.
        assert_eq!(turbo.overall_deadline, Duration::from_secs(30));
        assert_eq!(balanced.overall_deadline, Duration::from_secs(60));
        assert_eq!(thorough.overall_deadline, Duration::from_secs(120));
        assert!(turbo.overall_deadline <= balanced.overall_deadline);
        assert!(balanced.target_successes >= 1 && balanced.target_successes <= 3);
        // The scan no longer stops launching at 80 silent endpoints.
        assert_eq!(turbo.no_reply_cutoff, 240);
        assert_eq!(balanced.no_reply_cutoff, 400);
        assert_eq!(thorough.no_reply_cutoff, 800);
        assert!(thorough.sample_per_cidr > balanced.sample_per_cidr);
        assert!(thorough.pool_port_waves > balanced.pool_port_waves);
        assert!(!should_stop_launching_at(80, 0, 0, thorough.no_reply_cutoff));
        assert!(should_stop_launching_at(800, 0, 0, thorough.no_reply_cutoff));
        // A handshake without data still keeps the scan going.
        assert!(!should_stop_launching_at(800, 0, 1, thorough.no_reply_cutoff));
    }

    #[test]
    fn anchors_cover_priority_ports_early_in_the_scan() {
        let strategy = WgScanMode::Balanced.strategy();
        let ports = [2408, 500, 1701, 4500, 854];
        let candidates = build_wg_candidates(
            &strategy,
            &ports,
            IpScan::V4,
            &HashSet::new(),
        );

        for seed in wireguard::wg_seeds_v4() {
            let ip = IpAddr::V4(seed.parse().expect("wireguard seed"));
            for port in &ports[..4] {
                assert!(
                    candidates.contains(&(ip, *port)),
                    "anchor {ip} should be tested on port {port}"
                );
            }
        }
    }

    #[test]
    fn sampled_ips_receive_multiple_rotated_port_attempts() {
        let mut strategy = WgScanMode::Balanced.strategy();
        strategy.sample_per_cidr = 1;
        let candidates = build_wg_candidates(
            &strategy,
            &[2408, 500, 1701, 4500],
            IpScan::V4,
            &HashSet::new(),
        );
        let anchors: HashSet<IpAddr> = wireguard::wg_seeds_v4()
            .into_iter()
            .map(|seed| IpAddr::V4(seed.parse().expect("wireguard seed")))
            .collect();
        let mut ports_per_ip: HashMap<IpAddr, HashSet<u16>> = HashMap::new();

        for (ip, port) in candidates {
            if !anchors.contains(&ip) {
                ports_per_ip.entry(ip).or_default().insert(port);
            }
        }

        assert!(
            ports_per_ip.values().any(|ports| ports.len() >= 3),
            "sampled IPs should be tried across multiple port waves"
        );
    }

    #[test]
    fn strict_ipv6_without_route_falls_back_to_ipv4_scan() {
        assert_eq!(effective_wg_family(IpScan::V6, false), IpScan::V4);
        assert_eq!(effective_wg_family(IpScan::Both, false), IpScan::V4);
        assert_eq!(effective_wg_family(IpScan::V6, true), IpScan::V6);
        assert_eq!(effective_wg_family(IpScan::V4, false), IpScan::V4);
    }

    #[test]
    fn turbo_scan_tries_materially_more_than_27_endpoints() {
        // Field log: 5s probes at the medium-tier cap of 10 tried only 27
        // endpoints in the 12s turbo budget. Shorter probes must at least
        // double that even under the same concurrency cap.
        let turbo = WgScanMode::Turbo.strategy();
        let cap = 10usize;
        let waves = turbo.overall_deadline.as_millis() / turbo.per_probe_timeout.as_millis();
        assert!(waves as usize * cap >= 60, "turbo should try >=60, got {}", waves as usize * cap);
        assert!(turbo.anchor_port_count >= 5);
    }

    #[test]
    fn cooled_down_endpoint_is_excluded_from_the_scan() {
        let strategy = WgScanMode::Turbo.strategy();
        let peer: SocketAddr = "162.159.192.1:2408".parse().unwrap();
        let excluded = HashSet::from([peer]);
        let candidates = build_wg_candidates(
            &strategy,
            &[2408, 500, 1701, 4500],
            IpScan::V4,
            &excluded,
        );

        assert!(!candidates.contains(&(peer.ip(), peer.port())));
    }

    #[test]
    fn first_wave_covers_fallback_ports_not_only_priority_ports() {
        // Field log 2026-12-20: WoW/plain-WG scans completed 80 probes with
        // no reply and the failure line listed ports starting at 500, which
        // read as if 2408 anchors were never tried. They were launched
        // first; numeric sorting + truncation hid them, and the first
        // concurrency wave touched only the five priority ports.
        let strategy = WgScanMode::Turbo.strategy();
        let candidates = build_wg_candidates(
            &strategy,
            wireguard::WG_PORTS,
            IpScan::V4,
            &HashSet::new(),
        );
        // All IPv4 anchors on 2408 still lead the scan.
        let anchors: HashSet<IpAddr> = wireguard::wg_seeds_v4()
            .into_iter()
            .map(|seed| IpAddr::V4(seed.parse().expect("wireguard seed")))
            .collect();
        // 40 anchor pairs + 560 sampled IPs x 4 port waves, minus rare
        // dedup when a sampled IP coincides with an anchor on the same port.
        assert!((2270..=2280).contains(&candidates.len()), "got {}", candidates.len());
        for (ip, port) in &candidates[..anchors.len()] {
            assert!(anchors.contains(ip), "first candidates are anchors, got {ip}");
            assert_eq!(*port, 2408);
        }
        // First concurrency-sized wave must reach fallback ports.
        let first_wave_ports: HashSet<u16> =
            candidates[..strategy.concurrency].iter().map(|(_, port)| *port).collect();
        assert!(
            first_wave_ports.len() > strategy.anchor_port_count,
            "first wave should cover more than the {} priority ports, got {:?}",
            strategy.anchor_port_count,
            first_wave_ports
        );
        assert!(first_wave_ports.iter().any(|port| !wireguard::WG_PORTS[..5].contains(port)));
        // Every anchor/priority-port pair is launched well before the
        // no-reply cutoff could stop launching.
        for anchor in &anchors {
            for port in &wireguard::WG_PORTS[..strategy.anchor_port_count] {
                let pos = candidates
                    .iter()
                    .position(|candidate| candidate == &(*anchor, *port))
                    .expect("anchor candidate present");
                assert!(pos < strategy.no_reply_cutoff, "anchor {anchor}:{port} at {pos}");
            }
        }
    }

    #[test]
    fn dual_stack_pool_interleaves_ipv6_before_the_cutoff() {
        let strategy = WgScanMode::Turbo.strategy();
        let candidates = build_wg_candidates(
            &strategy,
            wireguard::WG_PORTS,
            IpScan::Both,
            &HashSet::new(),
        );
        let v6_anchors: HashSet<IpAddr> = wireguard::WG_SEEDS_V6
            .iter()
            .map(|seed| IpAddr::V6(seed.parse().expect("wireguard v6 seed")))
            .collect();
        let early = &candidates[..WG_NO_REPLY_CUTOFF];
        assert!(
            early.iter().any(|(ip, _)| ip.is_ipv6() && !v6_anchors.contains(ip)),
            "sampled IPv6 pool candidates must appear before the cutoff"
        );
        assert!(
            early.iter().any(|(ip, _)| ip.is_ipv4()),
            "sampled IPv4 candidates must appear before the cutoff"
        );
    }

    #[test]
    fn failure_ports_are_reported_in_priority_order() {
        let tried: HashSet<u16> = wireguard::WG_PORTS.iter().copied().collect();
        let ordered = ports_in_priority_order(wireguard::WG_PORTS, &tried);
        assert_eq!(&ordered[..4], &[2408, 500, 1701, 4500]);
    }

    #[test]
    fn cutoff_requires_no_handshake_at_all() {
        assert!(should_stop_launching(WG_NO_REPLY_CUTOFF, 0, 0));
        assert!(!should_stop_launching(WG_NO_REPLY_CUTOFF - 1, 0, 0));
        // A handshake that failed data-check proves UDP is not blocked.
        assert!(!should_stop_launching(WG_NO_REPLY_CUTOFF, 0, 1));
        assert!(!should_stop_launching(WG_NO_REPLY_CUTOFF, 1, 0));
    }

    #[test]
    fn probe_failures_are_classified_by_meaning() {
        assert_eq!(
            classify_wg_failure(&AetherError::Other("verify timeout".into())),
            WgFailureKind::NoReply
        );
        assert_eq!(
            classify_wg_failure(&AetherError::Other("dataplane timeout".into())),
            WgFailureKind::HandshakeNoData
        );
        assert_eq!(
            classify_wg_failure(&AetherError::Io(std::io::Error::from(
                std::io::ErrorKind::ConnectionRefused
            ))),
            WgFailureKind::Refused
        );
        assert_eq!(
            classify_wg_failure(&AetherError::Io(std::io::Error::from(
                std::io::ErrorKind::PermissionDenied
            ))),
            WgFailureKind::Other
        );
    }
}
