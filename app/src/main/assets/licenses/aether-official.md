# Aether (official binary)

YosraVpn's EoW carrier is the official, unmodified Aether v2.5.0 binary,
shipped in this app as `libaether.so` and run as a separate process.

- Version: v2.5.0
- Tag: v2.5.0 (annotated tag object 4998cc018ed2bcc9bd059020b39cef328f3f02c8)
- Commit: 88393a60b4976f334446ce59f125fa7426fa4ec7
- Source: https://github.com/CluvexStudio/Aether/tree/v2.5.0
- Release: https://github.com/CluvexStudio/Aether/releases/tag/v2.5.0
- License: GNU Affero General Public License v3 (AGPL-3.0). The AGPL
  applies to the Aether binary; YosraVpn itself is Apache-2.0.

License texts bundled with the app, taken by CI from the
checksum-verified official archive:

- `aether-LICENSE.txt` — the AGPL-3.0 text (`LICENSES/aether-LICENSE.txt`
  in the official archive)
- `aether-THIRD-PARTY-NOTICES.txt` — notices for Aether's own third-party
  dependencies (`LICENSES/THIRD-PARTY-NOTICES.txt` in the official
  archive)

The official archive's `pt/` helpers (psiphon-tunnel-core, lyrebird) are
not shipped; YosraVpn uses its own Psiphon and Tor pluggable transports.

Official archive sha256:

```text
aether-android-arm64.tar.gz   24e5ada7cab528da4c876c6686c3b67f3500a70e4a146139f18a620800c12c5f
aether-android-armv7.tar.gz   15b30531c8357da2181f693cd4d5cc99f17db03b1b8c0f1f3493b41e73ea4581
aether-android-x86_64.tar.gz  5e821701ff77fb083f36101e3a7ed8417a38c407e204e5ff4b270c08221652df
```
