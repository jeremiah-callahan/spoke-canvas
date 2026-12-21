#!/usr/bin/env python3
"""
Extract complete feature inventory from com.lemaker.swaglight:
1. All com.lemaker.swaglight.* classes grouped by subpackage.
2. Key methods and string constants for Activities, Services, Utils, and Domain Objects.
3. All English string resources from resources.arsc.
"""
import json
import os
import struct
from collections import defaultdict
from pathlib import Path

from analyze_apk import parse_string_pool
from analyze_dex import DEX_PATH, parse_class_methods_code, parse_dex, scan_code_item

REPO_ROOT = Path(__file__).resolve().parent.parent
ARSC_PATH = str(REPO_ROOT / "unpacked" / "resources.arsc")
OUT_PATH = str(REPO_ROOT / "analysis" / "feature_inventory.txt")


def extract_arsc_strings(arsc_path: str):
    """Extract global string pool and named string entries from resources.arsc."""
    data = open(arsc_path, "rb").read()
    ctype, chdr, csize = struct.unpack_from("<HHI", data, 0)
    assert ctype == 0x0002, f"Not RES_TABLE_TYPE: 0x{ctype:04x}"
    pos = chdr
    global_strings = []
    named_strings = defaultdict(list)  # entry_name -> [(lang, value)]

    while pos < len(data):
        t, hdr, sz = struct.unpack_from("<HHI", data, pos)
        if sz == 0:
            break
        if t == 0x0001:  # RES_STRING_POOL_TYPE (global)
            global_strings, _ = parse_string_pool(data, pos)
        elif t == 0x0200:  # RES_TABLE_PACKAGE_TYPE
            pkg_end = pos + sz
            type_strings_off, last_pub_type, key_strings_off = struct.unpack_from("<III", data, pos + 268)
            type_strings, _ = parse_string_pool(data, pos + type_strings_off)
            key_strings, _ = parse_string_pool(data, pos + key_strings_off)
            p2 = pos + hdr
            while p2 < pkg_end:
                t2, h2, s2 = struct.unpack_from("<HHI", data, p2)
                if s2 == 0:
                    break
                if t2 == 0x0201:  # RES_TABLE_TYPE_TYPE
                    type_id = data[p2 + 8]
                    entry_count, entries_start = struct.unpack_from("<II", data, p2 + 12)
                    # Config starts at p2 + 20; lang is at config + 8 (2 bytes)
                    cfg_lang = data[p2 + 28 : p2 + 30].decode("ascii", errors="ignore").strip("\x00")
                    cfg_country = data[p2 + 30 : p2 + 32].decode("ascii", errors="ignore").strip("\x00")
                    locale = f"{cfg_lang}-{cfg_country}".strip("-") or "default"
                    tname = type_strings[type_id - 1] if 0 < type_id <= len(type_strings) else f"t{type_id}"
                    if tname == "string":
                        offsets_base = p2 + h2
                        entries_base = p2 + entries_start
                        for eid in range(entry_count):
                            eoff = struct.unpack_from("<I", data, offsets_base + eid * 4)[0]
                            if eoff == 0xFFFFFFFF:
                                continue
                            ep = entries_base + eoff
                            esize, eflags, ekey = struct.unpack_from("<HHI", data, ep)
                            if (eflags & 0x0001) == 0:  # simple value (not bag)
                                v_size, v_res0, v_type, v_data = struct.unpack_from("<HBBI", data, ep + esize)
                                if v_type == 0x03 and v_data < len(global_strings):
                                    kname = key_strings[ekey] if ekey < len(key_strings) else f"k{ekey}"
                                    named_strings[kname].append((locale, global_strings[v_data]))
                p2 += s2
        pos += sz
    return named_strings


