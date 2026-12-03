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
dropped, headings and list items as sentences, a code block replaced by
"Code, <n> lines", link text kept and addresses dropped. A table becomes
"Table, <n> rows." (n counts body rows, not the header) followed by one
sentence per row: each non-empty cell as "<column>: <cell>", cells joined
by ", "; a cell under an empty header is read without a name. Cell text is
stripped like any other text. Long answers are split at paragraph ends,
and a long table between rows, under the engine's
`getMaxSpeechInputLength()`. No length cap: Stop ends a long answer.

### D3. A voice per answer

`TextClassifier.detectLanguage` (platform, API 29; minSdk is 31) runs on
the speech text of each answer, off the main thread. Dutch with
confidence at or above 0.8 picks a Dutch voice (`Locale("nl")`) when
`isLanguageAvailable` says it is installed; anything else picks
`Locale.ENGLISH`. The locale goes with the utterance (`setLanguage` before
its `speak`, all calls on one thread), so a queued English answer is not
re-voiced by a later Dutch one. The fixed phrases are English text inside
the answer and are spoken by the answer's voice. Detection sits behind an
interface so tests pass a fake.

### D4. Audio focus

`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` for each burst, `USAGE_ASSISTANT`
attributes; losing focus stops speech and keeps the mode on.

### D5. TalkBack

While the mode is on, the chat does not hand new answers to TalkBack;
TalkBack still reads whatever is focused.

## Risks

- No engine or no voice for the phone's language: the note shows and the
  mode turns off.
- No English voice either: treated as no engine.
- Detection on a short answer ("Done.") is unreliable: below the
  threshold it is English, which matches most answers.
- `setLanguage` between queued utterances is assumed to bind per
  utterance; the phone check confirms it with an English answer queued
  behind a Dutch one. If it does not bind, the speaker waits for the
  previous utterance to finish before switching (`UtteranceProgressListener`).
- Robolectric has no real speech engine: tests use a fake speaker; one
  phone check listens for real (Ezra's ears, as with TalkBack).
