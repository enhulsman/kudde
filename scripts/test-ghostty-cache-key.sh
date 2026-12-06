#!/usr/bin/env bash
# Tests for scripts/ghostty-cache-key.sh: the CI cache key for build/ghostty
# must change whenever the library it holds would come out different.
#
# Usage: scripts/test-ghostty-cache-key.sh
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
failures=0
count=0

# A scratch scripts/ directory: the key script next to an invented build script
# with the given Zig version and Ghostty commit.
new_scripts() {
  dir="$scratch/s$count"
  mkdir -p "$dir"
  cp "$here/ghostty-cache-key.sh" "$dir/"
  printf '#!/usr/bin/env bash\nzig_version=%s\nzig_name="zig-$zig_version"\nghostty_hash=%s\n' \
    "$1" "$2" > "$dir/build-ghostty.sh"
}

key() {
  "$dir/ghostty-cache-key.sh" "$@" 2>/dev/null
}

fail() {
  echo "FAIL ${FUNCNAME[1]}: $*" >&2
  failures=$((failures + 1))
}

key_names_the_pins_and_targets() {
  count=$((count + 1))
  new_scripts 9.9.9 0123456789abcdef0123456789abcdef01234567
  local k
  k=$(key x86_64-linux-gnu) || { fail "exit $?"; return; }
  [[ $k == *0123456789abcdef0123456789abcdef01234567* ]] || fail "no Ghostty commit in $k"
  [[ $k == *zig-9.9.9* ]] || fail "no Zig version in $k"
  [[ $k == *x86_64-linux-gnu* ]] || fail "no target in $k"
  [[ $k =~ ^[A-Za-z0-9._+-]+$ ]] || fail "unexpected characters in $k"
}

real_script_pins_are_read() {
  count=$((count + 1))
  local k hash zig
  hash=$(sed -n 's/^ghostty_hash=//p' "$here/build-ghostty.sh")
  zig=$(sed -n 's/^zig_version=//p' "$here/build-ghostty.sh")
  k=$("$here/ghostty-cache-key.sh" aarch64-linux-android x86_64-linux-android) || { fail "exit $?"; return; }
  [[ -n $hash && $k == *"$hash"* ]] || fail "no Ghostty commit $hash in $k"
  [[ -n $zig && $k == *"zig-$zig"* ]] || fail "no Zig version $zig in $k"
}

target_order_does_not_matter() {
  count=$((count + 1))
  new_scripts 9.9.9 abc
  [[ $(key aarch64-linux-android x86_64-linux-android) == $(key x86_64-linux-android aarch64-linux-android) ]] ||
    fail "order changed the key"
}

other_targets_other_key() {
  count=$((count + 1))
  new_scripts 9.9.9 abc
  local a b c
  a=$(key x86_64-linux-gnu)
  b=$(key aarch64-linux-android x86_64-linux-android)
  c=$(key aarch64-linux-android)
  [[ $a != "$b" && $b != "$c" && $a != "$c" ]] || fail "same key for other targets: $a $b $c"
}

pin_bump_changes_key() {
  count=$((count + 1))
  new_scripts 9.9.9 abc
  local before
  before=$(key x86_64-linux-gnu)
  new_scripts 9.9.10 abc
  [[ $(key x86_64-linux-gnu) != "$before" ]] || fail "Zig bump kept $before"
  new_scripts 9.9.9 abd
  [[ $(key x86_64-linux-gnu) != "$before" ]] || fail "Ghostty bump kept $before"
}

any_script_edit_changes_key() {
  count=$((count + 1))
  # Build flags, the NDK path and the copy steps live in the script too.
  new_scripts 9.9.9 abc
  local before
  before=$(key x86_64-linux-gnu)
  echo '# -Doptimize=Debug' >> "$dir/build-ghostty.sh"
  [[ $(key x86_64-linux-gnu) != "$before" ]] || fail "edit kept $before"
}

bad_targets_fail() {
  count=$((count + 1))
  new_scripts 9.9.9 abc
  local t
  if key > /dev/null; then fail "no target passed"; fi
  for t in x86_64-apple-darwin '' 'x86_64-linux-gnu x'; do
    if key "$t" > /dev/null; then fail "target '$t' passed"; fi
  done
}

missing_pin_fails() {
  count=$((count + 1))
  new_scripts 9.9.9 abc
  sed -i '/^ghostty_hash=/d' "$dir/build-ghostty.sh"
  if key x86_64-linux-gnu > /dev/null; then fail "no Ghostty commit passed"; fi
  new_scripts 9.9.9 abc
  sed -i '/^zig_version=/d' "$dir/build-ghostty.sh"
  if key x86_64-linux-gnu > /dev/null; then fail "no Zig version passed"; fi
}

for test in key_names_the_pins_and_targets real_script_pins_are_read target_order_does_not_matter \
  other_targets_other_key pin_bump_changes_key any_script_edit_changes_key bad_targets_fail \
  missing_pin_fails; do
  "$test"
done

echo "$((count - failures)) passed, $failures failed"
[[ $failures -eq 0 ]]
