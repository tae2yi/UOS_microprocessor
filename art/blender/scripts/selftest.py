"""렌더 파이프라인 자체 시험 (카메라 B, contract §3.2·§3.7·§3.8·§4.4).
빈 장면에 바닥·뒤쪽 벽·기둥을 만들고 room 렌더를 돌려, 카메라 계산과 그림이 맞는지 확인합니다.

    blender -b --factory-startup -P art/blender/scripts/selftest.py -- --out <임시 폴더>
    (또는  py tools/render.py selftest)

확인하는 것
- 발자국(게임 좌표, 예전 55° 기준)이 계산과 맞는지, objects.csv 의 fg 열을 비웠는지
- camera.csv 줄과 방 그림·_n·_z 크기가 같은지, 방 밖이 검정·빈 곳인지
- room_pixel 식(u0 + 95·P·r, v0 − 95·P·u)이 블렌더 투영과 같은지
- 노멀맵 바닥 = (128, 209, 225), 깊이 그림에서 읽은 d 가 P·f 와 같은지
"""

import argparse
import csv
import os
import sys
from collections import Counter

import bpy
from bpy_extras.object_utils import world_to_camera_view
from mathutils import Vector

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render  # noqa: E402
import check_assets  # noqa: E402  (render 가 경로를 잡아 둠)

ROOM = "corridor"     # camera.csv 는 계약 방 이름만 받으므로 (임시 폴더에 씀)
PILLAR = dict(x=2.0, y=4.0, w=0.6, d=0.6, h=2.4)      # 바닥 (2.0~2.6, 4.0~4.6) m, 높이 2.4 m
TOL = 2                                                # 발자국 픽셀 허용 오차
FLOOR_N = (128, 209, 225)                              # 카메라 B 평평한 바닥 (§3.7)


def box(name, x, y, w, d, h, coll):
    bpy.ops.mesh.primitive_cube_add(size=1.0, location=(x + w / 2, y + d / 2, h / 2))
    ob = bpy.context.active_object
    ob.name = name
    ob.scale = (w, d, h)
    for c in ob.users_collection:
        c.objects.unlink(ob)
    coll.objects.link(ob)
    return ob


def build_scene():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    room = bpy.data.collections.new("room_test")
    scene.collection.children.link(room)
    box("floor", 0.0, 0.0, 8.8, 14.0, 0.02, room).location.z = -0.01
    box("wall_back", 0.0, 13.6, 8.8, 0.3, 2.6, room)
    pillar = bpy.data.collections.new("pillar_test")      # 발자국은 id 와 같은 이름의 컬렉션에서
    scene.collection.children.link(pillar)
    box("pillar_mesh", PILLAR["x"], PILLAR["y"], PILLAR["w"], PILLAR["d"], PILLAR["h"], pillar)
    light = bpy.data.objects.new("ceiling", bpy.data.lights.new("ceiling", "AREA"))
    light.data.size = 10.0
    light.data.energy = 600.0
    light.location = (4.4, 7.0, 6.0)
    scene.collection.objects.link(light)
    world = bpy.data.worlds.new("world")
    if world.node_tree is None:          # 5.x 는 처음부터 노드가 있음
        world.use_nodes = True
    world.node_tree.nodes["Background"].inputs[1].default_value = 0.4
    scene.world = world
    return scene


def write_csv(path):
    rows = [dict.fromkeys(check_assets.OBJECTS_HEADER, "")]
    rows[0].update(id="pillar_test", kind="hide", room=ROOM, x="0", y="0", w="1", h="1",
                   blocks_move="1", blocks_sight="1", fg="fg_%s_pillar.png" % ROOM, fg_x="1", fg_y="2")
    with open(path, "w", newline="", encoding="utf-8") as f:
        wr = csv.DictWriter(f, check_assets.OBJECTS_HEADER, lineterminator="\n")
        wr.writeheader()
        wr.writerows(rows)


def expect_footprint():
    s, k = render.PX_PER_M, render.FLOOR_Y_SCALE
    p = PILLAR
    top = render.SCREEN_H - (p["y"] + p["d"]) * k * s
    bot = render.SCREEN_H - p["y"] * k * s
    return (p["x"] * s, top, p["w"] * s, bot - top)


