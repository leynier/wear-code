# Spec: Wear Code

## Problem

T3 Code agents stall when they ask for an approval or ask a question, and the user does not always have their phone or computer at hand. Phone notifications already reach the watch, but on the watch they can only be read: to respond you have to take out the phone.

## Goal

A Wear OS app that lets you **find out about and unblock agents from your wrist**: see which threads need attention, approve or reject, answer questions, send short instructions, stop, snooze and archive threads, and create a new task by voice. Anything that requires reading code or making decisions with context stays on the phone or computer.

## Constraints

1. **Nothing outside the Wear OS app is modified.** Not the mobile app, not the server, not the contracts, not the relay. The user does not control those pieces.
2. **The watch connects directly to the T3 Code server**, using the same public protocol the official clients use (HTTP for authentication and WebSocket with Effect RPC in JSON). There is no bridge with the mobile app: the Wearable Data Layer only connects apps with the same `applicationId` and the same signing certificate, and the official app is not ours.
3. **Kotlin and Compose for Wear OS.** No Flutter or React Native.
4. **Notifications remain the phone's job.** The watch app does not post its own notifications.
5. **Approvals work the same as on the phone.** No extra confirmation for shell commands or for any other decision.
6. **Performance and battery.** The watch only keeps a socket open while the app is in the foreground and requests as little data from the server as possible.

## User

Someone who already uses T3 Code with their own server (desktop or `t3` on a remote machine) and has a Wear OS watch. They know how to create a pairing link from Settings → Sharing & access.

## Scope

### Features

| ID | Feature | What it does |
|---|---|---|
| F1 | Pair environment | Add a T3 Code server with its address and a pairing code. Supports multiple environments. |
| F2 | Threads that need attention | List grouped by environment with the active threads and their status: approval, question, guest request, working, waiting, error, usage limit, ready. |
| F3 | Minimal thread detail | Title, project, status, the agent's last message as truncated plain text, and the pending request if there is one. |
| F4 | Approvals | Approve, reject and the other options the provider offers for that request, same as the phone. |
| F5 | Answer questions | Pick options for an agent's question or type/dictate free text. |
| F6 | Follow-up message | Send an instruction to a thread by voice, keyboard or quick replies ("Continue", "Yes", "Stop"). |
| F7 | Stop | Stop a thread's running turn. |
| F8 | Snooze | Snooze a thread with presets and undo it. |
| F9 | Archive | Archive a thread and undo it. |
| F10 | New task by voice | Pick a recent project, dictate the task, confirm and launch it with the project's defaults. |
| F11 | Open on phone | Open any thread on the phone (official app if installed, otherwise app.t3.codes). |
| F12 | Tile | Summary: how many threads are waiting for a response and how many are working, with the two most urgent. |
| F13 | Complication | Number of threads waiting for a response from the user (approvals plus questions). |
| F14 | Connection status | Always show whether the data is live, how old it is, or why there is no connection. |

### Out of scope

Diffs, terminal, files, previews and browser, PR review, issues, choosing a model or provider, attachments, server settings, managing access, usage limits, own notifications, T3 Connect (requires Clerk sign-in and a `client_id` that only allows the official apps), workflows, scheduled tasks, and subagents as their own threads (their requests are shown in the parent thread).

## Behavior and acceptance criteria

### F1 Pair environment

1. The user enters the server address (`host`, `host:port` or full URL) and the 12-character code. They can also paste or dictate the full pairing URL (`https://host/pair#token=…`, the app.t3.codes URL with `?host=`, or `t3code://pair?pairingUrl=…`).
2. Before spending the code, the app queries `/.well-known/t3/environment` and rejects the server if the orchestration protocol is not 2.
3. If the server advertises token renewal, the session is bound to a DPoP key stored in the watch's Keystore and renews itself for up to 30 days of inactivity. Otherwise a 30-day bearer token is used, and when it expires the user is asked to pair again.
4. The session requests only `orchestration:read` and `orchestration:operate` and appears in Sharing & access as "Wear Code".
5. A token paired over HTTPS is never sent to an HTTP address.

