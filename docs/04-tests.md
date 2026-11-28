# Tests: Wear Code

## Levels

| Level | Prefix | Where it runs | What it covers |
|---|---|---|---|
| JVM unit | P-U | `./gradlew :protocol:test :domain:test` | Codec, DPoP, RPC session, list state, domain rules. No Android or network. |
| Android | P-A | Robolectric or instrumented on an emulator | Encrypted storage, Keystore, WorkManager. |
| Compose | P-C | `createComposeRule` on a Wear emulator | Screens with fake data: content, states and actions. |
| Integration | P-I | `:protocol` and `:domain` against a real development server | Protocol and commands end to end. |
| End to end | P-E | Wear emulator and real watch, manual or guided | User flows, Tile, Complication, phone. |
| Performance | P-R | Real watch | Startup, memory, network and battery. |

## Test environment

- **Server:** a T3 Code worktree of its own, with `vp run dev` and a copy (not a link) of `statev2.sqlite`. Never against `~/.t3/userdata`. `Replay (dev)` provider so agents request approvals and ask questions reproducibly at no cost. New pairing codes with `node apps/server/src/bin.ts pair`.
- **Wear emulator:** small round and large round Wear OS images, plus a square one; the host is reachable at `10.0.2.2`.
- **Real watch:** Pixel Watch 5 (Android 17, API 37, 480×480 round screen at 320 dpi), paired with a Pixel 11 (Android 17, API 37) that has the official T3 Code app (`com.t3tools.t3code`), the Pixel Watch app and NetBird. The phone is reachable over ADB through its NetBird IP. Connected to this computer via ADB wireless debugging; for Bluetooth-only tests the app is installed over Wi-Fi, the watch's Wi-Fi is turned off, the test runs, and the results are read after reconnecting.
- **Fixtures:** JSON captured in T0.1, stored per T3 Code commit. Unit tests never open the network.

## Unit (P-U)

| ID | Test | Cases |
|---|---|---|
| P-U1 | Pairing parser | Direct URL with `#token=` and `?token=`; app.t3.codes URL with `host` (the destination is `host`, not app.t3.codes); deep link `t3code://pair?pairingUrl=`; host without a scheme (`https://`); literal IP (`http://`); port; whitespace; lowercase code; invalid inputs. |
| P-U2 | Descriptor | Protocol 2 accepts; absent or 1 rejects without exchanging the code; absent optional capabilities = false. |
| P-U3 | DPoP | Exact header and claims; no `d` in the `jwk`; `htu` without query or fragment; correct `ath`; different `jti` in each proof; `iat` in seconds; DER to `r‖s` with 31-, 32- and 33-byte integers; the signature verifies with the public key. |
| P-U4 | Session | Bearer and DPoP exchange; renewal 60 s before; renewal of an already expired token; 401 → one renewal attempt → revoked state; `invalid_grant` and `invalid_scope` told apart. |
| P-U5 | Socket | `/rpc` ticket with fallback to the old route on 404; URL parameters; `dpop` with the ticket's `ath`; no `frameParts`. |
| P-U6 | RPC codec | All fixtures decode; `Exit` success and failure; `Defect`; unknown fields and types ignored; numeric and string ids. |
| P-U7 | RPC session | Response correlation; ack after each chunk; the stream continues after 8 chunks; `Interrupt` closes; 15 s without frames marks the socket dead; `Ping` every 5 s. |
| P-U8 | Supervisor | Backoff with jitter and cap; reset after 30 s stable; no retries in the background; 426 → incompatible without retries; 401 → session flow. |
| P-U9 | List state | Initial snapshot; thread delta; `thread.removed`; `snapshot-required`; reconnection with `afterSequence`; an old delta does not overwrite a new one. |
| P-U10 | Visibility | Subagents, side chats and workflow steps hidden; archived and deleted hidden; subagent request visible on the parent. |
| P-U11 | Derived status | Every branch of the table in section 4.2 of the design, including `activityRunStatus` over `status`, `usage_limit` and priority among several conditions. Same cases as the `threadListV2` tests in T3 Code. |
| P-U12 | Snooze | Hidden while `snoozedUntil` is in the future; reappears when it expires; reappears on approval, a question newer than `snoozedAt`, a guest message or a recent failure; does not reappear on a question from before the snooze; snoozing blocked with an approval, guest or queued turn. Same cases as `threadSettled.test.ts`. |
| P-U13 | Detail | Approval request with options; multiple questions; request outside the bounded window but present; the agent's last message; stream closed on exit. |
| P-U14 | New task | Recent project order; project or fallback model; `root` or `worktree` mode with branch `t3/<8 hex>`; title from the text; new ids on each send. |
| P-U15 | Summary | Counters by status; two most urgent by priority; age; a down environment does not contribute fresh data. |
| P-U16 | Commands | A new `commandId` per action; retry with the same id; mapping of `EnvironmentAuthorizationError` and validation errors to user messages. |

