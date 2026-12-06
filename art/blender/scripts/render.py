"""사일런트 다이얼 렌더 파이프라인 (Blender 4.2+ / 5.x, 창 없이 실행).

    blender -b art/blender/room_workroom.blend -P art/blender/scripts/render.py -- room workroom
    blender -b art/blender/safe_small.blend   -P art/blender/scripts/render.py -- still safe_small_bg

보통은 블렌더 위치를 찾아 주는 `py tools/render.py ...` 로 실행합니다 (art/blender/scripts/README.md).

room <방>   카메라 B(정사영, rotation_euler (40°, 0, 20°), 95px/m)로 방 전체가 들어가는
            bg_room_<방>.png(방 밖은 검정)와 같은 렌더의 노멀 _n, 깊이 _z 를 렌더하고,
            art/map/camera.csv 의 그 방 줄(크기, 월드 원점 픽셀, 깊이 범위)을 씁니다.
            장면에 밤 조명(sd_night 컬렉션, build_rooms.py)이 있으면 같은 카메라로 손전등을 끈 밤의 방
            bg_room_<방>_a.png 도 렌더합니다 (12/06). --no-ambient 로 끄고, --only-ambient 로 그것만 다시 뽑습니다.
            objects.csv 에서 그 방의 fg, fg_x, fg_y 는 비웁니다 (가림은 깊이 그림으로, contract §3.2).
            --sync-footprints 를 주면 objects.csv id 와 이름이 같은 물체·컬렉션의
            바닥 발자국으로 x, y, w, h 도 다시 씁니다 (게임 좌표, 예전 55° 기준 그대로).
still <이름> 장면의 카메라로 한 장 렌더. 크기와 투명 여부는 check_assets.py 의 계약 규칙에서 가져옵니다.

규격 근거: docs/interface-contract.md §2·§3, docs/work-split.md §5.1.1.
"""

import argparse
import csv
import math
import os
import sys
import tempfile

import bpy
from mathutils import Euler, Vector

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
ENGINE = "CYCLES"           # Normal·Depth 패스와 물체별 '카메라에 보이기'를 써서 Cycles 기준
SAMPLES = 128
MAP_CAMERA = "SD_MapCamera"

TILT = math.radians(90.0 - ELEVATION_DEG)          # 카메라를 수직에서 기울인 각도 (35°)
FLOOR_Y_SCALE = math.cos(TILT)                     # 바닥 깊이 1m → 세로 0.82m (화면)
HEIGHT_SCALE = math.sin(TILT)                      # 높이 1m → 세로 0.57m (화면)

# 카메라 B (contract §3.2, 12/05 사용자 결정): 방 그림과 스프라이트가 모두 이 카메라.
# 위의 55° 값은 게임 좌표(objects.csv, world_to_px·px_to_floor)와 배치도(build_map)에만 남습니다.
CAM_B_ROT = (math.radians(40.0), 0.0, math.radians(20.0))   # 바닥에서 50° 내려다보고 20° 돌림
CAM_B_PX_PER_M = 95.0
ROOM_MARGIN_PX = 24         # 방 그림 가장자리의 검정 여백
ROOM_MAX = check_assets.ROOM_MAX
DEPTH_EMPTY = (255, 255, 255)                      # 깊이 그림의 빈 곳 (§3.8)

