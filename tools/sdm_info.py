"""SDM1 (Silent Dial Model) 읽기·검사: 실시간 3D 캐릭터 `art/model/<name>.sdm`.

    py tools/sdm_info.py art/model/player.sdm [art/model/guard.sdm ...] [--quiet]

머리말, 클립, 소켓, 클립별 경계 상자를 찍고 크기·범위를 검사합니다. 문제가 있으면 종료 코드 1.
표준 라이브러리만 씁니다 (numpy·PIL 없음). 블렌더 스크립트(preview_models.py)도 read_sdm()을 가져다 씁니다.

파일 구조 (리틀 엔디언, 순서대로 이어 붙임):

    머리말 32B   char[4] "SDM1", u16 version=1, u16 vertexCount, u32 indexCount, u16 frameCount, u16 clipCount,
                 f32 posScale, u16 socketCount, u16 pad, f32 height, f32 reserved
    클립 표      clipCount × 32B: char[16] name, u16 firstFrame, u16 frameCount, f32 fps, u8 loop, u8[3] pad, f32 speed
    소켓 이름    socketCount × char[16]
    UV           vertexCount × (u16 u, u16 v)   값/65535, v=0 이 PNG 맨 윗줄
    인덱스       indexCount × u16               반시계 = 앞면
    (파일 처음부터 4의 배수가 되게 0 채움)
    프레임       frameCount × vertexCount × 12B: i16 x, y, z, pad / i8 nx, ny, nz, pad   (위치 = 값 × posScale m)
    소켓         frameCount × socketCount × 6 × f32: 위치 xyz (m), 앞 방향 xyz (단위 벡터)

모델 공간: m, Z 위, 캐릭터는 −Y 를 봄, 발바닥 Z=0, 제자리 동작.
"""

import math
import os
import struct
import sys
from array import array

MAGIC = b"SDM1"
HEADER = struct.Struct("<4sHHIHHfHHff")
CLIP = struct.Struct("<16sHHfB3sf")
MAX_BYTES = 5 * 1024 * 1024
TRI_RANGE = (5000, 9000)

# 꼭 있어야 하는 클립: 이름 → (loop, speed m/s)
REQUIRED = {
    "player": {"idle": (1, 0.0), "walk": (1, 2.44), "interact": (0, 0.0), "caught": (0, 0.0)},
    "guard": {"idle": (1, 0.0), "walk": (1, 1.33), "look": (1, 0.0), "run": (1, 2.22), "alert": (0, 0.0)},
}


class SdmError(Exception):
    pass


def _name(raw):
    return raw.split(b"\0", 1)[0].decode("ascii", "replace")


