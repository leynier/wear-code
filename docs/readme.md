# Wear Code: design notes

Wear Code is an unofficial Wear OS client, written in Kotlin with Compose for Wear OS, that connects directly to an unmodified T3 Code server to see which agents need attention and unblock them from the watch.

## Documents

1. [01-spec.md](01-spec.md): problem, scope (F1–F14), behavior and acceptance criteria.
2. [02-design.md](02-design.md): architecture, authentication, protocol, data, commands, lifecycle, Tile, Complication and screens.
3. [03-tasks.md](03-tasks.md): phases and tasks with their definition of done. Estimate: 7–9 weeks for one person.
4. [04-tests.md](04-tests.md): tests by level and acceptance checklist.
5. [05-decisions.md](05-decisions.md): decisions made, assumptions to validate, pending decisions and risks.

## The essentials

- Nothing outside the watch app is touched: not the mobile app, not the server, not the contracts.
- The watch pairs with a code from Sharing & access and uses the same public protocol as the official clients.
- Notifications still come from the phone; the watch adds the list, approvals, answers, stop, snooze, archive, new task by voice, open on phone, Tile and Complication.
- Recommended route: the server's T3 Connect tunnel hostname with a normal pairing code, without Clerk on the watch (tested against a real tunnel on 2026-11-27: pairing, ticket, socket and subscription work). Also your own public URL and the local network; the phone's VPN (NetBird or Tailscale) depending on phase 0.
- Protocol data comes from T3 Code at commit `f22ff0003be`.

## Status

First iteration implemented (2026-11-27): all features F1–F14, 36 unit tests plus 3 that only run against a development server, integration against a real development server, and testing on the emulator and on a Pixel Watch 5. Details in [05-decisions.md](05-decisions.md#implementation-results).

## Next step

Pair the watch with the real server through the T3 Connect tunnel and use it daily; then, the pending items in [03-tasks.md](03-tasks.md#status-2026-11-27): Complication on a watch face, NetBird/Bluetooth route, compressed size, battery, accessibility and the remaining languages.
