"""조사 물건 확대 그림 (interface-contract §3.4, §4.3).

    blender -b --factory-startup -P art/blender/scripts/build_inspect.py -- [id ...] [--samples 96]
        → art/render/obj_<id>.png        800×1280 RGB, 먼지 없는 상태, 힌트 글씨 자리는 비워 둠
        → art/render/obj_<id>_dust.png   800×1280 RGBA, 먼지만 (inspect_dust 물건만)
        → art/inspect/inspect.csv        힌트 글씨 자리 (아래 HINTS 표에서 그대로 씀)
        → art/blender/inspect.blend      장면마다 하나 (참고용)

- 카메라는 표면을 정면으로 내려다보는 정사영이고 1px = 1mm 입니다. 화면 가운데 (400, 640) 이 월드 원점.
  그래서 힌트 자리 사각형을 픽셀로 정하면 그대로 장면 좌표가 되고, 그 자리의 종이·판도 같은 값으로 놓습니다.
- rotate_deg 는 **양수 = 화면에서 시계 방향** (Android Canvas.rotate 와 같은 방향). 사각형 가운데를 중심으로 돕니다.
- 먼지 레이어: 표면 바로 위의 먼지 판만 보이게 하고 나머지 물체는 holdout(투명하게 뚫음)으로 렌더합니다.
  깨끗한 그림 위에 먼지 레이어를 얹으면 먼지 쌓인 모습이 됩니다. 표면 전체는 알파 0.3~0.6 이라 물건 모양이 비치고,
  힌트 자리 위에는 가장자리가 부드러운 두꺼운 먼지가 한 겹 더 있어 합친 알파가 0.95 이상 (글씨가 보이지 않음).
"""

import argparse
import csv
import math
import os
import random
import sys

import bpy
from mathutils import Matrix, Vector

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_rooms as R  # noqa: E402  (box, cyl, 재질 도우미)
import build_safe as BS  # noqa: E402  (prism, circle: 홈 있는 손잡이)
import render  # noqa: E402

REPO = render.REPO
W, H = 800, 1280

# 경비원 책상의 휴대용 무전기 (이슈 #33). 화면 픽셀 기준 몸통 가운데와 기울기(화면 시계 방향 +, 도).
# 표시창은 비워 두고 앱이 주파수 숫자를 그립니다: 표시창 사각형이 곧 inspect.csv 의 힌트 자리 (style lcd).
RADIO = (430, 700, -5)
RADIO_LCD = (0, -175, 224, 96)         # 몸통 가운데 기준 표시창 가운데 (dx, dy) 와 크기 (px)


def radio_xy(dx, dy):
    """무전기 로컬 오프셋 (px, 화면 아래가 +) → 화면 픽셀."""
    cx, cy, rot = RADIO
    a = math.radians(rot)
    return cx + dx * math.cos(a) - dy * math.sin(a), cy + dx * math.sin(a) + dy * math.cos(a)


def radio_lcd_hint():
    dx, dy, w, h = RADIO_LCD
    cx, cy = radio_xy(dx, dy)
    return (int(round(cx - w / 2)), int(round(cy - h / 2)), w, h, RADIO[2], "lcd", False)


# id: (hint_x, hint_y, hint_w, hint_h, rotate_deg, style, 먼지 있음)
HINTS = {
    "workbench":    (230, 560, 340, 130, -4, "scratch", True),
    "c_photo":      (440, 675, 280, 120, 6, "pencil", True),      # 액자 오른쪽 아래에 기대 세운 카드
    "c_clock":      (265, 1090, 270, 60, 0, "scratch", True),     # 몸통 문의 놋쇠 명판
    "w_toolchest":  (170, 475, 460, 140, -2, "chalk", True),      # 공구함 뚜껑 앞판
    "s_calendar":   (220, 600, 360, 130, -3, "pencil", True),
    "v_portrait":   (275, 1045, 250, 50, 0, "scratch", True),
    "c_guard_desk": radio_lcd_hint(),      # 무전기 표시창 (아래 RADIO)
    "s_crate_note": (220, 560, 360, 200, 5, "pencil", False),
}
HINT_PAD, HINT_SOFT = 80, 60     # 두꺼운 먼지 판: 힌트 자리보다 80px 크고, 바깥 60px 에서 옅어짐 (안쪽 20px 여유)
INSPECT_HEADER = ["id", "hint_x", "hint_y", "hint_w", "hint_h", "rotate_deg", "style"]


def X(px):
    return (px - W / 2) / 1000.0


def Y(py):
    return (H / 2 - py) / 1000.0


def S(px):
    return px / 1000.0


def pbox(l, t, r, b, z0, z1, m, bevel=0.002, name="box"):
    """픽셀 사각형 (왼, 위, 오른, 아래) 로 상자."""
    return R.box(X(l), Y(b), z0, X(r), Y(t), z1, m, bevel, name)


def rbox(cx, cy, w, h, z0, z1, m, rot_deg=0.0, bevel=0.002, name="rbox"):
    """가운데 (cx, cy) 픽셀, 크기 w×h 픽셀, 화면 시계 방향 rot_deg 로 돌린 상자."""
    ob = R.box(-S(w) / 2, -S(h) / 2, z0, S(w) / 2, S(h) / 2, z1, m, bevel, name)
    ob.location = (X(cx), Y(cy), 0)
    ob.rotation_euler = (0, 0, -math.radians(rot_deg))
    return ob


def pcyl(cx, cy, r_px, z0, z1, m, n=40, name="cyl"):
    return R.cyl(X(cx), Y(cy), S(r_px), z0, z1, m, n, name=name)


def hint_box(hid, z0, z1, m, pad=20, name="hint_surface"):
    """힌트 자리보다 pad 만큼 큰 판 (종이·명판 등)."""
    x, y, w, h, rot, _, _ = HINTS[hid]
    return rbox(x + w / 2, y + h / 2, w + 2 * pad, h + 2 * pad, z0, z1, m, rot, 0.001, name)


# ---------------------------------------------------------------- 방 장면과 같은 Poly Haven 모델 (이슈 #45)

