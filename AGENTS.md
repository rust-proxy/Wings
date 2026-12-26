# Wings contributor guide

This file applies to the entire repository. Before you start, read the [contribution rules](LLM.md), the [developer guide](docs/development.md), and the [project README](README.md). Follow more specific conventions when working in subdirectories. User requests take precedence over these defaults.

## Scope of work

- Communicate in Chinese by default. Report what changed, what you verified, and what remains untested.
- When the user requests `/plan` or a feasibility assessment, investigate and present a plan. Wait for a request to implement it before editing files.
- Check `git status --short` and relevant diffs before starting. Preserve existing work. Do not revert or overwrite unrelated files.
- Limit changes to the current task. Avoid upgrading dependencies, reformatting the entire repository, or expanding refactoring scope.
- Recommendations in architecture assessments are not approved migrations. Do not introduce new UI frameworks or replace the kernel without user authorization.
- Commit, push, or publish only upon request. Do not repeat confirmation for authorized operations. Stage only contents related to the current task.

## Project structure

| Area | Where to work |
| --- | --- |
| Android UI and state | `android-app/` uses Kotlin, Jetpack Compose, Material 3, and Compose Destinations. Screens and reusable components live in `android-app/src/main/java/rs/wings/android/ui/`. ViewModels in `android-app/src/main/java/rs/wings/android/viewmodel/` own UI state and actions. |
| Android VPN | `android-app/src/main/java/rs/wings/android/service/TunService.kt` manages the VPN service and TUN lifecycle. |
| Native libraries and bindings | `android-bindings/` packages the Rust libraries and generated Kotlin bindings. `rust/wings-bindgen/` generates bindings. |
| Rust workspace | In `rust/`, each directory matches its Cargo package. `wings-core` integrates clash-rs, `wings-android` builds Android's `libwings_core.so`, `wings-controller` exposes the control API, and `wings-desktop-core` runs the desktop proxy and TUN service. |
| KernelSU | `kernelsu/` builds `wings-tproxy` and its WebUI. Preserve the installed protocol v1 launcher name `clash-tproxy` and entry point `clash_android_tproxy_main`. |
| Shared logic and desktop | Keep platform-independent Kotlin logic in `shared/` and the UniFFI controller adapter in `controller/`. The desktop app lives in `desktop-app/`. See the [state and business logic guide](docs/state-and-business-boundaries.md). |
| Build and CI | `gradle/libs.versions.toml` pins Android and Kotlin dependencies and plugins. The [justfile](justfile) defines local tasks. The [CI workflow](.github/workflows/ci.yml) defines build, test, and release steps. |

## Development conventions

- Maintain existing boundaries between Compose, ViewModel, Android services, and Rust FFI. Do not embed business logic directly into Composables.
- Follow `.editorconfig`. Use tabs for indentation for Kotlin and Gradle Kotlin scripts. Match surrounding code style.
- Prioritize Android string resources for user-facing text. Maintain consistency across languages.
- Refresh UI data based on the page lifecycle and service state. Prevent background polling, duplicate tasks, or writing stale state after cancellation.
- Retain cancellation semantics in coroutine error handling. Do not swallow `CancellationException`.
- Run Android subscription imports and updates through [downloadSubscription](android-app/src/main/java/rs/wings/android/viewmodel/ProfileViewModel.kt) on `Dispatchers.IO`. UniFFI polls the Rust future on the calling coroutine's thread. Android's TLS verifier may fetch certificate revocation lists there, triggering `NetworkOnMainThreadException` on the UI thread. Keep certificate and revocation checks enabled.
- Verify permissions, service lifecycle, file descriptor ownership, and cleanup when modifying VPN/TUN. Keep the last working configuration when an import or subscription update fails.
- Do not manually edit generated UniFFI Kotlin code. Run `just generate-bindings` after every Rust change to ensure synchronization.
- Do not commit build artifacts, local SDK paths, signing files, or credentials. Do not write sensitive data to logs, docs, or commit messages.
- Keep [README.md](README.md) strictly oriented toward end users as a concise product overview. Avoid technical jargon, protocol internals, step-by-step tutorials, build instructions, and developer workflows there; put contributor setup, technical constraints, and testing guides in [docs/development.md](docs/development.md) or other files under `docs/`.

## QEMU guest testing

Run `uv run --locked pytest` from `tests/qemu` for host checks. Run [Windows guest tests](tests/qemu/guest/test_desktop.py) only when requested by a maintainer. Use the `qemu-test` revision pinned in [pyproject.toml](tests/qemu/pyproject.toml). Wings supplies the installers, guest scripts, and assertions. `qemu-test` connects to the guest, creates its private overlay disk, and handles shutdown. For guest setup, the test command, and the expected contents of `result.json` and `session.json`, see the [QEMU testing guide](.github/docs/qemu/README.md).

