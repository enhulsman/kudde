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

**Still yours:** the new texts below, word for word, and the render of the
scan screen before it is built.

**What changes for people:** on "Where is it?", a button "Scan the code
from the machine" sits above the address field. At the machine they run
one line from the Setup guide; a QR code appears in the terminal. They scan
it; kudde finds the machine, trusts its key without asking them to compare
anything, and goes on to step 2 as today. Typing the address and comparing
by eye stay for anyone who does not scan.

**New texts, word for word** (for approval; none ships before it):

| Where | Text |
|---|---|
| Step 1, button above Address | Scan the code from the machine |
| Under the button | On the machine, run the line from the Setup guide. |
| Scan screen title | Scan the code |
| Scan screen, under the viewfinder | Point the camera at the code in the terminal. |
| Scan screen, close | Cancel |
| Before the camera permission | kudde uses the camera only to read the code. |
| Before the camera permission, buttons | Not now, Continue |
| Camera refused (step 1, in place of the button's line) | kudde cannot use the camera. Type the address below, or allow the camera in Settings. |
| Camera refused, button | Open settings |
| Scan screen, a code that is not kudde's | This is not a code from the kudde setup line. |
| Scan screen, a code from a newer kudde | This code is from a newer kudde. Update kudde on this phone. |
| Step 1, after a scan | Code read. Looking for the machine… |
| Step 1, after 5 seconds | Still no answer. This can take 20 seconds. (today's text) |
| Step 1, another key answered | Something answered at <address> with a different key than the code. Do not continue on this network. |
| Step 1, nothing answered | The code was read, but the machine did not answer at any of its addresses. Type the address you use to reach it. |
| Step 1, under the fields while a scanned key is held | Host key from the code: <type> <fingerprint> |
| Step 1, remove the held key | Forget the scanned code |
| Desk script, after the code | Scan this in kudde: Set up a machine, then Scan the code from the machine. |
| Desk script, under WSL | Under WSL the phone may not reach these addresses. If kudde says it found nothing, type the address you use for this machine. |
| Desk script, without qrencode | qrencode is not installed. Install it with "sudo apt install qrencode" (Debian, Ubuntu) or "brew install qrencode" (macOS), then run this again. |
| Desk script, without host keys | No SSH host keys found in /etc/ssh. Is the OpenSSH server installed? |
| Desk script, terminal too narrow | Widen the terminal to at least 60 columns, then run this again. |

## Why

The first-setup change left scanning out on purpose (archived
`first-run-walkthrough`, proposal decision 7, design D3 "Considered").
Two things make it worth its cost:

- **The password way becomes safe.** "kudde adds it for you" sends the
  account's password to whatever answered at the address. Today that rests
  on trust on first use, because few people compare a fingerprint. With a
  scanned code the key is pinned before any password exists, so an
  impostor gets nothing.
- **No typing and no comparing.** An address and a 43-character
  fingerprint are the two most error-prone moments of setup.

## What changes

- A desk script, `scripts/kudde-pair.sh`, with shell tests, that prints the
  pairing code with `qrencode`.
- In the Rust hub: a parser for the code's text, a search that tries the
  code's addresses at once and keeps one that answers with a key from the
  code, and adding a machine with that key already trusted.
- On the phone: the button on step 1, the scan screen (CameraX, ZXing), the
  camera permission, and the outcomes above. Step 2 and later are
  unchanged; a scanned key counts as compared.
- The Setup guide and `docs/` get the one line and the WSL note.

Out: installing the phone key by scanning (the machine cannot scan the
phone), finding machines without a code, iOS.

## Impact

- New Android dependencies: CameraX (`camera-core`, `camera-camera2`,
  `camera-lifecycle`, `camera-view`) and ZXing `core`; roughly 1 to 1.5 MB
  of APK (moderate confidence).
- The first runtime permission besides notifications, and the first
  camera use.
- A new desk dependency, `qrencode`, only for people who scan.
- Spec: `first-run` gains requirements; "The host key is compared before
  it is trusted" gains the scanned key as a way to compare.