# 밤 분위기 층 bg_room_<방>_a.png (12/06): 손전등을 끈 밤의 방. 앱이 ambient(_a) + albedo(bg) × 손전등 으로 합칩니다.
# 장면 약속 (build_rooms.py): 컬렉션 sd_flat = 평평한 렌더의 빛, sd_night = 밤의 빛과 빛 가리개(카메라에 안 보임),
# 노드 그룹 SD_Night 의 값 0/1 = 빛나는 재질 스위치, 월드 world_night.
NIGHT_COLL, FLAT_COLL = "sd_night", "sd_flat"
NIGHT_GROUP, NIGHT_VALUE, NIGHT_WORLD = "SD_Night", "sd_night_value", "world_night"
AMBIENT_SAMPLES = 768       # 간접광이 많아 평평한 렌더보다 샘플을 더 씀
AMBIENT_EXPOSURE = 0.0      # 밤 렌더의 노출 (스톱)
AMBIENT_BLOOM = 0.35        # 전구·창 둘레에 번지는 빛 (0 이면 끔)
AMBIENT_SAT = 1.12          # 채도
AMBIENT_CUT_H = 3.15        # 이 높이(m)보다 위 = 잘라 낸 벽·기둥의 윗면. 천장에 닿아 빛이 안 드니 색 그림에서 어둡게 만들어 씀
AMBIENT_CUT_TINT = (0.10, 0.145, 0.20)
CAMERA_CSV = os.path.join(REPO, "art", "map", "camera.csv")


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


def _map_camera(scene):
    cam = bpy.data.objects.get(MAP_CAMERA)
    if cam is None or cam.type != "CAMERA":
        cam = bpy.data.objects.new(MAP_CAMERA, bpy.data.cameras.new(MAP_CAMERA))
        scene.collection.objects.link(cam)
    elif cam.name not in scene.objects:
        scene.collection.objects.link(cam)
    return cam


def setup_map_camera(scene):
    """예전 맵 카메라(배치도용): 정사영, 바닥에서 55°, 화면 왼쪽 아래 = 바닥 원점, 1m = PX_PER_M px."""
    cam = _map_camera(scene)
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


# ---------------------------------------------------------------- 카메라 B (contract §3.2)
# 월드 점 P(m)가 방 그림에 찍히는 픽셀 = (u0 + 95·(P·r), v0 − 95·(P·u)). u0, v0 는 camera.csv.
# 픽셀 좌표는 블렌더 투영 그대로 연속 좌표: 그림 왼쪽 위 모서리가 (0, 0), 픽셀 (i, j) 가운데는 (i+0.5, j+0.5).

def cam_b_axes():
    """카메라 B 의 축 (월드): 오른쪽 r, 위 u, 카메라 쪽 b. 보는 방향 f = −b."""
    m = Euler(CAM_B_ROT, "XYZ").to_matrix()
    return m.col[0].copy(), m.col[1].copy(), m.col[2].copy()


def render_meshes(scene):
    """렌더에서 카메라에 보이는 메시 물체."""
    return [ob for ob in scene.objects
            if ob.type == "MESH" and not ob.hide_render and getattr(ob, "visible_camera", True)]


def setup_room_camera(scene, margin=ROOM_MARGIN_PX):
    """방 전체(보이는 메시 모두)가 들어가게 카메라 B 를 놓고 그림 크기를 정합니다.
    반환: (카메라, camera.csv 한 줄 {width, height, u0, v0, zmin, zmax})."""
    bpy.context.view_layer.update()
    r, u, b = cam_b_axes()
    pts = [ob.matrix_world @ Vector(c) for ob in render_meshes(scene) for c in ob.bound_box]
    if not pts:
        raise SystemExit("렌더할 메시가 없습니다")
    pr, pu, pb = ([p.dot(a) for p in pts] for a in (r, u, b))
    s = CAM_B_PX_PER_M
    width = int(math.ceil((max(pr) - min(pr)) * s)) + 2 * margin
    height = int(math.ceil((max(pu) - min(pu)) * s)) + 2 * margin
    if width > ROOM_MAX or height > ROOM_MAX:
        raise SystemExit("방 그림 %d×%d 가 %d 을 넘습니다 (contract §3.2)" % (width, height, ROOM_MAX))
    # 방 가운데를 그림 가운데에. 월드 원점의 픽셀(u0, v0)이 정수가 되게 반 픽셀 안에서 맞춤
    u0 = int(round(width / 2.0 - s * (max(pr) + min(pr)) / 2.0))
    v0 = int(round(height / 2.0 + s * (max(pu) + min(pu)) / 2.0))
    front = max(pb) + 5.0                        # 카메라는 모든 물체보다 카메라 쪽에
    cam = _map_camera(scene)
    d = cam.data
    d.type = "ORTHO"
    d.sensor_fit = "VERTICAL"
    d.ortho_scale = height / s
    d.shift_x = d.shift_y = 0.0
    d.clip_start = 0.1
    d.clip_end = front - min(pb) + 5.0
    cam.location = r * ((width / 2.0 - u0) / s) + u * ((v0 - height / 2.0) / s) + b * front
    cam.rotation_mode = "XYZ"
    cam.rotation_euler = CAM_B_ROT
    scene.camera = cam
    dmin, dmax = -max(pb), -min(pb)              # d = P·f = −P·b
    info = dict(width=width, height=height, u0=u0, v0=v0,
                zmin=math.floor((dmin - 0.25) * 2.0) / 2.0, zmax=math.ceil((dmax + 0.25) * 2.0) / 2.0)
    return cam, info


