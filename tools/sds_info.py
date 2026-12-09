"""SDS1 (Silent Dial Scene) 읽기·검사: 메인 금고 1인칭 3D 장면 `art/model/safe_main.sds`.

    py tools/sds_info.py art/model/safe_main.sds [...] [--quiet]

머리말·크기·범위·부품 이름·삼각형 수를 검사하고 부품 표(삼각형 수, pivot, axis, 경계 상자)를 찍습니다.
필수 부품이 빠지거나 크기가 안 맞으면 종료 코드 1. 표준 라이브러리만 씁니다 (numpy·PIL 없음).
블렌더 스크립트(build_safe3d.py 의 미리보기)도 read_sds() 를 가져다 씁니다.

파일 구조 (리틀 엔디언, 순서대로 이어 붙임):

    머리 16B     char[4] "SDS1", u16 version = 1, u16 partCount, u32 vertexCount, u32 indexCount
    부품 64B × n char[24] name (0으로 채움), u32 firstIndex, u32 indexCount, f32 pivot[3], f32 axis[3], f32 reserved[2]
    정점 20B × n f32 x, y, z, i8 nx, ny, nz, 0 (÷127), u16 u, v (÷65535, v = 0 이 PNG 맨 윗줄)
    색인 u16 × n 삼각형 목록, 반시계 = 앞면

좌표: m. 원점 = 다이얼 중심의 문 앞면, +x 오른쪽, +y 위, +z 보는 사람 쪽. 정점은 "문 닫힘, 다이얼 0, 모든 부품 제자리".
pivot/axis: 그 부품이 도는 축의 한 점과 방향(단위 벡터). 안 도는 부품의 axis 는 0.
아틀라스: 같은 이름의 .png (1024×1024 이하, 2의 거듭제곱, RGB 8bit). 선택: _m.png (R = 광택 0..1).
"""

import math
import os
import struct
import sys
from array import array

MAGIC = b"SDS1"
HEADER = struct.Struct("<4sHHII")
PART = struct.Struct("<24sII3f3f2f")
STRIDE = 20
MAX_PARTS = 32
MAX_VERTS = 65535
MAX_TRIS = 60000
WARN_TRIS = 40000
MAX_COORD = 50.0            # 앱(gfx/Sds.java)이 받아들이는 좌표 한계 (m)
MAX_TEX = 1024

# 꼭 있어야 하는 부품 (규격 §5 표). TURNING 은 축을 중심으로 도는 부품: axis 가 단위 벡터여야 함
REQUIRED = ("body", "interior", "door", "dial", "handle", "cap", "hole", "plug", "chips", "drill", "bit", "wrench",
            "wire", "ledger", "envelope", "glass")
TURNING = ("door", "dial", "handle", "plug", "drill", "bit", "wrench", "wire")
AXIS_Z = ("dial", "handle", "cap", "hole", "plug", "wrench", "wire")        # 규격에서 axis 가 +z 인 부품


class SdsError(Exception):
    pass


def _name(raw):
    return raw.split(b"\0", 1)[0].decode("ascii", "replace")


def read_sds(path):
    """파일을 읽어 dict 로. 정점은 array 로: pos('f', 3칸씩), nrm('b', 4칸씩), uv('H', 2칸씩), indices('H')."""
    with open(path, "rb") as f:
        data = f.read()
    if len(data) < HEADER.size:
        raise SdsError("파일이 머리말(16B)보다 짧습니다")
    magic, version, pcount, vcount, icount = HEADER.unpack_from(data, 0)
    if magic != MAGIC:
        raise SdsError("magic 이 SDS1 이 아닙니다: %r" % magic)
    m = dict(path=path, size=len(data), version=version, part_count=pcount, vertex_count=vcount, index_count=icount)
    v_at = HEADER.size + pcount * PART.size
    i_at = v_at + vcount * STRIDE
    m["expected_size"] = i_at + icount * 2
    if len(data) < m["expected_size"]:
        raise SdsError("파일이 짧습니다: %d B 가 필요한데 %d B" % (m["expected_size"], len(data)))
    parts = []
    for i in range(pcount):
        raw, first, count, px, py, pz, ax, ay, az, r0, r1 = PART.unpack_from(data, HEADER.size + i * PART.size)
        parts.append(dict(name=_name(raw), raw_name=raw, first=first, count=count, pivot=(px, py, pz),
                          axis=(ax, ay, az), reserved=(r0, r1)))
    m["parts"] = parts
    pos, nrm, uv = array("f"), array("b"), array("H")
    vb = data[v_at:i_at]
    # 20B 정점을 칸별로 나눔 (struct 한 번에)
    if vcount:
        flat = struct.unpack("<" + "3f4b2H" * vcount, vb)
        pos = array("f", [x for i in range(0, len(flat), 9) for x in flat[i:i + 3]])
        nrm = array("b", [x for i in range(0, len(flat), 9) for x in flat[i + 3:i + 7]])
        uv = array("H", [x for i in range(0, len(flat), 9) for x in flat[i + 7:i + 9]])
    idx = array("H")
    idx.frombytes(data[i_at:i_at + icount * 2])
    if sys.byteorder != "little":
        idx.byteswap()
    m["pos"], m["nrm"], m["uv"], m["indices"] = pos, nrm, uv, idx
    return m