def lay_asset(name, cx, cy, width, face="front", rot=0.0, z_top=0.0, keep=None, axis="x", top=None):
    """build_rooms 의 방 장면과 같은 Poly Haven 모델을, 보이고 싶은 면이 카메라(위, +Z)를 향하게 놓습니다.
    face: 'front' 이면 앞면(-y)이 위로 오게 등을 대고 눕히고 (모델의 위쪽 = 화면 위쪽), 'top' 이면 그대로 세움.
    cx, cy: 경계 상자 가운데의 화면 픽셀. width: 화면에서 보이는 너비(axis='x') 또는 높이(axis='y') 픽셀.
    rot: 화면 시계 방향(도). z_top: 가장 높은 곳의 z. top 을 주면 cy 대신 경계 상자 위 끝을 그 픽셀에. 반환: (메시 목록, 화면 경계 (왼, 위, 오른, 아래) 픽셀)."""
    path = R.asset_blend(name)
    if path is None:
        raise FileNotFoundError(name)
    with bpy.data.libraries.load(path, link=False) as (src, dst):
        dst.collections = [c for c in src.collections if c == name]
    coll = dst.collections[0]
    for child in list(coll.children):            # 리그 위젯 모음은 렌더에서 뺌
        if child.name.startswith("wdg"):
            coll.children.unlink(child)
    if keep:
        for o in [o for o in coll.all_objects if o is not None]:
            if o.type == "MESH" and not o.name.startswith(tuple(keep)):
                bpy.data.objects.remove(o)
    objs = [o for o in coll.all_objects if o is not None]
    for o in objs:
        if o.type not in ("MESH", "ARMATURE", "EMPTY"):
            o.hide_render = True
    R.COLL[0].children.link(coll)
    meshes = [o for o in objs if o.type == "MESH" and not o.hide_render]
    turn = Matrix.Rotation(-math.radians(rot), 4, "Z")
    if face == "front":
        turn = turn @ Matrix.Rotation(-math.pi / 2, 4, "X")   # 앞(-y) → 위(+z), 모델 위(+z) → 화면 위(+y)
    roots = [o for o in objs if o.parent is None]
    for o in roots:
        o.matrix_world = turn @ o.matrix_world
    CUR[0].view_layers[0].update()

    def bounds():
        pts = [o.matrix_world @ Vector(c) for o in meshes for c in o.bound_box]
        return [min(p[i] for p in pts) for i in range(3)], [max(p[i] for p in pts) for i in range(3)]
    lo, hi = bounds()
    k = S(width) / ((hi[0] - lo[0]) if axis == "x" else (hi[1] - lo[1]))
    scale = Matrix.Scale(k, 4)
    for o in roots:
        o.matrix_world = scale @ o.matrix_world
    CUR[0].view_layers[0].update()
    lo, hi = bounds()
    ty = Y(top) - hi[1] if top is not None else Y(cy) - (lo[1] + hi[1]) / 2
    move = Matrix.Translation((X(cx) - (lo[0] + hi[0]) / 2, ty, z_top - hi[2]))
    for o in roots:
        o.matrix_world = move @ o.matrix_world
    CUR[0].view_layers[0].update()
    lo, hi = bounds()
    box = (W / 2 + lo[0] * 1000, H / 2 - hi[1] * 1000, W / 2 + hi[0] * 1000, H / 2 - lo[1] * 1000)
    print("[inspect] %s  배율 %.2f  화면 (%.0f, %.0f)~(%.0f, %.0f)  z %.3f~%.3f" % ((name, k) + box + (lo[2], hi[2])))
    return meshes, box


CUR = [None]         # 지금 짓는 장면 (build 가 정함)


def surface_z(cx, cy, default=0.0):
    """화면 픽셀 (cx, cy) 에서 위에서 내려다본 가장 높은 표면의 z (먼지 판·명판을 얹을 높이)."""
    scene = CUR[0]
    vl = scene.view_layers[0]
    vl.update()
    hit, loc, *_ = scene.ray_cast(vl.depsgraph, Vector((X(cx), Y(cy), 2.5)), Vector((0, 0, -1)))
    return loc.z if hit else default


# ---------------------------------------------------------------- 먼지

