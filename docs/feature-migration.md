# SpokeCanvas — Complete Feature Migration List

This document inventories every feature present in the original `com.lemaker.swaglight` (v5.2.0) APK (derived from `classes.dex`, `AndroidManifest.xml`, `resources.arsc`, and `assets/`) and classifies each for a clean-sheet redesign.

---

## 0. Hardware Models in the Original App

The original app duplicated its main UI across **three hardware models** (selected via `BalightModeActivity` / `SettingBalightModeActivity`):

| Model Name (UI) | Internal Code | Transport / Protocol | Capabilities |
|---|---|---|---|
| **Swaglight Quad** | `S` (`BALIGHT_MODE_H_VERSION` / "Super") | BLE (`ffe0`/`ff00`) and/or Classic SPP (`0x1101`) | Full command set (`0x01`–`0x13`), multi-image/GIF storage, battery, speed/Hall sensor, sleep/wake, anti-theft lock & alarm, reverse display, brightness, play interval |
| **Swaglight Duo** | `M` (`BALIGHT_MODE_M_VERSION`) | BLE / Standard command set | Images/GIFs, brightness, play interval, sleep/wake, reverse display, on-device photo management, battery/riding stats (no map screen) |
| **Swaglight Ranger** | `L` (`BALIGHT_MODE_L_VERSION` / "Low") | BLE "Low Mode" (`E2`–`E5` opcodes) | Simpler polar/RGB pixel streaming (`parseLowModeImageData`, `assets/L/balight_data.properties`), brightness/play-gap/rename, no anti-theft lock or battery telemetry |

> **Primary target & Android baseline locked in:**
> - **Hardware:** **Swaglight Quad** (`S` / Super mode, BLE GATT). Protocol abstractions will stay clean so Duo (`M`) / Ranger (`L`) support can be added later without duplicating UI screens.
> - **Package ID:** `io.github.jeremiahcallahan.spokecanvas`
> - **SDK baseline:** `minSdk = 31` (Android 12+), targeting Android 17 (API 37) / latest stable SDK.
> - **Permissions baseline:** **Zero `INTERNET` permission** and **zero `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` permissions** — omit all pre-Android-12 Bluetooth permission branching and use only `BLUETOOTH_SCAN` (`neverForLocation`) + `BLUETOOTH_CONNECT`.

---

## 1. Tier 1 — Core Hardware & Control Features (Must-Have MVP)

Every feature required to pair, control, and push visuals to the lights completely offline.

