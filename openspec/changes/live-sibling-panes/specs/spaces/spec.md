## MODIFIED Requirements

### Requirement: Passing through leaves the desk's sizes alone
A terminal reached by a step SHALL initially show its ready watched frame
when available for the step, or the existing opening fallback. Its own
shown-pane session SHALL open once it has been on screen for 400 ms,
counted from the step that showed it, at the phone's size where that
applies. Only a real grid measurement of the top terminal SHALL qualify
for phone-size takeover. A step here is every step on the title bar:
sideways inside the tab, and up or down through the agents that need the
person; and each of the four screen-reader actions that open a terminal.
If the person leaves before 400 ms without deliberate input, the
shown-pane session SHALL NOT attach or resize the terminal. Observe-only
sibling watches are independent of this wait. A terminal opened by a tap
SHALL open at once, as today.

#### Scenario: Three quick steps
- **GIVEN** the terminals A, B, C, D in one tab, in that order, and A open
- **WHEN** the person steps to B at 0 ms, to C at 300 ms and to D at 600 ms, and stays on D
- **THEN** D's shown-pane session opens at 1000 ms at the phone's size, B and C never open shown-pane sessions, and any sibling attaches to B or C are observe-only and leave their desk sizes alone

#### Scenario: Three slow steps
- **GIVEN** the terminals A, B, C, D in one tab, in that order, and A open
- **WHEN** the person steps to B at 0 ms, to C at 450 ms and to D at 900 ms
- **THEN** the shown-pane sessions open for B at 400 ms, C at 850 ms and D at 1300 ms, and B's and C's shown-pane sessions detach when left

#### Scenario: Two quick steps up
- **GIVEN** the agents P, Q and R need the person, in different spaces, and P is open
- **WHEN** the person swipes up on the title bar at 0 ms, to Q, and again at 200 ms, to R, and stays on R
- **THEN** R's shown-pane session opens at 600 ms, and Q's shown-pane session never attaches and Q keeps its desk size

#### Scenario: A screen-reader step waits too
- **GIVEN** a screen reader is on and the open terminal has a next stop B in its tab
- **WHEN** the person chooses the action "Next terminal" at 0 ms and stays on B
- **THEN** B shows its ready watched frame at once, or the existing opening fallback if none is ready, and its shown-pane session opens at 400 ms

#### Scenario: Left just before the wait ends
- **GIVEN** the person stepped to B at 0 ms
- **WHEN** the person steps on at 399 ms
- **THEN** B's shown-pane session never attaches

#### Scenario: Still there when the wait ends
- **GIVEN** the person stepped to B at 0 ms
- **WHEN** 400 ms have passed and B is still on screen
- **THEN** B's shown-pane session opens at 400 ms, and a step at 401 ms detaches that session

#### Scenario: A tap is not delayed
- **WHEN** the person taps a row in the Spaces view
- **THEN** the terminal is opened at once

