# SpokeCanvas

An independent, open-source, offline-first Android app rebuilt from the ground up to keep **Balight** and **Swaglight** programmable bike wheel lights (starting with the **Swaglight Quad**) working cleanly on modern Android phones.

> **Disclaimer:** SpokeCanvas is an unofficial community project licensed under [GPL-3.0](LICENSE). It is not affiliated with, endorsed by, or associated with Swagtron or LeMaker. No proprietary APKs, firmware, or vendor media assets are distributed in this repository.

## Goals

- **100% offline & private:** Zero `INTERNET` permission, zero accounts, zero analytics/ad/map SDKs, and no dead cloud DRM checks.
- **Modern Android native:** Kotlin + Jetpack Compose with Android 12+ `BLUETOOTH_SCAN` (`neverForLocation`) / `BLUETOOTH_CONNECT` permissions and a clean coroutine-driven BLE GATT queue.
- **Test-driven & hardware-isolated:** Pure JVM protocol, polar pixel encoding, and transfer state-machine modules verified with golden byte-vector tests and a fake BLE peripheral.

## Repository Layout

- **`protocol/`** — Pure JVM module (zero `android.*` imports): `6868…16` frame codec, BLE reassembler, conditional AES-128-ECB cipher, Swaglight Quad command builders (`0x01`–`0x12`), response parsers, and 15 golden byte-vector unit tests.
- **`imaging/`** — Pure JVM module (zero `android.*` imports): Swaglight Quad 4-blade polar LED encoder (`14,400` B/frame), pure-Kotlin GIF87a/89a decoder, and 6 clean-room procedural starter wheel presets.
- **`core/`** — Pure JVM module (zero `android.*` imports): `BleTransport` hardware seam, unfiltered BLE scan ranker, coroutine-serialized `SwaglightSession` state machine (chunked upload, deduplication, retry, timeout, cancel, clear/delete flash), and `FakeSwaglightPeripheral`.
- **`ble/`** — Thin Android 12+ (`minSdk = 31`) BLE GATT transport (`AndroidBleTransport`) with serialized coroutine queue and fail-fast `0xFF00`/`0xFFE0` service validation.
- **`app/`** — Jetpack Compose Android app (`io.github.jeremiahcallahan.spokecanvas`, `minSdk = 31`, `compileSdk = 37.2`, `targetSdk = 37`) with automated manifest security tests enforcing zero `INTERNET` and zero `ACCESS_*_LOCATION` permissions.
- [`GEMINI.md`](GEMINI.md) — Project engineering rules (enforced TDD, architecture boundaries, BLE concurrency, clean-room hygiene, and privacy invariants).
- [`docs/security-audit.md`](docs/security-audit.md) — Static security & privacy audit of the discontinued vendor APK (`com.lemaker.swaglight` v5.2.0).
- [`docs/feature-migration.md`](docs/feature-migration.md) — Complete feature inventory from the legacy app and tiered redesign roadmap.
- [`docs/feature-decisions.md`](docs/feature-decisions.md) — Numbered #1–#36 feature decision checklist to finalize keep/defer/drop scope.
- [`docs/protocol.md`](docs/protocol.md) — Reverse-engineered Swaglight Quad BLE GATT protocol, golden byte vectors, polar LED pixel encoder spec, and exhaustive offline/no-location impact matrix.
- [`scripts/`](scripts/) — Pure-Python (stdlib-only) static analysis tools for inspecting a locally supplied reference APK:
  - [`scripts/analyze_apk.py`](scripts/analyze_apk.py) — Verifies APK Signing Block (v2/v3) and decodes binary `AndroidManifest.xml`.
  - [`scripts/analyze_dex.py`](scripts/analyze_dex.py) — Parses `classes.dex` packages, endpoints, UUIDs, and sensitive Dalvik API call sites.
  - [`scripts/deep_audit.py`](scripts/deep_audit.py) — Audits APK file types, native `.so` libraries, and bytecode of key classes.
  - [`scripts/extract_features.py`](scripts/extract_features.py) — Extracts first-party classes, key methods, and UI strings from `resources.arsc`.
  - [`scripts/disassemble_protocol.py`](scripts/disassemble_protocol.py) — Disassembles Dalvik bytecode for protocol classes and audits internet/location dependencies.
- **Local-only (gitignored):** `apk/`, `unpacked/`, and `analysis/` hold local reference artifacts and generated dumps and are never committed to Git.

## Progress Roadmap

