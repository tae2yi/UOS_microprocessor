"""사일런트 다이얼 렌더 파이프라인 (Blender 4.2+ / 5.x, 창 없이 실행).

    blender -b art/blender/room_workroom.blend -P art/blender/scripts/render.py -- room workroom
    blender -b art/blender/safe_small.blend   -P art/blender/scripts/render.py -- still safe_small_bg

보통은 블렌더 위치를 찾아 주는 `py tools/render.py ...` 로 실행합니다 (art/blender/scripts/README.md).

room <방>   맵 카메라(정사영, 바닥에서 55°, 공통 축척)로 bg_room_<방>.png 를 렌더하고,
            fg_<방>_<물체> 컬렉션마다 그 물체만 투명 배경으로 렌더해 여백을 잘라
            fg_<방>_<물체>.png 로 저장한 뒤 objects.csv 의 fg_x, fg_y 를 채웁니다.
            --sync-footprints 를 주면 objects.csv id 와 이름이 같은 물체·컬렉션의
            바닥 발자국으로 x, y, w, h 도 다시 씁니다.
still <이름> 장면의 카메라로 한 장 렌더. 크기와 투명 여부는 check_assets.py 의 계약 규칙에서 가져옵니다.

규격 근거: docs/interface-contract.md §2·§3, docs/work-split.md §5.1.1.
"""

import argparse
import csv
import math
import os
import re
import sys
import tempfile

import bpy
from mathutils import Vector

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
sys.path.insert(0, os.path.join(REPO, "tools"))
import check_assets  # noqa: E402  (계약 규칙을 한 곳에서만 관리)

# ---------------------------------------------------------------- 공통 설정 (잠정 값은 첫 렌더 때 확정)

SCREEN_W, SCREEN_H = check_assets.SCREEN_W, check_assets.SCREEN_H
ELEVATION_DEG = 55.0        # 카메라가 바닥에서 기운 각도 (work-split §5.1.1)
PX_PER_M = 90.0             # 공통 축척: 바닥 1m = 가로 90px. 키 1.7m 캐릭터가 약 110px (잠정)
CAM_DISTANCE_M = 40.0       # 정사영이라 그림에는 영향 없음. 장면 전체가 클립 안에 들어가게만
VIEW_TRANSFORM = "AgX"      # 색 변환. Filmic/AgX 중 하나로 통일 (contract §2, 잠정)
LOOK = "None"
ENGINE = "CYCLES"           # fg 분리에 물체별 '카메라에 보이기' 끄기를 써서 Cycles 기준
SAMPLES = 128
MAP_CAMERA = "SD_MapCamera"

TILT = math.radians(90.0 - ELEVATION_DEG)          # 카메라를 수직에서 기울인 각도 (35°)
FLOOR_Y_SCALE = math.cos(TILT)                     # 바닥 깊이 1m → 세로 0.82m (화면)
HEIGHT_SCALE = math.sin(TILT)                      # 높이 1m → 세로 0.57m (화면)


# ---------------------------------------------------------------- 좌표 변환
# 맵 월드 좌표: 바닥이 z=0, x 는 오른쪽, y 는 카메라에서 멀어지는 쪽(화면 위쪽).
# 화면 왼쪽 아래 모서리(픽셀 0, 1280)가 바닥의 원점 (0, 0, 0).

def world_to_px(x, y, z=0.0):
    """월드 점 → 방 그림 픽셀 (px, py). py 는 아래쪽이 +."""
    return (x * PX_PER_M, SCREEN_H - (y * FLOOR_Y_SCALE + z * HEIGHT_SCALE) * PX_PER_M)


def px_to_floor(px, py):
    """방 그림 픽셀 → 바닥(z=0) 위의 월드 점 (x, y)."""
    return (px / PX_PER_M, (SCREEN_H - py) / (PX_PER_M * FLOOR_Y_SCALE))


def footprint_px(objects):
    """메시 물체들의 바닥 발자국(월드 경계 상자의 x·y 범위) → (x, y, w, h) 픽셀."""
    xs, ys = [], []
    for ob in objects:
        if ob.type != "MESH":
            continue
        for c in ob.bound_box:
            v = ob.matrix_world @ Vector(c)
            xs.append(v.x)
            ys.append(v.y)
    if not xs:
        return None
    x0, y0 = world_to_px(min(xs), max(ys))    # 화면 왼쪽 위 = 월드 x 최소, y 최대
    x1, y1 = world_to_px(max(xs), min(ys))
    x0, y0, x1, y1 = (int(round(v)) for v in (x0, y0, x1, y1))
    return (x0, y0, x1 - x0, y1 - y0)


