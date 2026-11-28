# Design: Wear Code

Protocol data comes from T3 Code's code at commit `f22ff0003be`. Cited paths are relative to that repository. Anything marked **(inferred)** was not read in that code and is validated in phase 0 of [03-tasks.md](03-tasks.md).

## 1. Architecture

```
Watch (Wear OS app, Kotlin)
  ├─ UI: Compose for Wear OS (Material 3 for Wear)
  ├─ Tile (ProtoLayout) and Complication (ComplicationDataSourceService)
  ├─ WorkManager: periodic refresh of the Tile and the Complication
  └─ T3 client: HTTP (auth) + WebSocket (Effect RPC JSON)
          │ Wi-Fi, LTE or the phone's Bluetooth proxy
          ▼
Unmodified T3 Code server (orchestration protocol 2)
```

There is no phone app of our own and no Data Layer. The only integration with the phone is opening a link with `RemoteActivityHelper`.

### Gradle modules

| Module | Type | Contents |
|---|---|---|
| `:core` | Pure JVM | Pairing, DPoP, Effect RPC client in JSON, per-environment connection with retries and renewal, and the domain: list state, status derivation, snooze rules, requests, commands, recent projects and new-task defaults. No Android dependencies. |
| `:app` | Android (Wear) | UI, Tile, Complication, WorkManager, storage, Keystore, network, voice, remote opening. |

### Main dependencies

Kotlin with coroutines and Flow, `kotlinx.serialization` (JSON), OkHttp (HTTP and WebSocket), Compose for Wear OS Material 3, `androidx.wear.tiles` + `androidx.wear.protolayout`, `androidx.wear.watchface.complications.datasource`, `androidx.wear.remote.interactions`, `androidx.wear.input` (remote voice and keyboard input), DataStore, WorkManager. No third-party dependency injection: a manual container is enough at this size.

### SDK

`minSdk 30` (Wear OS 3) and whatever `targetSdk` Play requires at publishing time. Round and square screen formats.

## 2. Connection and authentication

### 2.1 Pairing (F1)

1. Normalize the input: direct URL `https://host/pair#token=…` (or `?token=`), app.t3.codes URL with `?host=<server>` (the token is sent to `host`, never to the app.t3.codes origin), deep link `t3code[-channel]://pair?pairingUrl=…`, or host and code separately. Without a scheme: `https://`, except a literal IP, which uses `http://` (`apps/mobile/src/features/connection/pairing.ts:33-48`, `packages/shared/src/remote.ts:148-234`).
2. `GET /.well-known/t3/environment`. Store `environmentId` and check `orchestrationProtocolVersion == 2` (absent means 1). If it does not match, stop without spending the code (`packages/client-runtime/src/connection/onboarding.ts:125-204`).
3. If `capabilities.accessTokenRenewal == true`, create the DPoP key (2.2) and send the proof in the `DPoP` header.
4. `POST /oauth/token`, `application/x-www-form-urlencoded`:
   - `grant_type=urn:ietf:params:oauth:grant-type:token-exchange`
   - `subject_token=<code>`
   - `subject_token_type=urn:t3:params:oauth:token-type:environment-bootstrap`
   - `requested_token_type=urn:ietf:params:oauth:token-type:access_token`
   - `scope=orchestration:read orchestration:operate`
   - `client_label=Wear Code`, `client_device_type=unknown`, `client_os=Android`
5. Response `{access_token, token_type: "Bearer"|"DPoP", expires_in, scope}`. Store the token, type, expiry, `environmentId`, base URL and whether it was paired over HTTPS.

Errors to tell apart: 400 `invalid_grant` (expired, used or wrong code), 400 `invalid_scope` (the link does not grant `orchestration:*`), network, TLS, and an identity different from the expected one.

### 2.2 DPoP

