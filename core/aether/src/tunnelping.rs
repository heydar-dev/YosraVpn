use std::cmp::Reverse;
use std::net::{Ipv4Addr, Ipv6Addr, SocketAddr};
use std::time::{Duration, Instant};

use tokio::sync::oneshot;

use crate::aethernoize::AetherNoizeConfig;
use crate::error::{AetherError, Result};
use crate::masque_h2;
use crate::netstack;
use crate::noize::NoizeConfig;
use crate::quic;
use crate::socks;
use crate::wireguard;

const PING_MTU: usize = 1280;
const HTTP_PROBE_HOST: &str = "www.gstatic.com";
const HTTP_PROBE_PATH: &str = "/generate_204";

struct AbortGuard<T>(tokio::task::JoinHandle<T>);

impl<T> Drop for AbortGuard<T> {
    fn drop(&mut self) {
        self.0.abort();
    }
}

fn http_probe_port() -> u16 {
    std::env::var("AETHER_IRONCLAD_PORT")
        .ok()
        .and_then(|v| v.parse().ok())
        .unwrap_or(80)
}

pub(crate) async fn http_probe(stack: &netstack::StackHandle) -> Result<()> {
    http_probe_inner(stack, None, false).await
}

async fn http_probe_inner(
    stack: &netstack::StackHandle,
    dns_server: Option<SocketAddr>,
    ipv6: bool,
) -> Result<()> {
    // H3 validation passes one resolver and gets stage-bounded errors. The
    // older ping callers keep the multi-resolver behaviour and their own
    // outer timeout.
    let bounded = dns_server.is_some();
    let ip = match dns_server {
        Some(server) => match tokio::time::timeout(
            Duration::from_millis(1500),
            socks::dns_probe(stack, server, HTTP_PROBE_HOST, ipv6),
        )
        .await
        {
            Ok(Ok(ip)) => ip,
            Ok(Err(error)) => {
                return Err(AetherError::Other(format!("DNS stage via {server}: {error}")));
            }
            Err(_) => {
                return Err(AetherError::Other(format!(
                    "DNS stage via {server} timed out after 1500ms"
                )));
            }
        },
        None => socks::dns_resolve(stack, HTTP_PROBE_HOST)
            .await
            .map_err(|error| AetherError::Other(format!("DNS stage: {error}")))?,
    };
    let dst = SocketAddr::new(ip, http_probe_port());

    let conn = if bounded {
        match tokio::time::timeout(Duration::from_millis(1500), stack.open_tcp(dst)).await {
            Ok(Ok(conn)) => conn,
            Ok(Err(error)) => {
                return Err(AetherError::Other(format!("TCP stage to {dst}: {error}")));
            }
            Err(_) => {
                return Err(AetherError::Other(format!(
                    "TCP stage to {dst} timed out after 1500ms"
                )));
            }
        }
    } else {
        stack
            .open_tcp(dst)
            .await
            .map_err(|error| AetherError::Other(format!("TCP stage to {dst}: {error}")))?
    };
    let (sender, mut from_stack) = conn.into_split();

    let request = format!(
        "GET {HTTP_PROBE_PATH} HTTP/1.1\r\nHost: {HTTP_PROBE_HOST}\r\nConnection: close\r\nUser-Agent: aether-ironclad\r\n\r\n"
    );
    sender.send(request.into_bytes()).await?;

    let response_budget = if bounded {
        Duration::from_secs(2)
    } else {
        Duration::from_secs(6)
    };
    let deadline = tokio::time::Instant::now() + response_budget;
    let mut buf = Vec::new();
    let mut timed_out = false;

    loop {
        match tokio::time::timeout_at(deadline, from_stack.recv()).await {
            Ok(Some(chunk)) => {
                buf.extend_from_slice(&chunk);
                if buf.windows(2).any(|w| w == b"\r\n") || buf.len() >= 128 {
                    break;
                }
            }
            Ok(None) => break,
            Err(_) => {
                timed_out = true;
                break;
            }
        }
    }

    sender.close().await;

    if timed_out {
        return Err(AetherError::Other(format!(
            "HTTP stage response timed out after {}ms",
            response_budget.as_millis()
        )));
    }

    let response = String::from_utf8_lossy(&buf);
    let status_line = response.lines().next().unwrap_or("").trim();

    if http_status_code(status_line) == Some(204) {
        Ok(())
    } else {
        Err(AetherError::Other(format!(
            "HTTP stage unexpected response: {status_line}"
        )))
    }
}

