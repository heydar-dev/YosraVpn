#!/usr/bin/env bash
# Build the Tor pluggable-transport plugin binaries from pinned official
# sources and place them where the app expects them:
#
#   app/src/main/jniLibs/<abi>/liblyrebird.so   (obfs4, snowflake, meek_lite)
#   app/src/main/jniLibs/<abi>/libconjure.so    (conjure)
#
# These binaries are NOT stored in Git or in the source-parts archive; CI
# builds them on every run (see .github/workflows/build.yml, BINARIES.md).
# Locally you need: git, Go >= 1.22, and an Android NDK (ANDROID_NDK_HOME or
# ANDROID_HOME with an ndk/ directory). The script is idempotent: re-running
# it rebuilds and overwrites the same outputs. It fails loudly on any error
# and prints the sha256 of every output.
set -euo pipefail

# --- Pinned upstream versions (verified tags) -------------------------------
LYREBIRD_REPO="https://gitlab.torproject.org/tpo/anti-censorship/pluggable-transports/lyrebird.git"
LYREBIRD_TAG="lyrebird-0.8.1"
CONJURE_REPO="https://github.com/refraction-networking/conjure.git"
CONJURE_TAG="v0.9.1"
# Minimum Android API for the native binaries (app minSdk is 24 / Android 7).
API_LEVEL="${API_LEVEL:-24}"

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
JNI_DIR="$ROOT/app/src/main/jniLibs"
WORK_DIR="${PT_BUILD_DIR:-$ROOT/.pt-build}"

die() { echo "ERROR: $*" >&2; exit 1; }

command -v git >/dev/null || die "git not found"
command -v go >/dev/null || die "go not found (need Go >= 1.22)"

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
    if [ -d "$dir/.git" ]; then
        git -C "$dir" fetch --depth 1 origin "refs/tags/$tag:refs/tags/$tag" \
            || die "fetching $tag from $repo failed"
        git -C "$dir" checkout -q "refs/tags/$tag" || die "checkout $tag failed"
    else
        git clone --depth 1 --branch "$tag" "$repo" "$dir" \
            || die "cloning $repo at $tag failed"
    fi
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
        GOOS=android GOARCH="$goarch" GOARM="$goarm" \
        CGO_ENABLED=1 CC="$cc" \
        go build -trimpath \
            -ldflags "-s -w -extldflags=-Wl,-z,max-page-size=16384" \
            -o "$JNI_DIR/$abi/$out" "$pkg"
    ) || die "building $out for $abi failed"
    [ -s "$JNI_DIR/$abi/$out" ] || die "$out for $abi was not produced"
}

for entry in "${ABIS[@]}"; do
    IFS=: read -r abi goarch goarm prefix <<<"$entry"
    build_one "$WORK_DIR/lyrebird" "./cmd/lyrebird" "liblyrebird.so" "$abi" "$goarch" "$goarm" "$prefix"
    build_one "$WORK_DIR/conjure" "./cmd/conjure-client" "libconjure.so" "$abi" "$goarch" "$goarm" "$prefix"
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