def room_pixel(p, info):
    """월드 점 → 카메라 B 방 그림의 픽셀 (연속 좌표)."""
    r, u, _ = cam_b_axes()
    p = Vector(p)
    return (info["u0"] + CAM_B_PX_PER_M * p.dot(r), info["v0"] - CAM_B_PX_PER_M * p.dot(u))


def black_outside(scene):
    """방 밖은 검정 (§3.2): 카메라가 곧바로 보는 월드만 검정으로, 물체를 비추는 주변광은 그대로."""
    w = scene.world
    if w is None or w.node_tree is None or "sd_black" in w.node_tree.nodes:
        return
    nt = w.node_tree
    out = next((n for n in nt.nodes if n.type == "OUTPUT_WORLD"), None)
    if out is None or not out.inputs["Surface"].links:
        return
    src = out.inputs["Surface"].links[0].from_socket
    black = nt.nodes.new("ShaderNodeBackground")
    black.name = "sd_black"
    black.inputs["Color"].default_value = (0.0, 0.0, 0.0, 1.0)
    black.inputs["Strength"].default_value = 0.0
    path = nt.nodes.new("ShaderNodeLightPath")
    mix = nt.nodes.new("ShaderNodeMixShader")
    nt.links.new(path.outputs["Is Camera Ray"], mix.inputs["Fac"])
    nt.links.new(src, mix.inputs[1])
    nt.links.new(black.outputs["Background"], mix.inputs[2])
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])


# ---------------------------------------------------------------- 밤 분위기 층 (_a)

def has_night():
    return NIGHT_COLL in bpy.data.collections


def night_mode(scene, on):
    """밤 조명 켜기/끄기: 빛 컬렉션, 빛나는 재질 스위치, 월드."""
    for name, hide in ((NIGHT_COLL, not on), (FLAT_COLL, on)):
        c = bpy.data.collections.get(name)
        if c is not None:
            c.hide_render = hide
    g = bpy.data.node_groups.get(NIGHT_GROUP)
    if g is not None and NIGHT_VALUE in g.nodes:
        g.nodes[NIGHT_VALUE].outputs[0].default_value = 1.0 if on else 0.0
    if on:
        scene["sd_flat_world"] = scene.world.name if scene.world else ""
        w = bpy.data.worlds.get(NIGHT_WORLD)
        if w is not None:
            scene.world = w
    elif scene.get("sd_flat_world"):
        scene.world = bpy.data.worlds.get(scene["sd_flat_world"]) or scene.world
    c = scene.cycles
    if on:
        c.sample_clamp_indirect = 4.0        # 반딧불 노이즈 줄임
        c.caustics_reflective = c.caustics_refractive = False
        scene.view_settings.exposure = float(scene.get("sd_night_exposure", AMBIENT_EXPOSURE))
    else:
        c.sample_clamp_indirect = 10.0
        scene.view_settings.exposure = 0.0