def dust_material(lo=0.50, hi=0.80, name="dust", edge_soft=None):
    """먼지 재질: 큰 얼룩 노이즈로 알파 lo~hi.
    edge_soft=(sx, sy) 를 주면 판 가장자리에서 Generated 좌표로 sx, sy 만큼 안쪽까지 옅어짐(힌트 자리용)."""
    m = bpy.data.materials.new(name)
    if m.node_tree is None:
        m.use_nodes = True
    nt = m.node_tree
    out = nt.nodes["Material Output"]
    bsdf = nt.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = (0.30, 0.28, 0.25, 1)
    bsdf.inputs["Roughness"].default_value = 1.0
    tr = nt.nodes.new("ShaderNodeBsdfTransparent")
    mix = nt.nodes.new("ShaderNodeMixShader")
    tc = nt.nodes.new("ShaderNodeTexCoord")
    big = nt.nodes.new("ShaderNodeTexNoise")
    big.inputs["Scale"].default_value = 5.0
    big.inputs["Detail"].default_value = 6.0
    big.inputs["Roughness"].default_value = 0.6
    fine = nt.nodes.new("ShaderNodeTexNoise")
    fine.inputs["Scale"].default_value = 180.0
    fine.inputs["Detail"].default_value = 2.0
    nt.links.new(tc.outputs["Object"], big.inputs["Vector"])
    nt.links.new(tc.outputs["Object"], fine.inputs["Vector"])
    # 큰 얼룩으로 진하기 (density-0.07 ~ 0.99), 고운 점으로 살짝 거칠게
    mr = nt.nodes.new("ShaderNodeMapRange")
    mr.inputs["From Min"].default_value = 0.30
    mr.inputs["From Max"].default_value = 0.70
    mr.inputs["To Min"].default_value = lo
    mr.inputs["To Max"].default_value = hi
    nt.links.new(big.outputs["Fac"], mr.inputs["Value"])
    mul = nt.nodes.new("ShaderNodeMath")
    mul.operation = "MULTIPLY_ADD"
    nt.links.new(fine.outputs["Fac"], mul.inputs[0])
    mul.inputs[1].default_value = 0.10
    nt.links.new(mr.outputs["Result"], mul.inputs[2])
    clamp = nt.nodes.new("ShaderNodeClamp")
    nt.links.new(mul.outputs["Value"], clamp.inputs["Value"])
    fac_out = clamp.outputs["Result"]
    if edge_soft:
        # Generated 좌표(0~1)로 가장자리까지 거리를 축마다 sx, sy 로 나눠 0~1 → 부드럽게
        sep = nt.nodes.new("ShaderNodeSeparateXYZ")
        nt.links.new(tc.outputs["Generated"], sep.inputs["Vector"])
        dist = None
        for comp, soft in zip(("X", "Y"), edge_soft):
            inv = nt.nodes.new("ShaderNodeMath")
            inv.operation = "SUBTRACT"
            inv.inputs[0].default_value = 1.0
            nt.links.new(sep.outputs[comp], inv.inputs[1])
            mn0 = nt.nodes.new("ShaderNodeMath")
            mn0.operation = "MINIMUM"
            nt.links.new(sep.outputs[comp], mn0.inputs[0])
            nt.links.new(inv.outputs["Value"], mn0.inputs[1])
            mn = nt.nodes.new("ShaderNodeMath")
            mn.operation = "DIVIDE"
            nt.links.new(mn0.outputs["Value"], mn.inputs[0])
            mn.inputs[1].default_value = soft
            if dist is None:
                dist = mn
            else:
                d2 = nt.nodes.new("ShaderNodeMath")
                d2.operation = "MINIMUM"
                nt.links.new(dist.outputs["Value"], d2.inputs[0])
                nt.links.new(mn.outputs["Value"], d2.inputs[1])
                dist = d2
        ramp = nt.nodes.new("ShaderNodeMapRange")
        ramp.inputs["From Min"].default_value = 0.0
        ramp.inputs["From Max"].default_value = 1.0
        ramp.interpolation_type = "SMOOTHSTEP"
        nt.links.new(dist.outputs["Value"], ramp.inputs["Value"])
        fm = nt.nodes.new("ShaderNodeMath")
        fm.operation = "MULTIPLY"
        nt.links.new(fac_out, fm.inputs[0])
        nt.links.new(ramp.outputs["Result"], fm.inputs[1])
        fac_out = fm.outputs["Value"]
    nt.links.new(fac_out, mix.inputs["Fac"])
    nt.links.new(tr.outputs["BSDF"], mix.inputs[1])
    nt.links.new(bsdf.outputs["BSDF"], mix.inputs[2])
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])
    # 색도 얼룩마다 조금씩
    cm = nt.nodes.new("ShaderNodeMix")
    cm.data_type = "RGBA"
    cm.inputs["A"].default_value = (0.20, 0.185, 0.165, 1)
    cm.inputs["B"].default_value = (0.36, 0.34, 0.31, 1)
    nt.links.new(big.outputs["Fac"], cm.inputs["Factor"])
    nt.links.new(cm.outputs["Result"], bsdf.inputs["Base Color"])
    return m


DUST = []


def dust_plane(z, l=-10, t=-10, r=W + 10, b=H + 10, hid=None):
    """표면 전체의 옅은 먼지 + (hid 를 주면) 힌트 자리 위의 두꺼운 먼지 한 겹."""
    ob = pbox(l, t, r, b, z, z + 0.0002, R._M["dust"], 0, "dust")
    DUST.append(ob)
    if hid:
        x, y, w, h, rot, _, _ = HINTS[hid]
        pad = HINT_PAD
        thick = rbox(x + w / 2, y + h / 2, w + 2 * pad, h + 2 * pad, z + 0.0004, z + 0.0006,
                     R._M["dust_hint"], rot, 0, "dust_hint")
        DUST.append(thick)
    return ob


# ---------------------------------------------------------------- 장면별

def sc_workbench():
    """작업대 윗면 (맵처럼 직접 지은 나무 상판): 자, 망치, 연필, 나사. 맵과 같은 바이스·공구 상자 모델이 가장자리에."""
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, M["wood_light"], 0, "top")
    for sy in (300, 480, 780, 960, 1140):                       # 판자 이음매 (힌트 자리 밖)
        pbox(-20, sy - 2, W + 20, sy + 2, 0.0, 0.0006, M["wood_dark"], 0, "seam")
    pbox(60, 160, 740, 200, 0.0, 0.004, M["metal"], 0.001, "ruler")
    for i in range(0, 69):
        ln = 18 if i % 10 == 0 else (12 if i % 5 == 0 else 7)
        pbox(70 + i * 9.6, 162, 71.5 + i * 9.6, 162 + ln, 0.004, 0.0045, M["dark"], 0, "tick")
    lay_asset("bench_vice_01", 760, 420, 300, face="top", rot=90, z_top=0.20, axis="y")
    lay_asset("metal_toolbox", 700, 1190, 520, face="top", rot=-12, z_top=0.16)
    rbox(250, 1010, 300, 34, 0, 0.03, M["wood"], 18, 0.006, "hammer_handle")
    rbox(385, 1054, 50, 120, 0, 0.045, M["metal_dark"], 18, 0.006, "hammer_head")
    rbox(560, 830, 260, 16, 0, 0.016, M["red"], -30, 0.004, "pencil")
    rnd = random.Random(7)
    for _ in range(9):
        pcyl(80 + rnd.random() * 160, 800 + rnd.random() * 120, 9, 0, 0.008, M["metal"], 16, "screw")
    dust_plane(0.21, hid="workbench")                         # 바이스 위까지 덮도록 가장 높은 곳 위


def _mesh_obj(name, bm, mat, coll):
    me = bpy.data.meshes.new(name)
    bm.to_mesh(me)
    bm.free()
    for p in me.polygons:
        p.use_smooth = True
    me.materials.append(mat)
    ob = bpy.data.objects.new(name, me)
    coll.objects.link(ob)
    return ob


