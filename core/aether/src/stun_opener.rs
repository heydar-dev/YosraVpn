// YosraVpn.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

//! STUN opener for MASQUE HTTP/3 (default OFF).
//!
//! Idea only (a WebRTC-shaped UDP flow may pass a filter that drops a bare
//! QUIC Initial); this is an own implementation from the STUN/ICE packet
//! shapes in RFC 5389 and RFC 8445, not copied code.
//!
//! When enabled, the opener sequence leaves from the very UDP socket the
//! QUIC connection will use, addressed to the same gateway IP:port,
//! immediately before the H3 handshake:
//!
//! 1. two ICE connectivity-check-shaped STUN Binding requests with the
//!    Chrome ICE attribute set (USERNAME, PRIORITY, ICE-CONTROLLING,
//!    MESSAGE-INTEGRITY, FINGERPRINT). A STUN packet starts with two zero
//!    bits where QUIC sets its fixed bit (0x40), so the gateway ignores
//!    them while a filter sees a WebRTC-shaped flow opening.
//! 2. one fake QUIC v2 Initial, which draws a Version Negotiation reply
//!    advertising v1 from a v1-only gateway. The reply is ignored by the
//!    QUIC receive path (the bait's connection IDs are not the real
//!    connection's); real dials pause a bounded 30 ms so it lands before
//!    the v1 Initial, scan probes never wait.
//! 3. the existing noize junk packets (sent by the caller, after this).
//! 4. the normal QUIC v1 handshake (the caller flushes it last).
//!
//! A send failure never blocks or fails the real connection. The idle
//! resend repeats only step 1: a v2 bait mid-connection could draw a
//! Version Negotiation at an established tunnel for no benefit.
//!
//! The switch reaches this module through `AETHER_MASQUE_STUN_OPENER`,
//! written by `apply_runtime_options` from `StartOptions::masque_stun_opener`
//! on every start/prepare (the same channel as the other MASQUE knobs), so
//! scan probes, the real connection, ECH retry, migration and idle resend
//! all read one value. Absent or anything but an explicit on-value is OFF.

use std::net::SocketAddr;

use rand::RngCore;
use tokio::net::UdpSocket;

/// STUN magic cookie (RFC 5389 §6).
const MAGIC_COOKIE: u32 = 0x2112_A442;
/// Binding request message type.
const BINDING_REQUEST: u16 = 0x0001;
const ATTR_USERNAME: u16 = 0x0006;
const ATTR_MESSAGE_INTEGRITY: u16 = 0x0008;
const ATTR_PRIORITY: u16 = 0x0024;
const ATTR_ICE_CONTROLLING: u16 = 0x802A;
const ATTR_FINGERPRINT: u16 = 0x8028;
/// FINGERPRINT is the CRC-32 of the message up to that attribute, XORed
/// with this constant (the ASCII bytes "STUN").
const FINGERPRINT_XOR: u32 = 0x5354_554E;
/// Host-candidate priority shape: type preference 126, local preference
/// 65535, component 1 (RFC 8445 §5.1.2 priority formula).
const ICE_PRIORITY: u32 = (126 << 24) | (0xFFFF << 8) | 0xFF;

/// True only when the setting was explicitly turned on for this run.
pub(crate) fn enabled() -> bool {
    enabled_for(std::env::var("AETHER_MASQUE_STUN_OPENER").ok().as_deref())
}

fn enabled_for(value: Option<&str>) -> bool {
    matches!(
        value.map(str::trim),
        Some("1") | Some("true") | Some("yes") | Some("on")
    )
}

/// Send the opener sequence (two STUN checks, then the QUIC v2 bait)
/// from `sock` to `peer` when enabled. Returns how many STUN packets
/// actually left (0 when off). Best effort: errors are logged at debug
/// and swallowed so the H3 dial proceeds.
pub(crate) async fn send_if_enabled(sock: &UdpSocket, peer: SocketAddr) -> usize {
    if !enabled() {
        return 0;
    }
    let sent = send_pair(sock, peer).await;
    if let Err(e) = sock.send_to(&build_quic_v2_bait(), peer).await {
        log::debug!("quic v2 bait send to {peer} failed: {e}");
    }
    sent
}

