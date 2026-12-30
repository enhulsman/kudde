# Scanning the code from the machine

Step 1 of setup asks where the machine is. Instead of typing it, you can run
one line on the machine and scan the code it draws. The app then fills in the
address, user and port, and takes the machine's host key from the code, so
there is no fingerprint to compare.

## The line

Run it on the machine, as the user the app signs in as, not through `sudo`:

```
curl -fsSLO https://raw.githubusercontent.com/enhulsman/kudde/v1.3.0/scripts/kudde-pair.sh && sh kudde-pair.sh
```

It downloads `kudde-pair.sh` from this release and runs it with `sh`. To read
it first, run only the `curl` part, open `kudde-pair.sh`, then run
`sh kudde-pair.sh`. To check it is the file this release ships:

```
echo '49ba9f19b4e6afe6b9f25710b2aa0305bb2e073937da05b6816c2e7979ef66fe  kudde-pair.sh' | sha256sum -c
```

On macOS, use `shasum -a 256 -c` instead of `sha256sum -c`. The script needs
`qrencode` to draw the code; it says so if it is missing.

## What the code holds

The machine's host key fingerprints (up to eight), user, SSH port and
addresses (up to five: its `.local` name first, then its local addresses, VPN
addresses last), and nothing secret: no keys, no passwords. If SSH listens on
another port than the one it prints, run it again with `-p` and that port.

## Scan only your own machine's code

The app trusts the host key in the code as if you had compared it yourself.
Scan only a code that your own machine's terminal shows, not one sent to you
or shown on someone else's screen.

## Under WSL

The phone may not reach the addresses WSL reports. If the app says it found
nothing, type the address you use to reach this machine; the keys from the
code are kept, so there is still nothing to compare.
