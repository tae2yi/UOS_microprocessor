"""플레이어·경비원 스프라이트 시트 (interface-contract §3.3).

    blender -b --factory-startup -P art/blender/scripts/build_sprites.py -- [player] [guard] [--samples 64]
        → art/render/spr_player.png, spr_guard.png  (960×768 RGBA, 칸 192×192) + 노멀맵 _n (같은 알파)
        → art/map/lens.csv  (서 있기 프레임에서 손전등 렌즈가 찍히는 칸 픽셀, 두 스프라이트 × 방향 4개)
        → art/blender/sprites.blend  (장면 spr_player, spr_guard. 참고용)

- 모델: art/blender/characters.blend(build_characters.py, MakeHuman 리깅 캐릭터, 이슈 #40)가 있으면 그것을 포즈해 렌더하고,
  없거나 --simple 이면 아래의 직접 지은 모델을 씁니다.
- 칸: 열 0 서 있기, 1~4 걷기 / 행 0 아래(월드 −Y), 1 왼쪽(−X), 2 오른쪽(+X), 3 위(+Y). 게임 좌표 기준 방향이라
  카메라 B 가 20° 돌아가 있어 화면에서는 비스듬히 보입니다 (contract §3.3).
- 기준점: 발바닥 가운데가 칸 안 (96, 172). 카메라는 방 그림과 같은 카메라 B (정사영, rotation_euler (40°, 0, 20°),
  1m = 95px, render.CAM_B_*).
- 모델 기준: docs/reference/characters/thief_turnaround.jpg, guard_turnaround.jpg (README "캐릭터 턴어라운드").
  도둑은 약 7등신(흑갈색 단발, 남색 후드 모자 내림, 검은 작은 배낭, 검은 바지·운동화, 오른손 작은 손전등),
  경비원은 다부진 체격(회색 반팔 제복, 짙은 회색 바지, 납작한 정모, 검은 벨트·주머니, 오른손 큰 손전등).
- 실제 사람 치수로 만들고 root 배율(SCALE)로 키를 맞춥니다. 관절: 엉덩이·무릎·발목, 어깨·팔꿈치.
  다리를 벌리거나 굽힌 프레임은 디딘 발이 바닥에 닿도록 몸을 낮춰서 걸을 때 위아래로 출렁입니다.
- 빛은 월드에 고정(방향과 상관없이 같은 쪽에서)이고 중립. 발밑 그림자는 넣지 않습니다 (앱이 타원으로).
- 기준점 아래 여유가 19px 이지만 카메라가 돌아가 있어 옆 걸음의 +X 쪽 발이 14px 까지 내려옵니다. 두 발을 붙여 세우고 신발 앞코를 짧게 하고,
  앞·뒤 방향 걷기는 엉덩이와 무릎을 같이 굽혀 발을 제자리에서 번갈아 들어 올립니다.
"""

import argparse
import csv
import math
import os
import sys
import tempfile

import bmesh
import bpy
import numpy as np
from bpy_extras.object_utils import world_to_camera_view
from mathutils import Euler, Quaternion, Vector

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render  # noqa: E402

REPO = render.REPO
CELL = 192
ANCHOR = (96, 172)      # 12/05 제안 (PR #47): 192칸에서 발 아래 여유 19px, 머리 위 40px
COLS, ROWS = 5, 4
DIRECTIONS = [("down", 0.0), ("left", -90.0), ("right", 90.0), ("up", 180.0)]   # 행 순서, Z 회전
SCALE = {"player": 1.17, "guard": 1.11}   # 실제 치수 → 스프라이트 (카메라 B 에서 키 도둑 약 140px, 경비원 약 144px)
SWING = 20.0            # 옆 방향 걷기 엉덩이 흔들림 (도). 카메라 B 에서 +X 쪽 발이 기준점 아래 14px 까지 내려옴
KNEE_BACK = 22.0        # 옆 방향 걷기에서 뒤 다리 무릎 굽힘
ARM_SWING = 22.0
LIFT_HIP, LIFT_KNEE = 24.0, 48.0   # 앞·뒤 방향 걷기: 드는 다리 (발이 약 7cm 거의 제자리에서 올라감)
LAMP_HOLD = {False: (-6.0, -30.0), True: (-4.0, -24.0)}   # 손전등 든 오른팔 (어깨, 팔꿈치): 도둑, 경비원
LAMP_TILT = 12.0        # 손전등이 수평에서 아래로 기운 각도


# ---------------------------------------------------------------- 재질·도형

def mat(name, color, rough=0.7, metal=0.0):
    m = bpy.data.materials.new(name)
    if m.node_tree is None:
        m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = tuple(color) + (1.0,)
    b.inputs["Roughness"].default_value = rough
    b.inputs["Metallic"].default_value = metal
    return m


def _parent(ob, parent):
    """만들 때 준 위치는 월드 좌표. 관절(빈 물체)은 만들 때 회전이 없으므로 부모들의 위치만 빼면 됨."""
    if parent is None:
        return
    off = [0.0, 0.0, 0.0]
    p = parent
    while p is not None:
        for i in range(3):
            off[i] += p.location[i]
        p = p.parent
    ob.parent = parent
    ob.location = tuple(ob.location[i] - off[i] for i in range(3))


def _finish(ob, m, parent, smooth=True):
    ob.data.materials.append(m)
    if smooth:
        for p in ob.data.polygons:
            p.use_smooth = True
    for c in list(ob.users_collection):
        c.objects.unlink(ob)
    COLL[0].objects.link(ob)
    _parent(ob, parent)
    return ob