# ---------------------------------------------------------------- 장면 설정

def setup_gpu(scene=None):
    """Cycles 를 GPU 로 (OptiX → CUDA → HIP → oneAPI → Metal). 없으면 CPU."""
    scene = scene or bpy.context.scene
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
        found = [d for d in prefs.devices if d.type == dev]
        if found:
            for d in prefs.devices:
                d.use = d.type == dev
            scene.cycles.device = "GPU"
            return dev
    prefs.compute_device_type = "NONE"
    scene.cycles.device = "CPU"
    return "CPU"


def apply_common(scene, width, height, alpha, samples=SAMPLES):
    """모든 렌더에 같은 크기·색·형식 규칙을 겁니다."""
    r = scene.render
    r.engine = ENGINE
    r.resolution_x, r.resolution_y, r.resolution_percentage = width, height, 100
    r.pixel_aspect_x = r.pixel_aspect_y = 1.0
    r.use_border = False
    r.film_transparent = alpha
    r.use_compositing = False
    r.use_sequencer = False
    s = r.image_settings
    s.file_format = "PNG"
    s.color_mode = "RGBA" if alpha else "RGB"
    s.color_depth = "8"
    s.compression = 90
    vs = scene.view_settings
    vs.view_transform = VIEW_TRANSFORM
    vs.look = LOOK
    vs.exposure = 0.0
    vs.gamma = 1.0
    scene.display_settings.display_device = "sRGB"
    if ENGINE == "CYCLES":
        c = scene.cycles
        c.samples = samples
        c.use_denoising = True
        c.seed = 0
        c.use_animated_seed = False


def setup_map_camera(scene):
    """맵 공통 카메라: 정사영, 바닥에서 55°, 화면 왼쪽 아래 = 바닥 원점, 1m = PX_PER_M px."""
    cam = bpy.data.objects.get(MAP_CAMERA)
    if cam is None or cam.type != "CAMERA":
        cam = bpy.data.objects.new(MAP_CAMERA, bpy.data.cameras.new(MAP_CAMERA))
        scene.collection.objects.link(cam)
    elif cam.name not in scene.objects:
        scene.collection.objects.link(cam)
    data = cam.data
    data.type = "ORTHO"
    data.sensor_fit = "VERTICAL"
    data.ortho_scale = SCREEN_H / PX_PER_M      # 화면 세로 1280px 이 담는 길이 (m)
    data.shift_x = data.shift_y = 0.0
    data.clip_start = 0.1
    data.clip_end = CAM_DISTANCE_M * 3
    # 화면 가운데 픽셀이 바라보는 바닥 점
    tx, ty = px_to_floor(SCREEN_W / 2.0, SCREEN_H / 2.0)
    view = Vector((0.0, math.sin(TILT), -math.cos(TILT)))
    cam.location = Vector((tx, ty, 0.0)) - view * CAM_DISTANCE_M
    cam.rotation_mode = "XYZ"
    cam.rotation_euler = (TILT, 0.0, 0.0)
    scene.camera = cam
    return cam


