"""금고 화면 장면을 코드로 만들어 .blend 로 저장합니다 (interface-contract §3.1).

    blender -b --factory-startup -P art/blender/scripts/build_safe.py -- small
        → art/blender/safe_small.blend  (장면 safe_small_bg, safe_dial_knob)
    그다음 렌더:
    py tools/render.py still art/blender/safe_small.blend safe_small_bg
    py tools/render.py still art/blender/safe_small.blend safe_dial_knob

단위: 배경 장면에서 1m = 1000px (1px = 1mm). 다이얼 중심이 월드 원점이고 화면 픽셀 (400, 620).
금고 문은 xy 평면, 카메라 쪽(+z)을 봅니다. 화면 위쪽 = +y.

다이얼 손잡이(safe_dial_knob):
- 512×512 캔버스를 손잡이 원이 거의 꽉 채웁니다 (지름 504px, 가장자리 4px 여유). 앱은 이 그림을 지름 400px 로 줄여 그립니다.
- 숫자 n 은 12시에서 **시계 방향 n×3.6°** 자리. 값 n 을 위쪽 고정 눈금에 맞추려면 그림을 **반시계 방향 n×3.6°** 돌립니다.
- 빛은 정면에서 고르게 줍니다. 그림을 돌려도 하이라이트 방향이 어색하지 않게 하려는 것입니다.
배경(safe_small_bg):
- 손잡이는 그리지 않고, 손잡이 모양의 보이지 않는 물체가 그림자만 드리웁니다 (둥글어서 돌려도 그림자가 같음).
"""

import math
import os
import sys

import bmesh
import bpy

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", "..", ".."))

PX = 0.001                      # 배경 장면 1px (m)
SCREEN_W, SCREEN_H = 800, 1280
DIAL_PX = (400, 620)            # 다이얼 중심 (contract §3.1)
KNOB_R = 200 * PX               # 손잡이 반지름 (지름 400px)
KNOB_CANVAS, KNOB_DRAWN = 512, 504

VARIANTS = {
    # 문 사각형 (픽셀: 왼쪽, 위, 오른쪽, 아래), 링, 색
    "small": dict(door=(52, 64, 790, 1216), ring_in=207, ring_out=238,
                  paint=(0.035, 0.075, 0.048), handle_y=620, bolts=True),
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

DOOR_Z = 0.03          # 문 두께 (문 표면이 z=DOOR_Z)


def build_bg(scene, v, M):
    coll = bpy.data.collections.new("safe_body")
    scene.collection.children.link(coll)
    # 금고 몸체 (화면 밖까지)
    prism("body", rect_px(-100, -100, 900, 1380), -0.02, 0.0, coll, M["body"])
    # 문과 문틈
    l, t, r, b = v["door"]
    prism("door_gap", rect_px(l - 6, t - 6, r + 6, b + 6), -0.001, 0.0005, coll, M["gap"])
    prism("door", rect_px(l, t, r, b), 0.0, DOOR_Z, coll, M["paint"], bevel=0.006, segs=4)
    # 문 안쪽 테두리 홈 (장식 최소: 한 줄)
    inset = 34
    frame_out = rect_px(l + inset, t + inset, r - inset, b - inset)
    frame_in = rect_px(l + inset + 4, t + inset + 4, r - inset - 4, b - inset - 4)
    verts = [(x, y, DOOR_Z + 0.0002) for x, y in frame_out + frame_in]
    faces = [[0, 1, 5, 4], [1, 2, 6, 5], [2, 3, 7, 6], [3, 0, 4, 7]]
    mesh_object("door_groove", verts, faces, coll, M["gap"])
    # 다이얼 링 (고정)과 안쪽 홈
    z = DOOR_Z
    annulus("ring", v["ring_in"] * PX, v["ring_out"] * PX, z - 0.002, z + 0.016, coll, M["brass"], bevel=0.004)
    annulus("ring_base", v["ring_out"] * PX, (v["ring_out"] + 10) * PX, z - 0.002, z + 0.004, coll,
            M["brass_dark"], bevel=0.002)
    prism("recess", circle(v["ring_in"] * PX + 0.001, 128), z - 0.012, z - 0.006, coll, M["recess"])
    # 위쪽 고정 눈금: 링 위의 작은 역삼각형
    ry = (v["ring_in"] + v["ring_out"]) / 2 * PX
    tri = ccw([(-0.010, ry + 0.008), (0.0, ry - 0.010), (0.010, ry + 0.008)])
    prism("index_mark", tri, z + 0.0155, z + 0.0170, coll, M["engrave"])
    # 손잡이 그림자 대역 (카메라에는 안 보임)
    shadow = bpy.data.collections.new("knob_shadow_proxy")
    scene.collection.children.link(shadow)
    prism("proxy_face", circle(KNOB_R, 128), z + 0.002, z + 0.002 + DIAL_TOP, shadow, M["brass"])
    prism("proxy_grip", circle(0.090, 96), z + DIAL_TOP, z + DIAL_TOP + 0.049, shadow, M["brass"])
    for ob in shadow.objects:
        ob.visible_camera = False
    # 문 손잡이 (오른쪽)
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
    knob_scene = bpy.data.scenes.new("safe_dial_knob")
    build_knob_scene(knob_scene, M)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    bpy.context.preferences.filepaths.save_version = 0      # .blend1 백업을 만들지 않음
    bpy.ops.wm.save_as_mainfile(filepath=os.path.abspath(out), compress=True)
    print("[build_safe] %s 저장 (장면: %s, %s)" % (out, bg_scene.name, knob_scene.name))


main()