COLL = [None]


def sphere(loc, r, m, parent=None, scale=(1, 1, 1)):
    bpy.ops.mesh.primitive_uv_sphere_add(radius=r, location=loc, segments=24, ring_count=12)
    ob = bpy.context.active_object
    ob.scale = scale
    return _finish(ob, m, parent)


def cylinder(loc, r, depth, m, parent=None, rot=(0, 0, 0), scale=(1, 1, 1), verts=20):
    bpy.ops.mesh.primitive_cylinder_add(radius=r, depth=depth, location=loc, rotation=rot, vertices=verts)
    ob = bpy.context.active_object
    ob.scale = scale
    _finish(ob, m, parent)
    md = ob.modifiers.new("bevel", "BEVEL")
    md.width = min(r * 0.4, 0.02)
    md.segments = 2
    md.harden_normals = True
    return ob


def cube(loc, size, m, parent=None, bevel=0.02):
    bpy.ops.mesh.primitive_cube_add(size=1.0, location=loc)
    ob = bpy.context.active_object
    ob.scale = size
    _finish(ob, m, parent)
    if bevel:
        md = ob.modifiers.new("bevel", "BEVEL")
        md.width = bevel
        md.segments = 3
        md.harden_normals = True
    return ob


def empty(name, loc, parent=None):
    e = bpy.data.objects.new(name, None)
    e.location = loc
    COLL[0].objects.link(e)
    _parent(e, parent)
    return e


# ---------------------------------------------------------------- 캐릭터
# 실제 사람 치수(m)로 만들고 root 배율(SCALE)로 키를 계약 값(약 110px)에 맞춥니다.
# 정면(아래 행)이 -y, 캐릭터의 오른쪽이 -x. 관절은 빈 물체이고, 팔다리는 관절의 자식이라 관절을 돌리면 움직입니다.
# 기준점 아래 여유가 8px(배율 포함 바닥 깊이 약 11cm)뿐이라 두 발을 붙여 세우고 신발 앞코를 짧게 둡니다.

def cone(loc, r_bot, r_top, depth, m, parent=None, rot=(0, 0, 0), scale=(1, 1, 1), verts=24):
    bpy.ops.mesh.primitive_cone_add(radius1=r_bot, radius2=r_top, depth=depth, location=loc, rotation=rot,
                                    vertices=verts)
    ob = bpy.context.active_object
    ob.scale = scale
    _finish(ob, m, parent)
    md = ob.modifiers.new("bevel", "BEVEL")
    md.width = min(r_top, r_bot) * 0.35
    md.segments = 2
    md.harden_normals = True
    return ob


def limb(x, y, z_top, z_bot, r_top, r_bot, m, parent, scale=(1, 1, 1)):
    """세로로 선 팔다리 토막 (위아래 굵기가 다름)."""
    return cone((x, y, (z_top + z_bot) / 2), r_bot, r_top, z_top - z_bot, m, parent, scale=scale)


def hair_shell(loc, r, m, parent, scale=(1, 1, 1), face=(-0.30, 0.30), bottom=-0.85):
    """머리 위·뒤·옆을 덮는 껍데기. 얼굴 앞 아래쪽(y < face[0]·r 이고 z < face[1]·r)과 bottom 아래를 잘라 냄."""
    bpy.ops.mesh.primitive_uv_sphere_add(radius=r, location=loc, segments=32, ring_count=16)
    ob = bpy.context.active_object
    bm = bmesh.new()
    bm.from_mesh(ob.data)
    kill = [v for v in bm.verts if (v.co.y < face[0] * r and v.co.z < face[1] * r) or v.co.z < bottom * r]
    bmesh.ops.delete(bm, geom=kill, context="VERTS")
    bm.to_mesh(ob.data)
    bm.free()
    ob.scale = scale
    md = ob.modifiers.new("solid", "SOLIDIFY")
    md.thickness = r * 0.08
    md.offset = 1.0
    return _finish(ob, m, parent)


def materials(guard):
    return dict(
        skin=mat("skin", (0.70, 0.41, 0.29) if guard else (0.74, 0.47, 0.34), 0.55),
        hair=mat("hair", (0.035, 0.022, 0.015) if guard else (0.030, 0.020, 0.015), 0.45),
        top=mat("top", (0.16, 0.163, 0.172) if guard else (0.014, 0.016, 0.042), 0.8),
        top_dark=mat("top_dark", (0.09, 0.092, 0.10) if guard else (0.009, 0.010, 0.028), 0.8),
        pants=mat("pants", (0.040, 0.043, 0.052) if guard else (0.020, 0.020, 0.024), 0.75),
        shoe=mat("shoe", (0.012, 0.012, 0.012) if guard else (0.022, 0.024, 0.034), 0.4 if guard else 0.7),
        sole=mat("sole", (0.02, 0.02, 0.02) if guard else (0.32, 0.32, 0.32), 0.7),
        cap=mat("cap", (0.075, 0.077, 0.085), 0.6),
        black=mat("black", (0.012, 0.012, 0.013), 0.5),
        metal=mat("metal", (0.025, 0.025, 0.027), 0.35, 0.6),
        silver=mat("silver", (0.60, 0.60, 0.60), 0.3, 1.0),
        lens=mat("lens", (0.75, 0.75, 0.70), 0.15),
        eye=mat("eye", (0.01, 0.008, 0.006), 0.3),
    )


