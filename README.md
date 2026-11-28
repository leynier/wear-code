<div align="center">

<img src="docs/media/icon.png" width="96" alt="Wear Code icon" />

# Wear Code

**Your coding agents, on your wrist.** An unofficial Wear OS client for [T3 Code](https://github.com/pingdotgg/t3code).

[![CI](https://github.com/leynier/wear-code/actions/workflows/ci.yml/badge.svg)](https://github.com/leynier/wear-code/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Wear OS](https://img.shields.io/badge/Wear%20OS-5%2B-4285F4)

</div>

> [!IMPORTANT]
> **Wear Code is an unofficial, personal project.** It is not affiliated with, endorsed by, or maintained by T3 Tools, Inc. (the makers of T3 Code) or by Google. "T3 Code" is a trademark of T3 Tools, Inc. and is used here only to say which server this app talks to.
>
> I built it for my own use until the T3 Code team ships an official Wear OS app. If they want any of this code, ideas or help for an official version, I would be happy to collaborate.

## What it does

Wear Code connects the watch straight to your T3 Code server, using the same public protocol as the official clients, so you can see what your agents are doing and unblock them without taking out your phone.

- **Thread list as shelves** you swipe through: Active, Working, Snoozed and Settled, with what needs you first.
- **Read threads like a chat**: Markdown rendering, grouped tool calls, older history on demand, links you can open on the phone or in a watch browser.
- **Unblock agents**: approve or decline requests, answer questions, reply, stop or continue a run, and choose whether a reply **steers**, **queues** or **restarts** a running turn.
- **Voice**: record on the watch; your server transcribes (its local model or the cloud key it holds) and tidies the text before you send it.
- **Start threads**: pick the machine, project, provider, model, reasoning effort and access mode, then dictate or record the first message.
- **Change model mid-thread**, including a provider handoff when the thread allows it.
- **Triage** from a long press: pin, settle, snooze (presets or a date and time), rename, regenerate title, archive, delete.
- **Subagents**: see a thread's subagents and stop them one by one.
- **Tiles and complications**: who needs you, quick actions (new thread, voice reply), agents working, the most urgent thread, a new-thread shortcut.
- **Works away from home**: the watch learns your server's other addresses (LAN, tailnet and the T3 Connect tunnel) and picks the one that answers.
- A **phone companion** pairs the watch by scanning T3 Code's pairing QR.

## Requirements

- A T3 Code server you can reach from the watch (LAN, a tailnet the watch can use, or T3 Connect).
- A Wear OS 5+ watch (developed on a Pixel Watch 5) and an Android phone paired to it.
- To build: JDK 17 and an Android SDK with `platforms;android-37.2`.

## Install

Wear Code is not on the Play Store. Build it and install it over wireless debugging:

```sh
./gradlew :app:assembleRelease :mobile:assembleRelease
adb -s <watch-serial> install -r app/build/outputs/apk/release/app-release.apk
adb -s <phone-serial> install -r mobile/build/outputs/apk/release/mobile-release.apk
```

The watch and phone apps must share the same `applicationId` and signing key, or the Wearable Data Layer will not connect them. The release build is signed with your local debug key; it is meant for personal use.

A side-by-side development variant ("Wear Code Dev", `dev.leynier.wearcode.dev`) builds with `assembleDebug`.

## Pair a server

1. In T3 Code, open **Settings → Sharing & access** and create a pairing link.
2. On the phone, open **Wear Code** and scan the QR code (or paste the link). The phone only relays the link: the watch redeems the code itself, so its DPoP key and session never leave the watch.
3. Without the phone, the watch can pair on its own from **Settings → Add server** with the server address and the 12-character code.

The watch asks for `orchestration:read`, `orchestration:operate` and `relay:read` (to learn the T3 Connect address), and shows up as "Wear Code" in Sharing & access, where you can revoke it.

## How it works

| Module | What it is |
|---|---|
| [`core`](core) | Pure JVM: pairing, DPoP, the Effect RPC client over WebSocket, the environment connection with route selection, and the domain (thread shelves, requests, commands, model catalog, Markdown, voice). Tested without Android. |
| [`app`](app) | The Wear OS app: Compose for Wear OS UI, Keystore-backed keys and storage, tiles, complications and background refresh. |
| [`mobile`](mobile) | The phone companion: scans the pairing QR and hands the link to the watch over the Data Layer. |

Design notes (in Spanish) live in [docs/](docs/README.md). [AGENTS.md](AGENTS.md) is the guide for coding agents and contributors.

## Develop

```sh
./gradlew :core:test :app:testDebugUnitTest      # unit tests
./gradlew :app:lintDebug                         # lint
./gradlew :app:assembleDebug :mobile:assembleDebug
```

Integration tests run against a T3 Code dev server and its free Replay provider, never a paid model:

```sh
# In a T3 Code checkout: vp run dev:server, then mint a code
node apps/server/src/bin.ts pair --base-dir .t3 --scope orchestration:read --scope orchestration:operate
WEARCODE_IT_URL=http://127.0.0.1:<port> WEARCODE_IT_CODES=/path/to/file-with-a-code ./gradlew :core:test --tests '*IntegrationTest*'
```

## Contributing

Issues and pull requests are welcome; see [CONTRIBUTING.md](CONTRIBUTING.md). Please report security problems privately as described in [SECURITY.md](SECURITY.md).

## License

[MIT](LICENSE) © Leynier Gutiérrez González. The MIT license covers this repository's source code only. T3 Code and its brand belong to T3 Tools, Inc.; Wear OS is a trademark of Google LLC.
