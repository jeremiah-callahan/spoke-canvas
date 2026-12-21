#!/usr/bin/env python3
"""
Pure-Python DEX static analyzer for com.lemaker.swaglight.
Parses classes.dex header, string pool, types, methods, class_defs,
and scans Dalvik bytecode for sensitive API call sites, URLs, and BLE UUIDs.
"""
import json
import os
import re
import struct
from collections import Counter, defaultdict
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
DEX_PATH = str(REPO_ROOT / "unpacked" / "classes.dex")
OUT_DIR = str(REPO_ROOT / "analysis")


def read_uleb128(data: bytes, pos: int):
    result = 0
    shift = 0
    while True:
        b = data[pos]
        pos += 1
        result |= (b & 0x7F) << shift
        if (b & 0x80) == 0:
            break
        shift += 7
    return result, pos


def decode_mutf8(data: bytes, offset: int) -> str:
    # Skip ULEB128 utf16_size
    _, pos = read_uleb128(data, offset)
    end = data.find(b"\x00", pos)
    if end == -1:
        end = len(data)
    return data[pos:end].decode("utf-8", errors="replace")


def parse_dex(dex_path: str):
    data = open(dex_path, "rb").read()
    magic = data[:8]
    assert magic.startswith(b"dex\n"), f"Invalid DEX magic: {magic!r}"
    (
        checksum,
        file_size,
        header_size,
        endian_tag,
        link_size,
        link_off,
        map_off,
        string_ids_size,
        string_ids_off,
        type_ids_size,
        type_ids_off,
        proto_ids_size,
        proto_ids_off,
        field_ids_size,
        field_ids_off,
        method_ids_size,
        method_ids_off,
        class_defs_size,
        class_defs_off,
        data_size,
        data_off,
    ) = struct.unpack_from("<I20xIIIIIIIIIIIIIIIIIIII", data, 8)

    # Strings
    strings = []
    for i in range(string_ids_size):
        str_data_off = struct.unpack_from("<I", data, string_ids_off + i * 4)[0]
        strings.append(decode_mutf8(data, str_data_off))

    # Types
    types = []
    for i in range(type_ids_size):
        desc_idx = struct.unpack_from("<I", data, type_ids_off + i * 4)[0]
        types.append(strings[desc_idx])

    # Protos
    protos = []
    for i in range(proto_ids_size):
        shorty_idx, ret_idx, params_off = struct.unpack_from("<III", data, proto_ids_off + i * 12)
        protos.append((strings[shorty_idx], types[ret_idx]))

    # Methods
    methods = []
    for i in range(method_ids_size):
        class_idx, proto_idx, name_idx = struct.unpack_from("<HHI", data, method_ids_off + i * 8)
        methods.append((types[class_idx], strings[name_idx], protos[proto_idx][0], protos[proto_idx][1]))

    # Fields
    fields = []
    for i in range(field_ids_size):
        class_idx, type_idx, name_idx = struct.unpack_from("<HHI", data, field_ids_off + i * 8)
        fields.append((types[class_idx], types[type_idx], strings[name_idx]))

    # Class defs
    classes = []
    for i in range(class_defs_size):
        (
            class_idx,
            access_flags,
            superclass_idx,
            interfaces_off,
            source_file_idx,
            annotations_off,
            class_data_off,
            static_values_off,
        ) = struct.unpack_from("<IIIIIIII", data, class_defs_off + i * 32)
        cls_name = types[class_idx]
        super_name = types[superclass_idx] if superclass_idx != 0xFFFFFFFF else None
        src_file = strings[source_file_idx] if source_file_idx != 0xFFFFFFFF else None
        classes.append(
            {
                "name": cls_name,
                "super": super_name,
                "source": src_file,
                "access_flags": access_flags,
                "class_data_off": class_data_off,
            }
        )

    return data, strings, types, methods, fields, classes


