"""금고 화면 장면을 코드로 만들어 .blend 로 저장합니다 (interface-contract §3.1).

    blender -b --factory-startup -P art/blender/scripts/build_safe.py -- small
        → art/blender/safe_small.blend  (장면 safe_small_bg, safe_small_open, safe_dial_knob)
    blender -b --factory-startup -P art/blender/scripts/build_safe.py -- main
        → art/blender/safe_main.blend   (장면 safe_main_bg, safe_main_open)
    그다음 렌더 (장면 이름 = 그림 이름):
    py tools/render.py still art/blender/safe_small.blend safe_small_bg
    py tools/render.py still art/blender/safe_small.blend safe_small_open
    py tools/render.py still art/blender/safe_small.blend safe_dial_knob
    py tools/render.py still art/blender/safe_main.blend safe_main_bg
    py tools/render.py still art/blender/safe_main.blend safe_main_open

단위: 배경 장면에서 1m = 1000px (1px = 1mm). 다이얼 중심이 월드 원점이고 화면 픽셀 (400, 620).
금고 문은 xy 평면, 카메라 쪽(+z)을 봅니다. 화면 위쪽 = +y.

다이얼 손잡이(safe_dial_knob):
- 512×512 캔버스를 손잡이 원이 거의 꽉 채웁니다 (지름 504px, 가장자리 4px 여유). 앱은 이 그림을 지름 400px 로 줄여 그립니다.
- 숫자 n 은 12시에서 **시계 방향 n×3.6°** 자리. 값 n 을 위쪽 고정 눈금에 맞추려면 그림을 **반시계 방향 n×3.6°** 돌립니다.
- 빛은 정면에서 고르게 줍니다. 그림을 돌려도 하이라이트 방향이 어색하지 않게 하려는 것입니다.
배경(safe_small_bg, safe_main_bg):
- 손잡이는 그리지 않고, 손잡이 모양의 보이지 않는 물체가 그림자만 드리웁니다 (둥글어서 돌려도 그림자가 같음).
- 메인 금고는 같은 구도(다이얼 (400, 620), 링 안쪽 반지름 207px)에 더 두꺼운 문, 테두리, 큰 경첩, 리벳, 바퀴 손잡이.
열린 금고(safe_*_open):
- 문이 왼쪽 경첩으로 약 70° 열리고 안이 보입니다. 카메라는 원근이고 살짝 위에서 내려다봅니다 (닫힌 그림과 구도가 다름).
- 작은 금고 선반에는 청진기, 메인 금고 선반에는 노트와 밀랍 봉인 편지 봉투. 글씨는 없습니다.
"""

import math
import os
import sys

import bmesh
import bpy
from mathutils import Matrix, Vector

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", "..", ".."))

PX = 0.001                      # 배경 장면 1px (m)
SCREEN_W, SCREEN_H = 800, 1280
DIAL_PX = (400, 620)            # 다이얼 중심 (contract §3.1)
KNOB_R = 200 * PX               # 손잡이 반지름 (지름 400px)
KNOB_CANVAS, KNOB_DRAWN = 512, 504

VARIANTS = {
    # door: 문 사각형 (픽셀: 왼쪽, 위, 오른쪽, 아래), ring_*: 다이얼 링 반지름(px), door_z: 문 앞판 두께(m)
    # 열린 장면: depth 금고 안 깊이, door_back 문 뒤쪽 두께, shelf_y 선반 윗면(닫힌 화면 기준 px), latches 잠금 막대 수
    "small": dict(door=(52, 64, 790, 1216), ring_in=207, ring_out=238,
                  paint=(0.035, 0.075, 0.048), handle_y=620, bolts=True, door_z=0.03, heavy=False,
                  depth=0.40, door_back=0.07, shelf_y=790, latches=3, item="stethoscope", cam_x=0.0, lens=42.0),
    "main": dict(door=(84, 86, 772, 1196), ring_in=207, ring_out=252,
                 paint=(0.016, 0.036, 0.038), handle_y=None, bolts=False, door_z=0.045, heavy=True,
                 depth=0.46, door_back=0.12, shelf_y=730, latches=5, item="documents", cam_x=0.14, lens=50.0),
}


def px_to_world(px, py):
    return ((px - DIAL_PX[0]) * PX, (DIAL_PX[1] - py) * PX)


# ---------------------------------------------------------------- 재질

def principled(name, color, rough=0.5, metal=0.0, noise=None, bump=None):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    nt = m.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = color + (1.0,)
    bsdf.inputs["Roughness"].default_value = rough
    bsdf.inputs["Metallic"].default_value = metal
    if noise or bump:
        tc = nt.nodes.new("ShaderNodeTexCoord")
        nz = nt.nodes.new("ShaderNodeTexNoise")
        nz.inputs["Scale"].default_value = noise[0] if noise else 40.0
        nz.inputs["Detail"].default_value = 8.0
        nt.links.new(tc.outputs["Object"], nz.inputs["Vector"])
        if noise:
            # 칠 얼룩: 원래 색에서 ±noise[1] 만큼 밝기 변화
            mix = nt.nodes.new("ShaderNodeMix")
            mix.data_type = "RGBA"
            mix.inputs["A"].default_value = tuple(c * (1 - noise[1]) for c in color) + (1.0,)
            mix.inputs["B"].default_value = tuple(min(1.0, c * (1 + noise[1])) for c in color) + (1.0,)
            nt.links.new(nz.outputs["Fac"], mix.inputs["Factor"])
            nt.links.new(mix.outputs["Result"], bsdf.inputs["Base Color"])
            rr = nt.nodes.new("ShaderNodeMapRange")
            rr.inputs["To Min"].default_value = rough - 0.08
            rr.inputs["To Max"].default_value = rough + 0.08
            nt.links.new(nz.outputs["Fac"], rr.inputs["Value"])
            nt.links.new(rr.outputs["Result"], bsdf.inputs["Roughness"])
        if bump:
            nz2 = nt.nodes.new("ShaderNodeTexNoise")
            nz2.inputs["Scale"].default_value = bump[0]
            nz2.inputs["Detail"].default_value = 10.0
            nt.links.new(tc.outputs["Object"], nz2.inputs["Vector"])
            b = nt.nodes.new("ShaderNodeBump")
            b.inputs["Strength"].default_value = bump[1]
            b.inputs["Distance"].default_value = 0.0005
            nt.links.new(nz2.outputs["Fac"], b.inputs["Height"])
            nt.links.new(b.outputs["Normal"], bsdf.inputs["Normal"])
    return m


