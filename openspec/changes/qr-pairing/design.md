# Design: pair with a machine by scanning a code (#118)

## Context

Step 1 of setup ("Where is it?") asks for an address, user, port and name,
lists the machine and reads its host key; step 2 has the person compare the
fingerprint, or trust it in the password way's dialog. The hub pins one
confirmed `SHA256:` fingerprint per machine (`confirm_host_key`), and the
password way dials pinned (`password_setup::dial`, `HostKeyCheck`).

## D1. The code is one line of text

```
KUDDE1;u=<user>;p=<port>;k=SHA256:<fp>,SHA256:<fp>;a=<addr>,<addr>
```

- ASCII only. A text longer than 1,024 characters is rejected whole, never
  cut (a cut could turn one address into another valid one). The script
  produces about 630 characters at most.
- The version is `KUDDE` followed by decimal digits up to the first `;`.
  `KUDDE1` is this version; a higher number is "from a newer kudde";
  `KUDDE0`, a leading zero or no digits is "not a code from the kudde
  setup line".
- Fields are separated by `;`, each `<letter>=<value>`; list values by `,`.
  Field order is free. Unknown fields are ignored, so a later version can
  add one without breaking this one. A known field given twice, an empty
  value, an empty list item or a duplicate list item makes the code
  invalid.
- `k` (required): one to eight `SHA256:` fingerprints, each `SHA256:`
  followed by 43 characters of unpadded base64. Every host key on the
  machine, so the phone need not know which key type the server offers.
  The code carries no key type.
- `u` (required): passes the hub's user check (`machines.rs` `validate`,
  the same rule as `MachineForm.kt`: 1 to 64 characters, no leading `-`, no
  white space, control character or `@`).
- `p` (optional, default 22): 1 to 65535.
- `a` (optional): up to five addresses, each passing the hub's address
  check, in the machine's order of preference.
- A text that breaks any rule above is "not a code from the kudde setup
  line".
- Not a link on purpose. If a web page or message could open kudde with a
  key filled in, a stranger could send a link that pins the stranger's
  machine, and the password way would then hand over the password. The
  scanner inside kudde reads only what its own camera sees; the phone's
  camera app shows the text and opens nothing.
- Residual risk, said plainly in the proposal and `docs/pairing.md`: the
  scan protects against an impostor on the network, not against a code from
  somewhere other than the person's own terminal. A QR code in a web page,
  a chat or a screenshot fixes the key, the addresses and the user just as
  a link would, and the password way then sends the password without a
  dialog. Only scan a code your own machine's terminal shows.
- Nothing secret is in it: fingerprints are public; a photo of the screen
  shows the user name and addresses.

The parser lives in the Rust hub (`pairing.rs`), exported through UniFFI,
so the rules are tested once.

## D2. Finding the machine

The hub dials every address of the code at once, at the code's port, with
step 1's 20-second limit. Each dial accepts only a host key whose
fingerprint is in `k` (`HostKeyCheck` takes a set instead of one pin) and
ends at the host key check, as `password_setup::dial` alone does (not the
probe, which sends the user name): `client::connect` returns after key
exchange, and nothing is sent after it. No `SSH_MSG_USERAUTH_REQUEST`
reaches any address; the phone key signs nothing.

- An address that answers with a key in `k` is a match. When the first
  match arrives, the hub waits up to one more second for an address earlier
  in the code's list, then keeps the earliest match in list order. The
  other dials are dropped.
- An address that answers with a key outside `k` is a mismatch. With no
  match, the first mismatch in list order is reported, with its address.
  A mismatch never stops a match elsewhere: the match is pinned, so the
  other answer cannot reach anything. Every mismatching fingerprint is
  returned, and step 1 keeps them as "ruled out" for the rest of the visit
  (D3).
- Every other failure is kept per address with its kind from "A machine
  that cannot be reached says why". With neither match nor mismatch: if
  any dial got Network off, the result is Network off; else if any address
  refused the port, the result is Refused for the first such address in
  list order (the machine answered, so the port is what to check); else
  "nothing answered", which carries the kind of the first address in list
  order (no answer if it was still open at the limit). After a scan step 1
  shows one line for it; a typed address searched alone (D3) shows today's
  text for that kind. The search ends when every address has failed or 20
  seconds pass, whichever is first.

The result carries the address, port, user, the matching fingerprint and
the key type the dial saw. No address in the code is the same as "nothing
answered".

While the search runs, step 1's fields are locked. Back stops it (every
dial is dropped) and leaves step 1 with the scanned keys held and no line;
a second Back leaves step 1. Process death during the search restores step
1 with the keys held and no search running. A new scan replaces the held
keys and the ruled-out set.

