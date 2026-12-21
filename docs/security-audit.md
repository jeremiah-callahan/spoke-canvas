# Static Security & Privacy Audit: Swaglight (`com.lemaker.swaglight` v5.2.0)

**Date:** 2026-12-21  
**Target:** `apk/com.lemaker.swaglight.apk` (`versionName="5.2.0"`, `versionCode="5200"`)  
**SHA-256:** `2332B7F0A0DC3D89A3EFA2F45C8CA19EE6E50161579F4D32B9244021283E4540`

---

## 1. Executive Verdict

**Verdict: Authentic & free of added malware, but contains aggressive legacy third-party SDKs (privacy risk, not trojanized).**

1. **Unmodified Google Play Release:** Cryptographic verification confirms this exact APK was signed by **Google Play App Signing** (`GOOGPLAY.RSA`, v1 + v2 + v3 signatures intact, 1,753/1,753 files verified, zero mismatches, zero unsigned files). APKPure or a third party did **not** repackage or inject code into it.
2. **Clean First-Party Code (`com.lemaker.swaglight.*`):** All 499 first-party classes implement normal smart bike wheel light functionality (Bluetooth Classic/BLE communication, image/GIF editing & transfer, ride tracking, optional account/cloud gallery). No spyware, SMS/contact theft, keylogging, overlays, or boot persistence exist in the app's own code.
3. **Real Caveats (Legacy Chinese SDKs & Dead Infrastructure):**
   - **AMap / AutoNavi SDK (`com.amap.*`, `com.loc.*`):** Includes an old Alibaba/AMap dynamic DEX loader (`DexFile.loadDex` in `com.loc.bb` / `com.amap.api.services.proguard.cj`) and device/Wi-Fi/location telemetry with live **`https://`** endpoints (`restapi.amap.com`, `offline.aps.amap.com`). It is only invoked by `RidingActivityMapFragment` (the riding map screen), **not** on startup.
   - **MobTech / ShareSDK (`com.mob.*`, `cn.sharesdk.*`):** Contains aggressive fingerprinting (`Runtime.exec` running `pm list packages`, `top`, and `cat /sys/class/net/.../address`, plus reading `android_id` and MAC addresses). However, it is only initialized when opening `LoginActivity` or tapping Share in `CameraActivity`, **not** on startup — and all of its telemetry URLs are cleartext **`http://`**, which Android 9+ blocks by default because `targetSdkVersion=29` without `usesCleartextTraffic="true"`.
   - **Dead Unreachable APK Updater:** `HomeActivity.checkUpdateNew()` contains code to fetch `http://47.88.29.124/balight/file/Apk/UpdateApk.xml` and install an APK, **but it has zero callers anywhere in `classes.dex`** (disabled before Play Store submission) and uses cleartext HTTP.

---

## 2. Authenticity & Integrity Verification

Verified directly against `apk/com.lemaker.swaglight.apk`:

- **PKCS#7 Signature (`META-INF/GOOGPLAY.RSA` over `META-INF/GOOGPLAY.SF`):** `VALID`
- **Certificate Subject / Issuer:** `CN=Android, OU=Android, O=Google Inc., L=Mountain View, S=California, C=US`
- **Certificate Validity:** `2017-08-28` to `2047-08-28` (standard 30-year Google Play App Signing key)
- **Certificate Fingerprints:**
  - SHA-1: `AA77E56D8F4228EFA676A9B1BB37A4A2B63531EB`
  - SHA-256: `35CA4F93AB5FA05F30EA167003FC0C00F3C0726535F14E1D566866D16E0B84E9`
- **`MANIFEST.MF` SHA-256 Match:** Exact match (`1YHeYwFCHiDHoiMYjktDA6xaJA+sgEfxXd5oZMDGZBg=`)
- **ZIP Entries Checked:** `1,753` verified, `0` hash mismatches, `0` unsigned files
- **APK Signing Block (`APK Sig Block 42`):** Present at offset `22,872,064` with:
  - `0x7109871a` — APK Signature Scheme v2 (2,621 bytes)
  - `0xf05368c0` — APK Signature Scheme v3 (2,621 bytes)
  - `0x42726577` — Verity Padding Block (2,882 bytes)
- **Play Store Metadata:** `<meta-data android:name="com.android.vending.derived.apk.id" android:value="1">`

---

## 3. Manifest & Permissions Audit

Decoded manifest: `analysis/AndroidManifest.decoded.xml` *(generated locally via `scripts/analyze_apk.py`)*

