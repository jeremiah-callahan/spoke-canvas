# SpokeCanvas

An independent, open-source, offline-first Android app rebuilt from the ground up to keep **Balight** and **Swaglight** programmable bike wheel lights (starting with the **Swaglight Quad**) working cleanly on modern Android phones.

> **Disclaimer:** SpokeCanvas is an unofficial community project licensed under [GPL-3.0](LICENSE). It is not affiliated with, endorsed by, or associated with Swagtron or LeMaker. No proprietary APKs, firmware, or vendor media assets are distributed in this repository.

## Goals

- **100% offline & private:** Zero `INTERNET` permission, zero accounts, zero analytics/ad/map SDKs, and no dead cloud DRM checks.
- **Modern Android native:** Kotlin + Jetpack Compose with Android 12+ `BLUETOOTH_SCAN` (`neverForLocation`) / `BLUETOOTH_CONNECT` permissions and a clean coroutine-driven BLE GATT queue.
- **Test-driven & hardware-isolated:** Pure JVM protocol, polar pixel encoding, and transfer state-machine modules verified with golden byte-vector tests and a fake BLE peripheral.

## Repository Layout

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
- [x] **Phase 0:** Reverse-engineered exact Swaglight Quad BLE packet format, checksums, AES switch, polar pixel encoder, golden test vectors, and exhaustive offline/no-location impact matrix ([`docs/protocol.md`](docs/protocol.md)) *(live hardware verification checklist pending physical Quad test)*
- [ ] **Phase 1 (MVP):** Android project scaffold (pure JVM `:protocol`, `:imaging`, `:core` + Android `:ble`, `:app`), connect/handshake, battery/sleep/brightness, and single image/GIF upload
- [ ] **Phase 2:** On-device flash manager, playlists/albums, slideshow interval, reverse display, rename, anti-theft lock/alert, GIF merger
- [ ] **Phase 3:** Circular wheel DIY canvas editor, live spinning-wheel POV preview, and optional Hall-sensor riding dashboard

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
