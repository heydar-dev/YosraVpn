// YosraVpn EoW exit
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

use crate::error::Result;
use crate::{netstack, socks};

/// Takes ownership of a private SOCK_SEQPACKET endpoint. Peer closure stops
/// both the runtime and all its connections without opening a system TUN.
/// This is the OpenVPN TUN stack for EoW Riseup / VPN Gate exits.
///
/// # Safety
/// `fd` must be an owned, valid Unix datagram socket descriptor that the
/// caller transfers to this function and never uses again.
#[cfg(unix)]
#[no_mangle]
pub unsafe extern "C" fn aether_gate_stack(fd: i32, addr: u32, mtu: i32, port: i32) -> i32 {
    use std::net::{Ipv4Addr, SocketAddr};
    use std::os::fd::FromRawFd;
    use std::os::unix::net::UnixDatagram;
    use tokio::sync::mpsc;
    if fd < 0 {
        return -1;
    }
    let pair = unsafe { UnixDatagram::from_raw_fd(fd) };
    if !(576..=9000).contains(&mtu)
        || !(1..=65535).contains(&port)
        || pair.set_nonblocking(true).is_err()
    {
        return -1;
    }
    let Ok(rt) = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
    else {
        return -1;
    };
    let result: Result<()> = rt.block_on(async move {
        let socket = tokio::net::UnixDatagram::from_std(pair)?;
        let (incoming, rx) = mpsc::channel(64);
        let (tx, mut outgoing) = mpsc::channel(64);
        let stack = netstack::spawn(&Ipv4Addr::from(addr).to_string(), "", mtu as usize, rx, tx)?;
        let listen = SocketAddr::from((Ipv4Addr::LOCALHOST, port as u16));
        let receive = async {
            let mut packet = vec![0u8; 65535];
            loop {
                let n = socket.recv(&mut packet).await?;
                if n == 0 || incoming.send(packet[..n].to_vec()).await.is_err() {
                    return Ok(());
                }
            }
        };
        let transmit = async {
            while let Some(packet) = outgoing.recv().await {
                socket.send(&packet).await?;
            }
            Ok(())
        };
        tokio::select! {
            r = receive => r,
            r = transmit => r,
            r = socks::serve_with_policy(listen, stack, true) => r,
        }
    });
    if result.is_ok() {
        0
    } else {
        -1
    }
}