def _blur(a, radius):
    """상자 흐림 세 번 = 가우스에 가까운 흐림 (numpy 만으로). a: (높이, 너비, 채널)."""
    import numpy as np
    r = max(1, int(radius))
    for _ in range(3):
        for axis in (0, 1):
            pad = [(0, 0)] * a.ndim
            pad[axis] = (r + 1, r)
            c = np.cumsum(np.pad(a, pad, mode="edge"), axis=axis, dtype=np.float64)
            n = a.shape[axis]
            hi = np.take(c, np.arange(2 * r + 1, 2 * r + 1 + n), axis=axis)
            lo = np.take(c, np.arange(0, n), axis=axis)
            a = ((hi - lo) / (2 * r + 1)).astype(np.float32)
    return a


def _read_rgb(path):
    import numpy as np
    import OpenImageIO as oiio
    inp = oiio.ImageInput.open(path)
    spec = inp.spec()
    img = np.asarray(inp.read_image("float")).reshape(spec.height, spec.width, spec.nchannels)[:, :, :3].copy()
    inp.close()
    return img


def finish_ambient(src, dst, empty, cut=None, flat_png=None):
    """밤 렌더(16bit PNG) → bg_room_<방>_a.png: 잘린 윗면, 빛 번짐, 채도, 방 밖 검정, 8bit RGB.
    cut: 잘라 낸 벽·기둥 윗면 화소 (천장에 닿아 밤 렌더에서는 까맣거나 얼룩짐) → 색 그림(flat_png)을 어둡고 푸르게 한 값으로.
    반환: 방 안 화소의 평균 밝기 (sRGB 값 0~1)."""
    import numpy as np
    img = _read_rgb(src)
    inside = ~empty
    img[empty] = 0.0
    if cut is not None and cut.any():
        if flat_png and os.path.isfile(flat_png):
            flat = _read_rgb(flat_png)
            if flat.shape == img.shape:
                img[cut] = flat[cut] * np.array(AMBIENT_CUT_TINT, np.float32)
        else:
            img[cut] = np.array(AMBIENT_CUT_TINT, np.float32) * 0.4
    if AMBIENT_BLOOM > 0:
        lum = img @ np.array([0.2126, 0.7152, 0.0722], np.float32)
        bright = img * np.clip((lum - 0.55) / 0.35, 0.0, 1.0)[..., None]
        img = img + AMBIENT_BLOOM * (0.6 * _blur(bright, 3) + 0.9 * _blur(bright, 10) + 0.8 * _blur(bright, 28))
    if AMBIENT_SAT != 1.0:
        lum = (img @ np.array([0.2126, 0.7152, 0.0722], np.float32))[..., None]
        img = lum + (img - lum) * AMBIENT_SAT
    img = np.clip(img, 0.0, 1.0)
    img[empty] = 0.0
    _write_png_u8(dst, np.rint(img * 255.0).astype(np.uint8))
    lum = img @ np.array([0.2126, 0.7152, 0.0722], np.float32)
    return float(lum[inside].mean()) if inside.any() else 0.0


