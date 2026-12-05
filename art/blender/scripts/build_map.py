"""맵 블록아웃: art/map/objects.csv 를 읽어 방마다 단순 상자 장면을 만들고 배치도를 렌더합니다.

    blender -b --factory-startup -P art/blender/scripts/build_map.py -- [방 ...] [--samples 32] [--no-save]
        → art/blender/room_<방>_blockout.blend   (좌표표 그대로의 상자. fg 물체는 fg_<방>_<물체> 컬렉션)
        → art/map/layout_<방>.png       (배치도: 상자 + 발자국 테두리 + id 글씨 + 순찰 경로)

좌표표가 원본입니다. 배치를 바꾸려면 objects.csv 를 고치고 이 스크립트를 다시 돌립니다.
진짜 모델 장면(room_<방>.blend)은 build_rooms.py 가 같은 좌표표로 만듭니다.
카메라·축척은 render.py 의 맵 공통 설정(정사영 55°, 1m = 90px)을 그대로 씁니다.
"""

import argparse
import csv
import math
import os
import sys

import bpy

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render  # noqa: E402

REPO = render.REPO
MAP = os.path.join(REPO, "art", "map")
S = render.PX_PER_M

# 블록아웃 높이 (m). id 가 있으면 id, 없으면 kind 로
HEIGHT_BY_KIND = {"wall": 3.2, "block": 0.8, "hide": 2.0, "inspect_dust": 0.9, "inspect_clean": 0.8,
                  "safe_small": 1.0, "safe_main": 1.6, "keypad_door": 2.4, "door": 0.01, "exit": 0.01}
HEIGHT_BY_ID = {"c_clock": 2.0, "c_bench": 0.45, "w_toolchest": 1.0, "w_lathe": 1.1, "s_calendar": 1.6,
                "s_boxes": 1.5, "s_barrels": 1.1, "s_crate_note": 0.7, "v_portrait": 1.8, "v_pillar": 3.2,
                "c_cabinet": 2.1, "w_shelf": 2.0}
FRONT_WALL_HEIGHT = 0.15         # 앞쪽 벽은 잘라 냄 (충돌만)

COLOR = {"floor": (0.55, 0.50, 0.42), "wall": (0.33, 0.33, 0.35), "block": (0.40, 0.26, 0.15),
         "hide": (0.12, 0.30, 0.32), "inspect_dust": (0.85, 0.45, 0.10), "inspect_clean": (0.35, 0.60, 0.85),
         "safe_small": (0.80, 0.62, 0.15), "safe_main": (0.80, 0.62, 0.15), "keypad_door": (0.45, 0.25, 0.65),
         "door": (0.10, 0.75, 0.80), "exit": (0.85, 0.12, 0.12), "spawn": (0.15, 0.80, 0.25),
         "patrol": (1.0, 0.85, 0.10)}
POINT_KINDS = {"spawn", "patrol"}


# ---------------------------------------------------------------- 좌표표

def read_objects():
    # SD_OBJECTS: 다른 좌표표로 지어 볼 때 (새 배치를 저장소 표에 넣기 전에 시험)
    with open(os.environ.get("SD_OBJECTS") or os.path.join(MAP, "objects.csv"), newline="", encoding="utf-8-sig") as f:
        rows = [{k: (v or "").strip() for k, v in r.items()} for r in csv.DictReader(f)]
    for r in rows:
        for k in ("x", "y", "w", "h"):
            r["_" + k] = int(r[k]) if r[k] else 0
    return rows


def read_rooms():
    with open(os.path.join(MAP, "rooms.csv"), newline="", encoding="utf-8-sig") as f:
        return [r["id"].strip() for r in csv.DictReader(f)]


def rect_world(r):
    """픽셀 발자국 → 월드 (x0, y0, x1, y1). 화면 아래쪽 = 월드 y 작음."""
    x0, y1 = render.px_to_floor(r["_x"], r["_y"])
    x1, y0 = render.px_to_floor(r["_x"] + r["_w"], r["_y"] + r["_h"])
    return x0, y0, x1, y1


def point_world(r):
    return render.px_to_floor(r["_x"], r["_y"])


# ---------------------------------------------------------------- 장면 도우미

_mats = {}


def mat(key, color, emit=0.0):
    name = "%s_%s" % (key, "emit" if emit else "diff")
    if name in _mats:
        return _mats[name]
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = color + (1.0,)
    b.inputs["Roughness"].default_value = 0.8
    if emit:
        b.inputs["Emission Color"].default_value = color + (1.0,)
        b.inputs["Emission Strength"].default_value = emit
    _mats[name] = m
    return m


