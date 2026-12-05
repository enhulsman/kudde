#!/bin/sh
# Shows a code for kudde to scan, so the phone finds this machine and trusts
# its SSH host key without typing an address or comparing a fingerprint.
#
# Run it as the user kudde will sign in as, without sudo:
#   sh kudde-pair.sh [-p port]
#
# The code is one line of text (openspec/changes/qr-pairing, design D1):
#   KUDDE1;u=<user>;p=<port>;k=SHA256:<fp>,...;a=<address>,...
# with every host key fingerprint in /etc/ssh, your user name, the SSH port
# (-p, else what `sshd -T` says when it can be read, else 22) and up to five
# addresses this machine knows for itself, the local network before a VPN.
# Nothing secret is in it. It changes nothing on this machine. It needs
# qrencode to draw the code.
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

columns=${COLUMNS:-}
if [ -z "$columns" ] && [ -t 1 ]; then
    columns=$(tput cols 2> /dev/null)
fi
case $columns in ''|*[!0-9]*) ;; *)
    if [ "$columns" -lt 60 ]; then
        echo 'Widen the terminal to at least 60 columns, then run this again.' >&2
        exit 1
    fi;;
esac

user=$(id -un) || exit 1

if [ -z "$port" ]; then
    sshd=$(command -v sshd 2> /dev/null || echo /usr/sbin/sshd)
    port=$("$sshd" -T 2> /dev/null | awk '$1 == "port" { print $2; exit }')
    case $port in ''|*[!0-9]*) port=22;; esac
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

# Local network first, VPN interfaces last; loopback, containers and
# bridges left out.
pairs=$(interfaces)
addresses=$(printf '%s\n' "$pairs" | awk '
    NF != 2 { next }
    $1 ~ /^(lo|lo0|docker|br-|veth|virbr|cni|flannel)/ { next }
    $2 !~ /^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$/ || $2 ~ /^127\./ { next }
    $1 ~ /^(tailscale|wg|tun|utun)/ { vpn[++v] = $2; next }
    { lan[++l] = $2 }
    END {
        for (i = 1; i <= l; i++) print lan[i]
        for (i = 1; i <= v; i++) print vpn[i]
    }')

host=$(hostname 2> /dev/null | cut -d. -f1)
list=
count=0
for a in ${host:+$host.local} $addresses; do
    [ "$count" -lt 5 ] || break
    case ",$list," in *",$a,"*) continue;; esac
    list=${list:+$list,}$a
    count=$((count + 1))
done

code="KUDDE1;u=$user;p=$port;k=$keys${list:+;a=$list}"
qrencode -t ansiutf8 "$code" || exit 1
echo 'Scan this in kudde: Set up a machine, then Scan the code from the machine.'
if grep -qi microsoft "$proc_version" 2> /dev/null; then
    echo 'Under WSL the phone may not reach these addresses. If kudde says it found nothing, type the address you use for this machine.'
fi
