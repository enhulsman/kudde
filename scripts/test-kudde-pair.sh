#!/usr/bin/env bash
# Tests for scripts/kudde-pair.sh (openspec/changes/qr-pairing, design D1 and
# D4). Every program the script calls is a stand-in on a PATH of its own, so
# nothing real is read: no host keys, no network, no qrencode.
#
# Usage: scripts/test-kudde-pair.sh
set -euo pipefail

pair=$(cd "$(dirname "$0")" && pwd)/kudde-pair.sh
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
failures=0
count=0

# The few real tools the script may use, and nothing else.
base=$scratch/base
mkdir -p "$base"
for tool in awk sed grep cut tr head wc cat sort; do
  ln -s "$(command -v "$tool")" "$base/$tool"
done

fp() { printf 'SHA256:%s' "$(printf "%043d" 0 | tr 0 "$1")"; }
ED=$(fp e)
EC=$(fp c)
RSA=$(fp r)

# A fresh case: stand-ins in $stubs, host keys in $keys.
setup() {
  case_dir=$scratch/case$count
  stubs=$case_dir/stubs
  keys=$case_dir/ssh
  mkdir -p "$stubs" "$keys"
  printf 'Linux version 6.6.0 (gcc) #1 SMP\n' > "$case_dir/version"
  # The stand-in ssh-keygen reads the fingerprint from the .pub file itself.
  stub ssh-keygen '[ "$1" = -lf ] || exit 2; read -r f t < "$2" || exit 1; echo "256 $f root@workstation ($t)"'
  stub id 'case $1 in -un) echo dev;; -u) echo 1000;; *) exit 2;; esac'
  stub hostname 'echo workstation'
  # The stand-in qrencode writes its arguments to a file and draws a block
  # of qr_lines lines (default one: "[the code]").
  stub qrencode "printf '%s\n' \"\$@\" > '$case_dir/qr-args'; n=\${QR_LINES:-1}; if [ \"\$n\" = 1 ]; then echo '[the code]'; else i=0; while [ \$i -lt \$n ]; do echo '[row]'; i=\$((i + 1)); done; fi"
  key ecdsa "$EC" ECDSA
  key ed25519 "$ED" ED25519
}

stub() {
  printf '#!/bin/sh\n%s\n' "$2" > "$stubs/$1"
  chmod +x "$stubs/$1"
}

key() { printf '%s %s\n' "$2" "$3" > "$keys/ssh_host_$1_key.pub"; }

# `ip -4 -brief addr show up` prints these lines.
ip_lines() {
  printf '%s\n' "$@" > "$case_dir/ip-out"
  stub ip "cat '$case_dir/ip-out'"
}

run() {
  count=$((count + 1))
  status=0
  out=$(cd "$case_dir" && env -i PATH="$stubs:$base" HOME="$case_dir" \
    KUDDE_PAIR_SSH_DIR="$keys" KUDDE_PAIR_PROC_VERSION="$case_dir/version" \
    ${columns:+COLUMNS=$columns} ${lines:+LINES=$lines} ${qr_lines:+QR_LINES=$qr_lines} \
    ${sudo_user:+SUDO_USER=$sudo_user} /bin/sh "$pair" "$@" 2> "$scratch/err$count") || status=$?
  err=$(cat "$scratch/err$count")
  code=$(tail -n 1 "$case_dir/qr-args" 2> /dev/null || true)
}

fail() {
  echo "FAIL ${FUNCNAME[1]}: $*" >&2
  printf '    status %s\n    out: %s\n    err: %s\n    code: %s\n' "$status" "$out" "$err" "$code" >&2
  failures=$((failures + 1))
}

expect_code() {
  [[ $status -eq 0 ]] || fail "exit $status"
  [[ $code == "$1" ]] || fail "code, wanted $1"
  [[ -z $err ]] || fail "stderr not empty"
}

expect_refusal() {
  [[ $status -eq 1 ]] || fail "exit $status, wanted 1"
  [[ $err == "$1" ]] || fail "stderr, wanted: $1"
  [[ ! -e $case_dir/qr-args ]] || fail "a code was drawn"
}

after_code='Scan this in kudde: on "Where is it?", tap "Scan the code from the machine".'
port_line() { printf 'SSH port %s. If SSH listens on another port, run this again with -p and that port.' "$1"; }
wsl_line='Under WSL the phone may not reach these addresses. If kudde says it found nothing, type the address you use for this machine.'