# 치수표 (m). x 는 몸 가운데에서 바깥쪽, 오른쪽 = -x
DIMS = {
    "player": dict(leg_x=0.032, ankle=0.07, knee=0.46, hip=0.86, thigh_r=(0.056, 0.046), shin_r=(0.043, 0.034),
                   shoe=(0.070, -0.068, 0.068, 0.08), sh_x=0.175, sh_z=1.36, upper=0.28, fore=0.25,
                   arm_r=(0.052, 0.045, 0.040), hand_r=0.038),
    "guard": dict(leg_x=0.035, ankle=0.075, knee=0.47, hip=0.87, thigh_r=(0.070, 0.063), shin_r=(0.061, 0.056),
                  shoe=(0.070, -0.070, 0.070, 0.085), sh_x=0.245, sh_z=1.41, upper=0.26, fore=0.25,
                  arm_r=(0.078, 0.058, 0.047), hand_r=0.05),
}


def build_character(kind):
    """반환: 관절과 길이를 담은 dict (pose 가 씀)."""
    guard = kind == "guard"
    M = materials(guard)
    D = DIMS[kind]
    root = empty("root", (0, 0, 0))
    body = empty("body", (0, 0, 0), root)          # 출렁임용
    j = dict(root=root, body=body, guard=guard, thigh=D["hip"] - D["knee"], shin=D["knee"] - D["ankle"])
    # 다리: 엉덩이 → 무릎 → 발목 (발목은 신발이 늘 바닥과 평행하게)
    sw, sy0, sy1, sh = D["shoe"]
    for side, sx in (("l", D["leg_x"]), ("r", -D["leg_x"])):
        hip = empty("hip_" + side, (sx, 0, D["hip"]), body)
        limb(sx, 0, D["hip"] + 0.03, D["knee"], D["thigh_r"][0], D["thigh_r"][1], M["pants"], hip)
        knee = empty("knee_" + side, (sx, 0, D["knee"]), hip)
        limb(sx, 0, D["knee"] + 0.02, D["ankle"] + 0.01, D["shin_r"][0], D["shin_r"][1], M["pants"], knee)
        ank = empty("ankle_" + side, (sx, 0, D["ankle"]), knee)
        cube((sx, (sy0 + sy1) / 2, sh / 2 + 0.012), (sw, sy1 - sy0, sh - 0.024), M["shoe"], ank, 0.03)
        cube((sx, (sy0 + sy1) / 2, 0.0125), (sw, (sy1 - sy0) * 1.02, 0.025), M["sole"], ank, 0.008)
        if not guard:      # 바지 밑단을 한 번 접음
            cylinder((sx, 0, D["ankle"] + 0.05), D["shin_r"][1] * 1.12, 0.035, M["pants"], knee)
        j["hip_" + side], j["knee_" + side], j["ankle_" + side] = hip, knee, ank
    # 팔: 어깨 → 팔꿈치 → 손. 오른손(-x)에 손전등
    elbow_z = D["sh_z"] - D["upper"]
    hand_z = elbow_z - D["fore"] - D["hand_r"] * 0.9
    for side, ax in (("l", D["sh_x"]), ("r", -D["sh_x"])):
        sh_ = empty("sh_" + side, (ax, 0, D["sh_z"]), body)
        r0, r1, r2 = D["arm_r"]
        if guard:          # 반팔: 소매 + 맨살
            limb(ax, 0, D["sh_z"] + 0.02, D["sh_z"] - 0.17, r0, r0 * 0.95, M["top"], sh_)
            cylinder((ax, 0, D["sh_z"] - 0.165), r0 * 0.99, 0.035, M["top_dark"], sh_)
            limb(ax, 0, D["sh_z"] - 0.15, elbow_z, r1 * 1.05, r1, M["skin"], sh_)
        else:
            limb(ax, 0, D["sh_z"] + 0.02, elbow_z, r0, r1, M["top"], sh_)
        el = empty("elbow_" + side, (ax, 0, elbow_z), sh_)
        limb(ax, 0, elbow_z + 0.02, elbow_z - D["fore"], r1, r2, M["skin" if guard else "top"], el)
        if not guard:      # 소매 끝 시보리
            cylinder((ax, 0, elbow_z - D["fore"] + 0.015), r2 * 1.06, 0.03, M["top_dark"], el)
        sphere((ax, 0, hand_z), D["hand_r"], M["skin"], el, scale=(0.85, 1.0, 1.2))
        j["sh_" + side], j["elbow_" + side] = sh_, el
    lx = -D["sh_x"]
    lamp = empty("lamp", (lx, 0, hand_z), j["elbow_r"])      # 손에 쥔 손전등 (앞 = -y 를 향함)
    ry = (math.radians(90), 0, 0)
    if guard:              # 큰 검은 손전등
        cylinder((lx, 0.02, hand_z), 0.030, 0.20, M["metal"], lamp, rot=ry)
        cone((lx, -0.11, hand_z), 0.032, 0.050, 0.07, M["metal"], lamp, rot=ry)
        j["lens"] = cylinder((lx, -0.147, hand_z), 0.046, 0.008, M["lens"], lamp, rot=ry)
    else:                  # 작은 손전등
        cylinder((lx, -0.01, hand_z), 0.020, 0.12, M["metal"], lamp, rot=ry)
        cylinder((lx, -0.08, hand_z), 0.026, 0.035, M["metal"], lamp, rot=ry)
        j["lens"] = cylinder((lx, -0.099, hand_z), 0.022, 0.006, M["lens"], lamp, rot=ry)
    j["lamp"] = lamp
    (build_guard_body if guard else build_player_body)(M, D, j)
    return j


