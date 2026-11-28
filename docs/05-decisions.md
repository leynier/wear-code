# Decisions and assumptions: Wear Code

## Decisions made

| ID | Decision | Why |
|---|---|---|
| A1 | Standalone app that talks directly to the server. | The mobile app cannot be touched, and the Wearable Data Layer only connects apps with the same `applicationId` and the same signature, so it would not work with the official app either. |
| A2 | Kotlin and Compose for Wear OS. | Tile, Complication, Keystore and WorkManager are native anyway; Compose for Wear OS is the official path and does not load an extra engine on the watch. |
| A3 | Notifications only from the phone. | User's decision. The watch does not request notification permission. |
| A4 | Approvals without extra confirmation. | User's decision: same as the phone. |
| A5 | Scopes `orchestration:read` and `orchestration:operate` only. | It is the minimum to read and act. It gives no access to files, terminal, settings or access management. |
| A6 | DPoP when the server advertises `accessTokenRenewal`; bearer otherwise. | DPoP allows renewable 30-day sessions bound to a watch key; bearer is the fallback the mobile app also uses. |
| A7 | No T3 Connect. | It requires Clerk sign-in and a `client_id` reserved for the official apps. |
| A8 | Socket only in the foreground; background refresh every 30 min. | Battery. Immediate alerts already come from the phone. |
| A9 | Do not read `t3.json` for new tasks. | It would require `filesystem:read`. The confirmation screen shows model and mode so the difference is visible. |
| A10 | No `frameParts`, no compact IDs and no deduplicated bodies. | Less logic to port; the network cost is measured in phase 0. |
| A11 | Use `creationSource: "mobile"` and `clientSurface=mobile`. | The server only accepts a closed set of values; they are used for analytics and do not change permissions. The session is distinguished by the "Wear Code" label. |

## Assumptions to validate in phase 0

| ID | Assumption | If it turns out false |
|---|---|---|
| S1 | The Effect RPC message shapes in section 3 of the design match those of the Effect version pinned in T3 Code. | The codec is corrected with the real fixtures; nothing else changes. |
| S2 | The watch reaches the server through the phone's Bluetooth proxy, at least via a public HTTPS URL. | Request Wi-Fi with `requestNetwork` while the app is open. |
| S3 | Through the Bluetooth proxy, the watch's traffic goes out through the phone's VPN (NetBird or Tailscale) and reaches that network's private IPs. Wear OS has no VPN service, NetBird has no official client for the watch, and this behavior is not documented. Even if it works, it only holds while the watch is connected to the phone over Bluetooth. | Use S7 or your own public URL (reverse proxy on a VPN node or Cloudflare Tunnel with your own domain). |
| S7 | The server's T3 Connect tunnel hostname accepts a normal pairing code, without Clerk. **Verified in code:** the tunnel exposes the server's whole origin and the official clients talk to it directly over HTTP and WebSocket (`docs/internals/06_t3-connect.md`); `POST /oauth/token` does not check the host (`apps/server/src/auth/http.ts`, `EnvironmentAuth.ts:1143-1207`); T3 Connect device approval only affects T3 Connect credentials, not pairing links; and Settings already shows `https://<tunnel>/mcp` for external MCP clients (`apps/web/src/cloud/t3ConnectState.ts:39-58`). **Tested on 2026-11-27 against a real tunnel** (see the phase 0 results). | Drop that route and use your own public URL. |
| S4 | The list snapshot and a thread's bounded window download in under 3 s over Bluetooth. | Open the detail only when the request is tapped; if the list does not fit either, show progress and rely more on the cache. |
| S5 | Keystore signatures converted to `r‖s` are accepted (including high-S ones). | Normalize to low S before sending. |
| S6 | A TLS proxy in front of the server preserves `Host` and sends `X-Forwarded-Proto`. | For those servers, use bearer instead of DPoP. |

