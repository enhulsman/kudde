## ADDED Requirements

### Requirement: The branch's commits not on main are listed
Below the uncommitted list, the Changes screen SHALL show "Commits not on
<base> (<n>)": the commits reachable from HEAD and not from the base, newest
first, at most 50 followed by "Showing the newest 50 commits", each shown as
its subject, short id, time ago and number of files. The base SHALL be the
remote's default branch as recorded on the machine (`origin/HEAD`), else
local `main`, else `master`, and SHALL be named in the heading. The phone
SHALL NOT fetch. With no base found the screen SHALL read "No main branch
found. Looked for the remote's default, main and master."; with no common
commit, "Could not find where this branch left <base>"; with none beyond the
base, "No commits beyond <base>". The git calls SHALL be fixed argument
lists, read-only, with the existing environment.

#### Scenario: An agent that commits as it goes
- **WHEN** the agent made three commits on its branch and nothing is uncommitted
- **THEN** the screen shows "No changes since the last commit" and "Commits not on origin/main (3)" with the three commits

#### Scenario: Working on main itself
- **WHEN** the agent committed twice on main and has not pushed
- **THEN** the two commits show under "Commits not on origin/main (2)"

#### Scenario: No remote
- **WHEN** the repository has no remote and a local `master`
- **THEN** the heading reads "Commits not on master"

#### Scenario: Shallow clone
- **WHEN** the history stops before the branch point
- **THEN** "Could not find where this branch left origin/main" shows and the uncommitted list is unaffected

#### Scenario: Many commits
- **WHEN** 300 commits are not on the base
- **THEN** the newest 50 show, followed by "Showing the newest 50 commits"

### Requirement: A commit opens its own files and diffs
Tapping a commit SHALL list its files as the uncommitted list does, against
its first parent, and a file SHALL open in the existing diff view. A merge
commit's list SHALL read "Merge commit, shown against its first parent".

#### Scenario: A commit's diff
- **WHEN** Ezra taps a commit that changed two files and opens one
- **THEN** that file's diff in that commit shows, with the existing caps
