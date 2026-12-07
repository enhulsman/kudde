# Pair with a machine by scanning a code (#118)

## Summary for the owner

**Your decisions, answered 5 December** (all four as proposed in the
draft):

1. **What the code carries:** the machine's host key fingerprints, the
   user, the port and up to five addresses the machine knows for itself.
   Scanning replaces both typing the address and comparing the
   fingerprint.
2. **What draws the code:** a short `sh` script, readable before it runs,
   that uses the `qrencode` program (`apt install qrencode` or
   `brew install qrencode`, a new dependency on the machine).
3. **How the phone reads it:** a scanner inside kudde, CameraX with the
   ZXing decoder, both open source and Google-free. The camera permission
   is asked only when "Scan" is tapped. Two new Android dependencies.
4. **When:** 1.x, after the open fix rounds merge.

**Still yours:** the texts below, word for word (lines marked "revised"
or "new" come from the review of this spec), two questions, and the render
of the scan screen before it is built.

**What changes for people:** on "Where is it?", a button "Scan the code
from the machine" sits above the address field. At the machine they run
the pairing line that step 1 shows with Copy and Share; a QR code appears
in the terminal.
They scan it; kudde finds the machine and lists it with its key already
trusted, without asking them to compare anything, and goes straight to
step 2. There, "Add it yourself" shows the command and a "Connect" button
in place of "Compare the fingerprint"; nothing connects before that tap or
the password way, which skips its trust dialog. Typing the address and comparing by eye stay for anyone who does
not scan.

**Texts, word for word** (for approval; none ships before it):

