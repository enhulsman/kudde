## ADDED Requirements

### Requirement: Reopen from the last screen seen in this process

The app SHALL keep up to 4 MiB of full terminal frame bytes in memory for the
life of the app process, keyed by machine and terminal address. Closing a
generation SHALL save its last full frame only if the session painted live.
A repeated close MUST NOT detach or save again.

#### Scenario: Opening a terminal seen earlier in this process
- **WHEN** a terminal is tapped or stepped to after its live screen was saved
- **THEN** the existing terminal view shows that screen before live paint without reading disk
- **AND** a different terminal, including the same address on a different machine, cannot use that frame

#### Scenario: The cache fills
- **WHEN** a frame fits alone but brings total frame bytes over 4 MiB
- **THEN** the oldest writes are evicted until the total fits
- **AND** replacing a key counts as a new write using the new frame's size

#### Scenario: A frame exceeds the budget
- **WHEN** a full frame exceeds the entire budget
- **THEN** the cache skips the write

#### Scenario: Opening without a memory entry
- **WHEN** a terminal opens without a one-shot background reopen seed or a process cache entry
- **THEN** the existing asynchronous encrypted disk read can seed it
- **AND** a disk miss still allows live paint
- **AND** the first valid live frame replaces any seed and a late disk result cannot overwrite it
- **AND** a disposed generation cannot display a pending disk result

#### Scenario: Background reopen
- **WHEN** the existing background reopen has a one-shot seed
- **THEN** the new generation uses it before the process cache or disk

#### Scenario: A fresh process opens a terminal
- **WHEN** the app starts in a new process
- **THEN** its memory cache starts empty and the existing encrypted disk cache remains available under its usual conditions

#### Scenario: A visit only showed a seed
- **WHEN** a terminal closes without painting live
- **THEN** the visit cannot replace a saved live screen