test_wifi_and_vpn() {
  setup
  ip_lines 'lo               UNKNOWN        127.0.0.1/8 ' \
    'tailscale0       UNKNOWN        198.51.100.5/32 ' \
    'wlan0            UP             192.0.2.10/24 ' \
    'docker0          DOWN           172.17.0.1/16 ' \
    'br-1a2b3c        UP             172.18.0.1/16 ' \
    'veth12ab@if5     UP             172.18.0.9/16 '
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.10,198.51.100.5"
  [[ $(head -n 6 "$case_dir/qr-args" | tr '\n' ' ') == "-t ansiutf8 -l L -m 2 " ]] || fail "qrencode arguments"
  [[ $out == "[the code]"$'\n'"$after_code"$'\n'"$(port_line 22)" ]] || fail "output"
}

test_no_qrencode() {
  setup
  rm "$stubs/qrencode"
  ip_lines 'wlan0 UP 192.0.2.10/24'
  run
  expect_refusal 'qrencode is not installed. Install it with "sudo apt install qrencode" (Debian, Ubuntu) or "brew install qrencode" (macOS), then run this again.'
}

test_no_host_keys() {
  setup
  rm "$keys"/*.pub
  ip_lines 'wlan0 UP 192.0.2.10/24'
  run
  expect_refusal "No SSH host keys found in $keys. Is the OpenSSH server installed?"
}

test_unreadable_fingerprints_are_left_out() {
  setup
  rm "$keys"/*.pub
  printf 'MD5:aa:bb RSA\n' > "$keys/ssh_host_rsa_key.pub"
  printf 'SHA256:short ED25519\n' > "$keys/ssh_host_ed25519_key.pub"
  ip_lines 'wlan0 UP 192.0.2.10/24'
  run
  expect_refusal "No SSH host keys found in $keys. Is the OpenSSH server installed?"
}

# A code of 31 lines is 61 columns wide (2 x 31 - 1: an odd module count
# plus a 2-module margin, two modules to a line). It needs its own lines,
# the rows the lines after it wrap to at the width it will have (76 and 82
# characters; WSL adds 125), and one row for the prompt.
test_terminal_too_short() {
  setup
  ip_lines 'wlan0 UP 192.0.2.10/24'
  qr_lines=31 columns=80 lines=24 run
  [[ $status -eq 1 ]] || fail "exit $status, wanted 1"
  [[ $err == 'Make the terminal at least 61 columns wide and 35 lines high, then run this again.' ]] || fail "stderr"
  [[ $out == "" ]] || fail "a code was printed"
}

test_terminal_too_narrow() {
  setup
  ip_lines 'wlan0 UP 192.0.2.10/24'
  qr_lines=45 columns=88 lines=60 run
  [[ $status -eq 1 ]] || fail "exit $status, wanted 1"
  [[ $err == 'Make the terminal at least 89 columns wide and 48 lines high, then run this again.' ]] || fail "stderr"
  [[ $out == "" ]] || fail "a code was printed"
}

test_terminal_just_large_enough() {
  setup
  ip_lines 'wlan0 UP 192.0.2.10/24'
  qr_lines=31 columns=61 lines=36 run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.10"
  [[ $(printf '%s\n' "$out" | grep -c '^\[row\]$') -eq 31 ]] || fail "the code was not printed whole"
}

test_wrapped_lines_count() {
  setup
  ip_lines 'wlan0 UP 192.0.2.10/24'
  qr_lines=31 columns=61 lines=35 run
  [[ $status -eq 1 ]] || fail "exit $status, wanted 1"
  [[ $err == 'Make the terminal at least 61 columns wide and 36 lines high, then run this again.' ]] || fail "stderr"
}

test_wsl_counts_its_line() {
  setup
  printf 'Linux version 6.6.87.2-microsoft-standard-WSL2 (root@host) #1 SMP\n' > "$case_dir/version"
  ip_lines 'eth0 UP 192.0.2.30/20'
  qr_lines=31 columns=61 lines=36 run
  [[ $status -eq 1 ]] || fail "exit $status, wanted 1"
  [[ $err == 'Make the terminal at least 61 columns wide and 39 lines high, then run this again.' ]] || fail "stderr"
}

test_size_unknown_is_not_checked() {
  setup
  ip_lines 'wlan0 UP 192.0.2.10/24'
  qr_lines=45 run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.10"
}

test_through_sudo() {
  setup
  stub id 'case $1 in -un) echo root;; -u) echo 0;; *) exit 2;; esac'
  ip_lines 'wlan0 UP 192.0.2.10/24'
  sudo_user=dev run
  expect_refusal 'Run this without sudo, as the user kudde signs in as.'
}

test_root_login_is_allowed() {
  setup
  stub id 'case $1 in -un) echo root;; -u) echo 0;; *) exit 2;; esac'
  ip_lines 'wlan0 UP 192.0.2.10/24'
  run
  expect_code "KUDDE1;u=root;p=22;k=$EC,$ED;a=workstation.local,192.0.2.10"
}

test_user_kudde_cannot_use() {
  for bad in 'dev@corp.example.org' '-dev' 'Domain User' 'dév'; do
    setup
    stub id "case \$1 in -un) echo '$bad';; -u) echo 1000;; *) exit 2;; esac"
    ip_lines 'wlan0 UP 192.0.2.10/24'
    run
    expect_refusal "kudde cannot sign in as $bad. Run this as the user kudde signs in as."
  done
  setup
  stub id "case \$1 in -un) printf 'u%.0s' \$(seq 65);; -u) echo 1000;; *) exit 2;; esac"
  ln -sf "$(command -v seq)" "$stubs/seq"
  ip_lines 'wlan0 UP 192.0.2.10/24'
  run
  [[ $status -eq 1 && $err == "kudde cannot sign in as "* ]] || fail "a 65-character user"
}

test_port_given_by_hand() {
  setup
  ip_lines 'wlan0 UP 192.0.2.10/24'
  stub sshd 'echo "port 4022"'
  run -p 8022
  expect_code "KUDDE1;u=dev;p=8022;k=$EC,$ED;a=workstation.local,192.0.2.10"
}

test_port_from_sshd() {
  setup
  ip_lines 'wlan0 UP 192.0.2.10/24'
  stub sshd '[ "$1" = -T ] && printf "port 4022\naddressfamily any\n"'
  run
  expect_code "KUDDE1;u=dev;p=4022;k=$EC,$ED;a=workstation.local,192.0.2.10"
}

test_port_from_a_drop_in() {
  setup
  ip_lines 'wlan0 UP 192.0.2.10/24'
  stub sshd 'echo "sshd: no hostkeys available -- exiting." >&2; exit 1'
  mkdir -p "$keys/sshd_config.d"
  printf '# Port 9999\nPasswordAuthentication no\n' > "$keys/sshd_config.d/05-auth.conf"
  printf '  port 8022\nPort 8023\n' > "$keys/sshd_config.d/10-port.conf"
  printf 'Include /etc/ssh/sshd_config.d/*.conf\nPort 8024\n' > "$keys/sshd_config"
  run
  expect_code "KUDDE1;u=dev;p=8022;k=$EC,$ED;a=workstation.local,192.0.2.10"
  [[ $out == *"$(port_line 8022)" ]] || fail "port line"
}

test_port_from_sshd_config() {
  setup
  ip_lines 'wlan0 UP 192.0.2.10/24'
  stub sshd 'exit 1'
  printf '#Port 22\nPort 8024\n' > "$keys/sshd_config"
  run
  expect_code "KUDDE1;u=dev;p=8024;k=$EC,$ED;a=workstation.local,192.0.2.10"
}

test_bad_port_in_config_means_22() {
  setup
  ip_lines 'wlan0 UP 192.0.2.10/24'
  stub sshd 'exit 1'
  printf 'Port 70000\n' > "$keys/sshd_config"
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.10"
}

test_sshd_unreadable_means_22() {
  setup
  ip_lines 'wlan0 UP 192.0.2.10/24'
  stub sshd 'echo "sshd: no hostkeys available -- exiting." >&2; exit 1'
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.10"
}

test_bad_port_is_refused() {
  for bad in 0 65536 x 22x ''; do
    setup
    ip_lines 'wlan0 UP 192.0.2.10/24'
    run -p "$bad"
    [[ $status -eq 2 ]] || fail "-p '$bad': exit $status, wanted 2"
    [[ $err == 'Usage: kudde-pair.sh [-p port]' ]] || fail "-p '$bad': usage"
    [[ ! -e $case_dir/qr-args ]] || fail "-p '$bad': a code was drawn"
  done
}

test_under_wsl() {
  setup
  printf 'Linux version 6.6.87.2-microsoft-standard-WSL2 (root@host) #1 SMP\n' > "$case_dir/version"
  ip_lines 'eth0 UP 192.0.2.30/20'
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.30"
  [[ $out == "[the code]"$'\n'"$after_code"$'\n'"$(port_line 22)"$'\n'"$wsl_line" ]] || fail "WSL line"
}

test_at_most_five_addresses() {
  setup
  ip_lines 'wg0 UNKNOWN 198.51.100.9/32' \
    'eth0 UP 192.0.2.1/24' 'eth1 UP 192.0.2.2/24' 'eth2 UP 192.0.2.3/24' \
    'eth3 UP 192.0.2.4/24' 'eth4 UP 192.0.2.5/24'
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.1,192.0.2.2,192.0.2.3,192.0.2.4"
}

test_several_addresses_and_duplicates() {
  setup
  ip_lines 'eth0 UP 192.0.2.10/24 192.0.2.11/24' 'eth0:1 UP 192.0.2.10/24'
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.10,192.0.2.11"
}

test_host_name_with_a_domain() {
  setup
  stub hostname 'echo workstation.example.org'
  ip_lines 'eth0 UP 192.0.2.10/24'
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.10"
}

test_at_most_eight_keys() {
  setup
  for i in 1 2 3 4 5 6 7; do key "x$i" "$(fp "$i")" ED25519; done
  ip_lines 'eth0 UP 192.0.2.10/24'
  run
  [[ $status -eq 0 ]] || fail "exit $status"
  keys_in=$(printf '%s' "$code" | sed 's/.*;k=\([^;]*\);.*/\1/' | awk -F, '{ print NF }')
  [[ $keys_in -eq 8 ]] || fail "$keys_in keys, wanted 8"
}

