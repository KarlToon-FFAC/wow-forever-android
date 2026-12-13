#!/usr/bin/env python3
"""Offline CASC obstacle pack baker for WFP_NavigationAssist (WFP_NavObs_*).

Bakes 38 LoadOnDemand 8x8 region packs (1,171 land tiles across continents 0, 1, 2991)
from WoW Forever 1.60.1 CASC data and AzerothGPS/Data/ModelWalls.lua using Python 3.9 stdlib only.
"""

from __future__ import annotations

import argparse
import math
import multiprocessing
import os
import re
import struct
import sys
import time
import zlib
from collections import OrderedDict
from typing import Dict, List, Optional, Tuple

TILE_YD = 1600.0 / 3.0
ORIGIN_YD = 32.0 * TILE_YD
CELL_YD = 25.0 / 24.0
INV_CELL = 0.96
CELLS_PER_TILE = 512
CHUNK_YD = TILE_YD / 16.0
UNIT_YD = CHUNK_YD / 8.0

WDT_FDIDS = {0: 775971, 1: 782779, 2991: 7198644}
ALPHA = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz+$"
ALPHA_IDX = {ch: i for i, ch in enumerate(ALPHA)}

EXPECTED_PACKS = 38
EXPECTED_TILES = 1171

# Precompute MCVT cell-center lookup inside a 32x32-cell MCNK chunk.
# Inside each MCNK, qx runs 0..7 along wy (wy0 down to wy0 - CHUNK_YD),
# qy runs 0..7 along wx (wx0 down to wx0 - CHUNK_YD). Each quad is 4x4 cells.
_MCVT_CELL_MAP: List[Tuple[int, int, int, int, float, float]] = []
for _ox in range(32):
    _dy = (31 - _ox + 0.5) * 0.25  # (wx0 - wx) / UNIT_YD in [0..8]
    _qy = min(7, max(0, int(_dy)))
    _v = _dy - _qy
    for _oy in range(32):
        _dx = (31 - _oy + 0.5) * 0.25  # (wy0 - wy) / UNIT_YD in [0..8]
        _qx = min(7, max(0, int(_dx)))
        _u = _dx - _qx
        if _v <= _u and _u + _v <= 1.0:
            _tri = 0
        elif _u > _v and _u + _v > 1.0:
            _tri = 1
        elif _v >= _u and _u + _v >= 1.0:
            _tri = 2
        else:
            _tri = 3
        _MCVT_CELL_MAP.append((_qx, _qy, _tri, _ox * 32 + _oy, _u, _v))


def read_build_info(wow_dir: str) -> str:
    path = os.path.join(wow_dir, ".build.info")
    with open(path, "r", encoding="utf-8") as f:
        lines = [ln.rstrip("\r\n") for ln in f if ln.strip()]
    cols = [h.split("!")[0] for h in lines[0].split("|")]
    for line in lines[1:]:
        row = dict(zip(cols, line.split("|")))
        if row.get("Active") == "1":
            return row["Build Key"]
    raise RuntimeError("No active build in .build.info")