/// TCP payload proof that needs no DNS and does not depend on gstatic.
/// Any syntactically valid HTTP status line is a real response from the
/// known endpoint through the candidate stack; a SYN-ACK alone is not
/// counted because the request/response exchange must also complete.
async fn tcp_http_probe(stack: &netstack::StackHandle, dst: SocketAddr) -> Result<()> {
    let conn = match tokio::time::timeout(Duration::from_millis(1500), stack.open_tcp(dst)).await {
        Ok(Ok(conn)) => conn,
        Ok(Err(error)) => {
            return Err(AetherError::Other(format!("TCP connect to {dst}: {error}")));
        }
        Err(_) => {
            return Err(AetherError::Other(format!(
                "TCP connect to {dst} timed out after 1500ms"
            )));
        }
    };
    let (sender, mut from_stack) = conn.into_split();
    sender
        .send(
            b"GET / HTTP/1.1\r\nHost: one.one.one.one\r\nConnection: close\r\nUser-Agent: aether-ironclad\r\n\r\n"
                .to_vec(),
        )
        .await
        .map_err(|error| AetherError::Other(format!("TCP HTTP send to {dst}: {error}")))?;

    let deadline = tokio::time::Instant::now() + Duration::from_secs(2);
    let mut buf = Vec::new();
    loop {
        match tokio::time::timeout_at(deadline, from_stack.recv()).await {
            Ok(Some(chunk)) => {
                buf.extend_from_slice(&chunk);
                if buf.windows(2).any(|window| window == b"\r\n") || buf.len() >= 128 {
                    break;
                }
            }
            Ok(None) => break,
            Err(_) => {
                sender.close().await;
                return Err(AetherError::Other(format!(
                    "TCP HTTP response from {dst} timed out after 2000ms"
                )));
            }
        }
    }
    sender.close().await;
    let response = String::from_utf8_lossy(&buf);
    let status_line = response.lines().next().unwrap_or("").trim();
    if http_status_code(status_line).is_some() {
        Ok(())
    } else {
        Err(AetherError::Other(format!(
            "TCP HTTP unexpected response from {dst}: {status_line}"
        )))
    }
}

#[cfg(feature = "pow-diagnostics")]
pub(crate) async fn diagnostic_https_probe(stack: &netstack::StackHandle) -> Result<()> {
    use boring::ssl::{SslConnector, SslMethod, SslVersion};
    use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader};

    let host = "speed.cloudflare.com";
    let path = "/__down?bytes=1";
    static CONNECTOR: std::sync::OnceLock<std::result::Result<SslConnector, String>> = std::sync::OnceLock::new();
    let connector = CONNECTOR.get_or_init(|| {
        let mut builder = SslConnector::builder(SslMethod::tls()).map_err(|error| error.to_string())?;
        builder.set_min_proto_version(Some(SslVersion::TLS1_2)).map_err(|error| error.to_string())?;
        crate::tls::install_web_pki(&mut builder).map_err(|error| error.to_string())?;
        Ok(builder.build())
    }).as_ref().map_err(|error| AetherError::Tls(error.clone()))?;
    let config = connector.configure().map_err(|error| AetherError::Tls(error.to_string()))?;
    let ip = socks::dns_resolve(stack, host).await?;
    let (sender, mut packets) = stack.open_tcp(SocketAddr::new(ip, 443)).await?.into_split();

    // Both halves of this stream stay on the candidate's userspace IP stack.
    let (socket, bridge) = tokio::io::duplex(16 * 1024);
    let (mut bridge_read, mut bridge_write) = tokio::io::split(bridge);
    let upload = async {
        let mut buffer = [0u8; 4096];
        loop {
            let count = bridge_read.read(&mut buffer).await?;
            if count == 0 { return Ok::<_, AetherError>(()); }
            sender.send(buffer[..count].to_vec()).await?;
        }
    };
    let download = async {
        while let Some(packet) = packets.recv().await {
            bridge_write.write_all(&packet).await?;
        }
        bridge_write.shutdown().await?;
        Ok::<_, AetherError>(())
    };
    let exchange = async {
        let mut tls = tokio_boring::connect(config, host, socket).await
            .map_err(|error| AetherError::Tls(format!("HTTPS probe {host}: {error}")))?;
        let request = format!("GET {path} HTTP/1.1\r\nHost: {host}\r\nConnection: close\r\n\r\n");
        tls.write_all(request.as_bytes()).await?;
        tls.flush().await?;
        let mut tls = BufReader::new(tls).take(16 * 1024);
        let mut line = String::new();
        tls.read_line(&mut line).await?;
        if !line.ends_with("\r\n") || http_status_code(line.trim_end()) != Some(200) {
            return Err(AetherError::Masque("HTTPS probe returned an unexpected status".into()));
        }
        loop {
            line.clear();
            if tls.read_line(&mut line).await? == 0 {
                return Err(AetherError::Masque("HTTPS probe headers ended early".into()));
            }
            if line == "\r\n" {
                break;
            }
        }
        tls.read_u8().await?;
        Ok(())
    };
    let bridge = async { tokio::try_join!(upload, download).map(|_| ()) };
    let result = tokio::select! {
        biased;
        result = exchange => result,
        result = bridge => result.and(Err(AetherError::Masque("HTTPS probe stream closed".into()))),
    };
    sender.close().await;
    result
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord)]
pub(crate) struct H3PayloadScore {
    pub replies: usize,
    pub median_rtt: Reverse<Duration>,
}