def box(name, x0, y0, x1, y1, z0, z1, coll, material):
    verts = [(x0, y0, z0), (x1, y0, z0), (x1, y1, z0), (x0, y1, z0),
             (x0, y0, z1), (x1, y0, z1), (x1, y1, z1), (x0, y1, z1)]
    faces = [(3, 2, 1, 0), (4, 5, 6, 7), (0, 1, 5, 4), (1, 2, 6, 5), (2, 3, 7, 6), (3, 0, 4, 7)]
    me = bpy.data.meshes.new(name)
    me.from_pydata(verts, [], faces)
    me.materials.append(material)
    ob = bpy.data.objects.new(name, me)
    coll.objects.link(ob)
    return ob


def bar(name, p, q, width, z, coll, material):
    """바닥 위 p→q 선 (얇은 상자)."""
    dx, dy = q[0] - p[0], q[1] - p[1]
    ln = math.hypot(dx, dy)
    if ln < 1e-6:
        return None
    ob = box(name, -ln / 2, -width / 2, ln / 2, width / 2, z, z + 0.004, coll, material)
    ob.location = ((p[0] + q[0]) / 2, (p[1] + q[1]) / 2, 0)
    ob.rotation_euler = (0, 0, math.atan2(dy, dx))
    return ob


def label(name, body, x, y, z, coll, size=0.21, color=(1, 1, 1)):
    cu = bpy.data.curves.new(name, "FONT")
    cu.body = body
    cu.size = size
    cu.align_x = "CENTER"
    cu.align_y = "BOTTOM"
    ob = bpy.data.objects.new(name, cu)
    ob.location = (x, y, z)
    ob.rotation_euler = (render.TILT, 0, 0)          # 카메라를 바라보게
    cu.materials.append(mat("label_%d%d%d" % tuple(int(c * 9) for c in color), color, emit=3.0))
    coll.objects.link(ob)
    # 글씨 뒤 반투명 판 대신 그림자 글씨 (어두운 색을 살짝 뒤에)
    sh = ob.copy()
    sh.data = cu.copy()
    sh.data.materials.clear()
    sh.data.materials.append(mat("label_shadow", (0.0, 0.0, 0.0), emit=0.0))
    sh.location = (x + 0.012, y - 0.02, z - 0.012)
    coll.objects.link(sh)
    return ob


def new_coll(scene, name, parent=None):
    c = bpy.data.collections.new(name)
    (parent or scene.collection).children.link(c)
    return c


# ---------------------------------------------------------------- 방 하나

def height_of(r):
    if r["kind"] == "wall" and r["_y"] >= 1200:
        return FRONT_WALL_HEIGHT
    return HEIGHT_BY_ID.get(r["id"], HEIGHT_BY_KIND.get(r["kind"], 0.8))