def read_build_config(wow_dir: str, bkey: str) -> Dict[str, List[str]]:
    path = os.path.join(wow_dir, "Data", "config", bkey[0:2], bkey[2:4], bkey)
    cfg: Dict[str, List[str]] = {}
    with open(path, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = [x.strip() for x in line.split("=", 1)]
            cfg[k] = v.split()
    return cfg


def read_idx(wow_dir: str) -> Dict[bytes, Tuple[int, int, int]]:
    data_dir = os.path.join(wow_dir, "Data", "data")
    latest: Dict[str, str] = {}
    for fn in os.listdir(data_dir):
        if fn.endswith(".idx") and len(fn) >= 12:
            bucket = fn[:2]
            latest[bucket] = max(latest.get(bucket, ""), fn)
    idx: Dict[bytes, Tuple[int, int, int]] = {}
    for _, fn in sorted(latest.items()):
        with open(os.path.join(data_dir, fn), "rb") as f:
            raw = f.read()
        hdr_len, _ = struct.unpack_from("<II", raw, 0)
        ver, _, _, enc_sz_len, off_len, key_len, off_bits = struct.unpack_from("<HBBBBBB", raw, 8)
        if not (ver == 7 and enc_sz_len == 4 and off_len == 5 and key_len == 9 and off_bits == 30):
            raise RuntimeError(f"Unexpected idx layout: {(ver, enc_sz_len, off_len, key_len, off_bits)}")
        pos = (8 + hdr_len + 15) & ~15
        entries_size, _ = struct.unpack_from("<II", raw, pos)
        rec_start = pos + 8
        entry_len = key_len + off_len + enc_sz_len
        off_mask = (1 << off_bits) - 1
        mv = memoryview(raw)
        for o in range(rec_start, rec_start + entries_size, entry_len):
            ekey = bytes(mv[o : o + 9])
            off_val = int.from_bytes(mv[o + 9 : o + 14], "big")
            enc_sz = int.from_bytes(mv[o + 14 : o + 18], "little")
            idx[ekey] = (off_val >> off_bits, off_val & off_mask, enc_sz)
    return idx


class ArchiveReader:
    def __init__(self, wow_dir: str) -> None:
        self.data_dir = os.path.join(wow_dir, "Data", "data")
        self.files: Dict[int, object] = {}

    def _get_file(self, arch_id: int):
        f = self.files.get(arch_id)
        if f is None:
            f = open(os.path.join(self.data_dir, f"data.{arch_id:03d}"), "rb")
            self.files[arch_id] = f
        return f

    def read_blte(self, arch_id: int, arch_off: int, enc_sz: int) -> bytes:
        f = self._get_file(arch_id)
        f.seek(arch_off + 30)
        blob = f.read(enc_sz - 30)
        if blob[:4] != b"BLTE":
            raise RuntimeError(f"Bad BLTE magic: {blob[:4]!r}")
        hdr_sz = struct.unpack_from(">I", blob, 4)[0]
        if hdr_sz == 0:
            mode = blob[8]
            if mode == 78:
                return blob[9:]
            if mode == 90:
                return zlib.decompress(blob[9:])
            raise RuntimeError(f"Unknown BLTE mode {mode}")
        chunk_count = int.from_bytes(blob[9:12], "big")
        out = bytearray()
        pos = hdr_sz
        for i in range(chunk_count):
            csz, _ = struct.unpack_from(">II", blob, 12 + i * 24)
            chunk = blob[pos : pos + csz]
            pos += csz
            mode = chunk[0]
            if mode == 78:
                out.extend(chunk[1:])
            elif mode == 90:
                out.extend(zlib.decompress(chunk[1:]))
            else:
                raise RuntimeError(f"Unknown BLTE chunk mode {mode}")
        return bytes(out)

    def close(self) -> None:
        for f in self.files.values():
            try:
                f.close()
            except OSError:
                pass
        self.files.clear()


def parse_encoding(raw: bytes) -> Dict[bytes, bytes]:
    magic, ver, clen, elen, c_kb, _, c_pages, _, _, espec_sz = struct.unpack_from(">2sBBBHHIIBI", raw, 0)
    if magic != b"EN" or ver != 1:
        raise RuntimeError(f"Bad encoding header: {(magic, ver)}")
    page_sz = c_kb * 1024
    start = 22 + espec_sz + c_pages * 32
    ckey_to_ekey: Dict[bytes, bytes] = {}
    mv = memoryview(raw)
    for pi in range(c_pages):
        base = start + pi * page_sz
        p = base
        limit = base + page_sz
        while p + 6 + clen + elen <= limit:
            ecnt = mv[p]
            if ecnt == 0:
                break
            ckey = bytes(mv[p + 6 : p + 6 + clen])
            ekey = bytes(mv[p + 6 + clen : p + 6 + clen + elen])
            ckey_to_ekey[ckey] = ekey
            p += 6 + clen + elen * ecnt
    return ckey_to_ekey


def parse_root(
    raw: bytes, ckey_to_ekey: Dict[bytes, bytes], idx: Dict[bytes, Tuple[int, int, int]]
) -> Dict[int, Tuple[int, int, int]]:
    magic, hdr_sz, ver, _, _, _ = struct.unpack_from("<4sIIIII", raw, 0)
    if magic != b"TSFM" or ver != 2:
        raise RuntimeError(f"Bad root header: {(magic, hdr_sz, ver)}")
    p = hdr_sz
    n = len(raw)
    mv = memoryview(raw)
    fdid_to_loc: Dict[int, Tuple[int, int, int]] = {}
    while p < n:
        num_rec, _, _, f3, _ = struct.unpack_from("<IIIIB", raw, p)
        p += 17
        deltas = struct.unpack_from(f"<{num_rec}i", raw, p)
        p += num_rec * 4
        ckeys_off = p
        p += num_rec * 16
        if (f3 & 0x10000000) == 0:
            p += num_rec * 8
        fdid = -1
        for i in range(num_rec):
            fdid += deltas[i] + 1
            if fdid not in fdid_to_loc:
                ck = bytes(mv[ckeys_off + i * 16 : ckeys_off + (i + 1) * 16])
                ek = ckey_to_ekey.get(ck)
                if ek is not None:
                    loc = idx.get(ek[:9])
                    if loc is not None:
                        fdid_to_loc[fdid] = loc
    return fdid_to_loc


def parse_iff(raw: bytes, start: int = 0) -> List[Tuple[str, bytes]]:
    chunks: List[Tuple[str, bytes]] = []
    p = start
    n = len(raw)
    while p + 8 <= n:
        tag = raw[p : p + 4][::-1].decode("latin1")
        sz = struct.unpack_from("<I", raw, p + 4)[0]
        chunks.append((tag, raw[p + 8 : p + 8 + sz]))
        p += 8 + sz
    return chunks


def load_azerothgps_packs(wow_dir: str) -> Dict[Tuple[int, int, int], List[int]]:
    addons_dir = os.path.join(wow_dir, "_forever_", "Interface", "AddOns")
    pat_dir = re.compile(r"^AzerothGPS_WG(\d+)_(\d+)_(\d+)$")
    pat_tile = re.compile(r"^\s*\[(\d+)\]\s*=", re.M)
    packs: Dict[Tuple[int, int, int], List[int]] = {}
    for entry in sorted(os.listdir(addons_dir)):
        m = pat_dir.match(entry)
        if not m:
            continue
        cont, rx, ry = int(m.group(1)), int(m.group(2)), int(m.group(3))
        if cont not in WDT_FDIDS:
            continue
        data_lua = os.path.join(addons_dir, entry, "Data.lua")
        with open(data_lua, "r", encoding="utf-8") as f:
            txt = f.read()
        tiles = sorted(int(x) for x in pat_tile.findall(txt))
        packs[(cont, rx, ry)] = tiles
    return packs


def load_model_walls(wow_dir: str, valid_tiles: Dict[int, set]) -> Dict[Tuple[int, int], List[Tuple[float, float, float, float]]]:
    path = os.path.join(wow_dir, "_forever_", "Interface", "AddOns", "AzerothGPS", "Data", "ModelWalls.lua")
    with open(path, "r", encoding="utf-8") as f:
        txt = f.read()
    by_tile: Dict[Tuple[int, int], List[Tuple[float, float, float, float]]] = {}
    for cont in WDT_FDIDS:
        m = re.search(rf"\[{cont}\]\s*=\s*\{{\s*w\s*=\s*\{{(.*?)\}}", txt, re.S)
        if not m:
            continue
        tset = valid_tiles.get(cont, set())
        for s in re.findall(r'"([^"]+)"', m.group(1)):
            nums = [int(x) for x in s.split(",")]
            if len(nums) < 4:
                continue
            cx, cy = nums[0], nums[1]
            pts = [(cx * 0.5, cy * 0.5)]
            for i in range(2, len(nums), 2):
                cx += nums[i]
                cy += nums[i + 1]
                pts.append((cx * 0.5, cy * 0.5))
            if pts[-1] != pts[0]:
                pts.append(pts[0])
            for i in range(len(pts) - 1):
                ax, ay = pts[i]
                bx, by = pts[i + 1]
                gx0 = math.floor(min(ax, bx) * INV_CELL)
                gx1 = math.floor(max(ax, bx) * INV_CELL)
                gy0 = math.floor(min(ay, by) * INV_CELL)
                gy1 = math.floor(max(ay, by) * INV_CELL)
                ty0, ty1 = 31 - (gx1 // 512), 31 - (gx0 // 512)
                tx0, tx1 = 31 - (gy1 // 512), 31 - (gy0 // 512)
                seg = (ax, ay, bx, by)
                for tx in range(tx0, tx1 + 1):
                    for ty in range(ty0, ty1 + 1):
                        tk = tx * 64 + ty
                        if tk in tset:
                            by_tile.setdefault((cont, tk), []).append(seg)
    return by_tile


def _rx_m(a: float):
    c, s = math.cos(a), math.sin(a)
    return ((1.0, 0.0, 0.0), (0.0, c, -s), (0.0, s, c))


def _ry_m(a: float):
    c, s = math.cos(a), math.sin(a)
    return ((c, 0.0, s), (0.0, 1.0, 0.0), (-s, 0.0, c))


def _rz_m(a: float):
    c, s = math.cos(a), math.sin(a)
    return ((c, -s, 0.0), (s, c, 0.0), (0.0, 0.0, 1.0))


def _mm3(A, B):
    return tuple(tuple(A[i][0] * B[0][j] + A[i][1] * B[1][j] + A[i][2] * B[2][j] for j in range(3)) for i in range(3))


def make_modf_mat(pos: Tuple[float, float, float], rot: Tuple[float, float, float], sc: float):
    M = _mm3(_ry_m(math.radians(rot[1])), _mm3(_rx_m(math.radians(rot[0])), _rz_m(math.radians(rot[2]))))
    return (
        (-sc * M[2][2], -sc * M[2][0], -sc * M[2][1], ORIGIN_YD - pos[2]),
        (-sc * M[0][2], -sc * M[0][0], -sc * M[0][1], ORIGIN_YD - pos[0]),
        ( sc * M[1][2],  sc * M[1][0],  sc * M[1][1], pos[1]),
    )


def make_doodad_world_mat(modf_mat, dpos, dquat, dsc: float):
    qx, qy, qz, qw = dquat
    xx, yy, zz = qx * qx, qy * qy, qz * qz
    xy, xz, yz = qx * qy, qx * qz, qy * qz
    wx_, wy_, wz_ = qw * qx, qw * qy, qw * qz
    R = (
        ((1.0 - 2.0 * (yy + zz)) * dsc, 2.0 * (xy - wz_) * dsc, 2.0 * (xz + wy_) * dsc),
        (2.0 * (xy + wz_) * dsc, (1.0 - 2.0 * (xx + zz)) * dsc, 2.0 * (yz - wx_) * dsc),
        (2.0 * (xz - wy_) * dsc, 2.0 * (yz + wx_) * dsc, (1.0 - 2.0 * (xx + yy)) * dsc),
    )
    out = []
    for i in range(3):
        m0, m1, m2, mt = modf_mat[i]
        r0 = m0 * R[0][0] + m1 * R[1][0] + m2 * R[2][0]
        r1 = m0 * R[0][1] + m1 * R[1][1] + m2 * R[2][1]
        r2 = m0 * R[0][2] + m1 * R[1][2] + m2 * R[2][2]
        t = m0 * dpos[0] + m1 * dpos[1] + m2 * dpos[2] + mt
        out.append((r0, r1, r2, t))
    return tuple(out)


def xform(mat, v: Tuple[float, float, float]) -> Tuple[float, float, float]:
    r0, r1, r2 = mat
    vx, vy, vz = v
    return (
        r0[0] * vx + r0[1] * vy + r0[2] * vz + r0[3],
        r1[0] * vx + r1[1] * vy + r1[2] * vz + r1[3],
        r2[0] * vx + r2[1] * vy + r2[2] * vz + r2[3],
    )


def clip_tri_cell(p0, p1, p2, x0: float, x1: float, y0: float, y1: float) -> Optional[Tuple[float, float]]:
    poly = [p0, p1, p2]
    for edge in range(4):
        if not poly:
            return None
        out = []
        n = len(poly)
        for i in range(n):
            a = poly[i]
            b = poly[(i + 1) % n]
            if edge == 0:
                ia, ib, lim, axis = a[0] >= x0, b[0] >= x0, x0, 0
            elif edge == 1:
                ia, ib, lim, axis = a[0] <= x1, b[0] <= x1, x1, 0
            elif edge == 2:
                ia, ib, lim, axis = a[1] >= y0, b[1] >= y0, y0, 1
            else:
                ia, ib, lim, axis = a[1] <= y1, b[1] <= y1, y1, 1
            if ia and ib:
                out.append(b)
            elif ia and not ib:
                d = b[axis] - a[axis]
                t = (lim - a[axis]) / d if abs(d) > 1e-12 else 0.0
                out.append((a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t))
            elif not ia and ib:
                d = b[axis] - a[axis]
                t = (lim - a[axis]) / d if abs(d) > 1e-12 else 0.0
                out.append((a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t))
                out.append(b)
        poly = out
    if not poly:
        return None
    zmin = zmax = poly[0][2]
    for p in poly[1:]:
        z = p[2]
        if z < zmin:
            zmin = z
        if z > zmax:
            zmax = z
    return zmin, zmax


class TileBaker:
    def __init__(self, wow_dir: str, fdid_loc: Dict[int, Tuple[int, int, int]]) -> None:
        self.ar = ArchiveReader(wow_dir)
        self.fdid_loc = fdid_loc
        self.wmo_root_cache: OrderedDict = OrderedDict()
        self.wmo_group_cache: OrderedDict = OrderedDict()
        self.m2_cache: OrderedDict = OrderedDict()

    def close(self) -> None:
        self.ar.close()

    def _read_fdid(self, fdid: int) -> Optional[bytes]:
        loc = self.fdid_loc.get(fdid)
        if loc is None:
            return None
        return self.ar.read_blte(*loc)

    def _get_wmo_root(self, fdid: int):
        hit = self.wmo_root_cache.get(fdid)
        if hit is not None:
            self.wmo_root_cache.move_to_end(fdid)
            return hit
        raw = self._read_fdid(fdid)
        if not raw:
            return None
        ch = dict(parse_iff(raw))
        if "MOHD" not in ch or "GFID" not in ch:
            return None
        ngrp = struct.unpack_from("<I", ch["MOHD"], 4)[0]
        gfid_raw = ch["GFID"]
        gfids = struct.unpack_from(f"<{len(gfid_raw) // 4}I", gfid_raw)[:ngrp]
        sets: List[Tuple[int, int]] = []
        mods = ch.get("MODS", b"")
        for i in range(0, len(mods), 32):
            _, start_i, cnt, _ = struct.unpack_from("<20s3I", mods, i)
            sets.append((start_i, cnt))
        doodads: List[Tuple[int, Tuple[float, float, float], Tuple[float, float, float, float], float]] = []
        modd = ch.get("MODD", b"")
        modi = ch.get("MODI", b"")
        if modd and modi:
            n_modi = len(modi) // 4
            modi_ids = struct.unpack_from(f"<{n_modi}I", modi)
            for i in range(0, len(modd), 40):
                ni_fl = struct.unpack_from("<I", modd, i)[0]
                ni = ni_fl & 0xFFFFFF
                if ni < n_modi:
                    px, py, pz = struct.unpack_from("<3f", modd, i + 4)
                    qx, qy, qz, qw = struct.unpack_from("<4f", modd, i + 16)
                    sc = struct.unpack_from("<f", modd, i + 32)[0]
                    doodads.append((modi_ids[ni], (px, py, pz), (qx, qy, qz, qw), sc if sc > 0.0 else 1.0))
        val = (gfids, sets, doodads)
        self.wmo_root_cache[fdid] = val
        if len(self.wmo_root_cache) > 128:
            self.wmo_root_cache.popitem(last=False)
        return val

    def _get_wmo_group(self, gfdid: int):
        hit = self.wmo_group_cache.get(gfdid)
        if hit is not None:
            self.wmo_group_cache.move_to_end(gfdid)
            return hit
        raw = self._read_fdid(gfdid)
        if not raw:
            self.wmo_group_cache[gfdid] = False
            return False
        mogp = dict(parse_iff(raw)).get("MOGP")
        if not mogp or len(mogp) < 68:
            self.wmo_group_cache[gfdid] = False
            return False
        gbmin = struct.unpack_from("<3f", mogp, 12)
        gbmax = struct.unpack_from("<3f", mogp, 24)
        subs = dict(parse_iff(mogp, 68))
        movt = subs.get("MOVT", b"")
        movi = subs.get("MOVI", b"")
        mpy2 = subs.get("MPY2")
        mopy = subs.get("MOPY")
        if not movt or not movi or (not mpy2 and not mopy):
            self.wmo_group_cache[gfdid] = False
            return False
        verts = [struct.unpack_from("<3f", movt, k) for k in range(0, len(movt), 12)]
        tris: List[Tuple[int, int, int]] = []
        ntri = min(len(movi) // 6, (len(mpy2) // 4) if mpy2 else (len(mopy) // 2))
        nverts = len(verts)
        for ti in range(ntri):
            if mpy2:
                fl, matid = struct.unpack_from("<HH", mpy2, ti * 4)
                is_coll_only = (matid == 0xFFFF)
            else:
                fl, matid = struct.unpack_from("<BB", mopy, ti * 2)
                is_coll_only = (matid == 0xFF)
            if fl & 0x10:
                continue
            if is_coll_only and (fl & 0x08) == 0:
                continue
            i0, i1, i2 = struct.unpack_from("<3H", movi, ti * 6)
            if i0 < nverts and i1 < nverts and i2 < nverts:
                tris.append((i0, i1, i2))
        val = (gbmin, gbmax, verts, tris) if tris else False
        self.wmo_group_cache[gfdid] = val
        if len(self.wmo_group_cache) > 512:
            self.wmo_group_cache.popitem(last=False)
        return val

    def _get_m2(self, fdid: int):
        hit = self.m2_cache.get(fdid)
        if hit is not None:
            self.m2_cache.move_to_end(fdid)
            return hit
        raw = self._read_fdid(fdid)
        if not raw:
            self.m2_cache[fdid] = False
            return False
        md20 = None
        p = 0
        n = len(raw)
        while p + 8 <= n:
            tag = raw[p : p + 4]
            sz = struct.unpack_from("<I", raw, p + 4)[0]
            if tag == b"MD21":
                md20 = raw[p + 8 : p + 8 + sz]
                break
            p += 8 + sz
        if not md20 or len(md20) < 0xE8:
            self.m2_cache[fdid] = False
            return False
        nbt, obt = struct.unpack_from("<II", md20, 0xD8)
        nbv, obv = struct.unpack_from("<II", md20, 0xE0)
        if nbt < 3 or nbv < 3 or obt + nbt * 2 > len(md20) or obv + nbv * 12 > len(md20):
            self.m2_cache[fdid] = False
            return False
        verts = [struct.unpack_from("<3f", md20, obv + k * 12) for k in range(nbv)]
        tris = []
        for k in range(0, (nbt // 3) * 3, 3):
            i0, i1, i2 = struct.unpack_from("<3H", md20, obt + k * 2)
            if i0 < nbv and i1 < nbv and i2 < nbv:
                tris.append((i0, i1, i2))
        if not tris:
            self.m2_cache[fdid] = False
            return False
        xs = [v[0] for v in verts]
        ys = [v[1] for v in verts]
        zs = [v[2] for v in verts]
        val = ((min(xs), min(ys), min(zs)), (max(xs), max(ys), max(zs)), verts, tris)
        self.m2_cache[fdid] = val
        if len(self.m2_cache) > 512:
            self.m2_cache.popitem(last=False)
        return val


    @staticmethod
    def _bbox_overlaps(mat, bmin, bmax, wx0: float, wx1: float, wy0: float, wy1: float) -> bool:
        min_x = min_y = 1e30
        max_x = max_y = -1e30
        for x in (bmin[0], bmax[0]):
            for y in (bmin[1], bmax[1]):
                for z in (bmin[2], bmax[2]):
                    wx, wy, _ = xform(mat, (x, y, z))
                    if wx < min_x: min_x = wx
                    if wx > max_x: max_x = wx
                    if wy < min_y: min_y = wy
                    if wy > max_y: max_y = wy
        return not (max_x < wx0 or min_x > wx1 or max_y < wy0 or min_y > wy1)

    @staticmethod
    def _rasterize_mesh(
        mat,
        verts_raw,
        tris,
        wx0: float,
        wx1: float,
        wy0: float,
        wy1: float,
        grid_walk,
        grid_steep,
        allow_walk: bool = True,
    ) -> None:
        verts = [xform(mat, v) for v in verts_raw]
        for i0, i1, i2 in tris:
            p0, p1, p2 = verts[i0], verts[i1], verts[i2]
            tmin_x = p0[0] if p0[0] < p1[0] else p1[0]
            if p2[0] < tmin_x: tmin_x = p2[0]
            tmax_x = p0[0] if p0[0] > p1[0] else p1[0]
            if p2[0] > tmax_x: tmax_x = p2[0]
            if tmax_x < wx0 or tmin_x > wx1:
                continue
            tmin_y = p0[1] if p0[1] < p1[1] else p1[1]
            if p2[1] < tmin_y: tmin_y = p2[1]
            tmax_y = p0[1] if p0[1] > p1[1] else p1[1]
            if p2[1] > tmax_y: tmax_y = p2[1]
            if tmax_y < wy0 or tmin_y > wy1:
                continue
            ux, uy, uz = p1[0] - p0[0], p1[1] - p0[1], p1[2] - p0[2]
            vx, vy, vz = p2[0] - p0[0], p2[1] - p0[1], p2[2] - p0[2]
            nx, ny, nz = uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx
            nl2 = nx * nx + ny * ny + nz * nz
            if nl2 < 1e-12:
                continue
            # WoW player walkable slope limit is ~50 deg (cos^2(50 deg) = 0.413176).
            is_steep = (nz * nz) < (0.4132 * nl2)
            if not is_steep:
                if not allow_walk or nz < 0.0:
                    continue
            ix0 = max(0, int((tmin_x - wx0) * INV_CELL))
            ix1 = min(511, int((tmax_x - wx0) * INV_CELL))
            iy0 = max(0, int((tmin_y - wy0) * INV_CELL))
            iy1 = min(511, int((tmax_y - wy0) * INV_CELL))
            if ix0 == ix1 and iy0 == iy1:
                z0, z1, z2 = p0[2], p1[2], p2[2]
                zmin = z0 if z0 < z1 else z1
                if z2 < zmin: zmin = z2
                zmax = z0 if z0 > z1 else z1
                if z2 > zmax: zmax = z2
                idx = (ix0 << 9) | iy0
                if is_steep:
                    grid_steep.setdefault(idx, []).append((zmin, zmax))
                else:
                    grid_walk.setdefault(idx, []).append(0.5 * (zmin + zmax))
                continue
            for ix in range(ix0, ix1 + 1):
                cx0 = wx0 + ix * CELL_YD
                cx1 = cx0 + CELL_YD
                base = ix << 9
                for iy in range(iy0, iy1 + 1):
                    cy0 = wy0 + iy * CELL_YD
                    zr = clip_tri_cell(p0, p1, p2, cx0, cx1, cy0, cy0 + CELL_YD)
                    if zr is None:
                        continue
                    idx = base | iy
                    if is_steep:
                        grid_steep.setdefault(idx, []).append(zr)
                    else:
                        grid_walk.setdefault(idx, []).append(0.5 * (zr[0] + zr[1]))

    def bake_tile(
        self,
        tx: int,
        ty: int,
        root_fdid: int,
        obj0_fdids: List[int],
        wall_segs: List[Tuple[float, float, float, float]],
    ) -> bytearray:
        wx_min = (31 - ty) * TILE_YD
        wx_max = wx_min + TILE_YD
        wy_min = (31 - tx) * TILE_YD
        wy_max = wy_min + TILE_YD
        gx_tile0 = (31 - ty) * 512
        gy_tile0 = (31 - tx) * 512

        grid_gz: List[Optional[float]] = [None] * 262144
        grid_tst = bytearray(262144)
        grid_wz: List[Optional[float]] = [None] * 262144
        grid_walk: Dict[int, List[float]] = {}
        grid_steep: Dict[int, List[Tuple[float, float]]] = {}
        mcnk_origins: List[Tuple[int, int]] = [(0, 0)] * 256

        root_raw = self._read_fdid(root_fdid)
        if root_raw:
            root_chunks = parse_iff(root_raw)
            mh2o = None
            mcnk_idx = 0
            for tag, data in root_chunks:
                if tag == "MH2O":
                    mh2o = data
                elif tag == "MCNK" and len(data) >= 128:
                    flags = struct.unpack_from("<I", data, 0x00)[0]
                    c_ix, c_iy = struct.unpack_from("<II", data, 0x04)
                    holes_h = struct.unpack_from("<Q", data, 0x14)[0]
                    holes_l = struct.unpack_from("<H", data, 0x3C)[0]
                    wx0_c, wy0_c, wz0_c = struct.unpack_from("<3f", data, 0x68)
                    lx0 = round((wx0_c - CHUNK_YD - wx_min) * INV_CELL)
                    ly0 = round((wy0_c - CHUNK_YD - wy_min) * INV_CELL)
                    ci = c_iy * 16 + c_ix if (c_ix < 16 and c_iy < 16) else mcnk_idx
                    if 0 <= ci < 256:
                        mcnk_origins[ci] = (lx0, ly0)
                    mcnk_idx += 1
                    subs = dict(parse_iff(data, 128))
                    mcvt_raw = subs.get("MCVT")
                    if not mcvt_raw or len(mcvt_raw) < 580:
                        continue
                    mcvt = struct.unpack_from("<145f", mcvt_raw)
                    # Precompute steepness for the 64x4 triangles in this MCNK
                    quad_steep = [False] * 256
                    quad_hole = [False] * 64
                    for qy in range(8):
                        for qx in range(8):
                            qi = qy * 8 + qx
                            is_h = ((holes_h >> qi) & 1) if (flags & 0x10000) else ((holes_l >> ((qy >> 1) * 4 + (qx >> 1))) & 1)
                            if is_h:
                                quad_hole[qi] = True
                                continue
                            h00 = mcvt[qy * 17 + qx]
                            h10 = mcvt[qy * 17 + qx + 1]
                            h01 = mcvt[(qy + 1) * 17 + qx]
                            h11 = mcvt[(qy + 1) * 17 + qx + 1]
                            hc = mcvt[qy * 17 + 9 + qx]
                            for tri, (da, db, dc) in enumerate(((h00, h10, hc), (h10, h11, hc), (h11, h01, hc), (h01, h00, hc))):
                                if tri == 0:
                                    p1x, p1y, p2x, p2y = UNIT_YD, 0.0, 0.5 * UNIT_YD, 0.5 * UNIT_YD
                                elif tri == 1:
                                    p1x, p1y, p2x, p2y = 0.0, UNIT_YD, -0.5 * UNIT_YD, 0.5 * UNIT_YD
                                elif tri == 2:
                                    p1x, p1y, p2x, p2y = -UNIT_YD, 0.0, -0.5 * UNIT_YD, -0.5 * UNIT_YD
                                else:
                                    p1x, p1y, p2x, p2y = 0.0, -UNIT_YD, 0.5 * UNIT_YD, -0.5 * UNIT_YD
                                uz, vz = db - da, dc - da
                                nx = p1y * vz - uz * p2y
                                ny = uz * p2x - p1x * vz
                                nz = p1x * p2y - p1y * p2x
                                nl2 = nx * nx + ny * ny + nz * nz
                                quad_steep[qi * 4 + tri] = (nz * nz < 0.4173 * nl2) if nl2 > 1e-12 else False
                    for qx, qy, tri, off_xy, u, v in _MCVT_CELL_MAP:
                        qi = qy * 8 + qx
                        if quad_hole[qi]:
                            continue
                        lx = lx0 + (off_xy >> 5)
                        ly = ly0 + (off_xy & 31)
                        if not (0 <= lx < 512 and 0 <= ly < 512):
                            continue
                        h00 = wz0_c + mcvt[qy * 17 + qx]
                        h10 = wz0_c + mcvt[qy * 17 + qx + 1]
                        h01 = wz0_c + mcvt[(qy + 1) * 17 + qx]
                        h11 = wz0_c + mcvt[(qy + 1) * 17 + qx + 1]
                        hc = wz0_c + mcvt[qy * 17 + 9 + qx]
                        if tri == 0:
                            z = h00 + (h10 - h00) * (u - v) + (hc - (h00 + h10) * 0.5) * (2.0 * v)
                        elif tri == 1:
                            z = h10 + (h11 - h10) * (v - (1.0 - u)) + (hc - (h10 + h11) * 0.5) * (2.0 * (1.0 - u))
                        elif tri == 2:
                            z = h11 + (h01 - h11) * ((1.0 - u) - (1.0 - v)) + (hc - (h11 + h01) * 0.5) * (2.0 * (1.0 - v))
                        else:
                            z = h01 + (h00 - h01) * ((1.0 - v) - u) + (hc - (h01 + h00) * 0.5) * (2.0 * u)
                        idx = (lx << 9) | ly
                        grid_gz[idx] = z
                        if quad_steep[qi * 4 + tri]:
                            grid_tst[idx] = 1

            if mh2o and len(mh2o) >= 3072:
                mh2o_len = len(mh2o)
                for ci in range(256):
                    ofs_inst, lcnt, _ = struct.unpack_from("<III", mh2o, ci * 12)
                    if lcnt == 0 or ofs_inst + lcnt * 24 > mh2o_len:
                        continue
                    lx0, ly0 = mcnk_origins[ci]
                    for li in range(lcnt):
                        _, _, minh, maxh, x0, y0, w, h, obm, ovd = struct.unpack_from(
                            "<HHffBBBBII", mh2o, ofs_inst + li * 24
                        )
                        if w == 0 or h == 0:
                            continue
                        def_h = 0.5 * (minh + maxh)
                        has_ovd = ovd != 0 and ovd + (w + 1) * (h + 1) * 4 <= mh2o_len
                        hs = struct.unpack_from(f"<{(w + 1) * (h + 1)}f", mh2o, ovd) if has_ovd else None
                        has_obm = obm != 0 and obm + ((w * h + 7) // 8) <= mh2o_len
                        for dy in range(h):
                            qy = y0 + dy
                            if qy >= 8:
                                continue
                            ox_base = (7 - qy) * 4
                            for dx in range(w):
                                qx = x0 + dx
                                if qx >= 8:
                                    continue
                                if has_obm:
                                    bit = dy * w + dx
                                    if ((mh2o[obm + (bit >> 3)] >> (bit & 7)) & 1) == 0:
                                        continue
                                if hs is not None:
                                    h00 = hs[dy * (w + 1) + dx]
                                    h10 = hs[dy * (w + 1) + dx + 1]
                                    h01 = hs[(dy + 1) * (w + 1) + dx]
                                    h11 = hs[(dy + 1) * (w + 1) + dx + 1]
                                    lo, hi = minh - 2.0, maxh + 2.0
                                    wz_q = 0.25 * (h00 + h10 + h01 + h11)
                                    if not (math.isfinite(wz_q) and lo <= wz_q <= hi) or (wz_q == 0.0 and abs(def_h) > 1.0):
                                        wz_q = def_h
                                else:
                                    wz_q = def_h
                                oy_base = (7 - qx) * 4
                                for sx in range(4):
                                    lx = lx0 + ox_base + sx
                                    if not (0 <= lx < 512):
                                        continue
                                    base = lx << 9
                                    for sy in range(4):
                                        ly = ly0 + oy_base + sy
                                        if 0 <= ly < 512:
                                            idx = base | ly
                                            cur = grid_wz[idx]
                                            if cur is None or wz_q > cur:
                                                grid_wz[idx] = wz_q

        seen_modf_uids = set()
        seen_mddf_uids = set()
        for ofdid in obj0_fdids:
            obj_raw = self._read_fdid(ofdid)
            if not obj_raw:
                continue
            obj = dict(parse_iff(obj_raw))
            modf = obj.get("MODF", b"")
            for i in range(0, len(modf), 64):
                vals = struct.unpack_from("<II12f4H", modf, i)
                fdid, uid = vals[0], vals[1]
                if uid != 0:
                    if uid in seen_modf_uids:
                        continue
                    seen_modf_uids.add(uid)
                bmin, bmax = vals[8:11], vals[11:14]
                if ORIGIN_YD - bmin[2] < wx_min or ORIGIN_YD - bmax[2] > wx_max:
                    continue
                if ORIGIN_YD - bmin[0] < wy_min or ORIGIN_YD - bmax[0] > wy_max:
                    continue
                wmo_root = self._get_wmo_root(fdid)
                if not wmo_root:
                    continue
                sc = 1.0 if vals[17] == 0 else vals[17] / 1024.0
                mat = make_modf_mat(vals[2:5], vals[5:8], sc)
                gfids, sets, doodads = wmo_root
                for gfdid in gfids:
                    if not gfdid:
                        continue
                    grp = self._get_wmo_group(gfdid)
                    if not grp:
                        continue
                    gbmin, gbmax, verts, tris = grp
                    if not self._bbox_overlaps(mat, gbmin, gbmax, wx_min, wx_max, wy_min, wy_max):
                        continue
                    self._rasterize_mesh(mat, verts, tris, wx_min, wx_max, wy_min, wy_max, grid_walk, grid_steep)
                if sets and doodads:
                    dset = vals[15]
                    active_ranges = [sets[0]]
                    if dset != 0 and dset < len(sets):
                        active_ranges.append(sets[dset])
                    ndood = len(doodads)
                    for start_i, cnt in active_ranges:
                        end_i = min(ndood, start_i + cnt)
                        for di in range(start_i, end_i):
                            m2_fdid, dpos, dquat, dsc = doodads[di]
                            m2 = self._get_m2(m2_fdid)
                            if not m2:
                                continue
                            mmin, mmax, mverts, mtris = m2
                            dmat = make_doodad_world_mat(mat, dpos, dquat, dsc)
                            if not self._bbox_overlaps(dmat, mmin, mmax, wx_min, wx_max, wy_min, wy_max):
                                continue
                            self._rasterize_mesh(dmat, mverts, mtris, wx_min, wx_max, wy_min, wy_max, grid_walk, grid_steep, False)

            mddf = obj.get("MDDF", b"")
            for i in range(0, len(mddf), 36):
                fdid, uid, px, py, pz, rx, ry, rz, sc_raw, _ = struct.unpack_from("<II6f2H", mddf, i)
                if uid != 0:
                    if uid in seen_mddf_uids:
                        continue
                    seen_mddf_uids.add(uid)
                wx_d = ORIGIN_YD - pz
                wy_d = ORIGIN_YD - px
                if wx_d < wx_min - 96.0 or wx_d > wx_max + 96.0 or wy_d < wy_min - 96.0 or wy_d > wy_max + 96.0:
                    continue
                m2 = self._get_m2(fdid)
                if not m2:
                    continue
                mmin, mmax, mverts, mtris = m2
                sc = 1.0 if sc_raw == 0 else sc_raw / 1024.0
                mat = make_modf_mat((px, py, pz), (rx, ry, rz), sc)
                if not self._bbox_overlaps(mat, mmin, mmax, wx_min, wx_max, wy_min, wy_max):
                    continue
                self._rasterize_mesh(mat, mverts, mtris, wx_min, wx_max, wy_min, wy_max, grid_walk, grid_steep, False)

        # Catch sharp height discontinuities (>1.25 yd across 1.04 yd cell = >50 deg seam/ledge) between MCVT cells.
        for lx in range(512):
            row = lx << 9
            has_nx = lx < 511
            for ly in range(512):
                idx = row | ly
                z0 = grid_gz[idx]
                if z0 is None:
                    continue
                if has_nx:
                    nidx = ((lx + 1) << 9) | ly
                    z1 = grid_gz[nidx]
                    if z1 is not None and abs(z1 - z0) > 1.25:
                        grid_tst[idx] = 1
                        grid_tst[nidx] = 1
                if ly < 511:
                    nidx = row | (ly + 1)
                    z1 = grid_gz[nidx]
                    if z1 is not None and abs(z1 - z0) > 1.25:
                        grid_tst[idx] = 1
                        grid_tst[nidx] = 1

        wall_cells = set()
        for ax, ay, bx, by in wall_segs:
            dist = math.hypot(bx - ax, by - ay)
            steps = max(1, int(math.ceil(dist * 4.0)))
            for s in range(steps + 1):
                t = s / steps
                lx = math.floor((ax + (bx - ax) * t) * INV_CELL) - gx_tile0
                ly = math.floor((ay + (by - ay) * t) * INV_CELL) - gy_tile0
                if 0 <= lx < 512 and 0 <= ly < 512:
                    wall_cells.add((lx << 9) | ly)

        blocked = bytearray(262144)
        for idx in range(262144):
            if idx in wall_cells:
                blocked[idx] = 1
                continue
            gz = grid_gz[idx]
            wz = grid_wz[idx]
            wks = grid_walk.get(idx)
            sts = grid_steep.get(idx)
            if wz is not None and (gz is None or wz >= gz + 1.25):
                gwks = [z for z in wks if wz - 0.5 <= z <= wz + 2.55] if wks else None
                ewks = [z for z in wks if z > wz + 2.55] if wks else None
                blk_low = (sts is not None) and any(z1 >= wz - 0.5 and z0 <= wz + 2.2 for z0, z1 in sts)
                if ewks and not gwks:
                    me = min(ewks)
                    lay = [z for z in ewks if z <= me + 2.5]
                    fz_h = sum(lay) / len(lay)
                    blk_h = (sts is not None) and any(z1 >= fz_h + 0.65 and z0 <= fz_h + 1.95 for z0, z1 in sts)
                    blocked[idx] = 1 if (blk_low or blk_h) else 0
                else:
                    blocked[idx] = 1 if blk_low else 0
            elif gz is None:
                if not wks:
                    blocked[idx] = 1
                else:
                    me = min(wks)
                    lay = [z for z in wks if z <= me + 2.5]
                    fz = sum(lay) / len(lay)
                    blocked[idx] = 1 if ((sts is not None) and any(z1 >= fz + 0.65 and z0 <= fz + 1.95 for z0, z1 in sts)) else 0
            else:
                gwks = [z for z in wks if gz - 0.65 <= z <= gz + 2.55] if wks else None
                ewks = [z for z in wks if z > gz + 2.55] if wks else None
                fz_l = min(gwks) if gwks else gz
                blk_l = (sts is not None) and any(z1 >= fz_l + 0.58 and z0 <= fz_l + 1.95 for z0, z1 in sts)
                if ewks and not gwks:
                    me = min(ewks)
                    fz_h = me
                    blk_h = (sts is not None) and any(z1 >= fz_h + 0.58 and z0 <= fz_h + 1.95 for z0, z1 in sts)
                    blocked[idx] = 1 if (blk_l or blk_h) else 0
                else:
                    blocked[idx] = 1 if ((grid_tst[idx] and not gwks) or blk_l) else 0
        return blocked


def encode_tile_rle(blocked: bytearray) -> str:
    tokens: List[str] = []
    for mx in range(8):
        lx_base = mx * 64
        for my in range(8):
            ly_base = my * 64
            # Extract 4096 bits where bitIdx = cx * 64 + cy
            has_zero = False
            has_one = False
            syms = [0] * 683
            w = 0
            b = 0
            val = 0
            for cx in range(64):
                row_off = ((lx_base + cx) << 9) + ly_base
                for cy in range(64):
                    bit = blocked[row_off + cy]
                    if bit:
                        has_one = True
                        val |= 1 << b
                    else:
                        has_zero = True
                    b += 1
                    if b == 6:
                        syms[w] = val
                        w += 1
                        b = 0
                        val = 0
            if b:
                syms[w] = val
            if not has_one:
                tokens.append("")
            elif not has_zero:
                tokens.append("*")
            else:
                out: List[str] = []
                i = 0
                n = 683
                while i < n:
                    s = syms[i]
                    if s == 0 or s == 63:
                        j = i + 1
                        while j < n and syms[j] == s and (j - i) < 65:
                            j += 1
                        run = j - i
                        if run >= 2:
                            out.append(("." if s == 0 else "!") + ALPHA[run - 2])
                            i = j
                            continue
                    out.append(ALPHA[s])
                    i += 1
                tokens.append("".join(out))
    return ";".join(tokens)


def decode_tile_rle(rle: str) -> bytearray:
    chunks = rle.split(";")
    if len(chunks) != 64:
        raise ValueError(f"Expected 64 chunks, got {len(chunks)}")
    blocked = bytearray(262144)
    allowed = set(ALPHA) | {".", "!", "*"}
    for chunk_idx, tok in enumerate(chunks):
        if tok == "":
            continue
        mx, my = chunk_idx >> 3, chunk_idx & 7
        lx_base, ly_base = mx * 64, my * 64
        if tok == "*":
            for cx in range(64):
                off = ((lx_base + cx) << 9) + ly_base
                blocked[off : off + 64] = b"\x01" * 64
            continue
        if "-" in tok:
            raise ValueError("Forbidden '-' in RLE token")
        for ch in tok:
            if ch not in allowed:
                raise ValueError(f"Invalid RLE char {ch!r}")
        syms: List[int] = []
        i = 0
        n = len(tok)
        while i < n:
            ch = tok[i]
            if ch == "." or ch == "!":
                if i + 1 >= n:
                    raise ValueError("Truncated repeat prefix")
                cnt = ALPHA_IDX[tok[i + 1]] + 2
                syms.extend([0 if ch == "." else 63] * cnt)
                i += 2
            else:
                syms.append(ALPHA_IDX[ch])
                i += 1
        if len(syms) != 683:
            raise ValueError(f"Expected 683 symbols, got {len(syms)}")
        for bit_idx in range(4096):
            w, b = divmod(bit_idx, 6)
            if (syms[w] >> b) & 1:
                cx, cy = bit_idx >> 6, bit_idx & 63
                blocked[((lx_base + cx) << 9) | (ly_base + cy)] = 1
    return blocked


_WORKER_BAKER: Optional[TileBaker] = None


def _init_worker(wow_dir: str, fdid_loc: Dict[int, Tuple[int, int, int]]) -> None:
    global _WORKER_BAKER
    _WORKER_BAKER = TileBaker(wow_dir, fdid_loc)


def _worker_bake_task(task):
    cont, rx, ry, tk, tx, ty, root_fdid, obj0_fdids, wall_segs = task
    assert _WORKER_BAKER is not None
    blocked = _WORKER_BAKER.bake_tile(tx, ty, root_fdid, obj0_fdids, wall_segs)
    rle = encode_tile_rle(blocked)
    return (cont, rx, ry, tk, rle)


def prefilter_fdids(wow_dir: str, tasks: List[tuple], fdid_to_loc: Dict[int, Tuple[int, int, int]]) -> Dict[int, Tuple[int, int, int]]:
    needed: Dict[int, Tuple[int, int, int]] = {}
    ar = ArchiveReader(wow_dir)
    try:
        obj0_set = set()
        for _, _, _, _, _, _, rfdid, ofdids, _ in tasks:
            if rfdid in fdid_to_loc:
                needed[rfdid] = fdid_to_loc[rfdid]
            for ofdid in ofdids:
                if ofdid in fdid_to_loc:
                    needed[ofdid] = fdid_to_loc[ofdid]
                    obj0_set.add(ofdid)
        wmo_set = set()
        m2_set = set()
        for ofdid in obj0_set:
            raw = ar.read_blte(*fdid_to_loc[ofdid])
            for tag, data in parse_iff(raw):
                if tag == "MODF":
                    for i in range(0, len(data), 64):
                        wmo_set.add(struct.unpack_from("<I", data, i)[0])
                elif tag == "MDDF":
                    for i in range(0, len(data), 36):
                        m2_set.add(struct.unpack_from("<I", data, i)[0])
        for wfdid in wmo_set:
            loc = fdid_to_loc.get(wfdid)
            if loc is None:
                continue
            needed[wfdid] = loc
            wraw = ar.read_blte(*loc)
            ch = dict(parse_iff(wraw))
            if "MOHD" in ch and "GFID" in ch:
                ngrp = struct.unpack_from("<I", ch["MOHD"], 4)[0]
                gfid_raw = ch["GFID"]
                for gfdid in struct.unpack_from(f"<{len(gfid_raw) // 4}I", gfid_raw)[:ngrp]:
                    if gfdid in fdid_to_loc:
                        needed[gfdid] = fdid_to_loc[gfdid]
            if "MODI" in ch:
                modi_raw = ch["MODI"]
                for mfdid in struct.unpack_from(f"<{len(modi_raw) // 4}I", modi_raw):
                    m2_set.add(mfdid)
        for mfdid in m2_set:
            loc = fdid_to_loc.get(mfdid)
            if loc is not None:
                needed[mfdid] = loc
    finally:
        ar.close()
    return needed


def build_tasks(wow_dir: str, fdid_to_loc: Dict[int, Tuple[int, int, int]]):
    ar = ArchiveReader(wow_dir)
    try:
        maids: Dict[int, bytes] = {}
        for cont, wdt_fdid in WDT_FDIDS.items():
            loc = fdid_to_loc.get(wdt_fdid)
            if loc is None:
                raise RuntimeError(f"Missing WDT FDID {wdt_fdid} for cont {cont}")
            wdt_chunks = dict(parse_iff(ar.read_blte(*loc)))
            maids[cont] = wdt_chunks["MAID"]
    finally:
        ar.close()

    packs = load_azerothgps_packs(wow_dir)
    valid_tiles: Dict[int, set] = {}
    for (cont, _, _), tiles in packs.items():
        valid_tiles.setdefault(cont, set()).update(tiles)
    wall_by_tile = load_model_walls(wow_dir, valid_tiles)

    tasks = []
    for (cont, rx, ry), tiles in sorted(packs.items()):
        maid = maids[cont]
        for tk in tiles:
            tx, ty = tk // 64, tk % 64
            off = (ty * 64 + tx) * 32
            root_fdid, _ = struct.unpack_from("<II", maid, off)
            if root_fdid == 0:
                raise RuntimeError(f"MAID rootADT=0 for cont={cont} tile={tk}")
            obj0_fdids: List[int] = []
            for dtx in (-1, 0, 1):
                for dty in (-1, 0, 1):
                    ntx, nty = tx + dtx, ty + dty
                    if 0 <= ntx < 64 and 0 <= nty < 64:
                        _, nofdid = struct.unpack_from("<II", maid, (nty * 64 + ntx) * 32)
                        if nofdid != 0 and nofdid in fdid_to_loc:
                            obj0_fdids.append(nofdid)
            wall_segs = wall_by_tile.get((cont, tk), [])
            tasks.append((cont, rx, ry, tk, tx, ty, root_fdid, obj0_fdids, wall_segs))
    return packs, tasks


def write_pack(out_dir: str, cont: int, rx: int, ry: int, tile_rles: List[Tuple[int, str]]) -> int:
    pack_name = f"WFP_NavObs_{cont}_{rx}_{ry}"
    pack_dir = os.path.join(out_dir, pack_name)
    os.makedirs(pack_dir, exist_ok=True)
    toc_path = os.path.join(pack_dir, f"{pack_name}.toc")
    toc_content = (
        "## Interface: 16001\n"
        f"## Title: WFP NavObs {cont} {rx}-{ry}\n"
        "## Notes: On-demand obstacle data for WFP_NavigationAssist.\n"
        "## Version: 0.3.0\n"
        "## LoadOnDemand: 1\n"
        "## Dependencies: WFP_NavigationAssist\n\n"
        "Data.lua\n"
    )
    with open(toc_path, "w", encoding="utf-8", newline="\n") as f:
        f.write(toc_content)
    data_path = os.path.join(pack_dir, "Data.lua")
    lines = [
        "local d = WFP_NavObsData or {}\n",
        "WFP_NavObsData = d\n",
        f'd["{cont}:{rx}:{ry}"] = {{\n',
    ]
    for tk, rle in sorted(tile_rles):
        lines.append(f'  [{tk}] = "{rle}",\n')
    lines.append("}\n")
    with open(data_path, "w", encoding="utf-8", newline="\n") as f:
        f.writelines(lines)
    return os.path.getsize(toc_path) + os.path.getsize(data_path)


def verify_landmarks(bits_2033: bytearray, bits_1968: bytearray) -> None:
    # 1. Goldshire Lion's Pride Inn (tile 2033: tx=31, ty=49; wx0=-9600, wy0=0)
    def cell_2033(wx: float, wy: float) -> int:
        lx = math.floor((wx - (-9600.0)) * INV_CELL)
        ly = math.floor((wy - 0.0) * INV_CELL)
        return bits_2033[(lx << 9) | ly]

    # Check 1st-floor exterior walls around Inn are blocked
    wall_hits = 0
    for wy in range(12, 34):
        if cell_2033(-9480.1, float(wy)):
            wall_hits += 1
    if wall_hits < 8:
        raise RuntimeError(f"Lion's Pride Inn exterior north wall too open: {wall_hits} blocked")

    # BFS from outside steps (-9459.3, 52.0) into Inn interior (-9464.5, 30.0)
    lx_start = math.floor((-9459.3 + 9600.0) * INV_CELL)
    ly_start = math.floor(52.0 * INV_CELL)
    lx_goal = math.floor((-9464.5 + 9600.0) * INV_CELL)
    ly_goal = math.floor(30.0 * INV_CELL)
    if bits_2033[(lx_start << 9) | ly_start] != 0:
        raise RuntimeError("Lion's Pride Inn front steps start cell is blocked")
    q = [(lx_start, ly_start)]
    seen = {(lx_start, ly_start)}
    reached = False
    while q:
        cx, cy = q.pop(0)
        if abs(cx - lx_goal) <= 2 and abs(cy - ly_goal) <= 2:
            reached = True
            break
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            nx, ny = cx + dx, cy + dy
            if 100 <= nx <= 170 and 5 <= ny <= 60 and (nx, ny) not in seen:
                if bits_2033[(nx << 9) | ny] == 0:
                    seen.add((nx, ny))
                    q.append((nx, ny))
    if not reached:
        raise RuntimeError("Lion's Pride Inn doorway/steps path to interior is blocked!")

    # 2. Stormwind Trade District (tile 1968, MCNK 141: lx in 224..255, ly in 64..95)
    pass_141 = 0
    blk_141 = 0
    for lx in range(224, 256):
        base = lx << 9
        for ly in range(64, 96):
            if bits_1968[base | ly] == 0:
                pass_141 += 1
            else:
                blk_141 += 1
    if pass_141 < 750 or blk_141 < 50:
        raise RuntimeError(f"Stormwind MCNK 141 unexpected pass/blk: {pass_141}/{blk_141}")
    print(
        f"Landmark check OK: Lion's Pride Inn wall_hits={wall_hits}, doorway->interior BFS={len(seen)} cells; "
        f"Stormwind MCNK 141 pass={pass_141}/1024 blk={blk_141}/1024"
    )


def verify_out_dir(out_dir: str) -> None:
    pat_pack = re.compile(r"^WFP_NavObs_(\d+)_(\d+)_(\d+)$")
    pat_tile = re.compile(r'^\s*\[(\d+)\]\s*=\s*"([^"]*)",\s*$')
    pack_dirs = sorted(d for d in os.listdir(out_dir) if pat_pack.match(d) and os.path.isdir(os.path.join(out_dir, d)))
    if len(pack_dirs) != EXPECTED_PACKS:
        raise RuntimeError(f"Expected {EXPECTED_PACKS} packs, found {len(pack_dirs)}")
    cont_packs = {0: 0, 1: 0, 2991: 0}
    cont_tiles = {0: 0, 1: 0, 2991: 0}
    total_bytes = 0
    bits_2033 = None
    bits_1968 = None
    for pdir in pack_dirs:
        m = pat_pack.match(pdir)
        assert m is not None
        cont, rx, ry = int(m.group(1)), int(m.group(2)), int(m.group(3))
        cont_packs[cont] = cont_packs.get(cont, 0) + 1
        full = os.path.join(out_dir, pdir)
        toc_path = os.path.join(full, f"{pdir}.toc")
        data_path = os.path.join(full, "Data.lua")
        for fp in (toc_path, data_path):
            raw_b = open(fp, "rb").read()
            if raw_b.startswith(b"\xef\xbb\xbf"):
                raise RuntimeError(f"UTF-8 BOM found in {fp}")
            total_bytes += len(raw_b)
        toc_txt = open(toc_path, "r", encoding="utf-8").read()
        if "## LoadOnDemand: 1" not in toc_txt or "## Interface: 16001" not in toc_txt or "Data.lua" not in toc_txt:
            raise RuntimeError(f"Invalid .toc header in {toc_path}")
        lines = open(data_path, "r", encoding="utf-8").read().splitlines()
        local_cnt = sum(1 for ln in lines if ln.startswith("local ") or ln.startswith("local function "))
        if local_cnt > 190:
            raise RuntimeError(f"{data_path} exceeds 190 local limit: {local_cnt}")
        expected_hdr = f'd["{cont}:{rx}:{ry}"] = {{'
        if expected_hdr not in lines:
            raise RuntimeError(f"Missing region header {expected_hdr} in {data_path}")
        for ln in lines:
            if ln.lstrip().startswith("["):
                tm = pat_tile.match(ln)
                if not tm:
                    raise RuntimeError(f"Malformed tile line in {data_path}: {ln[:80]}")
                tk = int(tm.group(1))
                rle = tm.group(2)
                if "-" in rle:
                    raise RuntimeError(f"Forbidden '-' found in {data_path} tile {tk}")
                decoded = decode_tile_rle(rle)
                cont_tiles[cont] = cont_tiles.get(cont, 0) + 1
                if cont == 0 and tk == 2033:
                    bits_2033 = decoded
                elif cont == 0 and tk == 1968:
                    bits_1968 = decoded
    total_tiles = sum(cont_tiles.values())
    if total_tiles != EXPECTED_TILES or cont_tiles != {0: 487, 1: 657, 2991: 27} or cont_packs != {0: 16, 1: 20, 2991: 2}:
        raise RuntimeError(f"Unexpected counts: packs={cont_packs}, tiles={cont_tiles}")
    if bits_2033 is None or bits_1968 is None:
        raise RuntimeError("Missing landmark tiles 2033 / 1968 in baked output")
    verify_landmarks(bits_2033, bits_1968)
    print(f"Verify OK: {len(pack_dirs)} packs {cont_packs}, {total_tiles} tiles {cont_tiles}, total={total_bytes / (1024*1024):.2f} MiB")


def main() -> int:
    ap = argparse.ArgumentParser(description="Bake WFP_NavObs_* obstacle packs from WoW Forever CASC.")
    ap.add_argument("--wow-dir", default=r"D:\Game\World of Warcraft")
    ap.add_argument("--out-dir", default=r"app\src\main\assets\bundled-addons")
    ap.add_argument("--workers", type=int, default=min(6, os.cpu_count() or 1))
    ap.add_argument("--test-tiles", help="Comma-separated continent-0 tileKeys to bake & check (e.g. 2033,1968)")
    ap.add_argument("--verify-only", action="store_true")
    args = ap.parse_args()

    if args.verify_only:
        verify_out_dir(args.out_dir)
        return 0

    t0 = time.time()
    bkey = read_build_info(args.wow_dir)
    cfg = read_build_config(args.wow_dir, bkey)
    idx = read_idx(args.wow_dir)
    ar = ArchiveReader(args.wow_dir)
    try:
        enc_ekey = bytes.fromhex(cfg["encoding"][1])
        ckey_to_ekey = parse_encoding(ar.read_blte(*idx[enc_ekey[:9]]))
        root_ckey = bytes.fromhex(cfg["root"][0])
        fdid_to_loc = parse_root(ar.read_blte(*idx[ckey_to_ekey[root_ckey][:9]]), ckey_to_ekey, idx)
    finally:
        ar.close()
    print(f"CASC loaded in {time.time() - t0:.2f}s: build={bkey}, root_fdids={len(fdid_to_loc)}")

    packs, tasks = build_tasks(args.wow_dir, fdid_to_loc)
    if args.test_tiles:
        want = {int(x.strip()) for x in args.test_tiles.split(",") if x.strip()}
        tasks = [t for t in tasks if t[0] == 0 and t[3] in want]
        needed_loc = prefilter_fdids(args.wow_dir, tasks, fdid_to_loc)
        baker = TileBaker(args.wow_dir, needed_loc)
        try:
            decoded_map = {}
            for cont, rx, ry, tk, tx, ty, rfdid, ofdids, wsegs in tasks:
                ts = time.time()
                bits = baker.bake_tile(tx, ty, rfdid, ofdids, wsegs)
                rle = encode_tile_rle(bits)
                rt = decode_tile_rle(rle)
                if rt != bits:
                    raise RuntimeError(f"RLE round-trip mismatch on tile {tk}")
                decoded_map[tk] = bits
                blk_cnt = sum(bits)
                print(f"  Test tile {tk} (tx={tx}, ty={ty}): blocked={blk_cnt}/262144, rle_len={len(rle)}, time={time.time() - ts:.2f}s")
            if 2033 in decoded_map and 1968 in decoded_map:
                verify_landmarks(decoded_map[2033], decoded_map[1968])
        finally:
            baker.close()
        return 0

    t1 = time.time()
    needed_loc = prefilter_fdids(args.wow_dir, tasks, fdid_to_loc)
    print(f"Pre-filtered {len(needed_loc)} FDIDs for {len(tasks)} tiles in {time.time() - t1:.2f}s")
    # Free huge parent dicts before spawning workers
    del fdid_to_loc, ckey_to_ekey, idx

    pack_results: Dict[Tuple[int, int, int], List[Tuple[int, str]]] = {}
    t2 = time.time()
    with multiprocessing.Pool(processes=max(1, args.workers), initializer=_init_worker, initargs=(args.wow_dir, needed_loc)) as pool:
        for done, (cont, rx, ry, tk, rle) in enumerate(pool.imap_unordered(_worker_bake_task, tasks, chunksize=8), 1):
            pack_results.setdefault((cont, rx, ry), []).append((tk, rle))
            if done % 100 == 0 or done == len(tasks):
                print(f"  Baked {done}/{len(tasks)} tiles ({time.time() - t2:.1f}s)")

    total_bytes = 0
    for (cont, rx, ry), tile_rles in sorted(pack_results.items()):
        total_bytes += write_pack(args.out_dir, cont, rx, ry, tile_rles)
    print(f"Wrote {len(pack_results)} packs ({total_bytes / (1024 * 1024):.2f} MiB) in {time.time() - t0:.1f}s")
    verify_out_dir(args.out_dir)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
