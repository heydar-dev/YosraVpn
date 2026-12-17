<div align="center">

<img width="192" height="192" alt="YosraVpn" src="./docs/logo.svg" />

# YosraVpn

**A free Android VPN that needs no config — four connection engines in one bilingual (Persian/English) app**

![Android](https://img.shields.io/badge/Android-7.0%2B-green?style=flat-square&logo=android&logoColor=white)
![targetSdk](https://img.shields.io/badge/targetSdk-35-blue?style=flat-square)
![Kotlin](https://img.shields.io/badge/Kotlin-Compose-purple?style=flat-square&logo=kotlin)
![License](https://img.shields.io/badge/License-Apache--2.0-orange?style=flat-square)

[فارسی](./README.md) · **English**

</div>

---

## Overview

YosraVpn is a free Android VPN that needs no config and no account: install the app, pick an engine, and connect. Four independent engines share one emerald-and-gold interface, so if one method does not work on your network you can simply try another.

## Engines and features

- **Xray** — one-tap auto configs from free sources, plus profile management (VLESS, VMess, Trojan, Shadowsocks, WireGuard, Reality)
- **Tor** — WebTunnel, obfs4, Snowflake, meek_lite and Conjure bridges with automatic best-bridge selection and exit-country choice
- **PoW** — layered WARP + Psiphon tunnel, no config needed
- **Direct** — direct connection with advanced ClientHello settings

Shared features: device VPN mode or local SOCKS5 proxy, per-app bypass, home-screen widget, Quick Settings tile, live logs, route speed test, settings backup, and a Persian/English UI.

### Tor bridges and automatic selection

Bridges are gathered from several sources: the bundled WebTunnel list, the
Tor Browser default bridges (obfs4/Snowflake/meek_lite), lines you paste
yourself, and a daily refresh from the Tor Project Moat API (or your own
URL) fetched through Tor itself. At connect time all sources are merged,
deduplicated and ranked by per-network history (success/failure, latency
and measured throughput) so the best bridges are tried first.
obfs4, Snowflake and meek_lite run through lyrebird (`liblyrebird.so`) and
Conjure through its own client (`libconjure.so`); both binaries are built in
CI from pinned official sources (see [`BINARIES.md`](./BINARIES.md)), not stored in Git.
In Tor settings you can leave the bridge transport on Automatic (recommended) or pin one transport (WebTunnel/obfs4/Snowflake/meek/Conjure); if the pinned transport is unusable, connect falls back to automatic.

## Download and install

Get the latest version from the [Releases](https://github.com/heydar-dev/YosraVpn/releases) page. All builds require Android 7.0 or newer:

| File | Use |
|---|---|
| `YosraVpn-<version>-arm64-v8a.apk` | 64-bit phones (almost everything from 2017 on) — **recommended** |
| `YosraVpn-<version>-armeabi-v7a.apk` | Older 32-bit phones |
| `YosraVpn-<version>-universal.apk` | Every CPU architecture in one file (largest) |
| `YosraVpn-<version>-x86_64.apk` / `-x86.apk` | Emulators only |

Download the APK and install it; if Android warns about installing from an unknown source, allow installs for your browser or file manager.

## How to use

1. Open the app and pick one of the four engines (Xray auto-config or PoW are the simplest starting points).
2. Tap connect and approve Android's VPN permission.
3. If it does not connect on your network, try another engine; in Tor, Automatic mode picks the best bridge for you.
4. If needed, use App Bypass to choose which apps go through the tunnel and which connect directly.

## Privacy

- No account and no sign-up.
- The app contains no analytics or tracking SDKs; settings and logs stay on your device.
- Your traffic goes through the engine you chose (for example the Tor network, an Xray config server, or WARP/Psiphon); each of those networks works as it normally does, and this app adds nothing on top.

## Building from source

Requires JDK 17 and the Android SDK (platform 35, build-tools 35.0.0, NDK 26.3.11579264, CMake 3.22.1). Official builds run in GitHub Actions; large binaries are restored from the `source-parts/` archive and the lyrebird/conjure binaries are built in CI from official sources (see [`BINARIES.md`](./BINARIES.md)).

```bash
./gradlew :app:assembleDebug
```

The application ID is `com.yosra.vpn`. Release signing needs a `signing.properties` file (kept outside the repository) with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`:

```bash
./gradlew :app:assembleRelease
```

## Modified version and legal notice

YosraVpn is a **modified version** (new user interface, name, application ID and branding) and is not the original/official release of the upstream project.

This program is licensed under the **Apache License, Version 2.0**; see [`LICENSE`](./LICENSE). It is maintained collectively by **The YosraVpn Contributors**. Bundled third-party components and their licenses are listed in [`THIRD_PARTY_NOTICES.md`](./THIRD_PARTY_NOTICES.md), with the corresponding license texts preserved in `third_party/` and the component directories noted there.

## Disclaimer

This software is provided "as is", without warranty of any kind. Use is subject to the laws of your jurisdiction and is your own responsibility.

## Donate ❤️

YosraVpn is free and will stay free. If you like the app and would like to support its continued development, you can donate with cryptocurrency:

> **Tether (USDT) on the TRC20 network:**
>
> ```
> TLotKcGDa6FLmxnHgs2DGxZJ1eDuJ2GJWy
> ```
>
> Please send only on the TRC20 network.
>

Any amount, however small, helps keep the project going. Thank you for your support! 🙏