def render_ambient(scene, cam, out_path, samples, flat_empty=None):
    """같은 카메라로 밤 조명을 켜고 _a 를 렌더합니다. flat_empty: 평평한 렌더의 빈 곳 마스크 (맞는지 확인용)."""
    import numpy as np
    work = tempfile.mkdtemp(prefix="sd_night_")
    night_mode(scene, True)
    black_outside(scene)
    scene.cycles.samples = samples
    s = scene.render.image_settings
    s.color_depth = "16"
    normal_output(scene, work, "night")
    tmp = os.path.join(work, "night.png")
    try:
        render_to(scene, tmp)
    finally:
        normal_output_off(scene)
        night_mode(scene, False)
        s.color_depth = "8"
    z = read_depth(work, "night")
    empty = ~np.isfinite(z) | (z > 1e5)
    # 화소의 월드 높이: P = 카메라 위치 + (화면 오른쪽·위 성분) + Z·f. 오른쪽 축은 수평이라 높이에 안 들어감
    mw = cam.matrix_world.to_3x3()
    h, w = z.shape
    up = (h / 2.0 - (np.arange(h, dtype=np.float64)[:, None] + 0.5)) / CAM_B_PX_PER_M * (100.0 / scene.render.resolution_percentage)
    height = cam.matrix_world.translation.z + up * mw.col[1].z - np.where(empty, 0.0, z) * mw.col[2].z
    cut = ~empty & (height > AMBIENT_CUT_H)
    if flat_empty is not None and flat_empty.shape == empty.shape:
        diff = int((flat_empty != empty).sum())
        print("[render] 밤 렌더와 평평한 렌더의 방 윤곽 차이 %d 픽셀%s" % (diff, "" if diff == 0 else "  ← 경고: 같은 카메라·같은 물체여야 함"))
    mean = finish_ambient(tmp, out_path, empty, cut, out_path[:-6] + ".png")
    print("[render] %s  (방 안 평균 밝기 %.1f%%)" % (out_path, mean * 100.0))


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
    """이번 렌더의 Normal·Depth 패스를 directory/name*.exr 로 쓰게 합니다. 그림(PNG)은 합성을 그대로 통과."""
    vl = bpy.context.view_layer if bpy.context.scene == scene else scene.view_layers[0]
    vl.use_pass_normal = True
    vl.use_pass_z = True
    tree = bpy.data.node_groups.get(NORMAL_TREE)
    if tree is not None and "Depth" not in tree.nodes[NORMAL_NODE].inputs:
        bpy.data.node_groups.remove(tree)        # 예전(노멀만) 트리
        tree = None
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
        fo.file_output_items.new("FLOAT", "Depth")
        tree.links.new(rl.outputs["Normal"], fo.inputs["Normal"])
        tree.links.new(rl.outputs["Depth"], fo.inputs["Depth"])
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


def _read_exr(directory, name):
    """normal_output 이 쓴 EXR → {채널 이름: (높이, 너비) float32}. 0번 행이 그림의 맨 위.
    블렌더 5.3 은 입력마다 다른 부분 그림(subimage)에 쓰므로 (Normal 은 0번, Depth 는 1번) 모두 읽습니다."""
    import glob
    import numpy as np
    import OpenImageIO as oiio
    found = sorted(glob.glob(os.path.join(directory, name + "*.exr")))
    if not found:
        raise SystemExit("패스 EXR 이 없습니다: %s/%s*.exr" % (directory, name))
    inp = oiio.ImageInput.open(found[-1])
    chans = {}
    sub = 0
    while inp.seek_subimage(sub, 0):
        spec = inp.spec()
        px = np.asarray(inp.read_image("float")).reshape(spec.height, spec.width, spec.nchannels)
        for i, n in enumerate(spec.channelnames):
            chans[n] = px[:, :, i]
        sub += 1
    inp.close()
    return chans


def read_world_normals(directory, name):
    """normal_output 이 쓴 EXR → (높이, 너비, 3) 월드 노멀."""
    import numpy as np
    chans = _read_exr(directory, name)
    out = []
    for axis in "XYZ":
        hit = [n for n in chans if "Normal" in n and n.endswith("." + axis)]
        if not hit:
            raise SystemExit("EXR 에 Normal.%s 채널이 없습니다: %s" % (axis, sorted(chans)))
        out.append(chans[hit[0]])
    return np.ascontiguousarray(np.dstack(out), dtype=np.float32)