| A13 | **Phone companion app (2026-11-27).** Pairing by typing on the watch was awkward. "Wear Code" for the phone scans the Sharing & access QR code and passes the link to the watch over the Wearable Data Layer; the watch redeems the code. It is our own app (the official one is not touched), with the same `applicationId` and signature as the watch app, which is what the Data Layer requires. On this point it replaces A1, which ruled out a phone app. Both apps are now called "Wear Code" ("Wear Code Dev" in development). | Verified: the phone found the watch and sent it the link, the watch paired and replied "Emparejado con home-server" (Paired with home-server). |
| A14 | **Local network on Android 17 (2026-11-27).** Pairing with a "Local network" QR code failed with a timeout even though the watch was on the same Wi-Fi: Android 17 drops LAN connections from apps without the `ACCESS_LOCAL_NETWORK` runtime permission ("Nearby devices" group). The app requests it on open; if a local network link arrives from the phone without the permission, the phone explains it. In addition, for servers on private addresses the app requests Wi-Fi from Wear OS (the Bluetooth proxy does not reach the LAN). | Cause confirmed with the real error (`failed to connect to /192.168.1.50 (port 3773) from /192.168.1.89`) and the permission state on the watch; pairing with the permission granted is still to be tested. |
| A12 | Merged enrichment snapshot, versioned cache, requests inside the detail, new-task mode from the most recent thread, and Complication with 0. | See section 9 of [02-design.md](02-design.md). |

## Decisions pending from the user

None of them block phases 0 to 7. The indicated default is used until the user decides.

| ID | Question | Default |
|---|---|---|
| D1 | **Decided (2026-11-27):** it is called "Wear Code". Two apps installable side by side: `dev.leynier.wearcode` ("Wear Code", release build, daily use) and `dev.leynier.wearcode.dev` ("Wear Code Dev", debug build, development). It does not use "T3 Code" as a product name: that is a trademark of T3 Tools (`TRADEMARK.md`). | — |
| D2 | **Decided:** its own icon (a watch bezel with its crown around `</>`), with no T3 Code logos or icons; dark background in "Wear Code" and a green development background in "Wear Code Dev". | — |
| D3 | **Decided:** not published on Play for now; personal use, installed via ADB. The release is signed with this machine's debug key. | — |
| D4 | Where does the code live? | This directory (`~/Projects/personal/t3code-wear`) as a standalone repository. |
| D5 | Languages for the first version. | English and Spanish complete; the rest before publishing. |
| D6 | Request `filesystem:read` to read `t3.json` and create tasks exactly like the phone? | No. |

## Risks

1. **Protocol changes.** A server with orchestration protocol 3 locks the watch out until it is updated. Mitigation: a clear "incompatible version" notice and per-commit fixtures to port quickly.
2. **Hand-copied schemas.** There is no Kotlin generator for the Effect Schema contracts. Mitigation: minimal projection, tolerant decoding and integration tests against the real server.
3. **Pairing on a watch is awkward.** 12-character codes that expire in 5 minutes. Mitigation: accept the full URL pasted from the phone with the system's remote input.
4. **Heavy detail data over Bluetooth.** See S4.
5. **Battery.** Mitigation: socket only in the foreground and a time-limited worker; measured in P-R.

## Phase 0 results

### 2026-11-27: route through the T3 Connect tunnel (S7), from a PC with Node 22

Server `0.1.14-nightly.20261127.5345`, orchestration protocol 2, capabilities `accessTokenRenewal`, `threadStop` and `threadSnooze` advertised.

1. `GET /.well-known/t3/environment` through the tunnel responds without authentication.
2. `POST /oauth/token` with a normal pairing code and `scope=orchestration:read orchestration:operate` returns a 30-day bearer token with exactly those two scopes (299 ms).
3. `POST /api/auth/websocket-ticket/rpc` returns the ticket (392 ms).
4. `wss://<tunnel>/ws?wsTicket=…&orchestrationProtocol=2` opens the socket (587 ms).
5. A `Request` to `orchestration.subscribeShell` with the JSON format from section 3 of the design receives `Chunk`s and the server sends `Pong`: the inferred message format is correct for requests, chunks, acks and pong (part of S1).
6. **Size:** the list snapshot with `omitIdleSubagents` and `omitOlderSettled` weighed about **2 MB** in 6 chunks and took about 4 s over a home connection. Over Bluetooth it would be much slower: S4 is high risk and T0.4 must measure which fields account for that size.
7. Events do not carry the discriminator in `type`; T0.1 must capture the real field name.

