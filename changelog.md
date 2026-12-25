# Changelog

All notable changes to this project are documented here. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

### Fixed

- A failed read of the saved servers no longer erases the other paired servers.

## [0.2.0] - 2026-11-28

### Added

- Server voice with cleanup in every text field where it helps: project search, thread rename and typed answers to an agent's question, next to the system's own dictation. Each field sends its own cleanup instructions and your project and branch names as known words.
- "Open on phone" on every pending request, for questions that need a bigger screen.
- Loading screens with the Wear Code mark and a short label of what is loading.

### Fixed

- Questions that do not forbid a typed answer now offer one, as on the phone and desktop.
- Spoken project names match their written spelling ("wear code" finds "wear-code").
- The welcome screen no longer flashes for a frame on launch.

## [0.1.0] - 2026-11-28

First public release.

### Added

- Thread shelves (Active, Working, Snoozed, Settled) as horizontal pages, with older settled threads paged in from the server.
- Chat-style thread view with Markdown, grouped tool calls, older history, subagents and tappable links.
- Approvals, questions, replies (steer, queue or restart), stop, continue, model and provider changes, voice recording with server transcription and cleanup.
- New threads with machine, project, provider, model, reasoning and access pickers.
- Long-press menu: pin, settle, snooze (presets or date and time), rename, regenerate title, archive, delete.
- Tiles (agents, needs you, quick actions) and complications (waiting, working, most urgent thread, new thread).
- Route selection across LAN, tailnet and T3 Connect addresses.
- Phone companion that pairs the watch from T3 Code's pairing QR.
- English plus 9 more languages.