def part_bbox(m, p):
    """부품이 쓰는 정점의 경계 상자 ((x0,y0,z0),(x1,y1,z1)). 비었으면 None."""
    if p["count"] == 0:
        return None
    used = set(m["indices"][p["first"]:p["first"] + p["count"]])
    pos = m["pos"]
    lo = [1e30] * 3
    hi = [-1e30] * 3
    for v in used:
        for k in range(3):
            c = pos[v * 3 + k]
            if c < lo[k]:
                lo[k] = c
            if c > hi[k]:
                hi[k] = c
    return tuple(lo), tuple(hi)


def png_info(path):
    """(너비, 높이, 비트, 색 종류) 또는 None."""
    try:
        with open(path, "rb") as f:
            head = f.read(33)
    except OSError:
        return None
    if len(head) < 33 or head[:8] != b"\x89PNG\r\n\x1a\n" or head[12:16] != b"IHDR":
        return None
    w, h, bits, ctype = struct.unpack(">IIBB", head[16:26])
    return w, h, bits, ctype


def _flipped(m, p):
    """삼각형의 기하 법선과 정점 노멀 평균이 반대인 삼각형 수 (감긴 방향·노멀 실수 찾기)."""
    pos, nrm, idx = m["pos"], m["nrm"], m["indices"]
    bad = thin = 0
    for t in range(p["first"], p["first"] + p["count"] - 2, 3):
        a, b, c = idx[t], idx[t + 1], idx[t + 2]
        ax, ay, az = pos[a * 3], pos[a * 3 + 1], pos[a * 3 + 2]
        ux, uy, uz = pos[b * 3] - ax, pos[b * 3 + 1] - ay, pos[b * 3 + 2] - az
        vx, vy, vz = pos[c * 3] - ax, pos[c * 3 + 1] - ay, pos[c * 3 + 2] - az
        gx, gy, gz = uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx
        if gx * gx + gy * gy + gz * gz < 1e-18:
            thin += 1
            continue
        sx = nrm[a * 4] + nrm[b * 4] + nrm[c * 4]
        sy = nrm[a * 4 + 1] + nrm[b * 4 + 1] + nrm[c * 4 + 1]
        sz = nrm[a * 4 + 2] + nrm[b * 4 + 2] + nrm[c * 4 + 2]
        if gx * sx + gy * sy + gz * sz < 0:
            bad += 1
    return bad, thin


