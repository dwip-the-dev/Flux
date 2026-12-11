# Flux CI + Bug Bounty Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or executing-plans. Execution method already supplied by user: 5 parallel subagents for audit, central integration.

**Goal:** Make Flux build in GitHub Actions and fix confirmed bugs found by parallel audit.

**Architecture:** Add `.github/workflows/android.yml` (JDK 17, Android SDK 36) running unit tests + `assembleDebug` and uploading the APK. Five read-only subagents audit disjoint domains in parallel; main agent verifies each finding, applies minimal root-cause fixes serially, and re-verifies via CI.

**Tech Stack:** Kotlin 2.3.0, AGP 8.10.1, Gradle 8.14.3, compileSdk 36, JDK 17, GitHub Actions.

## Global Constraints
- Never commit the user's `ghp_` token; use it only transiently for push, advise rotation after exposure.
- No speculative fixes: systematic-debugging — root cause + evidence first.
- Subagents audit read-only in pass 1 to avoid shared-tree edit conflicts.
- Local sandbox lacks Android SDK/JDK runtime, so GitHub Actions is the build verifier.

## Review Focus
- CI fails on missing SDK 36 / build-tools, JDK mismatch, or gradlew permission.
- Tests need network/device (should be pure JVM per README).
- Debug signing / minify off in release masking a release-build break.
- Hardcoded secrets or cleartext/backup exposure in manifest/deps.
- Lifecycle/resource leaks (players, services, coroutines) causing crashes.

---
### Task 1: GitHub Actions Android build
**Files:** Create `.github/workflows/android.yml`
- [ ] JDK 17 (temurin, gradle cache), Android SDK platform 36 + build-tools 36
- [ ] `./gradlew testDebugUnitTest assembleDebug`, upload `app-debug.apk` artifact
- [ ] Commit + push to `main` (trigger CI)

### Task 2: 5 parallel bug-bounty audits (disjoint, read-only)
- Agent A — Build/deps/signing/ProGuard: root+app `build.gradle.kts`, wrapper, `gradle.properties`, `proguard-rules.pro`
- Agent B — Scrapers/resolver/HTTP: `data/*Source.kt`, `StreamResolver.kt`, `Http.kt`, `Util.kt`, `Models.kt`
- Agent C — Integrations: `data/*Client.kt`, `DebridResolver`, `TorrentStreamEngine`, `AutoSubSyncEngine`, `NuvioPluginEngine`
- Agent D — UI/lifecycle: `ui/*`, `MainActivity.kt`, `FluxApp.kt`
- Agent E — Security/manifest/tests: `AndroidManifest.xml`, `Prefs.kt`, `DownloadService.kt`, `CloudStreamShim.kt`, `app/src/test/`
Each returns: bug, `file:line`, evidence/root cause, severity, minimal fix, test to add. No edits.

### Task 3: Integrate fixes + verify
- [ ] Reproduce/confirm each finding in code before fixing
- [ ] Apply one root-cause fix at a time; add/extend unit tests where pure-JVM testable
- [ ] Commit + push; confirm GitHub Actions run green (tests + assembleDebug)
- [ ] Advise user to revoke/rotate exposed token and use GitHub Secrets
