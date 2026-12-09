"""메인 금고 1인칭 3D 장면(SDS1)을 코드로 만들어 내보냅니다 (업그레이드 규격 §5).

    blender -b --factory-startup -P art/blender/scripts/build_safe3d.py
        → art/model/safe_main.sds   (부품 16개, tools/sds_info.py 형식)
          art/model/safe_main.png   (아틀라스 1024×1024 RGB: 절차 재질의 색 + 약한 AO·때. 방향 있는 빛 없음)
          art/model/safe_main_m.png (512×512: R = 광택 0..1, G = 금속성, B = 매끈함(1 − 거칠기))
          art/blender/safe3d.blend  (저폴리 장면 + 재질 + 구운 아틀라스)
          art/preview/safe3d_*.png  (내보낸 .sds 를 다시 읽어 그린 미리보기)
    blender ... -P build_safe3d.py -- --fast          # 굽기 샘플을 줄여 빨리 (모양·UV 확인용)
    blender ... -P build_safe3d.py -- --cpu           # Cycles CPU 강제 (GPU 커널 캐시가 느릴 때)
    blender ... -P build_safe3d.py -- --preview       # 굽지 않고 지금 있는 .sds/.png 로 미리보기만 다시
    blender ... -P build_safe3d.py -- --preview-out 파일.png  # 고른 구도를 한 장의 PNG 로 저장
    blender ... -P build_safe3d.py -- --out 폴더      # 다른 폴더로 (sds, png, 미리보기)
    py tools/sds_info.py art/model/safe_main.sds      # 검사 (문제 있으면 종료 코드 1)

2D 금고 그림(build_safe.py 의 main 변형)과 같은 금고입니다: 치수·재질·명판·경첩·휠 손잡이를 그대로 가져오되
실시간용으로 다시 지었습니다 (베벨·세분화를 빼고 디테일은 구운 색으로). build_safe 의 재질 도우미(NT, mat_*)와
윤곽 도우미는 그대로 쓰고, 메시 도우미(prism, lathe ...)는 이 파일의 저폴리 판(UV 조각을 함께 만듦)으로 바꿔 끼워
build_safe 의 부품 함수(문틀, 경첩, 휠, 장부·봉투)를 다시 돌립니다.

좌표 (내보낸 파일): m, 원점 = 다이얼 중심의 **문 앞면**, +x 오른쪽, +y 위, +z 보는 사람 쪽.
  이 스크립트 안에서는 build_safe 와 같은 "짓는 좌표"(z = 0 이 금고 몸통 앞면, 문 앞면은 z = ZD = 0.045)로 짓고
  마지막에 z 를 ZD 만큼 내립니다.
부품과 pivot/axis 는 PARTS 표, 구멍 자리는 HOLE, 드릴 축은 DRILL_AXIS.

UV: 조각(chart)마다 m 단위 크기와 밀도(px/m)를 갖고, 큰 것부터 MaxRects 로 1024² 에 채웁니다.
  - 크기를 고정한 조각(fixed): 문 앞면(0.55px/mm), 구멍 둘레 확대 조각(1.8px/mm), 다이얼(1.25px/mm, 극좌표로 펼침),
    다이얼 링(띠로 펼침), 명판, 구멍·실린더·덮개·쇳가루·유리·철사·렌치·드릴 날.
  - 나머지는 남는 자리에 맞춰 한꺼번에 배율 g 를 곱합니다 (출력에 g 가 나옴. 1 근처가 목표).
  - 같은 모양이 여러 개인 것(리벳, 볼트, 경첩 마디 ...)은 조각 하나를 같이 씁니다.
  - 문 앞면 조각에서 다이얼 링 밑에 가려지는 원 안, 다이얼 조각의 네 귀퉁이도 작은 조각 자리로 씁니다.
굽기: Cycles(GPU) EMIT 로 기본색 × (1 − AO_MIX + AO_MIX × AO) 를 2048² 에 구워 1024² 로 줄입니다.
  다이얼 눈금·숫자와 12시 고정 눈금은 따로 렌더한 가면 그림을 재질에 섞어 굽습니다 (얇은 겹 메시는 깊이가 겹쳐 떨림).
"""

import math
import os
import random
import struct
import sys
import tempfile
import time
import zlib
from contextlib import contextmanager

import bmesh
import bpy
import numpy as np
from mathutils import Matrix, Vector
from mathutils.geometry import tessellate_polygon

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(REPO, "tools"))
import build_safe as bs     # noqa: E402
import sds_info             # noqa: E402

V = bs.VARIANTS["main"]
PX = bs.PX
ZD = V["door_z"]                    # 짓는 좌표에서 문 앞면 높이. 내보낼 때 z − ZD
TEX = 1024                          # 아틀라스 한 변
PAD = 2                             # 조각 둘레 여백(px)
HOLE = (0.215, 0.255)               # 구멍(보조 걸쇠 실린더) 중심: 다이얼 오른쪽 위, 링·명판·금색 줄과 겹치지 않는 문 면
HOLE_R = 0.0090                     # 구멍 반지름 (지름 18mm)
BOSS_T = 0.0040                     # 보조 걸쇠 덮개판 두께 (문 앞면 위로)
CAP_TOP = 0.0051                    # 덮개(cap) 윗면 = 드릴 날 끝이 닿는 자리 (문 앞면 기준)
PLUG_Z = -0.0175                    # 실린더 앞면 (문 앞면 기준)
GLASS_Z = -0.0080                   # 보호 유리 조각
DRILL_AXIS = Vector((0.42, -0.36, 0.83)).normalized()      # 날 끝 → 드릴 뒤쪽 (보는 사람 쪽 오른쪽 아래)
DRILL_ROLL = 14.0                   # 손잡이가 오른쪽으로 기운 각도(도)
BODY_X, BODY_Y0, BODY_Y1, BODY_D = 0.43, -0.70, 0.66, 0.52   # 금고 몸통 (짓는 좌표: 앞면 z = 0, 뒤 z = −BODY_D)
FLOOR_Y, WALL_Z, ROOM_X, ROOM_TOP, ROOM_FRONT = -0.76, -0.56, 1.3, 1.55, 1.95
WAINSCOT_Y = 0.22                   # 벽 아래 나무 판벽 높이 (금고 방 그림과 같게)
DOOR_BACK_IN = 45                   # 문 뒤쪽 두꺼운 부분이 문 가장자리에서 들어간 폭(px)
MASK_SPAN, MASK_RES = 0.52, 2048    # 눈금 가면 그림이 덮는 한 변(m), 해상도
AO_MIX, AO_DIST = 0.5, 0.06
NAMES = sds_info.REQUIRED

# 밀도 (px/m). 고정 조각
D_DOOR, D_PATCH, D_DIAL, D_BEZEL, D_PLATE = 550.0, 1800.0, 1250.0, 700.0, 1300.0
PATCH = 0.070                       # 구멍 둘레 확대 조각의 반 변(m)
BEZEL_CUT = 0.230                   # 문 앞면에서 다이얼 링 밑이라 뚫어 둔 원의 반지름


def log(*a):
    print("[safe3d]", *a)
    sys.stdout.flush()


# ---------------------------------------------------------------- 조각(piece)과 UV 조각(chart)

class Chart:
    __slots__ = ("w", "h", "dens", "fixed", "name", "x", "y", "iw", "ih", "rot", "bonus")

    def __init__(self, w, h, dens, fixed, name):
        self.w, self.h, self.dens, self.fixed, self.name = max(w, 1e-4), max(h, 1e-4), dens, fixed, name
        self.x = self.y = self.iw = self.ih = 0
        self.rot = False
        self.bonus = None


class Piece:
    __slots__ = ("ob", "charts", "uv", "lchart", "key", "tmpl", "group", "name")


PIECES = []
ST = dict(dens=300.0, fixed=False, inst=True, bottom=False, group=None)
C = None        # 지금 짓는 컬렉션


@contextmanager
def opts(**kw):
    old = {k: ST[k] for k in kw}
    ST.update(kw)
    try:
        yield
    finally:
        ST.update(old)


def mk(name, verts, faces, coll, mat=None, uvs=None, fchart=None, face_mat=None):
    """메시 물체 + UV 조각. uvs: 면마다 꼭짓점별 (u, v) m 단위(조각 안 좌표), fchart: 면마다 조각 번호."""
    me = bpy.data.meshes.new(name)
    me.from_pydata([tuple(v) for v in verts], [], [list(f) for f in faces])
    me.update()
    ob = bpy.data.objects.new(name, me)
    coll.objects.link(ob)
    for m in (mat if isinstance(mat, (list, tuple)) else [mat] if mat else []):
        me.materials.append(m)
    if face_mat:
        for p, i in zip(me.polygons, face_mat):
            p.material_index = i
    for p in me.polygons:
        p.use_smooth = True         # 각진 모서리는 나중에 각도로 sharp 표시 (sharpen)
    uv = np.array([q for f in uvs for q in f], np.float64).reshape(-1, 2)
    lchart = np.array([c for f, c in zip(faces, fchart) for _ in f], np.int32)
    assert len(uv) == len(me.loops) == len(lchart), name
    pc = Piece()
    pc.ob, pc.name, pc.group, pc.tmpl = ob, name, ST["group"], None
    pc.charts = []
    for c in range(int(lchart.max()) + 1):
        sel = lchart == c
        if not sel.any():
            pc.charts.append(Chart(1e-4, 1e-4, ST["dens"], ST["fixed"], name))
            continue
        uv[sel] -= uv[sel].min(axis=0)
        w, h = uv[sel].max(axis=0)
        pc.charts.append(Chart(w, h, ST["dens"], ST["fixed"], name))
    pc.uv, pc.lchart = uv, lchart
    pc.key = ((name.split(".")[0], len(me.vertices), len(me.loops)) +
              tuple((round(c.w, 4), round(c.h, 4)) for c in pc.charts)) if ST["inst"] else None
    PIECES.append(pc)
    return ob


def piece_of(ob):
    return next(p for p in PIECES if p.ob == ob)


def dist2(a, b):
    return math.hypot(b[0] - a[0], b[1] - a[1])


def _runs(pts, limit=math.radians(50)):
    """닫힌 윤곽의 모서리(i → i+1)를 꺾인 곳(limit 넘게)에서 끊어 묶음으로. 꺾인 곳이 없으면 한 묶음."""
    n = len(pts)

    def turn(i):
        a, b, c = pts[i - 1], pts[i], pts[(i + 1) % n]
        v0, v1 = (b[0] - a[0], b[1] - a[1]), (c[0] - b[0], c[1] - b[1])
        l0, l1 = math.hypot(*v0), math.hypot(*v1)
        if l0 < 1e-12 or l1 < 1e-12:
            return 0.0
        return math.acos(max(-1.0, min(1.0, (v0[0] * v1[0] + v0[1] * v1[1]) / (l0 * l1))))

    corners = [i for i in range(n) if turn(i) > limit]
    if not corners:
        return [list(range(n))]
    return [[k % n for k in range(a, b)] for a, b in zip(corners, corners[1:] + [corners[0] + n])]


def lod_n(n):
    """build_safe 의 둘레 칸 수 → 저폴리 칸 수."""
    for lim, v in ((200, 96), (150, 32), (120, 40), (90, 28), (60, 20), (44, 14), (36, 12), (30, 10), (20, 8)):
        if n >= lim:
            return v
    return max(6, n)


_circle, _rrect = bs.circle, bs.rrect


def circ(r, n, cx=0.0, cy=0.0, cw=False):
    pts = _circle(r, n, cx, cy)
    return pts[::-1] if cw else pts


def circle_lod(r, n, cx=0.0, cy=0.0, wobble=None):
    return _circle(r, {128: 32, 96: 20, 72: 24}.get(n, lod_n(n)), cx, cy, wobble)


def rrect_lod(x0, y0, x1, y1, rad, n=8):
    return _rrect(x0, y0, x1, y1, rad, 3)


def prism(name, outline, z0, z1, coll, mat=None, bevel=0.0, segs=3, top=True, bottom=None, sides=True,
          side_ok=None, inward=False, top_uv=None):
    """2D 윤곽(반시계)을 z0~z1 로 세운 기둥. 윗면 = 평면 조각, 옆면 = 꺾인 곳마다 끊은 띠 조각.
    bottom 기본은 ST["bottom"](다른 면 위에 놓이는 것은 밑면을 안 만듦). inward: 안쪽을 보는 구덩이(바닥 z0 + 벽)."""
    outline = [tuple(p) for p in outline]
    n = len(outline)
    if bottom is None:
        bottom = ST["bottom"]
    verts = [(x, y, z0) for x, y in outline] + [(x, y, z1) for x, y in outline]
    faces, uvs, fch = [], [], []
    c = 0
    if inward:
        faces.append(list(range(n)))
        uvs.append(outline[:])
        fch.append(c)
        c += 1
    else:
        if top:
            faces.append(list(range(n, 2 * n)))
            uvs.append(list(top_uv) if top_uv else outline[:])
            fch.append(c)
            c += 1
        if bottom:
            faces.append(list(range(n - 1, -1, -1)))
            uvs.append([(-outline[i][0], outline[i][1]) for i in range(n - 1, -1, -1)])
            fch.append(c)
            c += 1
    if sides:
        h = z1 - z0
        for run in _runs(outline):
            u, used = 0.0, False
            for i in run:
                j = (i + 1) % n
                d = dist2(outline[i], outline[j])
                if side_ok is None or side_ok(i):
                    if inward:
                        faces.append([j, i, n + i, n + j])
                        uvs.append([(u + d, 0.0), (u, 0.0), (u, h), (u + d, h)])
                    else:
                        faces.append([i, j, n + j, n + i])
                        uvs.append([(u, 0.0), (u + d, 0.0), (u + d, h), (u, h)])
                    fch.append(c)
                    used = True
                u += d
            if used:
                c += 1
    return mk(name, verts, faces, coll, mat, uvs, fch)


def ring_prism(name, outer, inner, z0, z1, coll, mat=None, bevel=0.0, segs=3, top=True, bottom=None,
               outer_side=True, inner_side=True):
    """같은 점 수의 바깥·안쪽 윤곽(반시계) 사이 띠 (액자 모양). 윗면은 바깥 윤곽이 꺾인 곳마다 조각을 나눔."""
    outer, inner = [tuple(p) for p in outer], [tuple(p) for p in inner]
    n = len(outer)
    if bottom is None:
        bottom = ST["bottom"]
    verts = ([(x, y, z0) for x, y in outer] + [(x, y, z0) for x, y in inner]
             + [(x, y, z1) for x, y in outer] + [(x, y, z1) for x, y in inner])
    bo, bi, to, ti = 0, n, 2 * n, 3 * n
    faces, uvs, fch = [], [], []
    c = 0
    h = z1 - z0
    runs = _runs(outer)
    if top:
        for run in runs:
            for i in run:
                j = (i + 1) % n
                faces.append([to + i, to + j, ti + j, ti + i])
                uvs.append([outer[i], outer[j], inner[j], inner[i]])
                fch.append(c)
            c += 1
    if bottom:
        for run in runs:
            for i in run:
                j = (i + 1) % n
                faces.append([bo + j, bo + i, bi + i, bi + j])
                uvs.append([(-q[0], q[1]) for q in (outer[j], outer[i], inner[i], inner[j])])
                fch.append(c)
            c += 1
    for on, pts, lo, hi, flip in ((outer_side, outer, bo, to, False), (inner_side, inner, bi, ti, True)):
        if not on:
            continue
        for run in _runs(pts):
            u = 0.0
            for i in run:
                j = (i + 1) % n
                d = dist2(pts[i], pts[j])
                if flip:
                    faces.append([lo + j, lo + i, hi + i, hi + j])
                    uvs.append([(u + d, 0.0), (u, 0.0), (u, h), (u + d, h)])
                else:
                    faces.append([lo + i, lo + j, hi + j, hi + i])
                    uvs.append([(u, 0.0), (u + d, 0.0), (u + d, h), (u, h)])
                fch.append(c)
                u += d
            c += 1
    return mk(name, verts, faces, coll, mat, uvs, fch)