def family_photo(px=512, samples=48):
    """액자에 끼울 옛 가족사진: 할아버지·어머니·아이가 집 앞에 선 모습 (얼굴 없이 실루엣).
    작은 장면을 렌더해 바랜 갈색 사진으로 바꾸고 .blend 에 담습니다 (story.md: 꽝 = 오래된 가족사진)."""
    import bmesh
    import tempfile
    ps = bpy.data.scenes.new("photo_src")
    coll = ps.collection

    def cone(name, x, r0, r1, z0, z1, m, y=0.0):
        bm = bmesh.new()
        bmesh.ops.create_cone(bm, cap_ends=True, segments=32, radius1=r0, radius2=r1, depth=z1 - z0,
                              matrix=Matrix.Translation((x, y, (z0 + z1) / 2)))
        return _mesh_obj(name, bm, m, coll)

    def ball(name, x, z, r, m, squash=1.0, y=0.0):
        bm = bmesh.new()
        bmesh.ops.create_uvsphere(bm, u_segments=32, v_segments=16, radius=r,
                                  matrix=Matrix.Translation((x, y, z)) @ Matrix.Diagonal((1, 1, squash, 1)))
        return _mesh_obj(name, bm, m, coll)

    skin = R.new_mat("ph_skin", (0.42, 0.31, 0.24), 0.7)
    # 사람: (x, 키, 어깨 반지름, 옷 색, 치마 아래 반지름 또는 None)
    for x, h, sh, col, skirt in ((-0.42, 1.74, 0.24, (0.05, 0.045, 0.04), None),
                                 (0.14, 1.60, 0.20, (0.30, 0.25, 0.20), 0.34),
                                 (0.58, 1.12, 0.15, (0.16, 0.18, 0.22), None)):
        m = R.new_mat("ph_cloth_%d" % int(x * 100), col, 0.85)
        legs = R.new_mat("ph_legs_%d" % int(x * 100), (0.04, 0.04, 0.04), 0.8)
        hip = h * 0.50
        if skirt:
            cone("skirt", x, skirt, sh * 0.85, 0.06, hip + 0.05, m)
        else:
            for dx in (-sh * 0.40, sh * 0.40):
                cone("leg", x + dx, 0.06, 0.07, 0.0, hip + 0.05, legs)
        cone("coat", x, sh * 0.95, sh * 1.02, hip - (0.25 if skirt is None and h > 1.5 else 0.0), h - 0.30, m)
        ball("shoulders", x, h - 0.30, sh * 1.02, m, 0.42)
        for side in (-1, 1):                                         # 팔: 어깨에서 허리 옆으로 조금 벌려
            bm = bmesh.new()
            bmesh.ops.create_cone(bm, cap_ends=True, segments=16, radius1=sh * 0.22, radius2=sh * 0.26,
                                  depth=h * 0.36,
                                  matrix=Matrix.Translation((x + side * sh * 1.02, 0.0, h - 0.30 - h * 0.17))
                                  @ Matrix.Rotation(side * math.radians(7), 4, "Y"))
            _mesh_obj("arm", bm, m, coll)
            ball("hand", x + side * (sh * 1.02 + h * 0.025), h - 0.30 - h * 0.35, sh * 0.2, skin)
        cone("neck", x, 0.05, 0.05, h - 0.30, h - 0.18, skin)
        ball("head", x, h - 0.115, 0.10 if h > 1.3 else 0.095, skin, 1.12)
        if h > 1.7:                                                  # 할아버지 모자
            cone("hat", x, 0.16, 0.16, h - 0.07, h - 0.055, m)
            cone("hat_top", x, 0.10, 0.095, h - 0.055, h + 0.06, m)
    keep_coll, R.COLL[0] = R.COLL[0], coll               # R.box 가 사진 장면에 넣도록
    ground = R.textured("ph_ground", (0.16, 0.14, 0.10), (0.26, 0.23, 0.17), 8, bump=0.3)
    R.box(-6, -3, -0.02, 6, 3, 0.0, ground, 0, "ground")
    R.box(-6, 1.6, 0.0, 6, 2.0, 4.0, R._M["plaster"], 0, "house")
    dark = R.new_mat("ph_dark", (0.03, 0.03, 0.03), 0.8)
    R.box(-1.45, 1.55, 0.0, -0.75, 1.62, 2.1, dark, 0, "door")
    R.box(0.95, 1.55, 0.95, 1.75, 1.62, 1.9, dark, 0, "window")
    R.COLL[0] = keep_coll
    sun = bpy.data.objects.new("ph_sun", bpy.data.lights.new("ph_sun", "SUN"))
    sun.data.energy = 3.5
    sun.data.angle = math.radians(8)
    sun.rotation_euler = (math.radians(50), 0, math.radians(-35))
    coll.objects.link(sun)
    cam = bpy.data.objects.new("ph_cam", bpy.data.cameras.new("ph_cam"))
    cam.data.lens = 50
    cam.data.shift_y = 0.0
    cam.data.dof.use_dof = True
    cam.data.dof.focus_distance = 4.0
    cam.data.dof.aperture_fstop = 2.8
    cam.location = (0.08, -4.0, 1.05)
    cam.rotation_euler = (math.radians(90), 0, 0)
    coll.objects.link(cam)
    ps.camera = cam
    w = bpy.data.worlds.new("ph_world")
    if w.node_tree is None:
        w.use_nodes = True
    w.node_tree.nodes["Background"].inputs["Strength"].default_value = 0.45
    ps.world = w
    render.setup_gpu(ps)
    render.apply_common(ps, px, px, alpha=False, samples=samples)
    path = os.path.join(tempfile.gettempdir(), "sd_family_photo.png")
    render.render_to(ps, path)
    bpy.data.scenes.remove(ps)
    # 바랜 갈색 사진: 흑백 → 대비 줄임 → 갈색 → 가장자리 어둡게 → 입자
    img = bpy.data.images.load(path)
    img.name = "family_photo"
    pix = list(img.pixels)
    rnd = random.Random(1950)
    for i in range(0, len(pix), 4):
        k = i // 4
        u, v = (k % px) / px - 0.5, (k // px) / px - 0.5
        lum = 0.30 * pix[i] + 0.59 * pix[i + 1] + 0.11 * pix[i + 2]
        lum = 0.06 + 0.86 * lum ** 1.5
        lum *= 1.0 - 0.9 * (u * u + v * v)
        lum = min(1.0, max(0.0, lum + rnd.gauss(0, 0.025)))
        pix[i], pix[i + 1], pix[i + 2] = lum * 1.06, lum * 0.92, lum * 0.72
    img.pixels = pix
    img.pack()
    return img


def portrait_image(pw=480, ph=780, samples=48):
    """금고 방 초상화 그림: 어두운 바탕 앞 노인의 가슴 위 (맵처럼 얼굴 없이 어깨와 머리).
    작은 장면을 렌더해 갈색 유화 색조로 바꾸고 .blend 에 담습니다."""
    import bmesh
    import tempfile
    ps = bpy.data.scenes.new("portrait_src")
    coll = ps.collection
    coat = R.new_mat("pt_coat", (0.012, 0.011, 0.010), 0.9)
    shirt = R.new_mat("pt_shirt", (0.55, 0.50, 0.42), 0.8)
    skin = R.new_mat("pt_skin", (0.36, 0.25, 0.18), 0.6)
    hair = R.new_mat("pt_hair", (0.50, 0.48, 0.45), 0.9)
    back = R.textured("pt_back", (0.10, 0.065, 0.035), (0.20, 0.13, 0.07), 1.2)

    def cone(name, x, r0, r1, z0, z1, m, y=0.0, sx=1.0):
        bm = bmesh.new()
        bmesh.ops.create_cone(bm, cap_ends=True, segments=48, radius1=r0, radius2=r1, depth=z1 - z0,
                              matrix=Matrix.Translation((x, y, (z0 + z1) / 2)) @ Matrix.Diagonal((sx, 1, 1, 1)))
        return _mesh_obj(name, bm, m, coll)

    def ball(name, x, z, r, m, sx=1.0, sy=1.0, sz=1.0, y=0.0):
        bm = bmesh.new()
        bmesh.ops.create_uvsphere(bm, u_segments=48, v_segments=24, radius=r,
                                  matrix=Matrix.Translation((x, y, z)) @ Matrix.Diagonal((sx, sy, sz, 1)))
        return _mesh_obj(name, bm, m, coll)

    cone("torso", 0, 0.27, 0.25, 0.70, 1.36, coat, sx=1.25)
    ball("shoulders", 0, 1.36, 0.25, coat, sx=1.25, sy=0.95, sz=0.55)
    cone("collar", 0, 0.072, 0.062, 1.46, 1.53, shirt, y=-0.008)          # 흰 깃
    cone("neck", 0, 0.055, 0.055, 1.40, 1.56, skin)
    ball("head", 0, 1.625, 0.105, skin, sx=0.92, sz=1.18)
    ball("hair", 0, 1.665, 0.108, hair, sx=0.95, sy=1.0, sz=0.95, y=0.012)
    for side in (-1, 1):
        ball("ear", side * 0.094, 1.615, 0.025, skin, sx=0.5, sz=1.4)
    keep_coll, R.COLL[0] = R.COLL[0], coll               # R.box 가 그림 장면에 넣도록
    R.box(-2, 0.6, 0.0, 2, 0.62, 3.0, back, 0, "backdrop")
    R.COLL[0] = keep_coll
    key = bpy.data.objects.new("pt_key", bpy.data.lights.new("pt_key", "AREA"))
    key.data.size = 1.0
    key.data.energy = 90
    key.data.color = (1.0, 0.85, 0.65)
    key.location = (-1.3, -1.4, 2.4)
    key.rotation_euler = Vector((1.3, 1.4, -0.9)).to_track_quat("-Z", "Y").to_euler()
    coll.objects.link(key)
    cam = bpy.data.objects.new("pt_cam", bpy.data.cameras.new("pt_cam"))
    cam.data.type = "ORTHO"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.ortho_scale = 0.98
    cam.location = (0.0, -4.0, 1.44)
    cam.rotation_euler = (math.radians(90), 0, 0)
    coll.objects.link(cam)
    ps.camera = cam
    w = bpy.data.worlds.new("pt_world")
    if w.node_tree is None:
        w.use_nodes = True
    w.node_tree.nodes["Background"].inputs["Strength"].default_value = 0.15
    ps.world = w
    render.setup_gpu(ps)
    render.apply_common(ps, pw, ph, alpha=False, samples=samples)
    path = os.path.join(tempfile.gettempdir(), "sd_portrait.png")
    render.render_to(ps, path)
    bpy.data.scenes.remove(ps)
    # 유화 색조: 따뜻한 갈색으로 모으고, 오래된 니스처럼 가장자리를 어둡게
    img = bpy.data.images.load(path)
    img.name = "portrait"
    pix = list(img.pixels)
    for i in range(0, len(pix), 4):
        k = i // 4
        u, v = (k % pw) / pw - 0.5, (k // pw) / ph - 0.5
        r, g, b = pix[i], pix[i + 1], pix[i + 2]
        lum = 0.30 * r + 0.59 * g + 0.11 * b
        f = 1.0 - 1.1 * (u * u + v * v)
        pix[i] = (0.55 * r + 0.45 * lum * 1.15) * f
        pix[i + 1] = (0.55 * g + 0.45 * lum * 0.92) * f
        pix[i + 2] = (0.55 * b + 0.45 * lum * 0.62) * f
    img.pixels = pix
    img.pack()
    return img


def image_mat(name, img, rough=0.5):
    """Generated 좌표로 상자 앞면 전체에 그림을 붙이는 재질."""
    m = R.new_mat(name, (1, 1, 1), rough)
    nt = m.node_tree
    tc = nt.nodes.new("ShaderNodeTexCoord")
    tex = nt.nodes.new("ShaderNodeTexImage")
    tex.image = img
    tex.extension = "EXTEND"
    nt.links.new(tc.outputs["Generated"], tex.inputs["Vector"])
    nt.links.new(tex.outputs["Color"], next(n for n in nt.nodes if n.type == "BSDF_PRINCIPLED").inputs["Base Color"])
    return m


def put_photo(meshes, img):
    """standing_picture_frame_01 의 그림(운하 사진)을 img 로 바꿈. 무늬가 남지 않게 노멀·거칠기 연결은 끊음."""
    for o in meshes:
        for slot in o.material_slots:
            m = slot.material
            if m is not None and "glass" in m.name:              # 유리 반사가 사진을 가리지 않게
                b = next(n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
                for lk in list(b.inputs["Alpha"].links):
                    m.node_tree.links.remove(lk)
                b.inputs["Alpha"].default_value = 0.0
            if m is None or "artwork" not in m.name:
                continue
            nt = m.node_tree
            bsdf = next(n for n in nt.nodes if n.type == "BSDF_PRINCIPLED")
            for name in ("Normal", "Roughness"):
                for lk in list(bsdf.inputs[name].links):
                    nt.links.remove(lk)
            bsdf.inputs["Roughness"].default_value = 0.55
            for lk in list(bsdf.inputs["Base Color"].links):
                if lk.from_node.type == "TEX_IMAGE":
                    lk.from_node.image = img


def sc_c_photo():
    """복도 사진 탁자: 맵과 같은 콘솔 위에 선 액자(옛 가족사진). 액자 오른쪽 아래에 기대 세운 카드가 힌트 자리."""
    M = R._M
    img = family_photo()
    k = 2.2                                                       # 1px = 1/k mm (액자를 크게 보려고 모두 2.2배)
    table = 830                                                   # 콘솔 윗면의 화면 높이
    pbox(-20, -20, W + 20, H + 20, -1.62, -1.60, M["plaster"], 0, "wall")
    pbox(-20, table + 260, W + 20, H + 20, -1.75, -1.73, M["plaster"], 0, "wall_low")
    lay_asset("ClassicConsole_01", 520, 0, 1543 * k, top=table, z_top=0.0)
    fw = 201 * k
    meshes, fb = lay_asset("standing_picture_frame_01", 370, 0, fw, top=table - fw * 250 / 201, z_top=-0.55)
    put_photo(meshes, img)
    hint_box("c_photo", -0.50, -0.498, M["paper"], 20, "card")
    dust_plane(0.01, l=fb[0], t=fb[1], r=fb[2], b=fb[3], hid="c_photo")          # 액자 유리 위와 카드 위


def sc_c_clock():
    """괘종시계: 맵과 같은 모델의 머리(문자판)와 몸통 윗부분. 몸통 문의 놋쇠 명판이 힌트 자리."""
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.62, -0.60, M["plaster"], 0, "wall")
    lay_asset("vintage_grandfather_clock_01", 400, 0, 780, top=20)
    x, y, w, h, _, _, _ = HINTS["c_clock"]
    z = surface_z(x + w / 2, y + h / 2)
    print("[inspect] 명판 자리 z %.3f" % z)
    pbox(x - 25, y - 30, x + w + 25, y + h + 30, z, z + 0.004, M["brass"], 0.002, "plate")
    for sx, sy in ((x - 13, y - 18), (x + w + 13, y - 18), (x - 13, y + h + 18), (x + w + 13, y + h + 18)):
        pcyl(sx, sy, 6, z + 0.004, z + 0.006, M["metal_dark"], 16, "plate_screw")
    dust_plane(0.002, hid="c_clock")


def sc_w_toolchest():
    """공구함: 맵과 같은 빨간 철제 공구함을 앞에서. 뚜껑 앞판(평평한 칠)이 분필 힌트 자리, 아래로 서랍 손잡이."""
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.70, -0.68, M["plaster"], 0, "wall")
    _, b = lay_asset("metal_tool_chest", 400, 0, 1300, top=400)
    dust_plane(0.002, l=-10, t=b[1], r=W + 10, b=H + 10, hid="w_toolchest")


def sc_s_calendar():
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, M["plaster"], 0, "wall")
    pbox(100, 200, 700, 1100, 0.0, 0.003, M["paper"], 0.001, "paper")
    pbox(100, 215, 700, 330, 0.003, 0.004, M["red"], 0, "header")
    pbox(100, 190, 700, 215, 0.003, 0.008, M["metal_dark"], 0.002, "binding")
    for i in range(6):
        pcyl(160 + i * 96, 200, 9, 0.008, 0.012, M["metal"], 16, "ring")
    for c in range(8):                                    # 7칸 × 5줄 (숫자 없음)
        pbox(130 + c * 77 - 1, 400, 130 + c * 77 + 1, 1060, 0.003, 0.0035, M["canvas"], 0, "vline")
    for r in range(6):
        pbox(130, 400 + r * 132 - 1, 669, 400 + r * 132 + 1, 0.003, 0.0035, M["canvas"], 0, "hline")
    pcyl(400, 160, 8, 0.0, 0.02, M["metal"], 16, "nail")
    dust_plane(0.009, hid="s_calendar")


