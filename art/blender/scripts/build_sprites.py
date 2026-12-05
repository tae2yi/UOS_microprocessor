"""플레이어·경비원 스프라이트 시트 (interface-contract §3.3).

    blender -b --factory-startup -P art/blender/scripts/build_sprites.py -- [player] [guard] [--samples 64]
        → art/render/spr_player.png, art/render/spr_guard.png  (640×512 RGBA, 칸 128×128)
        → art/blender/sprites.blend  (장면 spr_player, spr_guard. 참고용)

- 칸: 열 0 서 있기, 1~4 걷기 / 행 0 아래(카메라 쪽), 1 왼쪽, 2 오른쪽, 3 위.
- 기준점: 발바닥 가운데가 칸 안 (64, 120). 카메라는 맵과 같은 정사영 55°, 1m = 90px.
- 단순한 도형으로 만든 캐릭터를 방향마다 돌리고, 걷기는 엉덩이·어깨 관절만 흔듭니다.
  다리를 벌린 프레임은 발이 바닥에 닿도록 몸을 낮춰서 걸을 때 위아래로 출렁입니다.
- 빛은 월드에 고정(방향과 상관없이 같은 쪽에서)이고 중립. 발밑 그림자는 넣지 않습니다 (앱이 타원으로).
- 기준점 아래 여유가 8px(바닥 깊이 11cm)뿐이라 발 간격을 좁게 하고, 앞·뒤 방향 걷기는 발을 번갈아 들어 올립니다.
"""

import argparse
import math
import os
import sys
import tempfile

import bpy
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render  # noqa: E402

REPO = render.REPO
CELL = 128
ANCHOR = (64, 120)
COLS, ROWS = 5, 4
DIRECTIONS = [("down", 0.0), ("left", -90.0), ("right", 90.0), ("up", 180.0)]   # 행 순서, Z 회전
SWING = 28.0            # 걷기 다리 흔들림 (도)
ARM_SWING = 24.0
LEAN = 0.0              # 걸을 때 앞으로 숙임 (도). 바닥 원점 기준이라 켜면 앞발이 바닥 아래로 내려가 칸 밖으로 잘림
FOOT_LIFT = 0.07        # 앞·뒤 방향 걷기에서 드는 발 높이 (m)
LAMP_ARM = 30.0         # 경비원이 손전등 든 팔을 앞으로 드는 각도 (칸 밖으로 나가지 않게)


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
# 정면(아래 행)이 -y. 관절은 빈 물체이고, 팔다리는 관절의 자식이라 관절을 돌리면 흔들림.