test_macos_ifconfig() {
  setup
  printf 'lo0: flags=8049<UP,LOOPBACK,RUNNING,MULTICAST> mtu 16384\n\tinet 127.0.0.1 netmask 0xff000000\nutun3: flags=8051<UP,POINTOPOINT,RUNNING,MULTICAST> mtu 1280\n\tinet 198.51.100.5 --> 198.51.100.5 netmask 0xffffffff\nen0: flags=8863<UP,BROADCAST,SMART,RUNNING,SIMPLEX,MULTICAST> mtu 1500\n\tinet6 fe80::1%%en0 prefixlen 64 scopeid 0x6\n\tinet 192.0.2.40 netmask 0xffffff00 broadcast 192.0.2.255\nen1: flags=8822<BROADCAST,SMART,SIMPLEX,MULTICAST> mtu 1500\n\tinet 192.0.2.41 netmask 0xffffff00\n' > "$case_dir/ifconfig-out"
  stub ifconfig "cat '$case_dir/ifconfig-out'"
  stub scutil '[ "$1 $2" = "--get LocalHostName" ] && echo Studio-Mac'
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=Studio-Mac.local,192.0.2.40,198.51.100.5"
}

test_tailscale_ssh_leaves_its_address_out() {
  setup
  ip_lines 'tailscale0 UNKNOWN 198.51.100.5/32' 'wg0 UNKNOWN 198.51.100.9/32' 'wlan0 UP 192.0.2.10/24'
  stub tailscale '[ "$1 $2" = "debug prefs" ] && printf "{\n  \"RunSSH\": true,\n  \"WantRunning\": true\n}\n"'
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.10,198.51.100.9"
}