pub(crate) async fn validate_h3_payload(
    stack: &netstack::StackHandle,
    peer: SocketAddr,
    ipv6: bool,
) -> Result<H3PayloadScore> {
    // Three independent real exchanges, in parallel so a dead candidate
    // costs one bounded wait instead of three serial 3-second samples:
    //   1. DNS + TCP + HTTP 204 from gstatic;
    //   2. a validated DNS response from a second resolver (UDP proof);
    //   3. TCP + HTTP from a known IP, needing no DNS or gstatic.
    // Acceptance still needs two successes and at least one TCP success,
    // so CONNECT-IP acceptance, a first datagram, or DNS alone can never
    // qualify a blackhole.
    struct ProbeOutcome {
        label: &'static str,
        tcp: bool,
        result: Result<Duration>,
    }

    async fn timed_probe<F>(
        label: &'static str,
        tcp: bool,
        budget: Duration,
        probe: F,
    ) -> ProbeOutcome
    where
        F: std::future::Future<Output = Result<()>>,
    {
        let started = Instant::now();
        let result = match tokio::time::timeout(budget, probe).await {
            Ok(Ok(())) => Ok(started.elapsed()),
            Ok(Err(error)) => Err(error),
            Err(_) => Err(AetherError::Other(format!(
                "timed out after {}ms",
                budget.as_millis()
            ))),
        };
        ProbeOutcome { label, tcp, result }
    }

    // Family-matched proof: the caller passes the assigned family when the
    // edge assigned only one, otherwise the inner peer family. IPv6 is
    // proven with AAAA/IPv6 exchanges and IPv4 with A/IPv4 exchanges. The
    // old probe always used IPv4 DNS/TCP, so an IPv6 CONNECT-IP session
    // that carried IPv6 payload could be rejected for an IPv4 path it
    // never claimed to carry.
    let (http_dns, dns_server, tcp_dst, http_label, dns_label, tcp_label) = if ipv6 {
        (
            "[2606:4700:4700::1111]:53".parse().unwrap(),
            "[2001:4860:4860::8888]:53".parse().unwrap(),
            "[2606:4700:4700::1111]:80".parse().unwrap(),
            "IPv6 HTTP www.gstatic.com/generate_204",
            "IPv6 DNS AAAA via 2001:4860:4860::8888",
            "IPv6 TCP HTTP [2606:4700:4700::1111]:80",
        )
    } else {
        (
            "1.1.1.1:53".parse().unwrap(),
            "8.8.8.8:53".parse().unwrap(),
            "1.1.1.1:80".parse().unwrap(),
            "IPv4 HTTP www.gstatic.com/generate_204",
            "IPv4 DNS A via 8.8.8.8",
            "IPv4 TCP HTTP 1.1.1.1:80",
        )
    };
    let started = Instant::now();
    let http = timed_probe(
        http_label,
        true,
        Duration::from_secs(4),
        http_probe_inner(stack, Some(http_dns), ipv6),
    );
    let dns = timed_probe(dns_label, false, Duration::from_secs(3), async move {
        socks::dns_probe(stack, dns_server, HTTP_PROBE_HOST, ipv6)
            .await
            .map(|_| ())
    });
    let tcp = timed_probe(
        tcp_label,
        true,
        Duration::from_secs(3),
        tcp_http_probe(stack, tcp_dst),
    );
    let (http, dns, tcp) = tokio::join!(http, dns, tcp);
    let outcomes = [http, dns, tcp];

    let mut rtts = Vec::with_capacity(outcomes.len());
    let mut tcp_success = false;
    for outcome in &outcomes {
        let text = match &outcome.result {
            Ok(rtt) => {
                rtts.push(*rtt);
                tcp_success |= outcome.tcp;
                format!("OK RTT={}ms", rtt.as_millis())
            }
            Err(error) => error.to_string(),
        };
        crate::app::h3_diagnostic(format!(
            "{peer} C IP payload {}: {text}",
            outcome.label
        ));
    }
    let received = rtts.len();
    crate::app::h3_diagnostic(format!(
        "{peer} C IP payload {received}/3 round trips in {}ms (tcp_proof={tcp_success})",
        started.elapsed().as_millis()
    ));
    if !h3_payload_accepted(received, tcp_success) {
        return Err(AetherError::Masque(format!(
            "C IP payload: {received}/3 exchanges passed (tcp_proof={tcp_success}); need 2 including TCP"
        )));
    }
    // Domain traffic after selection must use the family just proven.
    stack.set_preferred_ipv6(ipv6);
    rtts.sort_unstable();
    Ok(H3PayloadScore {
        replies: received,
        median_rtt: Reverse(rtts[received / 2]),
    })
}

