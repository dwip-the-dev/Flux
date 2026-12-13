# Contributing to Flux

Thanks for your interest! Flux is a Kotlin/Jetpack Compose Android streaming
client. This guide gets you from clone to a green CI run.

## Development setup

- **JDK 21** (MoonGetter's classes are Java 21 bytecode; the app still compiles to a Java 17 target) and the **Android SDK** (platform 36, build-tools 36)
- Point the build at your SDK:

  ```bash
  echo "sdk.dir=/path/to/android-sdk" > local.properties
  ```

- Build & test:

  ```bash
  ./gradlew assembleDebug   # APK -> app/build/outputs/apk/debug/app-debug.apk
  ./gradlew test            # pure-JVM unit tests (scraper layer, no device needed)
  ```

- CI (`.github/workflows/android.yml`) runs `testDebugUnitTest` +
  `assembleDebug` on every push/PR to `main` — make sure it's green before
  asking for a merge.

## Ground rules

- **No secrets, ever.** No API keys, tokens, passwords, or signing material in
  commits, issues, or PRs. If one slips in, rotate it immediately.
- **No bundled content.** Don't commit media files, torrents, artwork you
  don't own, or scraped datasets. Sources only *read* publicly served
  listings at runtime.
- **Match the codebase.** Kotlin + Compose, existing patterns in
  `data/` (sources, parsers) and `ui/` (glass components). Scraper parsers
  live as pure JVM functions where possible so they stay unit-testable.
- **Graceful degradation.** Network/scraper failures should return empty
  results, not crash. Bot-checked pages are treated as "no results", never
  circumvented.

## Pull requests

1. Branch from `main` (`feat/...`, `fix/...`).
2. Keep the change focused; describe *what* and *why* in the PR template.
3. Add/adjust unit tests for parser/logic changes; attach screenshots or a
   short video for UI changes.
4. Use the repo's commit style: `feat:`, `fix:`, `chore:` prefixes with a
   short summary.

## Reporting issues

Use the issue templates (bug report / feature request). For anything
security-related, follow [SECURITY.md](SECURITY.md) instead of opening a
public issue. Takedown/legal questions: see [DISCLAIMER.md](DISCLAIMER.md).

## License

By contributing, you agree your contributions are licensed under the
project's [MIT License](LICENSE).