def read_depth(directory, name):
    """normal_output 이 쓴 EXR → (높이, 너비) Z 패스 (정사영: 카메라 평면까지 거리, m)."""
    import numpy as np
    chans = _read_exr(directory, name)
    hit = [n for n in chans if "Depth" in n]
    if not hit:
        raise SystemExit("EXR 에 Depth 채널이 없습니다: %s" % sorted(chans))
    return np.ascontiguousarray(chans[hit[0]], dtype=np.float64)


def write_depth_png(path, z, cam, zmin, zmax):
    """§3.8: d = P·f = Z + (카메라 위치)·f 를 q = (d−zmin)/(zmax−zmin)·65535 로,
    R = q 위 8bit, G = 아래 8bit, B = 0. 아무것도 없는 곳은 (255, 255, 255). 색 관리 없음.
    반환: (d, 빈 곳 마스크, 범위 밖이라 잘린 픽셀 수)."""
    import numpy as np
    f = -cam.matrix_world.to_3x3().col[2]
    d = z + cam.matrix_world.translation.dot(f)
    empty = ~np.isfinite(z) | (z > 1e5)
    q = np.rint((d - zmin) / (zmax - zmin) * 65535.0)
    q[empty] = 0
    clipped = int(((q < 0) | (q > 65535)).sum())
    q = np.clip(q, 0, 65535).astype(np.uint32)
    enc = np.zeros(z.shape + (3,), np.uint8)
    enc[..., 0] = q >> 8
    enc[..., 1] = q & 255
    enc[empty] = DEPTH_EMPTY
    _write_png_u8(path, enc)
    return d, empty, clipped


def _write_png_u8(path, enc):
    import numpy as np
    import OpenImageIO as oiio
    h, w, c = enc.shape
    out = oiio.ImageOutput.create(path)
    spec = oiio.ImageSpec(w, h, c, oiio.UINT8)
    spec.attribute("oiio:ColorSpace", "Raw")
    out.open(path, spec)
    out.write_image(np.ascontiguousarray(enc))
    out.close()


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
    enc = np.clip(np.rint((n * 0.5 + 0.5) * 255.0), 0, 255).astype(np.uint8)
    if alpha is not None:
        enc[alpha == 0] = np.rint((np.array(NORMAL_EMPTY) * 0.5 + 0.5) * 255).astype(np.uint8)
        enc = np.dstack([enc, alpha.astype(np.uint8)])
    _write_png_u8(path, enc)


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


# ---------------------------------------------------------------- 좌표표 (objects.csv, camera.csv)

def scene_collections(scene):
    return [scene.collection] + list(scene.collection.children_recursive)


def update_objects_csv(path, footprints, clear_fg_room=None):
    """footprints: {id: (x, y, w, h)} 로 발자국을 고치고, clear_fg_room 방의 fg, fg_x, fg_y 를 비웁니다
    (카메라 B 방은 잘라 낸 전경 그림을 쓰지 않음, §3.2). 반환: (fg 를 비운 행 수, 찾지 못한 발자국 id)."""
    with open(path, newline="", encoding="utf-8-sig") as f:
        rows = list(csv.reader(f))
    header = [c.strip() for c in rows[0]]
    if header != check_assets.OBJECTS_HEADER:
        raise SystemExit("objects.csv 열 이름이 계약과 다릅니다: %s" % path)
    col = {k: i for i, k in enumerate(header)}
    fg_cols = [col[k] for k in ("fg", "fg_x", "fg_y")]
    left_fp = set(footprints)
    cleared = 0
    for r in rows[1:]:
        if len(r) != len(header):
            continue
        oid = r[col["id"]].strip()
        if clear_fg_room and r[col["room"]].strip() == clear_fg_room and any(r[i].strip() for i in fg_cols):
            for i in fg_cols:
                r[i] = ""
            cleared += 1
        if oid in footprints:
            x, y, w, h = footprints[oid]
            r[col["x"]], r[col["y"]] = str(x), str(y)
            if r[col["kind"]].strip() not in check_assets.POINT_KINDS:
                r[col["w"]], r[col["h"]] = str(w), str(h)
            left_fp.discard(oid)
    if cleared or footprints:
        with open(path, "w", newline="", encoding="utf-8") as f:
            csv.writer(f, lineterminator="\n").writerows(rows)
    return cleared, sorted(left_fp)