def build_player_body(M, D, j):
    """도둑: 남색 후드(모자 내림), 검은 바지, 검은 작은 배낭, 흑갈색 단발."""
    body = j["body"]
    cube((0, 0, 0.885), (0.27, 0.17, 0.13), M["pants"], body, 0.05)
    cone((0, 0, 1.12), 0.165, 0.18, 0.56, M["top"], body, scale=(1.0, 0.62, 1.0), verts=32)
    sphere((0, 0, 1.385), 0.19, M["top"], body, scale=(1.0, 0.60, 0.42))
    cylinder((0, 0, 0.865), 0.168, 0.05, M["top_dark"], body, scale=(1.0, 0.64, 1.0), verts=32)
    sphere((0, 0.072, 1.435), 0.13, M["top"], body, scale=(1.0, 0.62, 0.45))       # 내린 후드
    cylinder((0, 0.01, 1.435), 0.08, 0.05, M["top"], body, scale=(1.08, 0.95, 1.0))  # 목둘레
    cylinder((0, 0, 1.46), 0.042, 0.10, M["skin"], body)
    # 머리
    hz = 1.565
    head = empty("head", (0, 0, hz), body)
    sphere((0, -0.005, hz), 0.098, M["skin"], head, scale=(0.95, 1.0, 1.15))
    for x in (-0.035, 0.035):
        sphere((x, -0.092, hz + 0.01), 0.011, M["eye"], head)
    hair_shell((0, 0.008, hz + 0.013), 0.106, M["hair"], head, scale=(1.0, 1.02, 1.12),
               face=(-0.30, 0.55), bottom=-0.85)
    # 배낭 (검정, 작게) + 앞으로 내려오는 끈
    cube((0, 0.155, 1.17), (0.23, 0.11, 0.27), M["black"], body, 0.045)
    cube((0, 0.217, 1.09), (0.17, 0.028, 0.11), M["black"], body, 0.014)
    for x in (-0.118, 0.118):
        cube((x, -0.104, 1.30), (0.024, 0.012, 0.16), M["black"], body, 0.005)
        cube((x, 0.02, 1.405), (0.034, 0.21, 0.026), M["black"], body, 0.008)


def build_guard_body(M, D, j):
    """경비원: 회색 반팔 제복, 짙은 회색 바지, 검은 벨트와 주머니, 납작한 정모. 다부지고 머리·손이 조금 큼."""
    body = j["body"]
    cube((0, 0, 0.90), (0.36, 0.24, 0.14), M["pants"], body, 0.05)
    cone((0, 0, 1.17), 0.215, 0.225, 0.58, M["top"], body, scale=(1.0, 0.66, 1.0), verts=32)
    sphere((0, -0.03, 1.06), 0.19, M["top"], body, scale=(0.95, 0.66, 0.9))         # 배
    sphere((0, 0, 1.43), 0.245, M["top"], body, scale=(1.0, 0.58, 0.38))
    # 벨트, 버클, 주머니, 무전기
    cylinder((0, 0, 0.925), 0.222, 0.065, M["black"], body, scale=(1.0, 0.72, 1.0), verts=32)
    cube((0, -0.163, 0.925), (0.07, 0.015, 0.05), M["silver"], body, 0.006)
    for x in (-0.215, 0.215):
        cube((x, -0.03, 0.90), (0.06, 0.08, 0.10), M["black"], body, 0.012)
    cube((0.15, -0.15, 0.91), (0.06, 0.05, 0.12), M["black"], body, 0.012)
    # 견장, 가슴 주머니, 이름표
    for x in (-0.17, 0.17):
        cube((x, 0, 1.478), (0.11, 0.06, 0.016), M["top_dark"], body, 0.005)
        cube((x * 0.55, -0.148, 1.31), (0.075, 0.014, 0.075), M["top_dark"], body, 0.005)
    cube((0.095, -0.152, 1.375), (0.06, 0.008, 0.016), M["silver"], body, 0.003)
    cylinder((0, 0, 1.475), 0.088, 0.04, M["top"], body)                              # 깃
    cylinder((0, 0, 1.49), 0.068, 0.09, M["skin"], body)
    # 머리 + 정모
    hz = 1.625
    head = empty("head", (0, 0, hz), body)
    sphere((0, -0.01, hz), 0.118, M["skin"], head, scale=(1.0, 0.98, 1.08))
    for x in (-0.115, 0.115):
        sphere((x, 0.0, hz - 0.005), 0.026, M["skin"], head, scale=(0.6, 1.0, 1.2))
    for x in (-0.04, 0.04):
        sphere((x, -0.113, hz + 0.012), 0.013, M["eye"], head)
    hair_shell((0, 0.012, hz + 0.015), 0.122, M["hair"], head, face=(-0.25, 0.65), bottom=-0.55)
    cylinder((0, 0, hz + 0.09), 0.127, 0.035, M["black"], head, verts=32)              # 모자 띠
    cone((0, 0, hz + 0.14), 0.128, 0.150, 0.065, M["cap"], head, verts=32)              # 윗부분
    cylinder((0, -0.115, hz + 0.08), 0.095, 0.014, M["black"], head, rot=(math.radians(-12), 0, 0),
             scale=(1.0, 0.62, 1.0), verts=32)                                          # 챙
    cube((0, -0.128, hz + 0.125), (0.03, 0.01, 0.025), M["silver"], head, 0.004)        # 모자 휘장