- P-256 key in the Android Keystore (`KeyGenParameterSpec`, `PURPOSE_SIGN`, `SHA256`), non-exportable, StrongBox if available. One key per environment.
- JWS header `{"typ":"dpop+jwt","alg":"ES256","jwk":{"kty":"EC","crv":"P-256","x","y"}}`, without `d`.
- Payload `{htm, htu, jti: UUID, iat: whole seconds, ath?}`. `htu` is the URL without query or fragment. `ath` is base64url(SHA-256(token)).
- The Keystore signs in DER: convert to a 64-byte `r‖s`, padding each integer to 32 bytes.
- `iat` within ±300 s of the server clock and single-use `jti`: a new proof for every request and every socket open.
- References: `packages/client-runtime/src/relay/dpopProof.ts:47-66`, `packages/shared/src/dpop.ts:38-206`.

### 2.3 Renewal

- DPoP session: the token lasts 1 h. Renew 60 s before expiry, or when the app opens if it has already expired, with `POST /oauth/token` and `subject_token=<current token>`, `subject_token_type=urn:ietf:params:oauth:token-type:access_token`, no `scope`, with a DPoP proof without `ath`. Works for up to 30 days since last use (`EnvironmentAuth.ts:95-96`, `SessionStore.ts:980-1007`).
- Bearer session: 30 days without renewal. On expiry, "Pair again" state.
- 401 on any request: one renewal attempt; if it fails, "Session revoked or expired" state.

### 2.4 Socket

1. `POST /api/auth/websocket-ticket/rpc` with `Authorization: <Bearer|DPoP> <token>` (and a proof with `htm=POST`). If it responds 404, retry with `/api/auth/websocket-ticket`. Response `{ticket, expiresAt}`.
2. Open `ws[s]://host/ws?wsTicket=<ticket>&orchestrationProtocol=2&clientSurface=mobile&clientOs=Android&clientDeviceType=unknown`. With DPoP, add `dpop=<proof>` with `htm=GET`, `htu=http[s]://host/ws` and `ath` = hash of the **ticket**.
3. Do not send `frameParts`: that way the server sends each message in a single frame and there is no need to reassemble parts.
4. HTTP 426 on open: "incompatible version" state.

### 2.5 Local security

- Tokens encrypted with a Keystore AES-GCM key and stored in DataStore. No credentials in logs.
- Check the descriptor's `environmentId` before sending credentials to an address other than the paired one. Never downgrade from HTTPS to HTTP.
- Removing an environment deletes its token and its DPoP key. The session cannot be revoked from the watch (it does not have `access:write`); the remove screen says so and points to Sharing & access.

## 3. RPC protocol

Effect RPC with JSON serialization: one JSON object per text frame (`apps/server/src/ws.ts:3903`, `packages/client-runtime/src/rpc/session.ts:267-295`). Message shapes **(inferred; validate in phase 0)**:

| Direction | Message |
|---|---|
| Client → server | `{"_tag":"Request","id":"<id>","tag":"<method>","payload":{…},"headers":[]}` |
| Client → server | `{"_tag":"Ack","requestId":"<id>"}` after each `Chunk` |
| Client → server | `{"_tag":"Interrupt","requestId":"<id>","interruptors":[]}` to close a stream |
| Client → server | `{"_tag":"Ping"}` |
| Server → client | `{"_tag":"Chunk","requestId":"<id>","values":[…]}` |
| Server → client | `{"_tag":"Exit","requestId":"<id>","exit":{"_tag":"Success","value":…}}` or `{"_tag":"Failure","cause":[…]}` |
| Server → client | `{"_tag":"Pong"}` every 20 s, `{"_tag":"Defect",…}` |

Client rules:

1. **Acks are mandatory.** The server lets up to 8 chunks through without an ack and then waits (`apps/server/src/terminal/OutputProtocol.ts:16-139`).
2. **Dead socket** if 15 s pass without any frame (`packages/client-runtime/src/rpc/protocol.ts:9-12`). Send `Ping` every 5 s.
3. **Tolerant decoding.** Ignore unknown fields and skip event or row types we do not know, but still advance the cursor.
4. **A single retry owner** per environment: exponential backoff with jitter, capped at 30 s, which resets only when the connection holds for 30 s. No retries with the app in the background.
5. **Mutations are not retried automatically on reconnect.** Each command carries a UUID `commandId`; resending the same one is safe (the server returns the stored receipt).

