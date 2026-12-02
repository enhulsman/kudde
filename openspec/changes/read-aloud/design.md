## Context

`Announced.next(rows, live)` returns the text of each live "said" row once
(accessibility spec, "the chat announces new answers"); `ChatRoute` hands it
to TalkBack while a screen reader is on. Answer text is Markdown, drawn by
`ChatMarkdown.kt`.

## Decisions

### D1. One speaker per chat screen

A `Speaker` wraps `TextToSpeech`, created when the mode turns on and shut
down when it turns off or the chat leaves. Utterances queue in order
(`QUEUE_ADD`); "Stop" and a tap in the message box flush the queue
(`stop()`).

### D2. Plain text from Markdown

A pure function turns an answer's Markdown into speech text: marks
dropped, headings and list items as sentences, code blocks and tables
replaced by the fixed phrases, link text kept and addresses dropped. Long
answers are split at paragraph ends under the engine's
`getMaxSpeechInputLength()`.

### D3. Audio focus

`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` for each burst, `USAGE_ASSISTANT`
attributes; losing focus stops speech and keeps the mode on.

### D4. TalkBack

While the mode is on, the chat does not hand new answers to TalkBack;
TalkBack still reads whatever is focused.

## Risks

- No engine or no voice for the phone's language: the note shows and the
  mode turns off.
- Robolectric has no real speech engine: tests use a fake speaker; one
  phone check listens for real (Ezra's ears, as with TalkBack).
