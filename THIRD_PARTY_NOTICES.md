# Third-party notices

YosraVpn is licensed under the Apache License, Version 2.0 (see `LICENSE`) and
is maintained collectively by The YosraVpn Contributors. This file records the
third-party components bundled in this distribution. Their upstream authors,
copyright notices, and licenses are preserved. The license texts referenced
below are bundled with the distribution and must remain intact.

## Xray-core

- Version: `v26.7.28`
- Commit: `5ca6f4b7d4dc20a881d4330e498892697627ec0c`
- Purpose: SOCKS inbound and Trojan/WebSocket/TLS/finalmask outbound
- License: MPL-2.0
- Bundled license: `third_party/xray-LICENSE.txt`
- Upstream: https://github.com/XTLS/Xray-core

Bundled Android executable hashes:

```text
arm64-v8a   BA33E8A5518353DB9F5DEC80B3A4133063C3F5F71EB8E64D99DED4FA9DC0F458
armeabi-v7a FB910409903B4AF3A3A673489C27C99398C7D7A3C02C496ECD87698FF50EA735
x86_64      494154A10429A43494D14AC1A78F44870206121D6E8AFBEE6ED94CF3CF68999A
```

## flag-icons / FlagCDN

- Purpose: bundled ISO country flag PNGs shown by SNI Config Maker
- License: MIT
- Bundled license: `third_party/flag-icons-LICENSE.txt`
- Upstream: https://github.com/lipis/flag-icons
- Distribution endpoint: https://flagcdn.com/

## Vazirmatn UI FD

- Purpose: Persian Home interface typography with Farsi digits
- License: SIL Open Font License 1.1
- Bundled license: `third_party/vazirmatn-OFL.txt`
- Upstream: https://github.com/rastikerdar/vazirmatn

## hev-socks5-tunnel

- Purpose: lightweight TUN-to-SOCKS pipe for Tor and PoW device tunnels
- License: MIT
- Bundled license: `third_party/hev-socks5-tunnel-LICENSE.txt`
- Upstream: https://github.com/heiher/hev-socks5-tunnel

## Zeptun

- Version: `1.1.3` at `32f5dde141b125ec0aea732b1c55937e7993b189`
- Purpose: optional native TUN-to-SOCKS processing for Android VPN sessions
- License: MIT
- Bundled license: `third_party/zeptun-LICENSE.txt`
- Build instructions: [Zeptun on Android](core/zeptun/README.md)
- Upstream: https://github.com/Noisemux/zeptun

## Cloudflare quiche

- Purpose: QUIC / HTTP/3 used by the WARP MASQUE path
- License: BSD-2-Clause
- License text: `core/quiche/COPYING` (bundled with the vendored source)
- Location: `core/quiche/`
- Upstream: https://github.com/cloudflare/quiche

## Aether transport and PoW core (vendored)

- Purpose: outer WARP / MASQUE / WireGuard hop for the PoW engine
- License: GNU Affero General Public License v3
- License text and trademark notice: `core/aether/LICENSE` and
  `core/aether/TRADEMARK.md`
- Location: `core/aether/` (plus `core/quiche/` for QUIC)

The YosraVpn integration and application-owned additions are licensed under
Apache-2.0 as stated in the repository `LICENSE`. The upstream license text and
notices bundled in this component remain applicable to upstream material.

## Direct core

- Artifact: `libDirect.so` for Engine 4, with a separate Android JNI bridge
- Location: `core/direct/`, with shared transport sources in `core/aether/`
- Project license: Apache-2.0 (see the repository `LICENSE`)
- Upstream material: retains its original authorship, copyright notices, and
  licenses, as documented by the notices and license files bundled in this
  distribution

## Psiphon tunnel-core

- Purpose: inner circumvention hop for the PoW engine (`psiphontunnel-2.0.44.aar`)
- License: GNU GPL v3
- Bundled AAR: `app/libs/psiphontunnel-2.0.44.aar`
- Upstream: https://github.com/Psiphon-Labs/psiphon-tunnel-core

## Direct engine method

The manual ClientHello fragmentation presets are adapted from
[patterniha/Serverless-for-Iran](https://github.com/patterniha/Serverless-for-Iran).
The app generates the Xray config in Kotlin.

## ByeDPI

- Version: `v0.17.3` at `7efde1b1296eaaa187b70e951894dde17527489c`
- Purpose: optional loopback SOCKS outbounds for OOB and SNI-aware TLS record
  fragmentation in the Direct engine
- License: MIT
- Bundled license: `app/src/main/assets/byedpi-LICENSE.txt`
- Build script: `scripts/vendor-byedpi.ps1`
- Upstream: https://github.com/hufrea/byedpi

## OpenVPN for Android

The optional Direct VPN Gate exit uses the unmodified OpenVPN 2 executable and
library from [OpenVPN for Android 0.7.69](https://github.com/schwabe/ics-openvpn/releases/tag/v0.7.69).
The [corresponding source and build configuration](https://github.com/schwabe/ics-openvpn/tree/v0.7.69)
include OpenVPN and its linked dependencies. The release archive digest is pinned
in `core/direct/prepare-vpngate.py`. Upstream license texts accompany the app in
`assets/licenses/openvpn-android.html`.

## Direct preset license compatibility

The upstream [Serverless-for-Iran GPLv3 license](https://github.com/patterniha/Serverless-for-Iran/blob/main/LICENSE)
and [MITM-DomainFronting GPLv3 license](https://github.com/patterniha/MITM-DomainFronting/blob/main/LICENSE)
remain applicable to any incorporated material from those projects, including
historical Direct preset adaptations. Their original authorship is retained.
Those GPLv3 materials remain under GPLv3 and are not relicensed by the
Apache-2.0 license applying to YosraVpn's own contributions.

## lyrebird

- Version: `lyrebird-0.8.1`
- Purpose: Tor pluggable transports obfs4, snowflake and meek_lite
  (`liblyrebird.so`, built in CI from pinned official source; see
  `scripts/build-pluggable-transports.sh`)
- License: BSD-3-Clause (some files GPL-3.0-or-later, as marked upstream)
- Upstream: https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird

## Conjure

- Version: PT client commit `0090962226b82aa4a8fc38506f9b98de67d0781e` (library v0.9.1)
- Purpose: Conjure refraction-networking pluggable transport client
  (`libconjure.so`, built in CI from pinned official source; see
  `scripts/build-pluggable-transports.sh`)
- License: Apache License 2.0
- Upstream: https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/conjure
