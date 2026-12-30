a=$1 cur=$2 sid=$3
max=20 short=65536 far=524288 index_max=1048576 budget=10485760
LC_ALL=C
export LC_ALL

# GNU stat reports the link itself by default. Keep the type check and
# size from the same observation.
regular_size() {
    info=$(stat -c '%f %s' -- "$1") || return 1
    case ${info%% *} in
        8???) printf '%s\n' "${info#* }";;
        *) return 1;;
    esac
}

[ ! -L "$cur" ] || exit 1
[ -e "$cur" ] || { echo missing; exit 0; }
regular_size "$cur" > /dev/null && [ -r "$cur" ] || exit 1

scratch=$(mktemp -d) || exit 1
trap 'rm -rf -- "$scratch"' EXIT
trap 'exit 1' HUP INT TERM

isid() {
    case $1 in *[!0-9a-f-]*) return 1;; esac
    case $1 in ????????-????-????-????-????????????) ;; *) return 1;; esac
    case $1 in *-*-*-*-*-*) return 1;; esac
    return 0
}

# GNU dd opens with O_NOFOLLOW. Its count and skip are bytes, including for
# a short file or an interrupted read.
read_window() {
    dd status=none if="$1" iflag=nofollow,nonblock,fullblock bs=65536 skip="${2}B" count="${3}B"
}

# Match string tokens without mistaking a quoted key inside a message for
# metadata. A Codex header may extend beyond the window after id and cwd.
fields='
BEGIN {
    string = "\"([^\"\\\\[:cntrl:]]|\\\\([\"\\\\/bfnrt]|u[0-9a-fA-F][0-9a-fA-F][0-9a-fA-F][0-9a-fA-F]))*\""
    # What the phone drops from a label: whitespace and control characters
    # (as bytes or escapes, Unicode ones included) and U+FFFD.
    blank = "([[:space:]]|\\\\[nrtbf]|\\\\u(00[01][0-9a-fA-F]|0020|007[fF]|00[89][0-9a-fA-F]|00[aA]0|1680|200[0-9aA]|202[89fF]|205[fF]|3000|[fF][fF][fF][dD])|\302[\200-\240]|\341\232\200|\342\200[\200-\212\250\251\257]|\342\201\237|\343\200\200|\357\277\275)"
    # A label of nothing else, up to its closing quote or a cut escape or
    # character, which the phone leaves out. A cut character is a lead
    # byte with fewer continuation bytes than it announces; a whole one
    # is text.
    none = "^" blank "*(\"|\\\\(u[0-9a-fA-F]?[0-9a-fA-F]?[0-9a-fA-F]?)?|[\300-\337]|[\340-\357][\200-\277]?|[\360-\367][\200-\277]?[\200-\277]?)?$"
}
# The object value of key at level, to its end or to the end of the line.
function object(line, key, level,    depth, token, c, n, rest) {
    while (line != "") {
        c = substr(line, 1, 1)
        if (c == "\"") {
            if (!match(line, "^" string)) return ""
            token = substr(line, 1, RLENGTH)
            line = substr(line, RLENGTH + 1)
            if (depth == level && token == "\"" key "\"" && sub(/^[[:space:]]*:[[:space:]]*/, "", line)) {
                if (substr(line, 1, 1) != "{") return ""
                rest = line
                n = 0
                while (rest != "") {
                    c = substr(rest, 1, 1)
                    if (c == "\"") {
                        if (!match(rest, "^" string)) return line
                        rest = substr(rest, RLENGTH + 1)
                        continue
                    }
                    if (c == "{" || c == "[") n++
                    if (c == "}" || c == "]") n--
                    rest = substr(rest, 2)
                    if (n == 0) return substr(line, 1, length(line) - length(rest))
                }
                return line
            }
            continue
        }
        if (c == "{" || c == "[") depth++
        if (c == "}" || c == "]") depth--
        line = substr(line, 2)
    }
    return ""
}
function field(line, key, level,    depth, token, c) {
    while (line != "") {
        c = substr(line, 1, 1)
        if (c == "\"") {
            if (!match(line, "^" string)) return ""
            token = substr(line, 1, RLENGTH)
            line = substr(line, RLENGTH + 1)
            if (depth == level && token == "\"" key "\"" && sub(/^[[:space:]]*:[[:space:]]*/, "", line)) {
                if (match(line, "^" string)) return substr(line, 1, RLENGTH)
                return ""
            }
            continue
        }
        if (c == "{" || c == "[") depth++
        if (c == "}" || c == "]") depth--
        line = substr(line, 2)
    }
    return ""
}'
folder() {
    if [ "$a" = codex ]; then
        awk "$fields"'
            NR == 1 {
                if (field($0, "type", 1) == "\"session_meta\"") {
                    payload = object($0, "payload", 1)
                    id = field(payload, "id", 1)
                    cwd = field(payload, "cwd", 1)
                    if (id != "" && cwd != "") print id, cwd
                }
                exit
            }' "$scratch/head"
    else
        awk "$fields"'
            /"cwd"[[:space:]]*:/ {
                cwd = field($0, "cwd", 1)
                if (cwd != "") { print cwd; exit }
            }' "$scratch/head"
    fi
}

