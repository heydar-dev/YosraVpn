# Binary dependencies

The text source code of YosraVpn lives in this repository as normal files.
Large binary dependencies are not stored as loose files in Git:

- `app/src/main/jniLibs/` — native `.so` libraries per ABI (~220 MB)
- `app/libs/` — `libv2ray-native-tun.aar`, `psiphontunnel-2.0.44.aar` (~99 MB)
- `icon.png`

They are carried in the split archive under `source-parts/` and restored
automatically by CI (`.github/workflows/build.yml`) before building.

To build locally, restore them once from the repository root:

```bash
cat source-parts/YosraVpn-source.zip.part* > YosraVpn-source.zip
sha256sum -c source-parts/YosraVpn-source.zip.sha256
unzip -o YosraVpn-source.zip 'app/src/main/jniLibs/*' 'app/libs/*' 'icon.png'
rm YosraVpn-source.zip
```

When a binary dependency changes, refresh the split archive in
`source-parts/` and its `.sha256` file in the same commit.

## Pluggable-transport plugins (built in CI, not in source-parts)

`liblyrebird.so` (obfs4, snowflake, meek_lite) and `libconjure.so` (conjure)
are **not** in the `source-parts/` archive. CI builds them from pinned
official sources on every run, after restoring the archive and before the
Gradle build:

- lyrebird `lyrebird-0.8.1` — https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird
- conjure PT client `0090962226b82aa4a8fc38506f9b98de67d0781e` — https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/conjure (`client/`, uses refraction-networking/conjure v0.9.1 library)

To build them locally (needs Go >= 1.22 and an Android NDK):

```bash
export ANDROID_NDK_HOME=/path/to/android-ndk
bash scripts/build-pluggable-transports.sh
```

This writes `liblyrebird.so` and `libconjure.so` into
`app/src/main/jniLibs/<abi>/` for arm64-v8a, armeabi-v7a, x86_64 and x86,
and prints their sha256 sums. WebTunnel keeps using the bundled
`libwebtunnel.so` from the archive.


## Official Aether core (fetched in CI, not in source-parts)

`libaether.so` is the official unmodified Aether v2.5.0 binary
(https://github.com/CluvexStudio/Aether), run as a child process for the
EoW MASQUE/WARP carrier. It is **not** stored in Git or in `source-parts/`:
CI downloads the official Android release archive for each ABI
(arm64-v8a, armeabi-v7a, x86_64), verifies its pinned sha256, and installs
the binary byte-identical as `app/src/main/jniLibs/<abi>/libaether.so`,
together with the official `LICENSES/` texts. See `THIRD_PARTY_NOTICES.md`
for the exact release, commit and licence (AGPL-3.0-only for the core;
YosraVpn itself stays Apache-2.0). The core needs Android 10+ (API 29).