def _num(v):
    return ("%.3f" % v).rstrip("0").rstrip(".") if isinstance(v, float) else str(v)


def update_camera_csv(path, room, info):
    """camera.csv(§4.4)의 room 줄을 쓰거나 고칩니다. 방 순서는 계약 순서 (corridor, workroom, storage, vault)."""
    rows = {}
    if os.path.isfile(path):
        with open(path, newline="", encoding="utf-8-sig") as f:
            rd = csv.DictReader(f)
            if [c.strip() for c in (rd.fieldnames or [])] != check_assets.CAMERA_HEADER:
                raise SystemExit("camera.csv 열 이름이 계약과 다릅니다: %s" % path)
            for r in rd:
                rows[r["room"].strip()] = r
    rows[room] = dict(room=room, **{k: _num(info[k]) for k in check_assets.CAMERA_HEADER[1:]})
    order = [x for x in check_assets.ROOMS if x in rows] + sorted(x for x in rows if x not in check_assets.ROOMS)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", newline="", encoding="utf-8") as f:
        wr = csv.DictWriter(f, check_assets.CAMERA_HEADER, lineterminator="\n", extrasaction="ignore")
        wr.writeheader()
        for x in order:
            wr.writerow(rows[x])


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
    device = setup_gpu(scene)

    footprints = {}
    if args.sync_footprints:
        if not os.path.isfile(args.csv):
            raise SystemExit("--sync-footprints 에는 objects.csv 가 필요합니다: %s" % args.csv)
        footprints = collect_footprints(scene, csv_ids(args.csv))
        for oid, fp in sorted(footprints.items()):
            print("[footprint] %-20s x=%d y=%d w=%d h=%d" % ((oid,) + fp))

    cam, info = setup_room_camera(scene)
    black_outside(scene)
    print("[room] %s  장치=%s  카메라 B (정사영, rotation_euler 40°/0°/20°, %.0fpx/m)  그림 %d×%d  "
          "월드 원점 픽셀 (%d, %d)  깊이 범위 %g~%g m  색=%s"
          % (args.room, device, CAM_B_PX_PER_M, info["width"], info["height"], info["u0"], info["v0"],
             info["zmin"], info["zmax"], VIEW_TRANSFORM))
    apply_common(scene, info["width"], info["height"], alpha=False, samples=args.samples)
    # 밤 분위기 층 옵션은 selftest.py 처럼 args 를 직접 만드는 쪽에는 없을 수 있음
    percent = getattr(args, "percent", 100)
    only_ambient = getattr(args, "only_ambient", False)
    ambient_samples = getattr(args, "ambient_samples", AMBIENT_SAMPLES)
    scene.render.resolution_percentage = percent
    bg = "bg_room_%s.png" % args.room
    ambient = getattr(args, "ambient", True) and has_night()
    if has_night():
        night_mode(scene, False)             # 평평한 렌더에는 밤의 빛·가리개가 없어야 함
    if only_ambient:
        if not ambient:
            raise SystemExit("이 장면에는 밤 조명(%s 컬렉션)이 없습니다. build_rooms.py 로 다시 지으세요" % NIGHT_COLL)
        render_ambient(scene, cam, os.path.join(args.out, bg[:-4] + "_a.png"), ambient_samples)
        return
    work = tempfile.mkdtemp(prefix="sd_bg_")
    if args.normals:
        normal_output(scene, work, "pass")
    try:
        render_to(scene, os.path.join(args.out, bg))
    finally:
        normal_output_off(scene)
    flat_empty = None
    if args.normals:
        n, ok = camera_normals(read_world_normals(work, "pass"), cam)
        write_normal_png(os.path.join(args.out, normal_name(bg)), n)
        print("[render] %s  (맞은 것 없는 픽셀 %d)" % (normal_name(bg), int((~ok).sum())))
        zname = bg[:-4] + "_z.png"
        d, empty, clipped = write_depth_png(os.path.join(args.out, zname), read_depth(work, "pass"), cam,
                                            info["zmin"], info["zmax"])
        hit = d[~empty]
        flat_empty = empty
        print("[render] %s  (빈 곳 %d, d %.2f~%.2f m)" % (zname, int(empty.sum()),
                                                       hit.min() if hit.size else 0, hit.max() if hit.size else 0))
        if clipped:
            print("[render] 경고: 깊이 범위 밖 픽셀 %d — zmin, zmax 를 넓혀야 합니다" % clipped)
    if ambient:
        render_ambient(scene, cam, os.path.join(args.out, bg[:-4] + "_a.png"), ambient_samples, flat_empty)
    if percent != 100:
        print("[render] --percent %d: 미리보기라 camera.csv, objects.csv 는 건드리지 않습니다" % percent)
        return
    update_camera_csv(args.camera_csv, args.room, info)
    print("[csv] %s: %s 줄" % (args.camera_csv, args.room))
    if os.path.isfile(args.csv):
        cleared, left_fp = update_objects_csv(args.csv, footprints, args.room)
        print("[csv] %s: %s 방 fg 비움 %d행, 발자국 %d개" % (args.csv, args.room, cleared,
                                                     len(footprints) - len(left_fp)))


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
    path = os.path.join(args.out, name + ".png")
    render_to(scene, path)
    grain = float(scene.get("sd_grain", 0.0))
    if grain > 0 and not alpha:
        add_grain(path, grain)