def parse_class_methods_code(data: bytes, class_data_off: int):
    """Returns list of (method_idx, access_flags, code_off) for direct & virtual methods."""
    if class_data_off == 0:
        return []
    pos = class_data_off
    static_fields_size, pos = read_uleb128(data, pos)
    instance_fields_size, pos = read_uleb128(data, pos)
    direct_methods_size, pos = read_uleb128(data, pos)
    virtual_methods_size, pos = read_uleb128(data, pos)

    for _ in range(static_fields_size + instance_fields_size):
        _, pos = read_uleb128(data, pos)
        _, pos = read_uleb128(data, pos)

    result = []
    for count in (direct_methods_size, virtual_methods_size):
        idx = 0
        for _ in range(count):
            diff, pos = read_uleb128(data, pos)
            flags, pos = read_uleb128(data, pos)
            code_off, pos = read_uleb128(data, pos)
            idx += diff
            if code_off != 0:
                result.append((idx, flags, code_off))
    return result


# Dalvik instruction lengths in 16-bit code units for accurate bytecode walking
# Format sizes for Dalvik opcodes (0x00 .. 0xFF)
OPCODE_SIZES = [
    1,1,2,3,1,2,3,1,2,3,1,1,1,1,1,1, # 00-0f
    1,1,1,2,3,2,2,3,5,2,2,3,2,1,1,2, # 10-1f
    2,1,2,2,3,3,3,1,1,2,3,3,3,2,2,2, # 20-2f
    2,2,2,2,2,2,2,2,2,2,2,2,2,2,1,1, # 30-3f
    1,1,1,1,2,2,2,2,2,2,2,2,2,2,2,2, # 40-4f
    2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2, # 50-5f
    2,2,2,2,2,2,2,2,2,2,2,2,2,2,3,3, # 60-6f (6e-6f invoke)
    3,3,3,1,3,3,3,3,3,1,1,1,1,1,1,1, # 70-7f (70-72, 74-78 invoke)
    1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1, # 80-8f
    2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2, # 90-9f
    2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2, # a0-af
    1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1, # b0-bf
    1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1, # c0-cf
    2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2, # d0-df
    2,2,2,1,1,1,1,1,1,1,1,1,1,1,1,1, # e0-ef
    1,1,1,1,1,1,1,1,1,1,4,4,3,3,2,2, # f0-ff
]
INVOKE_OPCODES = {0x6E, 0x6F, 0x70, 0x71, 0x72, 0x74, 0x75, 0x76, 0x77, 0x78}
CONST_STRING_OPCODES = {0x1A, 0x1B}