def materials(v):
    return dict(
        paint=principled("paint", v["paint"], rough=0.62, noise=(6.0, 0.18), bump=(90.0, 0.08)),
        body=principled("body", tuple(c * 0.55 for c in v["paint"]), rough=0.7, noise=(5.0, 0.15)),
        gap=principled("gap", (0.004, 0.005, 0.004), rough=0.9),
        brass=principled("brass", (0.62, 0.44, 0.20), rough=0.42, metal=1.0, noise=(30.0, 0.10), bump=(220.0, 0.05)),
        brass_dark=principled("brass_dark", (0.42, 0.29, 0.13), rough=0.5, metal=1.0, noise=(30.0, 0.10)),
        engrave=principled("engrave", (0.018, 0.013, 0.008), rough=0.7),
        steel=principled("steel", (0.42, 0.42, 0.40), rough=0.38, metal=1.0, noise=(20.0, 0.12)),
        recess=principled("recess", (0.008, 0.008, 0.007), rough=0.9),
        steel_dark=principled("steel_dark", (0.16, 0.16, 0.155), rough=0.45, metal=1.0, noise=(20.0, 0.15)),
        chrome=principled("chrome", (0.78, 0.77, 0.75), rough=0.16, metal=1.0),
        interior=principled("interior", (0.10, 0.097, 0.090), rough=0.45, metal=0.6, noise=(7.0, 0.25),
                            bump=(160.0, 0.04)),
        rubber=principled("rubber", (0.022, 0.021, 0.020), rough=0.42),
        leather=principled("leather", (0.19, 0.075, 0.030), rough=0.55, noise=(14.0, 0.25), bump=(320.0, 0.15)),
        pages=principled("pages", (0.70, 0.64, 0.52), rough=0.9),
        paper=principled("paper", (0.68, 0.60, 0.47), rough=0.85, noise=(9.0, 0.10)),
        paper_flap=principled("paper_flap", (0.60, 0.52, 0.40), rough=0.85, noise=(9.0, 0.10)),
        wax=principled("wax", (0.34, 0.020, 0.016), rough=0.30, noise=(25.0, 0.20)),
        wax_dark=principled("wax_dark", (0.16, 0.008, 0.006), rough=0.4),
    )


# ---------------------------------------------------------------- 메시 도우미

def link(ob, coll):
    for c in list(ob.users_collection):
        c.objects.unlink(ob)
    coll.objects.link(ob)
    return ob


def mesh_object(name, verts, faces, coll, mat=None, smooth=False, bevel=0.0, segs=3):
    me = bpy.data.meshes.new(name)
    me.from_pydata(verts, [], faces)
    me.update()
    ob = bpy.data.objects.new(name, me)
    coll.objects.link(ob)
    if mat:
        me.materials.append(mat)
    if smooth:
        for p in me.polygons:
            p.use_smooth = True
    if bevel > 0:
        md = ob.modifiers.new("bevel", "BEVEL")
        md.width = bevel
        md.segments = segs
        md.limit_method = "ANGLE"
        md.harden_normals = True
        for p in me.polygons:
            p.use_smooth = True
    return ob


def prism(name, outline, z0, z1, coll, mat=None, bevel=0.0, segs=3):
    """2D 다각형(반시계)을 z0~z1 로 세운 기둥."""
    n = len(outline)
    verts = [(x, y, z0) for x, y in outline] + [(x, y, z1) for x, y in outline]
    faces = [list(range(n - 1, -1, -1)), list(range(n, 2 * n))]
    faces += [[i, (i + 1) % n, n + (i + 1) % n, n + i] for i in range(n)]
    return mesh_object(name, verts, faces, coll, mat, bevel=bevel, segs=segs)


def ccw(pts):
    """다각형을 반시계 방향으로 (윗면 법선이 +z)."""
    area = sum(pts[i][0] * pts[(i + 1) % len(pts)][1] - pts[(i + 1) % len(pts)][0] * pts[i][1]
               for i in range(len(pts)))
    return pts if area > 0 else pts[::-1]


def circle(r, n, cx=0.0, cy=0.0, wobble=None):
    pts = []
    for i in range(n):
        a = 2 * math.pi * i / n
        rr = r + (wobble(a) if wobble else 0.0)
        pts.append((cx + rr * math.cos(a), cy + rr * math.sin(a)))
    return pts


def annulus(name, r_in, r_out, z0, z1, coll, mat=None, n=256, bevel=0.0):
    verts, faces = [], []
    for z in (z0, z1):
        for r in (r_in, r_out):
            verts += [(r * math.cos(2 * math.pi * i / n), r * math.sin(2 * math.pi * i / n), z) for i in range(n)]
    bi, bo, ti, to = 0, n, 2 * n, 3 * n
    for i in range(n):
        j = (i + 1) % n
        faces.append([ti + i, to + i, to + j, ti + j])      # 윗면
        faces.append([bi + j, bo + j, bo + i, bi + i])      # 아랫면
        faces.append([bo + i, bo + j, to + j, to + i])      # 바깥 옆
        faces.append([bi + j, bi + i, ti + i, ti + j])      # 안쪽 옆
    return mesh_object(name, verts, faces, coll, mat, bevel=bevel)


def rect_px(l, t, r, b):
    (x0, y1), (x1, y0) = px_to_world(l, t), px_to_world(r, b)
    return [(x0, y0), (x1, y0), (x1, y1), (x0, y1)]


