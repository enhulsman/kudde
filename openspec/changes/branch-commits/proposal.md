# Branch commits in Changes (#52)

## Summary for the owner

**Yours to decide** (each with my pick; nothing is built until you answer):

1. **What "main" is.** My pick: the remote's default branch as this
   machine last knew it (`origin/HEAD`, e.g. `origin/main`), else a local
   `main`, else `master`; the section's heading names the one used. The
   phone never fetches, so it is as fresh as the desk's last fetch. A plus:
   an agent working on main itself shows its commits not pushed yet. The
   other way: local `main`/`master` first, which hides commits already
   merged into a local main but not pushed.
2. **What a commit opens.** My pick: each commit opens its own files and
   diffs, as the uncommitted list does; a merge commit opens against its
   first parent. The other way: one combined diff of the whole branch
   against main (shorter to read, loses the steps).
3. **How much.** My pick: the newest 50 commits, below the uncommitted
   list, each as its subject, short id, how long ago, and its number of
   files. The other way: a separate tab.

**What changes for you:** an agent that commits as it goes no longer leaves
Changes empty. Below "No changes since the last commit" (or below the
uncommitted files) comes "Commits not on origin/main (3)", and tapping one
shows its files and their diffs, read-only as everything on that screen.

**New texts, word for word** (approved as written on 3 December):

| Where | Text |
|---|---|
| Section heading | Commits not on <base> (<n>) |
| None | No commits beyond <base> |
| No base found | No main branch found. Looked for the remote's default, main and master. |
| History cut short (shallow clone) or no common commit | Could not find where this branch left <base> |
| Cap | Showing the newest 50 commits |
| Commit row | <subject> · <short id> · <time ago> · <n> files |
| Commit row, spoken | Commit <subject>, <time ago>, <n> files |
| Merge commit, in its file list | Merge commit, shown against its first parent |

"Committed changes do not show here." under "No changes since the last
commit" is dropped when the section shows.

## Why

Decision 2 of the Changes view kept v1.0.0 to uncommitted work because
the main branch had to be guessed; #52 sets the rule.

## What changes

- New fixed git calls, read-only like the rest: find the base
  (`symbolic-ref refs/remotes/origin/HEAD`, then `rev-parse --verify` of
  `main` and `master`), the commits (`rev-list`/`log` from the merge base
  to HEAD, newest 50), one commit's files (`diff-tree`), and one file's
  diff in a commit. Same environment as today: no locks, no lazy fetch,
  no pager.
- The screen gets the section and a commit's file list; diffs reuse the
  existing diff view.

## Not in this change

- Fetching, pushing or anything that writes.
- Picking another base on the phone.

## Impact

- `kudde-changes`: the new call shapes and parsers (UniFFI types for
  commits); `kudde-mobile` `hub/changes.rs`: reading them on refresh.
- Android: the section, the commit list and the commit's file list.
- Collisions: #53 and #45 add diff and file views of their own (no shared
  component yet); #74's screenshots should follow this.