def leg_extent(j, hip_deg, knee_deg):
    return (j["thigh"] * math.cos(math.radians(hip_deg))
            + j["shin"] * math.cos(math.radians(hip_deg + knee_deg)))


def pose(c, frame, side_view):
    """frame 0 서 있기, 1 오른발 앞, 2 지나감(왼발이 앞으로), 3 왼발 앞, 4 지나감(오른발이 앞으로).
    옆(side_view)은 다리를 앞뒤로 흔들고 뒤 다리 무릎을 굽힙니다. 앞·뒤 방향은 엉덩이와 무릎을 같이 굽혀
    발을 거의 제자리에서 번갈아 들어 올립니다 (앞으로 내디딘 발이 카메라 쪽으로 나오면 칸 아래로 잘림).
    각도: 엉덩이·어깨 음수 = 앞으로, 무릎 양수 = 뒤로 굽힘, 팔꿈치 음수 = 앞으로 굽힘."""
    a = {0: 0.0, 1: 1.0, 2: 0.0, 3: -1.0, 4: 0.0}[frame]
    walk = frame != 0
    legs = {"r": (0.0, 0.0), "l": (0.0, 0.0)}
    if side_view and walk:
        if a:
            fwd, back = ("r", "l") if a > 0 else ("l", "r")
            legs[fwd] = (-SWING, 4.0)
            legs[back] = (SWING, KNEE_BACK)
        else:
            passing = "l" if frame == 2 else "r"
            legs[passing] = (-10.0, 34.0)
    elif walk and a:
        legs["r" if a > 0 else "l"] = (-LIFT_HIP, LIFT_KNEE)
    for side, (h, k) in legs.items():
        c["hip_" + side].rotation_euler = (math.radians(h), 0, 0)
        c["knee_" + side].rotation_euler = (math.radians(k), 0, 0)
        c["ankle_" + side].rotation_euler = (math.radians(-(h + k)), 0, 0)
    rest = c["thigh"] + c["shin"]
    planted = max(leg_extent(c, *legs["r"]), leg_extent(c, *legs["l"]))
    c["body"].location = (0, 0, planted - rest)
    # 팔: 왼팔은 다리와 반대로 흔들고, 오른팔은 손전등을 앞으로 들고 걸음에 맞춰 조금만 흔듦
    arm = ARM_SWING if side_view else ARM_SWING * 0.45
    sl = -arm * a                                     # 왼다리가 앞(a<0)이면 왼팔은 뒤(+)
    c["sh_l"].rotation_euler = (math.radians(sl), 0, 0)
    c["elbow_l"].rotation_euler = (math.radians(-12.0 - (14.0 if sl < 0 else 0.0)), 0, 0)
    hold_sh, hold_el = LAMP_HOLD[c["guard"]]
    sh_r = hold_sh + (4.0 * a if side_view else 0.0)
    c["sh_r"].rotation_euler = (math.radians(sh_r), 0, 0)
    c["elbow_r"].rotation_euler = (math.radians(hold_el), 0, 0)
    c["lamp"].rotation_euler = (math.radians(-(sh_r + hold_el) + LAMP_TILT), 0, 0)   # 앞으로, 살짝 아래로


# ---------------------------------------------------------------- 리깅된 캐릭터 (이슈 #40, build_characters.py)

CHAR_BLEND = os.path.join(REPO, "art", "blender", "characters.blend")
RIGGED = [True]
VL = [None]             # 지금 렌더하는 장면의 뷰 레이어 (장면마다 따로: 다른 장면 것을 갱신하면 포즈가 안 만들어짐)
RIG_SCALE = {"player": 1.321, "guard": 1.136}     # 리깅 모델 → 스프라이트 (예전 시트와 비슷한 키: 도둑 약 127px, 경비원 약 132px)
LEG_IN = -0.035         # 다리 방향 벡터 x (음수 = 안으로 모음). MakeHuman 쉼 자세(A 자세)는 벌어져 있어, 발을 붙여야
                        # 카메라 B 에서 +X 쪽 발과 신발 앞코가 칸 아래(기준점 아래 19px)로 나가지 않음
FOOT_SCALE = 0.72       # 발(신발) 길이 줄임: 같은 이유
FOOT_BACK = 0.03        # 몸을 뒤로 (m, 모델 치수): 기준점이 발목이 아니라 발바닥 가운데에 오게
ARM_OUT = {"player": 0.16, "guard": 0.22}      # 팔이 몸통에서 떨어진 정도 (방향 벡터 x): 엉덩이·배와 겹치지 않게
RIG_SWING, RIG_KNEE_BACK = 12.0, 24.0   # 옆 걸음: 다리가 길어 예전 모델(SWING)보다 좁게
FINGER_CURL = {"r": (35.0, 70.0), "l": (10.0, 22.0)}   # 손가락 굽힘 (엄지, 나머지): 오른손은 손전등을 쥠