## 4. Data

### 4.1 Server configuration

`server.subscribeServerConfig` on connect. The first event is `{type:"snapshot", config}`. It uses `config.environment.environmentId`, `config.environment.capabilities` (`threadStop`, `shellThreadFamilies`, `shellOlderSettled`) and `config.settings` (fallback model, default runtime mode, default workspace mode, snooze presets).

### 4.2 List (F2)

`orchestration.subscribeShell` with `{omitIdleSubagents: true, omitOlderSettled: true, requestCompletionMarker: true}` (each flag only if the corresponding capability is advertised). On reconnect, `afterSequence` = the highest applied sequence, and without `httpSnapshotFallback`.

Events: `synchronized`, `snapshot-required`, `snapshot{…}`, `project.updated/removed`, `thread.updated{sequence, location, thread}`, `thread.removed` (`packages/contracts/src/orchestrationV2.ts:2598-2637`).

**Size.** With real data the list takes about 2 MB uncompressed, 44 % of it in `pullRequests` (see the phase 0 results in [05-decisions.md](05-decisions.md)). Mitigations, in order: negotiate `permessage-deflate` (the server already offers it); store the cursor and the minimal projection on disk to resume with `afterSequence` when reopening the app and in the worker, so that only deltas arrive; and decode the snapshot frame in streaming, skipping `pullRequests` and the other unused fields, so as not to hold 2 MB of text and its JSON tree in memory at the same time.

**Minimal local projection.** When decoding each row, everything is discarded except: `id`, `projectId`, `title`, `status`, `activityRunStatus`, `activeRunId`, `latestRunStopRequested`, `blockedOnThreadWait`, `lastErrorClass`, `pendingRuntimeRequest`, `pendingGuestMessageCount`, `latestVisibleMessage`, `archivedAt`, `snoozedUntil`, `snoozedAt`, `settledAt`, `updatedAt`, `deletedAt`, `lineage`. The server sends the whole row; the savings are in memory and CPU, not network.

**Visibility.** Hide rows whose `lineage` is not listable (subagents, side chats, workflow steps), archived or deleted (`orchestrationV2.ts:203-206`). Subagent rows with a pending request are associated with their parent via `lineage` so their request is shown on it.

**Status** (port of `apps/mobile/src/features/threads/threadListV2.ts:274-311` and `packages/client-runtime/src/state/models.ts:246-341`):

```
runtime = activityRunStatus ?? status
approval  if there is a pending request whose kind is neither user_input nor auth_refresh (its own or a subagent's)
input     if the pending request is user_input (its own or a subagent's)
request   if pendingGuestMessageCount > 0
waiting   if runtime == running and blockedOnThreadWait
working   if runtime ∈ {preparing, queued, starting, running, waiting}
waiting   if runtime == idle
limited   if runtime == failed and lastErrorClass == usage_limit
failed    if runtime == failed
ready     otherwise
```

**Snooze** (port of `packages/client-runtime/src/state/threadSettled.ts:96-167`): hidden while `snoozedUntil` > now and the thread does not "raise its hand" (approval, question newer than `snoozedAt`, guest message or recent failure).

**Order.** By status priority and, within each group, by `updatedAt` descending.

### 4.3 Detail (F3–F5)

- The status and the last message come from the list row (`latestVisibleMessage`).
- Only if there is a pending request, `orchestration.subscribeThread` is opened with `{threadId, acceptBoundedSnapshot: true, requestCompletionMarker: true}` and without `acceptCompactIds`, `acceptDedupedBodies`, `acceptCompactTurnItems` or `acceptDeferredWork`. It is closed with `Interrupt` when leaving the screen.
- From the projection: `runtimeRequests` with `status == "pending"` and their row in `turnItems` by `requestId`:
  - `approval_request`: `requestKind`, `prompt?`, `reason?`, `options?[{decision, label, warning?}]`.
  - `user_input_request`: `questions[{id, header, question, options[{label, description, value?}], multiSelect?, allowCustomAnswer?, required?}]`.
