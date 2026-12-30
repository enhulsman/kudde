#!/bin/sh
# Shows a code for kudde to scan, so the phone finds this machine and trusts
# its SSH host key without typing an address or comparing a fingerprint.
#
# Run it as the user kudde will sign in as, without sudo:
#   sh kudde-pair.sh [-p port]
#
# The code is one line of text (openspec/changes/qr-pairing, design D1):
#   KUDDE1;u=<user>;p=<port>;k=SHA256:<fp>,...;a=<address>,...
# with up to eight host key fingerprints from /etc/ssh, your user name, the
# SSH port (-p; else what `sshd -T` says when it can be read; else the first
# Port line of /etc/ssh/sshd_config.d/*.conf, then /etc/ssh/sshd_config;
# else 22) and up to five addresses this machine knows for itself: the
# .local name, then local addresses, VPN addresses last. With Tailscale SSH
# on, the Tailscale address is left out: Tailscale SSH answers there and
# ignores the phone key. Nothing secret is in it. It changes nothing
# on this machine. It needs qrencode to draw the code.
#
# Tests: scripts/test-kudde-pair.sh.

ssh_dir=${KUDDE_PAIR_SSH_DIR:-/etc/ssh}
proc_version=${KUDDE_PAIR_PROC_VERSION:-/proc/version}

usage() {
    echo 'Usage: kudde-pair.sh [-p port]' >&2
    exit 2
}

port=
case $# in
    0) ;;
    2) [ "$1" = -p ] || usage; port=$2;;
    *) usage;;
esac
if [ -n "$port" ] || [ $# -eq 2 ]; then
    case $port in ''|*[!0-9]*|0*) usage;; esac
    [ "${#port}" -le 5 ] && [ "$port" -le 65535 ] || usage
fi

# Through sudo the code would name root, and kudde would set up a root
# login nobody asked for. A plain root login is allowed.
if [ "$(id -u)" = 0 ] && [ -n "${SUDO_USER:-}" ]; then
    echo 'Run this without sudo, as the user kudde signs in as.' >&2
    exit 1
fi

if ! command -v qrencode > /dev/null 2>&1; then
    echo 'qrencode is not installed. Install it with "sudo apt install qrencode" (Debian, Ubuntu) or "brew install qrencode" (macOS), then run this again.' >&2
    exit 1
fi

# Host keys: SHA256 fingerprints only, at most eight.
keys=
n=0
for pub in "$ssh_dir"/ssh_host_*_key.pub; do
    [ -f "$pub" ] && [ "$n" -lt 8 ] || continue
    fp=$(ssh-keygen -lf "$pub" 2> /dev/null | awk '{ print $2; exit }')
    case $fp in SHA256:*) ;; *) continue;; esac
    [ "${#fp}" -eq 50 ] || continue
    case ${fp#SHA256:} in *[!A-Za-z0-9+/]*) continue;; esac
    keys=${keys:+$keys,}$fp
    n=$((n + 1))
done
if [ -z "$keys" ]; then
    echo "No SSH host keys found in $ssh_dir. Is the OpenSSH server installed?" >&2
    exit 1
fi

# The hub's user check (machines.rs validate, MachineForm.kt): 1 to 64
# characters, no leading -, no white space, control character or @; and
# plain ASCII, as the code must be.
user=$(id -un) || exit 1
case $user in
    ''|-*|*[!!-~]*|*@*) bad_user=1;;
    *) bad_user=;;
esac
if [ -n "$bad_user" ] || [ "${#user}" -gt 64 ]; then
    echo "kudde cannot sign in as $user. Run this as the user kudde signs in as." >&2
    exit 1
fi

valid_port() {
    case $1 in ''|*[!0-9]*|0*) return 1;; esac
    [ "${#1}" -le 5 ] && [ "$1" -le 65535 ]
}

# `sshd -T` needs root to read the host keys; the configuration files do
# not. Debian and Ubuntu include the drop-ins before their own Port line,
# and sshd keeps the first value it reads. Not read: launchd's port on
# macOS, `Port=<n>`, `ListenAddress host:port`, and an Include placed last;
# the port line after the code shows what was used.
if [ -z "$port" ]; then
    sshd=$(command -v sshd 2> /dev/null || echo /usr/sbin/sshd)
    port=$("$sshd" -T 2> /dev/null | awk '$1 == "port" { print $2; exit }')
    if ! valid_port "$port"; then
        port=
        for conf in "$ssh_dir"/sshd_config.d/*.conf "$ssh_dir"/sshd_config; do
            [ -r "$conf" ] || continue
            port=$(awk 'tolower($1) == "port" { print $2; exit }' "$conf")
            [ -n "$port" ] && break
        done
        valid_port "$port" || port=22
    fi
fi

# Interface name and IPv4 address, one pair a line.
interfaces() {
    if command -v ip > /dev/null 2>&1; then
        ip -4 -brief addr show up 2> /dev/null | awk '{
            name = $1; sub(/@.*/, "", name)
            for (i = 3; i <= NF; i++) { a = $i; sub(/\/.*/, "", a); print name, a }
        }'
    elif command -v ifconfig > /dev/null 2>&1; then
        ifconfig 2> /dev/null | awk '
            /^[^ \t]/ { name = $1; sub(/:$/, "", name); up = $0 ~ /[<,]UP[,>]/ }
            up && $1 == "inet" { print name, $2 }'
    fi
}