### Requirement: Input during the wait is never lost
Input to a terminal that is still in its wait SHALL end the wait: the
terminal SHALL be opened at once and the input SHALL then be delivered to
it once, in the order given. This applies to controls available on the
destination. A step to another terminal retires the previous terminal’s
keyboard and hides its keys row. Input here is a typed character, backspace, a
key of the keys row, the interrupt key, a tap or a drag on the terminal, a
tap on the chip above the keys, and sending the compose sheet's text. When
the terminal cannot be opened at that moment (no running connection, or the
phone's grid is not known yet), keys and taps SHALL do nothing, and the
compose sheet SHALL stay open with its text and the message "Not sent: the
terminal is not connected yet"; nothing SHALL report text as sent that was
not handed to an attached terminal. A shown-pane session opened by such input SHALL detach when the person leaves it,
as today. Sibling watches SHALL never deliver input.

#### Scenario: Typing during the wait
- **GIVEN** the person stepped to terminal B at 0 ms and B can receive keyboard input
- **WHEN** the person types "y" at 150 ms
- **THEN** B is opened at 150 ms and receives "y" once

#### Scenario: The previous keyboard closes on a step
- **GIVEN** terminal A has its keyboard and keys row open
- **WHEN** the person steps to terminal B
- **THEN** the old keyboard and keys row close, and any late input from A is discarded

#### Scenario: Two keys in a row
- **GIVEN** the person stepped to terminal B at 0 ms and can use B’s keys row
- **WHEN** the person taps esc at 100 ms and the down arrow at 120 ms
- **THEN** B is opened at 100 ms and receives esc and then the down arrow, each once

#### Scenario: A tap on the terminal
- **GIVEN** the person stepped to terminal B at 0 ms
- **WHEN** the person taps the terminal at 200 ms
- **THEN** B is opened at 200 ms, and the tap is not sent as a click

#### Scenario: Sending the compose text during the wait
- **GIVEN** the person stepped to terminal B at 0 ms and opened the compose sheet
- **WHEN** the person sends the text "run the tests" at 250 ms
- **THEN** B is opened at 250 ms, receives the text once, and the sheet closes

#### Scenario: The terminal cannot be opened
- **GIVEN** the person stepped to terminal B and no connection is running
- **WHEN** the person sends the compose text "run the tests"
- **THEN** the sheet stays open with "run the tests" in it, the message "Not sent: the terminal is not connected yet" shows, and the message about line breaks does not

#### Scenario: Input, then leaving
- **GIVEN** the person stepped to terminal B at 0 ms and typed "y" at 150 ms
- **WHEN** the person steps on at 300 ms
- **THEN** B received "y" once, its shown-pane session detaches, and no later input reaches B

#### Scenario: Leaving without input
- **GIVEN** the person stepped to terminal B at 0 ms and touched nothing
- **WHEN** the person steps on at 200 ms
- **THEN** B's shown-pane session never attaches and received nothing

## ADDED Requirements

### Requirement: Other swipe stops in the open tab are watched
The app SHALL watch every other eligible swipe stop of the open connected
tab while the activity is started, including plain shells, with one
watcher per pane and no separate numeric cap. The tab SHALL be identified
by machine, space and tab. A same-tab step SHALL
keep unaffected watchers open. The former shown pane SHALL become a
watcher after its shown-pane session is released if it is still eligible.
A membership change SHALL add and release the affected watchers according
to the current layout. A tab with only the shown stop SHALL have no sibling
watcher.

A sibling watch SHALL use an observe-only attach at the desk's grid. The
watch SHALL NOT take over, resize the desk, send input or focus, or mark a
terminal seen or update attention. These rules SHALL hold on Wi-Fi and
mobile data with no network-type switch or throttle. Overview tiles SHALL
continue showing still pictures.

#### Scenario: An open tab includes a shell
- **GIVEN** A is shown in a tab with B, a live plain shell, a placeholder, a vacant cell and a sub-agent, and another tab has C
- **WHEN** the current tab is opened
- **THEN** B and the shell each get one observer attach, and no other pane gets a sibling watch
- **AND** neither watcher sends an active attach, `RESIZE`, input or focus, changes the desk size, or affects seen marks or attention

#### Scenario: Swapping shown panes in the same tab
- **GIVEN** A is shown in a tab with B and C both watched
- **WHEN** the person steps to B and then to C
- **THEN** C's original watch continues until C is selected, A's watch starts after A releases its shown session, and B becomes watched when it is left
- **AND** each selected pane leaves the watcher set before its shown-pane session opens, and no previous keyboard, draft controls or late input carry over

#### Scenario: Only membership changes require reconciliation
- **GIVEN** A is shown with B and C watched
- **WHEN** the desk reorders the tab, then removes B and adds a live shell
- **THEN** reordering leaves both watches open, B's watch closes once on removal, C keeps its watch, and the shell gets one watch
- **AND** a later callback from B's released watch does not repopulate its entry or affect the shown pane

#### Scenario: A single eligible stop
- **GIVEN** A is the only eligible stop of its tab
- **WHEN** A is open
- **THEN** no sibling watcher opens

#### Scenario: The connection type changes
- **GIVEN** the same live tab is browsed first over Wi-Fi and again over mobile data
- **WHEN** the activity is started and the machine is connected in each run
- **THEN** the same sibling set is watched under the same rules without changing a network setting

#### Scenario: The overview holds still
- **GIVEN** a tab overview shows a still picture for B
- **WHEN** B prints more text while the overview remains open on that tab
- **THEN** the tile keeps its existing picture, and showing the overview alone opens no siblings

### Requirement: A same-tab step can start with the live watched screen
The app SHALL use the destination's latest complete image from its current
observer attach for the first terminal paint after a committed same-tab
step that shows its terminal, when that image is ready, without waiting
for takeover or a new attach reply. This image SHALL include applied row
updates, SHALL draw using its desk grid,
and SHALL give way to the first accepted live frame from the shown-pane
session. The watched image SHALL NOT set takeover dimensions. If the
watch has yet to produce a complete frame, has disconnected, or is no
longer current at the step, the terminal SHALL use its existing way of
opening until a live frame arrives.

#### Scenario: The newest watched image appears before takeover
- **GIVEN** B's observer has a desk-sized first frame and a newer row update, and the phone grid is a different size
- **WHEN** the person steps from A to B while the new shown-pane attach reply is held back
- **THEN** B's first paint shows both the unchanged rows and the newer update at the desk grid
- **AND** it shows before takeover, stays when 399 ms have passed, and gives way to B's first shown-session frame when it arrives
- **AND** at 400 ms with B still shown and measured, its shown session requests takeover with the phone's real grid

#### Scenario: No complete watched frame yet
- **GIVEN** B has a pending watch with no complete frame
- **WHEN** the person steps to B
- **THEN** B uses the existing opening fallback until its own live frame arrives

#### Scenario: A disconnected watcher cannot seed the next paint
- **GIVEN** B had a complete watched frame and its observer lost the stream
- **WHEN** the person steps to B while it is still an eligible stop but before the observer produces a new complete frame
- **THEN** the shown terminal uses the existing opening fallback, and the retired frame and late observer callbacks cannot replace it

### Requirement: Watches end when the tab is left or cannot be watched
The app SHALL release the old tab's watchers once, including pending opens,
when the shown visit closes, a different machine, space or tab is selected,
the tab closes on the desk, or the activity stops. A live stream returned after
release SHALL also be closed. Late callbacks SHALL be ignored. On activity
return, the app SHALL build the watch set once from the latest connected
tab membership. On machine disconnect, the app SHALL discard that
machine's watchers and their readiness. On reconnect it SHALL build the
current set from the connected layout. A still-open watcher that reattaches
on the same connection SHALL remain observe-only and require a new
complete frame. The shown pane SHALL keep its existing lifecycle and desk
layout updates SHALL keep their existing navigation behavior.

#### Scenario: Close or change tabs
- **GIVEN** an open tab has active sibling watches
- **WHEN** the person closes the shown visit or opens a pane in a different tab, space or machine
- **THEN** all old watches close once and only a newly opened, eligible tab gets watches
- **AND** reusing a tab ID in another space or on another machine does not reuse an old watch or frame

#### Scenario: A tab closes on the desk
- **GIVEN** a tab has active sibling watches and A is shown
- **WHEN** the desk closes the tab but A's terminal stays live
- **THEN** the watches close once and A remains shown with no current tab

#### Scenario: The shown pane moves to another tab on the desk
- **GIVEN** A is shown with B watched in its tab, and C is in a different tab
- **WHEN** the desk moves A to C's tab
- **THEN** A stays shown, B's watch closes once, and C gets one watch

#### Scenario: Stop and return with a pending open
- **GIVEN** an eligible tab with one ready watcher and another awaiting an attach reply, and Stay connected enabled
- **WHEN** the activity stops, a reply comes in late, and the activity starts again
- **THEN** the old watches are released once, the late stream is closed, and no old frame enters the new set
- **AND** the app opens one new watch per currently eligible sibling on return and leaves the shown pane's lifecycle alone

#### Scenario: A machine drops and reconnects
- **GIVEN** a connected tab has live sibling watches
- **WHEN** the connection drops and returns with a changed set of stops
- **THEN** watchers and ready frames from the old connection are released, and one new observer per current sibling opens
- **AND** nothing uses a pre-drop frame or reopens a pane that left the tab

#### Scenario: A desk resize causes an observer reattach
- **GIVEN** B has a ready watcher at the desk size
- **WHEN** the desk changes B's grid and the watcher reattaches
- **THEN** the new attach stays observe-only and sends no `RESIZE`, and B becomes eligible to seed again only after a new complete frame at the new desk size
