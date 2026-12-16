#!/usr/bin/env bash
# Build the Tor pluggable-transport plugin binaries from pinned official
# sources and place them where the app expects them:
#
#   app/src/main/jniLibs/<abi>/liblyrebird.so   (obfs4, snowflake, meek_lite)
#   app/src/main/jniLibs/<abi>/libconjure.so    (conjure)
#
# These binaries are NOT stored in Git or in the source-parts archive; CI
# builds them on every run (see .github/workflows/build.yml, BINARIES.md).
# Locally you need: git, Go (stable; upstream toolchains up to go1.25.1, GOTOOLCHAIN=auto), and an Android NDK (ANDROID_NDK_HOME or
# ANDROID_HOME with an ndk/ directory). The script is idempotent: re-running
# it rebuilds and overwrites the same outputs. It fails loudly on any error
# and prints the sha256 of every output.
set -euo pipefail
set -x
export GOTOOLCHAIN="${GOTOOLCHAIN:-auto}"

# --- Pinned upstream versions (verified tags) -------------------------------
LYREBIRD_REPO="https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird.git"
LYREBIRD_TAG="lyrebird-0.8.1"
# Conjure PT client lives in Tor's pluggable-transports conjure repo (the
# refraction-networking/conjure repo is the station/library, no PT client).
# No release tags upstream, so pin an exact commit.
CONJURE_REPO="https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/conjure.git"
CONJURE_TAG="0090962226b82aa4a8fc38506f9b98de67d0781e"
# Minimum Android API for the native binaries (app minSdk is 24 / Android 7).
API_LEVEL="${API_LEVEL:-24}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JNI_DIR="$ROOT/app/src/main/jniLibs"
WORK_DIR="${PT_BUILD_DIR:-$ROOT/.pt-build}"

die() { echo "ERROR: $*" >&2; exit 1; }

command -v git >/dev/null || die "git not found"
command -v go >/dev/null || die "go not found (need Go (stable; upstream toolchains up to go1.25.1, GOTOOLCHAIN=auto))"

# --- Locate the NDK ----------------------------------------------------------
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK" ] && [ -n "${ANDROID_HOME:-}" ]; then
    # Pick the newest installed NDK under $ANDROID_HOME/ndk.
    NDK="$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -n 1 || true)"
fi
[ -n "$NDK" ] && [ -d "$NDK" ] || die "Android NDK not found; set ANDROID_NDK_HOME"
case "$(uname -s)" in
    Linux)  HOST_TAG="linux-x86_64" ;;
    Darwin) HOST_TAG="darwin-x86_64" ;;
    *)      die "unsupported host OS: $(uname -s)" ;;
esac
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin"
[ -d "$TOOLCHAIN" ] || die "NDK toolchain not found at $TOOLCHAIN"
echo "Using NDK: $NDK"
go version

# --- Fetch pinned sources ----------------------------------------------------
fetch() { # repo tag dir
    local repo="$1" tag="$2" dir="$3"
    if [ ! -d "$dir/.git" ]; then
        git clone "$repo" "$dir" || die "cloning $repo failed"
    fi
    git -C "$dir" fetch --depth 1 origin "$tag" \
        || git -C "$dir" fetch origin || die "fetching $tag from $repo failed"
    git -C "$dir" checkout -q "$tag" || die "checkout $tag failed"
    echo "$dir @ $tag ($(git -C "$dir" rev-parse --short HEAD))"
}

mkdir -p "$WORK_DIR"
fetch "$LYREBIRD_REPO" "$LYREBIRD_TAG" "$WORK_DIR/lyrebird"
fetch "$CONJURE_REPO" "$CONJURE_TAG" "$WORK_DIR/conjure"

# --- Cross-compile -----------------------------------------------------------
# abi:GOARCH:GOARM:clang-target-prefix
ABIS=(
    "arm64-v8a:arm64::aarch64-linux-android"
    "armeabi-v7a:arm:7:armv7a-linux-androideabi"
    "x86_64:amd64::x86_64-linux-android"
    "x86:386::i686-linux-android"
)

build_one() { # srcdir pkg outname abi goarch goarm clangprefix
    local src="$1" pkg="$2" out="$3" abi="$4" goarch="$5" goarm="$6" prefix="$7"
    local cc="$TOOLCHAIN/${prefix}${API_LEVEL}-clang"
    [ -x "$cc" ] || die "compiler not found: $cc"
    mkdir -p "$JNI_DIR/$abi"
    echo "Building $out for $abi ..."
    (
        cd "$src"
        export GOOS=android GOARCH="$goarch" CGO_ENABLED=1 CC="$cc"
        if [ -n "$goarm" ]; then export GOARM="$goarm"; else unset GOARM || true; fi
        # -checklinkname=0: lyrebird's anet dependency linknames net.zoneCache,
        # which newer Go linkers reject ("invalid reference to net.zoneCache").
        # Tor Browser builds lyrebird the same way.
        go build -trimpath \
            -ldflags "-s -w -checklinkname=0 -extldflags=-Wl,-z,max-page-size=16384" \
            -o "$JNI_DIR/$abi/$out" "$pkg"
    ) || die "building $out for $abi failed"
    [ -s "$JNI_DIR/$abi/$out" ] || die "$out for $abi was not produced"
}

for entry in "${ABIS[@]}"; do
    IFS=: read -r abi goarch goarm prefix <<<"$entry"
    build_one "$WORK_DIR/lyrebird" "./cmd/lyrebird" "liblyrebird.so" "$abi" "$goarch" "$goarm" "$prefix"
    build_one "$WORK_DIR/conjure" "./client" "libconjure.so" "$abi" "$goarch" "$goarm" "$prefix"
done

echo
echo "Pluggable-transport binaries:"
for entry in "${ABIS[@]}"; do
    abi="${entry%%:*}"
    for lib in liblyrebird.so libconjure.so; do
        sha256sum "$JNI_DIR/$abi/$lib"
    done
done
echo "Done: liblyrebird.so (obfs4/snowflake/meek_lite) + libconjure.so (conjure) for ${#ABIS[@]} ABIs."
