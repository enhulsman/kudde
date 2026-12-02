## ADDED Requirements

### Requirement: Files the agent sends show in the chat
The chat SHALL show one item for each Claude Code SendUserFile call whose
result is in the log, at the call's place, drawn as the agent's message:
the caption as text, then each file. It SHALL be built from the result's list
of files (path, size, type, whether delivered); when that list is missing
it SHALL fall back to the call's paths, typed by file extension. A call
without a result SHALL show nothing yet. When the agent asked for the
files as attachments, every file SHALL show as a file row; otherwise
images SHALL show as thumbnails (opened, zoomed and swiped as other chat
images are), videos as a tile with the file's name, size and a play mark,
and any other file as a file row with its name and size. A file Claude
Code did not deliver SHALL show as a file row reading "Not delivered" and
SHALL NOT be fetched. The item SHALL NOT show as a tool row.

#### Scenario: A screenshot and a clip in one call
- **WHEN** the agent sends a PNG and an MP4 with the caption "Before and after"
- **THEN** the chat shows "Before and after", a thumbnail of the PNG, and a tile reading the MP4's name and size, where the call happened

#### Scenario: Images sent as attachments
- **WHEN** the agent sends a PNG with display "attach"
- **THEN** the PNG shows as a file row with its name and size, not as a thumbnail

#### Scenario: A file over Claude Code's limit
- **WHEN** the result marks a 58 MB zip as not delivered
- **THEN** its row reads "Not delivered" and tapping it fetches nothing

#### Scenario: An older log without display
- **WHEN** a call has no display field
- **THEN** images show as thumbnails, as for "render"

### Requirement: A sent file is fetched from the machine when opened
The phone SHALL fetch a sent file by its path when its thumbnail comes into
view or its tile or row is tapped, in pieces when it is larger than one
fetch carries, and SHALL keep it in the app's cache, keyed by session and
the file's id (its path when there is none). It SHALL NOT write sent files
to the phone's shared folders. Before fetching it SHALL compare the file's
current size with the size in the log: a differing size SHALL show
"Changed since it was sent" and fetch nothing; a file gone from the
machine and not in the cache SHALL show "No longer on the machine"; a file
over 30 MiB SHALL NOT be fetched. A cached copy SHALL be used without a
fetch while it exists.

#### Scenario: A 20 MB video
- **WHEN** Ezra taps a tile for a 20 MB MP4 that is still on the machine
- **THEN** the phone fetches it in pieces and plays it full screen

#### Scenario: The file was deleted
- **WHEN** Ezra taps a row whose file is gone from the machine and was never fetched
- **THEN** the row reads "No longer on the machine"

#### Scenario: The file was rewritten since
- **WHEN** the file at the path now has another size than the log records
- **THEN** the row reads "Changed since it was sent" and nothing is fetched

#### Scenario: Opened before, deleted since
- **WHEN** Ezra opens a video he played earlier in this app's life and the machine has deleted it
- **THEN** the cached copy plays

### Requirement: Videos play and other files open in another app
A tap on a video tile SHALL play the video full screen with play, pause and
a seek bar; a video Android cannot play SHALL show "This video cannot play
here". A tap on a file row SHALL offer the phone's apps that open the
file's type; when there are none it SHALL show "No app on this phone opens
this file". TalkBack SHALL read a tile or row as its name, its size and
"sent by the agent".

#### Scenario: A PDF
- **WHEN** Ezra taps a row for a PDF and the phone has a PDF reader
- **THEN** the reader opens the file

#### Scenario: A zip with no app for it
- **WHEN** Ezra taps a row for a zip and no app opens zips
- **THEN** "No app on this phone opens this file" shows
