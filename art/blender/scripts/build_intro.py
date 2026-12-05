"""타이틀 키아트 + 인트로 컷신 샷 6장 (이슈 #62): 블렌더 연출 렌더.

    blender -b --factory-startup -P art/blender/scripts/build_intro.py -- [ui_intro_1 ... ui_title_bg] [--samples 48]
        → art/render/ui_intro_1.png ~ ui_intro_6.png, ui_title_bg.png  (1080×1728 RGB, 글자 없음)
        → art/blender/intro.blend  (샷마다 장면 하나, 참고용)

- 같은 세계: 방 장면과 같은 Poly Haven 재질(build_rooms.pbr), 메인 금고(build_safe), 리깅 캐릭터(characters.blend).
- 카메라는 원근, 영화처럼 낮은 조명: 손전등·램프는 따뜻하게, 바깥·달빛은 차갑게, 얕은 피사계 심도.
- 아래 25%(y > 1300)는 자막 자리라 어둡고 단순하게, 주제는 가운데 60%. 타이틀은 위 22%(로고)·아래 22%(메뉴)를 비움.
- 렌더 뒤 화면 가장자리를 조금 어둡게(비네트) 하고, 회상 샷(2)은 색을 바래게 합니다 (finish).
"""

import argparse
import math
import os
import random
import sys

import bmesh
import bpy
import numpy as np
from mathutils import Euler, Matrix, Vector

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_rooms as R  # noqa: E402  (box, pbr, 재질)
import build_safe as BSF  # noqa: E402  (메인 금고 문·다이얼)
import build_sprites as SP  # noqa: E402  (리깅 캐릭터 붙이기·포즈)
import render  # noqa: E402

REPO = render.REPO
W, H = 1080, 1728
WARM = (1.0, 0.72, 0.42)       # 손전등·램프
COOL = (0.55, 0.68, 1.0)       # 달빛·새벽


# ---------------------------------------------------------------- 공통

def new_scene(name):
    scene = bpy.data.scenes.new(name)
    coll = bpy.data.collections.new(name + "_set")
    scene.collection.children.link(coll)
    R.COLL[0] = coll
    w = bpy.data.worlds.new("world_" + name)
    if w.node_tree is None:
        w.use_nodes = True
    w.node_tree.nodes["Background"].inputs["Color"].default_value = (0.02, 0.025, 0.04, 1)
    w.node_tree.nodes["Background"].inputs["Strength"].default_value = 0.3
    scene.world = w
    SP.VL[0] = scene.view_layers[0]
    return scene


def link(ob):
    R.COLL[0].objects.link(ob)
    return ob


def camera(scene, loc, target, lens=35.0, fstop=2.8, focus=None, shift=(0.0, 0.0)):
    cam = link(bpy.data.objects.new("cam", bpy.data.cameras.new("cam")))
    cam.location = loc
    d = Vector(target) - Vector(loc)
    cam.rotation_euler = d.to_track_quat("-Z", "Y").to_euler()
    cam.data.lens = lens
    cam.data.sensor_fit = "VERTICAL"
    cam.data.sensor_height = 36.0
    cam.data.shift_x, cam.data.shift_y = shift
    cam.data.clip_start = 0.02
    cam.data.dof.use_dof = fstop is not None
    if fstop:
        cam.data.dof.aperture_fstop = fstop
        cam.data.dof.focus_distance = focus if focus else d.length
    scene.camera = cam
    return cam


def light(kind, loc, target=None, color=(1, 1, 1), energy=100.0, size=0.5, spot=45.0, blend=0.4, name="light"):
    L = link(bpy.data.objects.new(name, bpy.data.lights.new(name, kind)))
    L.location = loc
    L.data.color = color
    L.data.energy = energy
    if kind == "AREA":
        L.data.size = size
    elif kind in ("POINT", "SPOT"):
        L.data.shadow_soft_size = size
    if kind == "SPOT":
        L.data.spot_size = math.radians(spot)
        L.data.spot_blend = blend
    if target is not None:
        L.rotation_euler = (Vector(target) - Vector(loc)).to_track_quat("-Z", "Y").to_euler()
    return L


def emit(name, color, strength):
    m = bpy.data.materials.new(name)
    if m.node_tree is None:
        m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = (*color, 1)
    b.inputs["Emission Color"].default_value = (*color, 1)
    b.inputs["Emission Strength"].default_value = strength
    return m