def load_rigged(kind):
    """characters.blend 의 모음(player/guard)을 붙여 넣고, pose_rigged 가 쓰는 dict 를 돌려줍니다."""
    with bpy.data.libraries.load(CHAR_BLEND, link=False) as (src, dst):
        dst.collections = [kind]
    coll = dst.collections[0]
    COLL[0].children.link(coll)
    rig = next(o for o in coll.all_objects if o.type == "ARMATURE")
    lamp = next(o for o in coll.all_objects if o.name.startswith(kind + "_lamp") and o.type == "EMPTY")
    lens = next(o for o in coll.all_objects if o.name.startswith(kind + "_lens"))
    for pb in rig.pose.bones:
        pb.rotation_mode = "QUATERNION"
    c = dict(rig=rig, root=rig, lamp=lamp, lens=lens, guard=kind == "guard", kind=kind, rigged=True)
    reset_pose(c)
    c["rest_floor"] = foot_floor(c)
    return c


def reset_pose(c):
    for pb in c["rig"].pose.bones:
        pb.rotation_quaternion = (1, 0, 0, 0)
        pb.location = (0, 0, 0)
        pb.scale = (1, 1, 1)
    VL[0].update()


def aim(rig, name, d):
    """뼈가 아마추어 공간 방향 d 를 가리키게 (지금 방향에서 가장 짧게 돌림)."""
    VL[0].update()
    pb = rig.pose.bones[name]
    m = pb.matrix.copy()
    y = Vector(m.col[1][:3]).normalized()
    rot = y.rotation_difference(d.normalized()).to_matrix() @ m.to_3x3()
    new = rot.to_4x4()
    new.translation = m.translation
    pb.matrix = new


def sag(x, deg):
    """시상면(앞뒤) 각도 deg 의 아래쪽 방향. 음수 = 앞(-y)."""
    a = math.radians(deg)
    return Vector((x, math.sin(a), -math.cos(a)))


def foot_floor(c):
    """두 발 뼈(발목·발끝) 가운데 가장 낮은 점의 아마추어 공간 z (디딘 발)."""
    VL[0].update()
    rig = c["rig"]
    zs = []
    for side in ("L", "R"):
        pb = rig.pose.bones["foot." + side]
        zs += [pb.head.z, pb.tail.z]
    return min(zs)


def pose_rigged(c, frame, side_view):
    """pose() 와 같은 각도표로 MakeHuman 리그를 움직입니다. 왼쪽 = .L = +x (모델은 -y 를 봄)."""
    reset_pose(c)
    rig = c["rig"]
    a = {0: 0.0, 1: 1.0, 2: 0.0, 3: -1.0, 4: 0.0}[frame]
    walk = frame != 0
    legs = {"r": (0.0, 0.0), "l": (0.0, 0.0)}
    if side_view and walk:
        if a:
            fwd, back = ("r", "l") if a > 0 else ("l", "r")
            legs[fwd] = (-RIG_SWING * 0.6, 4.0)        # 앞발은 조금만: 카메라 B 에서 칸 아래로 나가지 않게
            legs[back] = (RIG_SWING, RIG_KNEE_BACK)
        else:
            legs["l" if frame == 2 else "r"] = (-8.0, 30.0)
    elif walk and a:
        legs["r" if a > 0 else "l"] = (-LIFT_HIP, LIFT_KNEE)
    for side, (h, k) in legs.items():
        S = side.upper()
        sx = 1.0 if side == "l" else -1.0
        aim(rig, "upperleg02." + S, sag(sx * LEG_IN, h))
        for b in ("lowerleg01.", "lowerleg02."):
            aim(rig, b + S, sag(sx * LEG_IN * 0.5, h + k))
        aim(rig, "foot." + S, Vector((0.0, -0.91, -0.41)))
        rig.pose.bones["foot." + S].scale = (1.0, FOOT_SCALE, 1.0)
    # 팔: 왼팔은 다리와 반대로 흔들고, 오른팔은 손전등을 앞으로 들고 걸음에 맞춰 조금만 흔듦
    out = ARM_OUT[c["kind"]]
    arm = ARM_SWING if side_view else ARM_SWING * 0.45
    sl = -arm * a
    el = -12.0 - (14.0 if sl < 0 else 0.0)
    hold_sh, hold_el = LAMP_HOLD[c["guard"]]
    sr = hold_sh + (4.0 * a if side_view else 0.0)
    for S, sx, sh_, el_ in (("L", 1.0, sl, el), ("R", -1.0, sr, hold_el)):
        for b in ("upperarm01.", "upperarm02."):
            aim(rig, b + S, sag(sx * out, sh_))
        fore = sag(sx * out * 0.35, sh_ + el_)
        for b in ("lowerarm01.", "lowerarm02.", "wrist."):
            aim(rig, b + S, fore)
    VL[0].update()
    for side, (thumb, rest) in FINGER_CURL.items():
        S = side.upper()
        for f in range(1, 6):
            ang = thumb if f == 1 else rest
            for k in (1, 2, 3):
                pb = rig.pose.bones.get("finger%d-%d.%s" % (f, k, S))
                if pb is not None:
                    pb.rotation_quaternion = Quaternion((1, 0, 0), math.radians(ang))
    # 디딘 발이 바닥에 닿게 몸을 내림 (아마추어 공간 → 월드는 배율만)
    drop = foot_floor(c) - c["rest_floor"]
    k = rig.scale.z
    rig.location = Euler((0, 0, rig.rotation_euler.z)).to_matrix() @ Vector((0, FOOT_BACK * k, -drop * k))
    VL[0].update()
    # 손전등: 오른손 쥔 자리 (손목 끝과 가운뎃손가락 뿌리 사이), 몸 앞을 보고 살짝 아래로
    mw = rig.matrix_world
    w = rig.pose.bones["wrist.R"]
    f3 = rig.pose.bones["finger3-1.R"]
    grip = mw @ ((w.tail + f3.head) / 2)
    lamp = c["lamp"]
    lamp.location = grip
    lamp.rotation_euler = (math.radians(LAMP_TILT), 0, rig.rotation_euler.z)
    lamp.scale = rig.scale