def main():
    lines = []
    data, strings, types, methods, fields, classes = parse_dex(DEX_PATH)

    # 1. Group all com.lemaker.* classes
    by_pkg = defaultdict(list)
    classes_by_name = {}
    for c in classes:
        cname = c["name"].lstrip("L").rstrip(";").replace("/", ".")
        classes_by_name[cname] = c
        if cname.startswith("com.lemaker."):
            if "$" not in cname:
                pkg = ".".join(cname.split(".")[:-1])
                short = cname.split(".")[-1]
                by_pkg[pkg].append((short, cname))

    lines.append("=== 1. ALL FIRST-PARTY CLASSES (com.lemaker.*) ===")
    for pkg in sorted(by_pkg.keys()):
        items = sorted(by_pkg[pkg])
        lines.append(f"\n[{pkg}] ({len(items)} top-level classes)")
        for short, full in items:
            sup = classes_by_name[full]["super"] or ""
            lines.append(f"  {short}  (extends {sup})")

    # 2. Dump methods of Utils, BalightObject, BalightInstance, and all key managers/services/activities
    interesting_classes = [
        "com.lemaker.swaglight.utils.Utils",
        "com.lemaker.swaglight.object.BalightObject",
        "com.lemaker.swaglight.instance.BalightInstance",
        "com.lemaker.swaglight.service.BluetoothServiceImp",
        "com.lemaker.swaglight.service.BluetoothLeService",
        "com.lemaker.swaglight.service.BluetoothService",
        "com.lemaker.swaglight.db.BlueLockProvider",
        "com.lemaker.swaglight.activity.BalightModeActivity",
        "com.lemaker.swaglight.activity.SettingBalightModeActivity",
        "com.lemaker.swaglight.activity.BalightActivity",
        "com.lemaker.swaglight.activity.BalightMActivity",
        "com.lemaker.swaglight.activity.BalightLActivity",
        "com.lemaker.swaglight.activity.RidingActivity",
        "com.lemaker.swaglight.activity.RidingMActivity",
        "com.lemaker.swaglight.activity.RidingLActivity",
        "com.lemaker.swaglight.activity.SettingsSActivity",
        "com.lemaker.swaglight.activity.SettingsMActivity",
        "com.lemaker.swaglight.activity.SettingsLActivity",
        "com.lemaker.swaglight.activity.PainToolsActivity",
        "com.lemaker.swaglight.activity.DevPhotoMngActivity",
        "com.lemaker.swaglight.activity.AlbumListActivity",
        "com.lemaker.swaglight.activity.AlbumSelectActivity",
        "com.lemaker.swaglight.activity.BrightnessSettingActivity",
        "com.lemaker.swaglight.activity.PlayGapSettingActivity",
        "com.lemaker.swaglight.activity.PlayGapBriNesActivity",
        "com.lemaker.swaglight.activity.SleepSettingActivity",
        "com.lemaker.swaglight.activity.ReverseSettingActivity",
        "com.lemaker.swaglight.activity.ChgDevNameActivity",
        "com.lemaker.swaglight.activity.BindGuideActivity",
        "com.lemaker.swaglight.activity.BleDeviceListActivity",
        "com.lemaker.swaglight.activity.DeviceListActivity",
        "com.lemaker.swaglight.activity.CameraActivity",
        "com.lemaker.swaglight.activity.CloundPhotoActivity",
    ]
    lines.append("\n\n=== 2. METHODS & CONSTANTS OF KEY CLASSES ===")
    for cname in interesting_classes:
        c = classes_by_name.get(cname)
        if not c:
            continue
        m_list = []
        all_strs = []
        for mid, flags, code_off in parse_class_methods_code(data, c["class_data_off"]):
            mname = methods[mid][1]
            if mname.startswith("access$") or mname in ("<init>", "<clinit>"):
                pass
            else:
                m_list.append(mname)
            _, ref_strs = scan_code_item(data, code_off)
            for sid in ref_strs:
                if sid < len(strings):
                    all_strs.append(strings[sid])
        # Also include static fields of this class
        cls_desc = "L" + cname.replace(".", "/") + ";"
        cls_fields = sorted(set(f[2] for f in fields if f[0] == cls_desc))
        lines.append(f"\n--- {cname} ---")
        lines.append(f"  methods ({len(m_list)}): {', '.join(sorted(set(m_list)))}")
        if cls_fields:
            lines.append(f"  fields ({len(cls_fields)}): {', '.join(cls_fields[:40])}")
        uniq_strs = [s for s in dict.fromkeys(all_strs) if len(s) > 1 and not s.startswith("#")]
        if uniq_strs:
            lines.append(f"  strings: {uniq_strs[:30]}")

    # 3. English strings from resources.arsc
    named = extract_arsc_strings(ARSC_PATH)
    lines.append(f"\n\n=== 3. APP UI STRINGS FROM resources.arsc ({len(named)} keys) ===")
    for k in sorted(named.keys()):
        # Prefer default or en locale
        vals = dict(named[k])
        val = vals.get("en") or vals.get("en-US") or vals.get("default") or named[k][0][1]
        val_clean = val.replace("\n", "\\n")
        if len(val_clean) > 140:
            val_clean = val_clean[:140] + "..."
        lines.append(f"  {k} = {val_clean}")

    with open(OUT_PATH, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")
    print(f"Wrote {OUT_PATH} ({len(lines)} lines)")


if __name__ == "__main__":
    main()
