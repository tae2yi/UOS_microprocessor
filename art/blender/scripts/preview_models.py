"""SDM 모델 미리보기: **내보낸 파일**(art/model/*.sdm + *.png)을 다시 읽어 키프레임을 늘어놓습니다.

    blender -b --factory-startup -P art/blender/scripts/preview_models.py -- [출력.jpg] [--dir art/model]
            [--rows 줄 ...] [--ppm 95] [--width 1200] [--no-lens]

줄을 주지 않으면 art/preview/models.jpg 용 기본 시트(모델마다 앞·옆·뒤·게임 카메라 + 클립마다 한두 줄)를 만듭니다.
줄 적는 법:  모델:클립:프레임:보기[:돌림]
    프레임  all | 숫자(고르게 그만큼) | 0,3,6 (키프레임 번호) | 4.5 처럼 소수(두 키프레임 사이를 앱처럼 선형 보간)
    보기    game (게임 카메라: 정사영 rotation_euler (40°, 0°, 20°)) | side (오른쪽에서, 오른쪽을 봄) | sideL | front | back | top
    돌림    Z 축으로 돌린 각도 (앱이 하는 yaw). 90 = 월드 +X(게임 오른쪽)를 봄
    모델:turn  → 서 있는 첫 프레임을 크게: 앞, 옆, 뒤, 게임 카메라 4방향

리그나 원본 메시는 쓰지 않습니다 (tools/sdm_info.read_sdm 으로 읽은 꼭짓점·노멀·UV·인덱스만).
뒷면은 투명하게 그려서(뒷면 지우기를 켠 것처럼) 구멍이 있으면 보입니다. 노란 막대 = lens 소켓의 위치와 방향.
"""

import argparse
import math
import os
import sys
import tempfile

import bpy
import numpy as np
from mathutils import Euler, Matrix, Vector

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
sys.path.insert(0, os.path.join(REPO, "tools"))
import sdm_info  # noqa: E402

VIEWS = {"game": (40.0, 0.0, 20.0), "side": (90.0, 0.0, -90.0), "sideL": (90.0, 0.0, 90.0),
         "front": (90.0, 0.0, 0.0), "back": (90.0, 0.0, 180.0), "top": (0.0, 0.0, 0.0)}
BG = (0.26, 0.27, 0.29)


class Model:
    def __init__(self, directory, kind):
        self.kind = kind
        self.m = m = sdm_info.read_sdm(os.path.join(directory, kind + ".sdm"))
        v = m["vertex_count"]
        raw = np.frombuffer(m["frame_bytes"], dtype=[("p", "<i2", 3), ("pp", "<i2"), ("n", "i1", 3), ("np", "i1")])
        raw = raw.reshape(m["frame_count"], v)
        self.pos = raw["p"].astype(np.float32) * m["pos_scale"]
        self.nrm = raw["n"].astype(np.float32) / 127.0
        self.uv = np.frombuffer(m["uv"].tobytes(), "<u2").reshape(v, 2).astype(np.float32) / 65535.0
        self.tri = np.frombuffer(m["indices"].tobytes(), "<u2").reshape(-1, 3).astype(np.int32)
        self.sock = np.asarray(m["socket_data"], np.float32).reshape(m["frame_count"], m["socket_count"], 6)
        self.clips = {c["name"]: c for c in m["clips"]}
        self.image = bpy.data.images.load(os.path.join(directory, kind + ".png"), check_existing=False)
        self.mat = material(self.image)

    def frame(self, clip, t):
        """클립 안의 (소수) 키프레임 번호 t → (위치, 노멀, 소켓). 앱처럼 두 키프레임을 선형으로 섞음."""
        c = self.clips[clip]
        n = c["count"]
        t = t % n if c["loop"] else min(max(t, 0.0), n - 1.0)
        i0 = int(math.floor(t))
        f = t - i0
        i1 = (i0 + 1) % n if c["loop"] else min(i0 + 1, n - 1)
        a, b = c["first"] + i0, c["first"] + i1
        if f < 1e-6:
            return self.pos[a], self.nrm[a], self.sock[a]
        nr = self.nrm[a] * (1 - f) + self.nrm[b] * f
        nr /= np.maximum(np.linalg.norm(nr, axis=1, keepdims=True), 1e-6)
        return self.pos[a] * (1 - f) + self.pos[b] * f, nr, self.sock[a] * (1 - f) + self.sock[b] * f


