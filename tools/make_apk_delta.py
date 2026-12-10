#!/usr/bin/env python3
"""
Generate and verify bit-exact incremental APK update patches (WFDP v1).

Format (all multi-byte integers are big-endian):
  Header (uncompressed, 77 bytes):
    4B  magic: b"WFDP"
    1B  version: 1
    32B base_sha256   (SHA-256 of old.apk)
    32B target_sha256 (SHA-256 of new.apk)
    8B  target_size   (uint64 byte length of new.apk)
  Body (GZIP stream of opcodes):
    0x01 + uint64(old_offset) + uint64(length) : COPY bytes from old.apk
    0x02 + uint64(length) + <length bytes>     : LITERAL bytes
    0x00                                       : EOF

Because Android APKs are ZIP archives where ~95%+ of bytes (Proton, DXVK, Box64,
native libs, icons) are unchanged ZIP entry payloads across releases, matching
both full local entries and entry payloads (independent of ZIP timestamps/extra
fields) shrinks a ~250 MB APK update down to ~3-15 MB while reconstructing the
exact signed target APK byte-for-byte.
"""
import gzip
import hashlib
import io
import os
import struct
import sys
import zipfile

MAGIC = b"WFDP"
VERSION = 1
OP_EOF = 0x00
OP_COPY = 0x01
OP_DATA = 0x02
MIN_COPY_LEN = 512
CHUNK_SIZE = 256 * 1024


def sha256_file(path: str) -> bytes:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            buf = f.read(CHUNK_SIZE)
            if not buf:
                break
            h.update(buf)
    return h.digest()


def sha256_span(f, offset: int, length: int) -> bytes:
    h = hashlib.sha256()
    f.seek(offset)
    remaining = length
    while remaining > 0:
        buf = f.read(min(CHUNK_SIZE, remaining))
        if not buf:
            break
        h.update(buf)
        remaining -= len(buf)
    return h.digest()


def zip_entry_spans(path: str):
    """Return sorted list of (local_header_off, payload_off, payload_len, end_off) for ZIP entries."""
    spans = []
    with zipfile.ZipFile(path, "r") as zf, open(path, "rb") as raw:
        infos = sorted(zf.infolist(), key=lambda i: i.header_offset)
        for info in infos:
            off = info.header_offset
            raw.seek(off)
            hdr = raw.read(30)
            if len(hdr) < 30 or hdr[:4] != b"PK\x03\x04":
                continue
            name_len, extra_len = struct.unpack("<HH", hdr[26:30])
            payload_off = off + 30 + name_len + extra_len
            payload_len = info.compress_size
            end_off = payload_off + payload_len
            spans.append((off, payload_off, payload_len, end_off))
    return spans


def write_data(gz, raw_file, offset: int, length: int):
    if length <= 0:
        return
    gz.write(struct.pack(">BQ", OP_DATA, length))
    raw_file.seek(offset)
    remaining = length
    while remaining > 0:
        buf = raw_file.read(min(CHUNK_SIZE, remaining))
        if not buf:
            raise EOFError("Unexpected EOF reading target APK")
        gz.write(buf)
        remaining -= len(buf)


def create_delta(old_path: str, new_path: str, out_path: str):
    base_sha = sha256_file(old_path)
    target_sha = sha256_file(new_path)
    target_size = os.path.getsize(new_path)

    old_spans = zip_entry_spans(old_path)
    new_spans = zip_entry_spans(new_path)

    # Index old APK full entries and payloads by (length, sha256) -> offset.
    old_index = {}
    with open(old_path, "rb") as old_f:
        for hdr_off, pay_off, pay_len, end_off in old_spans:
            full_len = end_off - hdr_off
            if full_len >= MIN_COPY_LEN:
                key = (full_len, sha256_span(old_f, hdr_off, full_len))
                old_index.setdefault(key, hdr_off)
            if pay_len >= MIN_COPY_LEN:
                key = (pay_len, sha256_span(old_f, pay_off, pay_len))
                old_index.setdefault(key, pay_off)

    copied_bytes = 0
    literal_bytes = 0
    ops = []  # list of (OP_COPY, old_off, length) or (OP_DATA, new_off, length)

    def add_copy(old_off: int, length: int):
        nonlocal copied_bytes
        if length <= 0:
            return
        copied_bytes += length
        if ops and ops[-1][0] == OP_COPY and ops[-1][1] + ops[-1][2] == old_off:
            ops[-1] = (OP_COPY, ops[-1][1], ops[-1][2] + length)
        else:
            ops.append((OP_COPY, old_off, length))

    def add_data(new_off: int, length: int):
        nonlocal literal_bytes
        if length <= 0:
            return
        literal_bytes += length
        if ops and ops[-1][0] == OP_DATA and ops[-1][1] + ops[-1][2] == new_off:
            ops[-1] = (OP_DATA, ops[-1][1], ops[-1][2] + length)
        else:
            ops.append((OP_DATA, new_off, length))

    with open(new_path, "rb") as new_f:
        pos = 0
        for hdr_off, pay_off, pay_len, end_off in new_spans:
            if hdr_off < pos:
                continue
            if hdr_off > pos:
                add_data(pos, hdr_off - pos)
                pos = hdr_off
            full_len = end_off - hdr_off
            matched_full = None
            if full_len >= MIN_COPY_LEN:
                matched_full = old_index.get((full_len, sha256_span(new_f, hdr_off, full_len)))
            if matched_full is not None:
                add_copy(matched_full, full_len)
                pos = end_off
                continue
            # Local header differed (e.g. timestamp/extra); check raw payload alone.
            matched_pay = None
            if pay_len >= MIN_COPY_LEN:
                matched_pay = old_index.get((pay_len, sha256_span(new_f, pay_off, pay_len)))
            if matched_pay is not None:
                add_data(hdr_off, pay_off - hdr_off)
                add_copy(matched_pay, pay_len)
                pos = end_off
                continue
            add_data(hdr_off, full_len)
            pos = end_off
        if pos < target_size:
            add_data(pos, target_size - pos)

        os.makedirs(os.path.dirname(os.path.abspath(out_path)), exist_ok=True)
        with open(out_path, "wb") as out_f:
            out_f.write(MAGIC)
            out_f.write(struct.pack(">B", VERSION))
            out_f.write(base_sha)
            out_f.write(target_sha)
            out_f.write(struct.pack(">Q", target_size))
            with gzip.GzipFile(fileobj=out_f, mode="wb", compresslevel=6, mtime=0) as gz:
                for op in ops:
                    if op[0] == OP_COPY:
                        gz.write(struct.pack(">BQQ", OP_COPY, op[1], op[2]))
                    else:
                        write_data(gz, new_f, op[1], op[2])
                gz.write(struct.pack(">B", OP_EOF))

    patch_size = os.path.getsize(out_path)
    return {
        "target_size": target_size,
        "patch_size": patch_size,
        "copied_bytes": copied_bytes,
        "literal_bytes": literal_bytes,
    }