/// QUIC version 2 (RFC 9369) Initial-shaped bait: long header, version
/// 0x6b3343cf, random connection IDs unrelated to the real connection,
/// zero-length token, random payload padded to the 1200-byte client
/// Initial size. A v1-only gateway answers Version Negotiation
/// advertising v1; that reply is ignored by the receive path.
fn build_quic_v2_bait() -> Vec<u8> {
    const QUIC_V2: u32 = 0x6b33_43cf;
    const TOTAL: usize = 1200;
    let mut packet = Vec::with_capacity(TOTAL);
    // Long header (0x80) + fixed bit (0x40) + v2 Initial type (01 << 4).
    packet.push(0xD0);
    packet.extend_from_slice(&QUIC_V2.to_be_bytes());
    for _ in 0..2 {
        let mut cid = [0u8; 8];
        rand::thread_rng().fill_bytes(&mut cid);
        packet.push(cid.len() as u8);
        packet.extend_from_slice(&cid);
    }
    packet.push(0); // token length: none
    // Length covers the packet-number byte plus payload; two-byte varint.
    let length = TOTAL - packet.len() - 2;
    packet.push(0x40 | (length >> 8) as u8);
    packet.push((length & 0xFF) as u8);
    packet.push(0); // packet number
    let payload_len = TOTAL - packet.len();
    let mut payload = vec![0u8; payload_len];
    rand::thread_rng().fill_bytes(&mut payload);
    packet.extend_from_slice(&payload);
    packet
}

pub(crate) async fn send_pair(sock: &UdpSocket, peer: SocketAddr) -> usize {
    let mut sent = 0;
    for packet in build_pair() {
        match sock.send_to(&packet, peer).await {
            Ok(_) => sent += 1,
            Err(e) => log::debug!("stun opener send to {peer} failed: {e}"),
        }
    }
    sent
}

/// The pair shares one USERNAME (remote:local ufrag shape) and the
/// ICE-CONTROLLING role, as Chrome sends; transaction ID and tie-breaker
/// differ per packet.
fn build_pair() -> [Vec<u8>; 2] {
    let username = random_username();
    [build_packet(&username), build_packet(&username)]
}

fn build_packet(username: &str) -> Vec<u8> {
    let mut packet = Vec::with_capacity(128);
    packet.extend_from_slice(&BINDING_REQUEST.to_be_bytes());
    packet.extend_from_slice(&[0, 0]); // length, filled in below
    packet.extend_from_slice(&MAGIC_COOKIE.to_be_bytes());
    let mut transaction_id = [0u8; 12];
    rand::thread_rng().fill_bytes(&mut transaction_id);
    packet.extend_from_slice(&transaction_id);

    push_attr(&mut packet, ATTR_USERNAME, username.as_bytes());
    push_attr(&mut packet, ATTR_PRIORITY, &ICE_PRIORITY.to_be_bytes());
    let mut tie_breaker = [0u8; 8];
    rand::thread_rng().fill_bytes(&mut tie_breaker);
    push_attr(&mut packet, ATTR_ICE_CONTROLLING, &tie_breaker);
    // MESSAGE-INTEGRITY placeholder: there is no ICE password for a
    // gateway that never offered one, so the 20-byte HMAC-SHA1 slot is
    // filled with random bytes to keep the packet shape. It is placed
    // before FINGERPRINT, as RFC 5389 requires.
    let mut integrity = [0u8; 20];
    rand::thread_rng().fill_bytes(&mut integrity);
    push_attr(&mut packet, ATTR_MESSAGE_INTEGRITY, &integrity);

    // The header length counts every attribute, FINGERPRINT included, and
    // the CRC is taken over the message up to (not including) the
    // FINGERPRINT attribute with that final length already in place.
    let total_attrs = (packet.len() - 20) + 8;
    packet[2..4].copy_from_slice(&(total_attrs as u16).to_be_bytes());
    let fingerprint = crc32(&packet) ^ FINGERPRINT_XOR;
    push_attr(&mut packet, ATTR_FINGERPRINT, &fingerprint.to_be_bytes());
    packet
}

fn push_attr(packet: &mut Vec<u8>, kind: u16, value: &[u8]) {
    packet.extend_from_slice(&kind.to_be_bytes());
    packet.extend_from_slice(&(value.len() as u16).to_be_bytes());
    packet.extend_from_slice(value);
    // Attribute values are padded to a multiple of four bytes; the
    // padding is not counted in the attribute length.
    let padding = (4 - value.len() % 4) % 4;
    packet.resize(packet.len() + padding, 0);
}

/// ICE username shape: `remoteUfrag:localUfrag`, four characters each
/// from the ICE ufrag alphabet.
fn random_username() -> String {
    const ALPHABET: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut raw = [0u8; 8];
    rand::thread_rng().fill_bytes(&mut raw);
    let pick = |byte: u8| ALPHABET[(byte % 64) as usize] as char;
    let mut name = String::with_capacity(9);
    name.extend(raw[..4].iter().map(|&b| pick(b)));
    name.push(':');
    name.extend(raw[4..].iter().map(|&b| pick(b)));
    name
}