def material(image):
    mat = bpy.data.materials.new("sdm")
    if mat.node_tree is None:
        mat.use_nodes = True
    nt = mat.node_tree
    b = next(n for n in nt.nodes if n.type == "BSDF_PRINCIPLED")
    out = next(n for n in nt.nodes if n.type == "OUTPUT_MATERIAL")
    tex = nt.nodes.new("ShaderNodeTexImage")
    tex.image = image
    nt.links.new(tex.outputs["Color"], b.inputs["Base Color"])
    b.inputs["Roughness"].default_value = 1.0
    b.inputs["Specular IOR Level"].default_value = 0.0
    geo = nt.nodes.new("ShaderNodeNewGeometry")
    tr = nt.nodes.new("ShaderNodeBsdfTransparent")
    mix = nt.nodes.new("ShaderNodeMixShader")
    nt.links.new(geo.outputs["Backfacing"], mix.inputs[0])
    nt.links.new(b.outputs["BSDF"], mix.inputs[1])
    nt.links.new(tr.outputs["BSDF"], mix.inputs[2])
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])
    return mat


def flat_material(name, color, emit=0.0):
    mat = bpy.data.materials.new(name)
    if mat.node_tree is None:
        mat.use_nodes = True
    b = next(n for n in mat.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
    b.inputs["Base Color"].default_value = (*color, 1.0)
    b.inputs["Roughness"].default_value = 1.0
    if emit:
        b.inputs["Emission Color"].default_value = (*color, 1.0)
        b.inputs["Emission Strength"].default_value = emit
    return mat


MATS = {}


def mats():
    if not MATS:
        MATS["floor_a"] = flat_material("floor_a", (0.16, 0.165, 0.18))
        MATS["floor_b"] = flat_material("floor_b", (0.125, 0.13, 0.145))
        MATS["lens"] = flat_material("lens", (1.0, 0.85, 0.2), 2.5)
        MATS["text"] = flat_material("text", (0.9, 0.9, 0.9), 1.0)
    return MATS


def add_mesh(coll, name, verts, faces, mat, uv=None, normals=None):
    me = bpy.data.meshes.new(name)
    me.from_pydata(verts.tolist(), [], faces.tolist())
    if uv is not None:
        layer = me.uv_layers.new(name="uv")
        luv = uv[faces.reshape(-1)].copy()
        luv[:, 1] = 1.0 - luv[:, 1]
        layer.data.foreach_set("uv", luv.ravel())
    for p in me.polygons:
        p.use_smooth = True
    if normals is not None:
        me.normals_split_custom_set_from_vertices(normals.tolist())
    me.materials.append(mat)
    ob = bpy.data.objects.new(name, me)
    coll.objects.link(ob)
    return ob


def floor_tile(coll, center, size, cells=4):
    """z=0 바둑판 (1칸 = size/cells m)."""
    M = mats()
    h = size / 2.0
    c = size / cells
    for k, mat in enumerate((M["floor_a"], M["floor_b"])):
        verts, faces = [], []
        for i in range(cells):
            for j in range(cells):
                if (i + j) % 2 != k:
                    continue
                x0, y0 = center.x - h + i * c, center.y - h + j * c
                n = len(verts)
                z0, z1 = center.z - 0.03, center.z
                verts += [(x0, y0, z1), (x0 + c, y0, z1), (x0 + c, y0 + c, z1), (x0, y0 + c, z1),
                          (x0, y0, z0), (x0 + c, y0, z0), (x0 + c, y0 + c, z0), (x0, y0 + c, z0)]
                faces += [(n, n + 1, n + 2, n + 3), (n + 4, n + 5, n + 1, n), (n + 5, n + 6, n + 2, n + 1),
                          (n + 6, n + 7, n + 3, n + 2), (n + 7, n + 4, n, n + 3)]
        me = bpy.data.meshes.new("floor")
        me.from_pydata(verts, [], faces)
        me.materials.append(mat)
        coll.objects.link(bpy.data.objects.new("floor", me))


def lens_bar(coll, pos, d, length=0.45, r=0.012):
    M = mats()
    d = Vector(d).normalized()
    x = d.orthogonal().normalized()
    y = d.cross(x)
    p = Vector(pos)
    verts = [p + x * r, p + y * r, p - x * r, p - y * r, p + d * length]
    faces = [(0, 1, 4), (1, 2, 4), (2, 3, 4), (3, 0, 4), (3, 2, 1, 0)]
    me = bpy.data.meshes.new("lens")
    me.from_pydata([tuple(v) for v in verts], [], faces)
    me.materials.append(M["lens"])
    coll.objects.link(bpy.data.objects.new("lens", me))


def setup_scene():
    sc = bpy.context.scene
    sc.render.engine = "CYCLES"
    sc.cycles.device = "CPU"
    sc.cycles.samples = 24
    sc.cycles.use_denoising = True
    sc.cycles.max_bounces = 2
    sc.render.film_transparent = False
    sc.view_settings.view_transform = "Standard"
    sc.render.image_settings.file_format = "PNG"
    sc.render.image_settings.color_mode = "RGB"
    w = bpy.data.worlds.new("w")
    if w.node_tree is None:
        w.use_nodes = True
    nt = w.node_tree
    bg = nt.nodes["Background"]
    out = next(n for n in nt.nodes if n.type == "OUTPUT_WORLD")
    bg.inputs["Color"].default_value = (1.0, 1.0, 1.0, 1.0)
    bg.inputs["Strength"].default_value = 0.75
    cam_bg = nt.nodes.new("ShaderNodeBackground")
    cam_bg.inputs["Color"].default_value = (*[c ** 2.2 for c in BG], 1.0)
    lp = nt.nodes.new("ShaderNodeLightPath")
    mix = nt.nodes.new("ShaderNodeMixShader")
    nt.links.new(lp.outputs["Is Camera Ray"], mix.inputs[0])
    nt.links.new(bg.outputs["Background"], mix.inputs[1])
    nt.links.new(cam_bg.outputs["Background"], mix.inputs[2])
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])
    sc.world = w
    cam = bpy.data.objects.new("cam", bpy.data.cameras.new("cam"))
    cam.data.type = "ORTHO"
    cam.data.sensor_fit = "HORIZONTAL"
    cam.data.clip_end = 200.0
    sc.collection.objects.link(cam)
    sc.camera = cam
    sun = bpy.data.objects.new("sun", bpy.data.lights.new("sun", "SUN"))
    sun.data.energy = 2.6
    sun.data.angle = math.radians(12.0)
    sc.collection.objects.link(sun)
    return sc, cam, sun


