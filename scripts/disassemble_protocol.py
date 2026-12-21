#!/usr/bin/env python3
"""
Pure-Python Dalvik bytecode disassembler + offline/location impact auditor
for extracting the exact Swaglight Quad wire protocol from unpacked/classes.dex.
"""
import os
import struct
from collections import defaultdict
from pathlib import Path

from analyze_dex import (
    DEX_PATH,
    OPCODE_SIZES,
    parse_class_methods_code,
    parse_dex,
    read_uleb128,
    scan_code_item,
)

REPO_ROOT = Path(__file__).resolve().parent.parent
OUT_DIR = REPO_ROOT / "analysis"


# Complete Dalvik opcode names (0x00..0xFF)
OP_NAMES = {
    0x00: "nop", 0x01: "move", 0x02: "move/from16", 0x03: "move/16",
    0x04: "move-wide", 0x05: "move-wide/from16", 0x06: "move-wide/16",
    0x07: "move-object", 0x08: "move-object/from16", 0x09: "move-object/16",
    0x0A: "move-result", 0x0B: "move-result-wide", 0x0C: "move-result-object",
    0x0D: "move-exception", 0x0E: "return-void", 0x0F: "return",
    0x10: "return-wide", 0x11: "return-object",
    0x12: "const/4", 0x13: "const/16", 0x14: "const", 0x15: "const/high16",
    0x16: "const-wide/16", 0x17: "const-wide/32", 0x18: "const-wide", 0x19: "const-wide/high16",
    0x1A: "const-string", 0x1B: "const-string/jumbo", 0x1C: "const-class",
    0x1D: "monitor-enter", 0x1E: "monitor-exit", 0x1F: "check-cast",
    0x20: "instance-of", 0x21: "array-length", 0x22: "new-instance", 0x23: "new-array",
    0x24: "filled-new-array", 0x25: "filled-new-array/range", 0x26: "fill-array-data",
    0x27: "throw", 0x28: "goto", 0x29: "goto/16", 0x2A: "goto/32",
    0x2B: "packed-switch", 0x2C: "sparse-switch",
    0x2D: "cmpl-float", 0x2E: "cmpg-float", 0x2F: "cmpl-double", 0x30: "cmpg-double", 0x31: "cmp-long",
    0x32: "if-eq", 0x33: "if-ne", 0x34: "if-lt", 0x35: "if-ge", 0x36: "if-gt", 0x37: "if-le",
    0x38: "if-eqz", 0x39: "if-nez", 0x3A: "if-ltz", 0x3B: "if-gez", 0x3C: "if-gtz", 0x3D: "if-lez",
    0x44: "aget", 0x45: "aget-wide", 0x46: "aget-object", 0x47: "aget-boolean",
    0x48: "aget-byte", 0x49: "aget-char", 0x4A: "aget-short",
    0x4B: "aput", 0x4C: "aput-wide", 0x4D: "aput-object", 0x4E: "aput-boolean",
    0x4F: "aput-byte", 0x50: "aput-char", 0x51: "aput-short",
    0x52: "iget", 0x53: "iget-wide", 0x54: "iget-object", 0x55: "iget-boolean",
    0x56: "iget-byte", 0x57: "iget-char", 0x58: "iget-short",
    0x59: "iput", 0x5A: "iput-wide", 0x5B: "iput-object", 0x5C: "iput-boolean",
    0x5D: "iput-byte", 0x5E: "iput-char", 0x5F: "iput-short",
    0x60: "sget", 0x61: "sget-wide", 0x62: "sget-object", 0x63: "sget-boolean",
    0x64: "sget-byte", 0x65: "sget-char", 0x66: "sget-short",
    0x67: "sput", 0x68: "sput-wide", 0x69: "sput-object", 0x6A: "sput-boolean",
    0x6B: "sput-byte", 0x6C: "sput-char", 0x6D: "sput-short",
    0x6E: "invoke-virtual", 0x6F: "invoke-super", 0x70: "invoke-direct",
    0x71: "invoke-static", 0x72: "invoke-interface",
    0x74: "invoke-virtual/range", 0x75: "invoke-super/range", 0x76: "invoke-direct/range",
    0x77: "invoke-static/range", 0x78: "invoke-interface/range",
    0x7B: "neg-int", 0x7C: "not-int", 0x7D: "neg-long", 0x7E: "not-long",
    0x7F: "neg-float", 0x80: "neg-double",
    0x81: "int-to-long", 0x82: "int-to-float", 0x83: "int-to-double",
    0x84: "long-to-int", 0x85: "long-to-float", 0x86: "long-to-double",
    0x87: "float-to-int", 0x88: "float-to-long", 0x89: "float-to-double",
    0x8A: "double-to-int", 0x8B: "double-to-long", 0x8C: "double-to-float",
    0x8D: "int-to-byte", 0x8E: "int-to-char", 0x8F: "int-to-short",
    0x90: "add-int", 0x91: "sub-int", 0x92: "mul-int", 0x93: "div-int", 0x94: "rem-int",
    0x95: "and-int", 0x96: "or-int", 0x97: "xor-int", 0x98: "shl-int", 0x99: "shr-int", 0x9A: "ushr-int",
    0x9B: "add-long", 0x9C: "sub-long", 0x9D: "mul-long", 0x9E: "div-long", 0x9F: "rem-long",
    0xA0: "and-long", 0xA1: "or-long", 0xA2: "xor-long", 0xA3: "shl-long", 0xA4: "shr-long", 0xA5: "ushr-long",
    0xA6: "add-float", 0xA7: "sub-float", 0xA8: "mul-float", 0xA9: "div-float", 0xAA: "rem-float",
    0xAB: "add-double", 0xAC: "sub-double", 0xAD: "mul-double", 0xAE: "div-double", 0xAF: "rem-double",
    0xB0: "add-int/2addr", 0xB1: "sub-int/2addr", 0xB2: "mul-int/2addr", 0xB3: "div-int/2addr", 0xB4: "rem-int/2addr",
    0xB5: "and-int/2addr", 0xB6: "or-int/2addr", 0xB7: "xor-int/2addr", 0xB8: "shl-int/2addr", 0xB9: "shr-int/2addr", 0xBA: "ushr-int/2addr",
    0xBB: "add-long/2addr", 0xBC: "sub-long/2addr", 0xBD: "mul-long/2addr", 0xBE: "div-long/2addr", 0xBF: "rem-long/2addr",
    0xC0: "and-long/2addr", 0xC1: "or-long/2addr", 0xC2: "xor-long/2addr", 0xC3: "shl-long/2addr", 0xC4: "shr-long/2addr", 0xC5: "ushr-long/2addr",
    0xC6: "add-float/2addr", 0xC7: "sub-float/2addr", 0xC8: "mul-float/2addr", 0xC9: "div-float/2addr", 0xCA: "rem-float/2addr",
    0xCB: "add-double/2addr", 0xCC: "sub-double/2addr", 0xCD: "mul-double/2addr", 0xCE: "div-double/2addr", 0xCF: "rem-double/2addr",
    0xD0: "add-int/lit16", 0xD1: "rsub-int", 0xD2: "mul-int/lit16", 0xD3: "div-int/lit16", 0xD4: "rem-int/lit16",
    0xD5: "and-int/lit16", 0xD6: "or-int/lit16", 0xD7: "xor-int/lit16",
    0xD8: "add-int/lit8", 0xD9: "rsub-int/lit8", 0xDA: "mul-int/lit8", 0xDB: "div-int/lit8", 0xDC: "rem-int/lit8",
    0xDD: "and-int/lit8", 0xDE: "or-int/lit8", 0xDF: "xor-int/lit8", 0xE0: "shl-int/lit8", 0xE1: "shr-int/lit8", 0xE2: "ushr-int/lit8",
}