def haze(scene, x0, y0, z0, x1, y1, z1, density=0.02, color=(1, 1, 1)):
    """빛줄기가 보이게 하는 옅은 안개 상자 (부피)."""
    m = bpy.data.materials.new("haze")
    if m.node_tree is None:
        m.use_nodes = True
    nt = m.node_tree
    nt.nodes.remove(nt.nodes["Principled BSDF"])
    v = nt.nodes.new("ShaderNodeVolumePrincipled")
    v.inputs["Density"].default_value = density
    v.inputs["Color"].default_value = (*color, 1)
    nt.links.new(v.outputs["Volume"], nt.nodes["Material Output"].inputs["Volume"])
    ob = R.box(x0, y0, z0, x1, y1, z1, m, 0, "haze")
    ob.visible_shadow = False
    return ob


def mesh(name, fn, m, smooth=True):
    bm = bmesh.new()
    fn(bm)
    me = bpy.data.meshes.new(name)
    bm.to_mesh(me)
    bm.free()
    if smooth:
        for p in me.polygons:
            p.use_smooth = True
    me.materials.append(m)
    return link(bpy.data.objects.new(name, me))


def cylinder(name, r, depth, m, loc, rot=(0, 0, 0), r2=None, segs=24):
    ob = mesh(name, lambda b: bmesh.ops.create_cone(b, cap_ends=True, segments=segs, radius1=r,
                                                    radius2=r if r2 is None else r2, depth=depth), m)
    ob.location = loc
    ob.rotation_euler = rot
    return ob


def tube(name, pts, r, m):
    """점들을 잇는 굽은 관 (쇠지레 등)."""
    cu = bpy.data.curves.new(name, "CURVE")
    cu.dimensions = "3D"
    cu.bevel_depth = r
    cu.bevel_resolution = 4
    sp = cu.splines.new("NURBS")
    sp.points.add(len(pts) - 1)
    for p, q in zip(sp.points, pts):
        p.co = (*q, 1)
    sp.use_endpoint_u = True
    sp.order_u = min(4, len(pts))
    cu.materials.append(m)
    return link(bpy.data.objects.new(name, cu))


def ring(name, rad, r, m, loc, rot):
    """고리 (쇠사슬 한 마디): 닫힌 곡선에 두께."""
    cu = bpy.data.curves.new(name, "CURVE")
    cu.dimensions = "3D"
    cu.bevel_depth = r
    cu.bevel_resolution = 2
    sp = cu.splines.new("POLY")
    n = 14
    sp.points.add(n - 1)
    for i, p in enumerate(sp.points):
        a = 2 * math.pi * i / n
        p.co = (rad * 1.4 * math.cos(a), rad * math.sin(a), 0, 1)
    sp.use_cyclic_u = True
    cu.materials.append(m)
    ob = link(bpy.data.objects.new(name, cu))
    ob.location = loc
    ob.rotation_euler = rot
    return ob


# ---------------------------------------------------------------- 메인 금고 (build_safe 의 문 앞판 + 다이얼)

def safe_main(x, y, floor=0.0, yaw=0.0):
    """메인 금고를 세움: 문이 -y(카메라 쪽, yaw=0)를 봄. 반환: (뿌리 empty, 다이얼 가운데 월드 위치)."""
    v = BSF.VARIANTS["main"]
    M = BSF.materials(v)
    coll = bpy.data.collections.new("safe")
    R.COLL[0].children.link(coll)
    BSF.heavy_frame(coll, v, M)
    BSF.build_door_face(coll, v, M)
    BSF.build_knob(coll, M, v["door_z"])
    root = link(bpy.data.objects.new("safe_root", None))
    # 몸체: 문 둘레보다 조금 큰 상자, 뒤로 0.75m (문 좌표계: 다이얼 원점, +y 위, +z 앞)
    l, t, r, b = v["door"]
    pad = 0.07
    x0, x1 = (l - 400) / 1000 - pad, (r - 400) / 1000 + pad
    y0, y1 = (620 - b) / 1000 - pad, (620 - t) / 1000 + pad
    body = R.box(x0, y0, -0.75, x1, y1, -0.02, M["body"], 0.02, "safe_body")    # 문 좌표계 (부모 root 가 세움)
    for ob in list(coll.objects) + [body]:
        ob.parent = root
    if body.name not in coll.objects:
        R.COLL[0].objects.unlink(body)
        coll.objects.link(body)
    dial_h = -y0 + 0.08                              # 다리 8cm
    root.rotation_euler = (math.pi / 2, 0, yaw)
    root.location = (x, y, floor + dial_h)
    bpy.context.view_layer.update()
    SP.VL[0].update()
    return root, Vector((x, y, floor + dial_h)) + Euler((0, 0, yaw)).to_matrix() @ Vector((0, -v["door_z"] - 0.03, 0))


