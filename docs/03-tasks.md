# Tasks: Wear Code

## Status (2026-11-27)

Implemented and tested in this first iteration: phases 1 to 6 functionally complete, plus parts of 0 and 7. Details in [05-decisions.md](05-decisions.md#implementation-results).

| Phase | Status |
|---|---|
| 0 | T0.1 partial (message format confirmed with real traffic); T0.2 done; T0.3 partial (tunnel and localhost tested; NetBird and Bluetooth untested); T0.4 partial (uncompressed size measured); T0.5 done (DPoP accepted and renewed against a real server, with a JCA key; with the Keystore it works on the real watch). |
| 1 | Done. |
| 2 | Done. |
| 3 | Done. Visual review with large text and a small screen is missing. |
| 4 | Done. |
| 5 | Tile and worker done; Complication compiled but not verified on a watch face. |
| 6 | Done. |
| 7 | Translations into T3 Code's 10 languages (en, es, zh, pt-BR, fr, de, ja, ko, ru, sv) on watch and phone; accessibility and battery measurements pending. |
| 8 | Pending decisions D1–D3. |

Original total estimate: **7–9 weeks for one person**. Each task is finished when it meets its definition of done and the tests it cites from [04-tests.md](04-tests.md) pass. Phases 1 to 4 can overlap once phase 0 is closed.

## Phase 0: validate the assumptions (3–4 days)

Blocks everything else. If a result contradicts [02-design.md](02-design.md), the design is corrected before continuing.

| ID | Task | Done when |
|---|---|---|
| T0.1 | Bring up an isolated T3 Code development server (its own worktree, copied database, `Replay (dev)` provider) and capture the real socket traffic of the web app: pairing, `subscribeServerConfig`, `subscribeShell`, `subscribeThread`, `dispatchCommand`, `launchThread`, ping, ack and interrupt. | There are real JSON fixtures in `protocol/src/test/resources/fixtures/<commit>/` and the message shapes in section 3 of the design are confirmed or corrected. |
| T0.2 | Minimal prototype on the Wear emulator: pair with bearer, open the socket and receive the list snapshot. | The emulator shows the number of active threads. |
| T0.3 | Network from a real watch: reach the server via a public HTTPS URL, via a local network IP, via a NetBird IP with NetBird active on the phone (S3) and via the T3 Connect tunnel hostname with a normal code (S7), with the watch on Bluetooth only and then with Wi-Fi. | Results table in `05-decisions.md` and the network design (section 5) adjusted. |
| T0.4 | Uncompressed list size already measured (2 MB, 44 % `pullRequests`). Remaining: real bytes with `permessage-deflate` through the tunnel and with OkHttp, events per hour to know whether resuming with `afterSequence` avoids the snapshot, size of a thread's bounded window and download time over Bluetooth. | Figures recorded; decided whether the detail opens automatically or on tap. |
| T0.5 | DPoP signature with the watch's Keystore (DER to `r‖s`) accepted by the server on `/oauth/token`, on the ticket and on the socket. | A DPoP session is created, opens the socket and renews. |

## Phase 1: protocol and authentication (1.5–2 weeks)

| ID | Task | Done when |
|---|---|---|
| T1.1 | Gradle project with `:protocol`, `:domain` and `:app`, pinned Kotlin and AGP versions, ktlint or detekt, and local CI (`./gradlew check`). | `./gradlew check` passes cleanly. |
| T1.2 | Pairing input parser (direct URL, app.t3.codes URL, deep link, host and code). | P-U1 tests green. |
| T1.3 | Descriptor client and protocol check. | P-U2 tests. |
| T1.4 | DPoP: proof construction, DER to `r‖s` conversion, `ath`, signer interface with a JCA implementation (tests) and Keystore (app). | P-U3 tests; the development server accepts the proofs (P-I1). |
| T1.5 | Token exchange, renewal and session states (valid, renewing, expired, revoked). | P-U4 and P-I1 tests. |
| T1.6 | Socket ticket with fallback to the old route, and socket URL with its parameters. | P-U5 tests. |
| T1.7 | Effect RPC codec: requests, chunks, acks, exits, failures, interrupts, ping and pong, with tolerant decoding. | P-U6 tests with the T0.1 fixtures. |
| T1.8 | RPC session: correlation by id, streams with ack, 15 s timeout, ping every 5 s, clean close. | P-U7 tests with a fake socket. |
| T1.9 | Per-environment connection supervisor: backoff with jitter, reset after 30 s stable, no retries in the background, reaction to 401 and 426. | P-U8 tests. |
| T1.10 | Encrypted storage of environments and tokens (DataStore + Keystore AES-GCM) and deletion when an environment is removed. | P-A1 tests. |

## Phase 2: data and domain (1 week)

| ID | Task | Done when |
|---|---|---|
| T2.1 | Minimal schemas for server configuration, list events and thread row (with the local projection from section 4.2). | They decode all T0.1 fixtures. |
| T2.2 | List state: snapshot, deltas, sequence cursor, `snapshot-required`, reconnection with `afterSequence`. | P-U9 tests. |
| T2.3 | Visibility by `lineage`, association of subagent requests with the parent. | P-U10 tests. |
| T2.4 | Status derivation and list order. | P-U11 tests with the same case tables as `threadListV2` in T3 Code. |
| T2.5 | Snooze rules ("raise the hand") and when snoozing is allowed. | P-U12 tests with the cases from T3 Code's `threadSettled.test.ts`. |
| T2.6 | Detail: bounded subscription, extraction of pending requests and last message, close on exit. | P-U13 tests. |
| T2.7 | Recent projects and new-task defaults. | P-U14 tests. |
| T2.8 | Summary for Tile and Complication (counters, two most urgent, age, per-environment status). | P-U15 tests. |

## Phase 3: interface (1–1.5 weeks)

| ID | Task | Done when |
|---|---|---|
| T3.1 | Theme, typography, status icons and base components (thread row, environment header, connection banner). | Screenshots on small and large round screens reviewed. |
| T3.2 | Welcome and add server (F1) with keyboard, voice and typing from the phone. | P-C1 and P-E1. |
| T3.3 | List (F2, F14). | P-C2 and P-E2. |
| T3.4 | Detail (F3) with last message without markdown. | P-C3. |
| T3.5 | Environments screen: status, pair again and remove. | P-C4. |
| T3.6 | Navigation with swipe to go back, crown scrolling and `TimeText` on every screen. | P-E3. |

## Phase 4: actions (1 week)

| ID | Task | Done when |
|---|---|---|
| T4.1 | Command executor with `commandId`, sending/success/error states and retry with the same id. | P-U16 tests. |
| T4.2 | Approvals (F4) with the server's options and "Already resolved". | P-I2 and P-E4. |
| T4.3 | Questions (F5), several questions in sequence, free text and dismiss. | P-I3 and P-E5. |
| T4.4 | Follow-up message (F6) with quick replies, voice and keyboard. | P-I4. |
| T4.5 | Stop (F7) with `thread.stop` or `run.interrupt` depending on capability. | P-I5. |
| T4.6 | Snooze (F8) and archive (F9) with a 5 s "Undo". | P-I6 and P-E6. |
| T4.7 | Open on phone (F11). | P-E7 on a real watch. |

## Phase 5: Tile and Complication (4–5 days)

| ID | Task | Done when |
|---|---|---|
| T5.1 | Tile (F12) with ProtoLayout, actions to the list and the detail. | P-E8. |
| T5.2 | Complication (F13). | P-E9. |
| T5.3 | 30-min periodic worker with a 30 s limit and update of both. | P-A2 and P-E10. |

## Phase 6: new task by voice (3–4 days)

| ID | Task | Done when |
|---|---|---|
| T6.1 | Environment → project → dictation → confirmation flow (F10). | P-C5. |
| T6.2 | `launchThread` with defaults and opening the new thread's detail. | P-I7 and P-E11. |

## Phase 7: finishing (1 week)

| ID | Task | Done when |
|---|---|---|
| T7.1 | Translations: English and Spanish complete; other languages with reviewed machine translation. | No untranslated strings in `es` and `en`; resource lint clean. |
| T7.2 | Accessibility: content descriptions, touch target sizes, system large text. | P-E12. |
| T7.3 | Performance and battery: startup, memory, sockets closed on exit, worker duration. | P-R1 to P-R5 within their limits. |
| T7.4 | Full acceptance run on emulator and real watch. | [04-tests.md](04-tests.md#acceptance-checklist) checklist complete. |

## Phase 8: prepare for publishing (2–3 days, depends on user decisions)

| ID | Task | Done when |
|---|---|---|
| T8.1 | Final `applicationId`, name and icon. | Decisions D1 and D2 in [05-decisions.md](05-decisions.md) closed. |
| T8.2 | Release signing and AAB. | Signed AAB installable on the watch. |
| T8.3 | Play listing for Wear OS (screenshots, description, privacy policy). | Decision D3 closed. |

## Recommended order

1. Phase 0 complete.
2. Phases 1 and 2 in parallel with fixtures (the domain does not need the network).
3. Phase 3 on top of the domain with fake data.
4. Phases 4, 5 and 6.
5. Phases 7 and 8.