def apply_delta(old_path: str, patch_path: str, out_path: str):
    actual_base_sha = sha256_file(old_path)
    with open(patch_path, "rb") as pf:
        magic = pf.read(4)
        if magic != MAGIC:
            raise ValueError(f"Bad patch magic: {magic!r}")
        ver = struct.unpack(">B", pf.read(1))[0]
        if ver != VERSION:
            raise ValueError(f"Unsupported patch version: {ver}")
        expected_base_sha = pf.read(32)
        expected_target_sha = pf.read(32)
        expected_target_size = struct.unpack(">Q", pf.read(8))[0]
        if actual_base_sha != expected_base_sha:
            raise ValueError("Base APK SHA-256 mismatch")

        h = hashlib.sha256()
        written = 0
        with open(old_path, "rb") as old_f, open(out_path, "wb") as out_f:
            with gzip.GzipFile(fileobj=pf, mode="rb") as gz:
                while True:
                    op_b = gz.read(1)
                    if not op_b:
                        raise EOFError("Truncated delta stream")
                    op = op_b[0]
                    if op == OP_EOF:
                        break
                    elif op == OP_COPY:
                        old_off, length = struct.unpack(">QQ", gz.read(16))
                        old_f.seek(old_off)
                        rem = length
                        while rem > 0:
                            buf = old_f.read(min(CHUNK_SIZE, rem))
                            if not buf:
                                raise EOFError("Copy past end of base APK")
                            out_f.write(buf)
                            h.update(buf)
                            written += len(buf)
                            rem -= len(buf)
                    elif op == OP_DATA:
                        (length,) = struct.unpack(">Q", gz.read(8))
                        rem = length
                        while rem > 0:
                            buf = gz.read(min(CHUNK_SIZE, rem))
                            if not buf:
                                raise EOFError("Truncated literal data")
                            out_f.write(buf)
                            h.update(buf)
                            written += len(buf)
                            rem -= len(buf)
                    else:
                        raise ValueError(f"Unknown opcode: {op}")
        if written != expected_target_size:
            raise ValueError(f"Size mismatch: got {written}, expected {expected_target_size}")
        if h.digest() != expected_target_sha:
            raise ValueError("Reconstructed APK SHA-256 mismatch")


def main():
    if len(sys.argv) < 4:
        print("Usage: make_apk_delta.py <old.apk> <new.apk> <out.wfdp> [--verify]", file=sys.stderr)
        sys.exit(2)
    old_apk, new_apk, out_patch = sys.argv[1], sys.argv[2], sys.argv[3]
    verify = "--verify" in sys.argv[4:]
    stats = create_delta(old_apk, new_apk, out_patch)
    ratio = (stats["patch_size"] / max(1, stats["target_size"])) * 100.0
    print(
        f"Delta created: {out_patch} "
        f"({stats['patch_size']:,} bytes = {ratio:.1f}% of {stats['target_size']:,} bytes; "
        f"copied {stats['copied_bytes']:,} B, literal {stats['literal_bytes']:,} B)"
    )
    if verify:
        tmp_out = out_patch + ".verify.apk"
        try:
            apply_delta(old_apk, out_patch, tmp_out)
            print("Delta verify: OK (bit-exact SHA-256 match)")
        finally:
            if os.path.exists(tmp_out):
                os.remove(tmp_out)


if __name__ == "__main__":
    main()
