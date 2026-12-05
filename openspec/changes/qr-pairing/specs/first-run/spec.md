## ADDED Requirements

### Requirement: Step 1 offers to scan the machine's code
Step 1 SHALL show the button "Scan the code from the machine" above
Address, with "On the machine, run the line from the Setup guide." under
it. Tapping it SHALL open the scan screen, after the camera permission
when it is not granted yet. The address fields SHALL stay usable without
scanning, exactly as today.

#### Scenario: The button
- **WHEN** step 1 shows
- **THEN** "Scan the code from the machine" shows above Address, with "On the machine, run the line from the Setup guide." under it, and Address, User, Port and Name are as today

#### Scenario: Typing still works
- **GIVEN** step 1 shows and nothing was scanned
- **WHEN** the person types `workstation.example.net` and `dev` and taps "Continue"
- **THEN** the flow is today's, and step 2 offers "Compare the fingerprint"

### Requirement: The camera is asked for only to scan
The app SHALL ask for the camera permission only when the scan button is
tapped and the permission is not granted: first its own screen reading
"kudde uses the camera only to read the code." with "Not now" and
"Continue", then, on "Continue", the system's dialog. On a refusal, or a
camera that fails to open, step 1 SHALL show "kudde cannot use the
camera. Type the address below, or allow the camera in Settings." with
"Open settings" in place of the button's line, and SHALL keep the address
fields as they are. The camera SHALL be used only while the scan screen
shows.

#### Scenario: First scan
- **GIVEN** the camera permission was never asked
- **WHEN** the person taps "Scan the code from the machine"
- **THEN** kudde's screen reads "kudde uses the camera only to read the code." with "Not now" and "Continue", and the system dialog shows only after "Continue"

#### Scenario: Not now
- **WHEN** the person taps "Not now"
- **THEN** step 1 shows as before, nothing was asked of the system, and the button still shows

#### Scenario: Refused
- **WHEN** the person refuses the system dialog
- **THEN** step 1 reads "kudde cannot use the camera. Type the address below, or allow the camera in Settings." with "Open settings", and the address fields keep what was typed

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
kudde on this phone." and scanning SHALL go on. No text read by the
camera SHALL open a link, start a connection or change a setting by
itself. "Cancel" and Back SHALL return to step 1 unchanged.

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
- **WHEN** the camera reads `KUDDE1;u=dev;a=192.0.2.10` (no `k`) or a `k` that is not `SHA256:` and 43 base64 characters
- **THEN** the screen reads "This is not a code from the kudde setup line."

#### Scenario: Cancel
- **WHEN** the person taps "Cancel"
- **THEN** step 1 shows with what was typed, and the camera is off

### Requirement: A scanned code finds the machine and trusts its key
After a code is read, the app SHALL try all of its addresses at once at its
port, for at most 20 seconds, accepting only a host key whose fingerprint
the code lists and ending each connection before authentication. Step 1
SHALL read "Code read. Looking for the machine…", and after 5 seconds also
"Still no answer. This can take 20 seconds.". The earliest address in the
code's order that answered with a listed key, within one second of the
first such answer, SHALL be kept: step 1 SHALL fill Address, User and Port
with it and continue as after "Continue", with the name derived as today,
and the machine SHALL be listed with that fingerprint already confirmed in
the same change. Such a key SHALL count as compared: no "Compare the
fingerprint" for it, and no trust dialog on the password way. The phone
key SHALL sign nothing and no password or user name SHALL be sent during
the search.

#### Scenario: Found on the local network
- **GIVEN** a code with addresses `workstation.local`, `192.0.2.10` and `198.51.100.5` and fingerprint A
- **WHEN** `workstation.local` and `198.51.100.5` both answer with key A
- **THEN** Address is `workstation.local`, User and Port are the code's, a machine named "workstation" is listed with A confirmed, and step 1 reads "Connecting to workstation.local:22…"

#### Scenario: Only the VPN answers
- **GIVEN** the same code with the phone off the local network
- **WHEN** only `198.51.100.5` answers with key A
- **THEN** that address is kept and the machine is listed with A confirmed

#### Scenario: The password way after a scan
- **GIVEN** a machine listed from a scan with A confirmed
- **WHEN** the person picks "kudde adds it for you" in step 2
- **THEN** no trust dialog shows, and the connection accepts only A

#### Scenario: Another key elsewhere, the right key here
- **WHEN** `192.0.2.10` answers with key B and `198.51.100.5` with key A
- **THEN** `198.51.100.5` is kept with A, and nothing is said about B

#### Scenario: Nothing is sent during the search
- **WHEN** the search runs against any address
- **THEN** no connection gets past the host key: no user name, no password and no phone-key signature reach any address

#### Scenario: The derived name is taken
- **GIVEN** a machine named "workstation" is listed
- **WHEN** a code finds `workstation.local`
- **THEN** nothing is listed, the Name field says "There is already a machine called workstation.", and the key from the code is held

