#!/usr/bin/env python3
"""
Deep security audit script for com.lemaker.swaglight:
1. Audits all files in the APK for hidden binaries/scripts/dex/jar.
2. Audits native .so libraries for suspicious strings or injected payloads.
3. Inspects bytecode (methods, called methods, string constants) of key first-party
   and third-party classes (HomeActivity updater, BalightApplication, WelcomeActivity,
   BluetoothLeService, BluetoothServiceImp, Mob RuntimeCollector, AMap DexFile loader).
"""
import hashlib
import json
import os
import re
import struct
import zipfile
from collections import Counter
from pathlib import Path

from analyze_dex import (
    DEX_PATH,
    parse_class_methods_code,
    parse_dex,
    scan_code_item,
)

REPO_ROOT = Path(__file__).resolve().parent.parent
APK_PATH = str(REPO_ROOT / "apk" / "com.lemaker.swaglight.apk")
UNPACKED_DIR = str(REPO_ROOT / "unpacked")


def audit_apk_files():
    print("=== 1. APK FILE INVENTORY & ANOMALY CHECK ===")
    ext_counts = Counter()
    suspicious_files = []
    with zipfile.ZipFile(APK_PATH, "r") as zf:
        for info in zf.infolist():
            if info.is_dir():
                continue
            ext = os.path.splitext(info.filename)[1].lower()
            ext_counts[ext] += 1
            data_head = zf.read(info.filename)[:8]
            # Check for hidden ELF/DEX/ZIP/APK/JAR/script headers in unexpected paths
            if not info.filename.startswith("lib/") and data_head.startswith(b"\x7fELF"):
                suspicious_files.append((info.filename, "Hidden ELF binary"))
            if info.filename != "classes.dex" and data_head.startswith(b"dex\n"):
                suspicious_files.append((info.filename, "Secondary/hidden DEX"))
            if data_head.startswith(b"PK\x03\x04"):
                suspicious_files.append((info.filename, "Embedded ZIP/JAR/APK"))
            if ext in (".dex", ".jar", ".apk", ".sh", ".py", ".exe", ".dll", ".bat", ".bin", ".c"):
                suspicious_files.append((info.filename, f"Notable extension ({ext}), size={info.file_size}"))
    print("File extensions:", dict(ext_counts.most_common()))
    print("Notable/suspicious files:")
    for fn, reason in suspicious_files:
        print(f"  {fn}: {reason}")


def audit_native_libs():
    print("\n=== 2. NATIVE LIBRARY (.so) AUDIT ===")
    lib_dir = os.path.join(UNPACKED_DIR, "lib")
    susp_re = re.compile(
        rb"(https?://[^\x00\"'\s]{4,}|/system/bin/sh|/bin/sh|su\x00|chmod|curl|wget|dlopen|ptrace|frida)",
        re.IGNORECASE,
    )
    fresco_re = re.compile(rb"(fresco|imagepipeline|webp|giflib|DGifOpen|WebPDecode)", re.IGNORECASE)
    for root, _, files in os.walk(lib_dir):
        for f in sorted(files):
            p = os.path.join(root, f)
            rel = os.path.relpath(p, UNPACKED_DIR)
            raw = open(p, "rb").read()
            sha256 = hashlib.sha256(raw).hexdigest()
            is_elf = raw[:4] == b"\x7fELF"
            fresco_hits = set(m.group(0).decode("ascii", "ignore") for m in fresco_re.finditer(raw))
            susp_hits = set(m.group(0).decode("ascii", "ignore") for m in susp_re.finditer(raw))
            print(f"  {rel} ({len(raw)} B, ELF={is_elf}, sha256={sha256[:16]}...)")
            print(f"    Fresco/codec markers: {sorted(fresco_hits)[:8]}")
            if susp_hits:
                print(f"    Suspicious strings:   {sorted(susp_hits)[:10]}")


