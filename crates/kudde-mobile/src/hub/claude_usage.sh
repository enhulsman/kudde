# The usage sensor's readings for one Claude Code session (design D1).
# $1: the session id, checked in Rust as [0-9A-Za-z-]{1,64}. POSIX sh with
# test -nt, head, od and tr only. Prints `none` when the sensor's folder is
# missing; else a `session` line and a `newest` line, each with its file's
# first 4,097 bytes in hex (a file's own newlines never frame a line), or
# `-` when there is no such plain file.
d="$HOME/.local/state/kudde-push/usage/claude"
if [ ! -d "$d" ] || [ -L "$d" ]; then
    echo none
    exit 0
fi
plain() { [ -f "$1" ] && [ ! -L "$1" ]; }
emit() {
    if [ -n "$2" ] && plain "$2"; then
        printf '%s %s\n' "$1" "$(head -c 4097 -- "$2" | od -An -v -tx1 | tr -d ' \n')"
    else
        printf '%s -\n' "$1"
    fi
}
emit session "$d/$1.json"
# The newest reading of any session, by modification time.
n=
for f in "$d"/*.json; do
    s=${f##*/}
    s=${s%.json}
    case $s in '' | *[!0-9A-Za-z-]*) continue ;; esac
    [ ${#s} -le 64 ] && plain "$f" || continue
    if [ -z "$n" ] || [ "$f" -nt "$n" ]; then n=$f; fi
done
emit newest "$n"