| ID | Feature | Original Implementation | Redesign Plan & Notes |
|---|---|---|---|
| **C-01** | **BLE / Bluetooth Discovery & Pairing** | `BindGuideActivity`, `BleDeviceListActivity`, `DeviceListActivity` | **Unfiltered BLE scan** (discover any nearby BLE device — no hard MAC/name filter), bubbling likely matches (`0xFF00`/`0xFFE0` service, `Swaglight`/`Balight` name, or `00:15:83` MAC) to the top, rest sorted by RSSI, plus a "Show unnamed devices" toggle. Validate GATT service `0xFF00`/`0xFFE0` after connecting and fail fast & cleanly on unsupported devices. With `minSdk = 31`, omit `ACCESS_*_LOCATION` and use only `BLUETOOTH_SCAN` (`neverForLocation`) + `BLUETOOTH_CONNECT`. |
| **C-02** | **3-Color Pairing Verification Flow** | `BindGuideActivity` (`BalightLedView`, `CirclePaint`) | Original flow: hold power button 5s → light shows 3 color segments (red/green/blue/black) → user taps matching ring colors in app to identify & bind that unit. Verify whether your hardware requires this match or if direct BLE scan+connect works. |
| **C-03** | **Front & Rear Wheel Device Slots** | `DeviceListActivity`, `BalightActivity` (`leftBicycleBtn` / `rightBicycleBtn`), SQLite `device` table | Manage multiple paired lights assigned to **Front Wheel** and **Back Wheel** slots; quick-switch active wheel connection and show online/offline status. |
| **C-04** | **Device Handshake & Info Query** | `BluetoothServiceImp` (`CMD 0x01` Init, `CMD 0x02` GetDeviceInfo) | Query hardware capabilities (`mainVersion`, `minVersion`, `maxPdu`, `firstLEDOffSetCenter`, `ledNumPerLightBar`, `regCovNum`, `maxFrameCount`, `devContainerCapacity`), battery level, sleep/lock status, and list of stored image IDs. **Skip `CMD 0x13` + online `api.balight.com/ClipInfo/isClipInfoExit.do` DRM check!** |
| **C-05** | **Image & GIF Polar Encoding Pipeline** | `BalightObject` (`decodeAlbumPhotos`, `parseLowModeImageData`, `alterLowerPictureBrightNess`), `BitmapEncode` | Convert PNG/JPG/BMP/GIF frames into the radial/polar LED spoke bitmap format expected by the wheel light (`6868 ... 16` framed packets, chunked to `maxPdu` / BLE MTU). |
| **C-06** | **Upload & Play Media on Light** | `BalightObject` (`openStream`, `postNextStream`, `rePostStream`, `closeStream`, `playRes`), `Utils.buildRequestSendRes`/`buildOpenRes`/`buildTransRes*`/`buildCloseRes`/`buildPlayRes` | Reliable chunked transfer with progress indicator, automatic packet retry/timeout recovery, and instant "Play" command (single image, GIF, or playlist in custom/random order). |
| **C-07** | **On-Device Storage Capacity & Flash Manager** | `DevPhotoMngActivity` (`CMD 0x02`, `CMD 0x0A` DelRes, `CMD 0x08`/`0x09` PlayRes) | **Phase 1 (MVP):** Handle `EDEV_STORE_SPACE` (`0x06`) and provide **Delete item / Clear all storage (`CMD 0x0A`)**. **Phase 2:** Display calibrated storage capacity & percentage full indicator (`used / 18` slots, remaining `devContainerCapacity`, `maxFrameCount` from `CMD 0x02`), plus full stored-item gallery to browse and replay cached items without re-uploading. |
| **C-08** | **Brightness Control** | `BrightnessSettingActivity`, `PlayGapBriNesActivity` | Adjust LED brightness percentage (including Sun Light / Night Light presets). Note: for Low Mode (`L`), brightness is applied when encoding pixel data (`alterLowerPictureBrightNess`). |
| **C-09** | **Picture Interval / Play Gap & GIF Speed** | `PlayGapSettingActivity`, `PlayGapBriNesActivity` | Configure slideshow interval (seconds/milliseconds) and GIF frame rate, plus playback order (**Custom order** vs **Random play**). |
| **C-10** | **Sleep / Wake Control** | `SleepSettingActivity`, `RidingActivity` (`CMD 0x0B` Dormant, `CMD 0x0C` Wakeup, `CMD 0x11` ConfigSleepMode) | Put light into standby/sleep, wake it up, and configure auto-sleep timeout interval. |
| **C-11** | **Reverse / Mirror Display** | `ReverseSettingActivity` | Flip/mirror displayed images depending on which side of the wheel the light bar is mounted on. |
| **C-12** | **Anti-Theft Lock & Movement Alert** *(Quad/S)* | `HomeActivity` (`CMD 0x06` Lock, `CMD 0x07` Unlock, `CMD 0x0F` Alert, `balight_alert.mp3`) | **Dropped.** Omit anti-theft lock/alarm and background BLE monitoring (keeps permissions and lifecycle minimal with zero foreground services or alarm audio). |
| **C-13** | **Rename & Unpair Device** | `ChgDevNameActivity` (`CMD 0x0D` / `E5` ChangeDevName) | Change the Bluetooth advertised nickname (max 25 chars) or unpair/forget a light. |

### Bluetooth Protocol Command Reference (Extracted from `Utils.java` & `BluetoothServiceImp.java`)

All frames use header `0x68 0x68`, checksum, and trailer `0x16` (`Utils.makeFrame`).

