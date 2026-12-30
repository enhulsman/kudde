## ADDED Requirements

### Requirement: Step 1 offers to scan the machine's code
Step 1 SHALL show the button "Scan the code from the machine" above
Address. While the camera can be used, under it step 1 SHALL show "On the
machine, as the user kudde signs in as, run this line, then scan the code
it draws:", the pairing line (design D4) in the same box as step 2's
command, named "Pairing line" to a screen reader, the buttons "Copy" (then
"Copied") and "Share", and "To read the script before it runs, see the
Setup guide." where "Setup guide" is underlined and opens the guide link
the app already has. Copy SHALL put the line on the clipboard; Share SHALL
offer it as plain text titled "kudde pairing line". Tapping the button SHALL open the scan
screen, after the camera permission when it is not granted yet. The address fields SHALL stay usable without scanning,
exactly as today. On a phone without a camera, the button and its line
SHALL NOT show.

#### Scenario: The button
- **WHEN** step 1 shows on a phone with a camera
- **THEN** "Scan the code from the machine" shows above Address, with the pairing line under it (the next scenarios), and Address, User, Port and Name are as today

#### Scenario: The line with Copy and Share
- **WHEN** step 1 shows on a phone with a camera that can be used
- **THEN** under the button it reads "On the machine, as the user kudde signs in as, run this line, then scan the code it draws:", the line `curl -fsSLO https://raw.githubusercontent.com/enhulsman/kudde/v1.3.0/scripts/kudde-pair.sh && sh kudde-pair.sh` shows in the same box as step 2's command and is named "Pairing line" to a screen reader, "Copy" and "Share" sit on one row under it, "To read the script before it runs, see the Setup guide." comes last with "Setup guide" underlined and opening the guide, and "On the machine, run the pairing line from the Setup guide." shows nowhere

#### Scenario: Copy shows Copied
- **WHEN** the person taps "Copy" under the line
- **THEN** the clipboard holds the line exactly, and the button reads "Copied"

#### Scenario: Share offers the line
- **WHEN** the person taps "Share" under the line
- **THEN** Android's share sheet opens for plain text holding the line exactly, titled "kudde pairing line"

#### Scenario: The line is the guides' line
- **THEN** the line in the app is the line in README "Setting up" and `docs/pairing.md`, word for word, and `scripts/test-kudde-pair.sh` fails when they differ

#### Scenario: No line when the camera cannot be used
- **GIVEN** the camera was refused, or cannot be opened
- **WHEN** step 1 shows
- **THEN** neither the pairing line nor "Copy" and "Share" show, only the refused or cannot-open line, as below

#### Scenario: Typing still works
- **GIVEN** step 1 shows and nothing was scanned
- **WHEN** the person types `workstation.example.net` and `dev` and taps "Continue"
- **THEN** the flow is today's, and step 2 offers "Compare the fingerprint"

#### Scenario: No camera
- **GIVEN** a phone without a camera
- **WHEN** step 1 shows
- **THEN** neither the button nor its line shows, and the step is today's

### Requirement: The camera is asked for only to scan
The app SHALL ask for the camera permission only when the scan button is
tapped and the permission is not granted: first its own screen reading
"kudde uses the camera only to read the code." with "Not now" and
"Continue", then, on "Continue", the system's dialog. On a refusal, and
when Android would no longer show the dialog, step 1 SHALL show "kudde may
not use the camera. Type the address below, or allow the camera in
Settings." with "Open settings" in place of the button's line; once the
permission is granted, that line SHALL go when step 1 shows again. When
the permission is granted but the camera cannot be opened, step 1 SHALL
show "The camera cannot be opened. Type the address below." in place of
the button's line, without "Open settings", and keep the button. Either
way the address fields SHALL keep what was typed. The camera SHALL be used
only while the scan screen shows.

#### Scenario: First scan
- **GIVEN** the camera permission was never asked
- **WHEN** the person taps "Scan the code from the machine"
- **THEN** kudde's screen reads "kudde uses the camera only to read the code." with "Not now" and "Continue", and the system dialog shows only after "Continue"

#### Scenario: Not now
- **WHEN** the person taps "Not now"
- **THEN** step 1 shows as before, nothing was asked of the system, and the button still shows

#### Scenario: Refused
- **WHEN** the person refuses the system dialog
- **THEN** step 1 reads "kudde may not use the camera. Type the address below, or allow the camera in Settings." with "Open settings", and the address fields keep what was typed

#### Scenario: Refused for good
- **GIVEN** Android no longer shows the camera dialog for kudde
- **WHEN** the person taps "Scan the code from the machine"
- **THEN** no reason screen and no dialog show, and step 1 reads the refused line with "Open settings"

#### Scenario: Allowed in Settings
- **GIVEN** step 1 shows the refused line
- **WHEN** the person allows the camera in Settings and comes back
- **THEN** the refused line is gone and the pairing line with "Copy" and "Share" shows under the button

#### Scenario: The camera cannot be opened
- **GIVEN** the camera permission is granted and Android's camera switch is off
- **WHEN** the person taps the button
- **THEN** step 1 reads "The camera cannot be opened. Type the address below.", without "Open settings", and the button still shows