def text(name, body, size, coll, mat, x, y, z, rot):
    cu = bpy.data.curves.new(name, "FONT")
    cu.body = body
    cu.size = size
    cu.align_x = "CENTER"
    cu.align_y = "CENTER"
    cu.extrude = 0.0003
    ob = bpy.data.objects.new(name, cu)
    ob.location = (x, y, z)
    ob.rotation_euler = (0, 0, rot)
    cu.materials.append(mat)
    coll.objects.link(ob)
    return ob


# ---------------------------------------------------------------- 다이얼 손잡이 (돌아가는 부분)

DIAL_TOP = 0.014       # 숫자판 윗면 높이 (문 표면 기준 위로)


def build_knob(coll, M, z_base):
    """숫자판 + 손잡이. 반지름 KNOB_R. z_base 는 놓일 높이."""
    zt = z_base + DIAL_TOP
    # 숫자판: 가장자리가 살짝 둥근 원판
    prism("dial_face", circle(KNOB_R, 256), z_base, zt, coll, M["brass"], bevel=0.0035, segs=4)
    # 눈금 100개: 10마다 길게, 5마다 중간
    for n in range(100):
        a = math.radians(n * 3.6)
        ln = 0.030 if n % 10 == 0 else (0.022 if n % 5 == 0 else 0.014)
        wd = 0.0042 if n % 10 == 0 else 0.0030
        r1 = KNOB_R - 0.010
        r0 = r1 - ln
        ux, uy = math.sin(a), math.cos(a)           # 바깥쪽
        vx, vy = math.cos(a), -math.sin(a)          # 옆쪽
        hw = wd / 2
        pts = [(ux * r0 - vx * hw, uy * r0 - vy * hw), (ux * r0 + vx * hw, uy * r0 + vy * hw),
               (ux * r1 + vx * hw, uy * r1 + vy * hw), (ux * r1 - vx * hw, uy * r1 - vy * hw)]
        prism("tick_%02d" % n, ccw(pts), zt - 0.0002, zt + 0.0004, coll, M["engrave"])
    # 숫자 0~90: 윗부분이 바깥을 향하게
    for n in range(0, 100, 10):
        a = math.radians(n * 3.6)
        r = KNOB_R - 0.010 - 0.030 - 0.026
        text("num_%02d" % n, str(n), 0.034, coll, M["engrave"],
             math.sin(a) * r, math.cos(a) * r, zt + 0.0002, -a)
    # 손잡이: 가장자리에 홈 24개
    grip = circle(0.088, 240, wobble=lambda a: 0.0045 * max(0.0, math.cos(24 * a)) ** 0.6)
    prism("grip", grip, zt, zt + 0.045, coll, M["brass"], bevel=0.006, segs=5)
    prism("grip_cap", circle(0.066, 200), zt + 0.045, zt + 0.049, coll, M["brass_dark"], bevel=0.0025, segs=3)


# ---------------------------------------------------------------- 배경 장면

def box(name, x0, y0, z0, x1, y1, z1, coll, mat=None, bevel=0.0, segs=3):
    return prism(name, [(x0, y0), (x1, y0), (x1, y1), (x0, y1)], z0, z1, coll, mat, bevel=bevel, segs=segs)


def dome(name, cx, cy, z, r, coll, mat):
    """리벳·볼트 머리: 가장자리를 둥글게 깎은 낮은 원기둥."""
    return prism(name, circle(r, 40, cx, cy), z, z + r * 0.6, coll, mat, bevel=r * 0.55, segs=4)


def cyl_y(name, r, h, loc, coll, mat, bevel=0.0, n=48):
    """세로(y축) 원기둥, 가운데가 loc."""
    ob = prism(name, circle(r, n), -h / 2, h / 2, coll, mat, bevel=bevel)
    ob.rotation_euler = (math.pi / 2, 0, 0)
    ob.location = loc
    return ob


def bar(name, cx, cy, a, r0, r1, w, z0, z1, coll, mat, bevel=0.0):
    """(cx, cy) 에서 각도 a 방향으로 r0~r1 까지 뻗은 폭 w 막대."""
    ux, uy = math.cos(a), math.sin(a)
    vx, vy = -uy * w / 2, ux * w / 2
    pts = [(cx + ux * r0 - vx, cy + uy * r0 - vy), (cx + ux * r1 - vx, cy + uy * r1 - vy),
           (cx + ux * r1 + vx, cy + uy * r1 + vy), (cx + ux * r0 + vx, cy + uy * r0 + vy)]
    return prism(name, ccw(pts), z0, z1, coll, mat, bevel=bevel)


def torus(name, R, r, coll, mat, cx=0.0, cy=0.0, z=0.0, n=128, m=20):
    verts, faces = [], []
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
    return mesh_object(name, verts, faces, coll, mat, smooth=True)


def sphere(name, r, loc, coll, mat, scale=(1.0, 1.0, 1.0)):
    me = bpy.data.meshes.new(name)
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=32, v_segments=16, radius=r)
    bm.to_mesh(me)
    bm.free()
    for p in me.polygons:
        p.use_smooth = True
    me.materials.append(mat)
    ob = bpy.data.objects.new(name, me)
    ob.location, ob.scale = loc, scale
    coll.objects.link(ob)
    return ob


def tube(name, pts, r, coll, mat, res=4):
    """점들을 부드럽게 잇는 관 (베지어 곡선 + 두께)."""
    cu = bpy.data.curves.new(name, "CURVE")
    cu.dimensions = "3D"
    cu.bevel_depth = r
    cu.bevel_resolution = res
    cu.use_fill_caps = True
    cu.resolution_u = 16
    sp = cu.splines.new("BEZIER")
    sp.bezier_points.add(len(pts) - 1)
    for bp, p in zip(sp.bezier_points, pts):
        bp.co = p
        bp.handle_left_type = bp.handle_right_type = "AUTO"
    cu.materials.append(mat)
    ob = bpy.data.objects.new(name, cu)
    coll.objects.link(ob)
    return ob


