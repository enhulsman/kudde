#!/usr/bin/env bash
# Prints the CI cache key for the libghostty-vt builds that
# scripts/build-ghostty.sh writes to build/ghostty/ for the given targets. The
# key names the Ghostty commit, the Zig version and the targets, and ends in
# the build script's SHA-256, so any edit to the script (build flags, the NDK
# path, the copy steps) builds afresh. Targets may come in any order.
#
# Usage: scripts/ghostty-cache-key.sh <target>...
#   targets as scripts/build-ghostty.sh takes them
# Tests: scripts/test-ghostty-cache-key.sh.
set -euo pipefail

usage() {
  echo "usage: $0 <aarch64-linux-android|x86_64-linux-android|x86_64-linux-gnu>..." >&2
  exit 2
}

(($#)) || usage
for target in "$@"; do
  case "$target" in
    aarch64-linux-android | x86_64-linux-android | x86_64-linux-gnu) ;;
    *) usage ;;
  esac
done

script=$(cd "$(dirname "$0")" && pwd)/build-ghostty.sh
pin() {
  local value
  value=$(sed -n "s/^$1=\([0-9A-Za-z.]\{1,\}\)\$/\1/p" "$script")
  [[ -n $value ]] || {
    echo "no $1= line in $script" >&2
    exit 1
  }
  printf '%s' "$value"
}
ghostty_hash=$(pin ghostty_hash)
zig_version=$(pin zig_version)
script_sha=$(sha256sum "$script" | cut -c1-16)
targets=$(printf '%s\n' "$@" | sort -u | paste -sd+ -)

echo "ghostty-vt-$targets-ghostty-$ghostty_hash-zig-$zig_version-script-$script_sha"
