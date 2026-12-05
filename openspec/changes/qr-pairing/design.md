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

- `KUDDE1` first; fields separated by `;`, each `<letter>=<value>`, list
  values by `,`. Field order is free. Unknown fields are ignored, so a
  later version can add one without breaking this one.
- `k` (required): one to eight `SHA256:` fingerprints, each `SHA256:`
  followed by 43 characters of unpadded base64. Every host key on the
  machine, so the phone need not know which key type the server offers.
- `u` (required): passes step 1's User check (`MachineForm.kt`).
- `p` (optional, default 22): 1 to 65535.
- `a` (optional): up to five addresses, each passing step 1's Address
  check, in the machine's order of preference.
- A text that does not start with `KUDDE` and a digit, or breaks any rule
  above, is "not a code from the kudde setup line". `KUDDE` with a version
  above 1 is "from a newer kudde". At most 1,024 characters are read.
- Not a link on purpose. If a web page or message could open kudde with a
  key filled in, a stranger could send a link that pins the stranger's
  machine, and the password way would then hand over the password. The
  scanner inside kudde reads only what its own camera sees; the phone's
  camera app shows the text and opens nothing.
- Nothing secret is in it: fingerprints are public; a photo of the screen
  shows the user name and addresses.

The parser lives in the Rust hub (`pairing.rs`), exported through UniFFI,
so the rules are tested once.

## D2. Finding the machine

The hub dials every address of the code at once, at the code's port, with
step 1's 20-second limit. Each dial accepts only a host key whose
fingerprint is in `k` (`HostKeyCheck` takes a set instead of one pin) and
ends before authentication, as the password way's probe does; nothing is
sent and the phone key signs nothing.

- An address that answers with a key in `k` is a match. When the first
  match arrives, the hub waits up to one more second for an address earlier
  in the code's list, then keeps the earliest match in list order (the
  desk lists the local network before a VPN). The other dials are dropped.
- An address that answers with a key outside `k` is a mismatch. With no
  match, the first mismatch in list order is reported, with its address.
  A mismatch never stops a match elsewhere: the match is pinned, so the
  other answer cannot reach anything.
- With neither, the result is "nothing answered".

The result carries the address, port, user and the matching fingerprint
(the key type comes from the dial). No address in the code is the same as
"nothing answered".

## D3. Adding the machine with the key trusted

On a match, step 1 fills Address, User and Port with what was found, and
continues as if "Continue" had been tapped: the name is derived from the
address as today, a taken name stops on the Name field as today. Listing
uses a new hub call, `add_machine_pinned(name, host, port, user,
fingerprint)`, which writes the machine and its confirmed fingerprint in one
commit, so no connection to it ever runs unpinned. From there the flow is
today's: step 1 reads "Connecting to <address>:<port>…", step 2 follows. The
key counts as compared: step 2 does not offer "Compare the fingerprint" for
it, and the password way does not show its trust dialog.

On "nothing answered" and on a mismatch, step 1 keeps the scanned key: User
and Port are filled, Address is empty for the person to type, and the line
"Host key from the code: <type> <fingerprint>" shows under the fields with
"Forget the scanned code". "Continue" then runs D2's search on the typed
address alone, showing today's "Connecting to <address>:<port>…" and the
5-second line. A match lists the machine with `add_machine_pinned` and
goes on as above. A key outside the code shows the mismatch line for that
address and lists nothing. No answer shows today's failure text for its
kind ("No answer from <address>." and the rest of the table in "A machine
that cannot be reached says why"), with the fields open and the key still
held. Leaving step 1 or "Forget the scanned code" drops the held key; it
is not written anywhere before a match. Machines stores one confirmed
fingerprint per machine, as today.

Known limit: under WSL with its default network the addresses WSL knows
are not the ones the phone reaches. The scan still pins the key; the
person types the address once. The desk script and the guide say so.

## D4. The desk script

`scripts/kudde-pair.sh`, POSIX `sh`, about 40 lines, readable before it
runs (as the step 2 command is). It:

- collects the fingerprints with `ssh-keygen -lf` over
  `/etc/ssh/ssh_host_*_key.pub`;
- takes the user from `id -un`;
- takes the port from `-p <port>` when given, else `sshd -T` when it can be
  read (as root), else 22;
- lists addresses: the host name with `.local`, then the IPv4 addresses of
  up interfaces from `ip -4 -brief addr` (Linux) or `ifconfig` (macOS),
  loopback, Docker and bridge interfaces left out, VPN interfaces
  (`tailscale*`, `wg*`, `tun*`, `utun*`) last; at most five;
- prints the code with `qrencode -t ansiutf8`, then one line saying what to
  do with it, and under WSL the WSL note;
- without `qrencode`, without host keys, or with a payload over 1,024
  characters, says so and exits 1 without a code.

No `sudo`. The tests run it against stub `ssh-keygen`, `ip`, `hostname`
and `qrencode` programs on the `PATH` (no `qrencode` is installed on the
build machine).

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
"Continue"), then the system dialog. Refused, step 1 shows the refused
line and "Open settings" in place of the button's line; the address
fields stay as they are. A camera that fails to open shows the same
refused line.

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
- A terminal too narrow or too dim for the code: `ansiutf8` needs about
  60 columns for a version 10 code. When the terminal reports fewer
  columns, the script says to widen it and exits 1 without a code.
- New permission and camera code: covered by the seam tests and the phone
  checks below.

## Phone checks (Ezra's sitting, not run by an agent)

The test Pixel and the LineageOS phone (no Play services): scan from a
terminal at normal brightness; refuse the camera permission; a mismatched
key; a machine reachable only over the VPN; TalkBack on the scan screen.