def outline_quads(name, outer, inner, z, coll, mat):
    """사각 테두리 띠 (홈 표시용)."""
    verts = [(x, y, z) for x, y in outer + inner]
    faces = [[0, 1, 5, 4], [1, 2, 6, 5], [2, 3, 7, 6], [3, 0, 4, 7]]
    return mesh_object(name, verts, faces, coll, mat)


def build_door_face(coll, v, M):
    """문 앞판과 그 위에 붙은 것들 (닫힌 위치, 월드 좌표). 다이얼 손잡이는 넣지 않습니다."""
    z = v["door_z"]
    l, t, r, b = v["door"]
    prism("door", rect_px(l, t, r, b), 0.0, z, coll, M["paint"], bevel=0.006, segs=4)
    # 문 안쪽 테두리 홈 (장식 최소: 한 줄)
    inset = 34
    outline_quads("door_groove", rect_px(l + inset, t + inset, r - inset, b - inset),
                  rect_px(l + inset + 4, t + inset + 4, r - inset - 4, b - inset - 4), z + 0.0002, coll, M["gap"])
    # 다이얼 링 (고정)과 안쪽 홈
    annulus("ring", v["ring_in"] * PX, v["ring_out"] * PX, z - 0.002, z + 0.016, coll, M["brass"], bevel=0.004)
    annulus("ring_base", v["ring_out"] * PX, (v["ring_out"] + 10) * PX, z - 0.002, z + 0.004, coll,
            M["brass_dark"], bevel=0.002)
    prism("recess", circle(v["ring_in"] * PX + 0.001, 128), z - 0.012, z - 0.006, coll, M["recess"])
    # 위쪽 고정 눈금: 링 위의 작은 역삼각형
    ry = (v["ring_in"] + v["ring_out"]) / 2 * PX
    tri = ccw([(-0.010, ry + 0.008), (0.0, ry - 0.010), (0.010, ry + 0.008)])
    prism("index_mark", tri, z + 0.0155, z + 0.0170, coll, M["engrave"])
    # 문 손잡이 (오른쪽 레버)
    if v["handle_y"]:
        hx, hy = px_to_world(742, v["handle_y"])
        prism("handle_base", circle(0.040, 96, hx, hy), z, z + 0.010, coll, M["steel"], bevel=0.003)
        prism("handle_hub", circle(0.024, 64, hx, hy), z + 0.010, z + 0.040, coll, M["steel"], bevel=0.004)
        lx0, _ = px_to_world(672, 0)
        prism("handle_lever", [(lx0, hy - 0.013), (hx, hy - 0.013), (hx, hy + 0.013), (lx0, hy + 0.013)],
              z + 0.024, z + 0.040, coll, M["steel"], bevel=0.005, segs=4)
    # 볼트 4개
    if v["bolts"]:
        for bx, by in ((l + 18, t + 18), (r - 18, t + 18), (l + 18, b - 18), (r - 18, b - 18)):
            cx, cy = px_to_world(bx, by)
            prism("bolt", circle(0.008, 48, cx, cy), z, z + 0.004, coll, M["steel"], bevel=0.0035, segs=4)
    if v["heavy"]:
        heavy_door(coll, v, M)


def rivet_line(name, p0, p1, step, z, r, coll, mat):
    """픽셀 p0~p1 사이에 step(px) 간격으로 리벳."""
    n = max(1, int(round(math.hypot(p1[0] - p0[0], p1[1] - p0[1]) / step)))
    for i in range(n + 1):
        cx, cy = px_to_world(p0[0] + (p1[0] - p0[0]) * i / n, p0[1] + (p1[1] - p0[1]) * i / n)
        dome(name, cx, cy, z, r, coll, mat)


def heavy_door(coll, v, M):
    """메인 금고 문: 글씨 없는 이름판, 바퀴 손잡이, 가장자리 리벳, 경첩 날개."""
    z = v["door_z"]
    l, t, r, b = v["door"]
    # 이름판
    pl, pt, pr, pb = 270, 196, 530, 262
    prism("plate", rect_px(pl, pt, pr, pb), z, z + 0.004, coll, M["brass"], bevel=0.0018)
    outline_quads("plate_line", rect_px(pl + 9, pt + 9, pr - 9, pb - 9), rect_px(pl + 12, pt + 12, pr - 12, pb - 12),
                  z + 0.0042, coll, M["engrave"])
    for sx in (pl + 22, pr - 22):
        cx, cy = px_to_world(sx, (pt + pb) / 2)
        dome("plate_screw", cx, cy, z + 0.004, 0.0045, coll, M["steel"])
    # 바퀴 손잡이 (다이얼 아래)
    wx, wy = px_to_world(400, 1040)
    prism("wheel_base", circle(0.044, 96, wx, wy), z, z + 0.010, coll, M["steel"], bevel=0.003)
    prism("wheel_hub", circle(0.027, 64, wx, wy), z + 0.010, z + 0.056, coll, M["steel"], bevel=0.006)
    torus("wheel_rim", 0.094, 0.0085, coll, M["steel"], wx, wy, z + 0.044)
    for k in range(4):
        a = math.radians(45 + 90 * k)
        bar("wheel_spoke", wx, wy, a, 0.015, 0.122, 0.013, z + 0.038, z + 0.050, coll, M["steel"], bevel=0.004)
        sphere("wheel_grip", 0.0135, (wx + 0.128 * math.cos(a), wy + 0.128 * math.sin(a), z + 0.044), coll,
               M["brass_dark"], scale=(1.0, 1.0, 0.9))
    # 가장자리 리벳
    i = 22
    for p0, p1 in (((l + i, t + i), (r - i, t + i)), ((l + i, b - i), (r - i, b - i)),
                   ((l + i, t + i + 62), (l + i, b - i - 62)), ((r - i, t + i + 62), (r - i, b - i - 62))):
        rivet_line("door_rivet", p0, p1, 62, z, 0.0055, coll, M["steel"])
    # 경첩 날개 (문 쪽)
    for hy in HINGE_Y:
        hx0, hy0 = px_to_world(HINGE_PX + 10, hy - 70)
        hx1, hy1 = px_to_world(l + 46, hy + 70)
        box("hinge_leaf", hx0, hy1, z, hx1, hy0, z + 0.004, coll, M["steel_dark"], bevel=0.0015)
        for sy in (hy - 40, hy + 40):
            cx, cy = px_to_world(l + 28, sy)
            dome("hinge_screw", cx, cy, z + 0.004, 0.0042, coll, M["steel"])


