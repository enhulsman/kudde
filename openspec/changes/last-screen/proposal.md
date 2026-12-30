# Last terminal screen

## Why

A return to a terminal can show an empty view while it attaches, especially
when the encrypted disk cache cannot be read. Issue #94 implements D7(A) of
the screen-stack design.

## What Changes

- Keep the last live screen seen for each terminal in the app process.
- Seed the existing terminal view from memory before trying the disk cache.
- Continue to replace the seed with the first valid live frame.
