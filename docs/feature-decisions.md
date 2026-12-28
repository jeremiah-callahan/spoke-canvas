# SpokeCanvas — Feature Decision List (#1–#41)

Complete inventory of every feature discovered in the decompiled `com.lemaker.swaglight` (v5.2.0) APK, plus new SpokeCanvas upgrades. Edit the **Decision** column below to lock in what we keep, defer, or drop before starting Phase 1.

> **Reference:** For technical protocol details see [`docs/protocol.md`](protocol.md); for detailed implementation notes see [`docs/feature-migration.md`](feature-migration.md).

---

## A. Bluetooth, Pairing & Device Management

| # | Feature | Original App Notes | Suggested Status | Decision |
|---|---|---|---|---|
| **1** | **BLE Device Discovery & Scan List** | Unfiltered BLE scan (discover any nearby BLE device — no hard MAC/name filter), bubbling likely lights (`0xFF00`/`0xFFE0` service, `Swaglight`/`Balight` name, or `00:15:83` MAC) to the top, rest sorted by RSSI, with a "Show unnamed devices" toggle. Fails fast & cleanly if a non-light lacks GATT service `0xFF00`/`0xFFE0`. Uses only Android 12+ `BLUETOOTH_SCAN` (`neverForLocation`) + `BLUETOOTH_CONNECT`. | Keep (MVP) | _Keep (MVP)_ |
| **2** | **3-Color Pairing Visual Helper** | Original forced a 3-page wizard; decoded as a name filter (`R=1, G=2, B=3, Black=0`). Show a small 3-color badge next to each scanned light instead of a wizard. | Modify (Phase 2) | _TBD_ |
| **3** | **Front & Rear Wheel Slots** | Pair and switch between a Front Wheel light and a Back Wheel light | Keep (MVP) | _TBD_ |
| **4** | **Handshake & Device Info (`CMD 0x01`/`0x02`)** | Reads firmware version (auto-selects plaintext vs AES-128-ECB), LED geometry (`47` LEDs), battery, lock/sleep state, and stored IDs | Keep (MVP) | _TBD_ |
| **5** | **Rename Paired Light (`CMD 0x0D`)** | Change light's Bluetooth nickname (up to 25 chars) | Keep (Phase 2) | _TBD_ |
| **6** | **Unpair / Forget Light** | Remove saved wheel assignment | Keep (MVP) | _TBD_ |
| **7** | **Model Selector (Quad / Duo / Ranger)** | Original asked user to pick model manually; `CMD 0x01` reports `mainVersion` (`1`=Quad, `2`=Duo, `3`=Ranger) automatically | Auto-detect (MVP) *(Quad first)* | _TBD_ |

---

## B. Light Controls & Hardware Settings

| # | Feature | Original App Notes | Suggested Status | Decision |
|---|---|---|---|---|
| **8** | **LED Brightness Slider** | Percentage slider + Sun Light / Night Light presets (applied during polar encoding, default safe cap `0.30`) | Keep (MVP) | _TBD_ |
| **9** | **Sleep / Wake Manual Toggle (`CMD 0x0B`/`0x0C`)** | Put light into standby or wake it up remotely | Keep (MVP) | _TBD_ |
| **10** | **Auto-Sleep Timeout (`CMD 0x11`)** | Enable/disable auto-sleep + timeout in seconds (min 30s) | Keep (Phase 2) | _TBD_ |
| **11** | **Reverse / Mirror Display** | Flips image & bit-order depending on which side of the wheel the light is mounted on | Keep (Phase 2) | _TBD_ |
| **12** | **Slideshow Interval & Order (`CMD 0x09`)** | Picture interval (sec/ms) + Custom vs Random playback order | Keep (Phase 2) | _TBD_ |
| **13** | **GIF Playback Speed (`CMD 0x08`)** | Frame delay / speed setting for uploaded GIFs | Keep (Phase 2) | _TBD_ |
| **14** | **Anti-Theft Lock & Movement Alarm (`CMD 0x06`/`0x07`/`0x0F`)** | Lock/unlock wheel and phone movement alarm (required background BLE monitoring & alarm audio) | Drop | _Drop (locked)_ |
| **15** | **Hall-Effect Sensor Fault Alert (`CMD 0x12`)** | Shows a warning if the wheel magnet sensor isn't detected | Keep (Phase 2) | _TBD_ |

