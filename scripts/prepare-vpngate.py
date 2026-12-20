# YosraVpn EoW exit
# Part of YosraVpn.
# Licensed under the YosraVpn license; see LICENSE.
# Copyright (c) 2026 YosraVpn contributors
# SPDX-License-Identifier: Apache-2.0
# Third-party rights and attributions are preserved.

"""Install the pinned OpenVPN for Android executable used by the EoW Riseup / VPN Gate exits."""
import hashlib
from pathlib import Path
import sys
import urllib.request
import zipfile

root = Path(__file__).resolve().parents[1]
version = "0.7.69"
archive = Path(sys.argv[1]) if len(sys.argv) > 1 else root / "build/gate-deps/openvpn-android.apk"
if not archive.exists():
    archive.parent.mkdir(parents=True, exist_ok=True)
    urllib.request.urlretrieve(f"https://github.com/schwabe/ics-openvpn/releases/download/v{version}/ics-openvpn-{version}.apk", archive)
if hashlib.sha256(archive.read_bytes()).hexdigest() != "883b90c4640c94ed3fc1fb6e078341d85276fb66cecb277cb8cd4c3ba4426efb":
    raise SystemExit("Unexpected OpenVPN for Android release digest")
with zipfile.ZipFile(archive) as apk:
    for abi in ("arm64-v8a", "armeabi-v7a", "x86_64"):
        for name in ("libovpnexec.so", "libopenvpn.so"):
            dest = root / "app/src/main/jniLibs" / abi / name
            dest.write_bytes(apk.read(f"lib/{abi}/{name}"))