def build_character(kind):
    """반환: dict(root, body, hip_l, hip_r, sh_l, sh_r, leg_len, arm_fixed_r)"""
    guard = kind == "guard"
    M = dict(
        skin=mat("skin", (0.62, 0.42, 0.30), 0.6),
        top=mat("top", (0.26, 0.28, 0.29) if guard else (0.04, 0.06, 0.16), 0.8),
        top_dark=mat("top_dark", (0.17, 0.18, 0.19) if guard else (0.025, 0.035, 0.10), 0.8),
        pants=mat("pants", (0.10, 0.11, 0.12) if guard else (0.06, 0.06, 0.07), 0.8),
        shoe=mat("shoe", (0.025, 0.02, 0.02), 0.5),
        eye=mat("eye", (0.01, 0.01, 0.01), 0.3),
        bag=mat("bag", (0.30, 0.17, 0.08), 0.7),
        metal=mat("metal", (0.05, 0.05, 0.055), 0.35, 0.6),
        badge=mat("badge", (0.75, 0.55, 0.15), 0.35, 1.0),
        hair=mat("hair", (0.05, 0.035, 0.025), 0.6),
    )
    s = 1.06 if guard else 1.0                     # 경비원이 조금 큼
    leg = 0.80 * s
    hip_z = leg + 0.05
    root = empty("root", (0, 0, 0))
    body = empty("body", (0, 0, 0), root)          # 출렁임·숙임용
    # 다리
    hips = {}
    # 발 간격·신발 길이는 칸 아래 여유(기준점 아래 8px = 바닥 11cm) 안에 들게 좁게
    for side, x in (("l", -0.045), ("r", 0.045)):
        h = empty("hip_" + side, (x, 0, hip_z), body)
        cylinder((x, 0, hip_z - leg / 2), 0.056 * s, leg, M["pants"], h)
        ank = empty("ankle_" + side, (x, 0, 0.042), h)       # 신발이 늘 바닥과 평행하게
        cube((x, -0.012, 0.042), (0.075, 0.14, 0.084), M["shoe"], ank, 0.025)
        hips[side] = h
        hips["ankle_" + side] = ank
    # 몸통
    cube((0, 0, hip_z + 0.03), (0.32 * s, 0.20 * s, 0.14), M["pants"], body, 0.04)
    tz0, tz1 = hip_z + 0.05, hip_z + 0.62 * s
    cylinder((0, 0, (tz0 + tz1) / 2), 0.21 * s, tz1 - tz0, M["top"], body, scale=(1.0, 0.62, 1.0), verts=28)
    neck_z = tz1
    # 팔
    shoulders = {}
    for side, x in (("l", -0.25 * s), ("r", 0.25 * s)):
        sh = empty("sh_" + side, (x, 0, neck_z - 0.06), body)
        ln = 0.60 * s
        cylinder((x, 0, neck_z - 0.06 - ln / 2), 0.058 * s, ln, M["top"], sh)
        sphere((x, 0, neck_z - 0.06 - ln - 0.02), 0.06 * s, M["skin"], sh)
        shoulders[side] = sh
    # 머리
    head_r = 0.17 * s
    hz = neck_z + 0.04 + head_r
    head = empty("head", (0, 0, hz), body)
    sphere((0, -0.015, hz), head_r, M["skin"], head)
    for x in (-0.06, 0.06):
        sphere((x * s, -0.015 - head_r * 0.93, hz + 0.01), 0.018, M["eye"], head)
    if guard:
        sphere((0, 0.02, hz + 0.02), head_r * 1.02, M["hair"], head, scale=(1, 1, 0.9))
        cylinder((0, 0.0, hz + head_r * 0.72), head_r * 1.05, 0.11, M["top_dark"], head)
        cube((0, -head_r * 0.95, hz + head_r * 0.55), (head_r * 1.6, head_r * 0.9, 0.025), M["top_dark"], head, 0.01)
        cube((0, -head_r * 1.0, hz + head_r * 0.72), (0.05, 0.02, 0.05), M["badge"], head, 0.005)
        # 벨트, 배지
        cylinder((0, 0, tz0 + 0.04), 0.215 * s, 0.06, M["metal"], body, scale=(1.0, 0.64, 1.0), verts=28)
        cube((-0.09, -0.135 * s, tz1 - 0.16), (0.05, 0.02, 0.06), M["badge"], body, 0.005)
        # 오른손 손전등: 팔을 앞으로 들고 고정
        hand_z = neck_z - 0.06 - 0.60 * s - 0.02
        lamp = empty("lamp", (0.25 * s, 0, hand_z), shoulders["r"])
        cylinder((0.25 * s, -0.09, hand_z), 0.042, 0.20, M["metal"], lamp, rot=(math.radians(90), 0, 0))
        cylinder((0.25 * s, -0.20, hand_z), 0.062, 0.05, M["metal"], lamp, rot=(math.radians(90), 0, 0))
    else:
        # 후드: 머리보다 조금 큰 공을 뒤로 밀어 얼굴만 앞에 나오게 + 배낭
        sphere((0, 0.055, hz + 0.02), head_r * 1.16, M["top"], head)
        cylinder((0, 0.02, neck_z + 0.01), 0.14, 0.08, M["top_dark"], body, scale=(1.2, 1.0, 1.0))
        cube((0, 0.20 * s, (tz0 + tz1) / 2 + 0.06), (0.30, 0.14, 0.36), M["bag"], body, 0.04)
        cube((0, 0.27 * s, (tz0 + tz1) / 2 + 0.02), (0.22, 0.04, 0.16), M["bag"], body, 0.02)
        for x in (-0.12, 0.12):
            cube((x, -0.125, tz1 - 0.15), (0.035, 0.02, 0.30), M["bag"], body, 0.008)
    return dict(root=root, body=body, hip_l=hips["l"], hip_r=hips["r"], sh_l=shoulders["l"],
                sh_r=shoulders["r"], leg=leg, guard=guard, lamp=lamp if guard else None,
                hip_z=hips["l"].location.z, ankle_l=hips["ankle_l"], ankle_r=hips["ankle_r"])