### Manifest Highlights
- `android:debuggable="false"` (production release)
- `android:allowBackup="true"` (minor: local app data can be backed up via ADB/cloud backup)
- `android:usesCleartextTraffic` is **not set** — with `targetSdkVersion="29"`, Android 9+ (API 28+) **blocks all cleartext `http://` traffic by default**.
- **Zero `<receiver>` entries:** No `BOOT_COMPLETED` persistence, no SMS/call/package interceptors.
- **Zero Accessibility or Device Admin services.**
- **Exported components:** Only `WelcomeActivity` (launcher) and `com.mob.tools.MobUIShell` (QQ/Weibo OAuth redirect). `BlueLockProvider` and `WXEntryActivity` explicitly set `android:exported="false"`.
- **Dead Umeng entries:** `com.umeng.update.net.DownloadingService`, `UpdateDialogActivity`, and `UMENG_APPKEY` appear in the manifest, but **`classes.dex` contains 0 `com.umeng.*` classes** — these are unused leftovers from an older build.

### Permissions Breakdown

| Permission | Risk / Usage in Code |
|---|---|
| `BLUETOOTH`, `BLUETOOTH_ADMIN` | Required to pair and communicate with the bike lights (`BluetoothLeService`, `BluetoothService`). |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `LOCATION` | Required on Android 6–11 for BLE device scanning; also used by `GPSService` (standard `LocationManager`) and `RidingActivityMapFragment` (AMap). |
| `CAMERA`, `camera.autofocus` | Used by `CameraActivity` / `HomeActivity` to snap custom photos to display on the wheel lights. |
| `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE` | Used to pick local images/GIFs and cache wheel-light assets. |
| `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE` | Used by optional cloud gallery/account features (`api.balight.com`), Help/Terms WebViews (`47.88.29.124`), and AMap/ShareSDK. |
| `SYSTEM_ALERT_WINDOW` | Declared in manifest, **unused** (`WindowManager.addView` has 0 callers in `classes.dex`). Safe to leave denied. |
| `MOUNT_UNMOUNT_FILESYSTEMS`, `GET_TASKS` | Legacy/deprecated permissions (system-only on modern Android; `GET_TASKS` referenced only inside `com.mob.tools.utils.DeviceHelper`). |
| `com.dh.provider.bluelock.READ/WRITEPERMISSION` | App-internal permissions for local SQLite `BlueLockProvider`. |

**Absent high-risk permissions:** No `READ_CONTACTS`, `READ_SMS`, `SEND_SMS`, `READ_CALL_LOG`, `RECORD_AUDIO`, `READ_PHONE_STATE`, `REQUEST_INSTALL_PACKAGES`, or `QUERY_ALL_PACKAGES`.

---

## 4. DEX Codebase Audit (`classes.dex`)

`classes.dex` (5,347,872 bytes) is the only DEX file in the APK: **5,235 classes**, **46,264 methods**, **38,905 strings**. Full index generated locally at `analysis/dex_summary.json` via `scripts/analyze_dex.py`.

### First-Party Code (`com.lemaker.swaglight.*` — 499 classes)
- **No malicious API usage:** Zero calls to `DexClassLoader`, `DexFile`, `Runtime.exec`, `System.load`, `TelephonyManager`, `SmsManager`, `ClipboardManager`, `AudioRecord`, `ContactsContract`, or `WindowManager.addView`.
- **Network endpoints (all cleartext `http://`):**
  - `http://api.balight.com/balight/...` — login, register, password reset, feedback, profile photo, cloud image gallery, and `ClipInfo/isClipInfoExit.do?address=` (clip verification in `BluetoothServiceImp$7`).
  - `http://47.88.29.124/terms/swaglightterms.html` (`AgreementActivity` WebView) and `http://47.88.29.124/guide[/elite.html]` (`HelpActivity` WebView, with JS enabled).
  - `http://47.88.29.124/balight/file/Apk/UpdateApk.xml` (`HomeActivity$6`) — **dead code** (`HomeActivity.checkUpdateNew()` has 0 callers).
  - *Note:* Because Swagtron/LeMaker infrastructure is defunct, `api.balight.com` or Alibaba Cloud IP `47.88.29.124` could eventually be re-registered or reassigned. Do **not** enter real emails/passwords or open Help/Terms pages if running on an older Android device that allows cleartext HTTP.
- **Bluetooth / BLE notes (for future protocol work):**
  - Supports both BLE GATT (`BluetoothLeService`) and Classic Bluetooth SPP (`BluetoothService`, UUID `00001101-0000-1000-8000-00805F9B34FB`).
  - BLE GATT UUIDs observed in `BluetoothLeService` and string pool:
    - Services/Characteristics: `0000ffe0`/`ffe1`/`ffe2`, `0000ff00`/`ff01`/`ff02`, `0000fff0`/`fff6` (standard 16-bit Bluetooth base UUID `-0000-1000-8000-00805f9b34fb`).
    - Frame header marker in `doWithCharacteristicData()`: `6868` (`0x68 0x68`).