def render_to(scene, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    scene.render.filepath = path
    bpy.ops.render.render(write_still=True, scene=scene.name)
    print("[render] %s" % path)


# ---------------------------------------------------------------- 전경(fg) 분리

def scene_collections(scene):
    return [scene.collection] + list(scene.collection.children_recursive)


def fg_collections(scene, room):
    rx = re.compile(r"^fg_%s_[a-z0-9_]+$" % re.escape(room))
    return sorted((c for c in scene_collections(scene)[1:] if rx.match(c.name)), key=lambda c: c.name)


def crop_alpha(src, dst, threshold=0.5 / 255):
    """투명 여백을 잘라 dst 로 저장. 반환: 왼쪽 위 (x, y) 와 크기 (w, h). 아무것도 없으면 None."""
    import numpy as np
    img = bpy.data.images.load(src, check_existing=False)
    try:
        w, h = img.size
        px = np.empty(w * h * 4, dtype=np.float32)
        img.pixels.foreach_get(px)
        px = px.reshape(h, w, 4)                       # 0번 행이 그림의 맨 아래
        mask = px[:, :, 3] > threshold
        if not mask.any():
            return None
        rows = np.where(mask.any(axis=1))[0]
        cols = np.where(mask.any(axis=0))[0]
        r0, r1, c0, c1 = rows[0], rows[-1], cols[0], cols[-1]
        crop = np.ascontiguousarray(px[r0:r1 + 1, c0:c1 + 1])
        ch, cw = crop.shape[:2]
        out = bpy.data.images.new("sd_crop", cw, ch, alpha=True)
        try:
            out.colorspace_settings.name = img.colorspace_settings.name
            out.pixels.foreach_set(crop.ravel())
            out.filepath_raw = dst
            out.file_format = "PNG"
            out.save()
        finally:
            bpy.data.images.remove(out)
        return (int(c0), int(h - 1 - r1), int(cw), int(ch))
    finally:
        bpy.data.images.remove(img)


def render_fg(scene, coll, out_dir, samples):
    """coll 의 물체만 카메라에 보이게 (나머지는 그림자·반사에는 남김) 투명 렌더 → 잘라 저장."""
    keep = set(coll.all_objects)
    saved = {}
    for ob in scene.objects:
        if ob not in keep and hasattr(ob, "visible_camera"):
            saved[ob] = ob.visible_camera
            ob.visible_camera = False
    apply_common(scene, SCREEN_W, SCREEN_H, alpha=True, samples=samples)
    tmp = os.path.join(tempfile.mkdtemp(prefix="sd_fg_"), coll.name + "_full.png")
    try:
        render_to(scene, tmp)
    finally:
        for ob, v in saved.items():
            ob.visible_camera = v
    dst = os.path.join(out_dir, coll.name + ".png")
    box = crop_alpha(tmp, dst)
    os.remove(tmp)
    if box is None:
        print("[fg] %s: 보이는 부분이 없음 (카메라 밖?) — 건너뜀" % coll.name)
        return None
    print("[fg] %s.png  위치 (%d, %d)  크기 %d×%d" % ((coll.name,) + box))
    return box


# ---------------------------------------------------------------- objects.csv

def update_objects_csv(path, fg_pos, footprints):
    """fg_pos: {fg 파일 이름: (x, y)}, footprints: {id: (x, y, w, h)}. 찾지 못한 이름 목록 반환."""
    with open(path, newline="", encoding="utf-8-sig") as f:
        rows = list(csv.reader(f))
    header = [c.strip() for c in rows[0]]
    if header != check_assets.OBJECTS_HEADER:
        raise SystemExit("objects.csv 열 이름이 계약과 다릅니다: %s" % path)
    col = {k: i for i, k in enumerate(header)}
    left_fg, left_fp = set(fg_pos), set(footprints)
    for r in rows[1:]:
        if len(r) != len(header):
            continue
        fg, oid = r[col["fg"]].strip(), r[col["id"]].strip()
        if fg in fg_pos:
            r[col["fg_x"]], r[col["fg_y"]] = str(fg_pos[fg][0]), str(fg_pos[fg][1])
            left_fg.discard(fg)
        if oid in footprints:
            x, y, w, h = footprints[oid]
            r[col["x"]], r[col["y"]] = str(x), str(y)
            if r[col["kind"]].strip() not in check_assets.POINT_KINDS:
                r[col["w"]], r[col["h"]] = str(w), str(h)
            left_fp.discard(oid)
    with open(path, "w", newline="", encoding="utf-8") as f:
        csv.writer(f, lineterminator="\n").writerows(rows)
    return sorted(left_fg), sorted(left_fp)


def collect_footprints(scene, ids):
    """objects.csv id 와 이름이 같은 컬렉션(우선) 또는 물체의 발자국."""
    bpy.context.view_layer.update()      # 방금 바꾼 위치·크기를 matrix_world 에 반영
    colls = {c.name: c for c in scene_collections(scene)[1:]}
    out = {}
    for oid in ids:
        if oid in colls:
            fp = footprint_px(colls[oid].all_objects)
        elif oid in scene.objects:
            ob = scene.objects[oid]
            if ob.type == "EMPTY":       # 점(spawn·patrol)은 빈 물체 위치로
                px, py = world_to_px(ob.matrix_world.translation.x, ob.matrix_world.translation.y)
                fp = (int(round(px)), int(round(py)), 0, 0)
            else:
                fp = footprint_px([ob])
        else:
            continue
        if fp:
            out[oid] = fp
    return out


def csv_ids(path):
    with open(path, newline="", encoding="utf-8-sig") as f:
        return [r["id"].strip() for r in csv.DictReader(f) if r.get("id")]


# ---------------------------------------------------------------- 명령

def cmd_room(args):
    scene = bpy.context.scene
    print("[room] %s  장치=%s  축척=%.1fpx/m  카메라=%g°  색=%s" %
          (args.room, setup_gpu(scene), PX_PER_M, ELEVATION_DEG, VIEW_TRANSFORM))
    setup_map_camera(scene)

    footprints = {}
    if args.sync_footprints:
        if not os.path.isfile(args.csv):
            raise SystemExit("--sync-footprints 에는 objects.csv 가 필요합니다: %s" % args.csv)
        footprints = collect_footprints(scene, csv_ids(args.csv))
        for oid, fp in sorted(footprints.items()):
            print("[footprint] %-20s x=%d y=%d w=%d h=%d" % ((oid,) + fp))

    if not args.fg_only:
        apply_common(scene, SCREEN_W, SCREEN_H, alpha=False, samples=args.samples)
        render_to(scene, os.path.join(args.out, "bg_room_%s.png" % args.room))

    fg_pos = {}
    for coll in fg_collections(scene, args.room):
        box = render_fg(scene, coll, args.out, args.samples)
        if box:
            fg_pos[coll.name + ".png"] = box[:2]
    if not fg_pos:
        print("[fg] fg_%s_* 컬렉션이 없음" % args.room)

    if os.path.isfile(args.csv) and (fg_pos or footprints):
        left_fg, left_fp = update_objects_csv(args.csv, fg_pos, footprints)
        print("[csv] %s 갱신 (fg %d개, 발자국 %d개)" % (args.csv, len(fg_pos) - len(left_fg),
                                                  len(footprints) - len(left_fp)))
        for name in left_fg:
            print("[csv] 경고: fg 열이 %s 인 행이 없음 — objects.csv 에 행을 추가하세요" % name)
    elif fg_pos:
        print("[csv] %s 가 없어 위치만 출력했습니다" % args.csv)


def cmd_still(args):
    name = args.name[:-4] if args.name.endswith(".png") else args.name
    # 장면 고르기: --scene, 아니면 그림 이름과 같은 장면, 아니면 현재 장면
    scene_name = args.scene or (name if name in bpy.data.scenes else None)
    if scene_name and scene_name not in bpy.data.scenes:
        raise SystemExit("장면이 없습니다: %s (있는 장면: %s)" % (scene_name, ", ".join(bpy.data.scenes.keys())))
    scene = bpy.data.scenes[scene_name] if scene_name else bpy.context.scene
    rule = next(((size, mx, alpha) for rx, size, mx, alpha in check_assets.IMAGE_RULES
                 if rx.match(name + ".png")), None)
    if rule is None:
        raise SystemExit("계약 그림 목록에 없는 이름: %s (docs/interface-contract.md §3)" % name)
    size, max_size, alpha = rule
    if args.size:
        w, h = (int(v) for v in args.size.lower().split("x"))
        if size and (w, h) != size:
            raise SystemExit("%s 는 %d×%d 로 정해져 있습니다" % (name, size[0], size[1]))
    elif size:
        w, h = size
    else:
        raise SystemExit("%s 는 크기가 정해져 있지 않아 --size 너비x높이 가 필요합니다" % name)
    if scene.camera is None:
        raise SystemExit("장면에 카메라가 없습니다")
    print("[still] %s  장면=%s  %d×%d  %s  장치=%s" % (name, scene.name, w, h, "RGBA" if alpha else "RGB",
                                                    setup_gpu(scene)))
    apply_common(scene, w, h, alpha=alpha, samples=args.samples)
    render_to(scene, os.path.join(args.out, name + ".png"))


def parse(argv):
    common = argparse.ArgumentParser(add_help=False)
    common.add_argument("--out", default=os.path.join(REPO, "art", "render"), help="PNG 저장 폴더")
    common.add_argument("--samples", type=int, default=SAMPLES)
    ap = argparse.ArgumentParser(prog="render.py")
    sub = ap.add_subparsers(dest="cmd", required=True)
    r = sub.add_parser("room", parents=[common])
    r.add_argument("room")
    r.add_argument("--csv", default=os.path.join(REPO, "art", "map", "objects.csv"))
    r.add_argument("--sync-footprints", action="store_true")
    r.add_argument("--fg-only", action="store_true", help="배경은 건너뛰고 fg 만")
    s = sub.add_parser("still", parents=[common])
    s.add_argument("name")
    s.add_argument("--size", help="크기가 정해지지 않은 그림(fg_, fx_, ui_logo)의 너비x높이")
    s.add_argument("--scene", help="렌더할 장면 (기본: 그림 이름과 같은 장면, 없으면 현재 장면)")
    return ap.parse_args(argv)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    args = parse(argv)
    args.out = os.path.abspath(args.out)
    if args.cmd == "room":
        args.csv = os.path.abspath(args.csv)
        cmd_room(args)
    else:
        cmd_still(args)


if __name__ == "__main__":
    main()