def pose(c, frame, side_view):
    """frame 0 서 있기, 1 오른발 앞, 2 지나감, 3 왼발 앞, 4 지나감.
    옆(side_view)은 다리를 앞뒤로 흔들고, 앞·뒤 방향은 발을 번갈아 들어 올립니다
    (앞뒤로 내디딘 발이 카메라 쪽으로 나오면 칸 아래로 잘림)."""
    a = {0: 0.0, 1: 1.0, 2: 0.0, 3: -1.0, 4: 0.0}[frame]
    walk = frame != 0
    swing = SWING if side_view else 0.0
    arm = ARM_SWING if side_view else ARM_SWING * 0.45
    leg_r = -swing * a                  # 음수 = 앞으로 (정면이 -y)
    c["hip_r"].rotation_euler = (math.radians(leg_r), 0, 0)
    c["hip_l"].rotation_euler = (math.radians(-leg_r), 0, 0)
    c["ankle_r"].rotation_euler = (math.radians(-leg_r), 0, 0)
    c["ankle_l"].rotation_euler = (math.radians(leg_r), 0, 0)
    lift = 0.0 if side_view else FOOT_LIFT
    c["hip_r"].location.z = c["hip_z"] + (lift if a > 0 else 0.0)
    c["hip_l"].location.z = c["hip_z"] + (lift if a < 0 else 0.0)
    c["sh_l"].rotation_euler = (math.radians(-arm * a), 0, 0)
    if c["guard"]:
        c["sh_r"].rotation_euler = (math.radians(-LAMP_ARM), 0, 0)    # 손전등을 앞으로
        c["lamp"].rotation_euler = (math.radians(LAMP_ARM - 10), 0, 0)  # 손전등은 살짝 아래로
    else:
        c["sh_r"].rotation_euler = (math.radians(arm * a), 0, 0)
    drop = c["leg"] * (1 - math.cos(math.radians(swing * abs(a))))
    c["body"].location = (0, 0, -drop + (0.012 if walk and a == 0 else 0.0))
    c["body"].rotation_euler = (math.radians(LEAN if walk and side_view else 0.0), 0, 0)


# ---------------------------------------------------------------- 장면·카메라·빛

def setup_scene(scene):
    cam = bpy.data.objects.new("cam", bpy.data.cameras.new("cam"))
    cam.data.type = "ORTHO"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.ortho_scale = CELL / render.PX_PER_M
    cam.data.clip_end = 100
    # 칸 가운데 (64, 64) 가 바라보는 바닥 점 = 기준점에서 위로 56px
    up_px = ANCHOR[1] - CELL / 2
    ty = up_px / (render.PX_PER_M * render.FLOOR_Y_SCALE)
    tx = (CELL / 2 - ANCHOR[0]) / render.PX_PER_M
    view = (0.0, math.sin(render.TILT), -math.cos(render.TILT))
    d = 20.0
    cam.location = (tx - view[0] * d, ty - view[1] * d, -view[2] * d)
    cam.rotation_euler = (render.TILT, 0, 0)
    scene.collection.objects.link(cam)
    scene.camera = cam
    # 중립 빛: 위쪽 앞에서 큰 면광 + 뒤쪽 테두리 빛(어두운 바닥에서 윤곽) + 주변광
    key = bpy.data.objects.new("key", bpy.data.lights.new("key", "AREA"))
    key.data.size = 4.0
    key.data.energy = 260.0
    key.location = (-1.0, -2.5, 4.0)
    key.rotation_euler = (math.radians(35), math.radians(-12), 0)
    scene.collection.objects.link(key)
    rim = bpy.data.objects.new("rim", bpy.data.lights.new("rim", "AREA"))
    rim.data.size = 2.0
    rim.data.energy = 90.0
    rim.data.color = (0.85, 0.9, 1.0)
    rim.location = (0.8, 3.0, 2.6)
    rim.rotation_euler = (math.radians(-50), math.radians(10), 0)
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
    c = build_character(kind)
    setup_scene(scene)
    render.setup_gpu(scene)
    render.apply_common(scene, CELL, CELL, alpha=True, samples=samples)
    tmp = tempfile.mkdtemp(prefix="sd_spr_")
    sheet = np.zeros((ROWS * CELL, COLS * CELL, 4), np.float32)
    for row, (name, rz) in enumerate(DIRECTIONS):
        c["root"].rotation_euler = (0, 0, math.radians(rz))
        for col in range(COLS):
            pose(c, col, name in ("left", "right"))
            path = os.path.join(tmp, "%s_%d.png" % (name, col))
            scene.render.filepath = path
            bpy.ops.render.render(write_still=True, scene=scene.name)
            sheet[row * CELL:(row + 1) * CELL, col * CELL:(col + 1) * CELL] = load_rgba(path)
    out = os.path.join(out_dir, "spr_%s.png" % kind)
    save_rgba(sheet, out)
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
    return scene


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser(prog="build_sprites.py")
    ap.add_argument("kinds", nargs="*", default=["player", "guard"])
    ap.add_argument("--samples", type=int, default=64)
    ap.add_argument("--out", default=os.path.join(REPO, "art", "render"))
    ap.add_argument("--no-save", action="store_true")
    a = ap.parse_args(argv)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    for i, kind in enumerate(a.kinds):
        scene = bpy.context.scene if i == 0 else bpy.data.scenes.new("spr_" + kind)
        render_sheet(scene, kind, os.path.abspath(a.out), a.samples)
    if not a.no_save:
        bpy.context.preferences.filepaths.save_version = 0
        path = os.path.join(REPO, "art", "blender", "sprites.blend")
        bpy.ops.wm.save_as_mainfile(filepath=path, compress=True)
        print("[sprites] %s 저장" % path)


if __name__ == "__main__":
    main()
