# Agent instructions

## Working by complete flow

The unit of work is a complete functional flow (for example "record to a USB drive", from choosing the folder to finding the take in the gallery), not each small edit.

**While implementing**

- Compile and test only the code you touched (`:module:testDebugUnitTest --tests …`; `:core:model:test --tests …` for the JVM module). Leave whole suites, `lint`, release builds, emulator passes, benchmarks and profile generation for later.
- Local builds use the Gradle daemon with `-Dorg.gradle.parallel=false --max-workers=2`, one build at a time under `flock ~/.cache/claude-tmp/opencinecam/gradle.lock` (create the folder if it is missing). Use `--rerun` only for a suspected flake or a stale result: an up-to-date test task is still valid evidence. Release scripts and the release gate keep `--no-daemon`.
- Exception, never deferred: a change that can lose or corrupt takes, or that touches permissions or another security boundary, gets a targeted check as soon as it is written, on a device when the behavior depends on it.

**When the flow is finished**

- Run the host suites of the modules you touched, then do one emulator or Razr pass over the whole flow. Collect the defects, fix them together and repeat only the checks those fixes affect.
- Pick the cheapest place that can prove the behavior:
  - Compose Driver: capture chrome, settings, gallery UI and texts.
  - Emulator: permissions, navigation, services and system UI.
  - Razr: capture, audio, codecs, HDR and LOG, RAW, high frame rates, fold and cover screen, USB drives and performance.
- On a device, wait for a condition with a timeout instead of a fixed `sleep`, and prefer one scripted journey over a screenshot after every tap.
- Push once per review round, with all of its fixes together.

**Evidence and failures**

- A result stays valid until the code it covers, its dependencies or the test change. Note the commit it came from, and repeat it when you cannot tell.
- When a check fails, first find out whether the code, the test or the environment is at fault. Then rerun only that check.
- Never remove or skip a test, or loosen a criterion, to save time or get a green result.
- A store release always runs its complete gate on the final commit (`.claude/commands/play-release.md`). Earlier evidence does not replace it.

## Compose UI: visual feedback with Compose Driver

When changing native Android Jetpack Compose UI, use Compose Driver as the default visual feedback loop when the affected composable can run in the headless environment.

Once per finished screen or flow, not after each edit (render earlier only when a layout question blocks you):

1. render the affected screens in one session (`reset <Screen>` switches screens without a restart);
2. inspect its semantics tree;
3. inspect the screenshot visually;
4. interact with it if the task involves states, menus, scrolling, dialogs, sheets, or navigation;
5. correct obvious layout, clipping, hierarchy, contrast, or state issues together;
6. run `stop` and `start` so the server is rebuilt with those corrections (`reset` does not pick up code changes), then render again only the screens they changed.

Do not claim a UI change looks correct without inspecting a rendered result when Compose Driver is available.

Use a real Android emulator/device instead when behavior depends on hardware, OEM behavior, SurfaceView/TextureView, CameraX/camera hardware, codecs/video surfaces, WebView behavior, graphics behavior that Robolectric cannot reproduce, system UI/insets requiring device verification, or anything Compose Driver cannot faithfully execute.

### How it is wired