HINGE_PX, HINGE_Y = 56, (300, 980)     # 메인 금고 경첩 축 x(px)와 가운데 y(px)
FRAME_W = 52                            # 메인 금고 문 둘레 테두리 폭(px)


def heavy_frame(coll, v, M, hole=None):
    """메인 금고 몸체 쪽: 문 둘레 두꺼운 테두리와 리벳, 경첩 통. hole 이 있으면 그 사각형(px)은 비움."""
    l, t, r, b = v["door"]
    g = 6
    ol, ot, orr, ob_ = l - g - FRAME_W, t - g - FRAME_W, r + g + FRAME_W, b + g + FRAME_W
    for i, rc in enumerate(((ol, ot, orr, t - g), (ol, b + g, orr, ob_), (ol, t - g, l - g, b + g),
                            (r + g, t - g, orr, b + g))):
        prism("frame_%d" % i, rect_px(*rc), -0.001, 0.018, coll, M["body"], bevel=0.004)
    m = FRAME_W / 2 + g
    rivet_line("frame_rivet", (l - m, t - m), (r + m, t - m), 70, 0.018, 0.006, coll, M["steel"])
    rivet_line("frame_rivet", (l - m, b + m), (r + m, b + m), 70, 0.018, 0.006, coll, M["steel"])
    rivet_line("frame_rivet", (r + m, t - m + 70), (r + m, b + m - 70), 70, 0.018, 0.006, coll, M["steel"])
    # 경첩 통: 마디 3개 + 위아래 꼭지
    hx, _ = px_to_world(HINGE_PX, 0)
    for hy in HINGE_Y:
        _, cy = px_to_world(0, hy)
        for k in (-1, 0, 1):
            cyl_y("hinge_knuckle", 0.021, 0.050, (hx, cy + k * 0.053, HINGE_Z), coll, M["steel_dark"], bevel=0.003)
        for k in (-1, 1):
            cyl_y("hinge_cap", 0.012, 0.016, (hx, cy + k * 0.087, HINGE_Z), coll, M["steel"], bevel=0.004)
        x0, _ = px_to_world(HINGE_PX - 28, 0)
        _, y0 = px_to_world(0, hy + 70)
        _, y1 = px_to_world(0, hy - 70)
        box("hinge_leaf_frame", x0, y0, 0.018, hx, y1, 0.022, coll, M["steel_dark"], bevel=0.0015)


HINGE_Z = 0.030


def build_bg(scene, v, M):
    coll = bpy.data.collections.new("safe_body")
    scene.collection.children.link(coll)
    # 금고 몸체 (화면 밖까지)
    prism("body", rect_px(-100, -100, 900, 1380), -0.02, 0.0, coll, M["body"])
    # 문틈과 문
    l, t, r, b = v["door"]
    prism("door_gap", rect_px(l - 6, t - 6, r + 6, b + 6), -0.001, 0.0005, coll, M["gap"])
    if v["heavy"]:
        heavy_frame(coll, v, M)
    build_door_face(coll, v, M)
    # 손잡이 그림자 대역 (카메라에는 안 보임)
    z = v["door_z"]
    shadow = bpy.data.collections.new("knob_shadow_proxy")
    scene.collection.children.link(shadow)
    prism("proxy_face", circle(KNOB_R, 128), z + 0.002, z + 0.002 + DIAL_TOP, shadow, M["brass"])
    prism("proxy_grip", circle(0.090, 96), z + DIAL_TOP, z + DIAL_TOP + 0.049, shadow, M["brass"])
    for ob in shadow.objects:
        ob.visible_camera = False

    # 빛: 왼쪽 위 열쇠 빛 + 약한 채움 빛 + 어두운 주변광
    key = bpy.data.objects.new("key", bpy.data.lights.new("key", "AREA"))
    key.data.shape = "DISK"
    key.data.size = 0.9
    key.data.energy = 55.0
    key.data.color = (1.0, 0.93, 0.82)
    key.location = (-0.55, 0.85, 1.25)
    key.rotation_euler = (math.radians(-33), math.radians(-22), 0)
    scene.collection.objects.link(key)
    fill = bpy.data.objects.new("fill", bpy.data.lights.new("fill", "AREA"))
    fill.data.size = 1.5
    fill.data.energy = 8.0
    fill.data.color = (0.85, 0.92, 1.0)
    fill.location = (0.8, -0.6, 1.4)
    fill.rotation_euler = (math.radians(25), math.radians(30), 0)
    scene.collection.objects.link(fill)
    set_world(scene, 0.02)

    # 카메라: 정면 정사영, 다이얼 중심 = 픽셀 (400, 620)
    cam = bpy.data.objects.new("cam_bg", bpy.data.cameras.new("cam_bg"))
    cam.data.type = "ORTHO"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.ortho_scale = SCREEN_H * PX
    cx, cy = px_to_world(SCREEN_W / 2, SCREEN_H / 2)
    cam.location = (cx, cy, 2.0)
    cam.data.clip_end = 10.0
    scene.collection.objects.link(cam)
    scene.camera = cam
    scene.render.resolution_x, scene.render.resolution_y = SCREEN_W, SCREEN_H


# ---------------------------------------------------------------- 열린 금고 장면

