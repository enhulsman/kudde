## 1. Spec review

- [x] 1.1 Draft the proposal, design, Spaces delta and tasks for #95.
- [x] 1.2 Run `openspec validate live-sibling-panes --strict`.
- [x] 1.3 Stop for owner review and record the decisions before any tests or
  implementation.

## 2. Tests first, after owner review

- [x] 2.1 Map every approved delta scenario to named coverage, with an
  assertion for each normative rule. Keep the existing step, deliberate
  input and overview scenarios in that map. Preserve existing tests that
  already prove them. Record the expected failures of new or adapted
  regression tests before changing production code.
- [x] 2.2 Membership and lifetime. Start with `DeskOrderTest`,
  `AgentKeeperTest` and `AgentRouteRig`. Exercise shell eligibility,
  exclusions, single-pane tabs, one watcher per eligible sibling, key
  isolation by machine/space/tab, reordering and membership changes,
  same-tab swaps, the former active pane becoming watched, clean release
  on leaving/changing/desk-closing a tab, desk moves of the shown pane,
  stop/return, connection drop and reconnect. Check pending opens and
  callbacks after release and after replacement by the same key. Assert
  watcher events never drive focus,
  seen marks, attention, the shown pane's lifecycle or navigation.
- [x] 2.3 Rendering and input. Extend `AgentRouteStepTest` and
  `AgentRouteSizeTest` through the real route with `AgentRouteRig`.
  Deliver a full frame and row update, hold back the shown attach reply,
  and assert the first paint at the desk grid, then the live replacement.
  Check missing/disconnected frames, no stale disk or observer overwrite,
  399/400 ms, early departure, deliberate input with ordered delivery once,
  hidden input, covered terminal and real phone grid measurement. Retain the
  overview still-picture check.
  (In `AgentRouteSiblingTest`, with the 399/400 ms, early departure and
  input cases in `AgentRouteStepTest` and the covered and measured grid
  cases in `AgentRouteSizeTest`.)
- [x] 2.4 Wire behavior. Start with
  `crates/kudde-mobile/src/hub/tests/term.rs`. Distinguish channels for
  sibling observers and the shown pane. Assert `terminal.attach` with
  `observe: true`, unchanged desk size, no observer active attach,
  `RESIZE`, input or focus, observer reattach at a desk size change, and
  exactly one wire `CLOSE` per released live stream, including a delayed
  attach reply. Verify reconnect shows only new ready frames.

## 3. Implementation and verification, after red tests

- [x] 3.1 Add tab-scoped membership and watcher ownership to the production
  route with generation-safe handoff to the per-agent keeper. Keep the
  observer callback limited to its frame data and readiness.
- [x] 3.2 Use the watched image as a transient opening seed while preserving
  the shown pane's measured grid, dwell, input, and release rules. Rerun
  the recorded red cases and record their pass results.
- [x] 3.3 From the worktree root, run the workspace disk guard followed by
  `cargo test --locked --features kudde-mobile/vt,kudde-mobile/spike`.
  From `android/`, run the disk guard followed by
  `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
  (30 December: 1,525 Rust and 2,479 Android tests, 0 failed, goldens verified.)
- [x] 3.4 Run design's busy-tab device checks. Compare idle and continuous
  output traffic on Wi-Fi and mobile data, and record pane and watcher
  counts, duration, frame readiness, memory and listener/thread counts,
  desk sizes, and transition timings. Check keyboard isolation on a phone.
  Record results before proposing a cap and list any device checks pending.
  (30 December, on the test phone over Wi-Fi: design, "Measured". Pending:
  mobile data, as that phone has no SIM; the traffic there is the same stream.)
- [ ] 3.5 Record the approved build commit, scenario-to-test mapping, checks
  and measurements in the build report.