- Risk: the bounded window brings about 77 rows with their content. Measured in phase 0; if it is too much for the Bluetooth proxy, the detail stops opening automatically and is loaded only when the request is tapped.

### 4.4 Commands

All via `orchestration.dispatchCommand` (scope `orchestration:operate`) except the new task. All with a new UUID `commandId`.

| Feature | Payload |
|---|---|
| F4 Approve or reject | `{type:"runtime-request.respond", commandId, threadId, requestId, decision}` with `decision` from the row's `options` |
| F5 Answer | `{type:"runtime-request.respond", commandId, threadId, requestId, answers:{<questionId>: string \| string[]}}` with `value ?? label` or the free text |
| F5 Dismiss | `{type:"thread.user-input.dismiss", commandId, threadId, requestId}` |
| F6 Message | `{type:"message.dispatch", commandId, threadId, messageId:<uuid>, text, attachments:[], createdBy:"user", creationSource:"mobile", deliveryIntent:"auto", dispatchMode:{type:"start_immediately"}}` |
| F7 Stop | `{type:"thread.stop", commandId, threadId}` if `capabilities.threadStop`; otherwise `{type:"run.interrupt", commandId, threadId, runId:<activeRunId>, holdQueue:true}` |
| F8 Snooze / undo | `{type:"thread.snooze", commandId, threadId, snoozedUntil:<ISO>}` / `{type:"thread.unsnooze", commandId, threadId, reason:"user"}` |
| F9 Archive / undo | `{type:"thread.archive", …}` / `{type:"thread.unarchive", …}` |
| F10 New task | `orchestration.launchThread` (see 4.5) |

Source: `packages/client-runtime/src/operations/commands.ts:828-1035`, `packages/contracts/src/orchestrationV2.ts:3316-3849, 4181-4201`.

A subagent's requests are answered with the subagent's `threadId`, not the parent's.

After sending: "sending" state on the button, success when `Exit Success` comes back with `{sequence}`, a visible error with "Retry" (same `commandId`). The real state arrives later through the subscription; nothing is applied optimistically except hiding the tapped button.

### 4.5 New task (F10)

```
{commandId, creationSource:"mobile", threadId:<uuid>, projectId,
 title:<first words of the text>, generateTitle:true,
 modelSelection, runtimeMode, interactionMode:"default",
 workspaceStrategy, initialMessage:{messageId:<uuid>, text, attachments:[]}}
```

- `modelSelection`: `project.defaultModelSelection`, otherwise `settings.fallbackModelSelection`.
- `runtimeMode`: `settings.defaultRuntimeMode`.
- `workspaceStrategy`: if `project.defaultThreadEnvMode` (or the global setting) is `worktree`, `{type:"worktree", baseRef:"HEAD", branch:"t3/<8 hex>"}`; otherwise `{type:"root"}`.
- **Known differences from the phone:** the project's `t3.json` is not read (it would need `filesystem:read`), the last used model is not remembered, and the model is not switched if the provider has hit its usage limit. These are accepted for v1 and documented on the confirmation screen by showing the model and mode that will be used.
- Recent projects: from the list snapshot, sorted by the most recent activity of their non-archived threads, then the project's `updatedAt`, then title (`apps/mobile/src/features/home/homeThreadList.ts:120-180`). Archived ones are excluded.

### 4.6 Open on phone (F11)

`RemoteActivityHelper.startRemoteActivity` with `Intent(ACTION_VIEW, "https://app.t3.codes/threads/<env>/<thread>")` and the `BROWSABLE` category. Each id with `encodeURIComponent` plus escaping of `.!~*'()` (`packages/shared/src/threadLinks.ts:158-169`). If the official app is installed, Android opens it via its verified App Link; otherwise the web opens.

