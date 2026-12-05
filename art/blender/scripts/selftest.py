"""렌더 파이프라인 자체 시험. 빈 장면에 바닥·뒤쪽 벽·기둥을 만들고 room 렌더를 돌려
기둥의 fg 위치와 발자국이 카메라 계산과 맞는지 확인합니다.

    blender -b --factory-startup -P art/blender/scripts/selftest.py -- --out <임시 폴더>
    (또는  py tools/render.py selftest)
"""

import argparse
import csv
import os
import sys

import bpy

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render  # noqa: E402
import check_assets  # noqa: E402  (render 가 경로를 잡아 둠)

ROOM = "test"
PILLAR = dict(x=2.0, y=4.0, w=0.6, d=0.6, h=2.4)      # 바닥 (2.0~2.6, 4.0~4.6) m, 높이 2.4 m
TOL = 2                                                # 픽셀 허용 오차 (안티에일리어싱)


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
    fg = bpy.data.collections.new("fg_%s_pillar" % ROOM)
    scene.collection.children.link(fg)
    box("floor", 0.0, 0.0, 8.8, 14.0, 0.02, room).location.z = -0.01
    box("wall_back", 0.0, 13.6, 8.8, 0.3, 2.6, room)
    box("pillar_test", PILLAR["x"], PILLAR["y"], PILLAR["w"], PILLAR["d"], PILLAR["h"], fg)
    sun = bpy.data.objects.new("sun", bpy.data.lights.new("sun", "SUN"))
    sun.data.energy = 3.0
    sun.rotation_euler = (0.7, 0.2, 0.5)
    scene.collection.objects.link(sun)
    world = bpy.data.worlds.new("world")
    if world.node_tree is None:          # 5.x 는 처음부터 노드가 있음
        world.use_nodes = True
    world.node_tree.nodes["Background"].inputs[1].default_value = 0.4
    scene.world = world
    return scene


def write_csv(path):
    rows = [dict.fromkeys(check_assets.OBJECTS_HEADER, "")]
    rows[0].update(id="pillar_test", kind="hide", room=ROOM, x="0", y="0", w="1", h="1",
                   blocks_move="1", blocks_sight="1", fg="fg_%s_pillar.png" % ROOM)
    with open(path, "w", newline="", encoding="utf-8") as f:
        wr = csv.DictWriter(f, check_assets.OBJECTS_HEADER, lineterminator="\n")
        wr.writeheader()
        wr.writerows(rows)


def expect():
    s, k, z = render.PX_PER_M, render.FLOOR_Y_SCALE, render.HEIGHT_SCALE
    p = PILLAR
    fp_x, fp_w = p["x"] * s, p["w"] * s
    fp_top = render.SCREEN_H - (p["y"] + p["d"]) * k * s
    fp_bot = render.SCREEN_H - p["y"] * k * s
    fg_top = render.SCREEN_H - ((p["y"] + p["d"]) * k + p["h"] * z) * s
    return dict(fp=(fp_x, fp_top, fp_w, fp_bot - fp_top), fg=(fp_x, fg_top, fp_w, fp_bot - fg_top))


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    ap.add_argument("--samples", type=int, default=16)
    a = ap.parse_args(argv)
    out = os.path.abspath(a.out)
    os.makedirs(out, exist_ok=True)
    csv_path = os.path.join(out, "objects.csv")
    write_csv(csv_path)

    build_scene()
    render.cmd_room(argparse.Namespace(room=ROOM, out=out, csv=csv_path, samples=a.samples,
                                       sync_footprints=True, fg_only=False, normals=True))

    with open(csv_path, newline="", encoding="utf-8") as f:
        row = next(csv.DictReader(f))
    got_fp = tuple(int(row[c]) for c in ("x", "y", "w", "h"))
    fg_file = os.path.join(out, "fg_%s_pillar.png" % ROOM)
    fw, fh, depth, color, _ = check_assets.read_png_info(fg_file)
    got_fg = (int(row["fg_x"]), int(row["fg_y"]), fw, fh)
    bw, bh, bdepth, bcolor, _ = check_assets.read_png_info(os.path.join(out, "bg_room_%s.png" % ROOM))
    exp = expect()

    fails = []

    def check(label, got, want):
        bad = any(abs(g - w) > TOL for g, w in zip(got, want))
        print("%-10s 기대 (%s)  실제 (%s)  %s" % (label, ", ".join("%.1f" % v for v in want),
                                             ", ".join(str(v) for v in got), "실패" if bad else "OK"))
        if bad:
            fails.append(label)

    print("\n---- selftest ----")
    check("발자국", got_fp, exp["fp"])
    check("fg 위치", got_fg, exp["fg"])
    if (bw, bh, bdepth, bcolor) != (800, 1280, 8, 2):
        fails.append("bg 형식")
    print("bg_room    %d×%d %dbit %s" % (bw, bh, bdepth, check_assets.COLOR_NAMES.get(bcolor)))
    if (depth, color) != (8, 6):
        fails.append("fg 형식")
    print("fg         %d×%d %dbit %s" % (fw, fh, depth, check_assets.COLOR_NAMES.get(color)))
    # 노멀맵 (contract §3.7): 가장 흔한 값 = 평평한 바닥 (128, 201, 232), fg_n 은 fg 와 같은 알파
    from collections import Counter
    _, _, _, rows = check_assets.read_png_rows(os.path.join(out, "bg_room_%s_n.png" % ROOM))
    floor = Counter(tuple(r[x:x + 3]) for r in rows[::8] for x in range(0, 800 * 3, 24)).most_common(1)[0][0]
    print("bg_n 바닥   기대 (128, 201, 232)  실제 %s" % (floor,))
    if any(abs(a - b) > 2 for a, b in zip(floor, (128, 201, 232))):
        fails.append("노멀맵 바닥")
    _, _, _, frows = check_assets.read_png_rows(fg_file)
    _, _, nch, nrows = check_assets.read_png_rows(os.path.join(out, "fg_%s_pillar_n.png" % ROOM))
    same = nch == 4 and all(a[3::4] == b[3::4] for a, b in zip(frows, nrows))
    print("fg_n 알파   %s" % ("fg 와 같음" if same else "다름"))
    if not same:
        fails.append("fg_n 알파")
    print("결과: %s" % ("실패 " + ", ".join(fails) if fails else "통과"))
    sys.exit(1 if fails else 0)


main()
