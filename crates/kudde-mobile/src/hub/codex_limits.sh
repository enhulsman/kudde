# Read only the newest twenty rollouts modified within the last day.
# Paths are arguments throughout, including paths containing shell punctuation.
find "$1" -type f -name 'rollout-*.jsonl' -mtime -1 -exec sh -c '
    for path do
        stamp=$(stat -c %Y "$path" 2>/dev/null) || stamp=$(stat -f %m "$path" 2>/dev/null) || continue
        printf "%s\t%s\n" "$stamp" "$path"
    done
' sh {} + 2>/dev/null |
    sort -rn | head -n 20 | cut -f 2- |
    while IFS= read -r path; do
        tail -c 65536 "$path" 2>/dev/null |
            awk '/"rate_limits"[[:space:]]*:[[:space:]]*\{/ { last = $0 } END { if (last != "") print last }'
    done | head -c 30720
