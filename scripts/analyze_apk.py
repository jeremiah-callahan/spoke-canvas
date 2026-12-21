#!/usr/bin/env python3
"""
Static analysis helper for com.lemaker.swaglight APK.
Pure Python stdlib: inspects APK Signing Block (v2/v3/Play Frosting),
decodes binary AndroidManifest.xml (AXML), and summarizes components/permissions.
"""
import hashlib
import os
import struct
import sys
import zipfile
from pathlib import Path
from xml.sax.saxutils import escape

REPO_ROOT = Path(__file__).resolve().parent.parent
APK_PATH = str(REPO_ROOT / "apk" / "com.lemaker.swaglight.apk")
UNPACKED_DIR = str(REPO_ROOT / "unpacked")
OUT_DIR = str(REPO_ROOT / "analysis")


def inspect_apk_signing_block(apk_path: str):
    data = open(apk_path, "rb").read()
    # Locate End of Central Directory (EOCD): PK\x05\x06
    eocd_sig = b"PK\x05\x06"
    eocd_pos = data.rfind(eocd_sig, max(0, len(data) - 65557))
    if eocd_pos == -1:
        print("EOCD not found")
        return
    cd_size, cd_offset = struct.unpack_from("<II", data, eocd_pos + 12)
    print(f"ZIP EOCD at {eocd_pos}, CentralDir offset={cd_offset}, size={cd_size}")
    if cd_offset < 24:
        print("No APK Signing Block (CD offset too small)")
        return
    magic = data[cd_offset - 16 : cd_offset]
    if magic != b"APK Sig Block 42":
        print(f"No APK Sig Block 42 before CentralDir (found {magic!r})")
        return
    block_size_footer = struct.unpack_from("<Q", data, cd_offset - 24)[0]
    block_start = cd_offset - block_size_footer - 8
    block_size_header = struct.unpack_from("<Q", data, block_start)[0]
    print(
        f"APK Sig Block 42 FOUND! start={block_start}, "
        f"header_size={block_size_header}, footer_size={block_size_footer}"
    )
    KNOWN_IDS = {
        0x7109871A: "APK Signature Scheme v2",
        0xF05368C0: "APK Signature Scheme v3",
        0x1B93AD61: "APK Signature Scheme v3.1",
        0x2146444E: "Google Play Frosting (Play Store distribution proof)",
        0x504B4453: "Dependency Info Block (Google Play)",
        0x42726577: "Verity Padding Block",
        0x6DFF800D: "Source Stamp v1",
        0x2B09189E: "Source Stamp v2",
    }
    pos = block_start + 8
    end = cd_offset - 24
    while pos < end:
        pair_len = struct.unpack_from("<Q", data, pos)[0]
        pair_id = struct.unpack_from("<I", data, pos + 8)[0]
        val_len = pair_len - 4
        name = KNOWN_IDS.get(pair_id, "Unknown")
        print(f"  Block ID 0x{pair_id:08x} ({name}): {val_len} bytes")
        pos += 8 + pair_len


# --- Binary AXML (AndroidManifest.xml) Decoder ---
RES_XML_TYPE = 0x0003
RES_STRING_POOL_TYPE = 0x0001
RES_XML_RESOURCE_MAP_TYPE = 0x0180
RES_XML_START_NAMESPACE_TYPE = 0x0100
RES_XML_END_NAMESPACE_TYPE = 0x0101
RES_XML_START_ELEMENT_TYPE = 0x0102
RES_XML_END_ELEMENT_TYPE = 0x0103
RES_XML_CDATA_TYPE = 0x0104

TYPE_NULL = 0x00
TYPE_REFERENCE = 0x01
TYPE_ATTRIBUTE = 0x02
TYPE_STRING = 0x03
TYPE_FLOAT = 0x04
TYPE_DIMENSION = 0x05
TYPE_FRACTION = 0x06
TYPE_INT_DEC = 0x10
TYPE_INT_HEX = 0x11
TYPE_INT_BOOLEAN = 0x12


def parse_string_pool(data: bytes, offset: int):
    chunk_type, header_size, chunk_size = struct.unpack_from("<HHI", data, offset)
    string_count, style_count, flags, strings_start, styles_start = struct.unpack_from(
        "<IIIII", data, offset + 8
    )
    is_utf8 = bool(flags & (1 << 8))
    offsets_base = offset + header_size
    strings_base = offset + strings_start
    strings = []
    for i in range(string_count):
        str_off = struct.unpack_from("<I", data, offsets_base + i * 4)[0]
        p = strings_base + str_off
        if is_utf8:
            # skip char len (1 or 2 bytes)
            b0 = data[p]
            p += 2 if (b0 & 0x80) else 1
            # byte len (1 or 2 bytes)
            b1 = data[p]
            if b1 & 0x80:
                byte_len = ((b1 & 0x7F) << 8) | data[p + 1]
                p += 2
            else:
                byte_len = b1
                p += 1
            s = data[p : p + byte_len].decode("utf-8", errors="replace")
        else:
            u16_len = struct.unpack_from("<H", data, p)[0]
            p += 2
            if u16_len & 0x8000:
                u16_len = ((u16_len & 0x7FFF) << 16) | struct.unpack_from("<H", data, p)[0]
                p += 2
            s = data[p : p + u16_len * 2].decode("utf-16-le", errors="replace")
        strings.append(s)
    return strings, offset + chunk_size


