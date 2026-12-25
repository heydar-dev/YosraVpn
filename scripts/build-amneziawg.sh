#!/usr/bin/env bash
# Builds libamneziawg.so (amneziawg-go JNI device, third_party/awg-jni)
# for every ABI into app/src/main/jniLibs/<abi>/.
set -euo pipefail
cd "$(dirname "$0")/.."
NDK="${ANDROID_NDK_HOME:?ANDROID_NDK_HOME must point at the NDK}"
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
export CGO_ENABLED=1
export GOOS=android
build() {
  local abi="$1" goarch="$2" cc="$3" extra="${4:-}"
  mkdir -p "app/src/main/jniLibs/$abi"
  echo "== $abi ($goarch) =="
  (cd third_party/awg-jni && GOARCH="$goarch" GOARM="$extra" CC="$TOOLCHAIN/$cc" \
    go build -buildmode=c-shared -trimpath -ldflags="-s -w" \
    -o "../../app/src/main/jniLibs/$abi/libamneziawg.so" .)
  rm -f "app/src/main/jniLibs/$abi/libamneziawg.h"
  ls -la "app/src/main/jniLibs/$abi/libamneziawg.so"
}
build arm64-v8a arm64 aarch64-linux-android24-clang
build armeabi-v7a arm armv7a-linux-androideabi24-clang 7
build x86_64 amd64 x86_64-linux-android24-clang
build x86 386 i686-linux-android24-clang