fn h3_payload_accepted(successes: usize, tcp_success: bool) -> bool {
    successes >= 2 && tcp_success
}

fn http_status_code(status_line: &str) -> Option<u16> {
    let mut parts = status_line.split(' ');
    let version = parts.next()?;
    if !version.starts_with("HTTP/") {
        return None;
    }
    parts.next()?.parse().ok()
}

pub struct MasquePingParams {
    pub peer: SocketAddr,
    pub sni: String,
    pub authority: String,
    pub path: String,
    pub cert_pem: Vec<u8>,
    pub key_pem: Vec<u8>,
    pub noize: NoizeConfig,
    pub local_ipv4: Ipv4Addr,
    pub local_ipv4_str: String,
    pub local_ipv6_str: String,
}

pub async fn masque_http_ping(p: &MasquePingParams, timeout: Duration) -> Result<Duration> {
    let attempt = async {
        let (chans, internals) = quic::channels();
        let quic::Channels {
            outbound_tx,
            inbound_rx,
            ctrl_tx,
        } = chans;

        let stack = netstack::spawn(
            &p.local_ipv4_str,
            &p.local_ipv6_str,
            PING_MTU,
            inbound_rx,
            outbound_tx,
        )?;

        let (ready_tx, ready_rx) = oneshot::channel();

        let tunnel_task = if masque_h2::enabled() {
            let h2cfg = masque_h2::H2TunnelConfig {
                peer: masque_h2::h2_peer(p.peer),
                sni: p.sni.clone(),
                authority: p.authority.clone(),
                path: p.path.clone(),
                cert_pem: p.cert_pem.clone(),
                key_pem: p.key_pem.clone(),
                local_ipv4: p.local_ipv4,
                quiet: true,
                pin_endpoint: true,
                expected_pins: crate::consts::MASQUE_PINS
                    .iter()
                    .map(|p| p.to_vec())
                    .collect(),
            };
            AbortGuard(tokio::spawn(masque_h2::run(
                h2cfg,
                internals,
                None,
                Some(ready_tx),
            )))
        } else {
            let cfg = quic::TunnelConfig {
                peer: p.peer,
                sni: p.sni.clone(),
                authority: p.authority.clone(),
                path: p.path.clone(),
                cert_pem: p.cert_pem.clone(),
                key_pem: p.key_pem.clone(),
                ech_config_list: None,
                noize: p.noize.clone(),
                tls_curve_preset: crate::TlsCurvePreset::Chrome,
                local_ipv4: p.local_ipv4,
                quiet: true,
                experimental_h3: false,
            };
            AbortGuard(tokio::spawn(quic::run(
                cfg,
                internals,
                None,
                Some(ready_tx),
            )))
        };

        if ready_rx.await.is_err() {
            return Err(AetherError::Other(
                "tunnel exited before data-plane validation".into(),
            ));
        }

        let start = Instant::now();
        let result = http_probe(&stack).await.map(|()| start.elapsed());

        drop(ctrl_tx);
        drop(tunnel_task);
        result
    };

    match tokio::time::timeout(timeout, attempt).await {
        Ok(Ok(rtt)) => Ok(rtt),
        Ok(Err(e)) => Err(e),
        Err(_) => Err(AetherError::Other("ironclad http probe timeout".into())),
    }
}