def dump_class_summary(data, strings, methods, classes_by_name, target_prefixes):
    for prefix in target_prefixes:
        matched = sorted(k for k in classes_by_name if k == prefix or k.startswith(prefix + "$"))
        for cname in matched:
            c = classes_by_name[cname]
            print(f"\n--- CLASS: {cname} (super={c['super']}, src={c['source']}) ---")
            for mid, flags, code_off in parse_class_methods_code(data, c["class_data_off"]):
                mname = methods[mid][1]
                called, ref_strs = scan_code_item(data, code_off)
                str_vals = [strings[sid] for sid in ref_strs if sid < len(strings)]
                call_strs = [f"{methods[cmid][0]}->{methods[cmid][1]}" for cmid in called if cmid < len(methods)]
                # Filter noisy java.lang.StringBuilder / Object calls
                interesting_calls = [
                    x for x in dict.fromkeys(call_strs)
                    if not any(
                        skip in x
                        for skip in (
                            "StringBuilder",
                            "Ljava/lang/Object;-><init>",
                            "Ljava/lang/String;->",
                            "Landroid/util/Log;",
                            "Landroid/view/View;->findViewById",
                        )
                    )
                ]
                print(f"  method {mname}():")
                if str_vals:
                    uniq_s = list(dict.fromkeys(str_vals))[:20]
                    print(f"    strings: {uniq_s}")
                if interesting_calls:
                    print(f"    calls:   {interesting_calls[:25]}")


def main():
    audit_apk_files()
    audit_native_libs()

    print("\n=== 3. TARGETED BYTECODE AUDIT ===")
    data, strings, types, methods, fields, classes = parse_dex(DEX_PATH)
    classes_by_name = {
        c["name"].lstrip("L").rstrip(";").replace("/", "."): c for c in classes
    }

    # Check if com.umeng exists anywhere in DEX
    umeng_cls = [k for k in classes_by_name if "umeng" in k.lower()]
    print(f"Classes matching 'umeng': {len(umeng_cls)} -> {umeng_cls[:10]}")

    # Check where SYSTEM_ALERT_WINDOW or TYPE_SYSTEM_ALERT or TYPE_PHONE or TYPE_TOAST is used
    alert_strs = [s for s in strings if "ALERT" in s or "OVERLAY" in s or "UpdateApk" in s or "package-archive" in s]
    print(f"Alert/Update strings in DEX: {alert_strs}")

    # Check APK install intent references
    install_callers = []
    for cname, c in classes_by_name.items():
        for mid, flags, code_off in parse_class_methods_code(data, c["class_data_off"]):
            _, ref_strs = scan_code_item(data, code_off)
            for sid in ref_strs:
                s = strings[sid]
                if "package-archive" in s or "UpdateApk" in s or "INSTALL_PACKAGE" in s:
                    install_callers.append((f"{cname}.{methods[mid][1]}", s))
    print(f"APK install / UpdateApk string callers: {install_callers}")

    # Check where ShareSDK / MobSDK / AMap / APSService are initialized from first-party code
    sdk_inits_from_app = []
    for cname, c in classes_by_name.items():
        if not cname.startswith("com.lemaker."):
            continue
        for mid, flags, code_off in parse_class_methods_code(data, c["class_data_off"]):
            called, _ = scan_code_item(data, code_off)
            for cmid in called:
                tcls = methods[cmid][0]
                if any(p in tcls for p in ("com/amap", "com/loc", "cn/sharesdk", "com/mob", "com/umeng")):
                    sdk_inits_from_app.append((f"{cname}.{methods[mid][1]}", f"{tcls}->{methods[cmid][1]}"))
    print(f"\nFirst-party calls into AMap / ShareSDK / Mob / Umeng ({len(sdk_inits_from_app)}):")
    for caller, callee in sorted(set(sdk_inits_from_app)):
        print(f"  {caller}  ==>  {callee}")

    dump_class_summary(
        data,
        strings,
        methods,
        classes_by_name,
        [
            "com.lemaker.swaglight.BalightApplication",
            "com.lemaker.swaglight.activity.WelcomeActivity",
            "com.lemaker.swaglight.activity.HomeActivity",
            "com.lemaker.swaglight.service.BluetoothLeService",
            "com.lemaker.swaglight.service.BluetoothServiceImp",
            "com.mob.commons.appcollector.RuntimeCollector",
            "com.mob.tools.utils.DeviceHelper",
            "com.loc.bb",
            "com.loc.j",
        ],
    )


if __name__ == "__main__":
    main()