### Third-Party SDKs

| SDK / Package | Purpose | Findings & Risk Level |
|---|---|---|
| **AMap / AutoNavi** (`com.amap.api.*`, `com.loc.*`, `com.autonavi.aps.*`) | Chinese map & location SDK used **only** by `RidingActivityMapFragment`. | **Medium-High Privacy / Dynamic Code Risk:** `com.loc.bb` (`DynamicClassLoader.java`) calls `DexFile.loadDex` / `loadClass` for AMap's SDK hotfix mechanism, and `com.loc.j` calls `System.load` (`libwgs2gcj.so`). Calls `WifiManager.getScanResults`, `getInstalledApplications`, `getRunningAppProcesses`, and `TelephonyManager.getDeviceId`/`getSubscriberId` (latter blocked on Android 10+ and lacks `READ_PHONE_STATE`). Uses live **`https://`** endpoints (`restapi.amap.com`, `offline.aps.amap.com`). |
| **MobTech / ShareSDK** (`com.mob.*`, `cn.sharesdk.*`) | Social login & sharing SDK used **only** by `LoginActivity` and `CameraActivity.showShare`. | **Medium Privacy Risk (Mitigated by Android 9+):** `RuntimeCollector` and `DeviceHelper` use `Runtime.exec` (`top`, `pm list packages`, `cat /sys/class/net/.../address`) and obfuscated split-string reflection to fingerprint the device. However, it never starts unless you open Login or Share, Android 10+ blocks most of these shell/hardware probes, and all Mob endpoints (`devs.data.mob.com`, `c.data.mob.com`, `m.data.mob.com`) are cleartext **`http://`** (blocked on Android 9+). |
| **Facebook Fresco** (`com.facebook.*`), **Glide**, **OkHttp**, **Apache HttpClient**, **xUtils**, **SlidingMenu** | Standard image loading (GIF/WebP), HTTP, and UI libraries. | **Low / Benign.** |

---

## 5. Native Libraries & Assets Audit

- **Native `.so` files (15 total across `arm64-v8a`, `armeabi`, `armeabi-v7a`, `x86`, `x86_64`):**
  - Only `libgifimage.so`, `libimagepipeline.so`, and `libstatic-webp.so` — stock **Facebook Fresco** image decoders.
  - Zero custom native code, zero packers, zero network URLs or shell strings inside `.so` binaries.
- **Hidden binary check:** Zero hidden ELF binaries, zero secondary `.dex` files, zero embedded `.jar`/`.apk`/`.zip` files anywhere in the APK.
- **Notable asset files checked:**
  - `assets/BalightDefaultPhoto.c` — Plain-text mapping of preset hex IDs to bundled `.png`/`.gif` theme filenames (not C source or code).
  - `assets/SWAGTRONAPP-TermsandConditions_files/{core.php,stat.php}` — Static leftover files from saving an HTML webpage for the offline Terms & Conditions page.
  - `assets/ShareSDK.xml` — Standard ShareSDK developer config template.

---

## 6. Practical Recommendations for Safe Use

1. **Block Internet Access for the App (Best Mitigation):**
   The bike lights communicate strictly over local Bluetooth/BLE. Block network access for `com.lemaker.swaglight` using an on-device VPN firewall (e.g., **NetGuard** or **RethinkDNS** on Android, or GrapheneOS's native per-app Network permission). This completely neutralizes AMap's `https://` endpoints, MobTech/ShareSDK, and any risk from the defunct `api.balight.com` / `47.88.29.124` infrastructure.
2. **Minimize Runtime Permissions:**
   - Grant **Location** (or **Nearby Devices** on Android 12+) *only while using the app* so BLE scanning works.
   - Deny **Camera** and **Storage/Photos** unless you want to load custom photos onto the lights.
   - Leave **Display over other apps (`SYSTEM_ALERT_WINDOW`)** denied.
3. **Avoid Triggering Legacy SDKs:**
   - Skip login / registration (never enter real credentials into `LoginActivity` / `RegisterActivity`).
   - Avoid opening the Riding Map tab (`RidingActivityMapFragment`, which loads AMap) and the Share button in `CameraActivity` (which initializes ShareSDK).
4. **Modern Android Note:**
   Because this APK has `targetSdkVersion="29"`, Android 14+ may show a Play Protect / old-SDK warning during sideloading, and on Android 12+ you may need to manually allow Location/Nearby Devices in App Info if the legacy permission prompt behaves oddly.