## D3. Adding the machine with the key trusted, held until step 2

On a match, step 1 fills Address, User and Port with what was found and
continues as if "Continue" had been tapped: the name is derived as today,
from the code's `<name>.local` address when it carries one (whichever
address was kept), else from the kept address; a taken name stops on the
Name field as today, with the keys held. The scanned keys stay held in
step 1 after a match, until Back from step 1, "Forget the scanned code" or
a new scan; while keys are held, "Continue" always runs the pinned search
(D2) on the typed address, never today's unpinned listing.

**Which hub call** depends on what step 1 is about. Every call writes in
one commit, so no connection to the machine ever runs unpinned:

- A new machine: `add_machine_pinned(name, host, port, user,
  fingerprint)` lists it with the key confirmed and `held` set.
- A listed machine that is unpinned and has never connected (step 1 after
  a typed address): `replace_machine_pinned(old_name, name, host, port,
  user, fingerprint)` removes it and lists the new one, held; the name
  follows the derivation.
- A listed machine that is pinned or held and has never connected (back
  from step 2, a resumed step 1): `update_machine_pinned(name, host, port,
  user, fingerprint)` changes the address, sets the pin and keeps it held;
  the name is kept and the Name field locked.
- A machine that has connected before ("Change the address" on its card):
  `update_machine_pinned` changes the address and sets the pin, and does
  not hold it. It already accepts the phone key, so connecting under the
  scanned pin is ordinary use: the hub restarts it, and setup follows the
  connection as after "Trust and connect".
- A listed machine that pins a different key at the same host and port (a
  reinstalled machine): nothing is written. The app asks the hub to retry;
  the hub's own pinned dial stops at the host key check and reports the
  changed key, so the existing changed-key screen follows with both
  fingerprints and its confirmed forget action. After that forget, the
  flow is today's; a new scan from step 1 then pins the new key.
- The changed-key screen itself offers no scan in this change.

**Held.** Only a machine that has never connected is held. The hub makes
no connection to a held machine at all:

- holding a machine stops any task it has (`live.stop()`) in the same
  commit, so a retry in backoff cannot reach it under the new pin;
- `spawn` refuses a held machine, so no caller starts one (`restart`,
  `kick` from `resume` and `retry`, `foreground`, `confirm_host_key`,
  `forget_host_key`, `import_machines`);
- `run_machine` checks `held` at the top of its loop as a second guard.

`held` is stored with the machine (`serde` default false); an export
leaves it out, and an imported machine is never held. The hub reports it
in `MachineView.held`. A held machine is unfinished: the home shows its
"finish setup" line (it has never connected), and its card reads "Its
setup is not finished." (today's text) with "Continue setup", which opens
step 2; it never reads "Paused".

**Releasing.** `release_machine(name)` clears `held`, sets
`startup_allowance` as `confirm_host_key` does, and starts the first
attempt, so the outcome table of "After trust, each outcome says what to
do" applies from there. It runs on:

- step 2's "Connect" (the manual way);
- the password way's Done and "cancelled, key added" outcomes, and its
  changed-key outcome (safe: the hub's pinned dial stops at the host key
  check and reports the changed key).

A typed edit releases too: `update_machine` (the typed path, with no
scanned keys held) clears `held` whenever it clears the pin, since a
changed host or port returns to today's flow with comparison. With host
and port unchanged, a held machine goes straight to step 2.

**Step 1 to step 2.** A successful listing of a held machine moves to step
2 at once: the search was the reach, so step 1 shows no "Connecting to…"
line after a scan. While the machine is held, step 2 shows both choices
with no failure line and no Unlock prompt, and:

- above the choices: "The host key came from the scanned code.";
- "Add it yourself" shows the Phone key variant of the command (no host
  key part: there is nothing left to compare), with the note "It adds this
  phone's key." followed by today's words on what the key is limited to;
  and "Connect" where "Compare the fingerprint" would be;
- the password way shows no trust dialog.

