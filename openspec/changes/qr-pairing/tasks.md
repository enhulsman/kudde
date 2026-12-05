## 1. Owner

- [x] 1.1 Owner picks the four decisions. (5 December 10:24: code carries keys, user, port and addresses; `qrencode` script; CameraX with ZXing, permission on first scan; 1.x after the fix rounds. Local branch only, nothing shipped, nothing on the test phone, no `sudo` install of `qrencode`.)
- [ ] 1.2 Owner approves the new texts word for word (proposal table).
- [ ] 1.3 Render of step 1 with the button, the camera reason screen, the refused line and the scan screen, paper and graphite, signed off.

## 2. Tests first, from the scenarios

- [x] 2.1 Desk script: `scripts/test-kudde-pair.sh` against stub `ssh-keygen`, `id`, `hostname`, `ip`, `ifconfig`, `sshd`, `tput` and `qrencode` on the `PATH` (the stub `qrencode` writes its input to a file): the Linux code with Wi-Fi and VPN, loopback/Docker/bridge left out, five addresses at most, `-p`, `sshd -T` port, WSL line, no `qrencode`, no host keys or none readable, narrow terminal, a bad `-p`, at most eight keys, duplicate addresses, a host name with a domain, macOS `ifconfig` (down interfaces left out), no address tool, nothing written. (Eight keys and five addresses keep the code far under 1,024 characters, so the script needs no length check.) Listed in `scripts/ci-changes.sh` with the other script tests.
- [ ] 2.2 `kudde-mobile` `pairing.rs`: parser cases from D1 (field order, unknown field, default port, `k` count and shape, `a` count and checks, `u` check, version above 1, not kudde, length cap, empty values, duplicates).
- [ ] 2.3 `kudde-mobile` search: against test SSH servers on loopback with known host keys: earliest-in-list match within the one-second window, a later-listed match first, mismatch reported only without a match, nothing answered, no authentication attempted on any address (the test server records it), the 20-second limit under paused time.
- [ ] 2.4 `kudde-mobile` hub: `add_machine_pinned` lists the machine with the key confirmed in one commit; no unpinned connection starts; a taken name lists nothing.
- [ ] 2.5 Android: step 1 button and line; permission flow (never asked, not now, refused, granted, camera fails) through a seam; scan screen texts and outcomes with a fake decoder; search outcomes on step 1 (found, nothing answered, mismatch, typed address after a held key, forget, leave); step 2 without "Compare the fingerprint" for a scanned key; password way without the trust dialog; TalkBack labels; screenshots in both themes.
- [ ] 2.6 Record the red runs before implementing.

## 3. Implement and verify

- [x] 3.1 Desk script. (5 December: `scripts/kudde-pair.sh`, `scripts/test-kudde-pair.sh` 22 runs green against stand-ins on a PATH of their own; no `qrencode` is installed here. Red before the script: every run failed. The tests found one real bug on the way: on macOS an interface that is down was listed. Two test mistakes were fixed (the code is `qrencode`'s third argument; the test's own stderr file sat in the folder it compares). CI: routed with the other script tests, `scripts/test-ci-changes.sh` 100 of 100 (3 red before the route), and a step in the rust job. One text added beyond the proposal's table: "Usage: kudde-pair.sh [-p port]" for a wrong argument, sent for approval with the rest.)
- [ ] 3.2 Rust parser, search, `add_machine_pinned`, UniFFI.
- [ ] 3.3 Android: dependencies (CameraX, ZXing core), permission, scan screen, step 1 changes.
- [ ] 3.4 A short `docs/pairing.md` (the one line, what the code holds, the WSL note); the site's Setup guide in its own change.
- [ ] 3.5 Gates: workspace tests, Clippy, fmt, Gradle unit tests, screenshots verified, script tests, APK size before and after.
- [ ] 3.6 Phone checks in the owner's sitting (design, "Phone checks").