# ---------------------------------------------------------------- 장면·카메라·빛

def setup_scene(scene):
    """카메라 B (방 그림과 같은 카메라). 월드 원점(발바닥 가운데)이 칸의 ANCHOR 에 찍히게 놓습니다:
    칸 픽셀 = (CELL/2 + 95·(P−C)·r, CELL/2 − 95·(P−C)·u) 이므로 C·r = (CELL/2 − ANCHOR_x)/95, C·u = (ANCHOR_y − CELL/2)/95."""
    r, u, b = render.cam_b_axes()
    s_ = render.CAM_B_PX_PER_M
    cam = bpy.data.objects.new("cam", bpy.data.cameras.new("cam"))
    cam.data.type = "ORTHO"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.ortho_scale = CELL / s_
    cam.data.clip_end = 100
    cam.location = r * ((CELL / 2 - ANCHOR[0]) / s_) + u * ((ANCHOR[1] - CELL / 2) / s_) + b * 20.0
    cam.rotation_mode = "XYZ"
    cam.rotation_euler = render.CAM_B_ROT
    scene.collection.objects.link(cam)
    scene.camera = cam
    # 중립 빛: 위쪽 앞에서 큰 면광 + 뒤쪽 테두리 빛(어두운 바닥에서 윤곽) + 주변광.
    # 카메라와 같이 Z 로 20° 돌려 두어, 카메라에서 보는 빛의 방향은 예전 55° 카메라 때와 같습니다.
    yaw = Euler((0.0, 0.0, render.CAM_B_ROT[2]))
    key = bpy.data.objects.new("key", bpy.data.lights.new("key", "AREA"))
    key.data.size = 4.0
    key.data.energy = 260.0
    key.location = yaw.to_matrix() @ Vector((-1.0, -2.5, 4.0))
    key.rotation_euler = (math.radians(35), math.radians(-12), render.CAM_B_ROT[2])
    scene.collection.objects.link(key)
    rim = bpy.data.objects.new("rim", bpy.data.lights.new("rim", "AREA"))
    rim.data.size = 2.0
    rim.data.energy = 90.0
    rim.data.color = (0.85, 0.9, 1.0)
    rim.location = yaw.to_matrix() @ Vector((0.8, 3.0, 2.6))
    rim.rotation_euler = (math.radians(-50), math.radians(10), render.CAM_B_ROT[2])
    scene.collection.objects.link(rim)
    w = bpy.data.worlds.new("world")
    if w.node_tree is None:
        w.use_nodes = True
    w.node_tree.nodes["Background"].inputs["Strength"].default_value = 0.35
    scene.world = w
    # 발밑 그림자는 넣지 않습니다: 그림자 받이는 주변광 그림자가 칸 가장자리까지 퍼져 칸 경계에 선이 생김.
    # 필요하면 앱이 기준점에 작은 타원 그림자를 그립니다.


# ---------------------------------------------------------------- 렌더·시트

def load_rgba(path):
    im = bpy.data.images.load(path, check_existing=False)
    w, h = im.size
    a = np.empty(w * h * 4, np.float32)
    im.pixels.foreach_get(a)
    bpy.data.images.remove(im)
    return a.reshape(h, w, 4)[::-1].copy()


def save_rgba(arr, path):
    h, w = arr.shape[:2]
    im = bpy.data.images.new("sheet", w, h, alpha=True)
    im.pixels.foreach_set(np.ascontiguousarray(arr[::-1]).ravel())
    im.filepath_raw = path
    im.file_format = "PNG"
    im.save()
    bpy.data.images.remove(im)


