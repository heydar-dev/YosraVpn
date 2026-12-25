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

- Purpose: lightweight TUN-to-SOCKS pipe for Tor and EoW device tunnels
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

## Aether transport and EoW core (vendored)

- Purpose: outer WARP / MASQUE / WireGuard hop for the EoW engine, including the Riseup / VPN Gate OpenVPN TUN stack (`aether_gate_stack`)
- License: GNU Affero General Public License v3
- License text and trademark notice: `core/aether/LICENSE` and
  `core/aether/TRADEMARK.md`
- Location: `core/aether/` (plus `core/quiche/` for QUIC)

The YosraVpn integration and application-owned additions are licensed under
Apache-2.0 as stated in the repository `LICENSE`. The upstream license text and
notices bundled in this component remain applicable to upstream material.

## Aether (official binary, EoW carrier)

- Version: `v2.5.0`
- Tag: `v2.5.0` (annotated tag object
  `4998cc018ed2bcc9bd059020b39cef328f3f02c8`)
- Commit: `88393a60b4976f334446ce59f125fa7426fa4ec7`
- Purpose: WARP / MASQUE carrier for the EoW engine, run as a separate
  child process (`libaether.so` in the APK, executed from the app's native
  library directory; it is an executable, not a JNI library)
- License: GNU Affero General Public License v3 (AGPL-3.0) — this applies
  to the Aether binary; YosraVpn itself remains Apache-2.0
- Source: https://github.com/CluvexStudio/Aether/tree/v2.5.0
- Release: https://github.com/CluvexStudio/Aether/releases/tag/v2.5.0
- Bundled license texts: `assets/licenses/aether-LICENSE.txt` (the AGPL
  text, `LICENSES/aether-LICENSE.txt` in the official archive) and
  `assets/licenses/aether-THIRD-PARTY-NOTICES.txt` (notices for Aether's
  own third-party dependencies, `LICENSES/THIRD-PARTY-NOTICES.txt` in the
  official archive), installed by CI from the checksum-verified archive
- Minimum Android: 10 (API 29), as built upstream; EoW is unavailable on
  Android 7–9, where the Xray and Tor engines remain available

The binary is the official, unmodified release build. CI downloads the
Android archives below from the official release, verifies the pinned
sha256, and ships only the `aether` executable from each archive. The
archives' `pt/` helpers (`psiphon-tunnel-core`, `lyrebird`) are not
shipped: YosraVpn keeps its own Psiphon and its own Tor pluggable
transports.

Official archive sha256:

```text
aether-android-arm64.tar.gz   24e5ada7cab528da4c876c6686c3b67f3500a70e4a146139f18a620800c12c5f
aether-android-armv7.tar.gz   15b30531c8357da2181f693cd4d5cc99f17db03b1b8c0f1f3493b41e73ea4581
aether-android-x86_64.tar.gz  5e821701ff77fb083f36101e3a7ed8417a38c407e204e5ff4b270c08221652df
```

Bundled `libaether.so` (the archive's `aether` executable) sha256:

```text
arm64-v8a   116ba398d5fd83fd95732293a233ba5a5c25753620f1678ccbd096501cef72a1
armeabi-v7a 5848b79c6a691f088cd09989031ea5dce1108ab35f40ac6085d7ecbfe32530a6
x86_64      a58d55fbb3d0bf518783bc8705b14095a6596aeee13cecb14db17b0061bef6b0
```

## Psiphon tunnel-core

- Purpose: inner circumvention hop for the EoW engine (`psiphontunnel-2.0.44.aar`)
- License: GNU GPL v3
- Bundled AAR: `app/libs/psiphontunnel-2.0.44.aar`
- Upstream: https://github.com/Psiphon-Labs/psiphon-tunnel-core

## amneziawg-go

- Version: `v1.0.4`
- Purpose: AmneziaWG personal-config engine (`libamneziawg.so`, built in CI
  from `third_party/awg-jni`; WireGuard device with Amnezia obfuscation)
- License: MIT
- Bundled license: `third_party/amneziawg-go-LICENSE.txt`
- Upstream: https://github.com/amnezia-vpn/amneziawg-go

## OpenVPN3 (tim06 Android library)

- Version: `io.github.tim06:openvpn:1.1.3`, `io.github.tim06:basevpnprotocols:1.1.1`
- Purpose: OpenVPN personal-config engine (`libovpn3.so`, OpenVPN 3 client
  core driven by YosraVpn's own VpnService)
- License: Apache License 2.0 (library); OpenVPN 3 core is AGPL-3.0
- Upstream: https://github.com/tim06/openvpn3-android,
  https://github.com/OpenVPN/openvpn3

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
