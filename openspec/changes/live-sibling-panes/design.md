# Live sibling panes

## Ownership and membership

`AgentsHome.tab` uses `DeskOrder.stops` on the latest hub snapshot at step
commit. Reuse that definition for the watcher set, including ordinary shells
from `others`. Derive the tab from the current `AgentKey`'s own stop in that
result. Its identity is `(machine, spaceId, tabId)`, using the layout's
normalized IDs. A watch entry is keyed by the sibling's normalized terminal
address within that identity. Require a live, listed stop for the current
pane too. A disconnected machine's retained layout, a loose terminal, a
sub-agent, a placeholder, or a vacant cell provides no watcher membership.

Keep the owner in the `AgentsRoute` scope above `AgentHost`'s
`remember(AgentKey)`. Chat or a cover over the base belongs to the same
open visit and tab. A standalone overview or home screen has no watcher
owner. A desk layout change can change the set or move the tab identity
while the shown terminal stays open under the existing navigation rules.
An activity recreation disposes the old owner and derives the new set from
current state. Watch entries and their frames are transient.

## Reconciliation and recovery

The desired set while the activity is started is all eligible stops in the
current tab minus the shown pane. Use set reconciliation on committed
navigation, authoritative hub snapshots and lifecycle events. Reordering,
renaming, or updating an agent's status leaves matching entries intact. An
unchanged tab identity on a step preserves all unaffected siblings. Detach
the old shown session on its normal release path before opening the
observer for that pane if it still belongs to the set.

Invalidate and remove entries before closing their handles so queued frames,
states and late open results cannot populate a retired entry or a new entry
for the same key. Tear down each handle once. A pending attach that replies
after release must retire its returned stream as well. If the connection is
still live, that stream's drop sends wire `CLOSE`. If the link is gone,
release locally and let connection teardown retire its streams. Cancel
pending watcher work on route disposal and `ON_STOP`, even with a cover or
with Stay connected enabled. Recompute once on `ON_START` from current
membership and connection state. The shown pane retains its existing
background policy.

On machine disconnect, invalidate and release that machine's watchers. A
snapshot that reestablishes connected membership rebuilds the desired set.
Within a live connection, reuse `term.rs`'s retry and desk-size reattach on
the same handle. Waiting, failed, ended or fresh-attach state makes the
previous frame ineligible. Require a new complete first frame before the
entry can seed a later visit. A missing hub or failed open must neither
leave a ready entry nor start a tight retry loop. Retry on hub availability
or a subsequent relevant lifecycle/connectivity update without duplicating
an existing handle.

## Watch-only sessions

`HubPorts` reaches UniFFI `openTerminal` with `at_phone_size = false` for
every sibling. The required attach dimensions are positive placeholders on
this path. `viewer.rs` asks for `terminal.attach` with `observe: true` and
uses the desk-reported dimensions for the VT. The existing diagnostic size
read may run. The watcher owner gets only frame readiness and a close
operation. Its listener consumes frame and state messages in order and has
no reference to the active editor, focus, attention or navigation. Interrupt
reports are ignored. The handle is never used for input, `lead`, `phoneSize`
or focus operations. An observer reattach caused by a desk size event stays
an observer. Protocol credit and `CLOSE` retain their existing meaning.
The overview still uses the separate `terminal.read` still-picture route.

## Rendering handoff

1. On a committed same-tab step, take the destination's latest complete
   observer image from the same connected tab before reconciliation releases
   its watcher. Check against the same current membership that accepted the
   step. Pass the snapshot once to the new `AgentKeeper` generation. Other
   entry paths and the step's existing choice of chat or terminal retain
   their existing opening behavior.
2. A Rust VT emits a full first frame and later frames can be row deltas.
   Apply them in order to one `TerminalGrid` per watcher and take a
   self-contained snapshot at handoff. A queued delta on an old generation,
   or a delta before the current attach's full frame, cannot seed a visit.
   Store data off the Compose drawing path. Keep frame application and
   snapshot/release serialized for that entry, without posting each hidden
   update to the UI or retaining a frame history.