| Opcode (Hex) | Command Method (`Utils`) | Direction / Purpose |
|---|---|---|
| `01` | `buildInitDevice` / `parseInitDevice` | Initialize session & negotiate firmware/protocol version |
| `02` | `buildGetDeviceInfo` / `parseGetDeviceInfo` | Read LED geometry, flash capacity, battery, lock/sleep state, stored IDs |
| `03` / `E3` | `buildTransRes*` / `buildTransRes*Low` | Transfer image/GIF data chunks (Standard vs Low mode) |
| `04` / `E2` | `buildOpenRes` / `buildOpenResLow` | Open resource stream before uploading an image/GIF |
| `05` / `E4` | `buildCloseRes` / `buildCloseResLow` | Close resource stream after final chunk |
| `06` | `buildLock` / `parseLock` | Enable anti-theft lock |
| `07` | `buildUnLock` / `parseUnLock` | Disable anti-theft lock |
| `08` | `buildRequestSendRes` / `parseRequestSendRes` | Request / check which image IDs already exist on device before sending |
| `09` | `buildPlayRes` / `parsePlayRes` | Play specific image/album IDs (order/random, play gap) |
| `0A` | `buildDelRes` / `parseDelRes` | Delete one or all stored image IDs from device |
| `0B` | `buildDormaintDev` / `parseDormaintDev` | Put device into sleep/dormant mode |
| `0C` | `buildWakeupDev` / `parseWakeupDev` | Wake device from sleep |
| `0D` / `E5` | `buildChangeDevName` / `buildChangeDevNameLow` | Rename device (Standard vs Low mode) |
| `0F` | `CMD_DEVICE_ALERT` (`HomeActivity`) | Device → Phone anti-theft alarm notification |
| `10` | `parseDeviceSpeedInfo` | Device → Phone Hall-effect wheel speed telemetry |
| `11` | `buildConfigSleepMode` / `parseConfigSleepMode` | Configure auto-sleep timeout |
| `13` | `buildGetClipId` / `parseGetClipId` | Read hardware clip ID *(used by legacy online DRM check — likely unnecessary)* |

---

## 2. Tier 2 — Local Media & Creative Features (Nice-to-Have)

Features that enrich creating and organizing graphics for the wheel lights.

| ID | Feature | Original Implementation | Redesign Plan & Notes |
|---|---|---|---|
| **M-01** | **Built-in Theme Presets (Procedural)** | `assets/balight_theme_*.png`, `default_*.gif`, `assets/M/*`, `assets/L/*`, `BalightDefaultPhoto.c` | **Generate all starter presets directly in pure Kotlin code inside `:imaging`** (e.g., rainbow spirals, pulsing rings, pinwheels, starbursts, neon stripes, safety strobes) — completely replacing all original `.png` and `.gif` vendor files with zero bundled proprietary media. |
| **M-02** | **Import Local Images & GIFs** | `HomeActivity` / `BalightActivity` (`ACTION_PICK` / `GET_CONTENT`, 1 MB GIF check) | Replace brittle legacy file-path cursor code with the modern Android **Photo Picker** / `ACTION_OPEN_DOCUMENT`, supporting PNG, JPG, WebP, and animated GIFs with automatic resizing. |
| **M-03** | **Local Albums / Playlists** | `AlbumListActivity`, `AlbumSelectActivity`, SQLite `albumRecord` & `albumItemRecord` (max 8 photos/album) | Group favorite images/GIFs into named playlists (e.g., "Night Commute", "Group Ride") for one-tap upload to a wheel. |
| **M-04** | **Multi-Photo to GIF Merger** | `BalightActivity` (`mergeBtnLayout`), `GifMaker`, `AnimatedGifMaker`, `LZWEncoder`, `NeuQuant` | Select multiple still images and combine them into an animated GIF with configurable frame delay. |
| **M-05** | **DIY Paint & Text Editor** | `PainToolsActivity`, `paintpad/*` (Plain/Blur/Emboss/Text pens, Eraser, Shapes: Line/Curve/Circle/Oval/Rect/Square/Heart/Star, Undo/Redo, Hue/Sat/Lum sliders, Mirror, Color Picker) | Rebuild as a streamlined **circular wheel-canvas editor** (so you draw directly inside a wheel-shaped mask with center hub cutout!), supporting brush, basic shapes, curved/radial text, mirror symmetry, and undo/redo. |
| **M-06** | **Camera Capture & Crop** | `CameraActivity`, `HomeActivity.cropPhoto` | Replace custom deprecated `android.hardware.Camera` activity with a simple system camera intent + circular crop tool (or drop if Photo Picker suffices). |
| **M-07** | **Mega-GIF Mode & Uniform Frame Sampling** | *(New — not in original app)* | **Mega-GIF Mode:** Optional full-flash mode that clears on-device flash (`CMD 0x0A` with confirmation), slices a long GIF into consecutive `maxFrameCount`-frame chunks (6 frames/chunk on Quad `v1.2`) filling the entire empty `devContainerCapacity` (measured in 14.4 KB frames), and plays them back-to-back via `CMD 0x09` (`intervalMs = chunkFrames × playGapMs`). **Uniform Frame Sampling:** Evenly sample frames across the full GIF loop (scaling `playGapMs`, `>= 200 ms`) instead of truncating after `maxFrameCount`. |

