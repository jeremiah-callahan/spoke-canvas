# Swaglight Quad (`S` / Super Mode) — BLE Protocol & Offline Impact Specification

> **Provenance:** Extracted directly from Dalvik bytecode disassembly of `com.lemaker.swaglight` v5.2.0 (`unpacked/classes.dex`) via [`scripts/disassemble_protocol.py`](../scripts/disassemble_protocol.py). Every opcode, offset, key, and formula below traces directly to verified bytecode instructions.

---

## 1. Exhaustive Offline & Zero-Location Impact Matrix

SpokeCanvas omits **`android.permission.INTERNET`**, **`ACCESS_FINE_LOCATION`**, and **`ACCESS_COARSE_LOCATION`** completely (`minSdk = 31`, using only `BLUETOOTH_SCAN` with `neverForLocation` + `BLUETOOTH_CONNECT`).

An exhaustive bytecode scan of all 499 first-party classes in `com.lemaker.swaglight.*` (`scripts/disassemble_protocol.py` → local `analysis/offline_location_impact.txt`) confirmed **every** class that touched network or location APIs:

### 1A. Features Impacted by Omitting `android.permission.INTERNET`

| Original Class / Service | Network Dependency | Impact on Swaglight Quad Control | SpokeCanvas Disposition |
|---|---|---|---|
| `BluetoothServiceImp$7` (`VerifyClipInfo`) | `http://api.balight.com/balight/ClipInfo/isClipInfoExit.do` | **None for Quad!** Bytecode in `BluetoothServiceImp.doWidthData()` (`0078..0088`) already skips `CMD 0x13` when `mainVersion == 1` (Quad) and goes straight to `CMD 0x02` (`GetDeviceInfo`). | **Bypassed.** Never call `CMD 0x13` or any remote clip check. |
| `LoginActivity`, `RegisterActivity`, `ForgetPasswordActivity`, `Utils$2` (`updateHeadPhoto`) | `http://api.balight.com/balight/user/*`, ShareSDK OAuth (`WXEntryActivity`) | None — accounts were only used for cloud gallery / feedback. | **Dropped.** Zero accounts, 100% local. |
| `CloundPhotoActivity`, `CloundPhotoAdapter`, `BalightApplication` (`DownloadManager`), `ImgObject` | `http://api.balight.com/balight/photo/*`, `com.xckevin.download` | None — dead cloud gallery server. | **Dropped.** Replaced by local pure-Kotlin procedural presets (`:imaging`) + Android Photo Picker. |
| `AgreementActivity`, `HelpActivity` | WebViews loading `http://47.88.29.124/terms/*` and `/guide/*` | None — static dead IP. | **Replaced locally** with an offline Quick-Start / Help sheet if needed. |
| `FeedbackActivity$2` | `http://api.balight.com/balight/user/feedBeck.do` | None — dead server. | **Dropped.** |
| `HomeActivity$6` (`checkUpdateNew`), `HomeActivity.downloadApkMethod` | `http://47.88.29.124/balight/file/Apk/UpdateApk.xml`, `xUtils.HttpUtils` | None — already unreachable dead code (`0` callers). | **Dropped.** |
| `CameraActivity.showShare` | `cn.sharesdk.*` / `http://sharesdk.cn` | None — optional social sharing SDK. | **Dropped** (use standard Android share sheet if sharing is ever desired). |
| `ImagePipelineConfigFactory`, `Utils.GetImageInputStream`, `object.HttpRequest`, `utils.HttpRequest` | OkHttp / `HttpURLConnection` / Apache `HttpClient` | None — only existed to fetch remote cloud images/APIs. | **Dropped.** Zero HTTP/network libraries in SpokeCanvas. |

### 1B. Features Impacted by Omitting `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`

