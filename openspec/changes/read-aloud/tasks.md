## 1. Owner and probes

- [ ] 1.1 Owner answers the three picks (mode in the menu, code and tables summarised, keyboard dictation) and approves the texts.
- [ ] 1.2 Probe on the test phone: with a chat open and the screen locked, do new answers still reach the chat? Record; it decides whether the mode speaks with the screen off.

## 2. Tests first, from the scenarios

- [ ] 2.1 Speech text from Markdown: marks, headings, lists, code blocks (1 and n lines), tables, links, emphasis, long answers split under the limit.
- [ ] 2.2 Chat with a fake speaker: last answer on turn-on, each new answer once, tools and own messages never, Stop and box tap flush, leaving turns it off, TalkBack not handed answers while on, no-engine note.
- [ ] 2.3 Screenshots of the menu item and the bar in both themes.
- [ ] 2.4 Record the red runs before implementing.

## 3. Implement and verify

- [ ] 3.1 Speaker, speech text, menu item, bar, focus.
- [ ] 3.2 Disk guard, then `./gradlew :app:testDebugUnitTest :app:verifyRoborazziDebug :app:assembleDebug`.
- [ ] 3.3 Phone check by ear (Ezra), with a throwaway agent.