## 5. Lifecycle, network and battery

- **Foreground:** one socket per environment, subscriptions to configuration and the list; detail only while it is on screen.
- **On leaving the app:** `Interrupt` the streams and close the sockets after a 10 s grace period (so as not to reconnect when coming back quickly).
- **Background:** a WorkManager `PeriodicWorkRequest` every 30 min with a network constraint. It opens the socket, receives the list snapshot, computes the counters, closes, and requests an update of the Tile and the Complication. Maximum time 30 s.
- **Network:** whatever network the system provides is used (usually the phone's Bluetooth proxy), which cannot reach LAN addresses. To try a private route, Wi-Fi is requested with `ConnectivityManager.requestNetwork` (at most 6 s) and the process is bound to it while the app is in the foreground; startup does not wait for Wi-Fi.
- **Supported routes:** the recommended route is the server's T3 Connect tunnel hostname with a normal pairing code (S7): it works from any network, without Clerk on the watch, and the session is a normal pairing session (renewable for 30 days with DPoP), not a T3 Connect one (1 h without renewal). Also your own public HTTPS URL and the local network. NetBird or Tailscale IPs through the phone's VPN only if phase 0 confirms it (S3). The T3 Connect flow with Clerk is not implemented. If the server is unlinked and relinked to T3 Connect, the hostname may change **(inferred)** and you have to pair again.
- **Multiple routes per server:** the session stores the paired address and the ones it learns while connected: the T3 Connect tunnel hostname (`GET /api/connect/link-state`, with the `relay:read` scope, which the server drops if the link does not grant it) and the `directEndpoints` from the configuration (LAN and tailnet). On each connection all of them are probed in parallel with `/.well-known/t3/environment`; only one that responds with the same `environmentId` counts. The nearby (private) one wins if it responds; otherwise the first remote one after a 1.5 s grace period. A session paired over HTTPS never uses HTTP, and loopback is never learned. The same token (DPoP included) works on all of them because the server honors the tunnel's `X-Forwarded-Proto`. Sessions paired before this change do not have `relay:read` and must be paired again once.

## 6. Tile and Complication

- **Tile:** ProtoLayout layout with two counters ("Waiting" and "Working"), up to two rows of urgent threads and the age. It reads a summary stored in DataStore (`counts`, `top2`, `updatedAt`, `per-environment status`). It is updated with `TileService.getUpdater(context).requestUpdate(...)` when the summary changes.
- **Complication:** `SHORT_TEXT` and `MONOCHROMATIC_IMAGE` types. Text = number of threads in `approval` or `input`, empty if 0. It is updated with `ComplicationDataSourceUpdateRequester`.
- The summary is recomputed on every list change with the app open and on every worker run.

## 7. Screens

1. **Welcome / no environments:** one-line explanation and "Add server".
2. **Add server:** address field, code field, "Paste pairing URL" option. Input via keyboard, voice or the system's "type on phone".
3. **List:** `TransformingLazyColumn` with a header per environment (name and connection status), rows with status icon, title and project. Bottom "New task" button.
4. **Detail:** status, last message, pending request card, actions (Reply, Stop, Snooze, Archive, Open on phone).
5. **Approval:** prompt/reason and one button per option, with the main one highlighted.
6. **Question:** one screen per question, options as chips, "Reply by voice" if it accepts free text.
7. **Message:** quick replies and "Dictate" / "Type".
8. **Snooze:** presets.
9. **New task:** environment → project → dictation → confirmation (text, model and mode).
10. **Environments:** list with status, "Pair again" and "Remove".

Wear interaction: rotary crown scrolling in all lists, swipe to go back, `TimeText` at the top, buttons of at least 48 dp, no continuous animations.

## 8. Translations

Android resources (`strings.xml`) with English as the base and the same languages as the mobile app: `es`, `zh`, `pt-BR`, `fr`, `de`, `ja`, `ko`, `ru`, `sv` (`apps/mobile/gt.config.json`). Plurals with `plurals`. For v1, English and Spanish complete; the others are translated before publishing.

## 9. Changes from the initial design

Decided during implementation (2026-11-27):

- **Two modules instead of three.** `:protocol` and `:domain` were merged into `:core`; separating them added nothing at this size.
- **The enrichment snapshot does not replace the list.** After the full snapshot, the server sends another `snapshot` with `resolvedRepositoryIdentityRoots`, only projects and `threads: []` (`apps/server/src/ws.ts`, `loadProjectMetadataSnapshot`). Its projects are merged and the threads are kept, as `client-runtime/src/state/shell.ts` does.
- **The list cache carries a version in its file name** (`shell-v2-…`). When resuming with `afterSequence` the server does not resend rows the cache lost, so a badly written cache would not repair itself.
- **Requests are answered inside the thread detail**, without separate approval and question screens: less navigation on the watch. Each option is its own list item so it can be scrolled with the crown.
- **Runtime mode of a new task:** that of the project's most recent thread (the server does not expose the phone's default, which is a local setting there), and if there is none, `full-access`. The confirmation screen lets you change it with one tap.
- **The Complication shows 0** instead of going empty, to keep the shortcut to the app.
- **The list scrolls back to the top when data arrives**, because threads are inserted after the screen is drawn and the urgent ones ended up out of view.

