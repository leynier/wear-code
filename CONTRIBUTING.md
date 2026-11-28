# Contributing to Wear Code

Thanks for your interest! Wear Code is a personal, unofficial project that fills a gap until T3 Code has an official Wear OS app, so the bar is "useful on a real wrist, simple to maintain".

## Before you start

- Open an issue for anything bigger than a small fix, so we can agree on the approach first.
- Keep changes focused: one problem per pull request.
- Do not use T3 Code's name as a product name or any of its logos, icons or visual trade dress (see [their trademark policy](https://github.com/pingdotgg/t3code/blob/main/TRADEMARK.md)).

## Development

1. Install JDK 17 and an Android SDK with `platforms;android-37.2`, and set `sdk.dir` in `local.properties`.
2. Run the checks:

   ```sh
   ./gradlew :core:test :app:testDebugUnitTest :app:lintDebug
   ```

3. Try your change on a Wear OS emulator or watch with the debug variant (`./gradlew :app:assembleDebug`), paired to a T3 Code dev server using its free Replay provider.

[AGENTS.md](AGENTS.md) lists the protocol rules, style and UI conventions the code follows.

## Pull requests

- Use a [Conventional Commits](https://www.conventionalcommits.org/) title, for example `feat(app): show subagents in the thread`.
- Explain what changed, how you verified it (screenshots or a short recording for UI changes) and any risk.
- New user-facing text needs all 10 locales.

By contributing you agree that your contributions are licensed under the [MIT License](LICENSE) and that you follow the [Code of Conduct](CODE_OF_CONDUCT.md).