def build_room(room, rows, patrols):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    _mats.clear()
    scene = bpy.context.scene
    scene.name = "room_%s" % room
    blockout = new_coll(scene, "blockout")
    overlay = new_coll(scene, "layout_overlay")      # 배치도에만 보이는 표시

    # 바닥: 뒤쪽 벽 아래부터 화면 맨 아래까지
    fx0, fy0 = render.px_to_floor(0, 1280)
    fx1, fy1 = render.px_to_floor(800, 240)
    box("floor", fx0, fy0, fx1, fy1, -0.02, 0.0, blockout, mat("floor", COLOR["floor"]))

    mine = [r for r in rows if r["room"] == room]
    fg_colls = {}
    for r in mine:
        kind = r["kind"]
        if kind in POINT_KINDS:
            px, py = point_world(r)
            em = bpy.data.objects.new(r["id"], None)        # --sync-footprints 가 위치를 읽는 빈 물체
            em.empty_display_type = "SPHERE"
            em.empty_display_size = 0.15
            em.location = (px, py, 0)
            blockout.objects.link(em)
            box("mk_" + r["id"], px - 0.12, py - 0.12, px + 0.12, py + 0.12, 0.0, 0.03, overlay,
                       mat(kind, COLOR[kind], emit=2.0))
            txt = r["id"] if kind == "spawn" else "%s (%s)" % (r["id"], r["order"])
            label("lb_" + r["id"], txt, px, py + 0.15, 0.05, overlay, size=0.17, color=COLOR[kind])
            continue
        x0, y0, x1, y1 = rect_world(r)
        h = height_of(r)
        coll = blockout
        if r["fg"]:
            cname = r["fg"][:-4]
            coll = fg_colls.get(cname) or fg_colls.setdefault(cname, new_coll(scene, cname))
        if kind in ("door", "exit"):
            box(r["id"], x0, y0, x1, y1, 0.0, 0.01, overlay, mat(kind, COLOR[kind], emit=1.5))
        else:
            box(r["id"], x0, y0, x1, y1, 0.0, h, coll, mat(kind, COLOR[kind]))
        # 발자국 테두리 (바닥 위)
        lw = 2.0 / S
        c = mat("edge_" + kind, COLOR[kind], emit=2.5)
        for i, (p, q) in enumerate((((x0, y0), (x1, y0)), ((x1, y0), (x1, y1)),
                                    ((x1, y1), (x0, y1)), ((x0, y1), (x0, y0)))):
            bar("ed_%s_%d" % (r["id"], i), p, q, lw, 0.002, overlay, c)
        if kind == "wall":
            continue
        txt = r["id"]
        if r["hint"]:
            txt += " [%s]" % r["hint"]
        lx, ly, lz = (x0 + x1) / 2, (y0 + y1) / 2, h + 0.05
        if kind in ("door", "keypad_door"):
            txt = "%s > %s" % (r["id"], r["target"].split(":")[0])
            # 문 이름표는 화면 안쪽으로 당겨 문 위쪽에 (도착점 이름표와 겹치지 않게)
            lx = min(max(lx, 100.0 / S), (render.SCREEN_W - 100.0) / S)
            ly = y1 + 0.1
        label("lb_" + r["id"], txt, lx, ly, lz, overlay)

    # 순찰 경로: 같은 방이면 직선, 방이 바뀌면 문까지
    doors = [r for r in mine if r["kind"] in ("door", "keypad_door")]
    pm = mat("route", COLOR["patrol"], emit=2.0)
    for i, a in enumerate(patrols):
        b = patrols[(i + 1) % len(patrols)]
        if len(patrols) < 2 or (len(patrols) == 2 and i == 1):
            break
        segs = []
        if a["room"] == b["room"] == room:
            segs.append((point_world(a), point_world(b)))
        else:
            for p, other in ((a, b), (b, a)):
                if p["room"] != room:
                    continue
                d = [r for r in doors if r["target"].startswith(other["room"] + ":")]
                if d:
                    x0, y0, x1, y1 = rect_world(d[0])
                    segs.append((point_world(p), ((x0 + x1) / 2, (y0 + y1) / 2)))
        for j, (p, q) in enumerate(segs):
            bar("route_%s_%d" % (a["id"], j), p, q, 4.0 / S, 0.006, overlay, pm)

    # 빛: 위에서 고르게 + 그림자로 높이감
    sun = bpy.data.objects.new("sun", bpy.data.lights.new("sun", "SUN"))
    sun.data.energy = 2.2
    sun.data.angle = math.radians(8)
    sun.rotation_euler = (math.radians(30), math.radians(-25), 0)
    scene.collection.objects.link(sun)
    w = bpy.data.worlds.new("world")
    if w.node_tree is None:
        w.use_nodes = True
    w.node_tree.nodes["Background"].inputs["Strength"].default_value = 0.6
    scene.world = w
    render.setup_map_camera(scene)
    return scene, overlay


def render_layout(scene, overlay, room, samples):
    overlay.hide_render = False
    render.apply_common(scene, render.SCREEN_W, render.SCREEN_H, alpha=False, samples=samples)
    scene.view_settings.view_transform = "Standard"      # 배치도는 색 그대로
    out = os.path.join(MAP, "layout_%s.png" % room)
    render.render_to(scene, out)
    overlay.hide_render = True                             # bg 렌더에는 표시가 나오지 않게


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser(prog="build_map.py")
    ap.add_argument("rooms", nargs="*")
    ap.add_argument("--samples", type=int, default=32)
    ap.add_argument("--no-save", action="store_true", help=".blend 를 저장하지 않음 (배치도만)")
    a = ap.parse_args(argv)
    rows = read_objects()
    rooms = a.rooms or read_rooms()
    patrols = sorted([r for r in rows if r["kind"] == "patrol"], key=lambda r: int(r["order"]))
    for room in rooms:
        scene, overlay = build_room(room, rows, patrols)
        render.setup_gpu(scene)
        render_layout(scene, overlay, room, a.samples)
        if not a.no_save:
            path = os.path.join(REPO, "art", "blender", "room_%s_blockout.blend" % room)
            bpy.context.preferences.filepaths.save_version = 0
            bpy.ops.wm.save_as_mainfile(filepath=path, compress=True)
            print("[build_map] %s 저장" % path)


if __name__ == "__main__":
    main()
