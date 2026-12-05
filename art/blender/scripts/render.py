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


# ---------------------------------------------------------------- 노멀맵 (contract §3.7)
# 렌더 Normal 패스(월드 공간, 재질의 노멀맵·범프 굴곡 포함)를 합성의 File Output 으로 EXR 에 쓰고,
# 카메라 회전의 역을 곱해 카메라 공간(R = 화면 오른쪽, G = 화면 위, B = 카메라 쪽)으로 바꿔
# n × 0.5 + 0.5 를 8bit 로 저장합니다. 색 관리 없이 값 그대로.
# (Vector Transform 의 Camera 공간은 Z 가 반대라 쓰지 않음. 카메라 오브젝트의 로컬 축을 씁니다.)

NORMAL_TREE = "SD_NormalPass"
NORMAL_NODE = "sd_normal_out"
NORMAL_EMPTY = (0.0, 0.0, 1.0)      # 투명한 곳·맞은 것 없는 곳 (128, 128, 255)


def normal_output(scene, directory, name):
    """이번 렌더의 Normal 패스를 directory/name*.exr 로 쓰게 합니다. 그림(PNG)은 합성을 그대로 통과."""
    vl = bpy.context.view_layer if bpy.context.scene == scene else scene.view_layers[0]
    vl.use_pass_normal = True
    tree = bpy.data.node_groups.get(NORMAL_TREE)
    if tree is None:
        tree = bpy.data.node_groups.new(NORMAL_TREE, "CompositorNodeTree")
        tree.interface.new_socket("Image", in_out="OUTPUT", socket_type="NodeSocketColor")
        rl = tree.nodes.new("CompositorNodeRLayers")
        rl.name = "sd_layers"
        out = tree.nodes.new("NodeGroupOutput")
        tree.links.new(rl.outputs["Image"], out.inputs["Image"])
        fo = tree.nodes.new("CompositorNodeOutputFile")
        fo.name = NORMAL_NODE
        fo.format.media_type = "MULTI_LAYER_IMAGE"
        fo.format.file_format = "OPEN_EXR_MULTILAYER"
        fo.format.color_depth = "32"
        fo.file_output_items.new("VECTOR", "Normal")
        tree.links.new(rl.outputs["Normal"], fo.inputs["Normal"])
    rl = tree.nodes["sd_layers"]
    rl.scene = scene
    rl.layer = vl.name
    fo = tree.nodes[NORMAL_NODE]
    fo.directory = directory
    fo.file_name = name
    scene.compositing_node_group = tree
    scene.render.use_compositing = True


def normal_output_off(scene):
    scene.render.use_compositing = False
    if scene.compositing_node_group and scene.compositing_node_group.name == NORMAL_TREE:
        scene.compositing_node_group = None


def read_world_normals(directory, name):
    """normal_output 이 쓴 EXR → (높이, 너비, 3) 월드 노멀. 0번 행이 그림의 맨 위."""
    import glob
    import numpy as np
    import OpenImageIO as oiio
    found = sorted(glob.glob(os.path.join(directory, name + "*.exr")))
    if not found:
        raise SystemExit("Normal 패스 EXR 이 없습니다: %s/%s*.exr" % (directory, name))
    inp = oiio.ImageInput.open(found[-1])
    spec = inp.spec()
    px = inp.read_image("float")
    inp.close()
    names = list(spec.channelnames)
    idx = []
    for axis in "XYZ":
        hit = [i for i, n in enumerate(names) if "Normal" in n and n.endswith("." + axis)]
        if not hit:
            raise SystemExit("EXR 에 Normal.%s 채널이 없습니다: %s" % (axis, names))
        idx.append(hit[0])
    return np.ascontiguousarray(np.asarray(px)[:, :, idx], dtype=np.float32)


def camera_normals(world, cam):
    """월드 노멀 → 카메라 공간 단위 벡터. 길이가 0 인 곳(맞은 것 없음)은 NORMAL_EMPTY."""
    import numpy as np
    rot = np.array(cam.matrix_world.to_3x3(), dtype=np.float64)   # 열 = 카메라 x·y·z 축 (월드)
    n = world.astype(np.float64) @ rot                            # 각 축에 내적 = 회전의 역
    length = np.linalg.norm(n, axis=2)
    ok = length > 1e-4
    n[ok] /= length[ok][:, None]
    n[~ok] = NORMAL_EMPTY
    return n, ok


