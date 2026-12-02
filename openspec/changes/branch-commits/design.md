## Context

`kudde-changes` builds every git call from a fixed `Shape` (`call.rs`),
with fixed prefixes (no pager, literal paths, no fsmonitor, no index
refresh) and environment (no optional locks, no lazy fetch, C locale), run
through `machine.exec`. It lists uncommitted work only.

## Decisions

### D1. The base, in order

1. `git symbolic-ref --quiet refs/remotes/origin/HEAD` → e.g.
   `refs/remotes/origin/main`, shown as `origin/main`.
2. Else `rev-parse --verify --quiet refs/heads/main`, then `master`.
3. Else "No main branch found..." and no section.
A repository whose remote is not called `origin` falls to step 2; recorded.

### D2. The commits

`merge-base <base> HEAD` to tell a missing branch point apart, then
`log <base>..HEAD` (every commit reachable from HEAD and not from the base,
merged side branches included), newest first, at most 50, with subject, id, author time and file
count (`--format` with fixed fields, NUL-separated, subjects cut at 200
bytes). No merge base (unrelated or shallow history): "Could not find where
this branch left <base>". HEAD equal to base: "No commits beyond <base>".

### D3. A commit's files and diffs

`diff-tree -r --numstat -z <parent> <commit>` for the list, the first
parent for merges, the empty tree for a root commit; a file's diff through
the existing diff shape with the two commits as its ends. Same caps as
today (1,000 files, long-diff and too-large rules).

### D4. Refresh

The section is read with the uncommitted list, on the same triggers; a
commit's files and diffs never change, so they are read once.

## Risks

- A stale `origin/HEAD` (default branch renamed upstream): the heading
  names what was used, so it is visible.
- Very long histories: bounded by the merge base and the 50 cap; a
  `merge-base` over a huge history is the slowest call and gets the same
  timeout as today's calls.