#### Scenario: Already granted
- **GIVEN** the camera permission is granted
- **WHEN** the person taps the button
- **THEN** the scan screen opens directly

### Requirement: The scan screen reads only kudde's code
The scan screen SHALL show the camera preview, the title "Scan the code",
"Point the camera at the code in the terminal." and "Cancel". It SHALL
read QR codes only. A code whose text is a pairing code (design D1) SHALL
close the screen and start the search. Any other text SHALL show "This is
not a code from the kudde setup line." and scanning SHALL go on; a code
of a later version SHALL show "This code is from a newer kudde. Update
kudde on this phone." and scanning SHALL go on. No other text read by the
camera SHALL open a link, start a connection or change a setting. "Cancel"
and Back SHALL return to step 1 unchanged.

#### Scenario: A kudde code
- **GIVEN** the scan screen shows
- **WHEN** the camera reads `KUDDE1;u=dev;p=22;k=SHA256:<A>;a=workstation.local,192.0.2.10`
- **THEN** the screen closes and step 1 reads "Code read. Looking for the machine…"

#### Scenario: Another QR code
- **WHEN** the camera reads `https://example.org/menu`
- **THEN** the screen reads "This is not a code from the kudde setup line.", nothing opens, and scanning goes on

#### Scenario: A newer code
- **WHEN** the camera reads `KUDDE2;u=dev;k=SHA256:<A>`
- **THEN** the screen reads "This code is from a newer kudde. Update kudde on this phone." and scanning goes on

#### Scenario: A broken kudde code
- **WHEN** the camera reads `KUDDE1;u=dev;a=192.0.2.10` (no `k`), a `k` that is not `SHA256:` and 43 base64 characters, `KUDDE0;…`, a text over 1,024 characters, or a `u` with `@`
- **THEN** the screen reads "This is not a code from the kudde setup line."

#### Scenario: Cancel
- **WHEN** the person taps "Cancel"
- **THEN** step 1 shows with what was typed, and the camera is off

### Requirement: A scanned code finds the machine and trusts its key
After a code is read, the app SHALL try all of its addresses at once at its
port, accepting only a host key whose fingerprint the code lists and ending
each connection at the host key check, until every address has failed or
20 seconds pass. Step 1 SHALL read "Code read. Looking for the machine…",
and after 5 seconds also "Still no answer. This can take 20 seconds.",
with the fields locked. The earliest address in the code's order that
answered with a listed key, within one second of the first such answer,
SHALL be kept: step 1 SHALL fill Address, User and Port with it, derive
the name as today (from the code's `.local` name when it carries one,
whichever address was kept), and list the machine with that fingerprint
confirmed in the same change (design D3, which also says which hub call
runs for a machine already listed). A machine that has never connected
SHALL be listed held: the hub SHALL make no connection to it, stopping any
task it had, across retries, restarts, the background, process death and
a cold launch, until step 2's "Connect" or the password way's run releases
it; a typed change of host or port SHALL release it too. A held machine's
card SHALL read "Its setup is not finished." with "Continue setup", never
"Paused". A machine that has connected before SHALL get the new address
and pin without being held. While held, step 2 SHALL read "The host key
came from the scanned code.", "Add it yourself" SHALL show the Phone key
variant of the command with "Connect" in place of "Compare the
fingerprint", and the password way SHALL show no trust dialog. The phone key SHALL sign nothing and no
password or user name SHALL be sent during the search. Back during the
search SHALL stop it and keep the scanned keys held.

#### Scenario: Found on the VPN and the local network
- **GIVEN** a code with addresses `198.51.100.5`, `workstation.local` and `192.0.2.10` and fingerprint A
- **WHEN** `workstation.local` answers with key A, and `198.51.100.5` with key A half a second later
- **THEN** Address is `198.51.100.5`, User and Port are the code's, a machine named "workstation" (from `workstation.local`) is listed with A confirmed and held, and step 2 shows

#### Scenario: Only the local network answers
- **GIVEN** the same code with the phone's VPN off
- **WHEN** only `workstation.local` answers with key A
- **THEN** `workstation.local` is kept, the machine is named "workstation" and listed with A confirmed and held

#### Scenario: A held machine stays quiet
- **GIVEN** workstation was listed from a scan and is held
- **WHEN** the app restarts, goes to the background and back, the process dies, or the person taps "Try again" anywhere
- **THEN** the hub makes no connection to workstation until "Connect" or the password way's run

#### Scenario: Held while a retry was waiting
- **GIVEN** workstation has never connected, is unpinned and waits to retry after "No answer from 192.0.2.99."
- **WHEN** a scan from step 1 finds it at `192.0.2.10` with key A
- **THEN** its waiting retry is stopped, it is held with A, and no attempt reaches `192.0.2.10` before "Connect"

#### Scenario: The card of a held machine
- **GIVEN** workstation is held and the person left setup at step 2
- **WHEN** they open Machines
- **THEN** its card reads "Its setup is not finished." with "Continue setup", which opens step 2 with "Connect"

#### Scenario: Connect releases the hold
- **GIVEN** workstation is held and step 2 shows "Add it yourself"
- **WHEN** the person taps "Connect"
- **THEN** the first attempt starts, and its outcome shows as after "Trust and connect"