def render_sheet(scene, kind, out_dir, samples):
    """bpy.ops 는 현재 장면에 물체를 만들지만, _finish 가 이 장면의 컬렉션으로 옮깁니다."""
    scene.name = "spr_" + kind
    COLL[0] = bpy.data.collections.new(kind)
    scene.collection.children.link(COLL[0])
    VL[0] = scene.view_layers[0]
    if RIGGED[0]:
        c = load_rigged(kind)
        c["root"].scale = (RIG_SCALE[kind],) * 3
    else:
        c = build_character(kind)
        c["root"].scale = (SCALE[kind],) * 3
    setup_scene(scene)
    render.setup_gpu(scene)
    render.apply_common(scene, CELL, CELL, alpha=True, samples=samples)
    tmp = tempfile.mkdtemp(prefix="sd_spr_")
    sheet = np.zeros((ROWS * CELL, COLS * CELL, 4), np.float32)
    normals = np.zeros((ROWS * CELL, COLS * CELL, 3), np.float64)
    lens = []
    vl = scene.view_layers[0]
    for row, (name, rz) in enumerate(DIRECTIONS):
        c["root"].rotation_euler = (0, 0, math.radians(rz))
        for col in range(COLS):
            (pose_rigged if RIGGED[0] else pose)(c, col, name in ("left", "right"))
            path = os.path.join(tmp, "%s_%d.png" % (name, col))
            scene.render.filepath = path
            render.normal_output(scene, tmp, "n_%s_%d" % (name, col))
            try:
                bpy.ops.render.render(write_still=True, scene=scene.name)
            finally:
                render.normal_output_off(scene)
            sheet[row * CELL:(row + 1) * CELL, col * CELL:(col + 1) * CELL] = load_rgba(path)
            n, _ = render.camera_normals(render.read_world_normals(tmp, "n_%s_%d" % (name, col)), scene.camera)
            normals[row * CELL:(row + 1) * CELL, col * CELL:(col + 1) * CELL] = n
            if col == 0:                      # 렌즈 자리: 서 있기 프레임에서 렌즈 원판 가운데 (§3.3)
                vl.update()
                ob = c["lens"]
                mid = sum((ob.matrix_world @ Vector(v) for v in ob.bound_box), Vector()) / 8.0
                p = world_to_camera_view(scene, scene.camera, mid)
                lens.append((kind, row, int(round(p.x * CELL)), int(round((1.0 - p.y) * CELL))))
    out = os.path.join(out_dir, "spr_%s.png" % kind)
    save_rgba(sheet, out)
    nout = os.path.join(out_dir, render.normal_name("spr_%s.png" % kind))
    render.write_normal_png(nout, normals, render.read_png_alpha(out))      # 저장한 시트와 똑같은 알파
    # 키 재기: 서 있는 아래 방향 칸에서 불투명한 맨 윗줄 (그림자 제외: 알파 0.5 넘는 곳)
    cell = sheet[0:CELL, 0:CELL, 3]
    rows_on = np.where((cell > 0.5).any(axis=1))[0]
    top = int(rows_on[0]) if len(rows_on) else -1
    # 칸 가장자리 여백 (알파 0.02 넘는 곳 기준). 0 이면 칸 밖으로 잘린 것
    margin = CELL
    for r in range(ROWS):
        for cc in range(COLS):
            a = sheet[r * CELL:(r + 1) * CELL, cc * CELL:(cc + 1) * CELL, 3] > 0.5
            ys, xs = np.where(a)
            if len(xs):
                margin = min(margin, xs.min(), ys.min(), CELL - 1 - xs.max(), CELL - 1 - ys.max())
    edge = 0.0
    for r in range(ROWS):
        for cc in range(COLS):
            al = sheet[r * CELL:(r + 1) * CELL, cc * CELL:(cc + 1) * CELL, 3]
            edge = max(edge, al[0].max(), al[-1].max(), al[:, 0].max(), al[:, -1].max())
    print("[sprites] %s  키 %dpx (맨 위 y=%d, 기준점 y=%d), 몸 여백 최소 %dpx, 칸 가장자리 알파 최대 %.2f" %
          (out, ANCHOR[1] - top, top, ANCHOR[1], margin, edge))
    print("[sprites] %s" % nout)
    for row in lens:
        print("[lens] %s 방향 %d: 칸 (%d, %d)" % row)
    return lens


def write_lens_csv(path, rows):
    """art/map/lens.csv (§3.3): sprite,facing,x,y. 다시 뽑지 않은 스프라이트의 줄은 그대로 둡니다."""
    keep = {}
    if os.path.isfile(path):
        with open(path, newline="", encoding="utf-8-sig") as f:
            for r in csv.DictReader(f):
                keep[(r["sprite"], int(r["facing"]))] = (r["sprite"], int(r["facing"]), r["x"], r["y"])
    for r in rows:
        keep[(r[0], r[1])] = r
    order = {"player": 0, "guard": 1}
    with open(path, "w", newline="", encoding="utf-8") as f:
        wr = csv.writer(f, lineterminator="\n")
        wr.writerow(["sprite", "facing", "x", "y"])
        for k in sorted(keep, key=lambda k: (order.get(k[0], 9), k[0], k[1])):
            wr.writerow(keep[k])


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser(prog="build_sprites.py")
    ap.add_argument("kinds", nargs="*", default=["player", "guard"])
    ap.add_argument("--samples", type=int, default=64)
    ap.add_argument("--out", default=os.path.join(REPO, "art", "render"))
    ap.add_argument("--lens-csv", default=os.path.join(REPO, "art", "map", "lens.csv"))
    ap.add_argument("--no-save", action="store_true")
    ap.add_argument("--simple", action="store_true", help="예전 직접 지은 모델 (characters.blend 없이)")
    a = ap.parse_args(argv)
    RIGGED[0] = not a.simple and os.path.isfile(CHAR_BLEND)
    print("[sprites] 모델: %s" % ("리깅 (characters.blend)" if RIGGED[0] else "직접 지은 모델"))
    bpy.ops.wm.read_factory_settings(use_empty=True)
    lens = []
    for i, kind in enumerate(a.kinds):
        scene = bpy.context.scene if i == 0 else bpy.data.scenes.new("spr_" + kind)
        lens += render_sheet(scene, kind, os.path.abspath(a.out), a.samples)
    lens_path = os.path.abspath(a.lens_csv)
    write_lens_csv(lens_path, lens)
    print("[sprites] %s" % lens_path)
    if not a.no_save:
        bpy.context.preferences.filepaths.save_version = 0
        path = os.path.join(REPO, "art", "blender", "sprites.blend")
        bpy.ops.wm.save_as_mainfile(filepath=path, compress=True)
        print("[sprites] %s 저장" % path)


if __name__ == "__main__":
    main()