After the release these two lines go, and step 2 is today's for a machine
with a confirmed key. For any machine with a confirmed key, the command is
the Phone key variant with that note: after trust there is nothing to
compare (a change to "One command at the machine adds the key and shows
the host key").

**When the search finds no match**, step 1 keeps the scanned keys: User
and Port are filled, Address is empty for the person to type, and "The
machine's keys from the scanned code are kept: once it answers at the
address you type, there is nothing to compare." shows under the fields
with "Forget the scanned code". The line above the fields says what
happened:

- a mismatch: "<address> answered with a different key than the code: it
  is another machine, or something is in between. Check the port, or type
  the address you use for this machine."
- Network off: today's Network off text with "Open settings";
- Refused: today's Refused text for that address and port;
- nothing answered: "The code was read, but the machine did not answer at
  any of its addresses. Type the address you use to reach it."

"Continue" then runs D2's search on the typed address alone, showing
today's "Connecting to <address>:<port>…" and the 5-second line. A match
lists the machine as above. A key outside the code shows the mismatch line
for that address and lists nothing. Any other failure shows today's text
for its kind, with the fields open and the keys still held.

**What is kept, and for how long.** The held fingerprints and the
ruled-out set are part of step 1's saved state: the Compose saver
(`MachineFlows.saver`) and the setup checkpoint (`SetupCheckpoint`), so
they survive rotation, the background, process death and a cold launch,
like the typed fields. Both are public, and neither is the machine list.
Back from step 1 or a new scan drops both, "Forget the scanned code" the
held keys only, in both places. After "Forget the scanned code", a typed
setup in the same visit lists the machine as today; when the hub then
presents a ruled-out fingerprint, the app removes the machine this visit
added and shows the mismatch line for that address. It is never offered
for comparison.

Machines stores one confirmed fingerprint per machine, as today.

**Which address is kept.** The earliest match in the code's list. The desk
script lists the `.local` name first, then local addresses, then VPN
addresses: the safe order, because a Tailscale address may be answered by
Tailscale SSH, which ignores the phone key. When the kept address stops
working, "Change the address" and a new scan re-pin the new address
(above), so recovery stays scan-based.

Known limits:

- Under WSL with its default network the addresses WSL knows are not the
  ones the phone reaches. The scan still pins the key; the person types
  the address once. The desk script and the guide say so.
- A `.local` name kept at home does not resolve on another network; the
  card's "Change the address" and a new scan fix it.
- The search resolves a name once and the hub again later. If another
  device answers in between, the hub reports a changed key and the
  changed-key screen shows, as for any confirmed key.

## D4. The desk script

`scripts/kudde-pair.sh`, POSIX `sh`, about 150 lines with comments. The
Setup guide (README "Setting up", which the app's guide link opens, and
`docs/pairing.md`) gives it as one line, pinned to the release tag that
ships it, with the file's SHA-256 next to it, the commands that check it
(`sha256sum -c` on Linux, `shasum -a 256 -c` on macOS) and a note that it
can be read first. Step 1 in the app shows the same line too, in the
command box with Copy and Share, while the camera can be used (the
owner's pick, 6 December); the app keeps it in one constant, and
`scripts/test-kudde-pair.sh` fails when that constant and the guides'
line differ:

```
curl -fsSLO https://raw.githubusercontent.com/enhulsman/kudde/v<version>/scripts/kudde-pair.sh && sh kudde-pair.sh
```

The script:

- stops before anything else when run through `sudo` (`SUDO_USER` set and
  uid 0): "Run this without sudo, as the user kudde signs in as." A plain
  root login is allowed;
- takes the user from `id -un`; a name that fails D1's user check, or is
  not plain ASCII, stops with "kudde cannot sign in as <user>. Run this as
  the user kudde signs in as.";
- collects the fingerprints with `ssh-keygen -lf` over
  `/etc/ssh/ssh_host_*_key.pub` in glob order (ecdsa before ed25519), at
  most eight;
- takes the port from `-p <port>` when given; else `sshd -T` when it can
  be read (as root); else the first `Port` line in
  `/etc/ssh/sshd_config.d/*.conf` (glob order), then in
  `/etc/ssh/sshd_config` (Debian and Ubuntu include the drop-ins first),
  readable without root; else 22. Known edges, all visible in the printed
  port line: on macOS launchd's `ssh.plist` sets the port; drop-ins are
  read first even where `sshd_config` includes them last or not at all;
  `Port=<n>` and `ListenAddress host:port` are not read;
- lists addresses, at most five: the Bonjour or host name with `.local`
  (`scutil --get LocalHostName` on macOS, else `hostname` up to the first
  dot), then the IPv4 addresses of administratively up interfaces, VPN
  interfaces (`tailscale*`, `wg*`, `tun*`, `utun*`) last; when `tailscale
  debug prefs` reports `"RunSSH": true`, the `tailscale*` addresses are
  left out, since Tailscale SSH answers there and ignores the phone key.
  Interfaces are read with `ip -4 -brief addr show up` (Linux) or
  `ifconfig` (macOS); operstate is not checked, since `tailscale0` and
  `wg0` report `UNKNOWN`. Left out: loopback, `169.254.0.0/16`, and the
  interfaces `docker*`, `br-*`, `virbr*`, `veth*`, `vboxnet*`, `lxcbr*`,
  `podman*` and macOS `bridge*`;
- renders the code first with `qrencode -t ansiutf8 -l L -m 2`, counts its
  lines and compares the size with the terminal's (`$COLUMNS` and `$LINES`
  when set; else, when standard output is a terminal, `stty size <
  /dev/tty`, then `tput cols` and `tput lines`; with none, no check). The
  height counts the code's lines, each line
  after it as the rows it wraps to at the known width, and one row for the
  prompt. Too small: "Make the terminal at least <columns> columns wide and <lines>
  lines high, then run this again." with the numbers needed (the width is
  twice the code's lines less one: for an even margin, `qrencode` prints
  half the margin above and below and two modules to a line, and the
  module count is odd), exit 1, no code;