test_tailscale_without_ssh_keeps_its_address() {
  setup
  ip_lines 'tailscale0 UNKNOWN 198.51.100.5/32' 'wlan0 UP 192.0.2.10/24'
  stub tailscale '[ "$1 $2" = "debug prefs" ] && printf "{\n  \"RunSSH\": false\n}\n"'
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.10,198.51.100.5"
}

test_more_left_out() {
  setup
  ip_lines 'vboxnet0 UP 192.0.2.50/24' 'lxcbr0 UP 192.0.2.51/24' 'podman0 UP 192.0.2.52/24' \
    'bridge100 UP 192.0.2.53/24' 'eth0 UP 169.254.10.1/16 192.0.2.10/24'
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local,192.0.2.10"
}

test_no_address_tool() {
  setup
  run
  expect_code "KUDDE1;u=dev;p=22;k=$EC,$ED;a=workstation.local"
}

test_nothing_written() {
  setup
  ip_lines 'eth0 UP 192.0.2.10/24'
  before=$(cd "$case_dir" && find . -path ./qr-args -prune -o -print | sort)
  run
  after=$(cd "$case_dir" && find . -path ./qr-args -prune -o -print | sort)
  [[ $before == "$after" ]] || fail "files changed: $(diff <(echo "$before") <(echo "$after"))"
}