## Android (P-A)

| ID | Test |
|---|---|
| P-A1 | Tokens are stored encrypted, read after restarting the app, and deleted along with the DPoP key when the environment is removed. |
| P-A2 | The periodic worker opens, updates the summary, closes the socket and finishes in under 30 s; without network it does not run. |

## Compose (P-C)

| ID | Screen | Checks |
|---|---|---|
| P-C1 | Add server | Address and code validation; expired code, protocol and network errors with their text. |
| P-C2 | List | Order and labels by status; header per environment with its connection status; age when not live; empty. |
| P-C3 | Detail | Truncated last message with "View on phone"; actions by status (Stop only while working, Snooze only if allowed). |
| P-C4 | Environments | Pair again on an expired session; remove text that points to Sharing & access. |
| P-C5 | New task | Step by step; confirmation shows text, model and mode. |

## Integration against the server (P-I)

| ID | Flow | Expected result |
|---|---|---|
| P-I1 | Pair with DPoP, open the socket, renew the token and continue with the socket open. | The session appears as "Wear Code" in Sharing & access and the socket is not cut on renewal. |
| P-I2 | Thread with `Replay (dev)` that requests approval → approve from the client; repeat with reject; respond to an approval already resolved from the web. | The agent proceeds or stops; the third returns an error handled as "Already resolved". |
| P-I3 | Thread that asks one or several questions → answer with an option and with free text; dismiss. | The answer reaches the agent; dismissing closes the request. |
| P-I4 | Follow-up message to a stopped thread and to a working one. | The message appears in the thread; the agent processes it. |
| P-I5 | Stop a working thread with and without `threadStop`. | The turn ends as interrupted. |
| P-I6 | Snooze, undo, archive, undo. | The list and the web reflect each change. |
| P-I7 | `launchThread` in a project in `root` mode and in a `worktree` one. | The thread exists, the agent starts and the title is generated. |
| P-I8 | Revoke the session from Sharing & access with the socket open. | The client switches to "Session revoked" without a retry loop. |
| P-I9 | Restart the server with the socket open. | It reconnects, resumes with `afterSequence` and does not duplicate rows. |

## End to end (P-E)

| ID | Flow | Device |
|---|---|---|
| P-E1 | Pair by typing host and code, and by pasting a URL from the phone. | Emulator and real |
| P-E2 | Live list: a thread changes status on the web and the watch reflects it in under 3 s. | Real |
| P-E3 | Crown scrolling, swipe to go back and `TimeText` on every screen; small round screen with no cut-off text. | Emulator and real |
| P-E4 | Approve from the watch and check on the phone that the card disappears. | Real |
| P-E5 | Answer a question by voice. | Real |
| P-E6 | Snooze and undo within the 5 s; archive and undo. | Emulator |
| P-E7 | Open on phone with the official app installed and without it. | Real |
| P-E8 | Tile: counters, tapping a thread opens its detail, age visible. | Emulator and real |
| P-E9 | Complication on a watch face: correct number, empty at 0. | Emulator and real |
| P-E10 | With the app closed, change statuses on the server and check that Tile and Complication update on the next cycle. | Real |
| P-E11 | Create a task by voice and see it on the web. | Real |
| P-E12 | TalkBack and maximum font size in list, detail and approval. | Emulator |

## Performance and battery (P-R)

| ID | Measure | Limit |
|---|---|---|
| P-R1 | Cold start to the list with cached data. | < 1.5 s |
| P-R2 | Start to the live list with an environment on the same network. | < 3 s |
| P-R3 | Memory with 3 environments and 100 active threads. | < 80 MB PSS |
| P-R4 | Open sockets 15 s after leaving the app. | 0 |
| P-R5 | Average duration of the periodic worker. | < 10 s |

## Acceptance checklist

- [ ] F1–F14 meet their criteria in [01-spec.md](01-spec.md).
- [ ] P-U, P-A and P-C green in `./gradlew check`.
- [ ] P-I green against the development server at the recorded T3 Code commit.
- [ ] P-E complete on emulator and real watch, with screenshots.
- [ ] P-R within their limits on a real watch.
- [ ] No token or code in logs (`adb logcat` reviewed during P-E1 to P-E11).