#### Scenario: A typed address releases the hold
- **GIVEN** workstation is held, and the person went back to step 1 and tapped "Forget the scanned code"
- **WHEN** they type `192.0.2.20` and tap "Continue"
- **THEN** the pin is cleared, workstation is no longer held, and the flow is today's, with "Compare the fingerprint" in step 2

#### Scenario: The password way after a scan
- **GIVEN** a machine listed from a scan with A confirmed
- **WHEN** the person picks "kudde adds it for you" in step 2
- **THEN** no trust dialog shows, the connection accepts only A, and the first attempt starts when the run is done

#### Scenario: Another key elsewhere, the right key here
- **WHEN** `192.0.2.10` answers with key B and `198.51.100.5` with key A
- **THEN** `198.51.100.5` is kept with A, and nothing is said about B

#### Scenario: Nothing is sent during the search
- **WHEN** the search runs against any address
- **THEN** no connection gets past the host key: no user name, no password and no phone-key signature reach any address

#### Scenario: The derived name is taken
- **GIVEN** a machine named "workstation" is listed, and step 1 is about a new machine
- **WHEN** a code finds only `workstation.local`
- **THEN** nothing is listed, the Name field says "There is already a machine called workstation.", and the keys from the code are held

#### Scenario: Scanning for a machine that worked before
- **GIVEN** workstation has connected before, and step 1 shows for it from "Change the address"
- **WHEN** a code finds it at `192.0.2.20` with key A
- **THEN** workstation keeps its name, its address becomes `192.0.2.20` with A confirmed in one change, it is not held, and it connects as after "Trust and connect"

#### Scenario: A reinstalled machine
- **GIVEN** workstation at `192.0.2.10:22` pins key A, and step 1 shows for it
- **WHEN** a code finds `192.0.2.10` with key C
- **THEN** nothing is written, the hub retries under A, and the changed-key screen shows A and C with its confirmed forget action; after that forget the flow is today's

#### Scenario: Back during the search
- **GIVEN** step 1 reads "Code read. Looking for the machine…"
- **WHEN** the person goes back
- **THEN** the search stops, step 1 stays with the scanned keys held, and a second Back leaves step 1

### Requirement: A code that finds nothing keeps its keys
When the search kept no address, step 1 SHALL keep the code's keys, fill
User and Port from the code, leave Address empty, and show "The machine's
keys from the scanned code are kept: once it answers at the address you
type, there is nothing to compare." under the fields with "Forget the
scanned code".
Above the fields it SHALL say what happened: when an address answered with
another key, "<address> answered with a different key than the code: it is
another machine, or something is in between. Check the port, or type the
address you use for this machine."; else when the network is off for the
app, today's Network off text with "Open settings"; else when an address
refused the port, today's Refused text for the first such address; else
"The code was read, but the machine did not answer at any of its
addresses. Type the address you use to reach it.". "Continue" SHALL then
try the typed address alone in the same way: a listed key lists the
machine as above; another key shows the mismatch line for that address and
lists nothing; any other failure shows today's text for its kind, with the
keys still held. While keys are held, "Continue" SHALL always run this
search. The held keys and the keys that answered as a mismatch SHALL be
part of step 1's saved state and of the setup checkpoint, surviving
rotation, the background, process death and a cold launch, and SHALL NOT
be written to the machine list before a match. Back from step 1 or a new
scan SHALL drop both; "Forget the scanned code" SHALL drop the held keys
only. When a typed setup in the same visit reaches a machine that presents
a key that answered as a mismatch, the app SHALL remove the machine this
visit added and show the mismatch line for that address.

#### Scenario: Nothing answered
- **GIVEN** a code whose addresses do not answer from this network
- **WHEN** every address has failed or 20 seconds pass
- **THEN** step 1 reads "The code was read, but the machine did not answer at any of its addresses. Type the address you use to reach it.", User and Port are filled, Address is empty, and "The machine's keys from the scanned code are kept: once it answers at the address you type, there is nothing to compare." shows with "Forget the scanned code"

#### Scenario: A wrong port in the code
- **GIVEN** a code with `p=22` for a machine whose SSH listens on 8022
- **WHEN** `192.0.2.10` refuses port 22 and no address answers with a key
- **THEN** step 1 reads "192.0.2.10 answered, but nothing listens on port 22." with what to check, and the keys are held

#### Scenario: Network off
- **GIVEN** the system refuses kudde any socket
- **WHEN** the search runs
- **THEN** step 1 shows today's Network off text with "Open settings", and the keys are held

#### Scenario: Typing the address under WSL
- **GIVEN** the keys from the code are held
- **WHEN** the person types `192.0.2.10` and taps "Continue", and it answers with key A
- **THEN** the machine is listed with A confirmed and held, and step 2 shows

#### Scenario: A different key answers
- **GIVEN** a code with fingerprint A
- **WHEN** `192.0.2.10` answers with key B and no address answers with A
- **THEN** step 1 reads "192.0.2.10 answered with a different key than the code: it is another machine, or something is in between. Check the port, or type the address you use for this machine.", nothing is listed, and the keys stay held

#### Scenario: The ruled-out key after forgetting
- **GIVEN** `192.0.2.10` answered with key B as a mismatch, and the person tapped "Forget the scanned code"
- **WHEN** the person types `192.0.2.10`, taps "Continue", and the machine presents B
- **THEN** the machine this visit listed is removed again, step 1 shows the mismatch line for `192.0.2.10`, and B is not offered for comparison