def sc_v_portrait():
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, M["plaster"], 0, "wall")                 # 금고 방 벽과 같은 회벽
    pbox(110, 110, 690, 990, 0.0, 0.05, M["brass"], 0.012, "frame")
    pbox(140, 140, 660, 960, 0.05, 0.051, M["wood_dark"], 0.002, "frame_in")
    pbox(160, 160, 640, 940, 0.051, 0.052, image_mat("canvas_paint", portrait_image(), 0.45), 0, "canvas")
    pbox(250, 1030, 550, 1110, 0.0, 0.006, M["brass"], 0.003, "plate")
    for sx, sy in ((262, 1070), (538, 1070)):
        pcyl(sx, sy, 6, 0.006, 0.008, M["metal_dark"], 16, "plate_screw")
    dust_plane(0.06, hid="v_portrait")


def sc_c_guard_desk():
    """경비원 책상: 휴대용 무전기(안테나, 빈 표시창, 다이얼 손잡이)가 주인공. 옆에 순찰 일지 클립보드, 펜, 커피."""
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, M["desk_top"], 0, "desk")          # 맵 책상과 같은 나무 상판
    # 순찰 일지: 맵과 같은 클립보드 모델, 왼쪽 위에 작게, 화면 밖으로 조금 잘림
    lay_asset("clipboard", 95, 330, 300, face="top", rot=8, z_top=0.046)
    z = surface_z(95, 420) + 0.0005
    rbox(92, 385, 236, 340, z, z + 0.0005, M["paper"], 8, 0.0, "sheet")
    for i in range(6):
        a = math.radians(8)
        dy = -90 + i * 45
        rbox(92 - dy * math.sin(a), 385 + dy * math.cos(a), 190, 2, z + 0.0005, z + 0.0008, M["canvas"], 8, 0.0, "row")
    rbox(140, 1010, 18, 300, 0.0, 0.018, R.new_mat("pen", (0.05, 0.07, 0.18), 0.4), 25, 0.006, "pen")
    pcyl(690, 1135, 62, 0.0, 0.10, M["white"], 48, "mug")
    pcyl(690, 1135, 50, 0.10, 0.101, R.new_mat("coffee", (0.08, 0.04, 0.02), 0.2), 48, "coffee")
    # 무전기
    body = R.textured("radio_body", (0.018, 0.019, 0.021), (0.034, 0.035, 0.038), 40, rough=0.55, bump=0.05)
    face = R.new_mat("radio_face", (0.030, 0.031, 0.034), 0.62)
    rubber = R.new_mat("rubber", (0.012, 0.012, 0.012), 0.75)
    gloss = R.new_mat("bezel", (0.008, 0.008, 0.009), 0.22)
    lcd = R.new_mat("lcd", (0.20, 0.235, 0.17), 0.38)
    tick = R.new_mat("tick", (0.55, 0.55, 0.52), 0.5)
    led = bpy.data.materials.new("led")
    led.use_nodes = True
    lb = led.node_tree.nodes["Principled BSDF"]
    lb.inputs["Base Color"].default_value = (1.0, 0.05, 0.02, 1.0)
    lb.inputs["Emission Color"].default_value = (1.0, 0.05, 0.02, 1.0)
    lb.inputs["Emission Strength"].default_value = 4.0
    rot = RADIO[2]

    def part(dx, dy, w, h, z0, z1, m, bevel=0.002, name="radio", extra=0.0):
        cx, cy = radio_xy(dx, dy)
        return rbox(cx, cy, w, h, z0, z1, m, rot + extra, bevel, name)

    part(0, 0, 300, 600, 0.0, 0.085, body, 0.022, "radio_body")
    part(0, 10, 272, 560, 0.085, 0.088, face, 0.006, "radio_face")
    part(-85, -312, 74, 44, 0.0, 0.072, rubber, 0.012, "antenna_base")
    part(-85, -480, 46, 300, 0.008, 0.056, rubber, 0.021, "antenna")
    part(75, -316, 62, 40, 0.012, 0.076, rubber, 0.01, "top_knob")
    part(-160, -40, 22, 150, 0.018, 0.068, face, 0.008, "ptt")
    dx, dy, lw, lh = RADIO_LCD
    part(dx, dy, lw + 30, lh + 28, 0.088, 0.092, gloss, 0.004, "lcd_bezel")
    part(dx, dy, lw, lh, 0.092, 0.0925, lcd, 0.0, "lcd_glass")        # 비어 있는 표시창
    cx, cy = radio_xy(95, -262)
    R.cyl(X(cx), Y(cy), S(8), 0.088, 0.094, led, 16, name="led")
    for i in range(6):                                                 # 스피커 구멍 (가로 홈)
        part(0, -88 + i * 19, 200, 8, 0.088, 0.0884, M["dark"], 0.0, "grille")
    # 다이얼 손잡이: 홈이 있는 고무 손잡이 + 금속 뚜껑 + 표시 선, 둘레 눈금 (숫자 없음)
    kx, ky = radio_xy(0, 140)
    for k in range(19):
        ang = -135 + 15 * k
        ln = 18 if k % 3 == 0 else 11
        rr = 96 + ln / 2
        a = math.radians(ang)
        part(rr * math.sin(a), 140 - rr * math.cos(a), 4, ln, 0.088, 0.0884, tick, 0.0, "tick", extra=ang)
    BS.prism("dial_knob", BS.circle(S(80), 120, X(kx), Y(ky),
                                    wobble=lambda t: S(3.5) * max(0.0, math.cos(30 * t)) ** 0.5),
             0.088, 0.135, R.COLL[0], rubber, bevel=0.006, segs=3)
    BS.prism("dial_cap", BS.circle(S(56), 64, X(kx), Y(ky)), 0.135, 0.139, R.COLL[0], M["metal_dark"],
             bevel=0.003, segs=3)
    a = math.radians(-40)
    part(32 * math.sin(a), 140 - 32 * math.cos(a), 6, 36, 0.139, 0.1394, tick, 0.0, "dial_index", extra=-40)
    for bx in (-108, 108):                                             # 작은 버튼 둘
        cx, cy = radio_xy(bx, 262)
        R.cyl(X(cx), Y(cy), S(17), 0.088, 0.099, face, 24, name="button")