Acceptance: with a valid code the environment appears in the list in under 10 s; with an expired, used or mistyped code an error is shown that says which of the three cases it is; with a server on another protocol "The server needs another version of this app" is shown without consuming the code.

### F2 List

1. Each environment's visible active threads are shown (no subagents, side chats or workflow steps), sorted by status priority and then by recent activity.
2. Status priority, same as the mobile app: approval > question > guest request > waiting on another thread > working > waiting for the user > usage limit / error > ready.
3. Snoozed threads are hidden while the snooze is in effect, unless they "raise their hand" (approval, new question, guest message or recent failure), same as on the phone.
4. The list updates live while the app is open.

Acceptance: a thread that starts requesting approval on the server appears at the top with the approval label in under 3 s with the app open.

### F3 Detail

Title, project, status, the agent's last message without markdown (at most ~600 characters, with "View on phone" if it is cut), the pending request with its content, and the actions available for the status.

### F4 Approvals

1. The request's prompt or reason is shown, along with the options the server lists for that request (for example accept, accept for this session, reject).
2. One tap sends the decision. No additional confirmation.
3. If the request was already resolved on another device, "Already resolved" is shown and it disappears.
4. A subagent's requests are shown and answered from the parent thread.

Acceptance: approving from the watch makes the agent proceed; on the phone the approval card disappears.

### F5 Questions

For each question its options are shown; if it accepts a free-form answer, voice or keyboard too. If there are several questions they are answered in sequence and sent together. The question can be dismissed.

### F6 Follow-up message

Voice, keyboard or quick replies. If the agent is working, the message is delivered with the server's automatic intent, same as on the phone.

### F7 Stop

A "Stop" button visible only while the thread is working.

### F8 and F9 Snooze and archive

1. Snooze presets: those from the server settings (by default 1 hour, 3 hours, today at 18:00, tomorrow at 9:00 and Monday at 9:00), computed with the watch's local time. Not offered when the server does not allow it (pending approval, guest message or queued turn).
2. After snoozing or archiving, "Undo" is shown for 5 s.
3. Outside that window it is undone from the phone or computer; the watch does not list archived or snoozed threads.

### F10 New task by voice

1. The user picks an environment (if there is more than one) and a project from the recent list.
2. They dictate or type the task and see the text before sending it.
3. The task is created with the project's default model (or the one from settings), the default runtime mode and the project's default workspace mode.
4. Once created, the app opens the new thread's detail.

Acceptance: the thread appears on the phone and on the web with the title generated by the server, and the agent starts working.

### F11 Open on phone

Opens `https://app.t3.codes/threads/<environment>/<thread>` on the paired phone. Shows "Opened on the phone" or an error if the phone is not connected.

### F12 Tile and F13 Complication

1. The Tile shows the counters, up to two urgent threads and the age of the data. Tapping a thread opens its detail; tapping anywhere else opens the list.
2. The Complication shows the number of threads waiting for the user and an icon; empty if it is 0.
3. Both update instantly with the app open, and in the background at least every 30 minutes.

### F14 Connection status

Each environment shows one of: live, connecting, no network, server unreachable, session revoked or expired (with a "Pair again" action), incompatible version. Outside "live" the age of the data is shown.

## Success criteria

1. All features F1–F14 pass their acceptance tests on a Wear OS emulator and on a real watch.
2. From opening the app to seeing the live list: under 3 s with an environment on the same network.
3. With the app closed no socket remains open.
4. No screen depends on data it cannot refresh: it is always visible whether the data is stale.
5. The watch's session can be revoked from Sharing & access and the watch reflects it on the next attempt.

## Non-goals

Parity with the mobile app, working without a phone or Wi-Fi on cellular data as a requirement, supporting servers with a protocol other than 2, and publishing on Play as a requirement of this phase.