## 9b. List sections and detail with conversation (2026-11-27)

- **Sections**, with the rules of `buildThreadListV2Items` in `apps/mobile/src/features/threads/threadListV2.ts`: Snoozed (`effectiveSnoozed`), Settled (`settledOverride == "settled"`), Pinned (`pinnedAt`), Working/waiting (`isThreadWorking` from `client-runtime/state/threadInbox.ts`) and Ready (the rest). The watch also pulls "Needs you" (approval, question or guest) to the top. Each section collapses; the state is stored on the watch, and Snoozed and Settled start collapsed, like T3 Code's shelves. Long sections show 15 rows and "Show more". Old settled threads that the server omits (`omitOlderSettled`) are only counted.
- **Detail**: it reads like a chat, top to bottom: title and status at the top, the conversation in chronological order, the pending requests and the Reply + Stop/Continue row at the end. It opens at the bottom and stays pinned to the bottom while entries arrive; if the user scrolls up, it keeps their place and an arrow appears to go back to the latest. The bounded `subscribeThread` snapshot brings the recent window (about 10 user turns) with `historyCursor`/`hasMoreHistory`; "Load earlier" first shows what is already in the window (12 blocks at a time) and then requests pages with `GET /api/orchestration/threads/:id/history?cursor=…` (header `x-t3-orchestration-protocol: 2`, scope `orchestration:read`), skipping pages with nothing visible. Old pages are stored separately and merged by id with the window, which is re-read when the row changes (at most every 3 s).
- **Alignment and sizes**: screen and page titles, standalone action buttons (Send, Retry, Load earlier…), notices and empty states are centered. List rows with a title and subtitle (threads and their status, servers, projects, models, settings with a value, menu options, questions, snooze) and message text are left-aligned. Secondary controls inside a thread (Reply, Stop/Continue, Load earlier, Show more) are compact pills, not full-width buttons.
- **Old resolved threads**: the list is requested with `omitOlderSettled`; when the Resolved page is opened they are read with `orchestration.getOlderSettledThreads` (50 per page, cursor `settledAt` + id) and added to the shelf; "Show more" requests the next one. On reconnecting with a new snapshot they are requested again.
- **Home**: horizontal pages like the desktop shelves, in their order: Active (pinned and then the rest that is neither working nor stored away; whatever is waiting for the user goes first and in amber), Working, Snoozed and Resolved. Empty pages are not shown; the header is the page name between arrows (with the connection dot and Settings on the sides), and the pager dots at the bottom give the position.
- **Messages**: custom Markdown (paragraphs, headings, nested lists, code, quotes, flattened tables, inline bold/italic/code) without truncation; a long response is one item per block so the crown scrolls smoothly. Text size is an app-wide setting (Small by default ×0.85, Medium ×0.95, Large ×1.08 over the Wear scale), applied by the theme.
- **Widgets**: tiles "Agents" (counters), "Needs you" (up to 3 threads, each one opens its own) and "Quick actions" (new thread and voice reply to the most urgent one); complications "Agents waiting", "Agents working" (short text or range), "Most urgent thread" (long/short text, opens the thread) and "New thread". All of them read the stored summary and open the app via extras (`route`, `environmentId`, `threadId`).
- **Composer (reply and new thread)**: a chip shows model, reasoning and access; it opens settings with provider/model, each model option (`capabilities.optionDescriptors`: selects such as effort and switches such as Fast) and the access mode. Providers come from `config.providers` as on mobile (installed, not signed out, enabled for the project, without legacy or hidden models). When an option changes, all of them are sent with their current value; a new model starts with its defaults; `fastMode:false` is added if the model has it and nobody chose it. When replying, before the `message.dispatch` go `thread.model-selection.set` (same instance) or `provider.switch` (another instance, only if `Handoff.supported`, the port of `threadSupportsProviderHandoff`) and `thread.runtime-mode.set` if access changed. If the thread does not support handoff right now, the list only offers models from its provider.
- **Voice**: the watch records 16 kHz mono PCM (max. 5 min) and the server transcribes: its local model if `/api/voice/status` is ready, otherwise OpenAI or xAI with the key stored on the server (`/api/voice/cloud/keys`). The body is `u32le(length) + JSON options + Float32LE PCM`. Then `/api/voice/post-process` cleans up the text with the server's text model (if it fails, the raw text remains). The user reviews the text before sending it or using it as a task.
- **Thread detail**: under the title, a full-width "Reply" and, to its right, Stop while it is working or Continue (▶) when the last run was stopped or hit the usage limit (`deriveResumableRunId`; sends `message.dispatch` with `manualContinuationOfRunId`). Then the conversation. Consecutive tool calls are grouped into one row, like the "Hide all" mode of `toolCallVisibility` in T3 Code; Settings → Display lets you show them all.
- **Long press on the list**: thread menu with Mark as done (take it out of Settled or Snoozed), Settle, Snooze or Unsnooze, Pin, Rename and Regenerate title (`thread.metadata.update`), Open on phone, Archive and Delete. Archive and Delete ask for confirmation.
- **New task**: "No project" always at the top when the server has `scratchWorkspaceRoot`; on launch the internal project is requested with `projects.ensureScratch`. The project list is filtered by text (case- and accent-insensitive) and hides that internal project.