---

## 3. Tier 3 — Riding Computer & Telemetry Features (Optional)

Features from the original "Riding" tab (`RidingActivity`, `RidingMActivity`, `RidingLActivity`, `GPSService`, `GPSMNG`, `SpeedMng`).

| ID | Feature | Original Implementation | Redesign Plan & Notes |
|---|---|---|---|
| **R-01** | **Battery Level Display** | `RidingActivity` / `RidingMActivity` (`showBetteryViewLevel`, from `CMD 0x02`) | Show battery percentage right on the main device card/header instead of burying it in a separate Riding tab. |
| **R-02** | **Speedometer (Wheel Hall Sensor)** | `Riding*Activity`, `GPSService` (`LocationManager`), `Utils.parseDeviceSpeedInfo` (`CMD 0x10`) | Display current speed, max speed, distance, and elapsed ride time using **only the wheel Hall-effect sensor (`CMD 0x10`)** — drop phone `GPSService` completely so the app never requests any location permissions. |
| **R-03** | **Local Ride History** | SQLite `runData`, `runSpeed`, `gps` tables (`BlueLockProvider`) | **Dropped.** Omit ride history database/logging to keep the app simple and focused on light control. |
| **R-04** | **Ride Route Map** | `RidingActivityMapFragment` (AMap Chinese maps) | **Drop AMap.** Either omit maps completely (most riders use Strava/Komoot/Google Maps) or, if wanted later, use **MapLibre / OpenStreetMap** with zero telemetry. |

---

## 4. Tier 4 — Legacy / Dead Features to DROP

Do **not** migrate any of the following:

- **Online Clip Verification DRM (`BluetoothServiceImp.VerifyClipInfo` → `api.balight.com/ClipInfo/isClipInfoExit.do`)** — Dead server; actively breaks pairing of fresh devices if kept.
- **User Accounts & Auth (`LoginActivity`, `RegisterActivity`, `ForgetPasswordActivity`, `UserProfileActivity`)** — Dead `api.balight.com` backend; zero reason for an account to control local bike lights.
- **Cloud Photo Gallery (`CloundPhotoActivity`, `CloundPhotoAdapter`, `com.xckevin.download`)** — Dead `api.balight.com` gallery server.
- **Feedback Form (`FeedbackActivity`) & Remote Help/Terms WebViews (`HelpActivity`, `AgreementActivity` → `47.88.29.124`)** — Dead endpoints; replace with a concise built-in offline Help/Quick-Start modal if desired.
- **Social Sharing & OAuth (`cn.sharesdk.*`, `com.mob.*`, `ShareSDK.xml`, `WXEntryActivity`)** — Invasive telemetry SDK; use standard Android `Intent.ACTION_SEND` if sharing is ever needed.
- **AMap / AutoNavi SDK (`com.amap.*`, `com.loc.*`, `APSService`)** — Heavy Chinese mapping SDK with dynamic DEX loading and telemetry.
- **In-App APK Self-Updater (`HomeActivity.checkUpdateNew` / `UpdateApk.xml` & dead `com.umeng.update.*` manifest entries)** — Security risk and obsolete.
- **Unused `SYSTEM_ALERT_WINDOW`, `GET_TASKS`, `MOUNT_UNMOUNT_FILESYSTEMS` permissions & Android 4.x/KitKat workarounds.**
- **Duplicated Model Activities (`Balight/M/L`, `Riding/M/L`, `Settings/S/M/L`)** — Replace with one data-driven UI that adapts cleanly to the connected device's capability flags.

---

## 5. High-Value Modernization Upgrades (Beyond the Original App)