### Requirement: A code that finds nothing keeps its key
When no address answered with a listed key, step 1 SHALL keep the code's
key, fill User and Port from the code, leave Address empty, and show
"Host key from the code: <type> <fingerprint>" under the fields with
"Forget the scanned code". When an address answered with another key, step
1 SHALL read "Something answered at <address> with a different key than
the code. Do not continue on this network."; when none answered, "The code
was read, but the machine did not answer at any of its addresses. Type
the address you use to reach it.". "Continue" SHALL then try the typed
address alone in the same way: a listed key lists the machine with it
confirmed; another key shows the mismatch line for that address and lists
nothing; no answer shows today's text for its kind, with the key still
held. Leaving step 1 or "Forget the scanned code" SHALL drop the key. The
held key SHALL NOT be stored before a match.

#### Scenario: Nothing answered
- **GIVEN** a code whose addresses do not answer from this network
- **WHEN** 20 seconds pass
- **THEN** step 1 reads "The code was read, but the machine did not answer at any of its addresses. Type the address you use to reach it.", User and Port are filled, Address is empty, and "Host key from the code: ED25519 SHA256:<A>" shows with "Forget the scanned code"

#### Scenario: Typing the address under WSL
- **GIVEN** the key from the code is held
- **WHEN** the person types `192.0.2.10` and taps "Continue", and it answers with key A
- **THEN** the machine is listed with A confirmed and setup goes on to step 2

#### Scenario: A different key answers
- **GIVEN** a code with fingerprint A
- **WHEN** `192.0.2.10` answers with key B and no address answers with A
- **THEN** step 1 reads "Something answered at 192.0.2.10 with a different key than the code. Do not continue on this network.", nothing is listed, and the key stays held

#### Scenario: The typed address does not answer
- **GIVEN** the key from the code is held
- **WHEN** the person types `192.0.2.99`, where nothing answers, and taps "Continue"
- **THEN** step 1 reads "No answer from 192.0.2.99." with what to check, and the key stays held

#### Scenario: Forgetting the code
- **WHEN** the person taps "Forget the scanned code"
- **THEN** the line goes, and "Continue" works as without a scan

#### Scenario: Leaving step 1
- **GIVEN** the key from the code is held
- **WHEN** the person goes back from step 1 and opens it again
- **THEN** no key is held and nothing about the code was stored

### Requirement: One line at the machine draws the code
The repository SHALL ship `scripts/kudde-pair.sh`, a POSIX `sh` script the
Setup guide gives as one line. Run as the user who will sign in, without
`sudo`, it SHALL print the code of design D1 with `qrencode -t ansiutf8`:
every host key fingerprint in `/etc/ssh`, the user from `id -un`, the port
from `-p <port>`, else `sshd -T` when readable, else 22, and up to five
addresses, the host name with `.local` first, VPN interfaces last. After
the code it SHALL print "Scan this in kudde: Set up a machine, then Scan
the code from the machine.", and under WSL also "Under WSL the phone may
not reach these addresses. If kudde says it found nothing, type the
address you use for this machine.". It SHALL exit 1 without a code, with
one line saying why, when `qrencode` is missing ("qrencode is not
installed. Install it with "sudo apt install qrencode" (Debian, Ubuntu) or
"brew install qrencode" (macOS), then run this again."), when no host key
is found ("No SSH host keys found in /etc/ssh. Is the OpenSSH server
installed?"), or when the terminal is narrower than 60 columns ("Widen the
terminal to at least 60 columns, then run this again.").

#### Scenario: A Linux machine on Wi-Fi and a VPN
- **GIVEN** host keys ED25519 and ECDSA, user dev, host name workstation, `wlan0` 192.0.2.10 and `tailscale0` 198.51.100.5
- **WHEN** the script runs
- **THEN** the code reads `KUDDE1;u=dev;p=22;k=SHA256:<ed25519>,SHA256:<ecdsa>;a=workstation.local,192.0.2.10,198.51.100.5` and the line after it says what to do

#### Scenario: No qrencode
- **WHEN** `qrencode` is not on the PATH
- **THEN** the script prints the install line and exits 1 without a code

#### Scenario: Docker and loopback are left out
- **GIVEN** `lo`, `docker0` and `br-1a2b` are up
- **THEN** none of their addresses are in the code

#### Scenario: A port given by hand
- **WHEN** the script runs with `-p 8022`
- **THEN** the code carries `p=8022`

#### Scenario: Under WSL
- **GIVEN** `/proc/version` names Microsoft
- **THEN** the WSL line follows the code

## MODIFIED Requirements

### Requirement: The host key is compared before it is trusted
The app SHALL trust a machine's host key only after the person confirms the
fingerprint it shows, or after the key was found through a scanned code
("A scanned code finds the machine and trusts its key"), and SHALL NOT sign
with the phone key before that (unchanged from machine-connection, "Host
keys are confirmed once and then enforced"; nothing in this change loosens
it). The manual detail of step 2 SHALL offer "Compare the fingerprint" once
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
- **THEN** the command shows and "Compare the fingerprint" does not; a presented key B stops the connection as for any confirmed key