def add_grain(path, sigma):
    """필름 그레인: 밝기 잡음(8비트 값 기준 표준편차 sigma)을 더합니다. 어두운 그러데이션의 띠도 가려 줍니다.
    장면 속성 sd_grain 이 있을 때만 (금고 화면, build_safe.py). 씨앗이 고정이라 다시 렌더해도 같습니다."""
    import numpy as np
    img = _read_rgb(path)
    rng = np.random.default_rng(1207)
    h, w = img.shape[:2]
    lum = rng.normal(0.0, sigma / 255.0, (h, w, 1)).astype(np.float32)
    chroma = rng.normal(0.0, sigma * 0.35 / 255.0, (h, w, 3)).astype(np.float32)
    out = np.clip(img + lum + chroma, 0.0, 1.0)
    _write_png_u8(path, np.round(out * 255.0).astype(np.uint8))
    print("[grain] %s (sigma %.2f)" % (path, sigma))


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
    r.add_argument("--camera-csv", default=CAMERA_CSV)
    r.add_argument("--no-normals", dest="normals", action="store_false",
                   help="노멀맵·깊이 그림(bg_room_<방>_n.png, _z.png)을 만들지 않음 (빠른 미리보기)")
    r.add_argument("--no-ambient", dest="ambient", action="store_false",
                   help="밤 분위기 층(bg_room_<방>_a.png)을 만들지 않음")
    r.add_argument("--only-ambient", action="store_true",
                   help="밤 분위기 층만 다시 렌더 (조명만 고쳤을 때. 색·노멀·깊이·좌표표는 그대로)")
    r.add_argument("--ambient-samples", type=int, default=AMBIENT_SAMPLES)
    r.add_argument("--percent", type=int, default=100, help="해상도 %% (빠른 미리보기. 100 이 아니면 좌표표를 안 씀)")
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
        args.camera_csv = os.path.abspath(args.camera_csv)
        cmd_room(args)
    else:
        cmd_still(args)


if __name__ == "__main__":
    main()