OPEN_DEG = 70           # 문 열린 각도
LIP = 28                # 문이 구멍보다 사방으로 큰 폭(px)


def aim(ob, target, up=(0.0, 1.0, 0.0)):
    """ob 의 -Z 가 target 을, +Y 가 화면 위(up, 이 장면에서는 월드 +y)를 향하게."""
    f = (Vector(target) - ob.location).normalized()
    rt = f.cross(Vector(up)).normalized()
    u = rt.cross(f)
    ob.rotation_euler = Matrix((rt, u, -f)).transposed().to_euler()


def parent_keep(ob, parent, parent_loc):
    """parent 가 parent_loc 에 있고 회전이 없을 때, ob 의 지금 월드 위치를 그대로 두고 자식으로."""
    ob.parent = parent
    ob.matrix_parent_inverse = Matrix.Translation(parent_loc).inverted()


def build_open(scene, v, M):
    l, t, r, b = v["door"]
    D, zd = v["depth"], v["door_z"]
    body = bpy.data.collections.new("safe_open_body")
    scene.collection.children.link(body)
    # 금고 앞면 (가운데 구멍, 구멍 가장자리는 안쪽 벽이 보이게 1px 넓게)
    ol, ot, orr, obt = l + LIP, t + LIP, r - LIP, b - LIP
    X0, Y0, X1, Y1 = -800, -800, 1600, 2400
    for i, rc in enumerate(((X0, Y0, X1, ot - 1), (X0, obt + 1, X1, Y1), (X0, ot - 1, ol - 1, obt + 1),
                            (orr + 1, ot - 1, X1, obt + 1))):
        prism("front_%d" % i, rect_px(*rc), -0.02, 0.0, body, M["body"])
    if v["heavy"]:
        heavy_frame(body, v, M)
        hinge_px, hinge_z = HINGE_PX, HINGE_Z
    else:
        hinge_px, hinge_z = l - 8, zd * 0.5
        hx, _ = px_to_world(hinge_px, 0)
        for hy in (t + 170, b - 170):
            _, cy = px_to_world(0, hy)
            cyl_y("hinge", 0.011, 0.15, (hx, cy, hinge_z), body, M["steel_dark"], bevel=0.003)
    # 안쪽 상자
    x0, y1 = px_to_world(ol, ot)
    x1, y0 = px_to_world(orr, obt)
    T = 0.03
    box("in_back", x0 - T, y0 - T, -D - T, x1 + T, y1 + T, -D, body, M["interior"])
    box("in_left", x0 - T, y0, -D, x0, y1, -0.0005, body, M["interior"])
    box("in_right", x1, y0, -D, x1 + T, y1, -0.0005, body, M["interior"])
    box("in_top", x0 - T, y1, -D, x1 + T, y1 + T, -0.0005, body, M["interior"])
    box("in_bottom", x0 - T, y0 - T, -D, x1 + T, y0, -0.0005, body, M["interior"])
    _, ys = px_to_world(0, v["shelf_y"])
    box("shelf", x0, ys - 0.016, -D, x1, ys, -0.03, body, M["interior"], bevel=0.003)
    if v["heavy"]:
        # 선반 아래 서랍 두 칸
        dh = 0.17
        mid = (x0 + x1) / 2
        for i, (a0, a1) in enumerate(((x0 + 0.012, mid - 0.006), (mid + 0.006, x1 - 0.012))):
            box("drawer_%d" % i, a0, y0 + 0.010, -D, a1, y0 + 0.010 + dh, -0.07, body, M["paint"], bevel=0.004)
            pc = (a0 + a1) / 2
            box("drawer_pull_%d" % i, pc - 0.035, y0 + 0.010 + dh * 0.55, -0.07, pc + 0.035, y0 + 0.010 + dh * 0.55 + 0.012,
                -0.055, body, M["brass"], bevel=0.004)
        box("drawer_case", x0, y0 + 0.010 + dh, -D, x1, y0 + 0.024 + dh, -0.06, body, M["interior"], bevel=0.003)

    # 문: 닫힌 위치에서 만든 뒤 경첩 축으로 돌림
    door = bpy.data.collections.new("safe_open_door")
    scene.collection.children.link(door)
    build_door_face(door, v, M)
    build_knob(door, M, zd + 0.002)
    pl = LIP + 5
    bx0, by1 = px_to_world(l + pl, t + pl)
    bx1, by0 = px_to_world(r - pl, b - pl)
    box("door_back", bx0, by0, -v["door_back"], bx1, by1, 0.0, door, M["body"], bevel=0.005)
    box("door_back_plate", bx0 + 0.03, by0 + 0.03, -v["door_back"] - 0.004, bx1 - 0.03, by1 - 0.03,
        -v["door_back"], door, M["steel_dark"], bevel=0.002)
    n = v["latches"]
    for i in range(n):
        yy = by0 + 0.07 + (by1 - by0 - 0.14) * i / (n - 1)
        lat = prism("latch", circle(0.014, 40), 0.0, 0.065, door, M["chrome"], bevel=0.003)
        lat.rotation_euler = (0, math.pi / 2, 0)
        lat.location = (bx1 - 0.035, yy, -v["door_back"] * 0.5)
    hx, _ = px_to_world(hinge_px, 0)
    pivot = bpy.data.objects.new("door_pivot", None)
    pivot.location = (hx, 0.0, hinge_z)
    scene.collection.objects.link(pivot)
    for ob in door.objects:
        if ob.parent is None:
            parent_keep(ob, pivot, (hx, 0.0, hinge_z))
    pivot.rotation_euler = (0, -math.radians(OPEN_DEG), 0)

    # 선반 위 물건: 선반 윗면 앞 가운데가 원점, 로컬 x = 오른쪽, y = 안쪽(깊이), z = 위
    items = bpy.data.collections.new("safe_open_items")
    scene.collection.children.link(items)
    root = bpy.data.objects.new("shelf_root", None)
    root.location = (0.0, ys, 0.0)
    root.rotation_euler = (-math.pi / 2, 0, 0)
    scene.collection.objects.link(root)
    (stethoscope if v["item"] == "stethoscope" else documents)(items, M, root)

    # 빛: 왼쪽 위 손전등(스포트) + 약한 채움 + 금고 안 천장의 은은한 빛
    torch = bpy.data.objects.new("torch", bpy.data.lights.new("torch", "SPOT"))
    torch.data.energy = 150.0
    torch.data.spot_size = math.radians(26)
    torch.data.spot_blend = 0.9
    torch.data.shadow_soft_size = 0.06
    torch.data.color = (1.0, 0.86, 0.66)
    torch.location = (0.42, ys + 1.05, 1.45)     # 오른쪽 위 (열린 문이 왼쪽을 가림)
    aim(torch, (0.13, ys, -0.24))
    scene.collection.objects.link(torch)
    fill = bpy.data.objects.new("fill", bpy.data.lights.new("fill", "AREA"))
    fill.data.size = 1.5
    fill.data.energy = 10.0
    fill.data.color = (0.85, 0.92, 1.0)
    fill.location = (0.9, 0.1, 1.6)
    aim(fill, (0.0, 0.0, 0.0))
    scene.collection.objects.link(fill)
    # 열린 문 바깥면을 비추는 왼쪽 앞 빛 (다이얼이 보이게)
    side = bpy.data.objects.new("door_key", bpy.data.lights.new("door_key", "AREA"))
    side.data.shape = "DISK"
    side.data.size = 0.6
    side.data.energy = 22.0
    side.data.color = (1.0, 0.93, 0.82)
    side.location = (-0.75, ys + 0.75, 1.25)
    aim(side, (-0.25, ys + 0.10, 0.30))
    scene.collection.objects.link(side)
    glow = bpy.data.objects.new("glow", bpy.data.lights.new("glow", "AREA"))
    glow.data.shape = "RECTANGLE"
    glow.data.size, glow.data.size_y = (x1 - x0) * 0.8, D * 0.5
    glow.data.energy = 2.5 if v["heavy"] else 1.0
    glow.data.color = (1.0, 0.82, 0.58)
    glow.location = ((x0 + x1) / 2, y1 - 0.02, -D * 0.45)
    glow.rotation_euler = (-math.pi / 2, 0, 0)      # 아래(-y)를 비춤
    scene.collection.objects.link(glow)
    set_world(scene, 0.02)

    # 카메라: 원근, 살짝 위에서 금고 안을 내려다봄
    cam = bpy.data.objects.new("cam_open", bpy.data.cameras.new("cam_open"))
    cam.data.type = "PERSP"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.sensor_height = 24.0
    cam.data.lens = v["lens"]
    cam.data.clip_end = 20.0
    cam.location = (v["cam_x"], ys + 0.95, 1.80)
    aim(cam, (v["cam_x"] + 0.03, ys - 0.06, -0.22))
    scene.collection.objects.link(cam)
    scene.camera = cam
    scene.render.resolution_x, scene.render.resolution_y = SCREEN_W, SCREEN_H