def read_u8(path):
    import numpy as np
    import OpenImageIO as oiio
    return np.asarray(oiio.ImageBuf(path).get_pixels(oiio.UINT8))


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    ap.add_argument("--samples", type=int, default=16)
    a = ap.parse_args(argv)
    out = os.path.abspath(a.out)
    os.makedirs(out, exist_ok=True)
    csv_path = os.path.join(out, "objects.csv")
    cam_csv = os.path.join(out, "camera.csv")
    write_csv(csv_path)

    scene = build_scene()
    render.cmd_room(argparse.Namespace(room=ROOM, out=out, csv=csv_path, camera_csv=cam_csv, samples=a.samples,
                                       sync_footprints=True, normals=True))
    fails = []

    def check(label, ok, text):
        print("%-14s %s  %s" % (label, text, "OK" if ok else "실패"))
        if not ok:
            fails.append(label)

    print("\n---- selftest (카메라 B) ----")
    with open(csv_path, newline="", encoding="utf-8") as f:
        row = next(csv.DictReader(f))
    got = tuple(int(row[c]) for c in ("x", "y", "w", "h"))
    want = expect_footprint()
    check("발자국", all(abs(g - w) <= TOL for g, w in zip(got, want)),
          "기대 (%s)  실제 (%s)" % (", ".join("%.1f" % v for v in want), ", ".join(str(v) for v in got)))
    check("fg 열 비움", not (row["fg"] or row["fg_x"] or row["fg_y"]), "fg=%r fg_x=%r fg_y=%r" %
          (row["fg"], row["fg_x"], row["fg_y"]))

    with open(cam_csv, newline="", encoding="utf-8") as f:
        cam_row = next(r for r in csv.DictReader(f) if r["room"] == ROOM)
    info = {k: float(v) for k, v in cam_row.items() if k != "room"}
    size = (int(info["width"]), int(info["height"]))
    names = ["bg_room_%s%s.png" % (ROOM, s) for s in ("", "_n", "_z")]
    formats = [check_assets.read_png_info(os.path.join(out, n))[:4] for n in names]
    check("크기·형식", all(fm == size + (8, 2) for fm in formats),
          "camera.csv %d×%d, 그림 %s" % (size + (", ".join("%d×%d %dbit 색%d" % fm for fm in formats),)))

    # room_pixel 식 = 블렌더 투영 (연속 좌표, 그림 왼쪽 위 모서리 (0, 0))
    cam = scene.camera
    worst = 0.0
    for p in ((0, 0, 0), (8.8, 14.0, 0), (2.3, 4.3, 2.4), (5.0, 1.0, 1.0)):
        u, v = render.room_pixel(p, info)
        c = world_to_camera_view(scene, cam, Vector(p))
        worst = max(worst, abs(u - c.x * size[0]), abs(v - (1 - c.y) * size[1]))
    check("픽셀 식", worst < 0.01, "블렌더 투영과 최대 차이 %.4fpx" % worst)

    img = read_u8(os.path.join(out, names[0]))
    nrm = read_u8(os.path.join(out, names[1]))
    dep = read_u8(os.path.join(out, names[2])).astype(int)
    check("방 밖", tuple(img[0, 0]) == (0, 0, 0) and tuple(dep[0, 0]) == render.DEPTH_EMPTY
          and tuple(nrm[0, 0]) == (128, 128, 255),
          "왼쪽 위 픽셀 색 %s, 깊이 %s, 노멀 %s" % tuple(tuple(int(c) for c in a[0, 0]) for a in (img, dep, nrm)))
    floor = Counter(tuple(int(c) for c in nrm[y, x]) for y in range(0, size[1], 8)
                    for x in range(0, size[0], 8) if dep[y, x][2] == 0).most_common(1)[0][0]
    check("노멀 바닥", all(abs(g - w) <= 2 for g, w in zip(floor, FLOOR_N)), "기대 %s  실제 %s" % (FLOOR_N, floor))

    f = -render.cam_b_axes()[2]
    span = info["zmax"] - info["zmin"]
    worst = 0.0
    for p in ((1.0, 2.0, 0.0), (6.0, 10.0, 0.0), (2.3, 4.3, 2.4), (4.4, 13.6, 1.5)):
        u, v = render.room_pixel(p, info)
        q = dep[int(v), int(u)]
        d = info["zmin"] + (q[0] * 256 + q[1]) / 65535.0 * span
        worst = max(worst, abs(d - Vector(p).dot(f)))
    check("깊이", worst < 0.03, "깊이 그림에서 읽은 d 와 P·f 의 최대 차이 %.4fm" % worst)

    print("결과: %s" % ("실패 " + ", ".join(fails) if fails else "통과"))
    sys.exit(1 if fails else 0)


main()