- prints the code, then "Scan this in kudde: on "Where is it?", tap "Scan
  the code from the machine".", then "SSH port <port>. If SSH listens on
  another port, run this again with -p and that port.", and under WSL the
  WSL note;
- without `qrencode` or without host keys, says so and exits 1 without a
  code.

No length check (eight keys and five addresses stay far under 1,024
characters). No `sudo`, and it writes nothing. The tests run it against
stub `ssh-keygen`, `id`, `hostname`, `scutil`, `ip`, `ifconfig`, `sshd`,
`tput` and `qrencode` programs on the `PATH` (no `qrencode` is installed on
the build machine); the stub `qrencode` prints a block of a size the test
sets.

## D5. The scan screen

A full screen over step 1, from the button: the camera preview with a
square frame, the title "Scan the code", the line under it, and "Cancel".
CameraX (`camera-view` `PreviewView`, an `ImageAnalysis` use case) feeds
frames to ZXing's `QRCodeReader` (QR only, `TRY_HARDER` off). The first
decoded text that parses as a code closes the screen and starts D2; a text
that does not parse shows its line and scanning goes on. The decoder sits
behind a seam, so tests deliver texts without a camera.

The camera permission is asked when the button is tapped and not yet
granted: first kudde's own short screen with the reason ("Not now",
"Continue"), then the system dialog.

- Refused (also when Android no longer shows the dialog, after a
  permanent refusal: the button then goes straight to this line): step 1
  shows "kudde may not use the camera. Type the address below, or allow
  the camera in Settings." with "Open settings" in place of the button's
  line; the address fields stay as they are. When the person comes back
  with the camera allowed, the line goes and the button's line returns.
- Granted but the camera cannot be opened (Android's camera privacy
  switch, another app holding it, a failure): "The camera cannot be
  opened. Type the address below." in place of the button's line, without
  "Open settings"; the button stays, to try again.
- A phone without a camera: the manifest declares
  `android.hardware.camera.any` not required, and step 1 shows no button
  and no line.

The render of the scan screen and of step 1 with the button is signed off
before the screen is built (both themes).

## D6. Why not the others (from the proposal)

- Fingerprints only: the person would still type the address, which the
  issue asks to remove; kept as the fallback when D2 finds nothing.
- A `kudde-pair` binary: no `qrencode`, but a second program per
  architecture to build, sign and download, and a new crate.
- Google's code scanner: no permission, but needs Play services, and kudde
  has no Google dependency; the second test phone has no Play services.

## Risks

- Address guessing on WSL, VPNs and machines with several networks: the
  pinned key keeps it safe; the typed address keeps it usable.
- A terminal too small or too dim for the code: a typical code (three
  keys, two or three addresses) is QR version 9 or 10, about 57 to 61
  columns and 29 to 31 lines with a 2-module margin; the largest the script
  makes is about 89 columns and 45 lines. The script measures the rendered
  code and says how large the terminal must be.
- A false mismatch (another device on the same private address or
  `.local` name, Windows' own SSH server answering for WSL): the mismatch
  line names both causes and the port; nothing is listed.
- New permission and camera code: covered by the seam tests and the phone
  checks below.

## Phone checks (Ezra's sitting, not run by an agent)

The test Pixel and the LineageOS phone (no Play services): scan from a
terminal at normal brightness and with a 2-module margin; refuse the
camera permission; the camera privacy switch; a mismatched key; a machine
reachable only over the VPN; a `.local` name on both phones; a desk with
Tailscale SSH on; a cold launch with scanned keys held; TalkBack on the
scan screen.