def scan_code_item(data: bytes, code_off: int):
    """Returns (called_method_ids, referenced_string_ids) from a Dalvik code_item."""
    insns_size = struct.unpack_from("<I", data, code_off + 12)[0]
    insns_start = code_off + 16
    called_methods = []
    ref_strings = []
    pc = 0
    while pc < insns_size:
        unit = struct.unpack_from("<H", data, insns_start + pc * 2)[0]
        op = unit & 0xFF
        # Handle pseudo-instruction payloads (packed-switch, sparse-switch, fill-array-data)
        if unit == 0x0100:  # packed-switch-payload
            size = struct.unpack_from("<H", data, insns_start + (pc + 1) * 2)[0]
            pc += (size * 2) + 4
            continue
        elif unit == 0x0200:  # sparse-switch-payload
            size = struct.unpack_from("<H", data, insns_start + (pc + 1) * 2)[0]
            pc += (size * 4) + 2
            continue
        elif unit == 0x0300:  # fill-array-data-payload
            elem_w, size = struct.unpack_from("<HI", data, insns_start + (pc + 1) * 2)
            pc += ((size * elem_w + 1) // 2) + 4
            continue

        if op in INVOKE_OPCODES and pc + 1 < insns_size:
            mid = struct.unpack_from("<H", data, insns_start + (pc + 1) * 2)[0]
            called_methods.append(mid)
        elif op == 0x1A and pc + 1 < insns_size:  # const-string
            sid = struct.unpack_from("<H", data, insns_start + (pc + 1) * 2)[0]
            ref_strings.append(sid)
        elif op == 0x1B and pc + 2 < insns_size:  # const-string/jumbo
            sid = struct.unpack_from("<I", data, insns_start + (pc + 1) * 2)[0]
            ref_strings.append(sid)

        pc += OPCODE_SIZES[op]
    return called_methods, ref_strings


SENSITIVE_PATTERNS = {
    "dynamic_code_loading": [
        ("DexClassLoader", None),
        ("PathClassLoader", None),
        ("InMemoryDexClassLoader", None),
        ("DexFile", None),
        ("Ljava/lang/System;", "load"),
        ("Ljava/lang/System;", "loadLibrary"),
        ("Ljava/lang/Runtime;", "exec"),
        ("Ljava/lang/ProcessBuilder;", None),
    ],
    "apk_install_or_package": [
        ("PackageInstaller", None),
        ("PackageManager;", "getInstalledPackages"),
        ("PackageManager;", "getInstalledApplications"),
        ("ActivityManager;", "getRunningTasks"),
        ("ActivityManager;", "getRunningAppProcesses"),
    ],
    "device_id_tracking": [
        ("TelephonyManager;", "getDeviceId"),
        ("TelephonyManager;", "getImei"),
        ("TelephonyManager;", "getSubscriberId"),
        ("TelephonyManager;", "getLine1Number"),
        ("TelephonyManager;", "getSimSerialNumber"),
        ("TelephonyManager;", "getNetworkOperator"),
        ("WifiInfo;", "getMacAddress"),
        ("WifiManager;", "getScanResults"),
        ("WifiManager;", "getConnectionInfo"),
        ("NetworkInterface;", "getHardwareAddress"),
        ("Settings$Secure;", "getString"),
    ],
    "sensitive_user_data": [
        ("SmsManager;", None),
        ("ClipboardManager;", None),
        ("AudioRecord;", None),
        ("MediaRecorder;", None),
        ("ContactsContract", None),
        ("CallLog", None),
        ("ContentResolver;", "query"),
    ],
    "overlay_and_webview": [
        ("WindowManager;", "addView"),
        ("WebView;", "addJavascriptInterface"),
        ("WebSettings;", "setJavaScriptEnabled"),
        ("WebView;", "loadUrl"),
    ],
    "tls_bypass_risk": [
        ("TrustManager", None),
        ("X509TrustManager", None),
        ("HostnameVerifier", None),
        ("ALLOW_ALL_HOSTNAME_VERIFIER", None),
        ("setDefaultHostnameVerifier", None),
    ],
    "bluetooth": [
        ("BluetoothGatt;", None),
        ("BluetoothGattCharacteristic;", None),
        ("BluetoothAdapter;", None),
        ("BluetoothSocket;", None),
    ],
}


def matches_sensitive(cls_name: str, m_name: str):
    hits = []
    for cat, rules in SENSITIVE_PATTERNS.items():
        for cls_pat, m_pat in rules:
            if cls_pat in cls_name and (m_pat is None or m_name == m_pat):
                hits.append(cat)
                break
    return hits


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    data, strings, types, methods, fields, classes = parse_dex(DEX_PATH)
    print(
        f"DEX stats: {len(classes)} classes, {len(methods)} method_ids, "
        f"{len(fields)} field_ids, {len(strings)} strings"
    )

    # 1. Package breakdown
    pkg_counts = Counter()
    app_classes = []
    for c in classes:
        cname = c["name"].lstrip("L").rstrip(";").replace("/", ".")
        parts = cname.split(".")
        prefix = ".".join(parts[:3]) if len(parts) >= 3 else ".".join(parts[:2])
        pkg_counts[prefix] += 1
        if cname.startswith("com.lemaker."):
            app_classes.append(cname)

    print("\n=== TOP PACKAGES (by class count) ===")
    for pkg, cnt in pkg_counts.most_common(50):
        print(f"  {cnt:4d}  {pkg}")

    # 2. URLs / IPs / UUIDs in string pool
    url_re = re.compile(r"https?://[^\s\"'<>\\]+", re.IGNORECASE)
    ip_re = re.compile(r"\b(?:\d{1,3}\.){3}\d{1,3}\b")
    uuid_re = re.compile(r"\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\b")

    urls = sorted(set(m.group(0) for s in strings for m in url_re.finditer(s)))
    ips = sorted(set(m.group(0) for s in strings for m in ip_re.finditer(s)))
    uuids = sorted(set(m.group(0) for s in strings for m in uuid_re.finditer(s)))

    print(f"\n=== URLS IN DEX ({len(urls)}) ===")
    for u in urls:
        print(f"  {u}")

    print(f"\n=== IP ADDRESSES IN DEX ({len(ips)}) ===")
    for ip in ips:
        print(f"  {ip}")

    print(f"\n=== UUIDS IN DEX ({len(uuids)}) ===")
    for u in uuids:
        print(f"  {u}")

    # 3. Map sensitive method_ids -> categories
    sensitive_mids = {}
    for mid, (m_cls, m_name, _, _) in enumerate(methods):
        cats = matches_sensitive(m_cls, m_name)
        if cats:
            sensitive_mids[mid] = (cats, f"{m_cls}->{m_name}")

    # Scan all class bytecode for sensitive call sites and URL string references
    cat_callsites = defaultdict(lambda: defaultdict(set))
    url_str_ids = {i for i, s in enumerate(strings) if url_re.search(s)}
    app_url_refs = defaultdict(set)
    sdk_url_refs = defaultdict(set)

    for c in classes:
        cname = c["name"].lstrip("L").rstrip(";").replace("/", ".")
        parts = cname.split(".")
        pkg_key = ".".join(parts[:2]) if len(parts) >= 2 else cname
        for mid, flags, code_off in parse_class_methods_code(data, c["class_data_off"]):
            caller_mname = methods[mid][1]
            called, ref_strs = scan_code_item(data, code_off)
            for cmid in called:
                if cmid in sensitive_mids:
                    cats, target = sensitive_mids[cmid]
                    for cat in cats:
                        cat_callsites[cat][target].add(f"{cname}.{caller_mname}")
            for sid in ref_strs:
                if sid in url_str_ids:
                    if cname.startswith("com.lemaker."):
                        app_url_refs[cname].add(strings[sid])
                    else:
                        sdk_url_refs[pkg_key].add(strings[sid])

    print("\n=== SENSITIVE API CALL SITES ===")
    for cat in sorted(cat_callsites.keys()):
        print(f"\n[{cat}]")
        for target, callers in sorted(cat_callsites[cat].items()):
            # Group callers by package prefix for concise view, but always show com.lemaker.* explicitly
            app_c = sorted(x for x in callers if x.startswith("com.lemaker."))
            sdk_c = sorted(x for x in callers if not x.startswith("com.lemaker."))
            print(f"  {target}  (app={len(app_c)}, sdk={len(sdk_c)})")
            for x in app_c[:10]:
                print(f"    [APP] {x}")
            for x in sdk_c[:8]:
                print(f"    [SDK] {x}")
            if len(sdk_c) > 8:
                print(f"    [SDK] ... +{len(sdk_c) - 8} more")

    print("\n=== URLS REFERENCED BY FIRST-PARTY CODE (com.lemaker.*) ===")
    for cls, ulist in sorted(app_url_refs.items()):
        print(f"  {cls}:")
        for u in sorted(ulist):
            print(f"    {u}")

    print("\n=== URLS REFERENCED BY SDK PACKAGES ===")
    for pkg, ulist in sorted(sdk_url_refs.items()):
        print(f"  {pkg}: ({len(ulist)})")
        for u in sorted(ulist)[:12]:
            print(f"    {u}")

    # Save structured JSON report
    summary = {
        "dex_stats": {
            "classes": len(classes),
            "methods": len(methods),
            "fields": len(fields),
            "strings": len(strings),
        },
        "packages": dict(pkg_counts.most_common()),
        "app_classes": sorted(app_classes),
        "urls": urls,
        "ips": ips,
        "uuids": uuids,
        "app_url_refs": {k: sorted(v) for k, v in sorted(app_url_refs.items())},
        "sdk_url_refs": {k: sorted(v) for k, v in sorted(sdk_url_refs.items())},
        "sensitive_callsites": {
            cat: {t: sorted(cs) for t, cs in sorted(tmap.items())}
            for cat, tmap in sorted(cat_callsites.items())
        },
    }
    out_json = os.path.join(OUT_DIR, "dex_summary.json")
    with open(out_json, "w", encoding="utf-8") as f:
        json.dump(summary, f, indent=2)
    print(f"\nSaved full JSON report to {out_json}")


if __name__ == "__main__":
    main()