def s8(v):
    return v - 256 if v >= 128 else v


def s16(v):
    return v - 65536 if v >= 32768 else v


def s32(v):
    return v - (1 << 32) if v >= (1 << 31) else v


def short_cls(desc: str) -> str:
    return desc.lstrip("L").rstrip(";").split("/")[-1]


def fmt_method(methods, idx):
    cls, name, shorty, ret = methods[idx]
    return f"{short_cls(cls)}.{name}({shorty}->{short_cls(ret)})"


def fmt_field(fields, idx):
    cls, ftype, name = fields[idx]
    return f"{short_cls(cls)}.{name}:{short_cls(ftype)}"


def disassemble_method(data, code_off, strings, types, methods, fields):
    regs_size, ins_size, outs_size, tries_size = struct.unpack_from("<HHHH", data, code_off)
    insns_size = struct.unpack_from("<I", data, code_off + 12)[0]
    base = code_off + 16
    out = [f"    .registers {regs_size}, .params {ins_size} (p0=v{regs_size - ins_size})"]
    pc = 0
    while pc < insns_size:
        u0 = struct.unpack_from("<H", data, base + pc * 2)[0]
        op = u0 & 0xFF
        hi = (u0 >> 8) & 0xFF

        if u0 == 0x0100:  # packed-switch-payload
            sz = struct.unpack_from("<H", data, base + (pc + 1) * 2)[0]
            first_key = struct.unpack_from("<i", data, base + (pc + 2) * 2)[0]
            targets = [struct.unpack_from("<i", data, base + (pc + 4 + i * 2) * 2)[0] for i in range(sz)]
            out.append(f"    {pc:04x}: packed-switch-payload first={first_key} offsets={targets}")
            pc += sz * 2 + 4
            continue
        if u0 == 0x0200:  # sparse-switch-payload
            sz = struct.unpack_from("<H", data, base + (pc + 1) * 2)[0]
            keys = [struct.unpack_from("<i", data, base + (pc + 2 + i * 2) * 2)[0] for i in range(sz)]
            targets = [struct.unpack_from("<i", data, base + (pc + 2 + sz * 2 + i * 2) * 2)[0] for i in range(sz)]
            out.append(f"    {pc:04x}: sparse-switch-payload map={dict(zip(keys, targets))}")
            pc += sz * 4 + 2
            continue
        if u0 == 0x0300:  # fill-array-data-payload
            elem_w, sz = struct.unpack_from("<HI", data, base + (pc + 1) * 2)
            raw = data[base + (pc + 4) * 2 : base + (pc + 4) * 2 + sz * elem_w]
            out.append(f"    {pc:04x}: fill-array-data-payload w={elem_w} n={sz} hex={raw[:64].hex()}{'...' if len(raw)>64 else ''}")
            pc += ((sz * elem_w + 1) // 2) + 4
            continue

        name = OP_NAMES.get(op, f"op_{op:02x}")
        sz = OPCODE_SIZES[op]
        u1 = struct.unpack_from("<H", data, base + (pc + 1) * 2)[0] if sz >= 2 and pc + 1 < insns_size else 0
        u2 = struct.unpack_from("<H", data, base + (pc + 2) * 2)[0] if sz >= 3 and pc + 2 < insns_size else 0

        if op in (0x00, 0x0E):
            desc = ""
        elif op in (0x0A, 0x0B, 0x0C, 0x0D, 0x0F, 0x10, 0x11, 0x1D, 0x1E, 0x27):
            desc = f"v{hi}"
        elif op in (0x01, 0x04, 0x07, 0x21) or (0x7B <= op <= 0x8F) or (0xB0 <= op <= 0xCF):
            desc = f"v{hi & 0xF}, v{hi >> 4}"
        elif op in (0x02, 0x05, 0x08):
            desc = f"v{hi}, v{u1}"
        elif op == 0x12:  # const/4
            v = (hi >> 4)
            if v >= 8: v -= 16
            desc = f"v{hi & 0xF}, #{v} (0x{v & 0xF:x})"
        elif op in (0x13, 0x16):  # const/16, const-wide/16
            desc = f"v{hi}, #{s16(u1)} (0x{u1:x})"
        elif op in (0x15, 0x19):  # const/high16
            desc = f"v{hi}, #0x{u1:04x}0000"
        elif op in (0x14, 0x17):  # const 32
            val = u1 | (u2 << 16)
            desc = f"v{hi}, #{s32(val)} (0x{val:08x})"
        elif op == 0x18:  # const-wide 64
            val = struct.unpack_from("<q", data, base + (pc + 1) * 2)[0]
            desc = f"v{hi}, #{val} (0x{val & ((1<<64)-1):016x})"
        elif op == 0x1A:
            desc = f"v{hi}, {strings[u1]!r}"
        elif op == 0x1B:
            sid = u1 | (u2 << 16)
            desc = f"v{hi}, {strings[sid]!r}"
        elif op in (0x1C, 0x1F, 0x22):
            desc = f"v{hi}, {short_cls(types[u1])}"
        elif op in (0x20, 0x23):
            desc = f"v{hi & 0xF}, v{hi >> 4}, {short_cls(types[u1])}"
        elif op in (0x26, 0x2B, 0x2C):
            off = s32(u1 | (u2 << 16))
            desc = f"v{hi}, +{off} -> {pc + off:04x}"
        elif op == 0x28:
            desc = f"-> {pc + s8(hi):04x}"
        elif op == 0x29:
            desc = f"-> {pc + s16(u1):04x}"
        elif op == 0x2A:
            desc = f"-> {pc + s32(u1 | (u2 << 16)):04x}"
        elif 0x2D <= op <= 0x31 or 0x44 <= op <= 0x51 or 0x90 <= op <= 0xAF:
            desc = f"v{hi}, v{u1 & 0xFF}, v{u1 >> 8}"
        elif 0x32 <= op <= 0x37:
            desc = f"v{hi & 0xF}, v{hi >> 4}, -> {pc + s16(u1):04x}"
        elif 0x38 <= op <= 0x3D:
            desc = f"v{hi}, -> {pc + s16(u1):04x}"
        elif 0x52 <= op <= 0x5F:
            desc = f"v{hi & 0xF}, v{hi >> 4}, {fmt_field(fields, u1)}"
        elif 0x60 <= op <= 0x6D:
            desc = f"v{hi}, {fmt_field(fields, u1)}"
        elif op in (0x6E, 0x6F, 0x70, 0x71, 0x72, 0x24):
            argc = hi >> 4
            regs = [u2 & 0xF, (u2 >> 4) & 0xF, (u2 >> 8) & 0xF, (u2 >> 12) & 0xF, hi & 0xF][:argc]
            rstr = ", ".join(f"v{r}" for r in regs)
            target = short_cls(types[u1]) if op == 0x24 else fmt_method(methods, u1)
            desc = f"{{{rstr}}}, {target}"
        elif op in (0x74, 0x75, 0x76, 0x77, 0x78, 0x25):
            rstr = f"v{u2}..v{u2 + hi - 1}" if hi > 0 else ""
            target = short_cls(types[u1]) if op == 0x25 else fmt_method(methods, u1)
            desc = f"{{{rstr}}}, {target}"
        elif 0xD0 <= op <= 0xD7:
            desc = f"v{hi & 0xF}, v{hi >> 4}, #{s16(u1)} (0x{u1:x})"
        elif 0xD8 <= op <= 0xE2:
            desc = f"v{hi}, v{u1 & 0xFF}, #{s8(u1 >> 8)} (0x{u1 >> 8:x})"
        else:
            desc = f"raw=0x{u0:04x}"

        out.append(f"    {pc:04x}: {name} {desc}".rstrip())
        pc += sz
    return out


def audit_offline_and_location_impact(data, strings, methods, classes):
    """Exhaustively enumerate every com.lemaker.* class referencing internet or location APIs."""
    net_tokens = (
        "HttpURLConnection", "HttpClient", "DefaultHttpClient", "HttpGet", "HttpPost",
        "HttpRequest", "HttpUtils", "OkHttp", "DownloadManager", "WebView",
        "ConnectivityManager", "WifiManager", "URL;", "Socket;", "sharesdk", "com/mob",
    )
    loc_tokens = (
        "LocationManager", "LocationListener", "Landroid/location/",
        "com/amap/", "com/loc/", "GPSService", "GPSMNG", "GPSObject",
    )
    net_hits = defaultdict(set)
    loc_hits = defaultdict(set)

    for c in classes:
        cname = c["name"].lstrip("L").rstrip(";").replace("/", ".")
        if not cname.startswith("com.lemaker."):
            continue
        for mid, flags, code_off in parse_class_methods_code(data, c["class_data_off"]):
            mname = methods[mid][1]
            called, rstrs = scan_code_item(data, code_off)
            for cmid in called:
                tcls, tm = methods[cmid][0], methods[cmid][1]
                sig = f"{tcls}->{tm}"
                if any(tok in sig for tok in net_tokens) and "BluetoothSocket" not in sig:
                    net_hits[cname].add(f"{mname} -> {short_cls(tcls)}.{tm}")
                if any(tok in sig for tok in loc_tokens):
                    loc_hits[cname].add(f"{mname} -> {short_cls(tcls)}.{tm}")
            for sid in rstrs:
                s = strings[sid]
                if s.startswith("http://") or s.startswith("https://"):
                    net_hits[cname].add(f"{mname} URL: {s}")
                if "LOCATION" in s or s == "gps":
                    loc_hits[cname].add(f"{mname} STR: {s}")

    return net_hits, loc_hits


def main():
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    data, strings, types, methods, fields, classes = parse_dex(DEX_PATH)
    cby = {c["name"].lstrip("L").rstrip(";").replace("/", "."): c for c in classes}

    # 1. Offline & No-Location Impact Matrix
    net_hits, loc_hits = audit_offline_and_location_impact(data, strings, methods, classes)
    impact_lines = ["=== ALL FIRST-PARTY CLASSES USING INTERNET / NETWORK / WEBVIEW / SHARESDK ==="]
    for cls in sorted(net_hits):
        impact_lines.append(f"\n[{cls}]")
        for h in sorted(net_hits[cls]):
            impact_lines.append(f"  {h}")
    impact_lines.append("\n\n=== ALL FIRST-PARTY CLASSES USING LOCATION / GPS / AMAP ===")
    for cls in sorted(loc_hits):
        impact_lines.append(f"\n[{cls}]")
        for h in sorted(loc_hits[cls]):
            impact_lines.append(f"  {h}")

    impact_path = OUT_DIR / "offline_location_impact.txt"
    impact_path.write_text("\n".join(impact_lines) + "\n", encoding="utf-8")
    print(f"Wrote {impact_path} ({len(impact_lines)} lines)")

    # 2. Disassemble key protocol & encoding methods
    targets = {
        "com.lemaker.swaglight.utils.Utils": {
            "makeFrame", "calcChecksum", "hexStrCheckSum", "HexString2Bytes", "bytes2HexString",
            "Int2HexStr", "HexStringAppendZeor", "Host2Dev", "Dev2Host",
            "buildInitDevice", "parseInitDevice",
            "buildGetDeviceInfo", "parseGetDeviceInfo",
            "buildGetClipId", "parseGetClipId",
            "buildRequestSendRes", "parseRequestSendRes",
            "buildOpenRes", "parseOpenRes",
            "buildTransRes", "buildTransRes2", "buildTransResForBle", "parseTransRes",
            "buildCloseRes", "parseCloseRes",
            "buildPlayRes", "parsePlayRes",
            "buildDelRes", "parseDelRes",
            "buildLock", "parseLock",
            "buildUnLock", "parseUnLock",
            "buildDormaintDev", "parseDormaintDev",
            "buildWakeupDev", "parseWakeupDev",
            "buildConfigSleepMode", "parseConfigSleepMode",
            "buildChangeDevName", "parseChangeDevName",
            "parseDeviceSpeedInfo", "parseErrCode", "parseHeader", "parseCmdStr",
            "parsePkgLength", "parseActureContentLength", "trimData",
        },
        "com.lemaker.swaglight.object.Frame": None,
        "com.lemaker.swaglight.utils.SampleGattAttributes": None,
        "com.lemaker.swaglight.service.BluetoothLeService": {
            "<clinit>", "doWithCharacteristicData", "setCharacteristicNotification",
            "writeCharacteristic", "sendCMD", "sendDelayCMD",
        },
        "com.lemaker.swaglight.service.BluetoothLeService$2": None,
        "com.lemaker.swaglight.service.BluetoothLeService$SendMsgThread": None,
        "com.lemaker.swaglight.service.BluetoothServiceImp": {"doWidthData", "VerifyClipInfo", "requestSendAlbum"},
        "com.lemaker.swaglight.object.BalightObject": {
            "openStream", "openStreamFromImg", "postNextStream", "postNextStreamFromImg",
            "rePostStream", "closeStream", "playRes", "playSentRes", "delRes",
            "requestSendRes", "sendAlbum", "sendPhoto", "sendGif", "decodeAlbumPhotos",
            "bitget", "bitset",
        },
        "com.lemaker.swaglight.object.BitmapEncode": None,
        "com.lemaker.balight.util.Constants": None,
        "com.lemaker.swaglight.utils.TEAUtils": None,
    }

    dis_lines = []
    for cname, mfilter in targets.items():
        c = cby.get(cname)
        if not c:
            continue
        dis_lines.append(f"\n============================================================")
        dis_lines.append(f"CLASS {cname}")
        dis_lines.append(f"============================================================")
        for mid, flags, code_off in parse_class_methods_code(data, c["class_data_off"]):
            mname = methods[mid][1]
            if mfilter is not None and mname not in mfilter:
                continue
            shorty, ret = methods[mid][2], methods[mid][3]
            dis_lines.append(f"\n  METHOD {mname} ({shorty} -> {short_cls(ret)}):")
            dis_lines.extend(disassemble_method(data, code_off, strings, types, methods, fields))

    dis_path = OUT_DIR / "protocol_disasm.txt"
    dis_path.write_text("\n".join(dis_lines) + "\n", encoding="utf-8")
    print(f"Wrote {dis_path} ({len(dis_lines)} lines)")


if __name__ == "__main__":
    main()