def on_shelf(ob, root):
    ob.parent = root
    return ob


def stethoscope(coll, M, root):
    """청진기: 가슴 판 + 고무관 + Y 갈래 + 황동 귀걸이 관 + 귀꽂이. 선반 로컬 좌표(m)."""
    objs = []
    cx, cy = 0.20, 0.13
    objs.append(prism("chest_head", circle(0.025, 96, cx, cy), 0.0, 0.010, coll, M["chrome"], bevel=0.0025, segs=4))
    objs.append(annulus("chest_rim", 0.0205, 0.0255, 0.0085, 0.0118, coll, M["brass"], n=96, bevel=0.001))
    objs[-1].location = (cx, cy, 0.0)
    objs.append(prism("chest_diaphragm", circle(0.0205, 96, cx, cy), 0.0095, 0.0108, coll, M["rubber"]))
    objs.append(tube("chest_stem", [(cx - 0.022, cy - 0.002, 0.006), (cx - 0.045, cy - 0.006, 0.005)], 0.0038,
                     coll, M["chrome"]))
    r = 0.0048
    main = [(cx - 0.044, cy - 0.006), (0.10, 0.115), (0.03, 0.125), (-0.03, 0.165), (-0.04, 0.225),
            (0.00, 0.272), (0.08, 0.288), (0.15, 0.275), (0.195, 0.255)]
    objs.append(tube("tube_main", [(a, b_, r) for a, b_ in main], r, coll, M["rubber"]))
    yx, yy = 0.200, 0.252
    objs.append(sphere("y_joint", 0.0072, (yx, yy, 0.0068), coll, M["chrome"], scale=(1.4, 1.0, 0.9)))
    rb, rbr = 0.0040, 0.0028
    for name, rub, brass, tip in (
            ("a", [(yx, yy), (0.228, 0.236), (0.255, 0.230)],
             [(0.255, 0.230), (0.292, 0.240), (0.312, 0.268), (0.310, 0.305)], (0.306, 0.316)),
            ("b", [(yx, yy), (0.222, 0.272), (0.240, 0.290)],
             [(0.240, 0.290), (0.255, 0.322), (0.252, 0.356), (0.238, 0.375)], (0.231, 0.383))):
        objs.append(tube("tube_" + name, [(a, b_, rb) for a, b_ in rub], rb, coll, M["rubber"]))
        objs.append(tube("binaural_" + name, [(a, b_, rbr) for a, b_ in brass], rbr, coll, M["brass"]))
        objs.append(sphere("eartip_" + name, 0.0068, (tip[0], tip[1], 0.0060), coll, M["rubber"],
                           scale=(1.0, 1.0, 0.85)))
    objs.append(tube("spring", [(0.262, 0.236, 0.0055), (0.258, 0.262, 0.0062), (0.246, 0.292, 0.0055)], 0.0018,
                     coll, M["chrome"]))
    holder = item_root("stethoscope", root, coll, 0.02, -0.03, 4)
    holder.scale = (1.15, 1.15, 1.15)
    for ob in objs:
        on_shelf(ob, holder)


