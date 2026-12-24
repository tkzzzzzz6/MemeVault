# AGENTS.md — MemeVault Agent Guardrails & Verification Gates

This file defines **hard constraints and verification gates** for AI coding agents working in this repository. Keep edits minimal, verified, and free of regressions.

## 1. Workflow & Versioning Constraints

- **Code changes**: `MUST` follow GitHub Flow — create/reference a GitHub Issue -> branch off `main` (`feat/...`, `fix/...`, `chore/...`) -> Conventional Commits -> open PR containing `Closes #<id>` -> wait for `Android CI` green -> Squash & Merge -> delete branch and pull `main`.
- **Direct pushes to `main`**: `NEVER` push feature or bugfix code directly to `main` (unless the user explicitly waives PR workflow for pure documentation edits).
- **Commit & PR titles**: `MUST` pass `.githooks/commit-msg` (Conventional Commits: `<type>(<scope>): <subject>`, `<= 100` chars, no trailing period).
- **SemVer 2.0.0 & Android `versionCode`**:
  - Format: `MAJOR.MINOR.PATCH[-prerelease]` (`1.1.0 < 1.2.0-rc4 < 1.2.0`).
  - `versionCode` mapping: `MAJOR * 10000 + MINOR * 100 + PATCH` (e.g. `v1.2.0` -> `10200`).
  - Pre-release device builds (`-rcN`) `MUST` use a `versionCode` strictly higher than the previous stable release and strictly lower than the next stable release (e.g. `10199` between `10100` and `10200`) so in-app auto-update still upgrades cleanly to the final release.

## 2. Mandatory Verification Gates (Before Commit / PR)

- **Every Kotlin / Android change** `MUST` pass with 0 errors and 0 new compiler warnings:
  - Windows PowerShell: `.\gradlew.bat testDebugUnitTest lintDebug`
  - Linux / macOS: `./gradlew testDebugUnitTest lintDebug`
- **Changes to Gradle deps, `AndroidManifest.xml`, R8/ProGuard, OCR, or ONNX** `MUST` also pass Release R8 minification:
  - PowerShell (always quote `-P` flags): `.\gradlew.bat assembleRelease "-PenableAbiSplits=true"`
- **Changes to `registry/packs.json`** `MUST` pass: `python scripts/validate_registry.py`
- **New logic in `engine/` or `data/`** `MUST` include JVM unit tests under `app/src/test/kotlin/com/example/memevault/`.

## 3. Security, Privacy & Real-Device Data Safety

- `NEVER` commit or expose `keystore/`, `keystore.properties`, `local.properties`, API tokens, personal user paths, or device serial numbers.
- **Physical device with official Release signature**:
  - `NEVER` install with `-PuseDebugSigning=true`, run `adb uninstall`, or run `connectedDebugAndroidTest` against a user's release-signed device (risks signature mismatch or wiping the user's meme vault).
  - `MUST` deploy official Release-signed `arm64-v8a` APKs in-place via `adb install -r` with `versionCode >= installed`.

## 4. Architecture & Regression Invariants (Do Not Break)

- **APK size discipline**: `NEVER` bundle large ML weights (e.g. ~182 MB Chinese-CLIP ONNX) into `app/src/main/assets/`. Heavy optional models `MUST` download on-demand into `filesDir/` with SHA-256 verification and user-triggered deletion.
- **Offline Chinese OCR (ML Kit + AGP 9 R8 Full Mode)**:
  - `NEVER` remove ML Kit / VisionKit / Dynamite / `ComponentRegistrar` / `native <methods>` keep rules in `app/proguard-rules.pro` or ML Kit `noCompress` extensions in `app/build.gradle.kts`.
  - `MUST` composite transparent stickers onto a solid background (white primary + dark fallback) before OCR, and log failures under tag `MemeVaultOCR` (never silently report engine errors as "no text").
- **Compose Search Bar & IME**:
  - `android:windowSoftInputMode="adjustResize"` `MUST` stay on `<activity android:name=".MainActivity">` (never on `<application>`).
  - Bottom overlays (`GallerySearchToolbarRow`, `SnackbarHost`) `MUST` use `WindowInsets.ime.union(WindowInsets.navigationBars)` (never stack `.navigationBarsPadding().imePadding()`).
  - Gallery search input `MUST` use synchronous `TextFieldState` (`rememberTextFieldState`) with one-way `snapshotFlow` to ViewModel — `NEVER` round-trip `BasicTextField(value = state.searchQuery)` through an async `Dispatchers.Default` `StateFlow` (resets CJK IME cursor to index 0).
- **Floating-Window Drag & Drop**: `MUST` use `Modifier.combinedClickable(onLongClick = ...)` + native `View.startDragAndDrop` (do not mix `Modifier.dragAndDropSource` with `.clickable`).
- **SQLite Schema (`MemeDatabaseHelper.kt`)**: Any schema change `MUST` bump `DB_VERSION` and apply identical lossless DDL in both `onCreate` and `onUpgrade`.
- **Cross-platform hooks**: Shell scripts and `.githooks/*` `MUST` keep `LF` line endings (enforced by `.gitattributes`).