/// CRC-32 (IEEE 802.3, reflected, polynomial 0xEDB88320), bitwise: the
/// packets are ~100 bytes, so no table is worth carrying.
fn crc32(data: &[u8]) -> u32 {
    let mut crc = 0xFFFF_FFFFu32;
    for &byte in data {
        crc ^= byte as u32;
        for _ in 0..8 {
            let mask = (crc & 1).wrapping_neg();
            crc = (crc >> 1) ^ (0xEDB8_8320 & mask);
        }
    }
    !crc
}

#[cfg(test)]
mod tests {
    use super::*;

    fn attrs(packet: &[u8]) -> Vec<(u16, &[u8])> {
        let mut out = Vec::new();
        let mut offset = 20;
        while offset + 4 <= packet.len() {
            let kind = u16::from_be_bytes([packet[offset], packet[offset + 1]]);
            let len = u16::from_be_bytes([packet[offset + 2], packet[offset + 3]]) as usize;
            out.push((kind, &packet[offset + 4..offset + 4 + len]));
            offset += 4 + len + (4 - len % 4) % 4;
        }
        assert_eq!(offset, packet.len(), "attributes must tile the packet");
        out
    }

    #[test]
    fn crc32_matches_the_standard_check_value() {
        assert_eq!(crc32(b"123456789"), 0xCBF4_3926);
        assert_eq!(crc32(b""), 0);
    }

    #[test]
    fn opener_is_off_unless_explicitly_enabled() {
        for off in [None, Some(""), Some("0"), Some("false"), Some("off"), Some("2")] {
            assert!(!enabled_for(off), "{off:?} must stay off");
        }
        for on in [Some("1"), Some("true"), Some("yes"), Some("on"), Some(" on ")] {
            assert!(enabled_for(on), "{on:?} must turn on");
        }
    }

    #[test]
    fn pair_is_ice_check_shaped_with_valid_fingerprints() {
        let [first, second] = build_pair();
        for packet in [&first, &second] {
            // Header: binding request, length covering the attributes,
            // magic cookie, 12-byte transaction ID.
            assert_eq!(&packet[0..2], &BINDING_REQUEST.to_be_bytes());
            assert_eq!(
                u16::from_be_bytes([packet[2], packet[3]]) as usize,
                packet.len() - 20
            );
            assert_eq!(&packet[4..8], &MAGIC_COOKIE.to_be_bytes());

            let found = attrs(packet);
            let kinds: Vec<u16> = found.iter().map(|(kind, _)| *kind).collect();
            assert_eq!(
                kinds,
                vec![
                    ATTR_USERNAME,
                    ATTR_PRIORITY,
                    ATTR_ICE_CONTROLLING,
                    ATTR_MESSAGE_INTEGRITY,
                    ATTR_FINGERPRINT
                ]
            );
            let username = std::str::from_utf8(found[0].1).unwrap();
            let (remote, local) = username.split_once(':').unwrap();
            assert_eq!(remote.len(), 4);
            assert_eq!(local.len(), 4);
            assert_eq!(found[1].1, ICE_PRIORITY.to_be_bytes());
            assert_eq!(found[2].1.len(), 8, "tie-breaker is 64 bits");
            assert_eq!(found[3].1.len(), 20, "integrity slot is HMAC-SHA1 sized");

            // FINGERPRINT validates against everything before it.
            let stored = u32::from_be_bytes(found[4].1.try_into().unwrap());
            assert_eq!(stored, crc32(&packet[..packet.len() - 8]) ^ FINGERPRINT_XOR);
        }
        // Same username on both packets, different transaction IDs.
        assert_eq!(attrs(&first)[0].1, attrs(&second)[0].1);
        assert_ne!(&first[8..20], &second[8..20]);
        // STUN starts with two zero bits, where QUIC sets its fixed bit.
        assert_eq!(first[0] & 0xC0, 0);
    }

    #[test]
    fn quic_v2_bait_is_a_padded_v2_initial_shape() {
        let bait = build_quic_v2_bait();
        assert_eq!(bait.len(), 1200);
        // Long header + fixed bit + v2 Initial type bits.
        assert_eq!(bait[0], 0xD0);
        assert_eq!(&bait[1..5], &0x6b33_43cfu32.to_be_bytes());
        assert_eq!(bait[5], 8, "destination connection ID length");
        assert_eq!(bait[14], 8, "source connection ID length");
        assert_eq!(bait[23], 0, "token length");
        // Two-byte varint length: packet number plus payload to the end.
        let length = (((bait[24] & 0x3F) as usize) << 8) | bait[25] as usize;
        assert_eq!(bait[24] & 0xC0, 0x40);
        assert_eq!(26 + length, bait.len());
    }
}