## Build and verification

Toolchain and SDK/NDK versions are defined in Gradle configurations, version catalogs, and CI. Build requirements include Android SDK/NDK, matching JDK, Rust, and Android targets. Generating bindings requires `cargo-ndk` and `just`. Full contributor build, iOS, desktop TUN, and Android emulator testing instructions live in [docs/development.md](docs/development.md).

Run the checks that cover your change from the repository root.

| Purpose | Windows PowerShell command |
| --- | --- |
| Generate Rust/Kotlin bindings | `just generate-bindings` |
| Build Debug APK | `.\gradlew.bat :android-app:assembleDebug` |
| Local Android unit tests | `.\gradlew.bat :android-app:testDebugUnitTest` |
| Kotlin lint check | `.\gradlew.bat :android-app:ktlintCheck` |
| Rust format check | `cargo fmt --manifest-path rust/Cargo.toml --all -- --check` |
| Check for whitespace errors | `git diff --check` |

- Use `./gradlew` on Unix. If `justfile` binding generation fails on Windows due to shell issues, run commands individually in `rust/`. Do not treat these as Rust compilation errors.
- If generated bindings are missing, regenerate them in this checkout before diagnosing Kotlin compilation errors. Do not rely on stale bindings from other checkouts.
- Use appropriate targets for Rust Android/Unix capabilities. Windows host checks cannot replace Android verification.
- For subscription download changes, run [SubscriptionUpdateTest](android-app/src/androidTest/java/rs/wings/android/SubscriptionUpdateTest.kt) on Android. Its loopback HTTP tests check threading and file replacement but skip TLS. Also import an authorized HTTPS subscription through the UI, update it manually, and verify the saved configuration. Keep the URL and contents out of logs and test fixtures.
- Select meaningful tests for behavioral changes and bug fixes. Perform content and diff checks only for documentation.
- Distinguish between source analysis, successful compilation, unit tests, device testing, and CI results. VPN behavior, interaction, and performance require device evidence.
- Report specific reasons and gaps if verification is incomplete. Do not report unrun checks as passed.
- Check the workflow triggers and publishing steps before starting remote CI. Only a manual `CI Build` run on `main` can publish the `latest` prerelease. Pushes to `main` still build and test the app.

## Firebase activity and crashes

The release app (`rs.wings.android`) is registered with Firebase project `clash-android-98bb7` and GA4. Place the `google-services.json` in `android-app/src/release/` and save the JSON text to the GitHub Actions secret `FIREBASE_RELEASE_GOOGLE_SERVICES_JSON`. Use a separate Firebase project for testing, placing configs in `android-app/src/debug/`. The debug package is `rs.wings.android.dev`. Local builds and PRs work without config. Release CI requires the production configuration.

Use GA4 foreground activity to measure daily active users. Run `adb shell setprop debug.firebase.analytics.app rs.wings.android.dev` and open the app to view events in Analytics DebugView. Run `adb shell setprop debug.firebase.analytics.app .none.` to finish. Crashlytics automatically collects unhandled exceptions and native crashes in the main process.

The app recovers pending VPN process reports when the main process next starts, the UI returns to the foreground, or the service disconnects. Check Crashlytics Non-fatal for `origin_process=proxy`. `proxy_native_crash` identifies a native process crash confirmed by Android. `proxy_rust_panic` records evidence of a Rust panic. Android 11+ supports exit reasons. On Android 12 and later, the app can also attempt to retrieve a tombstone. Native signals without panic on Android 6–10 lack reliable reporting paths. Proxy reporting is excluded from Crashlytics fatal rates.

Reports include version, ABI, time, and run ID. When provided by Android, fields like `native_frame_0` contain module, ELF Build ID, and relative PC. Libraries from APKs may show as `apk-embedded`. Use Build ID to locate symbols. CI checks the release APK's Build IDs across all four ABIs, uploads native symbols, and archives the unstripped libraries, Build ID manifest, and R8 mapping in `crash-symbols-<commit>-<attempt>`. To symbolize a frame offline, substitute its relative PC for the example address in `llvm-addr2line -C -f -i -e libwings_core.so 0x1234abcd`. The app retains raw tombstones briefly in private device storage excluded from backups. Reports do not contain full logs or configuration.

## AI-assisted commits

Follow [LLM.md](LLM.md). For AI-assisted code, configuration, build scripts, or substantial documentation edits, append the following trailer after any sign-off.

```text
Assisted-by: AGENT_NAME:MODEL_VERSION [TOOL1] [TOOL2]
```

Use actual agent and model names. Do not guess versions. List only tools that contributed significantly to analysis or transformation. Exclude standard tools like git, compilers, or editors.