# A message whose excerpt runs into the end of a read that stopped before
# the file's end ($2 = 1) is not determined yet: print "more". With $3,
# lines after line $3 are not looked at.
first_message() {
    awk -v a="$a" -v open="${2:-0}" -v lines="$(wc -l < "$1")" -v stop="${3:-0}" "$fields"'
    # The direct text blocks of the content array r starts with, in order,
    # to the array end or the end of the line.
    function blocks(r,    k, c, depth) {
        k = "{\"type\":\"text\",\"text\":\""
        while (r != "") {
            c = substr(r, 1, 1)
            if (c == "\"") {
                if (!match(r, "^" string)) return 0
                r = substr(r, RLENGTH + 1)
                continue
            }
            if (c == "{" && depth == 1 && substr(r, 1, length(k)) == k && first(substr(r, length(k) + 1))) return 1
            if (c == "{" || c == "[") depth++
            if (c == "}" || c == "]") { if (--depth == 0) return 0 }
            r = substr(r, 2)
        }
        return 0
    }
    function first(t,    text) {
        if (open && NR > lines && length(t) < 200 && !match(t, /^([^"\\]|\\.)*"/)) {
            print "more"
            return 1
        }
        text = t
        sub(/^([[:space:]]|\\[nrt])*/, "", text)
        if (text == "" || text ~ /^"/ ||
            text ~ /^(<command-(name|message|args)>|<local-command-(stdout|stderr|caveat)>|<system-reminder>|<environment_context>|<task-notification>|\[Request interrupted|# AGENTS\.md instructions)/) return 0
        print "first " substr(t, 1, 200)
        return 1
    }
    stop && NR > stop { exit }
    a == "claude" && index($0, "\"type\":\"user\"") && !index($0, "\"isMeta\":true") && !index($0, "\"isSidechain\":true") && !index($0, "\"type\":\"tool_result\"") {
        k = "\"message\":{\"role\":\"user\",\"content\":"
        m = index($0, k); if (!m) next
        r = substr($0, m + length(k))
        if (substr(r, 1, 1) == "\"") { if (first(substr(r, 2))) exit; next }
        if (substr(r, 1, 1) == "[" && blocks(r)) exit
    }
    a == "codex" && index($0, "\"item\":{\"type\":\"UserMessage\"") {
        r = substr($0, index($0, "\"item\":{\"type\":\"UserMessage\""))
        i = index(r, "\"content\":["); if (!i) next
        r = substr(r, i); k = "\"text\":\""; i = index(r, k); if (!i) next
        if (first(substr(r, i + length(k)))) exit
    }' "$1"
}

claude_title() {
    awk "$fields"'
        BEGIN {
            pair = string "[[:space:]]*:[[:space:]]*(" string "|-?[0-9][0-9.eE+-]*|true|false|null)"
            record = "^[[:space:]]*\\{[[:space:]]*" pair "([[:space:]]*,[[:space:]]*" pair ")*[[:space:]]*\\}[[:space:]]*$"
        }
        $0 ~ record && field($0, "type", 1) == "\"custom-title\"" && field($0, "sessionId", 1) != "" {
            t = field($0, "customTitle", 1)
            if (t != "" && t !~ /^"([[:space:]]|\\[nrt])*"$/) title = substr(t, 2, 200)
        }
        END { if (title != "") print "title " title }
    ' "$1"
}

read_index() {
    idx=$1
    [ ! -L "$idx" ] && [ -e "$idx" ] || return 0
    size=$(regular_size "$idx") || return 1
    skip=$((size > index_max ? size - index_max : 0))
    read_window "$idx" "$skip" "$index_max" > "$scratch/index" || return 1
    budget=$((budget - $(wc -c < "$scratch/index")))
    awk "$fields"'
        BEGIN {
            pair = string "[[:space:]]*:[[:space:]]*" string
            record = "^[[:space:]]*\\{[[:space:]]*" pair "([[:space:]]*,[[:space:]]*" pair ")*[[:space:]]*\\}[[:space:]]*$"
        }
        $0 ~ record {
            id = field($0, "id", 1)
            t = field($0, "thread_name", 1)
            if (id ~ /^"[a-f0-9-]+"$/ && t != "") {
                t = substr(t, 2, 200)
                if (t ~ none) delete names[id]
                else names[id] = t
            }
        }
        END { for (id in names) print substr(id, 2, length(id) - 2), names[id] }
    ' "$scratch/index" > "$scratch/names"
}

# Allow a short read at EOF and charge the actual bytes, including every
# metadata probe. A depleted budget must not look like an empty listing.
codex_read() {
    room=$3
    [ "$room" -le "$budget" ] || room=$budget
    read_window "$1" "$2" "$room" > "$scratch/chunk" || return 1
    bytes=$(wc -c < "$scratch/chunk") || return 1
    budget=$((budget - bytes))
}

case $a in
    claude)
        read_window "$cur" 0 "$short" > "$scratch/head" || exit 1
        want=$(folder) || exit 1
        find "${cur%/*}" -maxdepth 1 -type f -name '*.jsonl' -printf '%T@ %p\0' > "$scratch/paths" || exit 1
        ;;
    codex)
        case $cur in */sessions/*) ;; *) exit 1;; esac
        home=${cur%/sessions/*}
        codex_read "$cur" 0 "$short" || exit 1
        mv -- "$scratch/chunk" "$scratch/head" || exit 1
        want=$(folder) || exit 1
        case $want in "\"$sid\" "*) want=${want#* };; *) exit 1;; esac
        : > "$scratch/names"
        read_index "$home/session_index.jsonl" || exit 1
        find "$home/sessions" -type f -name 'rollout-*.jsonl' -printf '%T@ %p\0' > "$scratch/paths" || exit 1
        ;;
    *) exit 1;;
esac

# Keep filenames as NUL records through sorting, then escape just the two
# bytes that would interfere with a POSIX shell line reader. printf %b reads
# at most three digits after \0, so a digit that follows is left alone.
sort -zrn -T "$scratch" "$scratch/paths" > "$scratch/sorted" || exit 1
# A last record of a backslash and a newline, read back escaped and last,
# shows the awk read the whole list as NUL records and escaped it as the
# loop expects. BusyBox awk does neither: it takes "\0" as an empty RS
# (records split on blank lines) and its input ends at the first NUL byte.
# Such an awk fails the listing, never passes a short one as whole.
check='end\0134\0012'
printf 'end\\\n\000' >> "$scratch/sorted" || exit 1
awk 'BEGIN { RS = "\0" } {
    gsub(/\\/, "\\0134")
    gsub(/\n/, "\\0012")
    print
}' "$scratch/sorted" > "$scratch/lines" || exit 1
records=$(tr -cd '\000' < "$scratch/sorted" | wc -c) || exit 1
lines=$(wc -l < "$scratch/lines") || exit 1
last=$(tail -n 1 "$scratch/lines") || exit 1
[ "$((lines))" -eq "$((records))" ] && [ "$last" = "$check" ] || exit 1

# The read stopped inside the excerpt: its 200 bytes are at most 256 bytes
# on. Without the budget for them the listing is cut. Only the line the
# read cut is looked at again: a message that starts in those 256 bytes
# was not within the read, and waits for the 512 KiB read ($1 = probe), or
# past 512 KiB is outside the window ($1 = far). A file that ends in those
# bytes has no next read, so after the probe all of it is looked at.
settle_first() {
    [ "$first" = more ] || return 0
    cut_line=$(wc -l < "$scratch/head") || return 1
    codex_read "$f" "$consumed" 256 || return 1
    consumed=$((consumed + bytes))
    cat "$scratch/chunk" >> "$scratch/head" || return 1
    stop=$((cut_line + 1))
    [ "$1" = far ] || [ "$consumed" -lt "$size" ] || stop=0
    first=$(first_message "$scratch/head" "$((consumed < size))" "$stop") || return 1
    if [ "$first" = more ]; then
        echo cut
        exit 0
    fi
}

n=0
while IFS= read -r record; do
    [ "$record" != "$check" ] || break
    f=$(printf '%b_' "${record#* }")
    f=${f%_}
    b=${f##*/}
    id=${b%.jsonl}
    if [ "$a" = codex ]; then
        id=${id#"${id%????????????????????????????????????}"}
        case $b in rollout-*-"$id".jsonl) ;; *) continue;; esac
    fi
    [ "$id" != "$sid" ] && isid "$id" || continue

    # A discovered regular file that vanished or changed type is a failure.
    size=$(regular_size "$f") || exit 1
    if [ "$a" = claude ]; then
        read_window "$f" 0 "$short" > "$scratch/head" || exit 1
        cwd=$(folder) || exit 1
        # Older logs and initial records can omit cwd. A recorded folder
        # takes precedence over Claude Code's project-directory key.
        [ -z "$want" ] || [ -z "$cwd" ] || [ "$cwd" = "$want" ] || continue
        skip=$((size > short ? size - short : 0))
        if [ "$skip" -gt 0 ]; then
            read_window "$f" "$skip" "$short" > "$scratch/tail" || exit 1
            title=$(claude_title "$scratch/tail") || exit 1
        else
            title=
        fi
        [ -n "$title" ] || title=$(claude_title "$scratch/head") || exit 1
        first=$(first_message "$scratch/head") || exit 1
    else
        # Most headers give id and cwd in the first few KiB, even when
        # their last field is a large block of instructions.
        codex_read "$f" 0 8192 || exit 1
        mv -- "$scratch/chunk" "$scratch/head" || exit 1
        consumed=$bytes
        origin=$(folder) || exit 1
        if [ -z "$origin" ] && [ "$consumed" -lt "$size" ]; then
            codex_read "$f" "$consumed" "$((short - consumed))" || exit 1
            consumed=$((consumed + bytes))
            cat "$scratch/chunk" >> "$scratch/head" || exit 1
            origin=$(folder) || exit 1
        fi
        if [ -z "$origin" ] && [ "$budget" -eq 0 ] && [ "$consumed" -lt "$size" ]; then
            echo cut
            exit 0
        fi
        [ "$origin" = "\"$id\" $want" ] || continue
        title=$(awk -v id="$id" '$1 == id { print "title " substr($0, length(id) + 2); exit }' "$scratch/names") || exit 1
        first=
        if [ -z "$title" ]; then
            first=$(first_message "$scratch/head" "$((consumed < size))") || exit 1
            # An excerpt cut at the probe can turn out to be a wrapper: the
            # read to 512 KiB then still follows.
            settle_first probe || exit 1
            if [ -z "$first" ] && [ "$consumed" -lt "$size" ]; then
                codex_read "$f" "$consumed" "$((far - consumed))" || exit 1
                consumed=$((consumed + bytes))
                cat "$scratch/chunk" >> "$scratch/head" || exit 1
                first=$(first_message "$scratch/head" "$((consumed < size))") || exit 1
                if [ -z "$first" ] && [ "$budget" -eq 0 ] && [ "$consumed" -lt "$far" ] && [ "$consumed" -lt "$size" ]; then
                    echo cut
                    exit 0
                fi
                settle_first far || exit 1
            fi
        fi
    fi
    modified=${record%%.*}
    case $modified in -*|'') modified=0;; esac
    printf 'session %s %s\n' "$id" "$modified"
    [ -z "$title" ] || printf '%s\n' "$title"
    [ -z "$first" ] || printf '%s\n' "$first"
    n=$((n + 1))
    [ "$n" -lt "$max" ] || break
done < "$scratch/lines"
echo end