def item_root(name, root, coll, x, y, deg):
    e = bpy.data.objects.new(name, None)
    e.parent = root
    e.location = (x, y, 0.0)
    e.rotation_euler = (0, 0, math.radians(deg))
    coll.objects.link(e)
    return e


def documents(coll, M, root):
    """노트(가죽 표지, 고무줄, 황동 모서리)와 밀랍 봉인 편지 봉투. 글씨 없음."""
    nb = item_root("notebook", root, coll, 0.025, 0.225, 9)
    W, L, H = 0.165, 0.228, 0.028
    parts = [
        box("nb_bottom", -W / 2, -L / 2, 0.0, W / 2, L / 2, 0.0035, coll, M["leather"], bevel=0.0015),
        box("nb_pages", -W / 2 + 0.006, -L / 2 + 0.004, 0.0035, W / 2 - 0.004, L / 2 - 0.004, H - 0.0035, coll,
            M["pages"]),
        box("nb_top", -W / 2, -L / 2, H - 0.0035, W / 2, L / 2, H, coll, M["leather"], bevel=0.0015),
        box("nb_spine", -W / 2 - 0.002, -L / 2, 0.0, -W / 2 + 0.012, L / 2, H, coll, M["leather"], bevel=0.0065,
            segs=6),
        box("nb_band", W / 2 - 0.036, -L / 2 - 0.0012, -0.0006, W / 2 - 0.028, L / 2 + 0.0012, H + 0.0012, coll,
            M["rubber"], bevel=0.0005),
    ]
    for sy in (-1, 1):
        c = (W / 2, sy * L / 2)
        tri = ccw([c, (c[0] - 0.026, c[1]), (c[0], c[1] - sy * 0.026)])
        parts.append(prism("nb_corner", tri, H - 0.0004, H + 0.0008, coll, M["brass_dark"], bevel=0.0004))
    for p in parts:
        p.parent = nb
    env = item_root("envelope", root, coll, 0.205, 0.125, -8)
    W, L, H = 0.186, 0.104, 0.0035
    parts = [box("env_body", -W / 2, -L / 2, 0.0, W / 2, L / 2, H, coll, M["paper"], bevel=0.0008)]
    tip = (0.0, L / 2 - 0.066)
    tri = ccw([(-W / 2 + 0.002, L / 2 - 0.002), (W / 2 - 0.002, L / 2 - 0.002), tip])
    parts.append(prism("env_flap", tri, H, H + 0.0007, coll, M["paper_flap"], bevel=0.0003))
    seal = prism("env_seal", circle(0.0165, 96, tip[0], tip[1] + 0.002,
                                    wobble=lambda a: 0.0012 * math.sin(5 * a) + 0.0007 * math.sin(11 * a + 1)),
                 H + 0.0007, H + 0.0048, coll, M["wax"], bevel=0.0018, segs=4)
    parts.append(seal)
    ring = annulus("env_seal_ring", 0.0092, 0.0106, H + 0.0046, H + 0.0052, coll, M["wax_dark"], n=96)
    ring.location = (tip[0], tip[1] + 0.002, 0.0)
    parts.append(ring)
    for p in parts:
        p.parent = env


def build_knob_scene(scene, M):
    coll = bpy.data.collections.new("dial_knob")
    scene.collection.children.link(coll)
    build_knob(coll, M, 0.0)
    # 정면 동축 빛 + 고른 주변광: 돌려도 어색하지 않게
    lt = bpy.data.objects.new("knob_light", bpy.data.lights.new("knob_light", "AREA"))
    lt.data.shape = "DISK"
    lt.data.size = 2.0
    lt.data.energy = 8.0
    lt.data.color = (1.0, 0.95, 0.86)
    lt.location = (0, 0, 1.2)
    scene.collection.objects.link(lt)
    set_world(scene, 0.05)
    cam = bpy.data.objects.new("cam_knob", bpy.data.cameras.new("cam_knob"))
    cam.data.type = "ORTHO"
    cam.data.ortho_scale = 2 * KNOB_R * KNOB_CANVAS / KNOB_DRAWN
    cam.location = (0, 0, 2.0)
    cam.data.clip_end = 10.0
    scene.collection.objects.link(cam)
    scene.camera = cam
    scene.render.resolution_x = scene.render.resolution_y = KNOB_CANVAS
    scene.render.film_transparent = True


def set_world(scene, strength):
    w = bpy.data.worlds.new(scene.name + "_world")
    if w.node_tree is None:
        w.use_nodes = True
    bg = w.node_tree.nodes["Background"]
    bg.inputs["Color"].default_value = (0.8, 0.85, 0.9, 1.0)
    bg.inputs["Strength"].default_value = strength
    scene.world = w


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    variant = argv[0] if argv else "small"
    out = argv[1] if len(argv) > 1 else os.path.join(REPO, "art", "blender", "safe_%s.blend" % variant)
    v = VARIANTS[variant]
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bg_scene = bpy.context.scene
    bg_scene.name = "safe_%s_bg" % variant
    M = materials(v)
    build_bg(bg_scene, v, M)
    names = [bg_scene.name]
    open_scene = bpy.data.scenes.new("safe_%s_open" % variant)
    build_open(open_scene, v, M)
    names.append(open_scene.name)
    if variant == "small":
        knob_scene = bpy.data.scenes.new("safe_dial_knob")
        build_knob_scene(knob_scene, M)
        names.append(knob_scene.name)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    bpy.context.preferences.filepaths.save_version = 0      # .blend1 백업을 만들지 않음
    bpy.ops.wm.save_as_mainfile(filepath=os.path.abspath(out), compress=True)
    print("[build_safe] %s 저장 (장면: %s)" % (out, ", ".join(names)))


if __name__ == "__main__":
    main()
