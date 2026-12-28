---
description: Engineering rules, TDD requirements, simplicity/reuse principles, latest-dependency standards, architecture boundaries, clean-room asset rules, and privacy invariants for SpokeCanvas.
---

# SpokeCanvas — Project Rules

## 1. Scope & Target Platform
- **Project:** **SpokeCanvas** — an independent, open-source (GPL-3.0) native Android app to control Balight / Swaglight programmable bike wheel lights on modern Android phones.
- **Primary hardware target:** **Swaglight Quad** (`S` / Super mode, BLE GATT). Keep protocol abstractions clean so Duo (`M`) / Ranger (`L`) support can be added later if desired, without duplicating UI screens.
- **App platform:** Native Android (**Kotlin + Jetpack Compose**), offline-first, `applicationId = io.github.jeremiahcallahan.spokecanvas`, `minSdk = 31` (Android 12+), targeting the latest stable Android SDK (Android 17 / API 37).
- **Clean-room & repo hygiene:** Treat local `apk/`, `unpacked/`, and `analysis/` directories as **read-only, gitignored** reference material. Never commit vendor APKs, decompiled source, proprietary images/GIFs/audio, or vendor API keys.

## 2. Simplicity & Reuse-Before-Create
- **Search before creating:** Before adding any new module, class, file, or helper function, inspect existing code first to see if an existing element can be reused or cleanly extended (e.g., via a new parameter, default argument, sealed variant, or adjusted return type) rather than creating a parallel one.
- **Avoid premature abstraction:** Do not introduce speculative interfaces with only one implementation — except true hardware/IO test seams (such as `BleTransport`, clock, or dispatcher injection) required for deterministic testing.
- **Keep code lean:** Prefer small, cohesive functions and delete dead code immediately instead of commenting it out.

## 3. Latest Stable Dependencies & Tooling
- **Latest stable versions:** Use the latest **stable** releases of Gradle, AGP, Kotlin, Jetpack Compose BOM, AndroidX, Coroutines, and test libraries. Avoid alpha/beta or deprecated APIs unless strictly required by a verified platform/hardware issue.
- **Centralized version catalog:** Pin all plugin and library versions in `gradle/libs.versions.toml` — never hardcode dependency versions inside module `build.gradle.kts` files.
- **Minimal dependency footprint:** Prefer Kotlin stdlib and official AndroidX/Jetpack libraries over third-party dependencies.

## 4. Mandatory Test-Driven Development (Red → Green → Refactor)
1. **Test first, across every layer:** Before writing or modifying production code, write a failing unit test covering every new or changed behavior:
   - Pure-JVM modules (`:protocol`, `:imaging`, `:core`): protocol commands, frame parsers, polar pixel encoders/decoders, GIF processors, BLE transfer state machine, and repositories.
   - Android BLE wrapper (`:ble`): extracted pure-JVM concurrency seams (such as `PendingGattOp`) and Robolectric GATT/scanner/permission tests (`AndroidBleTransportRobolectricTest`).
   - Android app layer (`:app`): ViewModel state & error mappings (`SpokeCanvasViewModelTest`), Robolectric storage & media adapters (`AndroidStorageAndMediaTest`), and JVM Jetpack Compose UI tests (`SpokeCanvasUiTest`).
2. **Verify failure first (Red):** Run the test to confirm it fails for the expected reason before implementing the fix or feature.
3. **Minimal implementation (Green):** Write the cleanest production code that makes the test pass, then refactor while keeping all tests green.
4. **No test-free bugfix commits (including hardware-discovered bugs):** Every bug fix must include a regression test that fails without the fix and passes with it. When a bug is diagnosed live on physical hardware, live verification confirms the fix — *then* extract a deterministic test seam and add the failing regression test before committing.
5. **Diff-level TDD accountability:** Every non-resource production `.kt` file touched in a commit must have a corresponding new or updated test (unless it is trivial Android lifecycle wiring such as `MainActivity` glue, which must be noted explicitly).
6. **Deterministic tests:** Inject `CoroutineDispatcher` (using `TestDispatcher` in tests), time/clock sources, and `Random` into `:core` and `:ble` classes so retry delays, timeouts, and random slideshow order run deterministically in milliseconds with zero real sleeps.
7. **Completion gate & coverage floors:** No task, commit, or release is complete until `./gradlew test testDebugUnitTest jacocoCoverageReport lintDebug` passes with **zero skipped, ignored, or commented-out tests**, zero new compiler/lint warnings, and every module above its enforced JaCoCo line-coverage floor (`:protocol` ≥ 90%, `:imaging` ≥ 90%, `:core` ≥ 90%, `:app` ≥ 85%, `:ble` ≥ 40% — ratcheting `:ble` upward whenever BLE logic changes).