# ---------------------------------------------------------------- 캐릭터

def character(kind, x, y, yaw_deg, frame=0, side=False):
    """리깅 캐릭터를 붙이고 걸음 포즈 frame. 반환: build_sprites 의 dict (+ holder)."""
    SP.COLL[0] = R.COLL[0]
    c = SP.load_rigged(kind)
    holder = link(bpy.data.objects.new(kind + "_holder", None))
    holder.location = (x, y, 0)
    c["rig"].parent = holder
    c["rig"].rotation_euler = (0, 0, math.radians(yaw_deg))
    c["rig"].scale = (1, 1, 1)
    SP.pose_rigged(c, frame, side)
    fix_lamp(c)
    for o in c["rig"].children_recursive:
        if o.name.startswith("player_strap_top"):
            o.hide_render = True
    c["holder"] = holder
    return c


def fix_lamp(c):
    """pose_rigged 는 손전등을 rig 기준 위치로 놓으므로 holder 이동을 더해 다시 놓습니다."""
    SP.VL[0].update()
    rig = c["rig"]
    mw = rig.matrix_world
    w = rig.pose.bones["wrist.R"]
    f3 = rig.pose.bones["finger3-1.R"]
    c["lamp"].location = mw @ ((w.tail + f3.head) / 2)
    c["lamp"].rotation_euler = (math.radians(SP.LAMP_TILT), 0, rig.rotation_euler.z)
    c["lamp"].scale = (1, 1, 1)


def lamp_beam(c, energy=60.0, spot=34.0, color=WARM):
    """손전등 앞으로 스포트 빛 + 렌즈가 빛남."""
    lamp = c["lamp"]
    L = bpy.data.objects.new(c["kind"] + "_beam", bpy.data.lights.new(c["kind"] + "_beam", "SPOT"))
    link(L)
    L.data.energy = energy
    L.data.color = color
    L.data.spot_size = math.radians(spot)
    L.data.spot_blend = 0.55
    L.data.shadow_soft_size = 0.02
    L.parent = lamp
    L.location = (0, -0.16 if c["guard"] else -0.09, 0)
    L.rotation_euler = (math.radians(90), 0, 0)          # 빛(-Z) → 손전등 앞(-Y)
    c["lens"].data.materials[0] = emit("lens_on", (1.0, 0.85, 0.6), 30.0)
    return L


def aim_arm(c, side, upper, fore):
    """팔 방향을 아마추어 공간 벡터로 정함 (upper: 위팔, fore: 아래팔·손목)."""
    rig = c["rig"]
    for b in ("upperarm01.", "upperarm02."):
        SP.aim(rig, b + side, Vector(upper))
    for b in ("lowerarm01.", "lowerarm02.", "wrist."):
        SP.aim(rig, b + side, Vector(fore))
    SP.VL[0].update()


def aim_head(c, d):
    SP.aim(c["rig"], "head", Vector(d))
    SP.VL[0].update()


# ---------------------------------------------------------------- 샷