def check(m):
    """(errors, warnings) 문자열 리스트."""
    err, warn = [], []
    nv, ni, np_ = m["vertex_count"], m["index_count"], m["part_count"]
    if m["version"] != 1:
        err.append("version %d (1 이어야 함)" % m["version"])
    if m["size"] != m["expected_size"]:
        err.append("파일 크기 %d B, 머리말로 계산한 크기 %d B" % (m["size"], m["expected_size"]))
    if np_ == 0 or np_ > MAX_PARTS:
        err.append("부품 %d개 (1~%d)" % (np_, MAX_PARTS))
    if nv == 0 or nv > MAX_VERTS:
        err.append("정점 %d개 (1~%d)" % (nv, MAX_VERTS))
    if ni == 0 or ni % 3:
        err.append("indexCount %d (0 이거나 3의 배수가 아님)" % ni)
    tris = ni // 3
    if tris > MAX_TRIS:
        err.append("삼각형 %d개 (%d 이하)" % (tris, MAX_TRIS))
    elif tris > WARN_TRIS:
        warn.append("삼각형 %d개 (권장 %d 이하)" % (tris, WARN_TRIS))
    if nv == 0 or ni == 0:
        return err, warn
    idx = m["indices"]
    if max(idx) >= nv:
        err.append("색인 최댓값 %d ≥ vertexCount %d" % (max(idx), nv))
        return err, warn
    used = len(set(idx))
    if used != nv:
        warn.append("쓰이지 않는 정점 %d개" % (nv - used))
    # 정점: 좌표 범위, 노멀 길이, 노멀 채움 바이트
    pos, nrm = m["pos"], m["nrm"]
    if any(not (abs(c) < MAX_COORD) for c in pos):
        err.append("좌표에 NaN/Inf 또는 ±%g m 밖의 값" % MAX_COORD)
    if any(nrm[3::4]):
        err.append("노멀 4번째 바이트가 0 이 아님")
    bad_n = 0
    for i in range(nv):
        l2 = nrm[i * 4] ** 2 + nrm[i * 4 + 1] ** 2 + nrm[i * 4 + 2] ** 2
        if not 110 * 110 <= l2 <= 129 * 129:
            bad_n += 1
    if bad_n:
        err.append("길이가 1이 아닌 노멀 %d개 (×127 기준 110~129 밖)" % bad_n)
    # 부품 표
    names = [p["name"] for p in m["parts"]]
    if len(set(names)) != len(names):
        err.append("부품 이름이 겹침: %s" % names)
    for n in REQUIRED:
        if n not in names:
            err.append("필수 부품 %s 이 없음" % n)
    at = 0
    for p in sorted(m["parts"], key=lambda q: q["first"]):
        tag = "부품 %s" % p["name"]
        if not p["name"] or not all(32 < ord(ch) < 127 for ch in p["name"]):
            err.append("%s: 이름이 ASCII 가 아님" % tag)
        if p["raw_name"][len(p["name"]):].strip(b"\0"):
            err.append("%s: 이름 뒤가 0 으로 채워지지 않음" % tag)
        if p["count"] % 3 or p["first"] + p["count"] > ni:
            err.append("%s: 색인 %d..%d 가 범위(0..%d) 밖이거나 3의 배수가 아님" %
                       (tag, p["first"], p["first"] + p["count"] - 1, ni - 1))
            continue
        if p["first"] != at:
            (err if p["first"] < at else warn).append(
                "%s: firstIndex %d (앞 부품 끝 %d 과 %s)" % (tag, p["first"], at, "겹침" if p["first"] < at else "떨어짐"))
        at = max(at, p["first"] + p["count"])
        if p["count"] == 0 and p["name"] in REQUIRED:
            err.append("%s: 삼각형이 없음" % tag)
        vals = p["pivot"] + p["axis"]
        if any(not math.isfinite(x) for x in vals):
            err.append("%s: pivot/axis 에 NaN/Inf" % tag)
            continue
        if p["reserved"] != (0.0, 0.0):
            err.append("%s: reserved 가 0 이 아님" % tag)
        ln = math.sqrt(sum(a * a for a in p["axis"]))
        if p["name"] in TURNING:
            if abs(ln - 1.0) > 1e-3:
                err.append("%s: 도는 부품인데 axis 길이 %.4f (단위 벡터여야 함)" % (tag, ln))
        elif ln > 1e-6 and abs(ln - 1.0) > 1e-3:
            err.append("%s: axis 길이 %.4f (0 또는 단위 벡터)" % (tag, ln))
        if p["name"] in AXIS_Z and ln > 0.5 and p["axis"][2] < 0.999:
            err.append("%s: axis (%.3f, %.3f, %.3f) (규격: +z)" % ((tag,) + p["axis"]))
        if p["name"] == "door" and ln > 0.5 and p["axis"][1] < 0.999:
            err.append("%s: axis (%.3f, %.3f, %.3f) (규격: +y)" % ((tag,) + p["axis"]))
        if p["count"]:
            bad, thin = _flipped(m, p)
            if bad:
                warn.append("%s: 기하 법선과 노멀이 반대인 삼각형 %d개 (감긴 방향 확인)" % (tag, bad))
            if thin:
                warn.append("%s: 넓이가 0 인 삼각형 %d개" % (tag, thin))
    if at != ni:
        warn.append("어느 부품에도 들지 않는 색인 %d개" % (ni - at))
    # 날 끝·구멍·실린더가 서로 맞는지 (규격: drill/bit 의 pivot = 날 끝 = 구멍 중심)
    by = {p["name"]: p for p in m["parts"]}
    if all(n in by for n in ("hole", "drill", "bit", "cap", "plug", "wrench", "wire")):
        h = by["hole"]["pivot"]
        for n in ("cap", "drill", "bit", "plug", "wrench", "wire"):
            q = by[n]["pivot"]
            if math.hypot(q[0] - h[0], q[1] - h[1]) > 1e-4:
                err.append("부품 %s 의 pivot (%.4f, %.4f) 이 구멍 중심 (%.4f, %.4f) 과 다름" % (n, q[0], q[1], h[0], h[1]))
        if any(abs(a - b) > 1e-4 for a, b in zip(by["drill"]["axis"], by["bit"]["axis"])):
            err.append("drill 과 bit 의 axis 가 다름")
        if by["drill"]["axis"][2] <= 0.3:
            err.append("drill axis 가 보는 사람 쪽(+z)을 향하지 않음")
    # 아틀라스
    base = os.path.splitext(m["path"])[0]
    info = png_info(base + ".png")
    m["atlas"] = info
    if info is None:
        err.append("아틀라스 %s.png 가 없거나 PNG 가 아님" % os.path.basename(base))
    else:
        w, h, bits, ctype = info
        if w != h or w & (w - 1) or w > MAX_TEX:
            err.append("아틀라스 %d×%d (정사각 2의 거듭제곱, %d 이하)" % (w, h, MAX_TEX))
        if bits != 8 or ctype != 2:
            err.append("아틀라스가 RGB 8bit 가 아님 (비트 %d, 색 종류 %d)" % (bits, ctype))
    info = png_info(base + "_m.png")
    m["metal"] = info
    if info is not None:
        w, h, bits, ctype = info
        if w != h or w & (w - 1) or w > MAX_TEX or bits != 8:
            err.append("광택 맵 %d×%d %dbit (정사각 2의 거듭제곱, %d 이하, 8bit)" % (w, h, bits, MAX_TEX))
    return err, warn