## 10. Phone companion app

- `:mobile` module, same `applicationId` and signature as `:app` in each variant; without that the Data Layer does not connect the apps.
- The watch declares the `wearcode_pairing` capability; the phone uses it to know which watches have the app.
- The phone scans with CameraX and the ML Kit QR model bundled in the app (it asks for camera permission the first time). The Google Play services scanner was ruled out: it depends on downloading a module, and on a phone without DNS it failed without opening anything. It validates the link with `PairingInput` and sends it via `MessageClient` to `/wearcode/pair`. The watch (`PhonePairingService`) redeems it with the same flow as manual pairing and replies on `/wearcode/pair-result` (`core/sync/WearSync.kt`).
- The phone never redeems the code or sees the token: the DPoP key is created in the watch's Keystore.
- It also accepts a link shared from another app (`ACTION_SEND`) or pasted by hand.

## 11. Compatibility

- Orchestration protocol 2 only. A 426 or a descriptor with another version shows "incompatible version" without deleting the environment.
- Optional capabilities (`threadStop`, `shellThreadFamilies`, `shellOlderSettled`, `accessTokenRenewal`) are always checked before use.
- Our own schemas are written by hand from `packages/contracts`. Each test fixture states the T3 Code commit it comes from, so you know what to review when the protocol changes.