def shot_1():
    """밤 2시, 봉인된 공방 바깥: 젖은 골목, 쇠사슬 감긴 문, 판자로 막은 창, 가로등 하나, 비."""
    scene = new_scene("ui_intro_1")
    R.make_materials("storage")
    M = R._M
    wet = R.pbr("wet_ground", "garage_floor", tint=(0.35, 0.36, 0.4), rough=0.25, spec=0.6, vary=0.25)
    brick = R.pbr("facade", "painted_brick", tint=(0.42, 0.40, 0.38), sat=0.2, scale=0.8)
    R.box(-8, -12, -0.02, 8, 8, 0.0, wet, 0, "ground")
    R.box(-6, 3.0, 0.0, 6, 3.4, 9.0, brick, 0, "facade")
    R.box(-6, -12, 0.0, -3.2, 3.0, 5.0, R.pbr("side_wall", "plastered_wall_04", tint=(0.25, 0.26, 0.28)), 0, "alley_left")
    wood = M["wood_dark"]
    # 문: 판자 + 문틀, 쇠사슬 X 자, 자물쇠
    R.box(-0.75, 2.85, 0.0, 0.75, 3.02, 2.35, wood, 0.01, "door_frame")
    for i in range(6):
        R.box(-0.66 + i * 0.22, 2.80, 0.04, -0.47 + i * 0.22, 2.86, 2.22, wood, 0.006, "plank")
    chain_m = R.pbr("chain", "metal_plate_02", tint=(0.5, 0.48, 0.45), metal=1.0, rough=0.6)
    for s in (-1, 1):
        n = 16
        for i in range(n):
            t = i / (n - 1)
            x, z = -0.62 + 1.24 * t, 0.55 + 1.25 * (t if s > 0 else 1 - t)
            ring("chain_link", 0.05, 0.013, chain_m, (x, 2.77, z),
                 (math.radians(90 if i % 2 else 0), math.atan2(1.25 * s, 1.24), 0))
    R.box(-0.07, 2.70, 1.05, 0.07, 2.78, 1.22, chain_m, 0.01, "padlock")
    # 판자로 막은 창 둘
    for wx in (-2.3, 1.6):
        R.box(wx, 2.95, 1.3, wx + 1.1, 3.02, 2.4, R.new_mat("win_dark", (0.01, 0.012, 0.015), 0.4), 0, "window")
        R.box(wx - 0.08, 2.88, 1.22, wx + 1.18, 2.96, 1.30, wood, 0.005, "sill")
        for k, ang in enumerate((-18, 12, -6)):
            pl = R.box(-0.68, -0.05, -0.07, 0.68, 0.0, 0.07, wood, 0.006, "board")
            pl.location = (wx + 0.55, 2.90 - k * 0.012, 1.55 + k * 0.33)
            pl.rotation_euler = (0, math.radians(ang), 0)
    # 가로등 (오른쪽 앞): 기둥, 등, 아래로 퍼지는 빛
    pole = R.new_mat("pole", (0.02, 0.022, 0.025), 0.5, 0.6)
    cylinder("pole", 0.06, 4.6, pole, (2.6, 1.2, 2.3))
    cylinder("arm", 0.03, 0.8, pole, (2.25, 1.2, 4.5), rot=(0, math.radians(90), 0))
    cylinder("lamp_head", 0.10, 0.18, emit("lamp_glass", (1.0, 0.78, 0.45), 25.0), (1.88, 1.2, 4.42), r2=0.18)
    light("SPOT", (1.88, 1.2, 4.3), (0.9, 2.0, 0.0), (1.0, 0.75, 0.45), 2600.0, 0.1, 80.0, 0.8, "street")
    # 달빛 (차가운, 왼쪽 위 뒤에서)
    sun = light("SUN", (0, 0, 10), None, COOL, 1.1, name="moon")
    sun.rotation_euler = (math.radians(40), math.radians(-25), math.radians(200))
    sun.data.angle = math.radians(3)
    # 비: 가는 줄기 (화면 앞쪽 공간에 흩뿌림)
    rain = emit("rain", (0.7, 0.8, 1.0), 0.22)
    rnd = random.Random(2)
    for i in range(520):
        x, y, z = rnd.uniform(-3.5, 4.5), rnd.uniform(-4.0, 2.8), rnd.uniform(0.0, 5.5)
        cylinder("rain", 0.0011, rnd.uniform(0.10, 0.22), rain, (x, y, z), rot=(math.radians(6), math.radians(4), 0), segs=4)
    # 물웅덩이 반사가 잘 보이게 아주 옅은 안개
    haze(scene, -3.2, -3, 0, 4, 3, 5.5, 0.012, (0.8, 0.85, 1.0))
    camera(scene, (0.7, -4.4, 1.05), (0.15, 3.0, 1.45), lens=30.0, fstop=4.0, focus=7.4, shift=(0.0, -0.02))
    return scene


def shot_3():
    """안쪽 방의 메인 금고: 어둠 속 큰 금고, 먼지, 위에서 비스듬히 떨어지는 빛 한 줄기."""
    scene = new_scene("ui_intro_3")
    R.make_materials("vault")
    M = R._M
    R.box(-5, -5, -0.02, 5, 5, 0.0, M["floor"], 0, "floor")
    R.box(-5, 1.2, 0.0, 5, 1.5, 4.0, M["plaster"], 0, "back_wall")
    R.box(-5, -5, 0.0, -2.2, 1.2, 4.0, M["plaster"], 0, "left_wall")
    R.box(-5, 1.18, 0.0, 5, 1.2, 0.9, M["wainscot"], 0, "wainscot")
    root, dial = safe_main(0.0, 0.55)
    # 빛줄기: 높은 창(화면 밖 왼쪽 위)에서 금고 다이얼 쪽으로
    light("SPOT", (-2.0, -0.6, 3.6), (0.05, 0.4, 0.95), (0.75, 0.82, 1.0), 1800.0, 0.05, 9.0, 0.25, "shaft")
    light("AREA", (1.5, -2.5, 2.0), (0, 0.5, 0.8), (0.4, 0.5, 0.8), 8.0, 2.0, name="fill")
    haze(scene, -2.2, -3.0, 0, 3.0, 1.2, 3.8, 0.06, (1, 1, 1))
    dust = emit("dust", (0.9, 0.9, 1.0), 0.7)
    rnd = random.Random(3)
    for i in range(260):
        t = rnd.random()
        p = Vector((-2.0, -0.6, 3.6)).lerp(Vector((0.05, 0.4, 0.95)), t) + Vector(
            (rnd.gauss(0, 0.12), rnd.gauss(0, 0.12), rnd.gauss(0, 0.12)))
        mesh("dust", lambda b: bmesh.ops.create_icosphere(b, subdivisions=1, radius=rnd.uniform(0.0012, 0.003)), dust).location = p
    camera(scene, (-0.8, -2.7, 0.62), (0.0, 0.5, 0.95), lens=35.0, fstop=2.8, shift=(0.0, -0.10))
    return scene