def lathe(name, prof, coll, mat, cx=0.0, cy=0.0, z=0.0, n=160, mat_of=None, mod=None, bevel=0.0, segs=3,
          uv="auto", weights=None, strips=1, lod=True):
    """단면 prof [(반지름, 높이), ...] 를 z축으로 돌린 회전체 (바깥 아래에서 위로·안쪽으로 가면 법선이 바깥).
    uv = "polar": 단면 길이를 반지름으로 삼아 원판으로 펼침 (위에서 본 모습과 비슷), "strip": 둘레 × 단면 길이의 띠.
    weights: 단면 구간마다 UV 길이에 곱할 값 (덜 중요한 구간을 줄임)."""
    if lod:
        n = lod_n(n)
    k = len(prof)
    lens = [math.hypot(prof[i + 1][0] - prof[i][0], prof[i + 1][1] - prof[i][1]) for i in range(k - 1)]
    wl = [l * (weights[i] if weights else 1.0) for i, l in enumerate(lens)]
    rmax = max(p[0] for p in prof)
    if uv == "auto":
        uv = "polar" if rmax >= 0.5 * sum(lens) else "strip"
    # 극좌표: 끝(가장 안쪽)의 반지름에서 시작해 단면을 거슬러 올라가며 길이를 더함
    rho = [0.0] * k
    rho[k - 1] = prof[k - 1][0]
    for i in range(k - 2, -1, -1):
        rho[i] = rho[i + 1] + wl[i]
    sv = [0.0] * k
    for i in range(1, k):
        sv[i] = sv[i - 1] + wl[i - 1]
    r_ref = sum(p[0] for p in prof) / k
    verts, start = [], []
    for i, (r, h) in enumerate(prof):
        start.append(len(verts))
        if r < 1e-7:
            verts.append((cx, cy, z + h))
        else:
            for j in range(n):
                a = 2 * math.pi * j / n
                rr = r + (mod(i, a) if mod else 0.0)
                verts.append((cx + rr * math.cos(a), cy + rr * math.sin(a), z + h))

    def uvp(i, j, pole=False):
        a = 2 * math.pi * (j + (0.5 if pole else 0.0)) / n
        if uv == "polar":
            return (rho[i] * math.cos(a), rho[i] * math.sin(a))
        return (r_ref * a, sv[i])

    faces, uvs, fch, fmat = [], [], [], []
    for i in range(k - 1):
        a0, b0 = start[i], start[i + 1]
        pa, pb = prof[i][0] < 1e-7, prof[i + 1][0] < 1e-7
        if pa and pb:
            continue
        for j in range(n):
            q = (j + 1) % n
            if pb:
                faces.append([a0 + j, a0 + q, b0])
                uvs.append([uvp(i, j), uvp(i, j + 1), uvp(i + 1, j, True)])
            elif pa:
                faces.append([a0, b0 + q, b0 + j])
                uvs.append([uvp(i, j, True), uvp(i + 1, j + 1), uvp(i + 1, j)])
            else:
                faces.append([a0 + j, a0 + q, b0 + q, b0 + j])
                uvs.append([uvp(i, j), uvp(i, j + 1), uvp(i + 1, j + 1), uvp(i + 1, j)])
            fch.append(j * strips // n if uv == "strip" else 0)
            fmat.append(mat_of(i) if mat_of else 0)
    return mk(name, verts, faces, coll, mat, uvs, fch, fmat)


def _frame(ax):
    ax = Vector(ax).normalized()
    e1 = ax.cross(Vector((0, 0, 1)))
    if e1.length < 1e-6:
        e1 = Vector((1, 0, 0))
    e1.normalize()
    return ax, e1, ax.cross(e1)


def rod(name, p0, p1, r0, r1, coll, mat, n=24, bevel=0.0, caps=(False, False), lod=True):
    """두 점을 잇는 둥근 막대 (끝 반지름 r0 → r1). 띠 조각 하나 + 끝 뚜껑."""
    if lod:
        n = lod_n(n)
    p0, p1 = Vector(p0), Vector(p1)
    ax, e1, e2 = _frame(p1 - p0)
    ln = (p1 - p0).length
    verts = []
    for p, r in ((p0, r0), (p1, r1)):
        verts += [tuple(p + e1 * (r * math.cos(2 * math.pi * i / n)) + e2 * (r * math.sin(2 * math.pi * i / n)))
                  for i in range(n)]
    rm = (r0 + r1) / 2
    faces, uvs, fch = [], [], []
    for i in range(n):
        j = (i + 1) % n
        faces.append([i, j, n + j, n + i])
        u0, u1 = 2 * math.pi * rm * i / n, 2 * math.pi * rm * (i + 1) / n
        uvs.append([(u0, 0.0), (u1, 0.0), (u1, ln), (u0, ln)])
        fch.append(0)
    c = 1
    if caps[0]:
        faces.append(list(range(n - 1, -1, -1)))
        uvs.append([(-r0 * math.cos(2 * math.pi * i / n), r0 * math.sin(2 * math.pi * i / n)) for i in range(n - 1, -1, -1)])
        fch.append(c)
        c += 1
    if caps[1]:
        faces.append(list(range(n, 2 * n)))
        uvs.append([(r1 * math.cos(2 * math.pi * i / n), r1 * math.sin(2 * math.pi * i / n)) for i in range(n)])
        fch.append(c)
    return mk(name, verts, faces, coll, mat, uvs, fch)


def torus(name, R, r, coll, mat, cx=0.0, cy=0.0, z=0.0, n=128, m=20, strips=2, lod=True):
    if lod:
        n, m = lod_n(n), lod_n(m)
    verts, faces, uvs, fch = [], [], [], []
    for i in range(n):
        a = 2 * math.pi * i / n
        for j in range(m):
            b = 2 * math.pi * j / m
            rr = R + r * math.cos(b)
            verts.append((cx + rr * math.cos(a), cy + rr * math.sin(a), z + r * math.sin(b)))
    for i in range(n):
        for j in range(m):
            i2, j2 = (i + 1) % n, (j + 1) % m
            faces.append([i * m + j, i2 * m + j, i2 * m + j2, i * m + j2])
            u0, u1 = R * 2 * math.pi * i / n, R * 2 * math.pi * (i + 1) / n
            v0, v1 = r * 2 * math.pi * j / m, r * 2 * math.pi * (j + 1) / m
            uvs.append([(u0, v0), (u1, v0), (u1, v1), (u0, v1)])
            fch.append(i * strips // n)
    return mk(name, verts, faces, coll, mat, uvs, fch)


def sphere(name, r, loc, coll, mat, scale=(1.0, 1.0, 1.0)):
    prof = [(r * math.sin(math.pi * i / 5), -r * math.cos(math.pi * i / 5)) for i in range(6)]
    prof[0], prof[-1] = (0.0, -r), (0.0, r)
    ob = lathe(name, prof, coll, mat, n=10, lod=False, uv="polar")
    ob.location, ob.scale = loc, scale
    return ob


def cyl_y(name, r, h, loc, coll, mat, bevel=0.0, n=48):
    """세로(y축) 원기둥. 경첩 핀은 마디 안에 숨어 있어 만들지 않습니다."""
    if name == "hinge_pin":
        return None
    x, y, z = loc
    return rod(name, (x, y - h / 2, z), (x, y + h / 2, z), r, r, coll, mat, n=n, caps=(True, True))


def rivet(name, cx, cy, z, r, coll, mat):
    prof = [(r, 0.0), (r * 0.92, r * 0.34), (r * 0.62, r * 0.60), (0.0, r * 0.74)]
    return lathe(name, prof, coll, mat, cx, cy, z, n=8, lod=False, uv="polar")


def screw(name, cx, cy, z, r, coll, mat, slot_mat, ang=0.0):
    """일자 홈 나사: 낮은 둥근 머리 + 어두운 홈 (홈은 머리 위로 0.5mm 쯤 솟은 어두운 막대: 깊이 겹침을 피함)."""
    lathe(name, [(r, 0.0), (r, r * 0.18), (r * 0.82, r * 0.38), (0.0, r * 0.5)], coll, mat, cx, cy, z, n=8, lod=False,
          uv="polar")
    bs.bar(name + "_slot", cx, cy, ang, -r * 0.85, r * 0.85, r * 0.22, z + r * 0.30, z + r * 0.62, coll, slot_mat)


def hex_bolt(name, cx, cy, z, r, coll, mat, ang=0.0):
    lathe(name + "_washer", [(r * 1.5, 0.0), (r * 1.46, r * 0.18), (r * 1.05, r * 0.22)], coll, mat, cx, cy, z, n=10,
          lod=False, uv="polar")
    pts = [(cx + r * 1.12 * math.cos(ang + math.pi / 3 * k), cy + r * 1.12 * math.sin(ang + math.pi / 3 * k))
           for k in range(6)]
    canon = [(r * 1.12 * math.cos(math.pi / 3 * k), r * 1.12 * math.sin(math.pi / 3 * k)) for k in range(6)]
    prism(name, pts, z + r * 0.2, z + r * 0.85, coll, mat, top_uv=canon)


def poly_holes(name, loops, z, coll, mat, flip=False):
    """구멍 뚫린 평면 다각형 (loops[0] 바깥 윤곽, 나머지 구멍). 평면 조각 하나."""
    pts = [tuple(p) for lp in loops for p in lp]
    tris = tessellate_polygon([[Vector((x, y, 0.0)) for x, y in lp] for lp in loops])
    faces = []
    for a, b, c in tris:
        area = (pts[b][0] - pts[a][0]) * (pts[c][1] - pts[a][1]) - (pts[b][1] - pts[a][1]) * (pts[c][0] - pts[a][0])
        if abs(area) < 1e-13:
            continue
        faces.append([a, c, b] if (area < 0) != flip else [a, b, c])
    s = -1.0 if flip else 1.0
    uvs = [[(pts[i][0] * s, pts[i][1]) for i in f] for f in faces]
    return mk(name, [(x, y, z) for x, y in pts], faces, coll, mat, uvs, [0] * len(faces))


def stepped(name, loops, coll, mats, seg_mat, cap_mat):
    """같은 점 수의 윤곽을 차례로 이은 계단 모양 (명판: 판 → 돋은 테 → 우묵한 바탕). 위에서 본 평면 조각 하나."""
    n = len(loops[0][0])
    verts = [(x, y, z) for outline, z in loops for x, y in outline]
    faces, uvs, fmat = [], [], []
    for s in range(len(loops) - 1):
        a0, b0 = s * n, (s + 1) * n
        for i in range(n):
            j = (i + 1) % n
            faces.append([a0 + i, a0 + j, b0 + j, b0 + i])
            fmat.append(seg_mat[s])
    last = (len(loops) - 1) * n
    faces.append(list(range(last, last + n)))
    fmat.append(cap_mat)
    uvs = [[verts[i][:2] for i in f] for f in faces]
    return mk(name, verts, faces, coll, mats, uvs, [0] * len(faces), fmat)


def quad(name, pts, coll, mat, facing=None):
    """네모 면 하나 (평면 조각). facing 을 주면 그쪽을 보게 감는 방향을 맞춥니다."""
    p = [Vector(q) for q in pts]
    if facing is not None and (p[1] - p[0]).cross(p[3] - p[0]).dot(Vector(facing)) < 0:
        p = [p[0], p[3], p[2], p[1]]
    e1 = (p[1] - p[0]).normalized()
    e2 = e1.cross(p[3] - p[0]).normalized().cross(e1)
    uvs = [[((q - p[0]).dot(e1), (q - p[0]).dot(e2)) for q in p]]
    return mk(name, [tuple(q) for q in p], [[0, 1, 2, 3]], coll, mat, uvs, [0])


def box_faces(name, lo, hi, coll, mat, sides=("+x", "-x", "+y", "-y", "+z", "-z"), mats=None):
    """상자의 고른 면만 (면마다 평면 조각). mats: 면 이름 → 재질 번호."""
    x0, y0, z0 = lo
    x1, y1, z1 = hi
    defs = {"+z": [(x0, y0, z1), (x1, y0, z1), (x1, y1, z1), (x0, y1, z1)],
            "-z": [(x1, y0, z0), (x0, y0, z0), (x0, y1, z0), (x1, y1, z0)],
            "+x": [(x1, y0, z1), (x1, y0, z0), (x1, y1, z0), (x1, y1, z1)],
            "-x": [(x0, y0, z0), (x0, y0, z1), (x0, y1, z1), (x0, y1, z0)],
            "+y": [(x0, y1, z1), (x1, y1, z1), (x1, y1, z0), (x0, y1, z0)],
            "-y": [(x0, y0, z0), (x1, y0, z0), (x1, y0, z1), (x0, y0, z1)]}
    verts, faces, uvs, fch, fmat = [], [], [], [], []
    for c, s in enumerate(sides):
        p = [Vector(q) for q in defs[s]]
        e1 = (p[1] - p[0]).normalized()
        e2 = e1.cross(p[3] - p[0]).normalized().cross(e1)
        b = len(verts)
        verts += [tuple(q) for q in p]
        faces.append([b, b + 1, b + 2, b + 3])
        uvs.append([((q - p[0]).dot(e1), (q - p[0]).dot(e2)) for q in p])
        fch.append(c)
        fmat.append(mats.get(s, 0) if mats else 0)
    return mk(name, verts, faces, coll, mat, uvs, fch, fmat)


def sweep(name, path, section, coll, mat, n0=None, caps=(False, True), scales=None):
    """단면(section: (a, b) 점들, 반시계)을 꺾은선 path 를 따라 밀어 만든 관. 꺾인 곳은 이등분 면에서 맞춤.
    n0: 첫 구간에서 단면 a 축 방향. scales: 점마다 (a 배율, b 배율)."""
    P = [Vector(p) for p in path]
    K, m = len(P), len(section)
    dirs = [(P[i + 1] - P[i]).normalized() for i in range(K - 1)]
    d0 = dirs[0]
    n0 = Vector(n0) if n0 is not None else _frame(d0)[1]
    N = (n0 - d0 * n0.dot(d0)).normalized()
    B = d0.cross(N)
    per = [0.0]
    for i in range(m):
        per.append(per[-1] + dist2(section[i], section[(i + 1) % m]))
    verts, vlen = [], [0.0]
    for k in range(K):
        dp = dirs[max(k - 1, 0)]
        dn = dirs[min(k, K - 2)]
        if k > 0:
            vlen.append(vlen[-1] + (P[k] - P[k - 1]).length)
            if k < K - 1 or True:
                pass
        if k > 0 and k <= K - 1:
            # 틀을 앞 구간 방향에서 이 구간 방향으로 돌림 (k 번째 고리는 dp 기준 틀로 만든 뒤 갱신)
            pass
        nrm = (dp + dn).normalized()

        def shear(v):
            return v - dp * (v.dot(nrm) / dp.dot(nrm))

        Ns, Bs = shear(N), shear(B)
        sa, sb = scales[k] if scales else (1.0, 1.0)
        verts += [tuple(P[k] + Ns * (a * sa) + Bs * (b * sb)) for a, b in section]
        if k < K - 1 and dp != dn:
            q = dp.rotation_difference(dn)
            N, B = q @ N, q @ B
    faces, uvs, fch = [], [], []
    for k in range(K - 1):
        for i in range(m):
            j = (i + 1) % m
            faces.append([k * m + i, k * m + j, (k + 1) * m + j, (k + 1) * m + i])
            uvs.append([(per[i], vlen[k]), (per[i + 1], vlen[k]), (per[i + 1], vlen[k + 1]), (per[i], vlen[k + 1])])
            fch.append(0)
    c = 1
    if caps[0]:
        faces.append(list(range(m - 1, -1, -1)))
        uvs.append([(-section[i][0], section[i][1]) for i in range(m - 1, -1, -1)])
        fch.append(c)
        c += 1
    if caps[1]:
        faces.append(list(range((K - 1) * m, K * m)))
        uvs.append([tuple(q) for q in section])
        fch.append(c)
    return mk(name, verts, faces, coll, mat, uvs, fch)


def patch_build_safe():
    """build_safe 의 메시 도우미를 저폴리 판으로 바꿔 끼움 (부품 함수는 그대로 다시 씀)."""
    bs.prism, bs.ring_prism, bs.lathe, bs.rod, bs.torus, bs.sphere, bs.cyl_y = (
        prism, ring_prism, lathe, rod, torus, sphere, cyl_y)
    bs.rivet, bs.screw, bs.hex_bolt, bs.circle, bs.rrect = rivet, screw, hex_bolt, circle_lod, rrect_lod
    edge = bs.NT.edge
    # 저폴리에서는 꼭짓점 볼록함(pointiness)이 면 전체로 번지므로 모서리 닳음은 Bevel 노드만으로 잡음
    bs.NT.edge = lambda self, radius=0.006, point=True: edge(self, radius, False)


# ---------------------------------------------------------------- 재질

def wrap(mat):
    """이미 만든 재질에 노드를 더 붙이기 위한 NT 도우미."""
    n = object.__new__(bs.NT)
    n.mat, n.t = mat, mat.node_tree
    n.bsdf = next(x for x in n.t.nodes if x.type == "BSDF_PRINCIPLED")
    n.out = next(x for x in n.t.nodes if x.type == "OUTPUT_MATERIAL")
    n.P = n.new("ShaderNodeTexCoord").outputs["Object"]
    n.geo = n.new("ShaderNodeNewGeometry")
    n._edge, n._cav = {}, {}
    return n


def src(n, name="Base Color"):
    inp = n.bsdf.inputs[name]
    if inp.links:
        return inp.links[0].from_socket
    v = inp.default_value
    return tuple(v)[:3] if hasattr(v, "__len__") else float(v)


def set_in(n, name, v):
    inp = n.bsdf.inputs[name]
    for ln in list(inp.links):
        n.t.links.remove(ln)
    n.put(inp, v)


def tint(n, fac, color, metal=None, rough=None):
    """기본색을 fac 만큼 color 로 덮음 (금속성·거칠기도 같이 바꿀 수 있음)."""
    set_in(n, "Base Color", n.mix(fac, src(n), color))
    for name, val in (("Metallic", metal), ("Roughness", rough)):
        if val is not None:
            a = src(n, name)
            set_in(n, name, n.add(n.mul(n.inv(fac), a), n.mul(fac, val)))


def band(n, v, lo, hi, soft):
    """lo < v < hi 인 곳 1 (가장자리 soft 만큼 부드럽게)."""
    return n.mul(n.ss(v, lo - soft, lo + soft), n.inv(n.ss(v, hi - soft, hi + soft)))


def absn(n, v):
    return n.m("ABSOLUTE", v)


def gt(n, a, b):
    return n.m("GREATER_THAN", a, b)


def lt(n, a, b):
    return n.m("LESS_THAN", a, b)


def fract(n, v):
    return n.m("FRACT", v)


def mask_tex(n, img):
    s = n.xyz()
    vec = n.new("ShaderNodeCombineXYZ", None, {0: n.add(n.mul(s[0], 1.0 / MASK_SPAN), 0.5),
                                               1: n.add(n.mul(s[1], 1.0 / MASK_SPAN), 0.5), 2: 0.0}).outputs[0]
    t = n.new("ShaderNodeTexImage", {"image": img, "extension": "CLIP", "interpolation": "Cubic"}, {"Vector": vec})
    return t.outputs["Color"]


def render_dial_mask():
    """다이얼 눈금 100개·숫자 0~90 과 링의 12시 고정 눈금을 위에서 본 흑백 가면 그림 (build_knob, bezel 과 같은 자리)."""
    sc = bpy.data.scenes.new("sd_mask")
    coll = sc.collection
    white = bpy.data.materials.new("sd_mask_white")
    white.use_nodes = True
    nt = white.node_tree
    nt.nodes.clear()
    out = nt.nodes.new("ShaderNodeOutputMaterial")
    em = nt.nodes.new("ShaderNodeEmission")
    nt.links.new(em.outputs[0], out.inputs["Surface"])
    mm = 0.001
    verts, faces = [], []
    for k in range(100):
        a = math.radians(k * 3.6)
        ln = 31.0 if k % 10 == 0 else (22.0 if k % 5 == 0 else 13.0)
        wd = 3.6 if k % 10 == 0 else (2.7 if k % 5 == 0 else 2.2)
        r1 = 194.5
        r0 = r1 - ln
        ux, uy = math.sin(a), math.cos(a)
        vx, vy = math.cos(a), -math.sin(a)
        b = len(verts)
        for r, s in ((r0, -1), (r0, 1), (r1, 1), (r1, -1)):
            verts.append(((ux * r + s * vx * wd / 2) * mm, (uy * r + s * vy * wd / 2) * mm, 0.0))
        faces.append([b, b + 3, b + 2, b + 1])
    ri, ro = V["ring_in"], V["ring_out"]
    b = len(verts)
    verts += [(0.0, (ri + 1.0) * PX, 0.0), (-10.5 * PX, (ri + 18) * PX, 0.0), (10.5 * PX, (ri + 18) * PX, 0.0)]
    verts += [(s * 2.0 * PX, r * PX, 0.0) for r in (ri + 18, ro - 10) for s in (-1, 1)]
    faces += [[b, b + 2, b + 1], [b + 3, b + 4, b + 6, b + 5]]
    me = bpy.data.meshes.new("sd_mask_ticks")
    me.from_pydata(verts, [], faces)
    me.materials.append(white)
    ob = bpy.data.objects.new("sd_mask_ticks", me)
    coll.objects.link(ob)
    made = [ob]
    for k in range(0, 100, 10):
        a = math.radians(k * 3.6)
        made.append(bs.text("sd_mask_num", str(k), 0.0335, coll, white, math.sin(a) * 0.138, math.cos(a) * 0.138,
                            0.0, -a))
    cam = bpy.data.objects.new("sd_mask_cam", bpy.data.cameras.new("sd_mask_cam"))
    cam.data.type = "ORTHO"
    cam.data.ortho_scale = MASK_SPAN
    cam.location = (0.0, 0.0, 1.0)
    coll.objects.link(cam)
    sc.camera = cam
    w = bpy.data.worlds.new("sd_mask_world")
    w.use_nodes = True
    w.node_tree.nodes["Background"].inputs["Strength"].default_value = 0.0
    sc.world = w
    sc.render.engine = "CYCLES"
    setup_gpu(sc)
    sc.cycles.samples = 32
    sc.cycles.use_denoising = False
    sc.render.resolution_x = sc.render.resolution_y = MASK_RES
    sc.render.resolution_percentage = 100
    sc.view_settings.view_transform = "Raw"
    sc.render.image_settings.file_format = "PNG"
    sc.render.image_settings.color_mode = "RGB"
    sc.render.image_settings.color_depth = "16"
    path = os.path.join(tempfile.gettempdir(), "sd_safe3d_mask.png")
    sc.render.filepath = path
    bpy.ops.render.render(write_still=True, scene=sc.name)
    img = bpy.data.images.load(path)
    img.name = "sd_dial_mask"
    img.colorspace_settings.name = "Non-Color"
    img.pack()
    for o in made + [cam]:
        bpy.data.objects.remove(o)
    bpy.data.scenes.remove(sc)
    return img


def rings_tint(mat, strength=0.22, scale=2600.0):
    """선반으로 깎은 둥근 결을 색에도 (mat_metal 의 radial 은 굴곡만 줌)."""
    n = wrap(mat)
    r, _ = n.radius()
    rings = n.noise(1.0, 2.0, 0.6, vec=n.new("ShaderNodeCombineXYZ", None, {0: n.mul(r, scale)}).outputs[0])
    set_in(n, "Base Color", n.mix(n.mul(n.ss(rings, 0.35, 0.75), strength), src(n), (0.02, 0.018, 0.015)))
    return n


def mat_cut(name):
    """갓 뚫은 구멍 벽: 둥근 날 자국이 있는 밝은 쇠, 안으로 갈수록 어두움 (손전등 빛이 안 닿는 깊이를 색에 구움)."""
    n = bs.NT(name)
    s = n.xyz()
    r, ang = n.radius()
    marks = n.noise(1.0, 2.0, 0.6, vec=n.new("ShaderNodeCombineXYZ", None, {0: n.mul(s[2], 2200.0),
                                                                           1: n.mul(ang, 0.6)}).outputs[0])
    col = n.mix(marks, (0.20, 0.19, 0.18), (0.62, 0.60, 0.56))
    heat = n.mul(n.ss(n.noise(70.0, 4.0, 0.6, offset=3.0), 0.45, 0.7), n.ss(s[2], -0.006, 0.004))
    col = n.mix(n.mul(heat, 0.45), col, (0.20, 0.16, 0.36))
    col = n.mix(n.mul(n.inv(n.ss(s[2], -0.022, 0.002)), 0.9), col, (0.012, 0.011, 0.010))
    n.set(Base_Color=col, Roughness=0.32, Metallic=1.0)
    return n.mat


def mat_burr(name):
    """구멍 둘레의 거친 테두리(버): 밝게 벗겨진 쇠, 열에 그을린 푸른빛·볏짚빛."""
    m = bs.mat_metal(name, (0.74, 0.72, 0.68), (0.30, 0.27, 0.24), rough=0.24, tarnish=0.22, seed=41.0, dust=0.0,
                     edge_r=0.0008)
    n = wrap(m)
    h = n.noise(260.0, 4.0, 0.6, offset=2.0)
    tint(n, n.mul(n.ss(h, 0.50, 0.72), 0.55), (0.22, 0.20, 0.45))
    tint(n, n.mul(n.ss(n.noise(190.0, 3.0, 0.6, offset=8.0), 0.55, 0.75), 0.45), (0.55, 0.38, 0.12))
    return m


def mat_chips(name):
    """쇳가루: 잘게 반짝이는 밝은 쇠 조각과 어두운 틈."""
    n = bs.NT(name)
    a = n.noise(1500.0, 2.0, 0.5)
    b = n.noise(420.0, 3.0, 0.6, offset=5.0)
    col = n.mix(b, (0.10, 0.097, 0.092), (0.42, 0.41, 0.39))
    col = n.mix(n.ss(a, 0.56, 0.64), col, (0.88, 0.87, 0.84))
    col = n.mix(n.mul(n.ss(n.noise(230.0, 3.0, 0.6, offset=9.0), 0.58, 0.72), 0.5), col, (0.30, 0.24, 0.42))
    cav = n.cavity(0.004)
    col = n.mix(n.mul(n.ss(cav, 0.3, 0.8), 0.7), col, (0.02, 0.018, 0.016))
    n.set(Base_Color=col, Roughness=0.3, Metallic=0.9)
    return n.mat


def mat_glass(name):
    """깨진 보호 유리: 어두운 청록 바탕에 밝은 깨진 모서리와 실금 (앱이 더하기 혼합으로 그려도 금이 살아남)."""
    n = bs.NT(name)
    r, ang = n.radius()
    edge = n.edge(0.0005, False)
    lines = n.noise(1.0, 2.0, 0.5, vec=n.new("ShaderNodeCombineXYZ", None, {0: n.mul(ang, 5.0),
                                                                           1: n.mul(r, 60.0)}).outputs[0])
    hair = n.ss(lines, 0.60, 0.63)
    frost = n.ss(n.noise(900.0, 3.0, 0.6), 0.55, 0.8)
    m = n.sat(n.add(n.add(n.mul(edge, 1.4), n.mul(hair, 0.7)), n.mul(frost, 0.12)))
    n.set(Base_Color=n.mix(m, (0.015, 0.045, 0.045), (0.80, 0.95, 0.92)), Roughness=0.08, Metallic=0.0)
    return n.mat


def mat_plastic(name, color, seed=0.0, wear=0.5, rough=0.5):
    """공구 플라스틱·고무: 얼룩, 닳아 허옇게 뜬 모서리와 긁힘, 틈의 때."""
    n = bs.NT(name)
    big = n.noise(7.0, 4.0, 0.6, offset=seed)
    med = n.noise(45.0, 6.0, 0.65, offset=seed + 3.0)
    col = n.mix(big, bs.scale3(color, 0.75), bs.scale3(color, 1.2))
    edge = n.edge(0.0025, False)
    cav = n.cavity(0.012)
    scr = None
    for rot, sc_, lo, sd in ((0.4, (700.0, 9.0, 9.0), 0.70, 31.0), (-1.2, (600.0, 7.0, 7.0), 0.71, 37.0)):
        ln = n.noise(1.0, 2.0, 0.5, vec=n.mapped(rot, sc_), offset=seed + sd)
        cl = n.ss(n.noise(9.0, 2.0, 0.5, offset=seed + sd + 1.0), 0.45, 0.70)
        s = n.mul(n.ss(ln, lo, lo + 0.03), cl)
        scr = s if scr is None else n.maxv(scr, s)
    scuff = n.sat(n.add(n.mul(n.mul(edge, n.add(med, 0.3)), 0.9), n.mul(scr, 0.8)))
    light = tuple(min(1.0, c * 2.6 + 0.06) for c in color)
    col = n.mix(n.mul(scuff, wear), col, light)
    grime = n.ss(n.mul(cav, n.add(med, 0.45)), 0.16, 0.50)
    col = n.mix(n.mul(grime, 0.8), col, (0.012, 0.010, 0.008))
    dust = n.mul(n.mul(n.up(), n.lin(med, 0.2, 0.8, 0.5, 1.0)), 0.22)
    col = n.mix(dust, col, (0.30, 0.27, 0.22))
    n.set(Base_Color=col, Roughness=n.sat(n.add(rough, n.mul(scuff, 0.2))), Metallic=0.0)
    return n.mat


def mat_wall(name):
    """금고 방 벽: 위는 푸르스름한 회벽, 아래는 짙은 나무 판벽 (bg_room_vault 와 같은 느낌)."""
    n = bs.NT(name)
    s = n.xyz()
    big = n.noise(1.6, 5.0, 0.6)
    med = n.noise(9.0, 6.0, 0.65, offset=4.0)
    pl = n.mix(big, (0.060, 0.085, 0.066), (0.105, 0.135, 0.105))
    pl = n.mix(n.mul(n.ss(med, 0.55, 0.8), 0.5), pl, (0.16, 0.17, 0.14))
    streak = n.noise(1.0, 4.0, 0.6, vec=n.mapped(scale=(30.0, 1.2, 30.0)), offset=9.0)
    pl = n.mix(n.mul(n.ss(streak, 0.55, 0.8), 0.5), pl, (0.035, 0.045, 0.036))
    plank = fract(n, n.mul(s[0], 1.0 / 0.14))
    grain = n.noise(1.0, 5.0, 0.6, vec=n.mapped(scale=(70.0, 3.0, 70.0)), offset=2.0)
    wood = n.mix(grain, (0.050, 0.016, 0.007), (0.115, 0.040, 0.016))
    wood = n.mix(n.mul(lt(n, plank, 0.06), 0.85), wood, (0.008, 0.004, 0.002))
    rail = band(n, s[1], WAINSCOT_Y - 0.06, WAINSCOT_Y, 0.004)
    wood = n.mix(n.mul(rail, 0.5), wood, (0.14, 0.055, 0.022))
    base = lt(n, s[1], FLOOR_Y + 0.11)
    wood = n.mix(n.mul(base, 0.6), wood, (0.02, 0.008, 0.004))
    n.set(Base_Color=n.mix(lt(n, s[1], WAINSCOT_Y), pl, wood), Roughness=0.8)
    return n.mat


def mat_floor(name):
    """금고 방 바닥: 베이지색 돌 타일 (0.3m), 어두운 줄눈, 타일마다 조금씩 다른 밝기."""
    n = bs.NT(name)
    s = n.xyz()
    T = 0.30
    fx, fz = fract(n, n.mul(s[0], 1.0 / T)), fract(n, n.mul(s[2], 1.0 / T))
    e = n.m("MINIMUM", n.m("MINIMUM", fx, n.inv(fx)), n.m("MINIMUM", fz, n.inv(fz)))
    cell = n.new("ShaderNodeCombineXYZ", None, {0: n.m("FLOOR", n.mul(s[0], 1.0 / T)),
                                                1: n.m("FLOOR", n.mul(s[2], 1.0 / T)), 2: 0.0}).outputs[0]
    rnd = n.new("ShaderNodeTexWhiteNoise", {"noise_dimensions": "2D"}, {"Vector": cell}).outputs["Value"]
    col = n.mix(rnd, (0.25, 0.19, 0.115), (0.40, 0.32, 0.20))
    col = n.mix(n.mul(n.ss(n.noise(5.0, 5.0, 0.6), 0.45, 0.8), 0.45), col, (0.12, 0.10, 0.07))
    col = n.mix(n.mul(lt(n, e, 0.035), 0.85), col, (0.045, 0.038, 0.030))
    n.set(Base_Color=col, Roughness=0.6)
    return n.mat


def mat_cover(name):
    """장부 앞표지: 가죽에 닳은 금박 테두리와 마름모 무늬 (명판과 같은 무늬). 장부 로컬 좌표: x 가로, y 세로."""
    m = bs.mat_simple(name, (0.13, 0.052, 0.022), rough=0.5, noise=(22.0, 0.45), bump=(320.0, 0.35))
    n = wrap(m)
    s = n.xyz()
    W, L = 0.165, 0.228
    ax, ay = absn(n, s[0]), absn(n, s[1])
    d = n.maxv(n.m("SUBTRACT", ax, W / 2 - 0.016), n.m("SUBTRACT", ay, L / 2 - 0.016))
    frame = band(n, d, -0.0022, 0.0, 0.0004)
    q = n.add(n.mul(ax, 1.0 / 0.024), n.mul(ay, 1.0 / 0.034))
    dia = n.maxv(band(n, q, 0.80, 1.0, 0.03), lt(n, q, 0.42))
    keep = n.ss(n.noise(70.0, 6.0, 0.7), 0.30, 0.48)
    top = gt(n, n.xyz(n.geo.outputs["Normal"])[1], 0.5)
    tint(n, n.mul(n.mul(n.maxv(frame, dia), keep), n.mul(top, 0.92)), (0.58, 0.40, 0.14), metal=0.8, rough=0.4)
    worn = n.mul(n.edge(0.004, False), 0.55)
    tint(n, worn, (0.24, 0.13, 0.07))
    return m


def materials():
    """build_safe 의 재질 + 3D 장면에만 있는 재질. 눈금·금색 줄처럼 얇은 겹이던 것은 재질에 섞음."""
    M = bs.materials(V)
    mask = render_dial_mask()
    # 다이얼 눈금 띠: 가면 자리에 크림색 칠 (mat_fill 과 같은 색·때)
    n = wrap(M["enamel"])
    c = (0.80, 0.72, 0.52)
    d = n.ss(n.noise(40.0, 6.0, 0.65), 0.50, 0.78)
    fill = n.mix(n.mul(d, 0.35), n.mix(n.noise(90.0, 3.0), bs.scale3(c, 0.85), c), bs.scale3(c, 0.25))
    tint(n, mask_tex(n, mask), fill, metal=0.0, rough=0.55)
    # 다이얼 링: 12시 고정 눈금 (검은 칠)
    n = wrap(M["brass"])
    tint(n, mask_tex(n, mask), (0.006, 0.005, 0.004), metal=0.0, rough=0.75)
    # 문 칠: 손으로 그은 금색 줄 (많이 닳음)
    n = wrap(M["paint"])
    s = n.xyz()
    l, t, r, b = V["door"]
    g = V["border"] + 13
    (x0, y1), (x1, y0) = bs.px_to_world(l + g, t + g), bs.px_to_world(r - g, b - g)
    dd = n.maxv(n.m("SUBTRACT", absn(n, n.m("SUBTRACT", s[0], (x0 + x1) / 2)), (x1 - x0) / 2),
                n.m("SUBTRACT", absn(n, n.m("SUBTRACT", s[1], (y0 + y1) / 2)), (y1 - y0) / 2))
    line = band(n, dd, -0.0032, 0.0, 0.0005)
    keep = n.mul(n.ss(n.noise(30.0, 8.0, 0.7), 0.40, 0.56), n.ss(n.noise(4.0, 3.0, 0.5, offset=3.0), 0.30, 0.55))
    tint(n, n.mul(n.mul(line, keep), 0.85), (0.62, 0.43, 0.16), metal=0.85, rough=0.42)
    # 손잡이 톱니 골의 때
    n = wrap(M["brass_knob"])
    rr, ang = n.radius()
    groove = n.mul(band(n, rr, 0.070, 0.098, 0.002), n.m("POWER", n.add(0.5, n.mul(n.m("COSINE", n.mul(ang, 72.0)), -0.5)), 2.0))
    tint(n, n.mul(groove, 0.55), (0.030, 0.022, 0.012))
    M.update(
        relock=bs.mat_metal("relock", (0.40, 0.39, 0.37), (0.105, 0.095, 0.085), cav_col=(0.02, 0.016, 0.012),
                            rough=0.33, tarnish=0.62, radial=True, rust=0.18, seed=23.0, dust=0.12, edge_r=0.0015),
        relock_cap=bs.mat_metal("relock_cap", (0.46, 0.45, 0.43), (0.13, 0.12, 0.11), cav_col=(0.02, 0.016, 0.012),
                                rough=0.30, tarnish=0.50, radial=True, rust=0.10, seed=29.0, dust=0.0, edge_r=0.001),
        cut=mat_cut("cut"),
        burr=mat_burr("burr"),
        housing=bs.mat_metal("housing", (0.16, 0.15, 0.14), (0.045, 0.04, 0.036), rough=0.5, tarnish=0.8, seed=33.0,
                             dust=0.0, edge_r=0.0008),
        plug_brass=bs.mat_metal("plug_brass", bs.BRASS, bs.BRASS_TARN, rough=0.30, tarnish=0.42, radial=True,
                                seed=31.0, dust=0.0, edge_r=0.0006),
        keyway=bs.mat_simple("keyway", (0.010, 0.008, 0.005), rough=0.8, spec=0.1),
        chips=mat_chips("chips"),
        glass=mat_glass("glass"),
        wire=bs.mat_metal("wire", (0.70, 0.69, 0.67), (0.28, 0.27, 0.26), rough=0.2, tarnish=0.35, seed=51.0,
                          dust=0.0, edge_r=0.0005),
        wrench=bs.mat_metal("wrench", (0.36, 0.38, 0.44), (0.085, 0.09, 0.11), rough=0.26, tarnish=0.5, seed=53.0,
                            dust=0.0, edge_r=0.0005),
        hss=bs.mat_metal("hss", (0.50, 0.49, 0.47), (0.070, 0.066, 0.062), rough=0.3, tarnish=0.62, seed=57.0,
                         dust=0.0, edge_r=0.0012),
        chuck=bs.mat_metal("chuck", (0.50, 0.50, 0.51), (0.10, 0.10, 0.10), rough=0.28, tarnish=0.55, seed=61.0,
                           dust=0.1, edge_r=0.0015),
        gear=bs.mat_metal("gear", (0.22, 0.225, 0.23), (0.07, 0.07, 0.072), rough=0.55, tarnish=0.5, seed=63.0,
                          dust=0.15, edge_r=0.002),
        tool_body=mat_plastic("tool_body", (0.014, 0.095, 0.115), seed=70.0, wear=0.45),
        tool_rubber=mat_plastic("tool_rubber", (0.020, 0.020, 0.022), seed=75.0, wear=0.30, rough=0.7),
        tool_accent=mat_plastic("tool_accent", (0.55, 0.11, 0.02), seed=78.0, wear=0.35),
        plaster=mat_wall("plaster"),
        floor=mat_floor("floor"),
        cover=mat_cover("cover"),
        plinth=bs.mat_metal("plinth", (0.16, 0.155, 0.15), (0.035, 0.03, 0.026), cav_col=(0.012, 0.01, 0.008),
                            rough=0.5, tarnish=0.85, rust=0.35, seed=91.0),
    )
    for k in ("relock", "relock_cap", "plug_brass"):
        rings_tint(M[k])
    # 덮개 가운데의 센터 펀치 자국
    n = wrap(M["relock_cap"])
    rr, _ = n.radius()
    tint(n, n.inv(n.ss(rr, 0.0005, 0.0011)), (0.02, 0.018, 0.016))
    # 드릴 척: 손으로 돌리는 통의 세로 골
    n = wrap(M["chuck"])
    s = n.xyz()
    rr, ang = n.radius()
    ribs = n.mul(lt(n, fract(n, n.mul(ang, 30.0 / (2 * math.pi))), 0.42), band(n, s[2], 0.0985, 0.1205, 0.0006))
    tint(n, n.mul(ribs, 0.7), (0.035, 0.035, 0.036))
    # 드릴 몸체: 뒤쪽 통풍구, 위쪽 이음선, 앞쪽 띠, 왼쪽 옆의 은색 명판 (글씨 없이 줄만)
    n = wrap(M["tool_body"])
    s = n.xyz()
    vent = n.mul(n.mul(band(n, s[2], 0.238, 0.272, 0.0004), lt(n, fract(n, n.mul(s[2], 1.0 / 0.0068)), 0.45)),
                 n.mul(gt(n, absn(n, s[0]), 0.020), lt(n, absn(n, s[1]), 0.021)))
    tint(n, n.mul(vent, 0.95), (0.006, 0.006, 0.006))
    seam = n.mul(lt(n, absn(n, s[0]), 0.0008), gt(n, s[2], 0.150))
    tint(n, n.mul(seam, 0.8), (0.006, 0.006, 0.006))
    tint(n, band(n, s[2], 0.1565, 0.1635, 0.0003), (0.55, 0.11, 0.02))
    label = n.mul(n.mul(band(n, s[2], 0.180, 0.228, 0.0005), band(n, s[1], -0.013, 0.013, 0.0005)), lt(n, s[0], -0.020))
    tint(n, n.mul(label, 0.95), (0.50, 0.51, 0.50))
    bars = n.mul(n.mul(lt(n, fract(n, n.mul(n.add(s[1], 0.013), 1.0 / 0.0052)), 0.42),
                       band(n, s[2], 0.186, 0.222, 0.0004)),
                 gt(n, n.noise(1.0, 1.0, 0.5, vec=n.new("ShaderNodeCombineXYZ", None, {0: n.mul(s[2], 90.0),
                                                                                    1: n.m("FLOOR", n.mul(s[1], 1.0 / 0.0052))}).outputs[0]), 0.42))
    tint(n, n.mul(n.mul(label, bars), 0.9), (0.02, 0.02, 0.02))
    # 고무 손잡이: 가로 골
    n = wrap(M["tool_rubber"])
    s = n.xyz()
    tint(n, n.mul(lt(n, fract(n, n.mul(s[1], 1.0 / 0.007)), 0.35), 0.55), (0.004, 0.004, 0.004))
    return M


# ---------------------------------------------------------------- 부품 짓기 (짓는 좌표: 문 앞면 z = ZD)

def tag(obs_before, rule):
    """obs_before 뒤에 만든 조각의 group 을 rule(이름) 로 다시 정함."""
    for p in PIECES[obs_before:]:
        g = rule(p.name)
        if g:
            p.group = g


def build_body(M):
    l, t, r, b = V["door"]
    ol, ot, orr, obt = l + bs.LIP, t + bs.LIP, r - bs.LIP, b - bs.LIP
    outer = [(-BODY_X, BODY_Y0), (BODY_X, BODY_Y0), (BODY_X, BODY_Y1), (-BODY_X, BODY_Y1)]
    inner = bs.rect_px(ol, ot, orr, obt)
    with opts(group="body"):
        with opts(dens=260.0):
            ring_prism("body_front", outer, inner, -BODY_D, 0.0, C, M["wall"], outer_side=False, inner_side=False)
        with opts(dens=70.0):
            ring_prism("body_side", outer, inner, -BODY_D, 0.0, C, M["wall"], top=False, inner_side=False)
            box_faces("plinth", (-BODY_X + 0.03, FLOOR_Y, -BODY_D + 0.02), (BODY_X - 0.03, BODY_Y0, -0.025), C,
                      M["plinth"], sides=("+x", "-x", "+z"))
        with opts(dens=420.0):
            bs.door_surround(C, V, M)
        with opts(dens=50.0):
            quad("wall", [(-ROOM_X, FLOOR_Y, WALL_Z), (ROOM_X, FLOOR_Y, WALL_Z), (ROOM_X, ROOM_TOP, WALL_Z),
                          (-ROOM_X, ROOM_TOP, WALL_Z)], C, M["plaster"], facing=(0, 0, 1))
            quad("floor", [(-ROOM_X, FLOOR_Y, ROOM_FRONT), (ROOM_X, FLOOR_Y, ROOM_FRONT), (ROOM_X, FLOOR_Y, WALL_Z),
                           (-ROOM_X, FLOOR_Y, WALL_Z)], C, M["floor"], facing=(0, 1, 0))


def build_interior(M):
    l, t, r, b = V["door"]
    D = V["depth"]
    x0, y1 = bs.px_to_world(l + bs.LIP, t + bs.LIP)
    x1, y0 = bs.px_to_world(r - bs.LIP, b - bs.LIP)
    _, ys = bs.px_to_world(0, V["shelf_y"])
    I = M["interior"]
    with opts(group="interior", dens=170.0):
        quad("in_back", [(x0, y0, -D), (x1, y0, -D), (x1, y1, -D), (x0, y1, -D)], C, I, facing=(0, 0, 1))
        quad("in_left", [(x0, y0, 0), (x0, y0, -D), (x0, y1, -D), (x0, y1, 0)], C, I, facing=(1, 0, 0))
        quad("in_right", [(x1, y0, -D), (x1, y0, 0), (x1, y1, 0), (x1, y1, -D)], C, I, facing=(-1, 0, 0))
        quad("in_top", [(x0, y1, -D), (x1, y1, -D), (x1, y1, 0), (x0, y1, 0)], C, I, facing=(0, -1, 0))
        quad("in_bottom", [(x0, y0, 0), (x1, y0, 0), (x1, y0, -D), (x0, y0, -D)], C, I, facing=(0, 1, 0))
        with opts(dens=300.0):
            box_faces("shelf", (x0, ys - 0.016, -D), (x1, ys, -0.03), C, I, sides=("+y", "+z", "-y"))
        for sx in (x0 + 0.004, x1 - 0.022):
            box_faces("shelf_rail", (sx, ys - 0.034, -D), (sx + 0.018, ys - 0.016, -0.04), C, M["iron"],
                      sides=("+x", "-x", "+z", "-y"))
        dh = 0.17
        mid = (x0 + x1) / 2
        with opts(dens=200.0):
            for i, (a0, a1) in enumerate(((x0 + 0.012, mid - 0.006), (mid + 0.006, x1 - 0.012))):
                box_faces("drawer", (a0, y0 + 0.010, -D), (a1, y0 + 0.010 + dh, -0.07), C, M["wall"],
                          sides=("+z", "+x", "-x"))
                pc = (a0 + a1) / 2
                box_faces("drawer_pull", (pc - 0.035, y0 + 0.010 + dh * 0.55, -0.07),
                          (pc + 0.035, y0 + 0.010 + dh * 0.55 + 0.012, -0.055), C, M["brass_flat"],
                          sides=("+z", "+x", "-x", "+y", "-y"))
            box_faces("drawer_case", (x0, y0 + 0.010 + dh, -D), (x1, y0 + 0.024 + dh, -0.06), C, I,
                      sides=("+y", "+z"))
    return ys


def bezel(M):
    """다이얼 자리 링: build_safe.bezel 과 같은 단면 (안쪽 바닥은 다이얼 밑이라 r 188 까지만)."""
    ri, ro = V["ring_in"], V["ring_out"]
    prof = [(ro + 16, 0.0), (ro + 16, 2.6), (ro + 3, 3.2), (ro + 1.5, 5.0), (ro, 9.0), (ro - 2.5, 13.5),
            (ro - 5, 18.5), (ro - 9, 22.0), (ri + 18, 22.0), (ri + 5, bs.LIP_Z * 1000), (ri, bs.LIP_Z * 1000),
            (ri, 1.0), (188.0, 1.0)]
    with opts(dens=D_BEZEL, fixed=True, inst=False):
        lathe("ring", [(r * PX, h * 0.001) for r, h in prof], C, [M["brass"], M["iron"]], z=ZD, n=96,
              mat_of=lambda i: 1 if i >= 11 else 0, uv="strip", strips=2, lod=False)
    with opts(dens=1000.0):
        for k in range(8):
            a = math.radians(22.5 + 45 * k)
            r = (ro + 9.5) * PX
            screw("ring_screw", r * math.cos(a), r * math.sin(a), ZD + 0.0028, 0.0042, C, M["brass_flat"],
                  M["recess"], ang=a * 2.3 + k)


def nameplate(M):
    """글씨 없는 황동 명판 (build_safe.nameplate 의 heavy 판과 같은 치수). 겹친 면 없이 계단 모양 한 덩이."""
    z = ZD
    (x0, y1), (x1, y0) = bs.px_to_world(288, 192), bs.px_to_world(512, 258)
    o = rrect_lod(x0, y0, x1, y1, 0.007)
    r1 = rrect_lod(x0 + 0.004, y0 + 0.004, x1 - 0.004, y1 - 0.004, 0.005)
    r2 = rrect_lod(x0 + 0.0085, y0 + 0.0085, x1 - 0.0085, y1 - 0.0085, 0.003)
    with opts(dens=D_PLATE, fixed=True):
        stepped("plate", [(o, z), (o, z + 0.0032), (r1, z + 0.0032), (r1, z + 0.0046), (r2, z + 0.0046),
                          (r2, z + 0.0034)], C, [M["brass_flat"], M["black"]], [0, 0, 0, 0, 0], 1)
        cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
        prism("plate_gem", [(cx - 0.030, cy), (cx, cy - 0.013), (cx + 0.030, cy), (cx, cy + 0.013)], z + 0.0034,
              z + 0.0052, C, M["brass_flat"])
        for s in (-1, 1):
            xa, xb = (cx + 0.040, cx + 0.085) if s > 0 else (cx - 0.085, cx - 0.040)
            bs.box("plate_rule", xa, cy - 0.0014, z + 0.0034, xb, cy + 0.0014, z + 0.0048, C, M["brass_flat"])
        for sx, k in ((x0 + 0.016, 0), (x1 - 0.016, 1)):
            screw("plate_screw", sx, cy, z + 0.0034, 0.0042, C, M["steel"], M["recess"], ang=0.6 + k * 1.3)


def escutcheon(M, px, py):
    """열쇠 구멍 덮개 (build_safe.escutcheon 과 같은 모양). 열쇠 구멍은 판을 뚫고 어두운 바닥을 둠."""
    z = ZD
    cx, cy = bs.px_to_world(px, py)
    plate = bs.hull([(cx, cy + 0.027, 0.011), (cx, cy, 0.019), (cx, cy - 0.030, 0.011)])
    dy = math.sqrt(0.0058 ** 2 - 0.0026 ** 2)
    a0 = math.atan2(-dy, 0.0026)
    key = [(cx - 0.0026, cy - 0.014), (cx + 0.0026, cy - 0.014)]
    key += [(cx + 0.0058 * math.cos(a0 + (math.pi - 2 * a0) * i / 9), cy + 0.003 + 0.0058 * math.sin(a0 + (math.pi - 2 * a0) * i / 9))
            for i in range(10)]
    with opts(dens=1200.0):
        prism("esc_plate", plate, z, z + 0.003, C, M["brass_flat"], top=False)
        poly_holes("esc_top", [plate, key[::-1]], z + 0.003, C, M["brass_flat"])
        prism("esc_key", key, z + 0.0012, z + 0.003, C, M["recess"], inward=True)
        piv = (cx, cy + 0.027)
        a = math.radians(-90 + 104)
        ex, ey = piv[0] + 0.029 * math.cos(a), piv[1] + 0.029 * math.sin(a)
        prism("esc_flap", bs.hull([(piv[0], piv[1], 0.0075), (ex, ey, 0.0125)]), z + 0.003, z + 0.0054, C,
              M["brass_flat"])
        screw("esc_pivot", piv[0], piv[1], z + 0.0054, 0.0040, C, M["steel"], M["recess"], ang=0.4)
        screw("esc_screw", cx, cy - 0.030, z + 0.003, 0.0036, C, M["steel"], M["recess"], ang=2.0)


def build_door(M):
    l, t, r, b = V["door"]
    z = ZD
    bw = V["border"]
    door = bs.rect_px(l, t, r, b)
    back = bs.rect_px(l + DOOR_BACK_IN, t + DOOR_BACK_IN, r - DOOR_BACK_IN, b - DOOR_BACK_IN)
    hx, hy = HOLE
    sq = [(hx - PATCH, hy - PATCH), (hx + PATCH, hy - PATCH), (hx + PATCH, hy + PATCH), (hx - PATCH, hy + PATCH)]
    with opts(group="door"):
        # 앞면: 다이얼 링 밑과 구멍 둘레 조각 자리를 뚫은 큰 판 + 구멍 둘레 확대 조각
        with opts(dens=D_DOOR, fixed=True, inst=False):
            ob = poly_holes("door_front", [door, circ(BEZEL_CUT, 48, cw=True), sq[::-1]], z, C, M["paint"])
            ch = piece_of(ob).charts[0]
            half = BEZEL_CUT * math.cos(math.pi / 48) / math.sqrt(2.0) - 0.004
            ch.bonus = [(0.3 - half, (bs.DIAL_PX[1] - t) * PX - half, 2 * half, 2 * half)]   # 조각 안 (u, 위에서 잰 v, w, h) m
        with opts(dens=D_PATCH, fixed=True, inst=False):
            poly_holes("door_patch", [sq, circ(0.021, 32, hx, hy, cw=True)], z, C, M["paint"])
        with opts(dens=D_DOOR):
            ring_prism("door_border", bs.rect_px(l + 3, t + 3, r - 3, b - 3), bs.rect_px(l + bw, t + bw, r - bw, b - bw),
                       z, z + 0.0035, C, M["paint"])
        # 옆면, 뒤쪽 테, 뒤쪽 두꺼운 부분과 빗장
        with opts(dens=180.0):
            ring_prism("door_edge", door, back, 0.0006, z, C, M["wall"], top=False, bottom=True, inner_side=False)
            db = V["door_back"]
            prism("door_back", back, -db, 0.0006, C, M["wall"], top=False, bottom=True)
            (bx0, by0), (bx1, by1) = back[0], back[2]
            prism("door_back_plate", [(bx0 + 0.03, by0 + 0.03), (bx1 - 0.03, by0 + 0.03), (bx1 - 0.03, by1 - 0.03),
                                      (bx0 + 0.03, by1 - 0.03)], -db - 0.004, -db, C, M["iron"], top=False, bottom=True)
        with opts(dens=450.0):
            nl = V["latches"]
            for i in range(nl):
                yy = by0 + 0.07 + (by1 - by0 - 0.14) * i / (nl - 1)
                rod("latch", (bx1 - 0.03, yy, -db * 0.5), (bx1 + 0.012, yy, -db * 0.5), 0.014, 0.014, C, M["chrome"],
                    n=10, lod=False, caps=(False, True))
        bezel(M)
        nameplate(M)
        with opts(dens=500.0):
            bs.hinge_door_leaves(C, V, M)
        with opts(dens=1000.0):
            i = bw / 2 + 1.5
            for p0, p1, skip in (((l + i, t + i), (r - i, t + i), False), ((l + i, b - i), (r - i, b - i), False),
                                 ((l + i, t + i), (l + i, b - i), True), ((r - i, t + i), (r - i, b - i), True)):
                bs.rivet_line("door_rivet", p0, p1, 54, z + 0.0035, 0.0058, C, M["iron"], skip_ends=skip)
        with opts(dens=700.0):
            at = len(PIECES)
            bs.wheel_handle(C, V, M, 400, 1032)
            tag(at, lambda nm: "door" if nm.startswith(("wheel_base", "wheel_bolt")) else "handle")
        escutcheon(M, 606, 1020)


DIAL_W = None


def build_dial(M):
    """숫자판 + 손잡이 한 덩이 (build_safe 의 DIAL_PROF + GRIP_PROF). 톱니 72개는 지그재그 면으로."""
    mm = 0.001
    prof = [(200.0, 0.0), (200.0, 3.5), (197.5, 6.0), (160.0, 13.0), (117.0, 13.0), (115.0, 15.5), (107.0, 15.5),
            (105.0, 13.5), (100.0, 13.5), (100.0, 19.0), (98.0, 21.5), (96.0, 23.0), (71.0, 43.0), (68.0, 46.5),
            (62.0, 48.5), (56.0, 48.5), (54.5, 47.0), (51.0, 47.0), (49.5, 48.5), (25.0, 50.0), (0.0, 50.4)]
    wts = [0.6, 0.8, 1.0, 1.0, 0.6, 0.6, 0.6, 0.6, 0.5, 0.6, 0.6, 0.75, 0.6, 0.6, 0.5, 0.5, 0.5, 0.5, 0.45, 0.45]
    n = 144

    def teeth(i, a):
        if i not in (11, 12):
            return 0.0
        return -bs.GRIP_DEPTH * mm if int(round(a / (2 * math.pi / n))) % 2 else 0.0

    with opts(group="dial", dens=D_DIAL, fixed=True, inst=False):
        ob = lathe("dial", [(r * mm, h * mm) for r, h in prof], C, [M["brass_knob"], M["enamel"]], z=ZD + 0.002, n=n,
                   mat_of=lambda i: 1 if i in (2, 3) else 0, mod=teeth, uv="polar", weights=wts, lod=False)
        ch = piece_of(ob).charts[0]
        c = ch.w / 2 * (1.0 - 1.0 / math.sqrt(2.0)) - 0.003
        ch.bonus = [(0.0, 0.0, c, c), (ch.w - c, 0.0, c, c), (0.0, ch.h - c, c, c), (ch.w - c, ch.h - c, c, c)]


def place(group, mat):
    """group 의 조각을 로컬 좌표로 지은 뒤 한꺼번에 제자리로 (재질의 Object 좌표가 로컬 좌표가 됨)."""
    for p in PIECES:
        if p.group == group:
            p.ob.matrix_basis = mat @ p.ob.matrix_basis


def hrand(*k):
    return random.Random(hash(k) & 0xFFFFFFFF).random()


def build_hole(M):
    """구멍 둘레의 것들. 구멍 중심·문 앞면이 원점인 로컬 좌표로 짓고 place 로 옮김."""
    at = Matrix.Translation((HOLE[0], HOLE[1], ZD))
    # 보조 걸쇠 덮개판 (문에 붙은 둥근 쇠판, 가운데가 뚫려 있음) + 리벳 3개
    with opts(group="door@boss", dens=2900.0, fixed=True):
        with opts(inst=False):
            lathe("boss", [(0.026, 0.0), (0.026, 0.0032), (0.0245, BOSS_T), (HOLE_R + 0.0002, BOSS_T)], C, M["relock"],
                  n=32, lod=False, uv="polar")
        for k in range(3):
            a = math.radians(90 + 120 * k)
            rivet("boss_rivet", 0.0185 * math.cos(a), 0.0185 * math.sin(a), BOSS_T, 0.0026, C, M["iron"])
    place("door@boss", at)
    # 덮개: 구멍을 메운 원판 (관통 전까지만 그림)
    with opts(group="cap", dens=5000.0, fixed=True, inst=False):
        lathe("cap", [(0.0098, BOSS_T - 0.0004), (0.0098, CAP_TOP - 0.0005), (0.0090, CAP_TOP), (0.0, CAP_TOP)], C,
              M["relock_cap"], n=24, lod=False, uv="polar")
    place("cap", at)
    # 뚫린 구멍: 거친 테두리 → 터널 벽 → 실린더 둘레의 어두운 집 → 바닥
    n = 24

    def jag(i, a):
        if i > 2:
            return 0.0
        j = int(round(a / (2 * math.pi / n)))
        return (hrand("burr", i, j) - 0.4) * (0.0016, 0.0020, 0.0010)[i]

    hz = PLUG_Z - 0.001
    with opts(group="hole", dens=3000.0, fixed=True, inst=False):
        lathe("hole", [(0.0118, BOSS_T), (0.0110, BOSS_T + 0.0014), (0.0098, BOSS_T + 0.0021), (HOLE_R, BOSS_T + 0.0004),
                       (HOLE_R, hz), (0.0066, hz), (0.0066, hz - 0.001), (0.0, hz - 0.001)], C,
              [M["burr"], M["cut"], M["housing"], M["keyway"]], n=n, lod=False, uv="polar", mod=jag,
              mat_of=lambda i: (0, 0, 0, 1, 2, 3, 3)[i], weights=[1, 1, 1, 0.45, 1, 1, 0.3])
    place("hole", at)
    # 실린더: 열쇠 홈이 뚫린 황동 앞면 + 옆면 + 홈 안쪽
    key = [(x * 0.001, y * 0.001) for x, y in ((-0.9, -4.6), (0.9, -4.6), (0.9, -1.6), (1.5, -1.0), (1.5, 0.4),
                                                (0.9, 1.0), (0.9, 4.6), (-0.9, 4.6), (-0.9, 2.2), (-1.5, 1.6),
                                                (-1.5, 0.2), (-0.9, -0.4))]
    with opts(group="plug", dens=9000.0, fixed=True, inst=False):
        poly_holes("plug_face", [circ(0.0062, 24), key[::-1]], PLUG_Z, C, M["plug_brass"])
        with opts(dens=4000.0):
            prism("plug_side", circ(0.0062, 24), hz - 0.001, PLUG_Z, C, M["plug_brass"], top=False)
            prism("plug_key", key, PLUG_Z - 0.006, PLUG_Z, C, M["keyway"], inward=True)
    place("plug", at)
    # 텐션 렌치: 납작한 쇠띠. 홈 아래쪽에 꽂혀 앞으로 나온 뒤 아래(살짝 오른쪽)로 꺾임
    leg = Vector((0.30, -0.95, 0.0)).normalized()
    wide = Vector((0, 0, 1)).cross(leg).normalized()
    y_in = -0.0036
    path = [(0.0, y_in, PLUG_Z - 0.005), (0.0, y_in, 0.0125), Vector((0.0, y_in, 0.0150)) + leg * 0.0022]
    path.append(Vector(path[2]) + leg * 0.068 + Vector((0, 0, 0.008)))
    sec = [(-0.0013, -0.00045), (0.0013, -0.00045), (0.0013, 0.00045), (-0.0013, 0.00045)]
    with opts(group="wrench", dens=2500.0, fixed=True, inst=False):
        sweep("wrench", path, sec, C, M["wrench"], n0=wide, caps=(False, True),
              scales=[(0.6, 1.0), (0.75, 1.0), (1.0, 1.0), (1.0, 1.0)])
    place("wrench", at)
    # 철사 한 가닥: 축 위로 곧게 나와 12시 쪽으로 꺾이고 끝을 접음 (각도 0 = 12시)
    rw = 0.00065
    wsec = [(rw * math.cos(2 * math.pi * i / 6), rw * math.sin(2 * math.pi * i / 6)) for i in range(6)]
    wpath = [(0.0, 0.0010, PLUG_Z - 0.005), (0.0, 0.0010, 0.0120), (0.0, 0.0034, 0.0162), (0.0, 0.0480, 0.0345),
             (0.0, 0.0530, 0.0352), (0.0, 0.0556, 0.0322), (0.0, 0.0530, 0.0290), (0.0, 0.0470, 0.0282)]
    with opts(group="wire", dens=2500.0, fixed=True, inst=False):
        sweep("wire", wpath, wsec, C, M["wire"], n0=(1, 0, 0), caps=(False, True))
    place("wire", at)
    # 보호 유리 조각: 구멍 안쪽 둘레에 남은 깨진 유리 (가운데는 날이 뚫고 지나간 자리)
    rnd = random.Random(7)
    ns = 9
    cuts = sorted((k + rnd.uniform(-0.25, 0.25)) * 2 * math.pi / ns for k in range(ns))
    verts, faces = [], []
    ro_ = HOLE_R - 0.0001
    for k in range(ns):
        a0, a1 = cuts[k] + 0.03, cuts[(k + 1) % ns] - 0.03 + (2 * math.pi if k == ns - 1 else 0.0)
        am = (a0 + a1) / 2
        tilt = rnd.uniform(-0.30, 0.30)
        b = len(verts)
        pts = [(ro_, a0), (ro_, am), (ro_, a1), (rnd.uniform(0.0050, 0.0074), a1 - 0.05),
               (rnd.uniform(0.0036, 0.0068), am + rnd.uniform(-0.1, 0.1)), (rnd.uniform(0.0050, 0.0074), a0 + 0.05)]
        for rr, a in pts:
            verts.append((rr * math.cos(a), rr * math.sin(a), GLASS_Z + tilt * (ro_ - rr)))
        faces.append(list(range(b, b + 6)))
    with opts(group="glass", dens=6000.0, fixed=True, inst=False):
        mk("glass", verts, faces, C, M["glass"], [[verts[i][:2] for i in f] for f in faces], [0] * len(faces))
    place("glass", at)


def build_chips(M):
    """쇳가루: 구멍을 덮은 더미, 아래로 흘러 쌓인 작은 더미, 문 면에 붙은 부스러기, 돌돌 말린 쇳밥."""
    rnd = random.Random(11)
    n = 18

    def lump(seed, amp):
        return lambda i, a: (hrand(seed, i, int(round(a / (2 * math.pi / n)))) - 0.5) * amp * (1.0 if i < 3 else 0.4)

    with opts(group="chips", dens=3500.0, fixed=True, inst=False):
        lathe("chip_mound", [(0.0150, BOSS_T), (0.0128, BOSS_T + 0.0020), (0.0092, BOSS_T + 0.0040),
                             (0.0048, BOSS_T + 0.0052), (0.0, BOSS_T + 0.0056)], C, M["chips"], 0.0, -0.0018, 0.0,
              n=n, lod=False, uv="polar", mod=lump("m0", 0.0030))
        lathe("chip_heap", [(0.0085, BOSS_T), (0.0066, BOSS_T + 0.0017), (0.0034, BOSS_T + 0.0030), (0.0, BOSS_T + 0.0033)],
              C, M["chips"], 0.0025, -0.0205, 0.0, n=12, lod=False, uv="polar", mod=lump("m1", 0.0022))
        lathe("chip_heap", [(0.0070, 0.0), (0.0052, 0.0014), (0.0026, 0.0024), (0.0, 0.0026)], C, M["chips"],
              -0.0040, -0.0345, 0.0, n=12, lod=False, uv="polar", mod=lump("m2", 0.0020))
        # 부스러기: 작은 네모 조각들 (같은 UV 조각을 같이 씀)
        verts, faces, uvs = [], [], []
        for k in range(56):
            if k < 14:
                a, rr = rnd.uniform(0, 2 * math.pi), rnd.uniform(0.013, 0.024)
                x, y = rr * math.cos(a), rr * math.sin(a) * 0.8 - 0.003
            else:
                y = -rnd.uniform(0.012, 0.115)
                x = rnd.gauss(0.0, 0.006 + 0.16 * abs(y))
            base = BOSS_T if math.hypot(x, y) < 0.0245 else 0.0
            s = rnd.uniform(0.0007, 0.0019)
            rot = Matrix.Rotation(rnd.uniform(0, math.pi), 3, "Z") @ Matrix.Rotation(rnd.uniform(-0.6, 0.6), 3, "X")
            c = Vector((x, y, base + rnd.uniform(0.0010, 0.0018)))
            b = len(verts)
            for dx, dy in ((-1, -1), (1, -1), (1, 1), (-1, 1)):
                verts.append(tuple(c + rot @ Vector((dx * s, dy * s * rnd.uniform(0.5, 1.0), 0.0))))
            faces.append([b, b + 1, b + 2, b + 3])
            uvs.append([(0.0, 0.0), (0.004, 0.0), (0.004, 0.004), (0.0, 0.004)])
        mk("chip_flakes", verts, faces, C, M["chips"], uvs, [0] * len(faces))
        # 쇳밥: 나선 띠
        sec = [(-0.0006, -0.00008), (0.0006, -0.00008), (0.0006, 0.00008), (-0.0006, 0.00008)]
        with opts(inst=True):
            for k, (x, y, zz, rx, rz, turns) in enumerate(((0.0085, -0.0105, BOSS_T + 0.004, 1.2, 0.4, 2.5),
                                                          (-0.0100, -0.0050, BOSS_T + 0.003, 1.5, 2.2, 2.5),
                                                          (0.0030, -0.0235, BOSS_T + 0.0035, 1.4, 1.0, 2.5),
                                                          (-0.0065, 0.0095, BOSS_T + 0.0032, 0.3, 2.9, 2.5),
                                                          (0.0125, 0.0045, BOSS_T + 0.0026, 0.9, 5.0, 2.5),
                                                          (-0.0020, -0.0420, 0.0030, 1.5, 0.3, 2.5))):
                hp = [(0.0017 * math.cos(2 * math.pi * i / 8), 0.0017 * math.sin(2 * math.pi * i / 8), 0.0015 * i / 8)
                      for i in range(int(turns * 8) + 1)]
                ob = sweep("chip_curl", hp, sec, C, M["chips"], n0=(0, 0, 1), caps=(False, False))
                ob.matrix_basis = (Matrix.Translation((x, y, zz)) @ Matrix.Rotation(rz, 4, "Z")
                                   @ Matrix.Rotation(rx, 4, "X"))
    place("chips", Matrix.Translation((HOLE[0], HOLE[1], ZD)))


def drill_frame():
    """드릴 로컬 틀: z = 날 축(날 끝 → 뒤), y = 위(손잡이 반대쪽), x = 오른쪽. 원점 = 날 끝."""
    a = DRILL_AXIS
    up = (Vector((0, 1, 0)) - a * a.y).normalized()
    best = None
    for sgn in (1, -1):
        u = Matrix.Rotation(math.radians(DRILL_ROLL * sgn), 3, a) @ up
        if best is None or -u.x > -best.x:
            best = u
    ly = best
    lx = ly.cross(a).normalized()
    m = Matrix((lx, ly, a)).transposed().to_4x4()
    m.translation = Vector((HOLE[0], HOLE[1], ZD + CAP_TOP))
    return m


def build_drill(M):
    """해머드릴 (무선): 날, 척, 기어 통, 보조 손잡이 + 깊이 막대, 모터 통, 권총 손잡이 + 방아쇠, 배터리. 로컬 좌표 m."""
    mm = 0.001
    # 날: 두 줄 나선 홈 (단면 12각, 한 바퀴 62mm)
    R, lead, K = 0.0085, 0.062, 13
    shape = [1.0, 1.0, 0.64, 0.50, 0.64, 0.93] * 2
    z0, z1 = 0.0051, 0.070
    verts = [(0.0, 0.0, 0.0)]
    rings = []
    for k in range(K + 1):
        zz = z0 + (z1 - z0) * k / K
        tw = -2 * math.pi * zz / lead
        rings.append(len(verts))
        for m in range(12):
            a = 2 * math.pi * m / 12 + tw
            verts.append((R * shape[m] * math.cos(a), R * shape[m] * math.sin(a), zz))
    for zz in (0.074, 0.100):
        rings.append(len(verts))
        tw = -2 * math.pi * z1 / lead
        verts += [(0.006 * math.cos(2 * math.pi * m / 12 + tw), 0.006 * math.sin(2 * math.pi * m / 12 + tw), zz)
                  for m in range(12)]
    du = 2 * math.pi * R / 12
    faces, uvs = [], []
    for m in range(12):
        q = (m + 1) % 12
        faces.append([0, rings[0] + q, rings[0] + m])
        uvs.append([((m + 0.5) * du, 0.0), ((m + 1) * du, z0), (m * du, z0)])
    for k in range(len(rings) - 1):
        za, zb = verts[rings[k]][2], verts[rings[k + 1]][2]
        for m in range(12):
            q = (m + 1) % 12
            faces.append([rings[k] + m, rings[k] + q, rings[k + 1] + q, rings[k + 1] + m])
            uvs.append([(m * du, za), ((m + 1) * du, za), ((m + 1) * du, zb), (m * du, zb)])
    with opts(group="bit", dens=1500.0, fixed=True, inst=False):
        mk("bit", verts, faces, C, M["hss"], uvs, [0] * len(faces))

    def P(pts):
        return [(r * mm, h * mm) for r, h in pts]

    with opts(group="drill", dens=800.0, inst=False):
        with opts(dens=900.0):
            lathe("chuck", P([(6.4, 82), (9.5, 82), (15.5, 91), (17, 96), (21.5, 97.5), (21.5, 121), (19.5, 123),
                              (19.5, 127)]), C, M["chuck"], n=28, lod=False, uv="strip")
        lathe("gearbox", P([(19.5, 127), (25, 128), (25, 150), (27, 152)]), C, M["gear"], n=28, lod=False, uv="strip")
        lathe("aux_clamp", P([(25, 131), (28.5, 132), (28.5, 144), (25, 145)]), C, M["tool_rubber"], n=28, lod=False,
              uv="strip")
        lathe("housing", P([(27, 152), (33, 154), (35.5, 165), (36, 200), (36, 250), (34, 272), (30, 284), (22, 291),
                            (0, 293)]), C, M["tool_body"], n=32, lod=False, uv="strip", strips=2)
        # 위쪽 방식 전환 손잡이 (y 축을 보는 낮은 원통 + 가리킴 막대)
        knob = Matrix.Translation((0.0, 0.0350, 0.176)) @ Matrix.Rotation(-math.pi / 2, 4, "X")
        ob = lathe("mode_knob", P([(11, 0), (11, 4.5), (9.5, 6), (0, 6)]), C, M["tool_accent"], n=14, lod=False,
                   uv="polar")
        ob.matrix_basis = knob
        ob = prism("mode_mark", [(-0.0015, -0.009), (0.0015, -0.009), (0.0015, 0.009), (-0.0015, 0.009)], 0.006, 0.0075,
                   C, M["tool_rubber"])
        ob.matrix_basis = knob @ Matrix.Rotation(0.6, 4, "Z")
        # 권총 손잡이: 타원 단면을 뒤로 기울여 내림
        oval = [(0.0165 * math.cos(2 * math.pi * i / 12), 0.0235 * math.sin(2 * math.pi * i / 12)) for i in range(12)]
        with opts(dens=700.0):
            sweep("grip", [(0.0, -0.016, 0.256), (0.0, -0.085, 0.268), (0.0, -0.152, 0.286)], oval, C, M["tool_rubber"],
                  n0=(1, 0, 0), caps=(False, True), scales=[(1.0, 1.0), (0.95, 0.95), (1.08, 1.05)])
        box_faces("trigger", (-0.0065, -0.074, 0.2255), (0.0065, -0.040, 0.240), C, M["tool_accent"],
                  sides=("+x", "-x", "-y", "-z", "+y"))
        box_faces("fr_switch", (-0.0185, -0.036, 0.232), (0.0185, -0.029, 0.243), C, M["tool_rubber"],
                  sides=("+x", "-x", "-y", "-z", "+z"))
        with opts(dens=600.0):
            box_faces("battery", (-0.031, -0.205, 0.243), (0.031, -0.152, 0.338), C,
                      [M["tool_rubber"], M["tool_accent"]], mats={"-z": 0})
            box_faces("battery_tab", (-0.014, -0.196, 0.2405), (0.014, -0.172, 0.243), C, M["tool_accent"],
                      sides=("+x", "-x", "+y", "-y", "-z"))
        # 보조 손잡이: 조임 고리에서 왼쪽 아래로
        h = Vector((-0.82, -0.57, 0.0)).normalized()
        c0 = Vector((0.0, 0.0, 0.138))
        with opts(dens=700.0):
            rod("aux_stem", c0 + h * 0.026, c0 + h * 0.046, 0.0055, 0.0055, C, M["gear"], n=8, lod=False)
            rod("aux_flange", c0 + h * 0.046, c0 + h * 0.053, 0.0175, 0.0175, C, M["tool_rubber"], n=14, lod=False,
                caps=(True, True))
            rod("aux_grip", c0 + h * 0.053, c0 + h * 0.150, 0.0140, 0.0165, C, M["tool_rubber"], n=14, lod=False)
            rod("aux_end", c0 + h * 0.150, c0 + h * 0.158, 0.0165, 0.0120, C, M["tool_rubber"], n=14, lod=False,
                caps=(False, True))
            # 깊이 막대: 조임 고리 옆에서 날과 나란히 앞으로
            s0 = Vector((-0.033, 0.006, 0.0))
            rod("depth_rod", s0 + Vector((0, 0, 0.048)), s0 + Vector((0, 0, 0.215)), 0.0028, 0.0028, C, M["chuck"],
                n=6, lod=False, caps=(True, True))
            box_faces("depth_clip", (-0.038, 0.001, 0.132), (-0.027, 0.011, 0.144), C, M["tool_rubber"],
                      sides=("+x", "-x", "+y", "-y", "+z", "-z"))
    f = drill_frame()
    place("bit", f)
    place("drill", f)
    return f


def build_docs(M, ys):
    """선반 위 장부와 밀랍 봉인 봉투 (build_safe.documents). 서로 겹치지 않게 자리만 옮김."""
    root = bpy.data.objects.new("shelf_root", None)
    root.location = (0.0, ys, 0.0)
    root.rotation_euler = (-math.pi / 2, 0, 0)
    C.objects.link(root)
    at = len(PIECES)
    with opts(group="docs", dens=900.0):
        bs.documents(C, M, root)
    spots = {"notebook": ((-0.070, 0.235, 0.0), 7.0), "envelope": ((0.150, 0.130, 0.0), -9.0)}
    for e in [o for o in C.objects if o.type == "EMPTY" and o.parent == root]:
        loc, deg = spots[e.name.split(".")[0]]
        e.location, e.rotation_euler = loc, (0, 0, math.radians(deg))
    for p in PIECES[at:]:
        p.group = "ledger" if p.ob.parent.name.startswith("notebook") else "envelope"
        if p.name == "nb_top":
            p.ob.data.materials[0] = M["cover"]
        if p.name == "env_seal_ring":
            p.ob.data.transform(Matrix.Translation((0, 0, 0.0006)))
        for c in p.charts:
            c.dens = 1000.0 if p.group == "envelope" else (900.0 if p.name in ("nb_top", "nb_band") else 600.0)


# 부품 → (묶음들, pivot(짓는 좌표), axis). pivot/axis 는 규격 §5 표
def part_table(ys):
    hx, hy = HOLE
    hinge = (bs.px_to_world(bs.hinge_x(V), 0)[0], 0.0, bs.hinge_z(V))
    wx, wy = bs.px_to_world(400, 1032)
    a = tuple(DRILL_AXIS)
    tip = (hx, hy, ZD + CAP_TOP)
    rim = (hx, hy, ZD + BOSS_T)
    plug = (hx, hy, ZD + PLUG_Z)
    return {
        "body": (["body"], (0, 0, ZD), (0, 0, 0)),
        "interior": (["interior"], (0, 0, ZD), (0, 0, 0)),
        "door": (["door", "door@boss"], hinge, (0, 1, 0)),
        "dial": (["dial"], (0, 0, ZD), (0, 0, 1)),
        "handle": (["handle"], (wx, wy, ZD), (0, 0, 1)),
        "cap": (["cap"], tip, (0, 0, 1)),
        "hole": (["hole"], rim, (0, 0, 1)),
        "plug": (["plug"], plug, (0, 0, 1)),
        "chips": (["chips"], rim, (0, 0, 0)),
        "drill": (["drill"], tip, a),
        "bit": (["bit"], tip, a),
        "wrench": (["wrench"], plug, (0, 0, 1)),
        "wire": (["wire"], plug, (0, 0, 1)),
        "ledger": (["ledger"], None, (0, 0, 0)),
        "envelope": (["envelope"], None, (0, 0, 0)),
        "glass": (["glass"], (hx, hy, ZD + GLASS_Z), (0, 0, 0)),
    }


# 굽기 묶음: (굽는 묶음들, 그때 보이는 묶음들). 드릴·쇳가루가 문에 그늘(AO)을 남기지 않게 따로 굽습니다
STATIC = ["body", "interior", "door", "door@boss", "dial", "handle", "ledger", "envelope"]
BAKE_SETS = [
    (STATIC + ["cap"], STATIC + ["cap"]),
    (["hole"], STATIC + ["hole"]),
    (["plug"], ["plug"]),
    (["chips"], STATIC + ["hole", "chips"]),
    (["drill", "bit"], ["drill", "bit"]),
    (["wrench"], ["wrench"]),
    (["wire"], ["wire"]),
    (["glass"], ["glass"]),
]


# ---------------------------------------------------------------- 아틀라스 채우기

class Packer:
    """MaxRects (짧은 변이 가장 잘 맞는 자리). 빈 네모 목록을 직접 더할 수도 있음."""

    def __init__(self, w, h):
        self.free = [(0, 0, w, h)]

    def place(self, w, h, rot_ok=True):
        best = None
        for fx, fy, fw, fh in self.free:
            for cw, ch, r in ((w, h, False), (h, w, True)):
                if (r and not rot_ok) or cw > fw or ch > fh:
                    continue
                score = (min(fw - cw, fh - ch), max(fw - cw, fh - ch))
                if best is None or score < best[0]:
                    best = (score, fx, fy, cw, ch, r)
        if best is None:
            return None
        _, x, y, cw, ch, r = best
        self.cut(x, y, cw, ch)
        return x, y, r

    def cut(self, x, y, w, h):
        new = []
        for f in self.free:
            fx, fy, fw, fh = f
            if x >= fx + fw or x + w <= fx or y >= fy + fh or y + h <= fy:
                new.append(f)
                continue
            if x > fx:
                new.append((fx, fy, x - fx, fh))
            if x + w < fx + fw:
                new.append((x + w, fy, fx + fw - (x + w), fh))
            if y > fy:
                new.append((fx, fy, fw, y - fy))
            if y + h < fy + fh:
                new.append((fx, y + h, fw, fy + fh - (y + h)))
        new = [f for f in new if f[2] >= 3 and f[3] >= 3]
        keep = []
        for i, a in enumerate(new):
            if not any(i != j and b[0] <= a[0] and b[1] <= a[1] and b[0] + b[2] >= a[0] + a[2]
                       and b[1] + b[3] >= a[1] + a[3] and (a != b or j < i) for j, b in enumerate(new)):
                keep.append(a)
        self.free = keep


def pack_atlas():
    """조각을 아틀라스에 놓고 조각마다 "atlas"(쓰는 UV)와 "bake"(굽는 UV: 같이 쓰는 조각은 한 점) 층을 씁니다."""
    by_key = {}
    for p in PIECES:
        if p.key is not None and p.key in by_key:
            p.tmpl = by_key[p.key]
        elif p.key is not None:
            by_key[p.key] = p
    charts = [c for p in PIECES if p.tmpl is None for c in p.charts]
    charts.sort(key=lambda c: (-max(c.w * c.dens, c.h * c.dens), c.name))

    def attempt(g):
        pk = Packer(TEX, TEX)
        for c in charts:
            s = c.dens * (1.0 if c.fixed else g)
            c.iw, c.ih = max(2, int(round(c.w * s))), max(2, int(round(c.h * s)))
            got = pk.place(c.iw + 2 * PAD, c.ih + 2 * PAD, rot_ok=c.bonus is None)
            if got is None:
                return False
            c.x, c.y, c.rot = got
            if c.bonus:
                for u, v, w, h in c.bonus:
                    sx, sy = c.iw / c.w, c.ih / c.h
                    x0, y0 = c.x + PAD + int(math.ceil(u * sx)), c.y + PAD + int(math.ceil(v * sy))
                    pk.free.append((x0, y0, int(w * sx), int(h * sy)))
        return True

    lo, hi = 0.2, 2.5
    if not attempt(lo):
        raise RuntimeError("아틀라스에 조각이 들어가지 않습니다 (고정 조각이 너무 큼)")
    for _ in range(18):
        mid = (lo + hi) / 2
        if attempt(mid):
            lo = mid
        else:
            hi = mid
    attempt(lo)
    used = sum((c.iw + 2 * PAD) * (c.ih + 2 * PAD) for c in charts)
    fixed = sum((c.iw + 2 * PAD) * (c.ih + 2 * PAD) for c in charts if c.fixed)
    log("아틀라스: 조각 %d개 (같이 쓰는 조각 %d개 빼고), 배율 g = %.3f, 덮은 넓이 %.0f%% (고정 조각 %.0f%%)" %
        (len(charts), sum(1 for p in PIECES if p.tmpl is not None), lo, used * 100.0 / TEX / TEX, fixed * 100.0 / TEX / TEX))
    for p in PIECES:
        if p.tmpl is not None:
            continue
        out = np.zeros_like(p.uv)
        for ci, c in enumerate(p.charts):
            sel = p.lchart == ci
            u, v = p.uv[sel, 0], p.uv[sel, 1]
            if c.rot:
                px = c.x + PAD + v * (c.ih / c.h)
                py = c.y + PAD + u * (c.iw / c.w)
            else:
                px = c.x + PAD + u * (c.iw / c.w)
                py = c.y + PAD + (c.h - v) * (c.ih / c.h)
            out[sel, 0], out[sel, 1] = px / TEX, 1.0 - py / TEX
        p.uv = out
    for p in PIECES:
        me = p.ob.data
        final = p.uv if p.tmpl is None else p.tmpl.uv
        bake = final if p.tmpl is None else np.repeat(final[:1], len(final), axis=0)
        for nm, arr in (("atlas", final), ("bake", bake)):
            layer = me.uv_layers.new(name=nm)
            layer.data.foreach_set("uv", np.asarray(arr, np.float32).ravel())
    return lo, charts


# ---------------------------------------------------------------- 묶기, 굽기

def sharpen(ob, deg=50.0):
    """면 사이 각이 deg 를 넘는 모서리만 각지게 (나머지는 부드럽게)."""
    bm = bmesh.new()
    bm.from_mesh(ob.data)
    lim = math.radians(deg)
    for e in bm.edges:
        e.smooth = not (len(e.link_faces) == 2 and e.calc_face_angle(0.0) > lim)
    bm.to_mesh(ob.data)
    bm.free()


def join_groups():
    """묶음마다 물체 하나로 합치고 z 를 ZD 만큼 내려 규격 좌표로 (부모는 풂)."""
    vl = bpy.context.view_layer
    vl.update()
    obs = {}
    for g in sorted({p.group for p in PIECES}):
        pcs = [p.ob for p in PIECES if p.group == g]
        bpy.ops.object.select_all(action="DESELECT")
        for o in pcs:
            o.select_set(True)
        vl.objects.active = pcs[0]
        if len(pcs) > 1:
            bpy.ops.object.join()
        ob = pcs[0]
        vl.update()
        mw = ob.matrix_world.copy()
        ob.parent = None
        ob.matrix_world = Matrix.Translation((0, 0, -ZD)) @ mw
        ob.name = ob.data.name = g
        sharpen(ob)
        obs[g] = ob
    for o in [o for o in C.objects if o.type == "EMPTY"]:
        bpy.data.objects.remove(o)
    vl.update()
    return obs


USE_CPU = False


def setup_gpu(scene):
    """Cycles 를 GPU 로 (OptiX → CUDA ...). 없으면 CPU (--cpu 면 강제 CPU)."""
    if USE_CPU:
        scene.cycles.device = "CPU"
        return "CPU"
    try:
        prefs = bpy.context.preferences.addons["cycles"].preferences
    except KeyError:
        return "CPU"
    for dev in ("OPTIX", "CUDA", "HIP", "ONEAPI", "METAL"):
        try:
            prefs.compute_device_type = dev
        except TypeError:
            continue
        if hasattr(prefs, "refresh_devices"):
            prefs.refresh_devices()
        else:
            prefs.get_devices()
        if [d for d in prefs.devices if d.type == dev]:
            for d in prefs.devices:
                d.use = d.type == dev
            scene.cycles.device = "GPU"
            return dev
    scene.cycles.device = "CPU"
    return "CPU"


def wire_bake(mat, mode):
    """재질 출력을 굽기용 Emission 으로 바꿈. color: 기본색 × AO, mr: (금속성, 거칠기, 0), None: 원래대로."""
    nt = mat.node_tree
    bsdf = next((x for x in nt.nodes if x.type == "BSDF_PRINCIPLED"), None)
    out = next(x for x in nt.nodes if x.type == "OUTPUT_MATERIAL")
    if bsdf is None:
        return
    for ln in list(out.inputs["Surface"].links):
        nt.links.remove(ln)
    if mode is None:
        nt.links.new(bsdf.outputs[0], out.inputs["Surface"])
        return

    def node(key, typ):
        x = nt.nodes.get(key)
        if x is None:
            x = nt.nodes.new(typ)
            x.name = key
        return x

    def feed(sock, name):
        for ln in list(sock.links):
            nt.links.remove(ln)
        inp = bsdf.inputs[name]
        if inp.links:
            nt.links.new(inp.links[0].from_socket, sock)
        elif sock.type == "RGBA":
            sock.default_value = tuple(inp.default_value)
        else:
            sock.default_value = float(inp.default_value)

    em = node("sd_em_" + mode, "ShaderNodeEmission")
    if mode == "color":
        ao = node("sd_ao", "ShaderNodeAmbientOcclusion")
        ao.samples = 16
        ao.inputs["Distance"].default_value = AO_DIST
        k = AO_MIX * (0.0 if mat.name.startswith(("glass", "chips", "sd_")) else 1.0)
        fac = node("sd_aofac", "ShaderNodeMath")
        fac.operation = "MULTIPLY_ADD"
        nt.links.new(ao.outputs["AO"], fac.inputs[0])
        fac.inputs[1].default_value, fac.inputs[2].default_value = k, 1.0 - k
        mul = node("sd_mul", "ShaderNodeVectorMath")
        mul.operation = "MULTIPLY"
        feed_col = node("sd_col", "ShaderNodeMix")
        feed_col.data_type = "RGBA"
        feed_col.inputs[0].default_value = 0.0
        feed(feed_col.inputs[6], "Base Color")
        nt.links.new(feed_col.outputs[2], mul.inputs[0])
        nt.links.new(fac.outputs[0], mul.inputs[1])
        nt.links.new(mul.outputs[0], em.inputs["Color"])
    else:
        comb = node("sd_mr", "ShaderNodeCombineXYZ")
        feed(comb.inputs[0], "Metallic")
        feed(comb.inputs[1], "Roughness")
        nt.links.new(comb.outputs[0], em.inputs["Color"])
    nt.links.new(em.outputs[0], out.inputs["Surface"])


def bake_pass(obs, mode, size, samples):
    """모든 묶음을 한 그림에 굽고 (size, size, 4) float 를 돌려줌 (맨 아랫줄부터, 알파 = 덮인 곳)."""
    sc = bpy.context.scene
    img = bpy.data.images.new("sd_bake_" + mode, size, size, alpha=True, float_buffer=True)
    img.colorspace_settings.name = "Non-Color"
    img.pixels.foreach_set(np.zeros(size * size * 4, np.float32))
    mats = {m for ob in obs.values() for m in ob.data.materials if m}
    for m in mats:
        wire_bake(m, mode)
        nt = m.node_tree
        node = nt.nodes.get("sd_bake") or nt.nodes.new("ShaderNodeTexImage")
        node.name = "sd_bake"
        node.image = img
        for x in nt.nodes:
            x.select = False
        node.select = True
        nt.nodes.active = node
    sc.render.engine = "CYCLES"
    dev = setup_gpu(sc)
    sc.cycles.samples = samples
    sc.cycles.use_denoising = False
    sc.render.bake.margin = 0
    sc.render.bake.use_clear = False
    t0 = time.time()
    for bake_set, visible in BAKE_SETS:
        for g, ob in obs.items():
            ob.hide_render = g not in visible
        bpy.ops.object.select_all(action="DESELECT")
        for g in bake_set:
            ob = obs[g]
            ob.select_set(True)
            ob.data.uv_layers.active = ob.data.uv_layers["bake"]
        bpy.context.view_layer.objects.active = obs[bake_set[0]]
        bpy.ops.object.bake(type="EMIT", uv_layer="bake", margin=0, use_clear=False, use_selected_to_active=False,
                            target="IMAGE_TEXTURES")
    for ob in obs.values():
        ob.hide_render = False
        ob.data.uv_layers.active = ob.data.uv_layers["atlas"]
    px = np.empty(size * size * 4, np.float32)
    img.pixels.foreach_get(px)
    bpy.data.images.remove(img)
    for m in mats:
        wire_bake(m, None)
    log("굽기 %s: %d² × %d 샘플, %s, %.0f초" % (mode, size, samples, dev, time.time() - t0))
    return px.reshape(size, size, 4)


def shrink(px, out):
    """알파로 무게를 준 상자 평균으로 out² 로 줄이고, 빈 곳은 둘레 색으로 번지게 채움. (rgb, cover)"""
    k = px.shape[0] // out
    a = (px[..., 3] > 0.5).astype(np.float32)
    rgb = px[..., :3] * a[..., None]
    a2 = a.reshape(out, k, out, k).sum(axis=(1, 3))
    rgb2 = rgb.reshape(out, k, out, k, 3).sum(axis=(1, 3))
    cover = a2 > 0
    rgb2[cover] /= a2[cover][:, None]
    w = cover.astype(np.float32)
    for _ in range(64):
        if w.min() > 0:
            break
        acc = np.zeros_like(rgb2)
        cnt = np.zeros_like(w)
        for dy, dx in ((0, 1), (0, -1), (1, 0), (-1, 0)):
            acc += np.roll(rgb2 * w[..., None], (dy, dx), (0, 1))
            cnt += np.roll(w, (dy, dx), (0, 1))
        fill = (w == 0) & (cnt > 0)
        rgb2[fill] = acc[fill] / cnt[fill][:, None]
        w[fill] = 1.0
    if cover.any():
        rgb2[w == 0] = rgb2[cover].mean(axis=0)
    return rgb2, cover


def write_png_rgb(path, rgb):
    """rgb: (h, w, 3) uint8, 맨 윗줄부터."""
    h, w = rgb.shape[:2]
    raw = np.concatenate([np.zeros((h, 1), np.uint8), rgb.reshape(h, w * 3)], axis=1).tobytes()

    def chunk(tagb, data):
        c = struct.pack(">I", len(data)) + tagb + data
        return c + struct.pack(">I", zlib.crc32(tagb + data) & 0xFFFFFFFF)

    with open(path, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n")
        f.write(chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)))
        f.write(chunk(b"IDAT", zlib.compress(raw, 9)))
        f.write(chunk(b"IEND", b""))


def to_srgb(x):
    x = np.clip(x, 0.0, 1.0)
    return np.where(x <= 0.0031308, x * 12.92, 1.055 * np.power(x, 1.0 / 2.4) - 0.055)


def bake_atlas(obs, out_dir, fast):
    ss, spp = (1, 6) if fast else (2, 40)
    col, cover = shrink(bake_pass(obs, "color", TEX * ss, spp), TEX)
    rgb = (to_srgb(col)[::-1] * 255.0 + 0.5).astype(np.uint8)
    path = os.path.join(out_dir, "safe_main.png")
    write_png_rgb(path, rgb)
    mr, _ = shrink(bake_pass(obs, "mr", TEX, 4 if fast else 12), TEX // 2)
    metal, smooth = np.clip(mr[..., 0], 0, 1), 1.0 - np.clip(mr[..., 1], 0, 1)
    gloss = np.clip(smooth * (0.30 + 0.70 * metal), 0, 1)
    m8 = (np.stack([gloss, metal, smooth], axis=-1)[::-1] * 255.0 + 0.5).astype(np.uint8)
    write_png_rgb(os.path.join(out_dir, "safe_main_m.png"), m8)
    log("아틀라스 %s (%d×%d, 덮인 화소 %.0f%%), 광택 맵 safe_main_m.png (%d×%d)" %
        (path, TEX, TEX, cover.mean() * 100, TEX // 2, TEX // 2))
    # .blend 에 담아 둠 (뷰포트에서 바로 보이게)
    img = bpy.data.images.load(path)
    img.name = "safe_main"
    img.pack()
    return img


# ---------------------------------------------------------------- 내보내기

def corner_normals(me):
    n = np.zeros(len(me.loops) * 3, np.float32)
    if hasattr(me, "corner_normals"):
        me.corner_normals.foreach_get("vector", n)
    else:
        me.calc_normals_split()
        me.loops.foreach_get("normal", n)
    return n.reshape(-1, 3)


def export_sds(obs, table, path):
    verts, index, parts = [], [], []
    for name in NAMES:
        groups, pivot, axis = table[name]
        vmap = {}
        first = len(index)
        lo, hi = np.full(3, 1e9), np.full(3, -1e9)
        for g in groups:
            ob = obs[g]
            me = ob.data
            me.calc_loop_triangles()
            mw = np.array(ob.matrix_world)
            nm = np.linalg.inv(mw[:3, :3]).T
            co = np.zeros(len(me.vertices) * 3, np.float32)
            me.vertices.foreach_get("co", co)
            co = co.reshape(-1, 3).astype(np.float64) @ mw[:3, :3].T + mw[:3, 3]
            lv = np.zeros(len(me.loops), np.int32)
            me.loops.foreach_get("vertex_index", lv)
            ln = corner_normals(me).astype(np.float64) @ nm.T
            ln /= np.maximum(np.linalg.norm(ln, axis=1, keepdims=True), 1e-9)
            uv = np.zeros(len(me.loops) * 2, np.float32)
            me.uv_layers["atlas"].data.foreach_get("uv", uv)
            uv = uv.reshape(-1, 2)
            tl = np.zeros(len(me.loop_triangles) * 3, np.int32)
            me.loop_triangles.foreach_get("loops", tl)
            pos = co[lv]
            nq = np.clip(np.round(ln * 127.0), -127, 127).astype(np.int32)
            uq = np.clip(np.round(uv[:, 0] * 65535.0), 0, 65535).astype(np.int64)
            vq = np.clip(np.round((1.0 - uv[:, 1]) * 65535.0), 0, 65535).astype(np.int64)
            pq = np.round(pos * 1e5).astype(np.int64)
            for t in tl.reshape(-1, 3):
                a, b, c = pos[t[0]], pos[t[1]], pos[t[2]]
                if np.linalg.norm(np.cross(b - a, c - a)) < 1e-12:
                    continue
                for li in t:
                    key = (pq[li, 0], pq[li, 1], pq[li, 2], nq[li, 0], nq[li, 1], nq[li, 2], uq[li], vq[li])
                    i = vmap.get(key)
                    if i is None:
                        i = vmap[key] = len(verts)
                        verts.append((pos[li, 0], pos[li, 1], pos[li, 2], nq[li, 0], nq[li, 1], nq[li, 2], 0,
                                      int(uq[li]), int(vq[li])))
                    index.append(i)
                lo, hi = np.minimum(lo, np.minimum(np.minimum(a, b), c)), np.maximum(hi, np.maximum(np.maximum(a, b), c))
        if pivot is None:
            pv = tuple((lo + hi) / 2)
        else:
            pv = (pivot[0], pivot[1], pivot[2] - ZD)
        parts.append((name, first, len(index) - first, pv, axis))
    if len(verts) > 65535:
        raise RuntimeError("정점 %d개: u16 색인 한계를 넘음" % len(verts))
    with open(path, "wb") as f:
        f.write(sds_info.HEADER.pack(sds_info.MAGIC, 1, len(parts), len(verts), len(index)))
        for name, first, count, pv, axis in parts:
            f.write(sds_info.PART.pack(name.encode("ascii"), first, count, pv[0], pv[1], pv[2], axis[0], axis[1],
                                       axis[2], 0.0, 0.0))
        for v in verts:
            f.write(struct.pack("<3f4b2H", *v))
        f.write(struct.pack("<%dH" % len(index), *index))
    log("%s: 부품 %d, 정점 %d, 삼각형 %d, %.0f kB" % (path, len(parts), len(verts), len(index) // 3,
                                               os.path.getsize(path) / 1024.0))


# ---------------------------------------------------------------- 미리보기 (내보낸 .sds 를 다시 읽어 그림)

DOOR_KIDS = ("dial", "handle", "cap", "hole", "plug", "chips", "wrench", "wire", "glass")   # 문에 붙어 같이 도는 부품
TOOLS = ("hole", "plug", "chips", "drill", "bit", "wrench", "wire", "glass")

# 구도: cam 위치, at 보는 곳, fov 세로 화각(도), hide 숨길 부품, pose 부품 → 축 둘레 각도(도) (wire 는 여러 개 가능),
# slide 부품 → 축 방향 이동(m), amb 주변광, warm 금고 안 따뜻한 빛
SHOTS = [
    dict(name="front", cam=(0.03, 0.02, 1.42), at=(0.0, -0.02, 0.0), fov=50, hide=TOOLS, amb=0.05),
    dict(name="front_flat", cam=(0.0, -0.02, 1.42), at=(0.0, -0.02, 0.0), fov=50, hide=TOOLS, flat=True),
    dict(name="drill", cam=(0.085, 0.385, 0.60), at=(0.262, 0.185, 0.06), fov=50,
         hide=("hole", "plug", "chips", "wrench", "wire", "glass"), amb=0.05),
    dict(name="chips", cam=(0.200, 0.262, 0.24), at=(0.215, 0.240, 0.0), fov=50,
         hide=("cap", "plug", "drill", "bit", "wrench", "wire", "glass"), amb=0.05),
    dict(name="pick", cam=(0.208, 0.268, 0.17), at=(0.215, 0.253, 0.0), fov=50,
         hide=("cap", "chips", "drill", "bit", "glass"), pose={"wire": (0.0, -68.0, 128.0), "plug": -12.0,
                                                              "wrench": -12.0}, amb=0.05),
    dict(name="glass", cam=(0.222, 0.262, 0.11), at=(0.215, 0.255, 0.0), fov=50,
         hide=("cap", "chips", "drill", "bit", "wrench", "wire"), amb=0.06),
    dict(name="dial", cam=(0.06, 0.07, 0.66), at=(0.05, 0.06, 0.0), fov=50, hide=("cap", "chips", "drill", "bit", "glass"),
         pose={"dial": 37 * 3.6, "wire": (-68.0, 128.0), "handle": 25.0}, amb=0.05),
    dict(name="open", cam=(0.22, 0.30, 1.05), at=(0.03, -0.13, -0.28), fov=50, hide=("cap", "chips", "drill", "bit", "glass"),
         pose={"door": -70.0, "wire": (-68.0, 128.0)}, amb=0.05, warm=True),
    dict(name="ledger", cam=(0.10, 0.20, 0.25), at=(0.03, -0.10, -0.26), fov=50, hide=("cap", "chips", "drill", "bit", "glass"),
         pose={"door": -95.0}, amb=0.05, warm=True),
    dict(name="side", cam=(1.25, 0.55, 1.35), at=(0.05, -0.05, -0.1), fov=50, hide=("cap", "chips", "glass"),
         pose={"door": -35.0}, amb=0.25),
]


def rot_about(pivot, axis, deg):
    p = Vector(pivot)
    return Matrix.Translation(p) @ Matrix.Rotation(math.radians(deg), 4, Vector(axis)) @ Matrix.Translation(-p)


def preview(model_dir, out_dir, only=None, out_file=None):
    """model_dir 의 safe_main.sds/png 를 읽어 구도마다 art/preview/safe3d_<이름>.png 로 렌더.
    out_file 을 주면 고른 구도(기본 front,drill,pick,open 2×2 격자)를 한 장의 PNG 로 저장."""
    m = sds_info.read_sds(os.path.join(model_dir, "safe_main.sds"))
    bpy.ops.wm.read_factory_settings(use_empty=True)
    sc = bpy.context.scene
    coll = sc.collection
    img = bpy.data.images.load(os.path.join(model_dir, "safe_main.png"))
    mpath = os.path.join(model_dir, "safe_main_m.png")
    mat = bpy.data.materials.new("sds")
    mat.use_nodes = True
    nt = mat.node_tree
    b = next(n for n in nt.nodes if n.type == "BSDF_PRINCIPLED")
    out = next(n for n in nt.nodes if n.type == "OUTPUT_MATERIAL")
    tex = nt.nodes.new("ShaderNodeTexImage")
    tex.image = img
    nt.links.new(tex.outputs["Color"], b.inputs["Base Color"])
    b.inputs["Roughness"].default_value = 0.6
    if os.path.isfile(mpath):
        mimg = bpy.data.images.load(mpath)
        mimg.colorspace_settings.name = "Non-Color"
        mt = nt.nodes.new("ShaderNodeTexImage")
        mt.image = mimg
        sep = nt.nodes.new("ShaderNodeSeparateColor")
        nt.links.new(mt.outputs["Color"], sep.inputs[0])
        nt.links.new(sep.outputs[1], b.inputs["Metallic"])
        inv = nt.nodes.new("ShaderNodeMath")
        inv.operation = "SUBTRACT"
        inv.inputs[0].default_value = 1.0
        nt.links.new(sep.outputs[2], inv.inputs[1])
        nt.links.new(inv.outputs[0], b.inputs["Roughness"])
    # 뒷면은 투명하게: 감긴 방향이 틀린 면이 구멍으로 보임 (앱의 뒷면 지우기와 같음)
    geo = nt.nodes.new("ShaderNodeNewGeometry")
    tr = nt.nodes.new("ShaderNodeBsdfTransparent")
    mix = nt.nodes.new("ShaderNodeMixShader")
    nt.links.new(geo.outputs["Backfacing"], mix.inputs[0])
    nt.links.new(b.outputs["BSDF"], mix.inputs[1])
    nt.links.new(tr.outputs["BSDF"], mix.inputs[2])
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])
    pos = np.array(m["pos"], np.float32).reshape(-1, 3)
    nrm = np.array(m["nrm"], np.float32).reshape(-1, 4)[:, :3] / 127.0
    uv = np.array(m["uv"], np.float32).reshape(-1, 2) / 65535.0
    idx = np.array(m["indices"], np.int64)
    obs, info = {}, {}
    for p in m["parts"]:
        tri = idx[p["first"]:p["first"] + p["count"]].reshape(-1, 3)
        used, inv_ = np.unique(tri, return_inverse=True)
        me = bpy.data.meshes.new(p["name"])
        me.from_pydata(pos[used].tolist(), [], inv_.reshape(-1, 3).tolist())
        layer = me.uv_layers.new(name="uv")
        luv = uv[used][inv_.reshape(-1)].copy()
        luv[:, 1] = 1.0 - luv[:, 1]
        layer.data.foreach_set("uv", luv.ravel())
        for poly in me.polygons:
            poly.use_smooth = True
        me.normals_split_custom_set_from_vertices(nrm[used].tolist())
        me.materials.append(mat)
        ob = bpy.data.objects.new(p["name"], me)
        coll.objects.link(ob)
        obs[p["name"]] = [ob]
        info[p["name"]] = p
    cam = bpy.data.objects.new("cam", bpy.data.cameras.new("cam"))
    cam.data.sensor_fit = "VERTICAL"
    cam.data.sensor_height = 24.0
    cam.data.clip_start, cam.data.clip_end = 0.02, 20.0
    coll.objects.link(cam)
    sc.camera = cam
    world = bpy.data.worlds.new("w")
    world.use_nodes = True
    bg = world.node_tree.nodes["Background"]
    sc.world = world
    torch = bpy.data.objects.new("torch", bpy.data.lights.new("torch", "SPOT"))
    torch.data.color = (1.0, 0.80, 0.56)
    torch.data.spot_size, torch.data.spot_blend, torch.data.shadow_soft_size = math.radians(42), 0.8, 0.02
    coll.objects.link(torch)
    warm = bpy.data.objects.new("warm", bpy.data.lights.new("warm", "POINT"))
    warm.data.color = (1.0, 0.72, 0.40)
    warm.location = (0.0, 0.30, -0.22)
    coll.objects.link(warm)
    sc.render.engine = "CYCLES"
    dev = setup_gpu(sc)
    sc.cycles.samples = 48 if out_file else 64
    sc.cycles.use_denoising = True
    sc.render.resolution_x, sc.render.resolution_y = 800, 1280
    sc.render.resolution_percentage = 50 if (out_file and (not only or len(only) > 1)) else 75
    sc.view_settings.view_transform = "Standard"
    sc.render.image_settings.file_format = "PNG"
    sc.render.image_settings.color_mode = "RGB"
    sc.render.film_transparent = False
    if out_file:
        os.makedirs(os.path.dirname(os.path.abspath(out_file)), exist_ok=True)
        if not only:
            only = ["front", "drill", "pick", "open"]
    else:
        os.makedirs(out_dir, exist_ok=True)
    extra = []
    rendered = []
    tmp_dir = tempfile.mkdtemp(prefix="sd_pre_") if out_file and len(only) > 1 else None
    for shot in SHOTS:
        if only and shot["name"] not in only:
            continue
        for o in extra:
            bpy.data.objects.remove(o)
        extra = []
        pose = shot.get("pose", {})
        door = rot_about(info["door"]["pivot"], info["door"]["axis"], pose.get("door", 0.0))
        for name, lst in obs.items():
            p = info[name]
            ang = pose.get(name, 0.0) if name != "door" else 0.0
            angs = ang if isinstance(ang, tuple) else (ang,)
            while len(lst) + sum(1 for o in extra if o.data == lst[0].data) < len(angs):
                dup = bpy.data.objects.new(name + "_dup", lst[0].data)
                coll.objects.link(dup)
                extra.append(dup)
            group = lst + [o for o in extra if o.data == lst[0].data]
            for o, a in zip(group, angs):
                mm_ = rot_about(p["pivot"], p["axis"], a) if a else Matrix.Identity(4)
                if name in shot.get("slide", {}):
                    mm_ = Matrix.Translation(Vector(p["axis"]) * shot["slide"][name]) @ mm_
                if name == "door" or name in DOOR_KIDS:
                    mm_ = door @ mm_
                o.matrix_world = mm_
                o.hide_render = name in shot.get("hide", ())
        cam.location = shot["cam"]
        bs.aim(cam, shot["at"])
        cam.data.lens = 12.0 / math.tan(math.radians(shot["fov"]) / 2)
        flat = shot.get("flat", False)
        bg.inputs["Color"].default_value = (1, 1, 1, 1) if flat else (0.55, 0.70, 1.0, 1.0)
        bg.inputs["Strength"].default_value = 1.0 if flat else shot.get("amb", 0.05)
        c, a = Vector(shot["cam"]), Vector(shot["at"])
        lo_ = min(0.10, (c - a).length * 0.16)
        torch.location = c + Vector((-lo_, lo_, 0.0))
        bs.aim(torch, a)
        torch.data.energy = 0.0 if flat else 26.0 * max(0.15, (c - a).length) ** 2
        warm.data.energy = 6.0 if shot.get("warm") else 0.0
        if out_file and len(only) == 1:
            dst = out_file
        elif tmp_dir:
            dst = os.path.join(tmp_dir, "safe3d_%s.png" % shot["name"])
        else:
            dst = os.path.join(out_dir, "safe3d_%s.png" % shot["name"])
        sc.render.filepath = dst
        bpy.ops.render.render(write_still=True)
        rendered.append(dst)
        log("미리보기 %s (%s)" % (dst, dev))
    if tmp_dir and rendered:
        tiles = []
        for pth in rendered:
            im = bpy.data.images.load(pth)
            w, h = im.size
            arr = np.empty(w * h * 4, np.float32)
            im.pixels.foreach_get(arr)
            bpy.data.images.remove(im)
            tiles.append((np.clip(arr.reshape(h, w, 4)[::-1, :, :3] * 255.0 + 0.5, 0, 255)).astype(np.uint8))
            os.remove(pth)
        os.rmdir(tmp_dir)
        cols = 2 if len(tiles) > 1 else 1
        rows = (len(tiles) + cols - 1) // cols
        th, tw = tiles[0].shape[:2]
        gap = 4
        canvas = np.full((rows * th + (rows - 1) * gap, cols * tw + (cols - 1) * gap, 3), 18, np.uint8)
        for i, tile in enumerate(tiles):
            r, c_ = divmod(i, cols)
            y0, x0 = r * (th + gap), c_ * (tw + gap)
            canvas[y0:y0 + th, x0:x0 + tw] = tile
        write_png_rgb(out_file, canvas)
        log("미리보기 합본 %s (%d×%d)" % (out_file, canvas.shape[1], canvas.shape[0]))


# ---------------------------------------------------------------- main

def main():
    global C, USE_CPU
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    fast = "--fast" in argv
    USE_CPU = "--cpu" in argv
    out_dir = os.path.join(REPO, "art", "model")
    pre_dir = os.path.join(REPO, "art", "preview")
    if "--out" in argv:
        out_dir = pre_dir = os.path.abspath(argv[argv.index("--out") + 1])
    only = argv[argv.index("--shots") + 1].split(",") if "--shots" in argv else None
    pre_out = os.path.abspath(argv[argv.index("--preview-out") + 1]) if "--preview-out" in argv else None
    os.makedirs(out_dir, exist_ok=True)
    if "--preview" in argv:
        preview(out_dir, pre_dir, only, pre_out)
        return
    bpy.ops.wm.read_factory_settings(use_empty=True)
    sc = bpy.context.scene
    sc.name = "safe3d"
    C = bpy.data.collections.new("safe3d")
    sc.collection.children.link(C)
    patch_build_safe()
    M = materials()
    build_body(M)
    ys = build_interior(M)
    build_door(M)
    build_dial(M)
    build_hole(M)
    build_chips(M)
    build_drill(M)
    build_docs(M, ys)
    g, charts = pack_atlas()
    obs = join_groups()
    table = part_table(ys)
    for name in NAMES:
        tris = 0
        for gname in table[name][0]:
            obs[gname].data.calc_loop_triangles()
            tris += len(obs[gname].data.loop_triangles)
        log("  %-9s 삼각형 %5d" % (name, tris))
    if "--no-bake" not in argv:
        bake_atlas(obs, out_dir, fast)
    sds = os.path.join(out_dir, "safe_main.sds")
    export_sds(obs, table, sds)
    if "--out" not in argv:
        blend = os.path.join(REPO, "art", "blender", "safe3d.blend")
        bpy.context.preferences.filepaths.save_version = 0
        bpy.ops.wm.save_as_mainfile(filepath=blend, compress=True)
        log("%s 저장" % blend)
    if "--no-preview" not in argv:
        preview(out_dir, pre_dir, only, pre_out)


if __name__ == "__main__":
    main()