def write_normal_png(path, n, alpha=None):
    """카메라 공간 노멀 → 8bit PNG (alpha 를 주면 RGBA, 그 알파 그대로). 색 관리 없음."""
    import numpy as np
    import OpenImageIO as oiio
    enc = np.clip(np.rint((n * 0.5 + 0.5) * 255.0), 0, 255).astype(np.uint8)
    if alpha is not None:
        enc[alpha == 0] = np.rint((np.array(NORMAL_EMPTY) * 0.5 + 0.5) * 255).astype(np.uint8)
        enc = np.dstack([enc, alpha.astype(np.uint8)])
    h, w, c = enc.shape
    out = oiio.ImageOutput.create(path)
    spec = oiio.ImageSpec(w, h, c, oiio.UINT8)
    spec.attribute("oiio:ColorSpace", "Raw")
    out.open(path, spec)
    out.write_image(np.ascontiguousarray(enc))
    out.close()


def read_png_alpha(path):
    """PNG 의 알파 (높이, 너비) uint8. 0번 행이 맨 위."""
    import numpy as np
    import OpenImageIO as oiio
    inp = oiio.ImageInput.open(path)
    px = np.asarray(inp.read_image("uint8"))
    inp.close()
    return px[:, :, 3]


def normal_name(png_name):
    return png_name[:-4] + "_n.png"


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


def render_fg(scene, coll, out_dir, samples, normals=True):
    """coll 의 물체만 카메라에 보이게 (나머지는 그림자·반사에는 남김) 투명 렌더 → 잘라 저장.
    normals 면 같은 렌더의 Normal 패스를 같은 자리에서 잘라 fg_..._n.png (같은 알파)."""
    keep = set(coll.all_objects)
    saved = {}
    for ob in scene.objects:
        if ob not in keep and hasattr(ob, "visible_camera"):
            saved[ob] = ob.visible_camera
            ob.visible_camera = False
    apply_common(scene, SCREEN_W, SCREEN_H, alpha=True, samples=samples)
    work = tempfile.mkdtemp(prefix="sd_fg_")
    tmp = os.path.join(work, coll.name + "_full.png")
    if normals:
        normal_output(scene, work, coll.name + "_normal")
    try:
        render_to(scene, tmp)
    finally:
        for ob, v in saved.items():
            ob.visible_camera = v
        normal_output_off(scene)
    dst = os.path.join(out_dir, coll.name + ".png")
    box = crop_alpha(tmp, dst)
    os.remove(tmp)
    if box is None:
        print("[fg] %s: 보이는 부분이 없음 (카메라 밖?) — 건너뜀" % coll.name)
        return None
    print("[fg] %s.png  위치 (%d, %d)  크기 %d×%d" % ((coll.name,) + box))
    if normals:
        x, y, w, h = box
        n, _ = camera_normals(read_world_normals(work, coll.name + "_normal")[y:y + h, x:x + w], scene.camera)
        npath = os.path.join(out_dir, normal_name(coll.name + ".png"))
        write_normal_png(npath, n, read_png_alpha(dst))
        print("[fg] %s" % os.path.basename(npath))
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
        bg = "bg_room_%s.png" % args.room
        work = tempfile.mkdtemp(prefix="sd_bg_")
        if args.normals:
            normal_output(scene, work, "normal")
        try:
            render_to(scene, os.path.join(args.out, bg))
        finally:
            normal_output_off(scene)
        if args.normals:
            n, ok = camera_normals(read_world_normals(work, "normal"), scene.camera)
            write_normal_png(os.path.join(args.out, normal_name(bg)), n)
            print("[render] %s  (맞은 것 없는 픽셀 %d)" % (normal_name(bg), int((~ok).sum())))

    fg_pos = {}
    for coll in fg_collections(scene, args.room):
        box = render_fg(scene, coll, args.out, args.samples, args.normals)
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
    r.add_argument("--no-normals", dest="normals", action="store_false",
                   help="노멀맵(bg_room_<방>_n.png, fg_..._n.png)을 만들지 않음")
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
