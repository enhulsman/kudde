# Keep sibling panes live while browsing a tab

When you swipe to another pane in the open tab, its latest watched screen
shows straight away. Its size on the desk stays put while the phone watches.
A pane reached by a swipe still takes over at phone size after the existing
400 ms wait, or sooner on deliberate input. Closing or leaving the tab
releases its watchers.

## Why

Today a swipe can show the last saved screen or the opening background until
the destination attaches. Issue #95 follows up on screen-stack design D7(B)
by preparing the sibling's screen while the person is still in the tab.

## What Changes

- Watch the other live swipe stops in the current tab while the activity is
  started. Give those watches the lifetime of the tab across pane changes.
- Use the latest ready observer frame for the first paint of a same-tab step.
  The shown pane's own session still handles its input, grid and takeover.
- Reconcile against current desk membership and release watches when their
  pane leaves the group, the tab closes or changes, or the activity stops.

## Owner review

**Settled, 28 Nov.** “this applies on Wi-Fi and mobile data alike, with no
network-type switch.”

The draft uses these assumed owner decisions for review before tests or code:

- **Cap.** Watch every eligible sibling in the current tab, with one watcher
  per pane and no separate numeric cap. Measure a busy multi-pane tab before
  proposing a cap.
- **Backgrounding.** Release sibling watchers when the activity stops and
  reopen the current tab's watchers on return. Keep the shown pane's
  existing lifecycle.
- **Mobile data.** Use the same behavior on both network types, with no extra
  toggle or network-specific throttle. Measure idle and continuous-output
  traffic and report the pane count and duration.
- **Scope and fallback.** Include live swipe stops, including plain shells.
  Keep overview tiles as still pictures. Use the existing opening fallback
  if the watcher has no frame yet or disconnects, until a live frame arrives.

## Impact

- Affected capability: `spaces`.
- Expected code paths: the Android Agents route, tab membership, and terminal
  opening and frame handling. The Rust hub wire tests cover observer behavior
  using the existing desk protocol.
- Out of scope: D7(A)'s general last-screen cache, #94 reconnect presentation,
  live overview tiles, gesture and motion changes, new network settings,
  desk layout or protocol changes, and changes to attention behavior.