def sc_s_crate_note():
    """메모 놓인 나무 상자: 맵과 같은 나무 상자 모델을 위에서 (창고 바닥 위). 뚜껑 위 쪽지가 힌트 자리, 윗변에 압정."""
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.50, -0.48, M["floor"], 0, "floor")
    lay_asset("wooden_crate_02", 400, 640, 600, face="top", rot=4)
    x, y, w, h, rot, _, _ = HINTS["s_crate_note"]
    cx, cy = x + w / 2, y + h / 2
    z = surface_z(cx, cy)
    print("[inspect] 뚜껑 z %.3f" % z)
    hint_box("s_crate_note", z, z + 0.002, R.new_mat("note", (0.78, 0.72, 0.56), 0.9), 30, "note")
    a = math.radians(rot)                                  # 쪽지 윗변 가운데의 압정
    nx, ny = cx + math.sin(a) * (h / 2 + 16), cy - math.cos(a) * (h / 2 + 16)
    pcyl(nx, ny, 10, z + 0.002, z + 0.006, M["metal"], 16, "pin")


SCENES = {"workbench": sc_workbench, "c_photo": sc_c_photo, "c_clock": sc_c_clock,
          "w_toolchest": sc_w_toolchest, "s_calendar": sc_s_calendar, "v_portrait": sc_v_portrait,
          "c_guard_desk": sc_c_guard_desk, "s_crate_note": sc_s_crate_note}


