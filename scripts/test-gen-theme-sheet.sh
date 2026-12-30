#!/usr/bin/env bash
# Tests for scripts/gen-theme-sheet.py on a scratch copy of the files it reads
# and writes: the sheet has all twenty candidates with the refused one marked
# and its failing pair, the raised colours and the weak selection texts are
# noted, and --check fails as soon as the tokens change without the sheet (and
# the Theme screen's swatch block in screens.html) being written again.
#
# Usage: scripts/test-gen-theme-sheet.sh
set -euo pipefail

repo=$(cd "$(dirname "$0")/.." && pwd)
gen="$repo/scripts/gen-theme-sheet.py"
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
failures=0

fail() { echo "FAIL $1" >&2; failures=$((failures + 1)); }

# fresh: a scratch root with the inputs and the committed outputs.
fresh() {
  rm -rf "$scratch/root"
  mkdir -p "$scratch/root/design/renders" "$scratch/root/research"
  cp "$repo/design-tokens.json" "$scratch/root/"
  cp "$repo/research/theme-pairs-palettes-licences.md" "$scratch/root/research/"
  cp "$repo/design/renders/screens.html" "$scratch/root/design/renders/"
  [[ -f $repo/design/renders/themes.html ]] && cp "$repo/design/renders/themes.html" "$scratch/root/design/renders/"
  return 0
}

run() { python3 "$gen" --root "$scratch/root" "$@"; }

# The committed sheet and swatch block are current.
python3 "$gen" --check >/dev/null 2>&1 || fail "committed sheet: --check fails on the repository as it is"

# Writing, then checking, passes.
fresh
run >/dev/null 2>&1 || fail "write: the generator exits non-zero"
run --check >/dev/null 2>&1 || fail "write then check: --check fails right after writing"
sheet="$scratch/root/design/renders/themes.html"
grep -Fq '>website</span>$ git status --short' "$sheet" || fail "prompt: expected website as the working directory"

# Read one panel at a time so a neighbouring theme cannot satisfy a check.
panel() {
  awk -v theme="$1" '
    index($0, "data-theme=\"" theme "\"") { found = 1 }
    found { print }
    found && /<\/section>/ { exit }
  ' "$sheet"
}

# Twenty panels, one refused, Solarized Light with its failing pair.
panels=$(grep -c '<section class="panel' "$sheet" || true)
[[ $panels == 20 ]] || fail "panels: expected 20, found $panels"
refused=$(grep -c '<section class="panel refused' "$sheet" || true)
[[ $refused == 1 ]] || fail "refused: expected 1 refused panel, found $refused"
grep -q 'data-theme="solarized-light"' "$sheet" || fail "refused: no Solarized Light panel"
panel solarized-light | grep 'class="pair".*#657b83' >/dev/null || fail "refused: failing pair colour #657b83 missing"
panel solarized-light | grep '4\.13:1' >/dev/null || fail "refused: failing ratio 4.13:1 missing"

# Approved names, Rosé with its accent.
grep -q '>Rosé Pine<' "$sheet" || fail "names: Rosé Pine not written as approved"
grep -q '>Rosé Pine Dawn<' "$sheet" || fail "names: Rosé Pine Dawn not written as approved"

# Raised colours, before and after (Gruvbox Dark's needs-you).
panel gruvbox-dark | grep 'class="raised".*#cc241d' >/dev/null || fail "raised: Gruvbox Dark's own needs-you #cc241d missing"
panel gruvbox-dark | grep 'class="raised".*#dd8986' >/dev/null || fail "raised: Gruvbox Dark's raised needs-you #dd8986 missing"
panel graphite | grep 'class="raised"' >/dev/null && fail "raised: graphite shows a raised colour"

# Selection text under 4.5:1 is noted for exactly the three themes.
for t in catppuccin-latte:2.34 tokyo-night-day:2.49 solarized-dark:4.11; do
  panel "${t%%:*}" | grep "class=\"selnote\".*${t##*:}:1" >/dev/null \
    || fail "selection: no note for ${t%%:*} at ${t##*:}:1"
done
notes=$(grep -c 'class="selnote"' "$sheet" || true)
[[ $notes == 3 ]] || fail "selection: expected 3 notes, found $notes"

# A changed token makes --check fail and name the sheet.
fresh
run >/dev/null 2>&1
sed -i 's/"#dd8986"/"#dd8987"/' "$scratch/root/design-tokens.json"
out=$(run --check 2>&1) && fail "stale: --check passes after a token changed"
grep -q 'themes.html is stale' <<<"$out" || fail "stale: the message does not name themes.html"

# A changed swatch colour makes --check fail on screens.html too.
fresh
run >/dev/null 2>&1
sed -i 's/"#282828"/"#282829"/' "$scratch/root/design-tokens.json"
out=$(run --check 2>&1) && fail "stale swatch: --check passes after a background changed"
grep -q 'screens.html is stale' <<<"$out" || fail "stale swatch: the message does not name screens.html"

# A missing sheet is stale.
fresh
run >/dev/null 2>&1
rm "$scratch/root/design/renders/themes.html"
run --check >/dev/null 2>&1 && fail "missing: --check passes without a sheet"

# A theme in the tokens that is not a candidate is refused, not drawn silently.
fresh
python3 - "$scratch/root/design-tokens.json" <<'PY'
import json, sys
p = sys.argv[1]
t = json.load(open(p, encoding="utf-8"))
t["colors"]["themes"]["unknown-theme"] = t["colors"]["themes"]["nord"]
json.dump(t, open(p, "w", encoding="utf-8"), ensure_ascii=False, indent=2)
PY
out=$(run 2>&1) && fail "unknown: the generator accepts a theme outside the twenty"
grep -q 'unknown-theme' <<<"$out" || fail "unknown: the message does not name the theme"

if ((failures)); then
  echo "$failures failure(s)" >&2
  exit 1
fi
echo "gen-theme-sheet: all tests pass"
