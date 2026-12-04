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

`merge-base <base-id> <head-id>` to tell a missing branch point apart, then
`log <base-id>..<head-id>` (every commit reachable from HEAD and not from the base,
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

### D5. Desk Git and repository configuration

The hub caches one `git version` result per desk. The full lazy-fetch guard
in [upstream commit 7b70e9efb18c](https://github.com/git/git/commit/7b70e9efb18c)
shipped in [Git 2.45.1](https://raw.githubusercontent.com/git/git/v2.45.1/Documentation/RelNotes/2.45.1.txt)
and the 2.39.4, 2.40.2, 2.41.1, 2.42.2, 2.43.4 and 2.44.1 maintenance
releases. Earlier versions in those series, and unrecognized versions,
must pass a repository config probe before any commit-history call. A
promisor remote, an `extensions.partialClone` entry or an inconclusive
probe leaves the section absent. The uncommitted list keeps its previous
behavior. So on a desk with an older Git, a partial clone's Changes screen
looks as it did before this change: the uncommitted list only, and with
nothing uncommitted, "No changes since the last commit" over "Committed
changes do not show here." Other repositories on that desk show their
commits as usual. Git 2.25 through 2.30 use a two-tree shortstat against each merge's
first parent. [Git 2.31](https://raw.githubusercontent.com/git/git/v2.31.0/Documentation/RelNotes/2.31.0.txt)
added the combined log option.

History calls ignore replacement refs and grafts, cancel the configured diff
order file and pin UTF-8 output.

As in the original Changes design, uncommitted reads can run configured
clean filters. Git can also read objects from alternates, including object
stores outside the repository.

The merge-base, log and count use the HEAD object ID already read for
the uncommitted list. The log limits records and subject display width, then
the parser cuts subjects to 200 bytes on a character boundary. If the combined
output hits the 8 MiB transport cap, the reader gets metadata and stats
separately from subjects. Each subject can then use its capped prefix without
losing the next row.

## Risks

- A stale `origin/HEAD` (default branch renamed upstream): the heading
  names what was used, so it is visible.
- Very long histories: bounded by the merge base and the 50 cap; a
  `merge-base` over a huge history is the slowest call and gets the same
  timeout as today's calls.