- [x] Static security & signature audit of the discontinued Swaglight APK ([`docs/security-audit.md`](docs/security-audit.md))
- [x] Full feature inventory & tiered migration plan ([`docs/feature-migration.md`](docs/feature-migration.md))
- [x] Project setup, GPL-3.0 license, `.gitignore`, and TDD engineering rules ([`GEMINI.md`](GEMINI.md))
- [x] **Phase 0:** Reverse-engineered exact Swaglight Quad BLE packet format, checksums, AES-128-ECB switch, polar pixel encoder, golden test vectors, and exhaustive offline/no-location impact matrix — **live-verified on physical Swaglight Quad `v1.2 · AES` (`balight032`)** ([`docs/protocol.md`](docs/protocol.md))
- [x] **Phase 1 (MVP):** Android project scaffold (Gradle 9.6 / AGP 9.5.3 / Kotlin 2.5.0 / Compose BOM `2026.12.00`), pure JVM `:protocol`, `:imaging`, `:core` + Android `:ble`, `:app`, unfiltered BLE scan, Front/Rear wheel slots, handshake/battery/sleep/brightness, procedural presets, Photo Picker photo/GIF import, chunked upload with retry/cancel, and MVP Clear/Delete light flash (`CMD 0x0A`)
- [x] **Phase 1.5 (Post-Hardware Validation):** `:imaging` exact polar decoder + live spinning-wheel POV simulator (`SpinningWheelPreviewCard`), polar-wedge supersampling, LED gamma (`γ 2.2`) + black-floor cutoff, alpha premultiplication + pan/zoom hub framing, polar-native procedural presets, precomputed `PolarLut`, and collapsible Hardware Diagnostics (`CMD 0x01`/`0x02`)
- [x] **Phase 2:** Calibrated storage capacity & % full indicator (`#18b`), full on-device flash browser with replay & single delete (`#18`), local playlists/albums (`#21`), slideshow interval & deterministic random order (`#12`), GIF playback speed (`#13`), auto-sleep timeout (`#10`), rename light (`#5`), Hall-effect sensor fault alert (`#15`), multi-pattern GIF merger (`#22`), and offline Quick-Start & About sheet (`#29`)
- [ ] **Phase 3:** Circular wheel DIY canvas editor and optional Hall-sensor riding speedometer

## Build & Test

Requires JDK 21 and Android SDK Platform `37.2` (Android 17).

```powershell
# Run all pure-JVM and Android unit tests
./gradlew test testDebugUnitTest

# Run Android Lint (warnings treated as errors)
./gradlew lintDebug

# Build the Debug APK (app/build/outputs/apk/debug/app-debug.apk)
./gradlew :app:assembleDebug

# Build the R8-shrunk Release APK (app/build/outputs/apk/release/)
./gradlew :app:assembleRelease
```

### Publishing Signed Releases (GitHub Releases)

Every push to `First-pass` or `main` uploads a Debug APK artifact on the **Actions** tab ([ci.yml](.github/workflows/ci.yml)). Pushing any version tag (`v*`, e.g., `git tag v0.1.0-alpha && git push origin v0.1.0-alpha`) automatically runs all tests and lint, builds the R8-shrunk Release APK + SHA-256 checksum, and publishes a **GitHub Release** ([release.yml](.github/workflows/release.yml)).

To sign release APKs automatically in GitHub Actions (keep the keystore private — never commit `*.keystore` or `keystore.properties`):

```powershell
keytool -genkeypair -v -keystore spokecanvas-release.keystore -alias spokecanvas -keyalg RSA -keysize 2048 -validity 10000
[Convert]::ToBase64String([IO.File]::ReadAllBytes("spokecanvas-release.keystore")) | Set-Clipboard
```

Then add these 4 repository secrets under **GitHub → Settings → Secrets and variables → Actions**:
- `SPOKECANVAS_KEYSTORE_BASE64` — Base64-encoded keystore contents
- `SPOKECANVAS_KEYSTORE_PASSWORD` — Keystore password
- `SPOKECANVAS_KEY_ALIAS` — Key alias (e.g., `spokecanvas`)
- `SPOKECANVAS_KEY_PASSWORD` — Key password

## Re-running Local APK Analysis (Optional)

If you have your own copy of `com.lemaker.swaglight.apk` placed in `apk/` and unzipped into `unpacked/` (both ignored by `.gitignore`), you can regenerate the local `analysis/` outputs with Python 3.12+:

```powershell
python scripts/analyze_apk.py
python scripts/analyze_dex.py
python scripts/deep_audit.py > analysis/deep_audit.txt
python scripts/extract_features.py
```

## Acknowledgments & Trademark Notice

SpokeCanvas is an independent, clean-room open-source project created to preserve and extend the usability of **Swaglight** and **Balight** programmable bike wheel lights on modern Android phones after official app support ended.

- Credit to **LeMaker** (original Balight hardware and software platform) and **Swagtron** (Swaglight hardware and companion app `com.lemaker.swaglight`) for creating the original hardware this app interoperates with.
- *Swagtron*, *Swaglight*, *LeMaker*, and *Balight* are trademarks of their respective owners and are used here solely for factual compatibility identification. SpokeCanvas is not affiliated with, endorsed by, or supported by Swagtron or LeMaker.
- All source code, procedural presets, and documentation in this repository are original works licensed under [GPL-3.0](LICENSE). No proprietary APKs, firmware, source code, images, or audio from the original app are included or redistributed.

## License

GNU General Public License v3.0 — see [LICENSE](LICENSE).