# Local addresses first, VPN interfaces last; loopback, link-local,
# containers, virtual machines and bridges left out, and Tailscale's when
# Tailscale SSH is on.
skip_tailscale=
if command -v tailscale > /dev/null 2>&1 &&
    tailscale debug prefs 2> /dev/null | grep -q '"RunSSH": *true'; then
    skip_tailscale=1
fi
pairs=$(interfaces)
addresses=$(printf '%s\n' "$pairs" | awk -v skip_tailscale="$skip_tailscale" '
    NF != 2 { next }
    skip_tailscale != "" && $1 ~ /^tailscale/ { next }
    $1 ~ /^(lo|lo0|docker|br-|bridge|veth|virbr|vboxnet|lxcbr|podman|cni|flannel)/ { next }
    $2 !~ /^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$/ || $2 ~ /^(127|169\.254)\./ { next }
    $1 ~ /^(tailscale|wg|tun|utun)/ { vpn[++v] = $2; next }
    { lan[++l] = $2 }
    END {
        for (i = 1; i <= v; i++) print "vpn", vpn[i]
        for (i = 1; i <= l; i++) print "lan", lan[i]
    }')
vpn=$(printf '%s\n' "$addresses" | awk '$1 == "vpn" { print $2 }')
lan=$(printf '%s\n' "$addresses" | awk '$1 == "lan" { print $2 }')

# The name the network knows over mDNS: on macOS the Bonjour name, which
# often differs from the host name.
if command -v scutil > /dev/null 2>&1; then
    host=$(scutil --get LocalHostName 2> /dev/null)
else
    host=$(hostname 2> /dev/null | cut -d. -f1)
fi
list=
count=0
for a in ${host:+$host.local} $lan $vpn; do
    [ "$count" -lt 5 ] || break
    case ",$list," in *",$a,"*) continue;; esac
    list=${list:+$list,}$a
    count=$((count + 1))
done

code="KUDDE1;u=$user;p=$port;k=$keys${list:+;a=$list}"
qr=$(qrencode -t ansiutf8 -l L -m 2 "$code") || exit 1

after='Scan this in kudde: on "Where is it?", tap "Scan the code from the machine".'
after="$after
SSH port $port. If SSH listens on another port, run this again with -p and that port."
if grep -qi microsoft "$proc_version" 2> /dev/null; then
    after="$after
Under WSL the phone may not reach these addresses. If kudde says it found nothing, type the address you use for this machine."
fi

# The code must fit whole, or the phone cannot read it. With an even
# margin, qrencode's ansiutf8 prints half the margin above and below and
# two modules to a line, and the module count is odd, so the code is
# (2 x its lines - 1) columns wide. Height: the code, the rows the lines
# after it wrap to at the width the terminal will have, and one for the
# prompt. Unknown size: no check.
code_lines=$(printf '%s\n' "$qr" | wc -l | tr -d ' ')
need_columns=$((2 * code_lines - 1))
columns=${COLUMNS:-}
lines=${LINES:-}
if [ -t 1 ] && { [ -z "$columns" ] || [ -z "$lines" ]; }; then
    size=$(stty size < /dev/tty 2> /dev/null)
    case $size in
        *[0-9]' '[0-9]*)
            [ -n "$lines" ] || lines=${size% *}
            [ -n "$columns" ] || columns=${size#* };;
        *)
            [ -n "$columns" ] || columns=$(tput cols 2> /dev/null)
            [ -n "$lines" ] || lines=$(tput lines 2> /dev/null);;
    esac
fi
case $columns in ''|*[!0-9]*) columns=;; esac
case $lines in ''|*[!0-9]*) lines=;; esac
width=$need_columns
if [ -n "$columns" ] && [ "$columns" -gt "$width" ]; then width=$columns; fi
need_lines=$((code_lines + 1))
while IFS= read -r line; do
    rows=$(((${#line} + width - 1) / width))
    [ "$rows" -ge 1 ] || rows=1
    need_lines=$((need_lines + rows))
done << EOF
$after
EOF
too_small=
if [ -n "$columns" ] && [ "$columns" -lt "$need_columns" ]; then too_small=1; fi
if [ -n "$lines" ] && [ "$lines" -lt "$need_lines" ]; then too_small=1; fi
if [ -n "$too_small" ]; then
    echo "Make the terminal at least $need_columns columns wide and $need_lines lines high, then run this again." >&2
    exit 1
fi

printf '%s\n%s\n' "$qr" "$after"