---

## C. Media Upload & On-Device Flash Storage

| # | Feature | Original App Notes | Suggested Status | Decision |
|---|---|---|---|---|
| **16** | **Single Image Upload & Instant Play** | Polar-encode (`14,400` B), check cache (`CMD 0x08`), stream 1000 B chunks (`CMD 0x04`/`0x03`/`0x05`), play (`CMD 0x09`) with progress & cancel | Keep (MVP) | _TBD_ |
| **17** | **Animated GIF Upload & Play** | Multi-frame upload using the same stream pipeline | Keep (MVP) | _TBD_ |
| **18** | **On-Device Clear / Delete Storage (`CMD 0x0A`)** | Delete individual stored items or clear all flash memory on the light, with clean recovery if firmware returns `EDEV_STORE_SPACE` (`0x06`). *(Full browse & replay of stored items without re-uploading stays Phase 2.)* | Keep (MVP) | _Keep (MVP)_ |
| **18b** | **Storage Capacity & Percentage Full Indicator *(New)*** | Display on-device flash usage (`used / 18` slots, remaining `devContainerCapacity`, `maxFrameCount`, and % full bar) from `CMD 0x02` *(calibrate % formula against physical Quad `CMD 0x02` response during Phase 1 validation)* | Keep (Phase 2) | _Keep (Phase 2)_ |

---

## D. Local Library & Creative Tools

| # | Feature | Original App Notes | Suggested Status | Decision |
|---|---|---|---|---|
| **19** | **Built-In Starter Presets (Procedural)** | Pure-Kotlin generated presets inside `:imaging` — replaces all original `.png`/`.gif` vendor themes | Keep (MVP) | _TBD_ |
| **20** | **Import Local Photos & GIFs** | Modern Android Photo Picker (PNG/JPG/WebP/GIF, zero broad storage permissions) | Keep (MVP) | _TBD_ |
| **21** | **Local Albums / Playlists** | Named playlists (up to 8 items) to push a whole set in one tap | Keep (Phase 2) | _TBD_ |
| **22** | **Multi-Photo → GIF Merger** | Combine multiple still images into one animated GIF | Optional (Phase 2) | _TBD_ |
| **23** | **DIY Circular Wheel Paint & Text Editor** | Original had pens (plain/blur/emboss), eraser, 8 shapes, text (≤8 chars), color picker, hue/sat/lum sliders, mirror, undo/redo | Optional (Phase 3) | _TBD_ |
| **24** | **In-App Camera Capture & Crop** | Original had a custom `CameraActivity`; can replace with a system camera intent + circular crop, or rely solely on Photo Picker | Optional / Drop | _TBD_ |

---

## E. Riding Dashboard & Telemetry

| # | Feature | Original App Notes | Suggested Status | Decision |
|---|---|---|---|---|
| **25** | **Battery Gauge (`CMD 0x02`)** | 2S Li-ion voltage (`6.4V`–`8.2V`) shown right on the main connected-device card | Keep (MVP) | _TBD_ |
| **26** | **Wheel Speedometer / Trip Stats (`CMD 0x10`)** | Current speed, max speed, distance, duration from the light's Hall-effect sensor (zero GPS) | Optional (Phase 3) | _TBD_ |
| **27** | **Local Ride History Log** | Saves past rides (start/end time, distance, max speed) in local DB | Drop | _Drop (locked)_ |
| **28** | **Phone GPS (`GPSService`) & Ride Map (`AMap`)** | Required location permissions + Chinese AMap SDK | Drop | _Drop (locked)_ |

---

## F. Utility & Legacy Screens