def shot_2():
    """회상: 작업대 위 작은 금고 다이얼에 노인의 손, 옆에 청진기. 따뜻한 램프빛, 바랜 색 (finish 에서)."""
    scene = new_scene("ui_intro_2")
    R.make_materials("workroom")
    M = R._M
    bench_z = 0.9
    R.box(-2, -1.5, bench_z - 0.06, 2, 1.0, bench_z, M["wood_light"], 0.01, "bench_top")
    R.box(-3, 0.9, 0.0, 3, 1.1, 3.0, R.pbr("wall2", "plastered_wall_04", tint=(0.35, 0.3, 0.25)), 0, "wall")
    # 작은 금고 (build_safe small 문 + 다이얼, 0.45 배)
    v = BSF.VARIANTS["small"]
    SM = BSF.materials(v)
    coll = bpy.data.collections.new("small_safe")
    R.COLL[0].children.link(coll)
    BSF.build_door_face(coll, v, SM)
    BSF.build_knob(coll, SM, v["door_z"])
    root = link(bpy.data.objects.new("small_root", None))
    l, t, r, b = v["door"]
    body = R.box((l - 400) / 1000 - 0.04, (620 - b) / 1000 - 0.04, -0.7, (r - 400) / 1000 + 0.04,
                 (620 - t) / 1000 + 0.04, -0.01, SM["body"], 0.02, "small_body")
    for ob in list(coll.objects) + [body]:
        ob.parent = root
    k = 0.45
    root.scale = (k, k, k)
    root.rotation_euler = (math.pi / 2, 0, math.radians(18))
    dial = Vector((0.05, 0.35, bench_z + (b - 620) / 1000 * k + 0.0))
    root.location = dial
    # 청진기: 금고 왼쪽 앞 작업대 위
    st_root = link(bpy.data.objects.new("steth_root", None))
    st_root.location = (-0.42, 0.02, bench_z)
    st_root.rotation_euler = (0, 0, math.radians(-25))
    BSF.stethoscope(coll, SM, st_root)
    SP.VL[0].update()
    # 노인의 손 (경비원 모델): 금고 오른쪽 앞에 서서 오른손을 다이얼에
    c = character("guard", 0.0, 0.0, 120.0)
    aim_arm(c, "R", (-0.25, -0.75, -0.35), (-0.15, -0.95, 0.05))
    grip = c["rig"].matrix_world @ c["rig"].pose.bones["finger3-1.R"].head
    target = dial + Euler((0, 0, math.radians(18))).to_matrix() @ Vector((0.07, -0.06, 0.0))
    c["holder"].location += target - grip
    sleeve = R.pbr("cardigan", "plastered_wall_04", color=(0.16, 0.10, 0.06), normal=2.0, scale=0.15)
    rig = c["rig"]
    SP.VL[0].update()
    for b0, b1, r0, r1 in (("lowerarm01.R", "wrist.R", 0.052, 0.046), ("upperarm01.R", "lowerarm01.R", 0.06, 0.055)):
        p0 = rig.matrix_world @ rig.pose.bones[b0].head
        p1 = rig.matrix_world @ rig.pose.bones[b1].head
        if b1 == "wrist.R":
            p1 = p1.lerp(p0, 0.18)
        mid, d = (p0 + p1) / 2, (p1 - p0)
        sl = cylinder("sleeve", r0, d.length, sleeve, mid, r2=r1)
        sl.rotation_euler = d.to_track_quat("Z", "Y").to_euler()
        sl.modifiers.new("sub", "SUBSURF").levels = 1
    c["lamp"].hide_render = True
    for o in c["lamp"].children:
        o.hide_render = True
    light("POINT", (-0.55, -0.2, bench_z + 0.6), None, (1.0, 0.58, 0.26), 70.0, 0.2, name="lamp")
    light("AREA", (0.8, -1.2, 1.6), (0.05, 0.3, 1.0), (1.0, 0.8, 0.6), 3.0, 1.0, name="fill")
    scene.world.node_tree.nodes["Background"].inputs["Strength"].default_value = 0.05
    camera(scene, (-0.45, -0.95, bench_z + 0.38), (0.06, 0.30, bench_z + 0.16), lens=45.0, fstop=2.0)
    return scene