| # | Where | Text |
|---|---|---|
| 1 | Step 1, button above Address | Scan the code from the machine |
| 2 | Under the button (revised; "Setup guide" is the link the app already has; retired 6 December, see below) | On the machine, run the pairing line from the Setup guide. |
| 3 | Scan screen title | Scan the code |
| 4 | Scan screen, under the viewfinder | Point the camera at the code in the terminal. |
| 5 | Scan screen, close | Cancel |
| 6 | Before the camera permission | kudde uses the camera only to read the code. |
| 7 | Before the camera permission, buttons | Not now, Continue |
| 8 | Camera refused, in place of line 2 (revised) | kudde may not use the camera. Type the address below, or allow the camera in Settings. |
| 9 | Camera refused, button (today's) | Open settings |
| 10 | Scan screen, a code that is not kudde's | This is not a code from the kudde setup line. |
| 11 | Scan screen, a code from a newer kudde | This code is from a newer kudde. Update kudde on this phone. |
| 12 | Step 1, after a scan | Code read. Looking for the machine… |
| 13 | Step 1, after 5 seconds (today's) | Still no answer. This can take 20 seconds. |
| 14 | Step 1, another key answered (revised) | <address> answered with a different key than the code: it is another machine, or something is in between. Check the port, or type the address you use for this machine. |
| 15 | Step 1, nothing answered | The code was read, but the machine did not answer at any of its addresses. Type the address you use to reach it. |
| 16 | Step 1, under the fields while scanned keys are held (revised) | The machine's keys from the scanned code are kept: once it answers at the address you type, there is nothing to compare. |
| 17 | Step 1, remove the held keys | Forget the scanned code |
| 18 | Desk script, after the code (revised) | Scan this in kudde: on "Where is it?", tap "Scan the code from the machine". |
| 19 | Desk script, under WSL | Under WSL the phone may not reach these addresses. If kudde says it found nothing, type the address you use for this machine. |
| 20 | Desk script, without qrencode | qrencode is not installed. Install it with "sudo apt install qrencode" (Debian, Ubuntu) or "brew install qrencode" (macOS), then run this again. |
| 21 | Desk script, without host keys | No SSH host keys found in /etc/ssh. Is the OpenSSH server installed? |
| 22 | Desk script, terminal too small (revised; the numbers are what the code needs) | Make the terminal at least <columns> columns wide and <lines> lines high, then run this again. |
| 23 | Desk script, a wrong argument | Usage: kudde-pair.sh [-p port] |
| 24 | Step 2 for a scanned machine, above the choices (new) | The host key came from the scanned code. |
| 25 | Step 2, "Add it yourself" for a scanned machine, in place of "Compare the fingerprint" (new) | Connect |
| 26 | Step 1, the camera is allowed but cannot be opened (new) | The camera cannot be opened. Type the address below. |
| 27 | Desk script, after line 18 (new) | SSH port <port>. If SSH listens on another port, run this again with -p and that port. |
| 28 | Desk script, run through sudo (new) | Run this without sudo, as the user kudde signs in as. |
| 29 | Desk script, a user name kudde cannot use (new) | kudde cannot sign in as <user>. Run this as the user kudde signs in as. |
| 30 | Step 2, "Add it yourself" for a machine whose key is confirmed, first sentence of the note under the command (new; today's "It adds this phone's key, then prints the machine's host key." stays for an unconfirmed key, and the rest of the note is today's) | It adds this phone's key. |

Line 2 is retired (owner's pick, 6 December): step 1 shows the pairing
line itself with Copy and Share (lines 34 to 37, approved 7 December, with
the line hidden while the camera is refused or cannot open). Lines 8
and 26 replace that block under the button. Lines 14 and 15 show
above the fields; with Network off or a refused port, today's texts for
those show there instead. A held machine's card reuses today's "Its setup
is not finished." with "Continue setup".

**Questions:**

- Line 19 shows on every run of the script on a WSL desk. Keep it? Pick:
  keep.
- Show the pairing line itself in step 1, with Copy and Share as step 2
  does with its command? Pick: no, it stays in the Setup guide; step 1
  keeps one line of text.

## Why

The first-setup change left scanning out on purpose (archived
`first-run-walkthrough`, proposal decision 7, design D3 "Considered").
Two things make it worth its cost:

- **The password way becomes safe.** "kudde adds it for you" sends the
  account's password to whatever answered at the address. Today that rests
  on trust on first use, because few people compare a fingerprint. With a
  scanned code the key is pinned before any password exists, so an
  impostor on the network gets nothing. What it does not cover: a code
  from somewhere other than your own machine's terminal (a web page, a
  chat, a screenshot) is trusted just the same, and the password would go
  to that machine. The guide says to scan only a code your own terminal
  shows.
- **No typing and no comparing.** An address and a 43-character
  fingerprint are the two most error-prone moments of setup.

## What changes

- A desk script, `scripts/kudde-pair.sh`, with shell tests, that prints the
  pairing code with `qrencode`.
- In the Rust hub: a parser for the code's text, a search that tries the
  code's addresses at once and keeps one that answers with a key from the
  code, and adding a machine with that key already trusted.
- On the phone: the button on step 1, the scan screen (CameraX, ZXing), the
  camera permission, and the outcomes above. A scanned machine is listed
  with its key trusted; one that has never connected makes no connection
  until step 2's "Connect" or the password way; a scanned key counts as
  compared. Once a key is confirmed, "Add it yourself" shows the command
  without the host key part.
- The Setup guide (README "Setting up") and `docs/pairing.md` get the
  pairing line, pinned to the release, with the script's SHA-256 and the
  WSL note.

Out: installing the phone key by scanning (the machine cannot scan the
phone), finding machines without a code, iOS.

## Impact

- New Android dependencies: CameraX (`camera-core`, `camera-camera2`,
  `camera-lifecycle`, `camera-view`) and ZXing `core`; roughly 1 to 1.5 MB
  of APK (moderate confidence).
- The first runtime permission besides notifications, and the first
  camera use.
- A new desk dependency, `qrencode`, only for people who scan.
- Spec: `first-run` gains requirements; "Step 1 asks where the machine
  is", "A machine that cannot be reached says why", "One command at the
  machine adds the key and shows the host key", "The host key is compared
  before it is trusted" and "After trust, each outcome says what to do"
  gain the scanned key. The open change
  `android-client-v1` (machine-connection, "Host keys are confirmed once
  and then enforced") says the first connection shows the fingerprint; the
  scan is a second way to confirm, recorded in `decisions.md` and carried
  into machine-connection when that change archives.
