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
A remote default whose name is not UTF-8 (Git allows it) is read through
`refs/remotes/origin/HEAD` itself, so the name never reaches an argument;
the heading shows it with the bytes it cannot show replaced.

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

The hub reads `git version` once per connection to a desk; a new
connection reads it again, so a desk replaced under the same name never
inherits the old one's. The full lazy-fetch guard
in [upstream commit 7b70e9efb18c](https://github.com/git/git/commit/7b70e9efb18c)
shipped in [Git 2.45.1](https://raw.githubusercontent.com/git/git/v2.45.1/Documentation/RelNotes/2.45.1.txt)
and the 2.39.4, 2.40.2, 2.41.1, 2.42.2, 2.43.4 and 2.44.1 maintenance
releases. Earlier versions in those series, and unrecognized versions,
must pass a repository config probe just before every commit-history call:
each call of the section's read, a commit's files and a file's diff. A
promisor remote, a remote with only a `partialCloneFilter` (Git 2.38
counts it as a promisor), an `extensions.partialClone` entry or an
inconclusive probe leaves the section absent, or the open commit's files or
diff failed with Retry. The uncommitted list keeps its previous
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

Known limits (Codex 283, review 287c, Codex 287, review 291):

- On a desk with that older Git, the probe and the call are two processes:
  a repository made a partial clone between them is read once without the
  guard.
- On that older Git the probe must also find the format record that
  `git init` and `git clone` write into a repository's own config, so a
  `GIT_CONFIG` the core inherited (which redirects `git config` alone)
  makes the section stay away rather than pass. One pointing at another
  repository's config still passes, as that file has the record too, and
  so does one pointing at a file with the record but not all of the
  repository's config (a promisor kept in an included file, for one). A
  repository whose config lacks the record hides the section on that Git,
  as a partial clone does.
- The desk's Git is read once per connection: a Git replaced on the desk by
  an older one while the phone stays connected keeps the earlier reading
  until the next connection.
- On every desk, a file row's key on the phone is its position in the
  list, so after a refresh that adds or drops a file before it, the screen
  keeps its scroll place by position rather than by file. The keys are
  unique, so nothing collides.
- When the log hits the 8 MiB cap, each of up to 50 subjects is read on its
  own with the usual 30 s limit. On a desk that answers slowly the section
  can show "Reading" for a long time, and the uncommitted list waits with
  it on the first open: half an hour or more with a newer Git, about an
  hour or more on an older Git (a probe before each read), about two hours
  or more on Git 2.25 to 2.30 (a stat read and its probe for each merge
  too). These are the subject reads alone; the other calls of the section
  come on top.
- A commit's files reply that lands after a refresh dropped the commit is
  not kept. No test fails without that half of the tap fix; the next
  refresh's prune removes such an entry anyway.

## Risks

- A stale `origin/HEAD` (default branch renamed upstream): the heading
  names what was used, so it is visible.
- Very long histories: bounded by the merge base and the 50 cap; a
  `merge-base` over a huge history is the slowest call and gets the same
  timeout as today's calls.