def tool_mats():
    steel = R.pbr("steel", "metal_plate_02", tint=(0.55, 0.55, 0.55), metal=1.0, rough=0.7)
    red = R.pbr("red_paint", "metal_plate_02", tint=(0.55, 0.06, 0.04), metal=0.3)
    return steel, red


def shot_4():
    """해체 업자: 새벽 전 푸른 빛이 드는 창고 바닥에 늘어놓은 쇠지레·절단기·큰 망치."""
    scene = new_scene("ui_intro_4")
    R.make_materials("storage")
    M = R._M
    R.box(-8, -8, -0.02, 8, 8, 0.0, M["floor"], 0, "floor")
    R.box(-8, 1.6, 0.0, 8, 1.8, 3.0, M["plaster"], 0, "wall")
    scene.world.node_tree.nodes["Background"].inputs["Strength"].default_value = 0.04
    steel, red = tool_mats()
    grip = R.new_mat("grip", (0.02, 0.02, 0.02), 0.6)
    # 쇠지레 둘 (한쪽 끝이 굽음)
    for (x, y, ang, L) in ((-0.35, 0.10, 12, 0.95), (0.05, -0.18, -8, 0.8)):
        rot = Euler((0, 0, math.radians(ang))).to_matrix()
        pts = [Vector((0, 0, 0.012)), Vector((L * 0.85, 0, 0.012)), Vector((L, 0.03, 0.02)), Vector((L + 0.04, 0.10, 0.03))]
        tube("crowbar", [tuple(Vector((x, y, 0)) + rot @ p) for p in pts], 0.012, red)
    # 볼트 절단기: 긴 손잡이 둘 + 날
    for side in (-1, 1):
        tube("cutter_handle", [(0.35, 0.35 + side * 0.03, 0.02), (0.75, 0.42 + side * 0.10, 0.02), (1.05, 0.48 + side * 0.15, 0.02)],
             0.013, grip)
    R.box(0.18, 0.30, 0.0, 0.36, 0.40, 0.04, steel, 0.008, "cutter_jaw")
    # 큰 망치
    cylinder("sledge_handle", 0.018, 0.85, R.pbr("hickory", "dark_wood", color=(0.35, 0.22, 0.12)), (-0.55, -0.45, 0.02),
             rot=(0, math.radians(90), math.radians(-30)))
    R.box(-0.18, -0.30, 0.0, -0.06, -0.10, 0.10, steel, 0.01, "sledge_head").rotation_euler = (0, 0, math.radians(-30))
    # 장갑 대신 체인 한 줄
    for i in range(10):
        ring("chain", 0.03, 0.008, steel, (-0.9 + i * 0.07, 0.45, 0.01), (0, math.radians(90 if i % 2 else 0), 0))
    # 창 (왼쪽 위 밖): 차가운 새벽빛 + 창살 그림자
    light("AREA", (-2.2, 0.3, 2.4), (0.0, 0.1, 0.0), (0.45, 0.6, 1.0), 260.0, 0.6, name="dawn")
    bars = R.new_mat("bars", (0.01, 0.01, 0.01), 0.8)
    for i in range(4):
        R.box(-1.6, -0.6 + i * 0.35, 1.6, -1.55, -0.57 + i * 0.35, 2.6, bars, 0, "bar").visible_camera = False
    R.box(-1.6, -0.6, 2.08, -1.55, 0.6, 2.12, bars, 0, "bar_h").visible_camera = False
    haze(scene, -2.5, -2, 0, 2, 1.6, 2.8, 0.03, (0.8, 0.85, 1.0))
    camera(scene, (0.45, -0.85, 0.42), (0.15, 0.2, 0.0), lens=30.0, fstop=2.2, shift=(0.0, 0.12))
    return scene