- **Clean-Room Built-in Assets (Zero Proprietary Media):**
  - Replace all original `.png` and `.gif` theme assets with **pure-Kotlin procedural preset generators** inside `:imaging`.
  - Anti-theft alarm (`balight_alert.mp3`) is dropped altogether — zero audio assets or background services needed.
- **Live Spinning-Wheel POV Preview:** Simulate how an image/GIF will actually look on a spinning bicycle wheel (with inner hub dead-zone and actual LED count) *before* spending seconds uploading it over BLE.
- **100% Offline-First, Zero-Network Permission:** Declare **no `INTERNET` permission at all** in the redesigned app — guaranteeing privacy by construction.
- **Reliable BLE State Machine:** Proper GATT operation queue, MTU negotiation, disconnect/auto-reconnect handling, and clear transfer progress/cancel controls (fixing the flaky `Thread.sleep` loops in the original `BluetoothLeService`).
- **Night-Mode / Glove-Friendly UI:** High-contrast dark theme with large tap targets for adjusting lights outdoors at night.

### 5A. `:imaging` Polar Encoder / Decoder Enhancements *(After Validating Baseline Functionality)*

Keep the Phase 1 wire bit-packing layer (`PolarFrame ↔ ByteArray(14400)`) 100% faithful to the Quad firmware first. Once live upload & spinning-wheel rendering are validated on physical hardware, implement these quality, preview, and performance upgrades inside `:imaging`:

| ID | Enhancement | Improvement Over Legacy `Balight.encodeImagePattern` |
|---|---|---|
| **I-01** | **Exact Polar Decoder + Live POV Simulator** | Implement the inverse decoder (`ByteArray(14400) → PolarFrame[100][47]`) for bit-exact round-trip TDD (`decode(encode(frame)) == frame`) and a live Compose spinning-wheel preview rendered directly from the encoded bytes (with hub cutout and orientation). |
| **I-02** | **Full-Res Polar-Wedge Supersampling** | Sample directly from the full-resolution source image across each `(Δθ, Δr)` LED wedge instead of pre-shrinking to `132×132` with 4-pixel sampling — dramatically sharper text, logos, and outer-rim diagonals. |
| **I-03** | **Gamma Correction & Black-Floor Cutoff** | Add sRGB → linear LED PWM gamma correction (`γ ≈ 2.2`) plus a black-floor threshold (snapping near-black pixels to `0` so LEDs turn completely off) for richer colors, crisper floating POV art, and better battery life (keeping `0.30` as the safe default brightness cap). |
| **I-04** | **Alpha / Transparency & Circular Hub Framing** | Treat transparent PNG/GIF pixels (`alpha == 0`) as LED-off (`0,0,0`) with black premultiplication, plus pan/zoom framing inside a circular wheel mask showing the `19`-unit inner hub dead-zone. |
| **I-05** | **Polar-Native Procedural Presets** | Evaluate procedural presets directly in `(spoke, led, frame)` polar coordinates (zero square-to-polar rasterization blur) for razor-sharp rings, spirals, pinwheels, and safety strobes. |
| **I-06** | **Precomputed LUT & Flat Bit-Packing** | Precompute the `(100 × 47)` polar sampling lookup table once per geometry and pack directly into a flat `ByteArray(14400)` with zero inner-loop trig/allocations (< 1 ms per frame for fast GIF encoding and live preview). |

---

## 6. Recommended Build Phases

1. **Phase 0 — Hardware, Protocol & Offline-Impact Verification** *(Complete — static extraction & live Swaglight Quad `v1.2` hardware verification passed; see [`docs/protocol.md`](protocol.md))*
   - [x] Enumerated all services/features impacted by omitting `android.permission.INTERNET` and `ACCESS_*_LOCATION` (0 core Quad features impacted; `mainVersion == 1` skips `CMD 0x13` / `api.balight.com` entirely).
   - [x] Extracted exact Swaglight Quad (`S`) byte layouts, GATT UUIDs (`0xFF00`/`0xFF01`/`0xFF02`), framing (`6868 ... 16`), checksums, conditional AES-128-ECB layer, commands (`0x01`–`0x13`), 3-color pairing name-filter logic, golden byte vectors, and 4-blade polar pixel encoder (`14,400` bytes) into [`docs/protocol.md`](protocol.md).
   - [x] Verified the 4-item physical Quad checklist live (`balight032` visible under `neverForLocation`, `Swaglight Quad · v1.2 · AES` confirmed, standard `CMD 0x03` checksum accepted, and pattern upload + LED display verified).