# ---------------------------------------------------------------- 빛·카메라·렌더

def setup(scene):
    cam = bpy.data.objects.new("cam_" + scene.name, bpy.data.cameras.new("cam_" + scene.name))
    cam.data.type = "ORTHO"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.ortho_scale = H / 1000.0
    cam.data.clip_end = 10
    cam.location = (0, 0, 3.0)
    scene.collection.objects.link(cam)
    scene.camera = cam
    key = bpy.data.objects.new("key", bpy.data.lights.new("key_" + scene.name, "AREA"))
    key.data.shape = "DISK"
    key.data.size = 1.2
    key.data.energy = 50.0
    key.data.color = (1.0, 0.94, 0.85)
    key.location = (-0.7, 0.9, 1.6)
    key.rotation_euler = (math.radians(-28), math.radians(-22), 0)
    scene.collection.objects.link(key)
    fill = bpy.data.objects.new("fill", bpy.data.lights.new("fill_" + scene.name, "AREA"))
    fill.data.size = 2.0
    fill.data.energy = 9.0
    fill.data.color = (0.85, 0.9, 1.0)
    fill.location = (0.9, -0.8, 1.8)
    fill.rotation_euler = (math.radians(22), math.radians(25), 0)
    scene.collection.objects.link(fill)
    w = bpy.data.worlds.new("world_" + scene.name)
    if w.node_tree is None:
        w.use_nodes = True
    w.node_tree.nodes["Background"].inputs["Strength"].default_value = 0.03
    scene.world = w


