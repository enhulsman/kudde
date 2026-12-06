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
TalkBack still reads whatever is focused. Each such answer is kept until its
speech finishes: when the engine refuses or fails before that and the mode
turns off, the answers not yet said go to TalkBack once. Answers the person
stopped (Stop, a tap in the message box, leaving the app) are not.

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
- Known limit (owner's phone check, 5 and 6 December): on a phone where
  no Dutch voice can be installed from the speech settings (the owner's
  phone runs GrapheneOS and offered no download), a Dutch answer is read
  with the English voice, silently. The owner accepted this for now:
  English stays the voice used. The pick logs why it chose a voice
  (`KuddeRead` at debug level: the reason, the Dutch score and the
  engine's `isLanguageAvailable` code, never the answer's text), so the
  next phone check shows the cause with `adb logcat -s KuddeRead`. Two
  fixes are left for a later decision: (A) a one-time note offering the
  missing Dutch voice data, which needs new text and does nothing where
  the system offers no download; (B) a second guess at the language (a
  few common Dutch words, or a lower threshold), which risks the Dutch
  voice on English answers full of Dutch names and still needs a Dutch
  voice to exist.
- Known limit: if the engine's process dies after accepting an utterance,
  Android reports nothing, so the bar keeps "Reading aloud" until Stop or
  the next answer (whose submission then fails and shows the note).
  `TextToSpeech` has no public disconnect callback, and a timeout would
  have to guess speech length.
- Known limit: a log replaced at the same path is found by the file's
  identity from `stat`. When `stat` fails for that read, or the same file
  is cut and grows past the old offset between two polls, the bytes after
  the old offset are taken as new, and their answers can be read aloud as
  live. Both need a corrupted or rewritten log under an open chat.
- Known limit: a log-backed image keeps its key from the log path, offset
  and index, not the log's generation, so a log replaced in the same
  session with another image at the same place can show the old image
  until the chat is opened again.
- Robolectric has no real speech engine: tests use a fake speaker; one
  phone check listens for real (Ezra's ears, as with TalkBack).