3. Draw the snapshot as the shown session's opening seed, in its desk grid
   with the existing terminal renderer fit. It is the latest watched image
   at the step. The new shown session replaces it on its first accepted live
   frame, even when the new grid differs. Prefer the seed over an async disk
   result. If no valid watched frame is ready at the step, use the existing
   opening fallback. A seed is display data and does not mark the shown
   session painted or become a new cache entry by itself.
4. The destination's watcher is retired before the shown session opens.
   Keep `AgentKeeper`, `TerminalSession` and `TerminalOpener` in charge of the
   shown pane. At 400 ms the existing opener may attach as before. Only a
   real measurement of the top terminal is eligible for takeover. The seed
   dimensions never feed the opener or size settler. The existing deliberate
   input path may open earlier and delivers the input once to the shown
   session. Early departure cancels that visit's pending open. The old
   keeper, editor, keyboard, input hooks and renderer are never handed to
   the sibling watcher or successor.

## Resource and transition checks

Each observer currently adds a Rust task and VT, a native listener thread
and a callback queue. Keep one current grid per watch, with no hidden
Compose tree, renderer, editor, periodic poll or network-specific setting.
Apply ordered deltas without a second per-frame queue on the UI executor.
Check the existing native callback queue for buildup under sustained output.
If it does build up, coalesce only at a boundary that preserves a complete
image. Dropping arbitrary row deltas would make the swipe image incorrect.

Use a comparable pre-change run and the new build on the test phone. Start
with six eligible panes (one shown, five watched), using the same grid sizes
and content on baseline and feature runs. On Wi-Fi and on mobile data, run
separate two-minute windows with idle siblings and with continuous sibling
output. Hold the shown pane idle during the traffic windows. Record actual
pane and watcher counts, grid sizes, run durations, output rate, bytes
received and sent by the app and rates, including the cost of initial attach
as a separate reading. If available, include a busier valid tab and report
its actual pane count. Use invented content for all runs.

In a separate swipe run under the same idle and sustained-output loads,
record whether each destination had a complete frame at commit, how often
first paint used it, and elapsed time from step to paint and to live
replacement. Record process memory and listener/thread counts before,
during and after the watches, including repeated swipes and stop/return.
Compare frame timings and jank against the matching baseline. Check that the
seed fits the desk grid on a phone, that only the shown terminal can measure
or take input during a transition, and that hidden updates do not cause
whole-route redraws. Check desk dimensions before and after the watch run.
The added memory, data and listener cost are cumulative. Confidence is high
about the per-open listener allocation in the current source, and unknown
about the measured cost on a busy tab. Report the measurements before
proposing any separate watcher cap.

## Measured

30 December, test phone, Wi-Fi: a tab of six panes, one shown and five watched
at 200x120. Busy means about 20 lines a second in each watched pane. The
baseline is the same build with the watches switched off. Two-minute windows,
but 30 seconds for the final busy one.

| | off | first build | final build |
|---|---|---|---|
| Received on opening the tab | 5 kB | 821 kB | 60 kB |
| Received idle, per minute | 7 kB | 13 kB | 7 kB (before the history change) |
| Received busy, per minute | 9 kB | 693 kB | 736 kB |
| Processor time busy, per minute | 0.6 s | 97 s | 10 s |
| Threads, tab open | 38 | 40 | 41 |
| Memory (PSS) after the busy window | 174 MB | 256 MB | 214 MB |
| Slow frames while swiping, busy | 4.9% | 5.2% | 5.4% |

Two changes came out of it. A sibling is drawn at most once a second, after a
quick first second that starts with its first output: each redraw of a busy
desk-sized pane had cost about 15 ms of processor time, 100 times a second,
for a picture only a swipe shows. And a sibling attaches without scrollback,
which that picture never shows. So the first picture of a swipe can be up to
a second old; the shown pane's own frame replaced it within half a second.

Every swipe (10 per run) landed on its pane, the watched panes kept their desk
size throughout, and the threads were released on leaving the tab. No cap on
the number of watchers is proposed: what is left follows the panes' output.