# The Setup guide (design D4): README "Setting up" and docs/pairing.md each
# give the script as one line pinned to a release tag, with its SHA-256 and
# the commands that check it on Linux and macOS. The pinned SHA-256 is the
# script's own, so a change to the script cannot ship with a stale one.
repo=$(cd "$(dirname "$pair")/.." && pwd)
pin_re='^[[:space:]]*curl -fsSLO https://raw\.githubusercontent\.com/enhulsman/kudde/(v[0-9]+\.[0-9]+\.[0-9]+)/scripts/kudde-pair\.sh && sh kudde-pair\.sh$'
script_sum=$( (sha256sum "$pair" 2> /dev/null || shasum -a 256 "$pair") | cut -d' ' -f1)

setting_up() {
  awk '/^## Setting up$/ { on = 1; next } on && /^## / { exit } on' "$repo/README.md"
}

# guide_pin <name> <text>: checks one guide; sets $pinned to its tag.
guide_pin() {
  local name=$1 text=$2 pins
  status=0 out= err= code=
  pinned=
  pins=$(grep -E "$pin_re" <<< "$text" || true)
  if [[ $(grep -c . <<< "$pins") -ne 1 ]]; then
    fail "$name: wanted one pairing line, found: ${pins:-none}"
    return
  fi
  [[ $pins =~ $pin_re ]] && pinned=${BASH_REMATCH[1]}
  grep -qF "$script_sum  kudde-pair.sh" <<< "$text" ||
    fail "$name: no \"$script_sum  kudde-pair.sh\" (the script's SHA-256, as sha256sum -c reads it)"
  grep -qF 'sha256sum -c' <<< "$text" || fail "$name: no sha256sum -c"
  grep -qF 'shasum -a 256 -c' <<< "$text" || fail "$name: no shasum -a 256 -c"
}

test_setup_guides_pin_the_script() {
  count=$((count + 1))
  local readme_pin docs_pin
  guide_pin 'README "Setting up"' "$(setting_up)"
  readme_pin=$pinned
  if [[ -f $repo/docs/pairing.md ]]; then
    guide_pin docs/pairing.md "$(cat "$repo/docs/pairing.md")"
  else
    fail "docs/pairing.md is missing"
  fi
  docs_pin=$pinned
  [[ -z $readme_pin || -z $docs_pin || $readme_pin == "$docs_pin" ]] ||
    fail "README pins $readme_pin, docs/pairing.md pins $docs_pin"
}

# The app's one constant (PAIRING_LINE in Pairing.kt) is the guides' line, word for word.
test_app_line_is_the_guides_line() {
  count=$((count + 1))
  local src=$repo/android/app/src/main/kotlin/dev/kudde/android/ui/pairing/Pairing.kt
  local app docs readme
  status=0 out= err= code=
  app=$(sed -n 's/^.*const val PAIRING_LINE = "\(.*\)"$/\1/p' "$src" 2> /dev/null || true)
  docs=$(grep -E "$pin_re" "$repo/docs/pairing.md" | head -n 1 | sed 's/^ *//')
  readme=$(grep -E "$pin_re" <<< "$(setting_up)" | head -n 1 | sed 's/^ *//')
  if [[ -z $app ]]; then
    fail "no PAIRING_LINE constant in Pairing.kt"
  elif [[ $app != "$docs" ]]; then
    fail "the app's line differs from docs/pairing.md: $app"
  elif [[ $app != "$readme" ]]; then
    fail "the app's line differs from the README's: $app"
  fi
}

for t in $(declare -F | awk '{print $3}' | grep '^test_'); do
  columns= lines= qr_lines= sudo_user=
  "$t"
done

if [[ $failures -gt 0 ]]; then
  echo "$failures of $count runs failed" >&2
  exit 1
fi
echo "kudde-pair: $count runs passed"