| # | Feature | Original App Notes | Suggested Status | Decision |
|---|---|---|---|---|
| **29** | **About & Offline Quick-Start Sheet** | App version, GPL-3.0 license, hardware troubleshooting (replaces dead remote WebView `HelpActivity` / `AgreementActivity`) | Keep (Minimal) | _TBD_ |
| **30** | **4-Page Marketing Onboarding Carousel** | Legacy promo slides ("Light up your cool trip", "Nearby Friends") | Drop | _TBD_ |
| **31** | **Online Clip DRM Check (`CMD 0x13` + `api.balight.com`)** | Already skipped for Quad (`mainVersion == 1`); dead server | Drop | _Drop (locked)_ |
| **32** | **Accounts / Login / Register / Profile** | Dead `api.balight.com` backend | Drop | _Drop (locked)_ |
| **33** | **Cloud Photo Gallery** | Dead `api.balight.com` backend | Drop | _Drop (locked)_ |
| **34** | **Social Sharing (`ShareSDK` / MobTech)** | Invasive telemetry SDK; if sharing is ever wanted, use standard Android share sheet | Drop | _Drop (locked)_ |
| **35** | **Feedback Form & In-App APK Updater** | Dead `api.balight.com` & unreachable `UpdateApk.xml` | Drop | _Drop (locked)_ |

---

## G. New SpokeCanvas Improvements *(Not in Original App)*

| # | Feature | Notes | Suggested Status | Decision |
|---|---|---|---|---|
| **36** | **`:imaging` Polar Pipeline Upgrades (`I-01`–`I-06`)** | Exact polar decoder + live spinning-wheel POV simulator, polar-wedge supersampling, gamma + black-floor cutoff, alpha/hub framing, polar-native presets, precomputed LUT | Keep (Phase 1.5 — post-validation) | _Keep (locked)_ |
| **36b** | **Mega-GIF Mode & Smart Frame Sampling *(New)*** | **Mega-GIF Mode:** Clear on-device flash (`CMD 0x0A`, with user confirmation) and automatically slice a long GIF into consecutive `maxFrameCount`-sized segments (e.g., 2–3 × 6-frame chunks up to full empty `devContainerCapacity` frames) chained seamlessly via `CMD 0x09` (`intervalMs = segmentFrames × playGapMs`) to dedicate the entire flash memory to one long animation. **Smart Frame Sampling:** Uniformly sample evenly spaced frames across the full GIF loop (scaling `playGapMs`, clamped `>= 200 ms`) instead of truncating with `.take(maxFrameCount)`. | Keep (Phase 3) | _Keep (Phase 3)_ |

---

## H. Phase 5 — Companion MCP Integrations *(Standalone Desktop / CLI Server)*

> **Offline Android Invariant Preserved:** All MCP servers live in a **separate companion desktop/CLI module** (reusing our pure-JVM `:protocol` and `:imaging` libraries) — never inside the Android APK, so the phone app keeps **zero `INTERNET` permission** permanently.

| # | Feature | Ideas & Capabilities | Suggested Status | Decision |
|---|---|---|---|---|
| **37** | **Prompt-to-Wheel-Art MCP Server** | Expose tools (`generate_wheel_pattern`, `encode_image_to_wheel`) so an AI agent can turn natural-language prompts (e.g., *"neon cyberpunk dragon animation for my Quad"*) into polar-native stills/GIFs encoded directly via `:imaging`. | Idea (Phase 5) | _TBD_ |
| **38** | **Interactive POV Wheel Simulator MCP App** | MCP App UI widget that renders a live spinning-wheel POV canvas directly inside MCP clients (Antigravity, Claude Desktop, etc.) with simulated RPM, brightness, hub dead-zone, and reverse/mirror controls before uploading. | Idea (Phase 5) | _TBD_ |
| **39** | **Direct Desktop BLE Light Controller MCP Tools** | Control a Swaglight Quad directly from a PC/laptop's Bluetooth radio via MCP (`scan_lights`, `get_device_info`, `upload_pattern`, `set_sleep`, `clear_flash`) — e.g., *"Check battery on both wheels and push the starburst pattern to Rear Wheel."* | Idea (Phase 5) | _TBD_ |
| **40** | **Coordinated Front + Rear Theme Pack Composer** | Agent tool that designs matching Front/Rear wheel playlists (e.g., holiday rides, group rides, high-vis night commute) and exports a local offline pack (`.zip` / folder) the Android app imports via Android's document picker. | Idea (Phase 5) | _TBD_ |
| **41** | **Hardware Diagnostics & Protocol Inspector MCP** | MCP tools to read live `CMD 0x01`/`0x02` telemetry (firmware version, battery voltage, flash slot usage, Hall sensor health), decode raw hex frames, and run automated `FakeSwaglightPeripheral` or hardware golden-vector checks. | Idea (Phase 5) | _TBD_ |
