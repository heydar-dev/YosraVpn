# Binary dependencies

The text source code of YosraVpn lives in this repository as normal files.
Large binary dependencies are not stored as loose files in Git:

- `app/src/main/jniLibs/` — native `.so` libraries per ABI (~220 MB)
- `app/libs/` — `libv2ray-native-tun.aar`, `psiphontunnel-2.0.44.aar` (~99 MB)
- `core/android-libs/` — prebuilt native libraries (~47 MB)
- `icon.png`

They are carried in the split archive under `source-parts/` and restored
automatically by CI (`.github/workflows/build.yml`) before building.

To build locally, restore them once from the repository root:

```bash
cat source-parts/YosraVpn-source.zip.part* > YosraVpn-source.zip
sha256sum -c source-parts/YosraVpn-source.zip.sha256
unzip -o YosraVpn-source.zip 'app/src/main/jniLibs/*' 'app/libs/*' 'core/android-libs/*' 'icon.png'
rm YosraVpn-source.zip
```

When a binary dependency changes, refresh the split archive in
`source-parts/` and its `.sha256` file in the same commit.