### 2026-11-27: what the list is made of (T0.4, first part)

Measured on the already decompressed JSON; the real size on the network was not measured.

- Total: 1975 KB. Main snapshot 1862 KB, a second enrichment snapshot with `resolvedRepositoryIdentityRoots` of 108 KB, the synchronization marker and a single-thread delta of 5.5 KB.
- `threads`: 1758 KB in **390 rows** (300 `completed`, 73 `idle`, 9 `interrupted`, 4 `failed`, 4 `running`). With `omitOlderSettled` all unsettled threads still come through. Median 2.6 KB per thread, p90 3.4 KB and a maximum of 371 KB.
- **`pullRequests` is 44 % of the threads (779 KB in 712 objects)**, mostly `pullRequests[].snapshot` (424 KB) and `pullRequests[].endedWatch` (213 KB). A single thread with many linked PRs weighs 371 KB.
- The rest is spread over many small fields (ids, `lineage`, `modelSelection`, `forkedFrom`, timestamps), none above 5 %.
- `projects`: 103 KB in 77 rows; the heaviest are `trackedFolders` (38 KB) and `repositoryIdentity` (25 KB).
- If only the fields the watch uses arrived (section 4.2 of the design), the list would take **310 KB**. The server does not allow choosing fields, so that saving only shows in memory, not on the network.
- The server has `permessage-deflate` compression enabled on the WebSocket (`apps/server/src/server.ts:409-413`) and compresses HTTP responses (`apps/server/src/http.ts:294`), including `GET /api/orchestration/shell`. The real compressed bytes through the tunnel are still to be measured, as is whether OkHttp negotiates that compression.
- Resuming with `afterSequence` avoids the snapshot if at most 1000 events and less than 8 MB of data have occurred since the cursor (`apps/server/src/orchestration-v2/ShellStream.ts:44-79`). How many events the server generates per hour is still to be measured.

Not tested yet: DPoP through the tunnel (the official apps use it, so it is expected to work), a real watch and the contents of the chunks.

## Implementation results

### 2026-11-27: first iteration complete

**Automated tests** (`./gradlew :core:test :app:testDebugUnitTest`): 36 tests, 0 failures. Another 3 (integration, list diagnostics and demo cleanup) only run with a development server and environment variables.

**Integration against a real T3 Code development server** (`IntegrationTest`, Replay provider, no paid models), in 2.9 s: pair with DPoP, renew the token, open the socket, synchronize the list, create threads (`orchestration.launchThread`), read an approval from the thread's bounded snapshot and approve it, answer a question with its option, send a message, snooze and undo, and archive and undo.

**On the Wear OS 37 emulator (large round)**, with the real app against that server: pair by typing address and code, live list, answer a question, create a task by voice/keyboard with "Ask first" mode and approve its command, stop a working thread, reply with a quick message, snooze and undo, Tile with counters and opening the thread from the Tile. The minified release build (4.9 MB) starts and syncs.

**On the real Pixel Watch 5:** pair with DPoP in the Keystore, live list and "Open on phone", which brought the official T3 Code app to the foreground on the Pixel 11. Tap automation on the real watch is unreliable because the watch enters low-power mode when it is not on the wrist; the first tap only wakes it.

**Bugs found and fixed while testing:** the enrichment snapshot emptied the list; a cache saved with that bug prevented recovery on resume; the list stayed scrolled to the bottom; the question was a single item that could not be scrolled with the crown.

**Not verified:** the Complication on a watch face (the emulator only has declarative watch faces and the debugging tool does not support them); DPoP through the T3 Connect tunnel; the NetBird/Bluetooth route (S3); the compressed size of the list (S4); battery and performance (P-R); TalkBack and large text.