2. **Phase 1 — Minimal Working Controller (MVP & Hardware Validation)**
   - Features: `C-01`, `C-03`, `C-04`, `C-05` (baseline firmware-faithful polar encoder), `C-06`, `C-07` (**MVP:** delete/clear light flash via `CMD 0x0A`), `C-08`, `C-10`, `M-01` (baseline pure-Kotlin procedural presets in `:imaging`), `M-02`.
   - Connect to light, show battery/device info, clear/delete light flash, toggle sleep/brightness, generate a procedural preset or pick a local image/GIF, encode & upload, and validate end-to-end display on the physical Quad.
3. **Phase 1.5 — `:imaging` Polar Pipeline Improvements *(Post-Validation)***
   - Features: `I-01`–`I-06` (exact polar decoder + live POV simulator, polar-wedge supersampling, gamma + black-floor cutoff, alpha/hub framing, polar-native procedural presets, precomputed LUT).
4. **Phase 2 — Full Device & Library Management**
   - Features: `C-02` (if hardware needs it), `C-07` (storage capacity & % full indicator + full stored-item browser & replay), `C-09`, `C-11`, `C-13`, `M-03`, `M-04`.
   - Storage capacity / % full gauge, full on-device flash browser, playlists/albums, slideshow intervals, reverse display, rename, and GIF merger.
5. **Phase 3 — Creative, Mega-GIF & Riding Extras**
   - Features: `M-07` (**Mega-GIF Mode** full-flash chained 6-frame segments + **uniform even-interval GIF frame sampling**), `M-05` (circular wheel DIY editor + live POV preview), `R-01`–`R-02` (battery & live wheel Hall-sensor speedometer).
   - **Mega-GIF Mode Design Spec (`M-07`):**
     - **Hardware facts (live-verified on `Balight032` v1.2):** `maxFrameCount = 6` frames per single `CMD 0x08` GIF; `devContainerCapacity` counts remaining `14,400`-byte frames (verified `7 → 3` after uploading 4-frame `Pulse Rings`); each `CMD 0x05` flash commit takes `~706–780 ms`.
     - **Pure-JVM `:imaging` / `:core` pipeline:**
       1. Add deterministic `sampleFramesEvenly(frames, targetCount)` in `:imaging` that preserves full animation loop coverage and scales per-frame `delayMs` proportionally (clamped to `>= 200 ms` firmware minimum).
       2. Add `planMegaGifSegments(frames, maxFramesPerGif, maxTotalFrames)` in `:core` that partitions the sampled frames into consecutive segments of size `<= maxFramesPerGif` (e.g., 6 + 6 + … up to empty-flash `devContainerCapacity`, capped at `18` slots).
       3. Upload flow: prompt user to confirm clearing existing light storage (`CMD 0x0A`), read refreshed empty `devContainerCapacity`, upload each segment via `CMD 0x08`/`0x04`/`0x03`/`0x05`, and launch seamless sequential playback via `CMD 0x09` (`PlayRes`, `randomize = false`, `intervalMs = maxFramesPerGif * effectivePlayGapMs`).
       4. UI: show a **Mega-GIF (Use Full Flash)** toggle + estimated frame budget & upload time (~4.9 s/frame) whenever an imported GIF has more frames than `state.maxFrameCount`, plus a live POV preview showing the evenly sampled full-loop animation.
6. **Phase 5 — Companion MCP Integrations *(Standalone Desktop / CLI Server — Android App Stays 100% Offline)***
   - Separate companion MCP server reusing pure-JVM `:protocol` and `:imaging` modules (preserving zero `INTERNET` permission in the Android APK):
     - Prompt-to-Wheel-Art pattern/GIF generator tools (`#37`),
     - Interactive spinning-wheel POV simulator MCP App widget (`#38`),
     - Direct desktop BLE light controller tools (`#39`),
     - Coordinated Front + Rear offline theme pack composer (`#40`),
     - Live hardware diagnostics & protocol frame inspector (`#41`).