def read_sdm(path):
    """파일을 읽어 dict 로. 프레임 자료는 array('h')(위치, 꼭짓점마다 6칸: x y z pad + 노멀 2칸)와 bytes 로 둡니다."""
    with open(path, "rb") as f:
        data = f.read()
    if len(data) < HEADER.size:
        raise SdmError("파일이 머리말(32B)보다 짧습니다")
    (magic, version, vcount, icount, fcount, ccount, pos_scale, scount, pad, height,
     reserved) = HEADER.unpack_from(data, 0)
    if magic != MAGIC:
        raise SdmError("magic 이 SDM1 이 아닙니다: %r" % magic)
    m = dict(path=path, size=len(data), version=version, vertex_count=vcount, index_count=icount,
             frame_count=fcount, clip_count=ccount, pos_scale=pos_scale, socket_count=scount, pad=pad,
             height=height, reserved=reserved)
    off = HEADER.size
    need = off + ccount * CLIP.size + scount * 16 + vcount * 4 + icount * 2
    if len(data) < need:
        raise SdmError("파일이 짧습니다: 표·UV·인덱스까지 %d B 가 필요한데 %d B" % (need, len(data)))
    clips = []
    for _ in range(ccount):
        raw, first, count, fps, loop, cpad, speed = CLIP.unpack_from(data, off)
        clips.append(dict(name=_name(raw), raw_name=raw, first=first, count=count, fps=fps, loop=loop, pad=cpad,
                          speed=speed))
        off += CLIP.size
    m["clips"] = clips
    sockets = []
    for _ in range(scount):
        sockets.append(_name(data[off:off + 16]))
        off += 16
    m["sockets"] = sockets
    uv = array("H")
    uv.frombytes(data[off:off + vcount * 4])
    off += vcount * 4
    idx = array("H")
    idx.frombytes(data[off:off + icount * 2])
    off += icount * 2
    if sys.byteorder != "little":
        uv.byteswap()
        idx.byteswap()
    m["uv"], m["indices"] = uv, idx
    m["pad_bytes"] = data[off:(off + 3) // 4 * 4]
    off = (off + 3) // 4 * 4
    m["frame_offset"] = off
    fbytes = fcount * vcount * 12
    sbytes = fcount * scount * 24
    m["expected_size"] = off + fbytes + sbytes
    if len(data) < off + fbytes + sbytes:
        raise SdmError("파일이 짧습니다: %d B 가 필요한데 %d B" % (off + fbytes + sbytes, len(data)))
    m["frame_bytes"] = data[off:off + fbytes]
    shorts = array("h")
    shorts.frombytes(m["frame_bytes"])
    socks = array("f")
    socks.frombytes(data[off + fbytes:off + fbytes + sbytes])
    if sys.byteorder != "little":
        shorts.byteswap()
        socks.byteswap()
    m["frame_shorts"] = shorts          # 꼭짓점마다 6칸 (x, y, z, pad, 노멀 2칸)
    m["socket_data"] = socks            # 프레임 × 소켓 × 6
    return m


def frame_positions(m, frame):
    """프레임 하나의 위치 (m): (xs, ys, zs) 리스트."""
    v = m["vertex_count"]
    s = m["frame_shorts"]
    a, b = frame * v * 6, (frame + 1) * v * 6
    k = m["pos_scale"]
    return [x * k for x in s[a:b:6]], [x * k for x in s[a + 1:b:6]], [x * k for x in s[a + 2:b:6]]


def frame_normals(m, frame):
    """프레임 하나의 노멀 (i8 그대로): (nx, ny, nz) array('b')."""
    v = m["vertex_count"]
    b = array("b")
    b.frombytes(m["frame_bytes"][frame * v * 12:(frame + 1) * v * 12])
    return b[8::12], b[9::12], b[10::12]


def socket(m, frame, index):
    d = m["socket_data"]
    o = (frame * m["socket_count"] + index) * 6
    return tuple(d[o:o + 3]), tuple(d[o + 3:o + 6])


def _max_delta(m, fa, fb):
    """두 프레임 사이 꼭짓점 이동: (최대, 평균) m."""
    v = m["vertex_count"]
    s = m["frame_shorts"]
    worst, total = 0, 0.0
    a0, b0 = fa * v * 6, fb * v * 6
    xa, ya, za = s[a0:a0 + v * 6:6], s[a0 + 1:a0 + v * 6:6], s[a0 + 2:a0 + v * 6:6]
    xb, yb, zb = s[b0:b0 + v * 6:6], s[b0 + 1:b0 + v * 6:6], s[b0 + 2:b0 + v * 6:6]
    for i in range(v):
        dx, dy, dz = xa[i] - xb[i], ya[i] - yb[i], za[i] - zb[i]
        d2 = dx * dx + dy * dy + dz * dz
        if d2 > worst:
            worst = d2
        total += math.sqrt(d2)
    k = m["pos_scale"]
    return math.sqrt(worst) * k, total / max(v, 1) * k


def check(m, kind=None):
    """(errors, warnings) 문자열 리스트."""
    err, warn = [], []
    v, n_idx, nf = m["vertex_count"], m["index_count"], m["frame_count"]
    if m["version"] != 1:
        err.append("version %d (1 이어야 함)" % m["version"])
    if m["pad"] != 0 or m["reserved"] != 0.0:
        err.append("머리말 pad/reserved 가 0 이 아님")
    if m["size"] != m["expected_size"]:
        err.append("파일 크기 %d B, 머리말로 계산한 크기 %d B" % (m["size"], m["expected_size"]))
    if any(m["pad_bytes"]):
        err.append("인덱스 뒤 채움 바이트가 0 이 아님")
    if v == 0 or nf == 0 or n_idx == 0:
        err.append("꼭짓점·프레임·인덱스가 비어 있음")
        return err, warn
    if n_idx % 3:
        err.append("indexCount %d 가 3의 배수가 아님" % n_idx)
    if max(m["indices"]) >= v:
        err.append("인덱스 최댓값 %d ≥ vertexCount %d" % (max(m["indices"]), v))
    used = len(set(m["indices"]))
    if used != v:
        warn.append("쓰이지 않는 꼭짓점 %d개" % (v - used))
    tris = n_idx // 3
    if not TRI_RANGE[0] <= tris <= TRI_RANGE[1]:
        warn.append("삼각형 %d개 (권장 %d~%d)" % (tris, TRI_RANGE[0], TRI_RANGE[1]))
    idx = m["indices"]
    degenerate = sum(1 for i in range(0, n_idx - 2, 3) if idx[i] == idx[i + 1] or idx[i + 1] == idx[i + 2]
                     or idx[i] == idx[i + 2])
    if degenerate:
        warn.append("꼭짓점이 겹친 삼각형 %d개" % degenerate)
    if not (m["pos_scale"] > 0 and math.isfinite(m["pos_scale"])):
        err.append("posScale %r" % m["pos_scale"])
    if m["size"] > MAX_BYTES:
        warn.append("파일 %.2f MB (권장 5 MB 이하)" % (m["size"] / 1048576.0))
    # 클립
    names = [c["name"] for c in m["clips"]]
    if len(set(names)) != len(names):
        err.append("클립 이름이 겹침: %s" % names)
    covered = [0] * nf
    for c in m["clips"]:
        tag = "클립 %s" % c["name"]
        if not c["name"] or not all(32 < ord(ch) < 127 for ch in c["name"]):
            err.append("%s: 이름이 ASCII 가 아님" % tag)
        if c["raw_name"][len(c["name"]):].strip(b"\0"):
            err.append("%s: 이름 뒤가 NUL 로 채워지지 않음" % tag)
        if c["count"] < 1 or c["first"] + c["count"] > nf:
            err.append("%s: 프레임 %d..%d 가 범위(0..%d) 밖" % (tag, c["first"], c["first"] + c["count"] - 1, nf - 1))
            continue
        for i in range(c["first"], c["first"] + c["count"]):
            covered[i] += 1
        if not (c["fps"] > 0 and math.isfinite(c["fps"])):
            err.append("%s: fps %r" % (tag, c["fps"]))
        if c["loop"] not in (0, 1):
            err.append("%s: loop %d" % (tag, c["loop"]))
        if c["pad"] != b"\0\0\0":
            err.append("%s: pad 가 0 이 아님" % tag)
        if not (c["speed"] >= 0 and math.isfinite(c["speed"])):
            err.append("%s: speed %r" % (tag, c["speed"]))
        if c["loop"] == 0 and c["count"] < 2:
            warn.append("%s: 한 번 재생 클립인데 키프레임이 1개" % tag)
    if any(x == 0 for x in covered):
        warn.append("어느 클립에도 들지 않는 프레임 %d개" % sum(1 for x in covered if x == 0))
    if any(x > 1 for x in covered):
        warn.append("클립끼리 겹치는 프레임 %d개" % sum(1 for x in covered if x > 1))
    if kind in REQUIRED:
        by = {c["name"]: c for c in m["clips"]}
        for name, (loop, speed) in REQUIRED[kind].items():
            c = by.get(name)
            if c is None:
                err.append("%s 에 클립 %s 이 없음" % (kind, name))
            elif c["loop"] != loop or abs(c["speed"] - speed) > 1e-3:
                err.append("클립 %s: loop %d speed %.3f (규격: loop %d speed %.2f)" %
                           (name, c["loop"], c["speed"], loop, speed))
    # 소켓
    if "lens" not in m["sockets"]:
        err.append("소켓 lens 가 없음")
    sd = m["socket_data"]
    if any(not math.isfinite(x) for x in sd):
        err.append("소켓 값에 NaN/Inf")
    else:
        for f in range(nf):
            for s in range(m["socket_count"]):
                _, d = socket(m, f, s)
                ln = math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
                if abs(ln - 1.0) > 0.01:
                    err.append("소켓 %s 프레임 %d: 방향 길이 %.3f" % (m["sockets"][s], f, ln))
                    break
            else:
                continue
            break
    # 프레임: pad, 노멀 길이, 범위
    sh = m["frame_shorts"]
    if any(sh[3::6]):
        err.append("프레임 위치 pad 가 0 이 아님")
    fb = m["frame_bytes"]
    if any(fb[11::12]):
        err.append("프레임 노멀 pad 가 0 이 아님")
    bad_n = 0
    for f in range(nf):
        nx, ny, nz = frame_normals(m, f)
        for i in range(v):
            l2 = nx[i] * nx[i] + ny[i] * ny[i] + nz[i] * nz[i]
            if not 110 * 110 <= l2 <= 129 * 129:
                bad_n += 1
    if bad_n:
        err.append("길이가 1이 아닌 노멀 %d개 (×127 기준 110~129 밖)" % bad_n)
    zs_all = sh[2::6]
    k = m["pos_scale"]
    zmin, zmax = min(zs_all) * k, max(zs_all) * k
    if zmin < -0.03:
        warn.append("바닥 아래로 내려가는 꼭짓점: 최저 z %.3f m" % zmin)
    if not 0.5 < m["height"] < 3.0:
        warn.append("height %.3f m" % m["height"])
    if zmax > m["height"] * 1.35:
        warn.append("최고 z %.3f m 가 height %.3f m 보다 한참 높음" % (zmax, m["height"]))
    return err, warn


def clip_stats(m, c):
    """클립의 경계 상자와 이음매: dict(bbox=((x0,y0,z0),(x1,y1,z1)), seam=(최대, 평균), step=(최대, 평균))."""
    v = m["vertex_count"]
    s = m["frame_shorts"]
    a, b = c["first"] * v * 6, (c["first"] + c["count"]) * v * 6
    k = m["pos_scale"]
    lo = tuple(min(s[a + i:b:6]) * k for i in range(3))
    hi = tuple(max(s[a + i:b:6]) * k for i in range(3))
    steps = [_max_delta(m, f, f + 1) for f in range(c["first"], c["first"] + c["count"] - 1)]
    step = (max(x[0] for x in steps), sum(x[1] for x in steps) / len(steps)) if steps else (0.0, 0.0)
    seam = _max_delta(m, c["first"] + c["count"] - 1, c["first"]) if c["loop"] else None
    return dict(bbox=(lo, hi), seam=seam, step=step)


def ground_speed(m, c, z_max=0.015):
    """발이 미끄러지는지: 이웃한 두 키프레임에서 모두 바닥(z < z_max)에 있는 꼭짓점이 뒤(+Y)로 밀린 속도 m/s.
    제자리 걸음이라 디딘 발은 정확히 clip.speed 로 뒤로 가야 합니다. 돌려주는 값: 키프레임 쌍마다의 중앙값 리스트."""
    v = m["vertex_count"]
    s = m["frame_shorts"]
    k = m["pos_scale"]
    zq = z_max / k
    out = []
    n = c["count"]
    for i in range(n if c["loop"] else n - 1):
        a0 = (c["first"] + i) * v * 6
        b0 = (c["first"] + (i + 1) % n) * v * 6
        ya, za = s[a0 + 1:a0 + v * 6:6], s[a0 + 2:a0 + v * 6:6]
        yb, zb = s[b0 + 1:b0 + v * 6:6], s[b0 + 2:b0 + v * 6:6]
        dy = sorted(yb[j] - ya[j] for j in range(v) if za[j] < zq and zb[j] < zq)
        if len(dy) >= 6:
            out.append(dy[len(dy) // 2] * k * c["fps"])
    return out


def report(m, kind=None, quiet=False):
    err, warn = check(m, kind)
    p = print
    p("%s" % m["path"])
    p("  SDM1 v%d  %.2f MB  꼭짓점 %d  삼각형 %d  키프레임 %d  클립 %d  소켓 %d (%s)" %
      (m["version"], m["size"] / 1048576.0, m["vertex_count"], m["index_count"] // 3, m["frame_count"],
       m["clip_count"], m["socket_count"], ", ".join(m["sockets"])))
    p("  posScale %.8f (±%.2f m)  height %.3f m" % (m["pos_scale"], m["pos_scale"] * 32767, m["height"]))
    if not quiet and not any("프레임" in e and "범위" in e for e in err) and m["vertex_count"] and m["frame_count"]:
        p("  %-9s %5s %4s %6s %5s %4s %6s  %s" % ("clip", "first", "n", "fps", "sec", "loop", "speed", "bbox (m)"))
        for c in m["clips"]:
            st = clip_stats(m, c)
            dur = c["count"] / c["fps"] if c["loop"] else (c["count"] - 1) / c["fps"]
            lo, hi = st["bbox"]
            p("  %-9s %5d %4d %6.2f %5.2f %4d %6.2f  x %+.2f..%+.2f  y %+.2f..%+.2f  z %+.3f..%+.2f" %
              (c["name"], c["first"], c["count"], c["fps"], dur, c["loop"], c["speed"],
               lo[0], hi[0], lo[1], hi[1], lo[2], hi[2]))
            line = "            키프레임 사이 이동 최대 %.3f m (평균 %.4f)" % st["step"]
            if st["seam"]:
                line += ", 이음매(끝→처음) 최대 %.3f m (평균 %.4f)" % st["seam"]
                if st["seam"][0] > st["step"][0] * 1.6 + 0.01:
                    warn.append("클립 %s: 이음매 이동 %.3f m 가 보통 걸음 %.3f m 보다 큼 (끊겨 보일 수 있음)" %
                                (c["name"], st["seam"][0], st["step"][0]))
            p(line)
            if c["speed"] > 0:
                gs = ground_speed(m, c)
                if gs:
                    mean = sum(gs) / len(gs)
                    p("            디딘 발이 뒤로 가는 속도 %.2f m/s (키프레임 쌍 %d개: %.2f~%.2f), 규격 %.2f" %
                      (mean, len(gs), min(gs), max(gs), c["speed"]))
                    if abs(mean - c["speed"]) > 0.08 * c["speed"]:
                        warn.append("클립 %s: 디딘 발 속도 %.2f m/s 가 speed %.2f 와 다름 (발이 미끄러짐)" %
                                    (c["name"], mean, c["speed"]))
        for i, name in enumerate(m["sockets"]):
            pos, d = socket(m, 0, i)
            p("  소켓 %-5s 첫 프레임 위치 (%+.3f, %+.3f, %+.3f) 방향 (%+.2f, %+.2f, %+.2f)" % ((name,) + pos + d))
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
        base = os.path.basename(path).lower()
        kind = next((k for k in REQUIRED if base.startswith(k)), None)
        try:
            m = read_sdm(path)
        except (OSError, SdmError, struct.error) as e:
            print("%s\n  오류: %s" % (path, e))
            ok = False
            continue
        ok = report(m, kind, quiet) and ok
    return 0 if ok else 1


if __name__ == "__main__":
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except (AttributeError, ValueError):
        pass
    sys.exit(main(sys.argv[1:]))