def corridor_set(length=9.0, half=1.15):
    R.make_materials("corridor")
    M = R._M
    R.box(-half, -2, -0.02, half, length, 0.0, M["floor"], 0, "floor")
    R.box(-half - 0.2, -2, 0, -half, length, 2.9, M["plaster"], 0, "wall_l")
    R.box(half, -2, 0, half + 0.2, length, 2.9, M["plaster"], 0, "wall_r")
    R.box(-half, -2, 0, -half + 0.02, length, 0.9, M["wainscot"], 0, "wains_l")
    R.box(half - 0.02, -2, 0, half, length, 0.9, M["wainscot"], 0, "wains_r")
    R.box(-half - 0.2, length, 0, half + 0.2, length + 0.2, 2.9, M["plaster"], 0, "end_wall")
    R.box(-half - 0.2, -2, 2.9, half + 0.2, length + 0.2, 3.0, R.new_mat("ceiling", (0.02, 0.02, 0.02), 0.9), 0, "ceiling")
    return M


def shot_5():
    """복도의 경비원: 손전등 든 경비원이 걸어옴. 앞쪽 문틀 뒤에 숨은 주인공 어깨."""
    scene = new_scene("ui_intro_5")
    M = corridor_set()
    # 앞쪽 왼쪽 문틀 (주인공이 숨은 곳)
    R.box(-1.15, 0.25, 0.0, -0.98, 0.40, 2.2, M["wood_dark"], 0.01, "door_jamb")
    g = character("guard", 0.15, 5.6, 0.0, frame=1)
    lamp_beam(g, 700.0, 26.0)
    t = character("player", -0.62, 0.30, 150.0)
    aim_head(t, (0.25, 0.4, 0.9))
    t["lamp"].hide_render = True
    for o in t["lamp"].children:
        o.hide_render = True
    light("POINT", (0.0, 8.5, 2.6), None, COOL, 60.0, 0.3, name="far_window")
    haze(scene, -1.15, -1.5, 0, 1.15, 9, 2.9, 0.08, (1, 1, 1))
    camera(scene, (-0.45, -1.1, 1.3), (0.15, 5.6, 1.15), lens=40.0, fstop=2.2, focus=6.7, shift=(0.0, -0.06))
    return scene


def shot_6():
    """주인공: 손전등을 켜고 다이얼 쪽으로 손을 뻗음, 얼굴은 반만 빛."""
    scene = new_scene("ui_intro_6")
    R.make_materials("vault")
    M = R._M
    R.box(-4, -4, -0.02, 4, 4, 0.0, M["floor"], 0, "floor")
    R.box(-4, 1.3, 0.0, 4, 1.5, 3.5, M["plaster"], 0, "back_wall")
    root, dial = safe_main(0.0, 0.55)
    t = character("player", -0.12, -0.38, 180.0)
    # 오른손 손전등은 다이얼을 비추고, 왼손은 다이얼로 뻗음 (모델 공간: 앞 = -y, 다이얼은 앞 아래)
    aim_arm(t, "R", (-0.2, -0.6, -0.75), (0.05, -0.85, -0.35))
    aim_arm(t, "L", (0.15, -0.65, -0.7), (0.0, -0.9, -0.35))
    aim_head(t, (0.0, -0.55, 0.85))
    fix_lamp(t)
    lamp_beam(t, 40.0, 28.0)
    light("AREA", (dial.x - 0.05, dial.y - 0.15, dial.z + 0.05), (t["holder"].location.x, -0.4, 1.45), WARM, 10.0, 0.3,
          name="bounce")
    light("AREA", (-1.2, 1.0, 2.2), (-0.2, -0.4, 1.4), COOL, 30.0, 1.0, name="rim")
    camera(scene, (1.35, -0.95, 1.12), (-0.18, 0.02, 0.98), lens=30.0, fstop=2.8, focus=1.6, shift=(0.0, -0.06))
    return scene