def render_row(sc, cam, sun, tiles, view, ppm, tile_w, tile_h, label, lens=True, floor=True):
    """tiles: [(Model, clip, t, yaw)]. 돌려주는 값: (h, w, 3) float sRGB."""
    for o in list(bpy.data.objects):
        if o not in (cam, sun):
            bpy.data.objects.remove(o)
    for me in list(bpy.data.meshes):
        if me.users == 0:
            bpy.data.meshes.remove(me)
    coll = sc.collection
    rot = Euler([math.radians(a) for a in VIEWS[view]]).to_matrix()
    right, up, back = rot @ Vector((1, 0, 0)), rot @ Vector((0, 1, 0)), rot @ Vector((0, 0, 1))
    n = len(tiles)
    base = -up * (up.z * 1.02 + (0.05 if view == "game" else 0.0))
    for i, (mdl, clip, t, yaw) in enumerate(tiles):
        org = right * ((i - (n - 1) / 2.0) * tile_w) + base
        pos, nrm, sock = mdl.frame(clip, t)
        R = np.array(Matrix.Rotation(math.radians(yaw), 3, "Z"), np.float32)
        add_mesh(coll, "m", pos @ R.T + np.array(org, np.float32), mdl.tri, mdl.mat, mdl.uv, nrm @ R.T)
        if floor:
            floor_tile(coll, org, min(tile_w * 0.94, 1.6))
        if lens:
            lens_bar(coll, org + Vector(R @ sock[0, :3]), R @ sock[0, 3:])
    if label:
        cu = bpy.data.curves.new("label", "FONT")
        cu.body = label
        cu.size = 0.11 * 95.0 / ppm * max(1.0, ppm / 95.0) ** 0.5
        cu.materials.append(mats()["text"])
        t_ob = bpy.data.objects.new("label", cu)
        t_ob.rotation_euler = Euler([math.radians(a) for a in VIEWS[view]])
        t_ob.location = right * (-n * tile_w / 2.0 + 0.04) + up * (tile_h / 2.0 - cu.size * 1.15) + back * 50.0
        coll.objects.link(t_ob)
    cam.rotation_euler = [math.radians(a) for a in VIEWS[view]]
    cam.location = back * 100.0
    cam.data.ortho_scale = n * tile_w
    sun.rotation_euler = (rot @ Euler((math.radians(-38.0), math.radians(-28.0), 0.0)).to_matrix()).to_euler()
    sc.render.resolution_x = int(round(n * tile_w * ppm))
    sc.render.resolution_y = int(round(tile_h * ppm))
    sc.render.resolution_percentage = 100
    path = os.path.join(tempfile.gettempdir(), "sd_models_row.png")
    sc.render.filepath = path
    bpy.ops.render.render(write_still=True)
    im = bpy.data.images.load(path, check_existing=False)
    w, h = im.size
    a = np.empty(w * h * 4, np.float32)
    im.pixels.foreach_get(a)
    bpy.data.images.remove(im)
    return a.reshape(h, w, 4)[::-1, :, :3].copy()