def format_attr_value(val_type: int, raw_data: int, raw_str_idx: int, strings):
    if val_type == TYPE_STRING:
        return strings[raw_data] if 0 <= raw_data < len(strings) else ""
    if raw_str_idx != 0xFFFFFFFF and 0 <= raw_str_idx < len(strings):
        return strings[raw_str_idx]
    if val_type == TYPE_INT_BOOLEAN:
        return "true" if raw_data != 0 else "false"
    if val_type == TYPE_INT_DEC:
        return str(struct.unpack("<i", struct.pack("<I", raw_data))[0])
    if val_type == TYPE_INT_HEX:
        return f"0x{raw_data:x}"
    if val_type == TYPE_REFERENCE:
        return f"@0x{raw_data:08x}"
    if val_type == TYPE_FLOAT:
        return str(struct.unpack("<f", struct.pack("<I", raw_data))[0])
    return f"0x{raw_data:x}(t={val_type})"


def decode_axml(data: bytes) -> str:
    chunk_type, header_size, file_size = struct.unpack_from("<HHI", data, 0)
    assert chunk_type == RES_XML_TYPE, f"Not AXML: 0x{chunk_type:04x}"
    pos = header_size
    strings = []
    ns_map = {}  # uri -> prefix
    pending_ns = []
    lines = ['<?xml version="1.0" encoding="utf-8"?>']
    indent = 0

    def get_str(idx):
        return strings[idx] if 0 <= idx < len(strings) else ""

    while pos < len(data):
        ctype, chdr, csize = struct.unpack_from("<HHI", data, pos)
        if csize == 0:
            break
        if ctype == RES_STRING_POOL_TYPE:
            strings, _ = parse_string_pool(data, pos)
        elif ctype == RES_XML_RESOURCE_MAP_TYPE:
            pass
        elif ctype == RES_XML_START_NAMESPACE_TYPE:
            prefix_idx, uri_idx = struct.unpack_from("<II", data, pos + chdr)
            prefix = get_str(prefix_idx)
            uri = get_str(uri_idx)
            ns_map[uri] = prefix
            pending_ns.append((prefix, uri))
        elif ctype == RES_XML_END_NAMESPACE_TYPE:
            pass
        elif ctype == RES_XML_START_ELEMENT_TYPE:
            ns_idx, name_idx, attr_start, attr_size, attr_count = struct.unpack_from(
                "<IIHHH", data, pos + chdr
            )
            tag = get_str(name_idx)
            attrs = []
            for pfx, uri in pending_ns:
                attrs.append(f'xmlns:{pfx}="{escape(uri)}"')
            pending_ns.clear()
            attr_base = pos + chdr + attr_start
            for i in range(attr_count):
                a_ns, a_name, a_raw_str, a_size, a_res0, a_type, a_data = struct.unpack_from(
                    "<IIIHBBI", data, attr_base + i * attr_size
                )
                aname = get_str(a_name)
                if a_ns != 0xFFFFFFFF:
                    auri = get_str(a_ns)
                    apfx = ns_map.get(auri, "ns")
                    if apfx:
                        aname = f"{apfx}:{aname}"
                aval = format_attr_value(a_type, a_data, a_raw_str, strings)
                attrs.append(f'{aname}="{escape(aval)}"')
            pad = "  " * indent
            if attrs:
                lines.append(f"{pad}<{tag} " + " ".join(attrs) + ">")
            else:
                lines.append(f"{pad}<{tag}>")
            indent += 1
        elif ctype == RES_XML_END_ELEMENT_TYPE:
            ns_idx, name_idx = struct.unpack_from("<II", data, pos + chdr)
            tag = get_str(name_idx)
            indent = max(0, indent - 1)
            lines.append(f'{"  " * indent}</{tag}>')
        elif ctype == RES_XML_CDATA_TYPE:
            data_idx = struct.unpack_from("<I", data, pos + chdr)[0]
            lines.append(f'{"  " * indent}{escape(get_str(data_idx))}')
        pos += csize
    return "\n".join(lines) + "\n"


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    print("=== APK SIGNING BLOCK ===")
    inspect_apk_signing_block(APK_PATH)

    print("\n=== DECODING ANDROIDMANIFEST.XML ===")
    manifest_raw = open(os.path.join(UNPACKED_DIR, "AndroidManifest.xml"), "rb").read()
    manifest_xml = decode_axml(manifest_raw)
    out_manifest = os.path.join(OUT_DIR, "AndroidManifest.decoded.xml")
    with open(out_manifest, "w", encoding="utf-8") as f:
        f.write(manifest_xml)
    print(f"Wrote {out_manifest} ({len(manifest_xml)} chars)")
    print(manifest_xml)


if __name__ == "__main__":
    main()
