<div align="center">

<img width="192" height="192" alt="YosraVpn" src="./icon.png" />

# YosraVpn — Android

**Multiple connection engines in one bilingual (Persian/English) app: Xray with one-tap auto configs, Tor with multi-transport bridges, the PoW engine and the Direct engine**

![Android](https://img.shields.io/badge/Android-7.0%2B-green?style=flat-square&logo=android&logoColor=white)
![targetSdk](https://img.shields.io/badge/targetSdk-35-blue?style=flat-square)
![Kotlin](https://img.shields.io/badge/Kotlin-Compose-purple?style=flat-square&logo=kotlin)

[فارسی](./README.md) · **English**

</div>

---

## Overview

YosraVpn is an Android client with several independent connection engines, all sharing one emerald-and-gold YosraVpn interface:

- **Xray engine** — one-tap auto configs and profile management
- **Tor engine** — WebTunnel, obfs4, Snowflake, meek_lite and Conjure bridges, plus exit-country selection

### Tor bridges and automatic selection

Bridges are gathered from several sources: the bundled WebTunnel list, the
Tor Browser default bridges (obfs4/Snowflake/meek_lite), lines you paste
yourself, and a daily refresh from the Tor Project Moat API (or your own
URL) fetched through Tor itself. At connect time all sources are merged,
deduplicated and ranked by per-network history (success/failure, latency
and measured throughput) so the best bridges are tried first.
obfs4, Snowflake and meek_lite run through lyrebird (`liblyrebird.so`) and
Conjure through its own client (`libconjure.so`); both binaries are built in
CI from pinned official sources (see `BINARIES.md`), not stored in Git.
In Tor settings you can leave the bridge transport on Automatic (recommended) or pin one transport (WebTunnel/obfs4/Snowflake/meek/Conjure); if the pinned transport is unusable, connect falls back to automatic.
- **PoW engine** — layered tunnel (WARP / Psiphon)
- **Direct engine** — direct connection with advanced ClientHello settings

Shared features: device VPN mode or local SOCKS5 proxy, per-app bypass, home-screen widget, Quick Settings tile, live logs, route speed test, settings backup, and a Persian/English UI.

## Which APK should I download?

All builds require Android 7.0 or newer:

| File | Use |
|---|---|
| `YosraVpn-<version>-arm64-v8a.apk` | 64-bit phones (almost everything from 2017 on) — recommended |
| `YosraVpn-<version>-armeabi-v7a.apk` | Older 32-bit phones |
| `YosraVpn-<version>-universal.apk` | Every CPU architecture in one file (largest) |
| `YosraVpn-<version>-x86_64.apk` / `-x86.apk` | Emulators only |

## Building from source

Requires JDK 17 and the Android SDK (platform 35, build-tools 35.0.0, NDK 26.3.11579264, CMake 3.22.1).

```bash
./gradlew :app:assembleRelease
```

The application ID is `com.yosra.vpn`. Release signing needs a `signing.properties` file (kept outside the repository) with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`; without it, build the installable debug variant:

```bash
./gradlew :app:assembleDebug
```

## Modified version and legal notice

YosraVpn is a **modified version** (new user interface, name, application ID and branding) and is not the original/official release of the upstream project.

This program is licensed under the **Apache License, Version 2.0**; see [`LICENSE`](./LICENSE). It is maintained collectively by **The YosraVpn Contributors**. Bundled third-party components and their licenses are listed in [`THIRD_PARTY_NOTICES.md`](./THIRD_PARTY_NOTICES.md), with the corresponding license texts preserved in `third_party/` and the component directories noted there.

## Disclaimer

This software is provided "as is", without warranty of any kind. Use is subject to the laws of your jurisdiction and is your own responsibility.