## 5. Hardware-Isolated Clean Architecture & Typed Errors
- **Pure JVM core modules (`:protocol`, `:imaging`, `:core`):**
  - Must have **zero `android.*` / `androidx.*` imports** so core logic runs fast on the JVM without a phone or emulator.
  - Own frame encoding/decoding, checksums, command/response models, polar LED pixel mapping, procedural wheel presets, GIF frame extraction, and the chunked transfer / retry / timeout state machine.
- **Testable Android shell (`:ble`, `:app`):**
  - Hide Android `BluetoothGatt` / `BluetoothLeScanner` behind a `BleTransport` interface, and extract pure-JVM concurrency primitives (e.g., `PendingGattOp`) out of `BluetoothGattCallback` so race conditions can be stress-tested deterministically.
  - Cover Android framework wrappers (`AndroidBleTransport`, `SharedPrefs*Store`, `AndroidMediaLoader`) with Robolectric JVM tests, and cover Compose screens/sheets/previews with JVM Compose UI tests (`SpokeCanvasUiTest`).
  - Maintain the deterministic **`FakeSwaglightPeripheral`** test double in `:core` to cover connect, handshake, chunked image/GIF upload, packet loss/retry, timeout, mid-transfer disconnect, Hall telemetry (`CMD 0x10`/`0x12`), and storage management flows end-to-end.
- **Typed errors (no swallowed exceptions):** Model protocol, imaging, and BLE failures as explicit sealed types (e.g., `BadChecksum`, `Timeout`, `Disconnected`, `FlashFull`) rather than catching generic `Exception` and returning `null` or silently logging.
- **UI architecture:** Single unified Jetpack Compose UI driven by immutable state (`StateFlow`) and hardware capability flags — never duplicate screens per hardware variant.

## 6. Clean-Room Built-In Assets
- **Procedural presets only:** All built-in starter wheel presets must be generated in pure Kotlin inside `:imaging` — never copy or bundle vendor `.png`, `.gif`, or `.mp3` theme files.
- **No background monitoring services:** Anti-theft lock/alarm (`CMD 0x06`/`0x07`/`0x0F`) is intentionally dropped — do not bundle alarm audio or add background BLE foreground services.

## 7. Protocol Fidelity & Golden-Vector Testing
- **Never guess wire bytes:** Every opcode (`0x01`–`0x13`), header/trailer (`6868 ... 16`), checksum, byte order, and polar pixel mapping must cite its verified source in `docs/protocol.md` (derived from reverse-engineering and validated against physical hardware).
- **Golden byte-vector tests:** Every command builder, response parser, and polar image encoder must have deterministic golden-vector unit tests matching the verified wire format.
- **Skip defunct DRM:** Do **not** implement the legacy online clip check (`api.balight.com/ClipInfo/isClipInfoExit.do`); proceed directly from Init (`0x01`) to GetDeviceInfo (`0x02`) unless hardware testing proves `0x13` is locally required.

## 8. BLE Concurrency & Hardware Safety
- **Serialized GATT queue:** All GATT characteristic writes, reads, and descriptor updates must run through a single serialized coroutine queue. Never issue overlapping BLE operations.
- **No `Thread.sleep`:** Use Kotlin coroutines (`Flow`, `Channel`, `Mutex`, `withTimeout`) instead of blocking sleeps or polling loops.
- **Explicit timeouts & cancellation:** Every BLE operation and image transfer must support structured cancellation, bounded retries, explicit timeouts, and clean resource disposal on disconnect.

## 9. Zero-Network Privacy, Minimal Permissions & Offline Security Invariants
- **No `INTERNET` permission:** The app must **never** declare `android.permission.INTERNET` (or any network/cleartext permissions). Enforce this with an automated manifest test.
- **No location permissions:** With `minSdk = 31`, omit `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, and all pre-Android-12 Bluetooth permission branching. Declare only `BLUETOOTH_SCAN` (`android:usesPermissionFlags="neverForLocation"`) and `BLUETOOTH_CONNECT` (enforced by automated manifest test).
- **No third-party trackers or dead backends:** Zero analytics, crash-reporting, ad, social-sharing, or proprietary map SDKs (no MobTech/ShareSDK, AMap, Umeng, or cloud accounts).
- **Untrusted BLE & media hardening:** Validate all incoming BLE frame headers, lengths, checksums, and trailers strictly; only auto-connect to explicitly user-paired MAC addresses; bound decoded photo/GIF dimensions and frame counts to prevent OOM; keep internal components `android:exported="false"` and set `android:allowBackup="false"`.

## 10. Incremental Delivery & Documentation Hygiene
- Work in **small vertical slices** (one working, tested capability at a time — e.g., Handshake + Device Info → Brightness/Sleep → Single Image Upload → GIF/Albums → On-Device Manager → DIY Editor).
- Keep `README.md`, `docs/protocol.md`, and `docs/feature-migration.md` updated whenever a milestone or protocol discovery lands.