def shot_title():
    """타이틀: 주인공이 손전등으로 메인 금고 다이얼을 비추고, 뒤쪽 열린 문틈에 경비원 손전등 빛."""
    scene = new_scene("ui_title_bg")
    R.make_materials("vault")
    M = R._M
    R.box(-4, -4, -0.02, 4, 6, 0.0, M["floor"], 0, "floor")
    R.box(-4, 1.3, 0.0, 4, 1.5, 3.5, M["plaster"], 0, "back_wall")
    R.box(-2.4, -4, 0.0, -2.2, 0.2, 3.5, M["plaster"], 0, "left_wall_a")       # 왼쪽 벽: 문 자리(y 0.2~1.1)만 빔
    R.box(-2.4, 1.1, 0.0, -2.2, 6, 3.5, M["plaster"], 0, "left_wall_b")
    R.box(-2.4, 0.2, 2.2, -2.2, 1.1, 3.5, M["plaster"], 0, "lintel")
    door = R.box(0.0, 0.0, 0.0, 0.05, 0.9, 2.18, M["wood_dark"], 0.01, "door_ajar")      # 경첩 = y 1.1 쪽
    door.location = (-2.3, 0.2, 0.0)
    door.rotation_euler = (0, 0, math.radians(-14))
    safe_root, dial = safe_main(0.35, 0.75)
    t = character("player", -0.35, -0.35, 200.0)
    aim_arm(t, "R", (-0.2, -0.8, -0.45), (0.1, -0.95, 0.15))
    aim_head(t, (0.15, -0.6, 0.8))
    fix_lamp(t)
    lamp_beam(t, 220.0, 18.0)
    # 문틈으로 들어오는 경비원 손전등 빛 (보이지 않는 광원)
    light("SPOT", (-3.4, 0.75, 1.25), (-0.4, -0.5, 0.0), WARM, 2500.0, 0.03, 14.0, 0.3, "guard_beam")
    light("AREA", (1.6, -1.6, 2.4), (0.2, 0.5, 1.0), COOL, 12.0, 1.5, name="moon_fill")
    haze(scene, -3.6, -3, 0, 3, 1.3, 3.4, 0.07, (1, 1, 1))
    camera(scene, (0.35, -2.9, 1.15), (-0.4, 0.4, 0.95), lens=30.0, fstop=2.8, focus=3.0, shift=(0.0, -0.02))
    return scene


SHOTS = {"ui_intro_1": shot_1, "ui_intro_2": shot_2, "ui_intro_3": shot_3, "ui_intro_4": shot_4,
         "ui_intro_5": shot_5, "ui_intro_6": shot_6, "ui_title_bg": shot_title}


# ---------------------------------------------------------------- 렌더·마무리

def finish(path, fade=False):
    """비네트(가장자리 어둡게), 회상은 바랜 색."""
    im = bpy.data.images.load(path, check_existing=False)
    w, h = im.size
    a = np.empty(w * h * 4, np.float32)
    im.pixels.foreach_get(a)
    a = a.reshape(h, w, 4)
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    u, v = xx / w - 0.5, yy / h - 0.5
    vig = 1.0 - 0.55 * np.clip((u * u * 1.6 + v * v) - 0.05, 0, 1)
    rgb = a[..., :3] * vig[..., None]
    if fade:
        lum = rgb @ np.array([0.30, 0.59, 0.11], np.float32)
        rgb = 0.55 * rgb + 0.45 * lum[..., None] * np.array([1.08, 0.95, 0.75], np.float32)
        rgb = 0.04 + 0.9 * rgb
    a[..., :3] = np.clip(rgb, 0, 1)
    im.pixels.foreach_set(a.ravel())
    im.filepath_raw = path
    im.file_format = "PNG"
    im.save()
    bpy.data.images.remove(im)


def render_shot(scene, out, samples):
    render.setup_gpu(scene)
    render.apply_common(scene, W, H, alpha=False, samples=samples)
    scene.render.use_compositing = False
    scene.view_settings.view_transform = "AgX"
    scene.view_settings.look = "AgX - Medium High Contrast" if "AgX - Medium High Contrast" in [
        i.identifier for i in bpy.types.ColorManagedViewSettings.bl_rna.properties["look"].enum_items] else "None"
    scene.cycles.use_denoising = True
    path = os.path.join(out, scene.name + ".png")
    render.render_to(scene, path)
    finish(path, fade=scene.name == "ui_intro_2")
    print("[intro] %s" % path)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser(prog="build_intro.py")
    ap.add_argument("ids", nargs="*")
    ap.add_argument("--samples", type=int, default=48)
    ap.add_argument("--out", default=os.path.join(REPO, "art", "render"))
    ap.add_argument("--no-save", action="store_true")
    a = ap.parse_args(argv)
    ids = a.ids or list(SHOTS)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    R.HQ[0] = os.path.isdir(R.ASSET_DIR)
    for sid in ids:
        scene = SHOTS[sid]()
        render_shot(scene, os.path.abspath(a.out), a.samples)
    if not a.no_save:
        bpy.context.preferences.filepaths.save_version = 0
        bpy.ops.wm.save_as_mainfile(filepath=os.path.join(REPO, "art", "blender", "intro.blend"), compress=True)


if __name__ == "__main__":
    main()