def report(m, quiet=False):
    err, warn = check(m)
    p = print
    p("%s" % m["path"])
    atlas = m.get("atlas")
    p("  SDS1 v%d  %.1f kB  부품 %d  정점 %d  삼각형 %d  아틀라스 %s%s" %
      (m["version"], m["size"] / 1024.0, m["part_count"], m["vertex_count"], m["index_count"] // 3,
       "%d×%d" % atlas[:2] if atlas else "없음", "  + 광택 맵 %d×%d" % m["metal"][:2] if m.get("metal") else ""))
    if not quiet:
        p("  %-9s %6s  %-26s %-22s %s" % ("part", "tris", "pivot (m)", "axis", "bbox (m)"))
        for q in m["parts"]:
            ok = q["count"] % 3 == 0 and q["first"] + q["count"] <= m["index_count"] and not any(
                "색인 최댓값" in e for e in err)
            bb = part_bbox(m, q) if ok else None
            box = ("x %+.3f..%+.3f  y %+.3f..%+.3f  z %+.3f..%+.3f" %
                   (bb[0][0], bb[1][0], bb[0][1], bb[1][1], bb[0][2], bb[1][2])) if bb else "-"
            p("  %-9s %6d  (%+.4f, %+.4f, %+.4f)  (%+.3f, %+.3f, %+.3f)  %s" %
              ((q["name"], q["count"] // 3) + q["pivot"] + q["axis"] + (box,)))
    for w in warn:
        p("  경고: " + w)
    for e in err:
        p("  오류: " + e)
    p("  → %s" % ("문제 %d개" % len(err) if err else "통과"))
    return not err


def main(argv):
    quiet = "--quiet" in argv
    paths = [a for a in argv if not a.startswith("--")]
    if not paths:
        print(__doc__)
        return 2
    ok = True
    for path in paths:
        try:
            m = read_sds(path)
        except (OSError, SdsError, struct.error) as e:
            print("%s\n  오류: %s" % (path, e))
            ok = False
            continue
        ok = report(m, quiet) and ok
    return 0 if ok else 1


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except (AttributeError, ValueError):
        pass
    sys.exit(main(sys.argv[1:]))