| Original Class / Service | Location Dependency | Impact on Swaglight Quad Control | SpokeCanvas Disposition |
|---|---|---|---|
| `BindGuideActivity`, `HomeActivity` | `ACCESS_COARSE_LOCATION` (legacy pre-Android-12 BLE scan requirement) | **None on Android 12+ (`minSdk = 31`).** BLE scan uses device names (`Balight*`/`Swaglight*`) and GATT service `0xFF00` — not iBeacon/location beacons. | **Replaced** by `BLUETOOTH_SCAN` (`neverForLocation`) + `BLUETOOTH_CONNECT`. *(Verify on physical Quad in checklist below.)* |
| `GPSService`, `GPSMNG`, `GPSObject`, `BlueLockProvider` (`gps` table), `Riding*Activity.checkGPS` | Android `LocationManager` (`"gps"` provider) | Only affected optional phone-GPS speed/distance fallback in Riding tab. | **Dropped.** Riding telemetry (Phase 3) will use the wheel light's built-in Hall-effect speed packets (`CMD 0x10`) only. |
| `RidingActivityMapFragment` | AMap / AutoNavi (`AMapLocationClient`, `MapView`) | Only affected Chinese ride-route map screen. | **Dropped.** |

**Conclusion:** **Zero** core lighting, pairing, image/GIF upload, brightness, sleep, reverse, rename, or anti-theft features require `INTERNET` or `LOCATION`.

---

## 2. BLE GATT Transport, Discovery & 3-Color Pairing

Source: `SampleGattAttributes.<clinit>`, `BluetoothLeService`, `BalightInstance.addLeDevice`, `BindGuideActivity$8`, `CirclePaint`.

### 2.1 GATT Services & Characteristics

Bytecode in `BluetoothLeService.setCharacteristicNotification` and `writeCharacteristic` looks up `0xFFE0` as dead code and actively uses the **`ZY_BALIGHT` (`0xFF00`)** service:

| Role | Primary UUID (`ZY_BALIGHT` — Active) | Legacy Fallback UUID (`BALIGHT`) | Properties / Notes |
|---|---|---|---|
| **Service** | `0000ff00-0000-1000-8000-00805f9b34fb` | `0000ffe0-0000-1000-8000-00805f9b34fb` | Prefer `0xFF00`; fall back to `0xFFE0` if absent |
| **RX (Notify: Light → Phone)** | `0000ff01-0000-1000-8000-00805f9b34fb` | `0000ffe1-0000-1000-8000-00805f9b34fb` | Enable CCCD (`00002902-0000-1000-8000-00805f9b34fb`) with `ENABLE_NOTIFICATION_VALUE` |
| **TX (Write: Phone → Light)** | `0000ff02-0000-1000-8000-00805f9b34fb` | `0000ffe2-0000-1000-8000-00805f9b34fb` | Uses `WRITE_TYPE_NO_RESPONSE` (`1`); legacy app also enables notifications on TX CCCD if present |

- **BLE Packet Chunking (`BluetoothLeService$SendMsgThread.startSendMsg`):** Every outgoing protocol frame is split into **20-byte** GATT write payloads (default BLE ATT MTU 23 − 3 header bytes), waiting for `onCharacteristicWrite` before sending the next 20-byte slice.
- **BLE Reassembly (`BluetoothLeService.doWithCharacteristicData` + `Frame`):** Incoming notifications starting with `0x68 0x68` read total frame length via `totalBytes = le16(buf[2..3]) + 6` and accumulate subsequent notification packets until `receivedBytes >= totalBytes`.

### 2.2 Device Discovery & 3-Color Pairing Algorithm