#### Scenario: The typed address does not answer
- **GIVEN** the keys from the code are held
- **WHEN** the person types `192.0.2.99`, where nothing answers, and taps "Continue"
- **THEN** step 1 reads "No answer from 192.0.2.99." with what to check, and the keys stay held

#### Scenario: Looking up the address at the desk
- **GIVEN** the keys from the code are held after "nothing answered"
- **WHEN** the person switches to another app, the phone locks and the process dies, and they open kudde again
- **THEN** step 1 shows with User and Port filled and the line that the keys are kept

#### Scenario: A cold launch keeps the keys
- **GIVEN** the keys from the code are held in first setup's step 1
- **WHEN** the person swipes kudde away from the recent apps and opens it again
- **THEN** step 1 shows with User and Port filled and the line that the keys are kept

#### Scenario: Forgetting the code
- **WHEN** the person taps "Forget the scanned code"
- **THEN** the line goes, and "Continue" works as without a scan

#### Scenario: Leaving step 1
- **GIVEN** the keys from the code are held
- **WHEN** the person goes back from step 1 and opens it again
- **THEN** no key is held and nothing about the code was stored

### Requirement: One line at the machine draws the code
The repository SHALL ship `scripts/kudde-pair.sh`, a POSIX `sh` script.
The Setup guide (README "Setting up" and `docs/pairing.md`) SHALL give it
as one line that downloads it at the release tag and runs it with `sh`,
with its SHA-256, the commands that check it on Linux and macOS, and a note
that it can be read first, and SHALL say to
scan only a code your own machine's terminal shows. Run as the user who
will sign in, the script SHALL print the code of design D1 with `qrencode
-t ansiutf8 -l L -m 2`: up to eight host key fingerprints from `/etc/ssh`,
the user from `id -un`, the port from `-p <port>`, else `sshd -T` when
readable, else the first `Port` line of the `sshd_config.d` drop-ins and
then `sshd_config`, else 22, and up to five addresses: the host name with
`.local` first, then local addresses, VPN interfaces last, and no
Tailscale address when Tailscale SSH is on. After the code
it SHALL print "Scan this in kudde: on "Where is it?", tap "Scan the code
from the machine".", then "SSH port <port>. If SSH listens on another
port, run this again with -p and that port.", and under WSL also "Under
WSL the phone may not reach these addresses. If kudde says it found
nothing, type the address you use for this machine.". It SHALL exit 1
without a code, with one line saying why: run through `sudo` ("Run this
without sudo, as the user kudde signs in as."); a user name that fails
D1's check or is not plain ASCII ("kudde cannot sign in as <user>. Run this as the user kudde
signs in as."); `qrencode` missing ("qrencode is not installed. Install it
with "sudo apt install qrencode" (Debian, Ubuntu) or "brew install
qrencode" (macOS), then run this again."); no host key found ("No SSH host
keys found in /etc/ssh. Is the OpenSSH server installed?"); a terminal
narrower or shorter than the rendered code, the rows the lines after it
wrap to and one row for the prompt ("Make the terminal at least <columns>
columns wide and <lines> lines high, then run this again.", with those
numbers). A wrong
argument SHALL print "Usage: kudde-pair.sh [-p port]" and exit 2.

#### Scenario: A Linux machine on Wi-Fi and a VPN
- **GIVEN** host keys ECDSA and ED25519, user dev, host name workstation, `wlan0` 192.0.2.10 and `tailscale0` 198.51.100.5
- **WHEN** the script runs
- **THEN** the code reads `KUDDE1;u=dev;p=22;k=SHA256:<ecdsa>,SHA256:<ed25519>;a=workstation.local,192.0.2.10,198.51.100.5`, and the two lines after it say what to do and name port 22

#### Scenario: Tailscale SSH is on
- **GIVEN** the same machine, and `tailscale debug prefs` reports `"RunSSH": true`
- **THEN** the code reads `…;a=workstation.local,192.0.2.10`, without the Tailscale address

#### Scenario: No qrencode
- **WHEN** `qrencode` is not on the PATH
- **THEN** the script prints the install line and exits 1 without a code

#### Scenario: Left-out interfaces
- **GIVEN** `lo`, `docker0`, `br-1a2b`, `vboxnet0` and an interface with 169.254.10.1 are up
- **THEN** none of their addresses are in the code

#### Scenario: A port given by hand
- **WHEN** the script runs with `-p 8022`
- **THEN** the code carries `p=8022`

#### Scenario: A port from the configuration
- **GIVEN** `sshd -T` cannot be read and `/etc/ssh/sshd_config.d/10-port.conf` reads `Port 8022`
- **THEN** the code carries `p=8022` and the line after it names port 8022

#### Scenario: Through sudo
- **GIVEN** the script runs as uid 0 with `SUDO_USER=dev`
- **THEN** it prints "Run this without sudo, as the user kudde signs in as." and exits 1 without a code

#### Scenario: A terminal too small
- **GIVEN** the rendered code is 61 columns wide and 31 lines high, and the terminal is 80 by 24
- **THEN** the script prints "Make the terminal at least 61 columns wide and 35 lines high, then run this again." (31 for the code, 1 and 2 rows for the lines after it, 1 for the prompt) and exits 1 without a code

#### Scenario: Under WSL
- **GIVEN** `/proc/version` names Microsoft
- **THEN** the WSL line follows the code

## MODIFIED Requirements

### Requirement: Step 1 asks where the machine is
Step 1 SHALL ask for Address, User, Port and Name, in that order. Port SHALL
start at 22. Name SHALL be optional: left empty, the machine is named after
the address (the part before the first dot of a host name, the whole address
when it is an IP address), and the field SHALL show that name as its hint
while empty. The field checks SHALL be today's (`MachineForm.kt`), shown
from the first tap on "Continue" and then as the person types; a derived
name that is already taken SHALL be reported on the Name field. Address and
User SHALL show a hint of what to type. "Continue" SHALL list the machine
and start reaching it, showing "Connecting to <address>:<port>…" with the
fields locked; after 5 seconds without an answer the step SHALL add "Still
no answer. This can take 20 seconds." Reaching SHALL stop before any use of
the phone key: the first connection only reads the machine's host key.
While keys from a scanned code are held, "Continue" SHALL search first and
list only on a match ("A code that finds nothing keeps its keys"). After a
scanned code found a machine that has never connected ("A scanned code
finds the machine and trusts its key"), the search is the reach: the
machine is listed held, step 1 shows no "Connecting to…" line, and step 2
follows at once.

#### Scenario: The shortest path
- **WHEN** the person types `workstation.example.net` as Address and `dev` as User and taps "Continue"
- **THEN** a machine named "workstation" is listed with port 22 and user dev, and the step reads "Connecting to workstation.example.net:22…"

#### Scenario: An IP address names the machine
- **WHEN** the person types `192.0.2.10` and `dev` and leaves Name empty
- **THEN** the machine is named "192.0.2.10"

#### Scenario: The derived name is taken
- **GIVEN** a machine named "workstation" is listed
- **WHEN** the person sets up `workstation.example.org` with Name empty
- **THEN** nothing is listed, and the Name field says "There is already a machine called workstation."

#### Scenario: Checks before anything is sent
- **WHEN** the person taps "Continue" with Address empty and Port 70000
- **THEN** both fields show their check, nothing is listed and nothing connects

#### Scenario: The machine is reached
- **GIVEN** step 1 reads "Connecting to workstation.example.net:22…"
- **WHEN** the machine presents its host key
- **THEN** step 2 shows for that machine, and the phone key has signed nothing

#### Scenario: A slow answer
- **GIVEN** step 1 has been connecting for 5 seconds
- **THEN** it also reads "Still no answer. This can take 20 seconds."

#### Scenario: Reached by a scan
- **GIVEN** a scanned code found `workstation.local` with key A
- **WHEN** the machine is listed
- **THEN** step 2 shows at once with both choices, no failure line and no "Unlock the SSH key" prompt, and the phone key has signed nothing

### Requirement: The host key is compared before it is trusted
The app SHALL trust a machine's host key only after the person confirms the
fingerprint it shows, or after the key was found through a scanned code
("A scanned code finds the machine and trusts its key"), and SHALL NOT sign
with the phone key before that (unchanged from machine-connection, "Host
keys are confirmed once and then enforced", which this change extends with
the scanned code as a second way to confirm). The manual detail of step 2 SHALL offer "Compare the fingerprint" once
the machine has presented a host key that is not confirmed; it SHALL open
the confirm of render 8, which SHALL say that the command printed the
machine's host key, show the key type and fingerprint, and say what a
different fingerprint means. "Trust and connect" SHALL confirm exactly the
fingerprint the dialog showed. While the machine has not been reached, the
step SHALL say so in place of the button. A machine whose host key waits
for confirmation SHALL lead to step 2 from its card, with both key choices and the manual command one choice away, never to a
dialog alone.

#### Scenario: Comparing
- **GIVEN** step 2 for workstation, which presented an ED25519 key
- **WHEN** the person taps "Compare the fingerprint"
- **THEN** the dialog reads "Trust this machine?", says the command printed the host key, shows "ED25519" and the `SHA256:` fingerprint, "After this, a different key stops the connection." and what a different fingerprint means, with "Cancel" and "Trust and connect"

#### Scenario: Trusting
- **WHEN** the person taps "Trust and connect"
- **THEN** that fingerprint is confirmed for workstation, the dialog closes, and step 2 reads "Connecting to workstation…"

#### Scenario: Cancelling
- **WHEN** the person taps "Cancel"
- **THEN** nothing is trusted, step 2 stays, and the machine still waits for its host key

#### Scenario: The key changes while the dialog is open
- **GIVEN** the dialog shows fingerprint A
- **WHEN** the machine presents fingerprint B before the person taps
- **THEN** the dialog shows B, and "Trust and connect" confirms only what it shows

#### Scenario: Not reached yet
- **GIVEN** step 2 after a return from the background, while the app reconnects
- **THEN** the step reads "Connecting to workstation…" where the button was, and the button comes back when the host key arrives

#### Scenario: From the card
- **GIVEN** an imported machine whose card reads "Host key not confirmed yet"
- **WHEN** the person taps "Check the host key"
- **THEN** step 2 shows for that machine, with both key choices; "Add it yourself" shows the command and "Compare the fingerprint"

#### Scenario: No signature before trust
- **GIVEN** a machine added in step 1 and never trusted
- **WHEN** the app connects, reconnects and returns from the background any number of times
- **THEN** the phone key signs nothing for that machine and no "Unlock the SSH key" prompt appears for it

#### Scenario: A key found through a scan
- **GIVEN** workstation was listed from a scanned code with key A confirmed
- **WHEN** step 2 shows "Add it yourself"
- **THEN** while it is held, "The host key came from the scanned code." shows, the command is the Phone key variant without the host key part, and "Connect" shows where "Compare the fingerprint" would be; after "Connect" both lines go, and a presented key B shows the changed-key screen as for any confirmed key

### Requirement: After trust, each outcome says what to do
Step 2 SHALL follow the connection after "Trust and connect" (for a
machine listed from a scanned code, after "Connect" or a finished password
run) and show one of:

| Outcome | Step 2 shows |
|---|---|
| Connected | step 3 |
| The key's 30 minutes have run out | Android's "Unlock the SSH key" prompt; after a cancel, "Phone key locked" with "Unlock" |
| The machine refuses the key | "<machine> did not accept the phone key.", to run the command there as <user>, that quotes changed by a chat or notes app break it, and "Try again" |
| herdr-core is missing | "herdr-core was not found on <machine>.", to install it there as <user>, and "Try again" |
| herdr-core is too old | today's wording with both versions and "Try again" |
| The app is too old | today's wording |
| Not reached | the wording of "A machine that cannot be reached says why", with "Change the address", which returns to step 1 with the fields filled |

Only a retriable close before the core's first hello, after SSH authentication
and without a missing-core result, nonzero exit status or diagnostic stderr,
on the first attempt started by confirmation (or by "Connect" or a finished
password run for a scanned machine) SHALL be held back for one retry. The hub SHALL
mark that outcome explicitly as `CoreStartupClosed` with
`startup_retry_pending = true` only while its one following retry is pending
or running. The step SHALL keep "Connecting to <machine>…" for that interval.
The next settlement SHALL clear the flag and show its result even if it is
another identical close. Attempt boundaries SHALL be hub settlements, never
an assumed intervening `Connecting` snapshot; automatic retries keep the old
failure state while clearing `next_retry_ms`.

All outcomes needing a person SHALL show on the first occurrence, including
`KeyRejected`, `NotInstalled`, `NeedsUserAuth`, `NetworkOff`,
`HostKeyUnconfirmed`, `HostKeyMismatch`, `TooOld` and `AppTooOld`, as SHALL
ordinary reach failures. A changed key SHALL use the existing changed-key
screen with both fingerprints and the confirmed forget action. Pause,
restart, manual retry and process death SHALL end any suppression; they
SHALL NOT grant a new grace attempt without a fresh explicit confirmation. "Try again"
SHALL start an attempt at once. The step SHALL advance to step 3 by itself
when the machine connects, also when that happens through the hub's own
retry.

#### Scenario: Straight through
- **GIVEN** the command ran on workstation and herdr-core is installed
- **WHEN** the person taps "Trust and connect" within 30 minutes of unlocking the phone
- **THEN** step 3 shows without another tap and without a failure in between

#### Scenario: herdr-core starts on the first connection
- **GIVEN** the first post-confirmation attempt settles `Unreachable(CoreStartupClosed)` with `next_retry_ms` set and `startup_retry_pending` true
- **WHEN** retry starts (same state and flag, `next_retry_ms` becomes null), then connects
- **THEN** step 2 read "Connecting to workstation…" throughout and step 3 shows

#### Scenario: The retry also closes before hello
- **GIVEN** the first eligible close is hidden
- **WHEN** the retry settles the same `CoreStartupClosed` with a new retry deadline and the flag false, without `Connecting` in between
- **THEN** the failure and recovery action show; repeated snapshots of either settlement do not consume or renew grace

#### Scenario: A first outcome has no automatic retry
- **WHEN** the first post-confirmation attempt settles `NetworkOff` or `HostKeyMismatch` with `next_retry_ms` null
- **THEN** Network off shows with Open settings, or the changed-key screen shows with both fingerprints and its confirmed forget action, immediately

#### Scenario: Other first outcomes need the person
- **WHEN** the first attempt settles `NeedsUserAuth`, `HostKeyUnconfirmed`, `TooOld`, `AppTooOld`, or an ordinary reach failure
- **THEN** its prompt, comparison, version message or reach recovery shows at once; no following attempt is awaited

#### Scenario: Suppression is interrupted
- **GIVEN** one eligible startup close is hidden
- **WHEN** the app pauses, the process dies, the machine restarts or the person retries manually
- **THEN** suppression ends and cannot be restored or rearmed by a saved screen

#### Scenario: The command was not run
- **GIVEN** the manual detail of step 2 shows
- **WHEN** the machine refuses the phone key on the first attempt
- **THEN** step 2 reads "workstation did not accept the phone key." with what to do and "Try again", and the command is still on screen

#### Scenario: Fixed at the desk
- **GIVEN** step 2 reads "workstation did not accept the phone key."
- **WHEN** the person runs the command on the machine and does not touch the phone
- **THEN** step 3 shows after the hub's next retry

#### Scenario: herdr-core missing
- **WHEN** the machine answers that herdr-core is not installed
- **THEN** step 2 reads "herdr-core was not found on workstation." with what to do and "Try again"

#### Scenario: The key prompt is cancelled
- **GIVEN** the last unlock was more than 30 minutes ago
- **WHEN** the person cancels "Unlock the SSH key"
- **THEN** step 2 reads "Phone key locked" with "Unlock", and no prompt comes back by itself

#### Scenario: A scanned machine waits for Connect
- **GIVEN** workstation was listed from a scanned code and step 2 shows
- **WHEN** the person reads "Add it yourself" without tapping "Connect", or leaves the app and comes back
- **THEN** no attempt starts, no "did not accept the phone key" line and no Unlock prompt shows, and step 2 shows both choices

#### Scenario: Connect after a scan
- **GIVEN** the command ran on workstation, listed from a scanned code
- **WHEN** the person taps "Connect" within 30 minutes of unlocking the phone
- **THEN** step 2 reads "Connecting to workstation…" and step 3 shows without another tap

### Requirement: One command at the machine adds the key and shows the host key
The "Add it yourself" detail of step 2 SHALL show one command to run on the machine, as the user of step 1,
and SHALL say so with the machine's name and the user. The command SHALL:
create `~/.ssh` when missing and correct its mode to 700 even when it
already exists; establish mode 600 on `authorized_keys` before appending
(including an owner-owned 0400 file); append to
`~/.ssh/authorized_keys` exactly the line the app generates today (`restrict`
plus the forced herdr-core command, machine-connection spec, "The key is
restricted to herdr-core on each machine"), on a line of its own also when
the file did not end in a line break; set that file's mode to 600; and
print the fingerprint of the machine's host key of the type the machine
presented in step 1, only after every creation, permission correction and
append succeeded. For a machine whose host key is already confirmed, by
comparison or by a scanned code, the detail SHALL show the Phone key
variant instead (there is nothing left to compare), and the note under it
SHALL begin "It adds this phone's key." in place of today's first sentence,
with today's words on what the key is limited to after it. Any installation failure SHALL exit nonzero and print no
fingerprint. The command SHALL print no messages of its own, SHALL NOT
change ownership or use privilege escalation, and SHALL stay short enough
to read (design D3). The command SHALL contain no secret and no other
action, SHALL work pasted as it is into sh, bash and zsh, and SHALL be
built next to the line (one source for both). Under the command the step
SHALL say what it does and what the key is limited to, in the words the
phone key screen uses today. Step 2 SHALL keep "Add it yourself" available from the password detail
(see "The app can run the setup with the password once"); selecting it SHALL
show the command without requiring a password or losing this machine's step. The app SHALL NOT ask for a password anywhere
else.

The Phone key row under "This phone" SHALL show the same command without
the host key part, and "Copy only the key line" for people who manage
`authorized_keys` another way.

#### Scenario: The command for a machine that presented an Ed25519 key
- **GIVEN** workstation presented an ED25519 host key in step 1
- **WHEN** the person chooses "Add it yourself" on step 2
- **THEN** it reads "On workstation, signed in as dev, paste this into a terminal and press Enter:", and the command's fingerprint invocation prints the fingerprint of `/etc/ssh/ssh_host_ed25519_key.pub`

#### Scenario: Running it on a clean account
- **GIVEN** a user with no `~/.ssh`
- **WHEN** the command runs in sh, in bash and in zsh
- **THEN** `~/.ssh` has mode 700, `authorized_keys` has mode 600 and holds exactly the app's restricted line, the host key's fingerprint is printed, and a connection with the phone key runs herdr-core's `connect`

#### Scenario: An authorized_keys without a final line break
- **GIVEN** `authorized_keys` ends in another key with no line break after it
- **WHEN** the command runs
- **THEN** both keys work: the phone's line starts on its own line

#### Scenario: Running it twice
- **WHEN** the command runs a second time
- **THEN** the phone key still works, and no other key in the file is changed

#### Scenario: An existing directory has mode 0775
- **GIVEN** the current user owns `~/.ssh` with mode 0775
- **WHEN** the command runs
- **THEN** the directory becomes 700, the file becomes 600, the fingerprint prints and authentication works with sshd `StrictModes yes`

#### Scenario: An existing file is read-only
- **GIVEN** the current user owns `authorized_keys` with mode 0400
- **WHEN** the command runs
- **THEN** its mode becomes 600 before appending, existing contents survive and the fingerprint prints only after the append succeeds

#### Scenario: Installation cannot finish
- **GIVEN** directory creation, chmod or append fails, for instance because the home directory cannot be written or `~/.ssh` belongs to another user
- **WHEN** the command runs
- **THEN** it exits nonzero, the shell's own error shows, no fingerprint prints and ownership is not changed

#### Scenario: The line and the command cannot drift
- **WHEN** the forced command changes in the code
- **THEN** the command shows the new line without a second edit, and a test that extracts the line from the command and compares it with the generated line passes

#### Scenario: A host key type the app has no file name for
- **GIVEN** the machine presented a host key of a type other than ED25519, ECDSA or RSA
- **WHEN** the manual detail of step 2 shows
- **THEN** the command's fingerprint invocation prints the fingerprints of every `/etc/ssh/ssh_host_*_key.pub`

#### Scenario: From the Phone key row
- **WHEN** the person opens Phone key under "This phone"
- **THEN** the command adds the key and prints no host key, and "Copy only the key line" copies the restricted line alone

#### Scenario: The command for a machine whose key is confirmed
- **GIVEN** workstation's host key A is confirmed, from a scanned code or a comparison
- **WHEN** the person chooses "Add it yourself" on step 2
- **THEN** the command is the Phone key variant without the host key part, and the note under it begins "It adds this phone's key." and goes on with what the key is limited to

### Requirement: A machine that cannot be reached says why
When reaching a machine fails, in step 1 or later, the step SHALL stay on
screen with the fields open again and SHALL say what happened and what to
check, by kind:

| Kind | When | The step says |
|---|---|---|
| No answer | the connection timed out | "No answer from <address>." and to check the network or VPN and the address |
| Refused | the address answered and refused the port | "<address> answered, but nothing listens on port <port>." and to check the OpenSSH server and the port |
| Name not found | the name lookup failed | "The phone cannot find a machine called <address>." and to check the spelling and the VPN |
| No route | the network says the address is out of reach | "This network has no way to <address>." and to join the same Wi-Fi or turn the VPN on |
| Network off | the system refuses the app any socket (GrapheneOS) | today's "Network permission is off" with "Open settings" |
| Other | anything else | "Could not connect to <address>: <reason>", with the reason as reported |

The hub SHALL report the kind with the failure, so no screen has to read it
out of an error text. The step SHALL offer "Try again", and SHALL NOT send
the person to the Machines screen on a failure. A changed Address, User,
Port or Name SHALL change the machine setup is about and SHALL NOT list a
second one. A confirmed host key SHALL be preserved whenever host and port
are unchanged, regardless of `lastConnectedMs`, including User or Name edits
before the first successful authentication or core handshake. A changed host
or port SHALL clear the pin and require comparison again, unless the new
address comes from a scanned code, whose key `update_machine_pinned` sets
in the same commit (see "A scanned code finds the machine and trusts its
key"). Only an unpinned,
never-connected machine may be removed and added again for a new name;
otherwise use `update_machine`, keep the listed name and lock the Name field.
A derived name follows an edited address only on that unpinned replacement. The Machines screen's
card SHALL use the same words for the same kind, and the card of a machine
that cannot be reached SHALL offer "Change the address", which opens step
1 with that machine's fields filled in.

#### Scenario: Wrong address on the same network
- **WHEN** the person sets up `192.0.2.99`, where nothing answers, and 20 seconds pass
- **THEN** step 1 reads "No answer from 192.0.2.99." with what to check, the fields can be edited, and "Try again" shows

#### Scenario: The SSH server is not running
- **WHEN** the machine refuses the connection on port 22
- **THEN** step 1 reads "192.0.2.10 answered, but nothing listens on port 22." and to check the OpenSSH server and the port

#### Scenario: The VPN is off
- **WHEN** the person sets up `workstation`, a name only the VPN knows, with the VPN off
- **THEN** step 1 reads "The phone cannot find a machine called workstation." and names the VPN as a thing to check

#### Scenario: Fixing the address
- **GIVEN** step 1 reads "No answer from 192.0.2.99." for the machine "192.0.2.99"
- **WHEN** the person changes Address to `192.0.2.10` and taps "Try again"
- **THEN** one machine is listed, named "192.0.2.10" with that address, and it is being reached

#### Scenario: Moving a machine that worked before
- **GIVEN** workstation has connected before and its card now reads "No answer from 192.0.2.10."
- **WHEN** the person taps "Change the address" on the card, types `192.0.2.20` in step 1 and taps "Try again"
- **THEN** workstation keeps its name, its trusted host key is forgotten, and step 2 asks to compare the fingerprint again

#### Scenario: Trust survives an edit before authentication succeeds
- **GIVEN** fingerprint A was confirmed, `lastConnectedMs` is null and the machine is `KeyRejected`
- **WHEN** User changes with host and port unchanged and setup retries
- **THEN** the same listed machine still pins A; a presented B is `HostKeyMismatch`, with both fingerprints and only the existing confirmed forget action

#### Scenario: Trust survives an edit before the core handshake succeeds
- **GIVEN** fingerprint A was confirmed, `lastConnectedMs` is null and the machine is `NotInstalled`
- **WHEN** step 1 is opened for editing
- **THEN** Name is filled and locked; changing User preserves A, and changing host or port clears A and requires comparison again

#### Scenario: A reason the app does not know
- **WHEN** the connection fails with a reason outside the table
- **THEN** the step reads "Could not connect to 192.0.2.10: " followed by that reason

#### Scenario: A new address from a scan keeps trust
- **GIVEN** workstation has connected before and its card reads "No answer from 192.0.2.10."
- **WHEN** the person taps "Change the address" and scans a code that finds it at `192.0.2.20` with key A
- **THEN** workstation keeps its name, its address is `192.0.2.20` with A confirmed, and no comparison is asked