pub struct WgPingParams {
    pub local_ipv4: Ipv4Addr,
    pub local_ipv6: Ipv6Addr,
    pub aethernoize: AetherNoizeConfig,
}

pub async fn wg_http_ping_established(
    session: wireguard::EstablishedSession,
    p: &WgPingParams,
    timeout: Duration,
) -> Result<Duration> {
    let attempt = async {
        let (outbound_tx, outbound_rx) =
            tokio::sync::mpsc::channel(crate::sysprofile::channel_capacity());
        let (inbound_tx, inbound_rx) =
            tokio::sync::mpsc::channel(crate::sysprofile::channel_capacity());

        let tunnel = wireguard::WgTunnel::from_established(
            session,
            std::sync::Arc::new(p.aethernoize.clone()),
            inbound_tx,
            p.local_ipv4,
        );

        let local_ipv4_str = p.local_ipv4.to_string();
        let local_ipv6_str = p.local_ipv6.to_string();
        let stack = netstack::spawn(
            &local_ipv4_str,
            &local_ipv6_str,
            PING_MTU,
            inbound_rx,
            outbound_tx,
        )?;

        let tunnel_task = AbortGuard(tokio::spawn(tunnel.run(outbound_rx)));

        let start = Instant::now();
        let result = http_probe(&stack).await.map(|()| start.elapsed());

        drop(tunnel_task);
        result
    };

    match tokio::time::timeout(timeout, attempt).await {
        Ok(Ok(rtt)) => Ok(rtt),
        Ok(Err(e)) => Err(e),
        Err(_) => Err(AetherError::Other("ironclad http probe timeout".into())),
    }
}

#[cfg(test)]
mod tests {
    use super::{h3_payload_accepted, http_status_code, Duration, H3PayloadScore, Reverse};

    #[test]
    fn h3_score_prefers_reliability_then_latency() {
        let score = |replies, millis| H3PayloadScore {
            replies,
            median_rtt: Reverse(Duration::from_millis(millis)),
        };
        assert!(score(3, 500) > score(2, 150));
        assert!(score(3, 300) > score(3, 500));
    }

    #[test]
    fn h3_payload_needs_two_exchanges_including_tcp() {
        assert!(!h3_payload_accepted(0, false));
        assert!(!h3_payload_accepted(1, true));
        assert!(!h3_payload_accepted(2, false));
        assert!(h3_payload_accepted(2, true));
        assert!(h3_payload_accepted(3, true));
    }

    #[test]
    fn reads_the_status_code_from_the_status_line() {
        assert_eq!(http_status_code("HTTP/1.1 204 No Content"), Some(204));
        assert_eq!(http_status_code("HTTP/1.1 200 OK"), Some(200));
        assert_eq!(http_status_code("HTTP/1.0 403 Forbidden"), Some(403));
    }

    #[test]
    fn a_header_that_merely_contains_204_is_not_a_success() {
        let response = "HTTP/1.1 200 OK\r\nContent-Length: 204\r\n\r\n";
        let status_line = response.lines().next().unwrap().trim();
        assert_ne!(http_status_code(status_line), Some(204));
    }

    #[test]
    fn rejects_lines_that_are_not_http_status_lines() {
        assert_eq!(http_status_code(""), None);
        assert_eq!(http_status_code("204"), None);
        assert_eq!(http_status_code("GET / HTTP/1.1"), None);
        assert_eq!(http_status_code("HTTP/1.1 abc"), None);
    }
}