[Compose Driver](https://github.com/jdemeulenaere/compose-driver) runs a composable inside a Robolectric `ComposeUiTest` and serves it over HTTP. No emulator, APK or install is involved.

- The Compose UI lives in `:app`, which is an application module. Compose Driver's settings plugin only wires `com.android.library` modules, so the library is used directly instead. It is on the `:app` host-test classpath only (`testImplementation`) and never reaches the APK.
- The server is the host test `app/src/test/java/com/librestatic/opencinecam/driver/ComposeDriverServer.kt`. Ordinary `test` runs exclude it (see `app/build.gradle.kts`), so CI on JDK 17 never loads it.
- The renderable screens are in `app/src/test/java/com/librestatic/opencinecam/driver/DriverScreens.kt`. Each is a zero-argument `@Composable` that feeds fake state to the real production composable.
- `tools/compose-driver.sh` is the entry point. Run `tools/compose-driver.sh help` for every command.

### Requirements

- `ANDROID_HOME` (or `ANDROID_SDK_ROOT`).
- Gradle runs on the repository's usual JDK 17.
- The server JVM needs a JDK 21 or newer, because Compose Driver 0.5.0 is compiled for Java 21. The script picks the oldest JDK ≥ 21 it finds in `JAVA_HOME`, `/usr/lib/jvm/*`, `~/.jdks/*` or the macOS JVM folder. Override the choice with `COMPOSE_DRIVER_JAVA_HOME`.
- Robolectric downloads its SDK 36 image from Maven Central on first use.
- Optional: `ffmpeg`, needed to record GIFs.

### Commands

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk ANDROID_HOME=$HOME/Android/Sdk   # adjust to the host

tools/compose-driver.sh list                       # screens in DriverScreens.kt
tools/compose-driver.sh start Settings             # build + serve; prints "ready" (~40 s warm, minutes cold)
tools/compose-driver.sh tree                       # semantics tree, also build/compose-driver/tree.txt
tools/compose-driver.sh screenshot settings-home   # -> build/compose-driver/screenshots/settings-home.png
tools/compose-driver.sh click tag=settings-category-MONITORING
tools/compose-driver.sh navigateBack
tools/compose-driver.sh textInput zebra tag=settings-search
tools/compose-driver.sh swipe UP tag=gallery-list
tools/compose-driver.sh scrollTo text="About and diagnostics"
tools/compose-driver.sh click tag=settings-category-AUDIO gif=1000   # -> build/compose-driver/screenshots/click.gif
tools/compose-driver.sh reset                      # recreate the current screen (fresh state)
tools/compose-driver.sh reset Gallery              # switch screen without restarting the server
tools/compose-driver.sh stop
```

`start` takes these options:

- `--device`: one of the following, or raw Robolectric qualifiers.
  - `phone` (default): 411x914 dp @ 420 dpi, i.e. 1080x2400.
  - `cover`: the Razr Fold cover screen, 411x960 dp.
  - `inner`: the Razr Fold inner screen, 850x946 dp.
  - `tablet`: 800x1280 dp.
  - `landscape`: 914x411 dp.
  - `compact`: 360x640 dp.
  - `w1280dp-h800dp-land-mdpi` (raw qualifiers): a 1280x800 dp desktop window, the capture inspector layout.
- `--night`: dark system mode. It only matters for the You theme; Cine is always dark.
- `--theme cine|you`: the app theme (default `cine`).
- `--port N`: the server port, default 8765. `COMPOSE_DRIVER_PORT` also sets it.

Device, theme and night mode are fixed per server, so changing them needs `stop` and then `start`.

Selectors:

- `tag=<testTag>`: exact match.
- `text=<text>`: exact match; add `substring=true` and/or `ignorecase=true` to loosen it.
- Combining `tag=` and `text=` requires both to match.
- With no selector, the command targets the root.

A selector must match exactly one node: `text=Photos` fails in the gallery, where both the filter chip and the take cards show "Photos". Prefer existing tags such as `settings-search`, `settings-category-<CATEGORY>`, `settings-back`, `gallery-list`, `gallery-search`, `media-action`, `exposure-strip`, `capture-start-rail` and `capture-end-rail`. Run `tree` for the full list.

For any other endpoint, call it raw: `tools/compose-driver.sh get <endpoint> k=v ...`. Examples are `waitForNode`, `longClick`, `doubleClick`, `textReplacement`, `textClearance`, `keyEvent` and `pointerInput/*`; see the upstream README for the full API. The HTTP API also answers directly, e.g. `curl "http://127.0.0.1:8765/printTree"` or `curl "http://127.0.0.1:8765/screenshot" -o out.png`.

Outputs and logs:

- Everything is written under `build/compose-driver/`, which git ignores.
- If `start` fails, read `tools/compose-driver.sh log`.
- Test stdout, including server stack traces, is in `app/build/test-results/testDebugUnitTest/`.

### Screens

[`tools/compose-driver/SCREENS.md`](tools/compose-driver/SCREENS.md) lists every screen with its production composable, state, tags and the devices to check. Search it for the screen you need instead of reading it whole. `tools/compose-driver.sh list` prints only the names. Update its table when you add or change a screen.

### Adding a screen

Add a zero-argument `@Composable fun` to `DriverScreens.kt`. Follow these rules:

- Call the real production composable; never copy its UI.
- Wrap it in `DriverTheme { }`. That gives the app theme over the same full-window background `CameraRootScreen` provides. The capture chrome uses `DriverTheme(forceDark = true)`, like `CaptureTheme`.
- Pass fake state (`CameraUiState(...)`, `CameraSettings(...)`, a fake `MediaCatalogSource`) and no-op callbacks. Leave `binder = null`.
- When a screen builds its own repository or service, render the stateless content composable it delegates to, as `Gallery` does with `MediaCatalogContent`. If no such seam exists, extract one in production code; that is the only production refactor this tooling justifies.
- Fakes stay in the test source set; never add them to `main`.
- `start <Fqn>` (or `reset <Fqn>`) also accepts any fully qualified zero-argument top-level composable, private `@Preview`s included, e.g. `com.librestatic.opencinecam.capture.AdaptiveCaptureChromeKt.CaptureSlotsPreview`. Previews that do not apply `OpenCineCamTheme` themselves render with plain Material light defaults, so for real review add a `DriverScreens.kt` entry instead.

### Known limits

- The capture chrome renders, but the viewfinder does not. Camera2, `SurfaceView`/`TextureView`, the GPU viewfinder, codecs, playback and the LOG pipeline need the emulator or the Razr (see `docs/device-validation.md`).
- Window insets, display cutouts, the fold hinge and posture, and real system bars are not modelled. Robolectric reports zero insets and no `FoldDisplayCoordinator`.
- `LocalSubjectReviewFeed` and other hardware-backed locals are null. The capture screens provide a fake `LocalOperatorActions`; other screens leave it null.
- Screenshots do not capture dialogs, so a `ModalBottomSheet` such as the mode sheet is missing from the picture. Inspect it with `tree`, where it shows as `[IsDialog]`.
- Runtime permissions read as not granted.
- The marquee for long text (`LocalScrollLongText`, `cineMarquee`, `FitText`) is never provided in driver screens, because it animates forever; they render the ellipsis or the status line's two-row fallback. Check the scrolling on a device.
- Endless frame loops (`while (true) withFrameNanos`) never let the test clock go idle, and requests fail after 60 s. Render those screens with `LocalReducedMotion provides true`, as `Onboarding` does.
- Robolectric lacks a few framework services. `ShadowThermalPowerManager` covers the thermal listener the capture HUD registers; add similar test-only shadows rather than changing production code.
- Fonts, shadows and blur come from Robolectric's native graphics. They are close to a device but not pixel-identical, so do final visual sign-off on a device.

## Code layout

- `:app` groups code by feature under `com.librestatic.opencinecam`. Keep the root package to the application and activity classes the manifest names (`OpenCineCamApplication`, `MainActivity`, `UsbDriveAttachAlias`), the root screen (`CameraScreen.kt`), its navigation state (`CameraRootState.kt`, `AppNavigation.kt`), `CameraUiState`, `LiveCameraState` and `ActivityContinuity`. New code goes into the feature package it belongs to: `capture` (the capture chrome, its panes, dials, HUD and operator keys), `settings` (`CameraSettings`, the repository, presets and settings screens), `gallery` (the media catalog, playback, sharing and proxies), `subject` and `fold` (cover-screen modes and the fold display coordinator), `calibration` (lens calibration), `onboarding` (the first-run wizard and splash art), `diagnostics` (capability report, storage benchmark, device profiles), `metadata` (sidecar JSON fragments) or `ui` (shared widgets), next to `service`, `storage`, `transfers`, `playback`, `rawvideo`, `export` and `share`. Tests mirror the package of what they test.
- Put UI logic that decides something (navigation, mode switches, settings rules) in a plain state holder or a pure function beside the composable, and test it there; `CameraRootNavigation` and `planModeSwitch` are the examples.
- `Camera2PreviewEngine` and `CaptureService` keep their state, lifecycle and public API in their own file; their internal steps live in extension files grouped by responsibility (`Camera2*.kt` in `:camera`, `CaptureService*.kt` in `service`). Add a step to the file that matches it rather than to the class.
- After moving or splitting code that runs at startup or in the capture chrome, the baseline profile names classes that no longer exist. The next release regenerates it (see below).

## Static analysis and coverage

- `./gradlew staticAnalysis` runs ktlint and detekt, as CI does. Both run their command-line jars from the root project (`build.gradle.kts`), so they need no plugin support from AGP.
- ktlint reads `.editorconfig`. It enforces hygiene (blank lines, spacing around types and `then`, string templates, naming of non-composable functions) and leaves layout alone: the wrapping and spacing rules are disabled because the project's dense layout would otherwise be rewritten everywhere. `./gradlew ktlintFormat` fixes what it reports. Do not re-enable a layout rule without reformatting in its own commit.
- detekt reads `config/detekt/detekt.yml` on top of its defaults and watches size, complexity, likely bugs and unused imports (ktlint 1.x no longer checks those). `config/detekt/baseline.xml` lists the findings that predate it; new code must not add findings. When you remove one, run `./gradlew detektBaseline` and commit the smaller baseline; never regenerate it to absorb new findings.
- `./gradlew koverHtmlReportUnit` writes the merged coverage of the debug unit tests of `:app`, `:camera`, `:media` and `:core:model` to `build/reports/kover/htmlUnit/index.html` (CI keeps the XML and prints a summary). Instrumented tests are not counted.
- New Gradle dependencies, including these tools, need checksums in `gradle/verification-metadata.xml`: run the build once with `--write-verification-metadata sha256` and review the added entries.

## Baseline profile and startup benchmarks

- Why: Compose is unbundled, so a fresh install runs interpreted until ART compiles it; the baseline profile (`app/src/main/generated/baselineProfiles/`, merged into `:app`) precompiles startup, the capture chrome, the mode sheet and the gallery. Debug is interpreted and has Live Literals, so never judge performance on a debug build. Android Studio and `adb install` skip profiles, so measure with the benchmark tasks below or `adb shell cmd package compile -m speed-profile -f <pkg>`.
- Module `:baselineprofile` (`com.android.test`, UiAutomator, Macrobenchmark) targets the `benchmarkRelease` (R8, profileable) and `nonMinifiedRelease` variants of `:app`. Both use the app id `com.librestatic.opencinecam.benchmark`, debug signing and x86_64 libs, so they coexist with the Play install. Release builds never run generation and never need a device.
- Generate: `./gradlew :app:generateBaselineProfile` writes `baseline-prof.txt` and `startup-prof.txt` under `app/src/main/generated/baselineProfiles/`; commit both. Regenerate once per store release (step 3b of `.claude/commands/play-release.md`), or when a milestone targets startup or scrolling performance, not after each UI change.
- Benchmark: `./gradlew :baselineprofile:connectedBenchmarkReleaseAndroidTest` runs `StartupBenchmarks` (cold start with `CompilationMode.None` against `Partial(BaselineProfileMode.Require)`, plus gallery frame timing).
- Both need one connected device or emulator on API 33 or newer (rooted or userdebug below that); `ANDROID_SERIAL` picks it. The journeys grant camera, audio and notification permissions with `pm grant`.
- Only Razr numbers count; emulator numbers are smoke checks. Macrobenchmark refuses emulators unless you add `-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR`. Generation works on emulators without it.
- Run nothing else heavy meanwhile: under host load the emulator hangs, and ddmlib then drops it with "Unknown API Level". The benchmarks find views through `testTagsAsResourceId` set on the root in `MainActivity`.

## Versioning

- Bump `versionName` in `app/build.gradle.kts` in its own commit before every store release; never upload a new build under the previous version. Patch (`x.y.Z`) for fixes and small, self-contained changes (including a single small feature), minor (`x.Y.0`) for medium changes (several features, a reworked screen or flow), major (`X.0.0`) for a large overhaul; keep the pre-release suffix (e.g. `-beta`) on alpha releases, and drop it for production (the first was `1.0.0`). The `versionCode` must also be higher than the last uploaded one.

## Publishing to Google Play

`tools/play-publish.py` publishes through the Play Developer API, so a release needs no Console clicks and no manual upload.

- The key is the organisation-wide LibreStatic service account `play-publisher@librestatic-publisher.iam.gserviceaccount.com`. Its JSON key lives in `~/.android/librestatic/` (override the path with `LIBRESTATIC_PLAY_KEY`). Never copy it into a repository, print it or paste it anywhere.
- The script only needs the standard library and the system `openssl`.
- `tools/play-publish.py status` lists every track with its releases.
- `tools/play-publish.py publish --aab <aab> [--mapping mapping.txt] [--track alpha] [--dry-run] [--no-review]` does the following:
  1. uploads the bundle, and the R8 mapping if given;
  2. puts one release named `<versionCode> (<versionName>)` on the track, with the notes from `store/play/release-notes/<versionName>.txt`;
  3. commits the edit, which sends it for review.
- Run `--dry-run` first: it validates the edit and discards it.
- If the commit says the changes cannot be sent automatically, rerun with `--no-review`, then send them from Publishing overview.
- `tools/play-publish.py listings [--dry-run] [--no-review]` sets the title, short and full description of every locale folder under `store/play/listings/` (images and other locales are untouched) and prints which locales changed. Run `python3 store/play/check_listings.py` first. It needs the service account's *Manage store presence* permission.
- The closed track is `alpha`; production is `--track production` (add `--rollout 0.2` for a staged rollout). Production must target countries first, which only the Console can set; `publish` checks it before uploading.
- If the API answers 403, the service account lacks access in Play Console > Users and permissions. Ask the user; do not grant it yourself.