def parse_frames(spec, clip):
    n = clip["count"]
    if spec == "all":
        return [float(i) for i in range(n)]
    if "," in spec or "." in spec:
        return [float(x) for x in spec.split(",")]
    k = int(spec)
    last = n if clip["loop"] else n - 1
    return [last * i / (k if clip["loop"] else max(k - 1, 1)) for i in range(k)]


def default_rows(models):
    rows = []
    for kind, mdl in models.items():
        rows.append("%s:turn" % kind)
        for c in mdl.m["clips"]:
            if c["speed"] > 0:
                rows.append("%s:%s:8:side" % (kind, c["name"]))
                rows.append("%s:%s:8:game:90" % (kind, c["name"]))
                rows.append("%s:%s:8:game:0" % (kind, c["name"]))
            else:
                rows.append("%s:%s:8:game:0" % (kind, c["name"]))
    return rows


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser(prog="preview_models.py")
    ap.add_argument("out", nargs="?", default=os.path.join(REPO, "art", "preview", "models.jpg"))
    ap.add_argument("--dir", default=os.path.join(REPO, "art", "model"))
    ap.add_argument("--rows", nargs="*", default=[])
    ap.add_argument("--ppm", type=float, default=95.0)
    ap.add_argument("--width", type=int, default=1200)
    ap.add_argument("--tile", type=float, default=1.5, help="칸 너비 m")
    ap.add_argument("--no-lens", action="store_true")
    ap.add_argument("--hstack", action="store_true", help="줄을 옆으로 이어 붙임 (가까이 보기용)")
    ap.add_argument("--crop", default="", help="x0,y0,x1,y1 (0~1, 왼쪽 위 기준): 시트의 이 부분만 저장 (가까이 보기용)")
    a = ap.parse_args(argv)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    sc, cam, sun = setup_scene()
    models = {}

    def model(kind):
        if kind not in models:
            models[kind] = Model(a.dir, kind)
        return models[kind]

    rows = a.rows
    if not rows:
        for kind in ("player", "guard"):
            if os.path.isfile(os.path.join(a.dir, kind + ".sdm")):
                model(kind)
        rows = default_rows(models)
    images = []
    for spec in rows:
        f = spec.split(":")
        mdl = model(f[0])
        if f[1] == "turn":
            first = mdl.m["clips"][0]["name"]
            parts = []
            for view, yaw, text in (("front", 0, "%s  front" % f[0]), ("side", 0, "side  %d tris" % len(mdl.tri)),
                                    ("back", 0, "back  %d verts" % len(mdl.pos[0])),
                                    ("game", 0, "game cam  yaw 0"), ("game", 90, "yaw 90"),
                                    ("game", 180, "yaw 180"), ("game", 270, "yaw 270")):
                parts.append(render_row(sc, cam, sun, [(mdl, first, 0.0, yaw)], view, a.ppm * 1.55,
                                        8.0 * a.tile / 7.0 / 1.55, 2.4, text, lens=not a.no_lens,
                                        floor=view == "game"))
            images.append(np.concatenate(parts, axis=1))
            continue
        clip = mdl.clips[f[1]]
        view = f[3] if len(f) > 3 else "game"
        yaw = float(f[4]) if len(f) > 4 else 0.0
        ts = parse_frames(f[2] if len(f) > 2 else "8", clip)
        dur = clip["count"] / clip["fps"] if clip["loop"] else (clip["count"] - 1) / clip["fps"]
        label = "%s %s  %s%s  %d keys @ %g fps = %.2f s%s%s" % (
            f[0], f[1], view, " yaw %g" % yaw if yaw else "", clip["count"], clip["fps"], dur,
            "  loop" if clip["loop"] else "  one-shot", "  %.2f m/s" % clip["speed"] if clip["speed"] else "")
        tile_h = 2.35 if view != "game" else 2.05
        images.append(render_row(sc, cam, sun, [(mdl, f[1], t, yaw) for t in ts], view, a.ppm, a.tile, tile_h, label,
                                 lens=not a.no_lens))
        print("[preview] %s" % label)
    if a.hstack:
        hmax = max(im.shape[0] for im in images)
        images = [np.concatenate([np.pad(im, ((0, hmax - im.shape[0]), (0, 0), (0, 0))) for im in images], axis=1)]
    W = max(im.shape[1] for im in images)
    gap = 6
    H = sum(im.shape[0] for im in images) + gap * (len(images) - 1)
    sheet = np.empty((H, W, 3), np.float32)
    sheet[:] = BG
    y = 0
    for im in images:
        x = (W - im.shape[1]) // 2
        sheet[y:y + im.shape[0], x:x + im.shape[1]] = im
        y += im.shape[0] + gap
    if a.crop:
        x0, y0, x1, y1 = [float(v) for v in a.crop.split(",")]
        sheet = sheet[int(y0 * H):int(y1 * H), int(x0 * W):int(x1 * W)]
        H, W = sheet.shape[:2]
    rgba = np.dstack([sheet, np.ones((H, W, 1), np.float32)])
    img = bpy.data.images.new("sheet", W, H, alpha=False)
    img.pixels.foreach_set(np.ascontiguousarray(rgba[::-1]).ravel())
    if W > a.width:
        img.scale(a.width, int(round(H * a.width / W)))
    out = os.path.abspath(a.out)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    img.filepath_raw = out
    img.file_format = "JPEG"
    sc.render.image_settings.quality = 88
    img.save()
    print("[preview] %s (%d×%d, 줄 %d개)" % (out, img.size[0], img.size[1], len(images)))


if __name__ == "__main__":
    main()