ROOM_OF = {"c_clock": "corridor", "c_photo": "corridor", "c_guard_desk": "corridor",
           "w_toolchest": "workroom", "workbench": "workroom", "s_calendar": "storage", "s_crate_note": "storage",
           "v_portrait": "vault"}


def build(hid, scene):
    CUR[0] = scene
    R.make_materials(ROOM_OF.get(hid))         # 그 방 장면과 같은 재질 (벽·바닥·나무)
    R._M["dust"] = dust_material(0.30, 0.62, "dust")
    _, _, w, h, _, _, _ = HINTS[hid]
    R._M["dust_hint"] = dust_material(0.90, 0.98, "dust_hint",
                                      edge_soft=(HINT_SOFT / (w + 2 * HINT_PAD), HINT_SOFT / (h + 2 * HINT_PAD)))
    coll = bpy.data.collections.new(hid)
    scene.collection.children.link(coll)
    R.COLL[0] = coll
    DUST.clear()
    SCENES[hid]()
    for d in DUST:                     # 먼지 판끼리, 물건 위로 그림자를 만들지 않게
        d.visible_shadow = False
    setup(scene)


def render_one(hid, scene, out, samples):
    render.setup_gpu(scene)
    dusty = HINTS[hid][6]
    for d in DUST:
        d.hide_render = True
    render.apply_common(scene, W, H, alpha=False, samples=samples)
    render.render_to(scene, os.path.join(out, "obj_%s.png" % hid))
    if dusty:
        others = [o for o in scene.objects if o.type == "MESH" and o not in DUST]
        for d in DUST:
            d.hide_render = False
        for o in others:
            o.is_holdout = True
        render.apply_common(scene, W, H, alpha=True, samples=samples)
        render.render_to(scene, os.path.join(out, "obj_%s_dust.png" % hid))
        for o in others:
            o.is_holdout = False


def write_csv(ids):
    path = os.path.join(REPO, "art", "inspect", "inspect.csv")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    rows = {}
    if os.path.isfile(path):
        with open(path, newline="", encoding="utf-8-sig") as f:
            rows = {r["id"]: r for r in csv.DictReader(f)}
    for hid in ids:
        x, y, w, h, rot, style, _ = HINTS[hid]
        rows[hid] = dict(id=hid, hint_x=x, hint_y=y, hint_w=w, hint_h=h, rotate_deg=rot, style=style)
    with open(path, "w", newline="", encoding="utf-8") as f:
        wr = csv.DictWriter(f, INSPECT_HEADER, lineterminator="\n")
        wr.writeheader()
        for hid in [k for k in HINTS if k in rows] + sorted(k for k in rows if k not in HINTS):
            wr.writerow(rows[hid])
    print("[inspect] %s (%d줄)" % (path, len(rows)))


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser(prog="build_inspect.py")
    ap.add_argument("ids", nargs="*")
    ap.add_argument("--samples", type=int, default=96)
    ap.add_argument("--out", default=os.path.join(REPO, "art", "render"))
    ap.add_argument("--no-save", action="store_true")
    a = ap.parse_args(argv)
    ids = a.ids or list(HINTS)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    for i, hid in enumerate(ids):
        scene = bpy.context.scene if i == 0 else bpy.data.scenes.new(hid)
        scene.name = "obj_" + hid
        build(hid, scene)
        render_one(hid, scene, os.path.abspath(a.out), a.samples)
    write_csv(ids)
    if not a.no_save:
        bpy.context.preferences.filepaths.save_version = 0
        path = os.path.join(REPO, "art", "blender", "inspect.blend")
        bpy.ops.wm.save_as_mainfile(filepath=path, compress=True)
        print("[inspect] %s 저장" % path)


if __name__ == "__main__":
    main()