- **Advertised names:** Starts with `Balight` or `Swaglight` (legacy app renames `Balight*` → `Swaglight*` in UI; MAC prefix constant `00:15:83` also noted in `Constants`).
- **3-Color Pairing (`BindGuideActivity$8.onPageSelected` + `CirclePaint.getRingNum`):**
  - Holding the light's power button for ~5 seconds puts the light in pairing display mode showing 3 colored LED segments (outer ring `0`, middle ring `1`, inner ring `2`).
  - **It is purely a human-friendly device name filter — NOT cryptographic pairing:**
    - Color → digit mapping (`CirclePaint.init` & `getRingNum`): `Red (idx 0) → 1`, `Green (idx 1) → 2`, `Blue (idx 2) → 3`, `Black/Off (idx 3) → 0`.
    - The 3 digits form a suffix matched against `"Balight<d0><d1><d2>"` or `"Swaglight<d0><d1><d2>"`.
  - **SpokeCanvas UX win:** We can display all nearby `Balight*`/`Swaglight*` devices immediately in a clean scan list (with RSSI and an optional visual 3-color badge decoded from the name's digits) instead of forcing a 3-screen wizard.

---

## 3. Wire Framing, Checksum & Optional AES-128-ECB Layer

Source: `Utils.java`, `AESHelper.java`.

### 3.1 Frame Structure

```text
Offset   Size      Field        Encoding / Value
------   ----      -----        ----------------
0        2 bytes   Header       0x68 0x68
2        2 bytes   Length       uint16 little-endian = len(Payload)
4        N bytes   Payload      [4-byte Command Header] + [0..M bytes Arguments]
4 + N    1 byte    Checksum     sum(Payload[0..N-1]) & 0xFF
5 + N    1 byte    Trailer      0x16
```

- Total frame length = `N + 6` bytes.
- Command opcode byte is at **byte offset 6** (`Payload[2]`; hex string indices `12..14`).
- Response status/error code byte is at **byte offset 8** (`Payload[4]`; hex string indices `16..18`), where `0x00` = success.

> **IMPORTANT — Legacy `CMD 0x03` (`buildTransResForBle`) Checksum Quirk:**  
> In `Utils.buildTransResForBle` (`pc 0098`), the original APK calls `hexStrCheckSum(buf, 4, payloadLen)` instead of `hexStrCheckSum(buf, 4, 4 + payloadLen)`, which sums `buf[4 .. payloadLen - 1]` and **omits the final 4 bytes of chunk data**. We must verify on physical Quad hardware whether the firmware validates the standard checksum (`buf[4 .. 4+payloadLen-1]`), validates the buggy checksum (`buf[4 .. payloadLen-1]`), or ignores checksum on `CMD 0x03`.

### 3.2 Conditional AES-128-ECB Payload Encryption (`Utils.joinStringToEncrypt`)

Some commands (`0x04`, `0x05`, `0x08`, `0x09`, `0x0A`, `0x0D`, `0x11`) pass their argument bytes (everything *after* the 4-byte command header) through `Utils.joinStringToEncrypt`:

- **Plaintext mode (no encryption):** Active whenever `(mainVersion == 1 && minVersion == 1)` OR `(mainVersion == 3 && minVersion == 1)` (where `mainVersion`/`minVersion` come from the `CMD 0x01` Init response).
- **Encrypted mode (all other firmware versions, e.g. `v1.2+` or `v2.x`):**
  - Zero-pad argument bytes with `padLen = 16 - (argBytes.size % 16)` zero bytes (`0x00`) — note that when `argBytes.size % 16 == 0`, the original code appends a full 16 zero bytes!
  - Encrypt with **`AES/ECB/NoPadding`** using the 16-byte ASCII key:
    - ASCII: `"lmblaiwaoeosdwwe"`
    - Hex: `6C 6D 62 6C 61 69 77 61 6F 65 6F 73 64 77 77 65`
  - Frame `Length` and `Checksum` are computed over the resulting `[4-byte Cmd Header] + [Encrypted Args]`.

Commands `0x01`, `0x02`, `0x03`, `0x06`, `0x07`, `0x0B`, `0x0C`, `0x13` are **never** encrypted.

---

## 4. Command & Response Reference (Swaglight Quad)

Source: `Utils.build*` / `Utils.parse*`, `BluetoothServiceImp.doWidthData`, `BalightObject`.

| Opcode | 4-Byte Cmd Header | Args Encrypted? | Request Arguments (after 4-byte header) | Response Payload (from byte 8 / `Payload[4]`) |
|---|---|---|---|---|
| `0x01` | `01 01 01 01` | No | `mainVer: u8` (`1`), `minVer: u8` (`1`), `maxPduFlag: u8` (`10`) | `err: u8`, `mainVer: u8`, `minVer: u8`, `maxPdu: u8` |
| `0x02` | `01 02 02 02` | No | *(none)* | See **§4.1 GetDeviceInfo Response** |
| `0x08` | `01 01 08 03` | Yes | `resType: u8` (`0`=still, `1`=GIF), `frameCount: u8`, `playGapMs: u16le`, `resId: 32 bytes (64 hex chars)` | `err: u8` (`0x00`=ready to send; `0x05`=already exists on device → skip upload) |
| `0x04` | `01 03 04 03` | Yes | `frameIndex: u8`, `formatType: u8` (`0x1F`), `frameByteSize: u32le` (`14400` for Quad 47-LED) | `err: u8` (`0x00`=stream open) |
| `0x03` | `01 01 03 03` | No | `offset: u32le`, `chunkLen: u16le` (up to `1000`), `data: byte[chunkLen]` | `err: u8`, `status2: u8` |
| `0x05` | `01 01 05 03` | Yes | `frameIndex: u8` | `err: u8` (`0x00`=frame saved; `0x0A`=error/abort) |
| `0x09` | `01 01 09 05` | Yes | `playType: u8` (`0`=single, `1`=multi), `count: u8`, `intervalMs: u16le`, `resIds: 18 × 32 bytes` (unused slots padded with `0xFF`) | `err: u8` |
| `0x0A` | `01 01 0A 06` | Yes | `delType: u8` (`0`=selected, `1`=all), `count: u8`, `resIds: 18 × 32 bytes` (padded with `0xFF`) | `err: u8` |
| `0x06` | `01 01 06 04` | No | *(none)* | `err: u8` |
| `0x07` | `01 01 07 04` | No | *(none)* | `err: u8` |
| `0x0B` | `01 01 0B 07` | No | *(none)* (Dormant / Sleep) | `err: u8` |
| `0x0C` | `01 01 0C 07` | No | *(none)* (Wake up) | `err: u8` |
| `0x11` | `01 01 11 0C` | Yes | `enable: u8` (`0`/`1`), `sleepSeconds: u16le` (min 30s) | `err: u8` |
| `0x0D` | `01 01 0D 08` | Yes | `name: 25 bytes` (ASCII/UTF-8, right-padded with `0x00`) | `err: u8` |
| `0x0F` | *(Device → Phone)* | — | Unsolicited anti-theft movement alarm notification | Trigger native Android alarm alert |
| `0x10` | *(Device → Phone)* | — | Unsolicited wheel Hall-sensor speed packet | `Payload[4 .. end-2]` decoded as ASCII string (`parseDeviceSpeedInfo`) |
| `0x12` | *(Device → Phone)* | — | Unsolicited Hall-effect ("holzer") sensor fault | Show sensor warning |
| `0x13` | `01 01 13 0E` | No | *(none — legacy clip ID; **unused** for Quad `mainVersion == 1`)* | `err: u8`, `clipId: 12 bytes` |

### 4.1 `CMD 0x02` (`GetDeviceInfo`) Response Layout

Source: `Utils.parseGetDeviceInfo`, `BluetoothServiceImp.doWidthData`, `RidingActivity.showBetteryViewLevel`.

| Byte Offset (in Frame) | Hex Offset | Size | Field | Meaning |
|---|---|---|---|---|
| 8 | `16..18` | 1 B | `errCode` | `0x00` = OK |
| 9 | `18..20` | 1 B | `firstLedOffsetCenter` | Inner hub offset in LED-pitch units (default `19`) |
| 10 | `20..22` | 1 B | `ledNumPerLightBar` | Physical LEDs per bar (Quad = `47`, Duo/Low = `12`–`16`) |
| 11 | `22..24` | 1 B | `regCovNum` | Angular quarter-slices per frame (`25` → `25 × 4 = 100` spokes) |
| 12 | `24..26` | 1 B | `maxFrameCount` | Max GIF frames supported per item |
| 13–14 | `26..30` | 2 B | `batteryMv` (`u16le`) | Pack voltage in millivolts (`volts = batteryMv / 1000f`). Quad 2S Li-ion icon thresholds: `6.4, 6.5, 6.6, 6.8, 7.0, 7.4, 7.6, 7.8, 8.2 V`. |
| 15 | `30..32` | 1 B | `deviceStatus` | Sleep/awake state (`0` = awake, non-zero = sleep) |
| 16 | `32..34` | 1 B | `deviceLockedStatus` | Anti-theft lock state (`0` = unlocked, `1` = locked) |
| 17 | `34..36` | 1 B | `devContainerCapacity` | Remaining flash slots / capacity |
| 18–593 | `36..1188` | 576 B | `devResIdList` | **18 slots × 32 bytes** (64 uppercase hex chars each). Empty slots are all `0xFF`. |

### 4.2 Image / GIF Upload State Machine

Source: `BluetoothServiceImp.doWidthData` + `$1`–`$4` + `BalightObject`.

```text
1. Connect GATT → Discover 0xFF00 (fallback 0xFFE0) → Enable Notify on 0xFF01
2. Send CMD 0x01 (InitDevice) → receive (mainVer, minVer, maxPdu)
3. Send CMD 0x02 (GetDeviceInfo) → receive geometry, battery, status, stored IDs
4. For each media item (image or GIF) in upload queue:
   a. Send CMD 0x08 (RequestSendRes: type, frameCount, gap/gifSpeed, 32-byte resId)
      - If response err == 0x05 → already cached on light, skip to next item!
      - If response err == 0x00 → proceed to frame loop:
   b. For frameIndex in 0 until frameCount:
      i.   Encode frame with Polar Encoder (§6) → byte[14400]
      ii.  Send CMD 0x04 (OpenRes: frameIndex, 0x1F, totalBytes) → await err == 0x00
      iii. Loop offset = 0; while offset < totalBytes:
             chunkLen = min(1000, totalBytes - offset)
             Send CMD 0x03 (TransRes: offset, chunkLen, slice) [split into 20B BLE writes]
             Await CMD 0x03 ACK (1000 ms timeout; retry current chunk on timeout)
             offset += chunkLen
      iv.  Send CMD 0x05 (CloseRes: frameIndex) → await err == 0x00
5. Send CMD 0x09 (PlayRes: playType, count, intervalMs, 18×32B resId list)
6. Send CMD 0x02 (GetDeviceInfo) to refresh stored IDs & capacity
```

---

## 5. Golden Byte Vectors (For `:protocol` Unit Tests)

Verified mathematically against `Utils.java` and `AESHelper.java` (FIPS-197 AES-128-ECB):

| Test Case | Exact Wire Hex |
|---|---|
| `InitDevice(1, 1, 10)` | `686807000101010101010A1016` |
| `GetDeviceInfo()` | `68680400010202020716` |
| `OpenRes(frame=0, type=0x1F, size=14400)` (`v1.1` plain) | `68680A0001030403001F40380000A216` |
| `OpenRes(frame=0, type=0x1F, size=14400)` (`v1.2+` AES) | `6868140001030403566B04A5746CEEF316A78E07948DC170DA16` |
| `CloseRes(frame=0)` (`v1.1` plain) | `6868050001010503000A16` |
| `CloseRes(frame=0)` (`v1.2+` AES) | `6868140001010503BE9CF35B542CE221B31F8419F1F7BE2B7516` |
| `Lock()` | `68680400010106040C16` |
| `UnLock()` | `68680400010107040D16` |
| `Dormant / Sleep()` | `6868040001010B071416` |
| `Wakeup()` | `6868040001010C071516` |
| `ConfigSleepMode(enable=1, sec=300)` (`v1.1` plain) | `686807000101110C012C014D16` |
| `ConfigSleepMode(enable=1, sec=300)` (`v1.2+` AES) | `686814000101110C99106E7471884A4F29BF976CF3E2588BDF16` |
| `ChangeDevName("Swaglight123")` (`v1.1` plain) | `68681D0001010D08537761676C69676874313233000000000000000000000000005716` |
| `TransRes(off=0, data=DEADBEEF)` *(standard checksum)* | `68680E0001010303000000000400DEADBEEF4416` |
| `TransRes(off=0, data=DEADBEEF)` *(legacy APK bug checksum)* | `68680E0001010303000000000400DEADBEEF0C16` |

---

## 6. Polar LED Image Encoder (`Balight.encodeImagePattern`)

Source: `com.lemaker.balight.Balight.encodeImagePattern` (invoked when `ledNumPerLightBar > 16`, i.e., Swaglight Quad with `47` LEDs per bar).

### 6.1 Polar Resampling
1. **Inputs:** `Bitmap`, `brightness: Float` (`(userBrightnessPct / 100f) * 0.3f`), `ledNum: Int` (e.g., `47`), `reverse: Boolean`.
2. **Scale bitmap:** Let `outerRadius = ledNum + 19` (`19` = `FIRST_LED_OFF_SET_CENTER`). Uniformly scale the bitmap by `scale = (2 * outerRadius) / min(width, height)`. Round scaled width `w` and height `h` down to even integers; center is `cy = h / 2`, `cx = w / 2`.
3. **Sample `100` spokes × `outerRadius` radial positions:**
   - For `spoke in 0 until 100` (`angle = spoke * (2π / 100) + π / 2`) and `r in 20..outerRadius`:
     - `row = r * cos(angle) + cy`, `col = -r * sin(angle) + cx`
     - Let `(r0, r1) = (floor(row), ceil(row))`, `(c0, c1) = (floor(col), ceil(col))`.
     - If `r0 < 1 || r1 > h || c0 < 1 || c1 > w`, store `(R, G, B) = (0, 0, 0)` at `[spoke][r - 1]`.
     - Otherwise compute Euclidean distance `d` from `(row, col)` to each of the 4 neighbors `(r0,c0), (r1,c0), (r0,c1), (r1,c1)` and weight each by the circle-circle intersection area with radius `0.5`:
       $$\text{weight}(d) = \begin{cases} 0.5 \cdot \arccos(d) - 0.5 \cdot d \cdot \sqrt{1 - d^2} & d < 1.0 \\ 0 & d \ge 1.0 \end{cases}$$
     - Normalize the 4 weights to sum to `brightness`, compute weighted average of `R`, `G`, `B` (0..255) from `getPixel(col - 1, row - 1)`, truncate to `Int`, store in `R[spoke][r - 1]`, `G[spoke][r - 1]`, `B[spoke][r - 1]`.

### 6.2 4-Blade Bit-Plane Packing (14,400 Bytes for 47 LEDs)
The Quad has **4 LED blades 90° apart** (`spoke`, `spoke + 25`, `spoke + 50`, `spoke + 75`).
Let `half = (ledNum + 1) / 2` (`24` for 47 LEDs).

For each quarter-slice `s in 0 until 25`:
- For each radial pair `k in 0 until half`:
  - Inner radial index `rIn = k + 19`; outer radial index `rOut = rIn + half` (exists when `rOut < outerRadius`).
  - Emit **24 bytes** in channel order: **Red (bit 7 down to bit 0)**, then **Green (bit 7 down to bit 0)**, then **Blue (bit 7 down to bit 0)**:
    - Extract bit `b` (`7..0`, MSB first) for the 4 inner blades `bits[0..3]` at `(s, s+25, s+50, s+75)` and (if `rOut < outerRadius`) the 4 outer blades `bits[4..7]`.
    - Invert every bit (**active-low**: `inv = bit xor 1`) and pack into 1 byte (0-indexed bit positions `0..7`):
      - **Normal (`reverse == false`):**
        - Inner: `bits[0]→bit3`, `bits[1]→bit2`, `bits[2]→bit1`, `bits[3]→bit0`
        - Outer (if present): `bits[4]→bit7`, `bits[5]→bit6`, `bits[6]→bit5`, `bits[7]→bit4`
      - **Reversed (`reverse == true`):**
        - Inner: `bits[0]→bit2`, `bits[1]→bit3`, `bits[2]→bit0`, `bits[3]→bit1`
        - Outer (if present): `bits[4]→bit6`, `bits[5]→bit7`, `bits[6]→bit4`, `bits[7]→bit5`
- **Reverse slice mirror:** If `reverse == true`, swap slice rows `slice[s] ↔ slice[24 - s]` for `s in 0 until 12`.
- **Flatten** `25` slices × `(outputHalf * 24)` bytes (`outputHalf = 24` when `ledNum > 32`, `16` when `12 < ledNum <= 32`, `12` when `8 < ledNum <= 12`, `8` when `ledNum <= 8`). For Quad (`ledNum = 47`): **`25 × 24 × 24 = 14,400` bytes**.

---

## 7. Physical Swaglight Quad Verification Checklist

Before finalizing Phase 1's `:ble` transport, confirm these 4 hardware behaviors live against a physical Swaglight Quad:

- [x] **BLE Scan with `neverForLocation`:** Confirmed live on Samsung Galaxy S23 (Android 16) with zero Location permissions — the Swaglight Quad advertised as **`balight032`** (lowercase `balight` prefix; 3-color pairing suffix `032` = Black / Blue / Green), matched case-insensitively as `Likely Light` with service `0xFF00`/`0xFFE0`.
- [x] **Handshake & Firmware Version (`CMD 0x01` → `CMD 0x02`):** Confirmed live on physical Swaglight Quad (`balight032`) — **`mainVersion = 1, minVersion = 2, maxPdu = 1` (`Swaglight Quad · v1.2 · AES`)**. Skipping `CMD 0x13` succeeded and **AES-128-ECB** payload encryption (`"lmblaiwaoeosdwwe"` + zero padding) is live-verified on `CMD 0x08`/`0x04`/`0x05`/`0x09`. Live `CMD 0x02` geometry & flash calibration confirmed: `firstLedOffsetCenter = 22` (`0x16`), `ledNumPerLightBar = 47` (`0x2F`), `regCovNum = 25` (`0x19`), `maxFrameCount = 6` (`0x06`), and `devContainerCapacity` decremented **`7` → `3`** after uploading the 4-frame `Pulse Rings` GIF (proving `devContainerCapacity` counts remaining 14.4 KB frames). Live GATT table confirmed: `0xFF00` only (`0xFF01` `NOTIFY`, `0xFF02` `WRITE | WRITE_NO_RESPONSE`), and `CMD 0x05` SPI NOR flash commit latency measured at **`~706–780 ms`** per frame.
- [x] **`CMD 0x03` Checksum Behavior:** Confirmed live on physical Swaglight Quad — Phase 1's default `TransResChecksumMode.STANDARD` (full payload sum) was accepted by the firmware and uploaded cleanly with zero chunk rejections; the legacy APK's off-by-4 quirk is not required.
- [x] **Image Upload & Display Verification:** Confirmed live — uploading a pattern completes end-to-end (`CMD 0x08` → `0x04` → `0x03` → `0x05` → `0x09`) and displays on the Quad's LEDs *(verify orientation & `reverse` mirroring on a spinning wheel once mounted)*.
