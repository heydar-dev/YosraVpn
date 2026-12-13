#!/usr/bin/env bash
set -euo pipefail

usage() {
  printf 'Usage: %s [--password-file FILE] INPUT_APK [OUTPUT_APK]\n' "$(basename "$0")" >&2
  exit 2
}

password_file=""
if [[ "${1:-}" == "--password-file" ]]; then
  [[ $# -ge 2 ]] || usage
  password_file=$2
  shift 2
fi
[[ $# -ge 1 && $# -le 2 ]] || usage

input=$1
output=${2:-}
if [[ -z "$output" ]]; then
  base=${input%.apk}
  output="${base}-signed.apk"
fi

script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
repo_dir=$(cd -- "$script_dir/.." && pwd)
keystore=${YOSRA_KEYSTORE_FILE:-"$script_dir/yosra-release.jks"}
alias_name=${YOSRA_KEYSTORE_ALIAS:-yosra}

[[ -f "$input" ]] || { printf 'error: input APK not found: %s\n' "$input" >&2; exit 1; }
[[ -f "$keystore" ]] || { printf 'error: keystore not found: %s\n' "$keystore" >&2; exit 1; }

if [[ -z "${YOSRA_KEYSTORE_PASS:-}" ]]; then
  [[ -n "$password_file" ]] || {
    printf 'error: set YOSRA_KEYSTORE_PASS or pass --password-file FILE\n' >&2
    exit 1
  }
  [[ -f "$password_file" ]] || { printf 'error: password file not found: %s\n' "$password_file" >&2; exit 1; }
  IFS= read -r YOSRA_KEYSTORE_PASS < "$password_file" || true
  [[ -n "$YOSRA_KEYSTORE_PASS" ]] || { printf 'error: password file is empty\n' >&2; exit 1; }
fi
export YOSRA_KEYSTORE_PASS

find_sdk_roots() {
  local root
  for root in "${ANDROID_SDK_ROOT:-}" "${ANDROID_HOME:-}" "$HOME/Android/Sdk"; do
    [[ -n "$root" && -d "$root/build-tools" ]] && printf '%s\n' "$root"
  done | awk '!seen[$0]++'
}

sdk_tools() {
  local root version bin apksigner zipalign
  while IFS= read -r root; do
    while IFS= read -r bin; do
      version=$(basename "$(dirname "$bin")")
      apksigner="$bin/apksigner"
      zipalign="$bin/zipalign"
      if [[ -x "$apksigner" && -x "$zipalign" ]]; then
        printf '%s\t%s\t%s\n' "$version" "$apksigner" "$zipalign"
      fi
    done < <(find "$root/build-tools" -mindepth 1 -maxdepth 1 -type d -print | sort -V)
  done < <(find_sdk_roots)
}

download_build_tools() {
  local cache=${YOSRA_BUILD_TOOLS_CACHE:-"$HOME/.cache/yosra-android-build-tools"}
  local zip=$cache/build-tools_r35-linux.zip
  local extracted=$cache/build-tools_r35

  if [[ ! -x "$extracted/bin/apksigner" || ! -x "$extracted/bin/zipalign" ]]; then
    mkdir -p "$cache"
    command -v curl >/dev/null 2>&1 || { printf 'error: curl is required to download Android build-tools\n' >&2; exit 1; }
    command -v unzip >/dev/null 2>&1 || { printf 'error: unzip is required to extract Android build-tools\n' >&2; exit 1; }
    if [[ ! -s "$zip" ]]; then
      curl --fail --location --retry 3 --output "$zip" https://dl.google.com/android/repository/build-tools_r35-linux.zip
    fi
    rm -rf "$extracted.tmp"
    mkdir -p "$extracted.tmp"
    unzip -q "$zip" -d "$extracted.tmp"
    source_dir=$(find "$extracted.tmp" -mindepth 1 -maxdepth 1 -type d -print | sort | head -n 1)
    [[ -n "$source_dir" ]] || { printf 'error: unexpected Android build-tools archive layout\n' >&2; exit 1; }
    rm -rf "$extracted"
    mv "$source_dir" "$extracted"
    rm -rf "$extracted.tmp"
  fi
  printf '%s\t%s\t%s\n' r35 "$extracted/bin/apksigner" "$extracted/bin/zipalign"
}

tools_line=$(sdk_tools | sort -V | tail -n 1)
if [[ -z "$tools_line" ]]; then
  tools_line=$(download_build_tools)
fi
IFS=$'\t' read -r _ apksigner zipalign <<< "$tools_line"

work_dir=$(mktemp -d "${TMPDIR:-/tmp}/yosra-sign.XXXXXX")
trap 'rm -rf "$work_dir"' EXIT
aligned="$work_dir/aligned.apk"

output_dir=$(dirname -- "$output")
mkdir -p "$output_dir"
output=$(cd -- "$output_dir" && pwd)/$(basename -- "$output")
rm -f -- "$output" "$output.idsig"

cp -- "$input" "$aligned"
"$zipalign" -p 4 "$aligned" "$work_dir/aligned-out.apk"
mv -- "$work_dir/aligned-out.apk" "$aligned"
"$apksigner" sign \
  --ks "$keystore" \
  --ks-key-alias "$alias_name" \
  --ks-pass env:YOSRA_KEYSTORE_PASS \
  --key-pass env:YOSRA_KEYSTORE_PASS \
  --v4-signing-enabled true \
  --out "$output" \
  "$aligned"

"$apksigner" verify --verbose "$output"
verify_output=$("$apksigner" verify --print-certs "$output")
printf '%s\n' "$verify_output"

dn=$(printf '%s\n' "$verify_output" | grep -m1 -E '^(Signer #1 certificate DN|V[0-9.]+ Signer: certificate DN): ' | sed -E 's/^(Signer #1 certificate DN|V[0-9.]+ Signer: certificate DN): //')
sha256=$(printf '%s\n' "$verify_output" | grep -m1 -E '^(Signer #1 certificate SHA-256 digest|V[0-9.]+ Signer: certificate SHA-256 digest): ' | sed -E 's/^(Signer #1 certificate SHA-256 digest|V[0-9.]+ Signer: certificate SHA-256 digest): //')
[[ -n "$dn" && -n "$sha256" ]] || { printf 'error: could not read signer certificate details\n' >&2; exit 1; }
printf 'Signer DN: %s\n' "$dn"
printf 'Signer SHA-256 fingerprint: %s\n' "$sha256"
printf 'Signed APK: %s\n' "$output"
[[ -f "$output.idsig" ]] && printf 'V4 signature: %s\n' "$output.idsig"
