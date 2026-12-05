"""키패드 문, 지문 자국, 타이틀·편지 배경, 로고, UI 아이콘 (interface-contract §3.5, §3.6).

    blender -b --factory-startup -P art/blender/scripts/build_ui.py
        → art/render/fx_smudge.png, art/render/ui_icon_*.png   (numpy 로 바로 그림, 렌더 없음)
        → art/blender/ui.blend  (장면 bg_keypad, ui_title_bg, ui_letter_bg, ui_logo)
    그다음 렌더 (장면 이름 = 그림 이름, 로고 크기는 이 스크립트가 출력):
    py tools/render.py still art/blender/ui.blend bg_keypad
    py tools/render.py still art/blender/ui.blend ui_title_bg
    py tools/render.py still art/blender/ui.blend ui_letter_bg
    py tools/render.py still art/blender/ui.blend ui_logo --size 640x168

- 키패드: 보드 버튼과 같은 십자 5키. 키 중심 위 (400, 470), 왼쪽 (250, 620), 가운데 (400, 620), 오른쪽 (550, 620),
  아래 (400, 770), 지름 120px (contract §3.5). 키에는 바깥을 가리키는 화살표와 가운데 점만, 숫자 없음.
  정면 정사영 1px = 1mm 라 키 자리 픽셀이 그대로 장면 좌표입니다.
- 지문 자국: 128×128 투명, 가운데 지름 약 96px 의 소용돌이 무늬. 앱이 코드에 든 키 위에 겹칩니다.
- 아이콘: 64×64 흰색 선(굵기 4px), 투명 배경. 4배로 그린 뒤 줄여서 가장자리가 부드럽습니다.
- 로고 글꼴: Noto Serif Bold (OFL). 그림으로 굳혀 넣으므로 앱에는 글꼴이 필요 없습니다.
"""

import math
import os
import sys

import bpy
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_rooms as R  # noqa: E402  (textured 재질)
import build_safe as S  # noqa: E402  (도형·재질·금고 문 도우미)

REPO = S.REPO
RENDER = os.path.join(REPO, "art", "render")
PX = S.PX
KEYS = {"up": (400, 470), "left": (250, 620), "center": (400, 620), "right": (550, 620), "down": (400, 770)}
KEY_D = 120
LOGO_W = 640
LOGO_FONTS = [r"C:\Windows\Fonts\NotoSerif-Bold.ttf", "/Library/Fonts/NotoSerif-Bold.ttf",
              os.path.expanduser("~/Library/Fonts/NotoSerif-Bold.ttf"),
              "/usr/share/fonts/truetype/noto/NotoSerif-Bold.ttf"]


def save_png(arr, path):
    """arr: (h, w, 4) float, 0번 행 = 위. 8bit RGBA PNG."""
    h, w = arr.shape[:2]
    im = bpy.data.images.new(os.path.basename(path), w, h, alpha=True)
    im.pixels.foreach_set(np.ascontiguousarray(np.clip(arr, 0, 1)[::-1]).ravel())
    im.filepath_raw = path
    im.file_format = "PNG"
    im.save()
    bpy.data.images.remove(im)


# ---------------------------------------------------------------- 아이콘 (거리장으로 그리기)

SS = 4                  # 4배로 그린 뒤 줄임
STROKE = 4.0            # 선 굵기 (64px 기준)


class Canvas:
    def __init__(self, size=64):
        self.n = size
        g = (np.arange(size * SS) + 0.5) / SS
        self.x, self.y = np.meshgrid(g, g)
        self.a = np.zeros_like(self.x)

    def _ink(self, d, w):
        self.a = np.maximum(self.a, np.clip((w / 2 - d) * SS + 0.5, 0, 1))      # 4배 격자 1칸 폭으로 부드럽게

    def seg(self, a, b, w=STROKE):
        ax, ay = a
        bx, by = b
        px, py = self.x - ax, self.y - ay
        dx, dy = bx - ax, by - ay
        t = np.clip((px * dx + py * dy) / max(dx * dx + dy * dy, 1e-9), 0, 1)
        self._ink(np.hypot(px - t * dx, py - t * dy), w)

    def poly(self, pts, w=STROKE, closed=False):
        for i in range(len(pts) - (0 if closed else 1)):
            self.seg(pts[i], pts[(i + 1) % len(pts)], w)

    def ring(self, c, r, w=STROKE):
        self._ink(np.abs(np.hypot(self.x - c[0], self.y - c[1]) - r), w)

    def dot(self, c, r):
        self._ink(np.hypot(self.x - c[0], self.y - c[1]) - r, 0.0)

    def arc(self, c, r, a0, a1, w=STROKE):
        """화면 좌표(y 아래) 각도 a0 → a1 (도, a0 < a1) 사이의 호."""
        ang = np.degrees(np.arctan2(self.y - c[1], self.x - c[0]))
        rel = (ang - a0) % 360.0
        inside = rel <= (a1 - a0)
        d = np.abs(np.hypot(self.x - c[0], self.y - c[1]) - r)
        ends = []
        for a in (a0, a1):
            ex, ey = c[0] + r * math.cos(math.radians(a)), c[1] + r * math.sin(math.radians(a))
            ends.append(np.hypot(self.x - ex, self.y - ey))
        self._ink(np.where(inside, d, np.minimum(*ends)), w)

    def rrect(self, x0, y0, x1, y1, rad, w=STROKE):
        cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
        hx, hy = (x1 - x0) / 2 - rad, (y1 - y0) / 2 - rad
        qx, qy = np.abs(self.x - cx) - hx, np.abs(self.y - cy) - hy
        out = np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - rad
        self._ink(np.abs(out), w)

    def image(self):
        a = self.a.reshape(self.n, SS, self.n, SS).mean(axis=(1, 3))
        img = np.ones((self.n, self.n, 4), np.float32)
        img[..., 3] = a
        img[a <= 0.002, 3] = 0.0
        return img


def icon_inspect(c):
    c.ring((27, 27), 15)
    c.seg((38.5, 38.5), (53, 53), 7)


def icon_safe(c):
    c.rrect(10, 8, 54, 52, 5)
    c.ring((32, 30), 10)
    c.seg((32, 18.5), (32, 23), 3)
    c.seg((47, 25), (47, 35), 3)
    for x in (17, 47):
        c.seg((x, 54), (x, 58), 4)


def icon_keypad(c):
    c.rrect(14, 6, 50, 58, 6)
    for x, y in ((32, 21), (22, 32), (32, 32), (42, 32), (32, 43)):
        c.dot((x, y), 3.4)


def icon_stetho(c):
    c.seg((20, 10), (20, 24))
    c.seg((44, 10), (44, 24))
    c.arc((32, 24), 12, 0, 180)
    c.dot((20, 8.5), 3.2)
    c.dot((44, 8.5), 3.2)
    c.seg((32, 36), (32, 44))
    c.arc((40, 44), 8, 90, 180)
    c.ring((48, 50), 6)
    c.dot((48, 50), 2.0)


def icon_alert(c):
    c.seg((32, 11), (32, 39), 8)
    c.dot((32, 52), 5)


def icon_question(c):
    c.arc((32, 22), 11, 180, 405)
    c.seg((32 + 11 * math.cos(math.radians(45)), 22 + 11 * math.sin(math.radians(45))), (32, 35))
    c.seg((32, 35), (32, 40))
    c.dot((32, 52), 4.2)


def icon_exit(c):
    c.poly([(26, 9), (11, 9), (11, 55), (26, 55)])
    c.seg((24, 32), (53, 32))
    c.poly([(43, 22), (53, 32), (43, 42)])


ICONS = {"inspect": icon_inspect, "safe": icon_safe, "keypad": icon_keypad, "stetho": icon_stetho,
         "alert": icon_alert, "question": icon_question, "exit": icon_exit}


def make_icons(out_dir):
    paths = []
    for name, fn in ICONS.items():
        c = Canvas()
        fn(c)
        img = c.image()
        assert img[0, :, 3].max() == 0 and img[-1, :, 3].max() == 0 and img[:, 0, 3].max() == 0 \
            and img[:, -1, 3].max() == 0, name
        p = os.path.join(out_dir, "ui_icon_%s.png" % name)
        save_png(img, p)
        paths.append(p)
    print("[ui] 아이콘 %d개: %s" % (len(paths), ", ".join(ICONS)))
    return paths


# ---------------------------------------------------------------- 지문 자국

def value_noise(shape, cells, rng):
    """부드러운 값 노이즈 (0~1)."""
    h, w = shape
    g = rng.random((cells + 2, cells + 2))
    y = np.linspace(0, cells, h, endpoint=False)
    x = np.linspace(0, cells, w, endpoint=False)
    yi, xi = np.floor(y).astype(int), np.floor(x).astype(int)
    fy, fx = y - yi, x - xi
    fy, fx = fy * fy * (3 - 2 * fy), fx * fx * (3 - 2 * fx)
    a = g[yi][:, xi]
    b = g[yi][:, xi + 1]
    c = g[yi + 1][:, xi]
    d = g[yi + 1][:, xi + 1]
    fx, fy = fx[None, :], fy[:, None]
    return a * (1 - fx) * (1 - fy) + b * fx * (1 - fy) + c * (1 - fx) * fy + d * fx * fy


def make_smudge(out_dir, seed=7):
    n, s = 128, 4
    N = n * s
    rng = np.random.default_rng(seed)
    g = (np.arange(N) + 0.5) / s - n / 2
    x, y = np.meshgrid(g, g)
    # 손끝 모양 타원(살짝 기울임), 가운데에서 바깥으로 소용돌이 무늬
    t = math.radians(-14)
    u = x * math.cos(t) + y * math.sin(t)
    v = -x * math.sin(t) + y * math.cos(t)
    ax, ay = 36.0, 46.0
    rr = np.hypot(u / ax, (v + 4) / ay)
    warp = (value_noise((N, N), 5, rng) - 0.5) * 0.10
    theta = np.arctan2(v + 4, u)
    period = 4.6
    phase = (rr + warp) * ay / period + theta / (2 * math.pi) * 0.9
    ridge = 0.5 + 0.5 * np.cos(2 * math.pi * phase)
    ridge = np.clip((ridge - 0.35) / 0.4, 0, 1)
    mask = np.clip((1.0 - rr) / 0.22, 0, 1) ** 1.5
    breaks = np.clip((value_noise((N, N), 22, rng) - 0.22) / 0.25, 0, 1)
    blot = 0.55 + 0.45 * value_noise((N, N), 4, rng)
    a = (ridge * breaks * blot * mask * 0.62).reshape(n, s, n, s).mean(axis=(1, 3))
    a[a < 0.004] = 0.0
    img = np.zeros((n, n, 4), np.float32)
    img[..., :3] = (0.86, 0.85, 0.82)
    img[..., 3] = a
    assert img[0, :, 3].max() == 0 and img[-1, :, 3].max() == 0 and img[:, 0, 3].max() == 0 \
        and img[:, -1, 3].max() == 0
    p = os.path.join(out_dir, "fx_smudge.png")
    save_png(img, p)
    print("[ui] 지문 자국: 알파 최대 %.2f" % a.max())
    return p


# ---------------------------------------------------------------- 공통

def ortho_front_camera(scene, name):
    """build_safe 배경과 같은 정면 정사영: 1px = 1mm, 화면 가운데 = 픽셀 (400, 640)."""
    cam = bpy.data.objects.new(name, bpy.data.cameras.new(name))
    cam.data.type = "ORTHO"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.ortho_scale = S.SCREEN_H * PX
    cx, cy = S.px_to_world(S.SCREEN_W / 2, S.SCREEN_H / 2)
    cam.location = (cx, cy, 2.0)
    cam.data.clip_end = 10.0
    scene.collection.objects.link(cam)
    scene.camera = cam
    scene.render.resolution_x, scene.render.resolution_y = S.SCREEN_W, S.SCREEN_H


def new_scene(name):
    sc = bpy.data.scenes.new(name)
    coll = bpy.data.collections.new(name + "_objects")
    sc.collection.children.link(coll)
    return sc, coll


def light(scene, name, kind, loc, target, energy, color=(1, 1, 1), size=0.5, spot=None, blend=0.8):
    lt = bpy.data.objects.new(name, bpy.data.lights.new(name, kind))
    lt.data.energy = energy
    lt.data.color = color
    if kind == "AREA":
        lt.data.shape = "DISK"
        lt.data.size = size
    elif kind == "SPOT":
        lt.data.spot_size = math.radians(spot)
        lt.data.spot_blend = blend
        lt.data.shadow_soft_size = size
    else:
        lt.data.shadow_soft_size = size
    lt.location = loc
    if target is not None:
        S.aim(lt, target, up=(0.0, 0.0, 1.0) if abs(loc[2] - target[2]) < 1e-6 else (0.0, 1.0, 0.0))
    scene.collection.objects.link(lt)
    return lt


def rounded_rect(l, t, r, b, rad, n=10):
    """픽셀 사각형(둥근 모서리) → 월드 다각형 (반시계)."""
    pts = []
    # 화면 좌표(y 아래)로 오른쪽 아래 → 왼쪽 아래 → 왼쪽 위 → 오른쪽 위 모서리를 차례로
    for cx, cy, a0 in ((r - rad, b - rad, 0), (l + rad, b - rad, 90), (l + rad, t + rad, 180),
                       (r - rad, t + rad, 270)):
        for i in range(n + 1):
            a = math.radians(a0 + 90 * i / n)
            pts.append(S.px_to_world(cx + rad * math.cos(a), cy + rad * math.sin(a)))
    return S.ccw(pts)


def emission(name, color, strength):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = color + (1.0,)
    b.inputs["Emission Color"].default_value = color + (1.0,)
    b.inputs["Emission Strength"].default_value = strength
    return m


# ---------------------------------------------------------------- 키패드 문

def build_keypad(scene, coll):
    M = S.materials(S.VARIANTS["small"])
    wood = [R.textured("door_wood_%d" % i, (0.050 + 0.008 * i, 0.022 + 0.003 * i, 0.010),
                       (0.085 + 0.01 * i, 0.040, 0.018), 2.5, stretch=(14.0, 0.5, 1.0), rough=0.62, bump=0.25)
            for i in range(3)]
    plate_m = R.textured("plate_steel", (0.30, 0.29, 0.27), (0.46, 0.44, 0.40), 7.0, rough=0.42, metal=0.85, bump=0.08)
    key_m = R.textured("key_steel", (0.40, 0.39, 0.37), (0.55, 0.53, 0.50), 12.0, rough=0.32, metal=0.9, bump=0.05)
    # 문: 세로 널빤지 5장 + 오른쪽 문틀과 걸쇠 판
    edges = [-60, 120, 290, 470, 640, 760]
    for i in range(len(edges) - 1):
        S.prism("door_plank_%d" % i, S.rect_px(edges[i] + 2, -60, edges[i + 1] - 2, 1340), -0.03, 0.0, coll,
                wood[i % 3], bevel=0.004)
        S.prism("door_gap_%d" % i, S.rect_px(edges[i + 1] - 3, -60, edges[i + 1] + 3, 1340), -0.035, -0.02, coll,
                M["gap"])
    S.prism("frame", S.rect_px(760, -60, 900, 1340), -0.01, 0.02, coll, wood[1], bevel=0.006)
    S.prism("strike", S.rect_px(770, 520, 830, 880), 0.02, 0.026, coll, M["steel_dark"], bevel=0.002)
    for sy in (550, 850):
        cx, cy = S.px_to_world(800, sy)
        S.dome("strike_screw", cx, cy, 0.026, 0.006, coll, M["steel"])
    # 키패드 판
    S.prism("plate", rounded_rect(150, 320, 650, 905, 46), 0.0, 0.022, coll, plate_m, bevel=0.007, segs=4)
    S.prism("plate_back", rounded_rect(140, 310, 660, 915, 52), -0.002, 0.004, coll, M["steel_dark"], bevel=0.002)
    for sx, sy in ((185, 355), (615, 355), (185, 870), (615, 870)):
        cx, cy = S.px_to_world(sx, sy)
        S.dome("plate_screw", cx, cy, 0.022, 0.0075, coll, M["steel"])
    led_x, led_y = S.px_to_world(400, 362)
    S.prism("led_bezel", S.circle(0.011, 48, led_x, led_y), 0.022, 0.026, coll, M["steel_dark"], bevel=0.0015)
    S.sphere("led", 0.0075, (led_x, led_y, 0.026), coll, emission("led_red", (1.0, 0.05, 0.02), 6.0),
             scale=(1.0, 1.0, 0.6))
    # 키: 둥근 금속 버튼 + 둘레 홈 + 화살표/점
    r = KEY_D / 2 * PX
    z0 = 0.022
    for name, (px, py) in KEYS.items():
        cx, cy = S.px_to_world(px, py)
        S.prism("key_well_" + name, S.circle(r + 0.008, 96, cx, cy), z0 - 0.004, z0 + 0.0008, coll, M["recess"])
        S.prism("key_" + name, S.circle(r, 96, cx, cy), z0 - 0.003, z0 + 0.016, coll, key_m, bevel=0.006, segs=5)
        zt = z0 + 0.016
        if name == "center":
            S.prism("key_dot", S.circle(0.011, 48, cx, cy), zt - 0.0005, zt + 0.0006, coll, M["engrave"])
            continue
        ang = {"up": 90, "down": 270, "left": 180, "right": 0}[name]
        a = math.radians(ang)
        ux, uy = math.cos(a), math.sin(a)
        vx, vy = -uy, ux
        tip, base, half = 0.024, -0.014, 0.022
        tri = [(cx + ux * tip, cy + uy * tip), (cx + ux * base + vx * half, cy + uy * base + vy * half),
               (cx + ux * base - vx * half, cy + uy * base - vy * half)]
        S.prism("key_arrow_" + name, S.ccw(tri), zt - 0.0005, zt + 0.0006, coll, M["engrave"], bevel=0.001)
    # 빛: 왼쪽 위 앞에서 손전등 스포트 + 아주 약한 채움
    light(scene, "torch", "SPOT", (-0.55, 0.75, 1.6), (0.0, 0.0, 0.0), 90.0, (1.0, 0.86, 0.68), size=0.08,
          spot=34, blend=0.95)
    light(scene, "fill", "AREA", (0.8, -0.4, 1.4), (0.0, 0.0, 0.0), 3.0, (0.75, 0.85, 1.0), size=1.5)
    S.set_world(scene, 0.01)
    ortho_front_camera(scene, "cam_keypad")


# ---------------------------------------------------------------- 편지지

def paper_mesh(name, l, t, r, b, coll, mat, folds=(1 / 3, 2 / 3)):
    """세 번 접었다 편 종이: 접힌 자리 하나는 볼록, 하나는 오목."""
    x0, y1 = S.px_to_world(l, t)
    x1, y0 = S.px_to_world(r, b)
    nx, ny = 72, 118
    fy = [y1 - (y1 - y0) * f for f in folds]
    verts, faces = [], []
    for j in range(ny + 1):
        y = y0 + (y1 - y0) * j / ny
        for i in range(nx + 1):
            x = x0 + (x1 - x0) * i / nx
            z = 0.0025 * math.exp(-((y - fy[0]) / 0.010) ** 2) - 0.0022 * math.exp(-((y - fy[1]) / 0.010) ** 2)
            z += 0.004 * ((x - (x0 + x1) / 2) / ((x1 - x0) / 2)) ** 2          # 양옆이 살짝 들림
            verts.append((x, y, 0.002 + z))
    for j in range(ny):
        for i in range(nx):
            a = j * (nx + 1) + i
            faces.append([a, a + 1, a + nx + 2, a + nx + 1])
    ob = S.mesh_object(name, verts, faces, coll, mat, smooth=True)
    return ob


def paper_material():
    m = bpy.data.materials.new("letter_paper")
    m.use_nodes = True
    nt = m.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    bsdf.inputs["Roughness"].default_value = 0.9
    tc = nt.nodes.new("ShaderNodeTexCoord")
    # 얼룩덜룩한 바탕 + 드문드문 누런 얼룩 + 가장자리가 조금 더 바램
    nz = nt.nodes.new("ShaderNodeTexNoise")
    nz.inputs["Scale"].default_value = 3.0
    nz.inputs["Detail"].default_value = 8.0
    nt.links.new(tc.outputs["Generated"], nz.inputs["Vector"])
    base = nt.nodes.new("ShaderNodeMix")
    base.data_type = "RGBA"
    base.inputs["A"].default_value = (0.56, 0.44, 0.27, 1.0)
    base.inputs["B"].default_value = (0.70, 0.57, 0.36, 1.0)
    nt.links.new(nz.outputs["Fac"], base.inputs["Factor"])
    st = nt.nodes.new("ShaderNodeTexNoise")
    st.inputs["Scale"].default_value = 1.6
    st.inputs["Detail"].default_value = 3.0
    nt.links.new(tc.outputs["Generated"], st.inputs["Vector"])
    stm = nt.nodes.new("ShaderNodeMapRange")
    stm.inputs["From Min"].default_value = 0.56
    stm.inputs["From Max"].default_value = 0.70
    stm.inputs["To Max"].default_value = 0.40
    nt.links.new(st.outputs["Fac"], stm.inputs["Value"])
    stain = nt.nodes.new("ShaderNodeMix")
    stain.data_type = "RGBA"
    stain.inputs["B"].default_value = (0.42, 0.28, 0.14, 1.0)
    nt.links.new(base.outputs["Result"], stain.inputs["A"])
    nt.links.new(stm.outputs["Result"], stain.inputs["Factor"])
    # 가장자리: Generated x, y 가 0 또는 1 에 가까울수록 어둡게
    sep = nt.nodes.new("ShaderNodeSeparateXYZ")
    nt.links.new(tc.outputs["Generated"], sep.inputs["Vector"])
    edge = None
    for comp, soft in (("X", 0.05), ("Y", 0.035)):
        inv = nt.nodes.new("ShaderNodeMath")
        inv.operation = "SUBTRACT"
        inv.inputs[0].default_value = 1.0
        nt.links.new(sep.outputs[comp], inv.inputs[1])
        mn = nt.nodes.new("ShaderNodeMath")
        mn.operation = "MINIMUM"
        nt.links.new(sep.outputs[comp], mn.inputs[0])
        nt.links.new(inv.outputs["Value"], mn.inputs[1])
        dv = nt.nodes.new("ShaderNodeMath")
        dv.operation = "DIVIDE"
        dv.use_clamp = True
        nt.links.new(mn.outputs["Value"], dv.inputs[0])
        dv.inputs[1].default_value = soft
        if edge is None:
            edge = dv
        else:
            mm = nt.nodes.new("ShaderNodeMath")
            mm.operation = "MINIMUM"
            nt.links.new(edge.outputs["Value"], mm.inputs[0])
            nt.links.new(dv.outputs["Value"], mm.inputs[1])
            edge = mm
    em = nt.nodes.new("ShaderNodeMapRange")
    em.inputs["To Min"].default_value = 0.55
    em.inputs["To Max"].default_value = 0.0
    nt.links.new(edge.outputs["Value"], em.inputs["Value"])
    burn = nt.nodes.new("ShaderNodeMix")
    burn.data_type = "RGBA"
    burn.inputs["B"].default_value = (0.30, 0.20, 0.10, 1.0)
    nt.links.new(stain.outputs["Result"], burn.inputs["A"])
    nt.links.new(em.outputs["Result"], burn.inputs["Factor"])
    nt.links.new(burn.outputs["Result"], bsdf.inputs["Base Color"])
    return m


def build_letter(scene, coll):
    desk = R.textured("desk_wood", (0.035, 0.016, 0.008), (0.065, 0.032, 0.015), 2.0, stretch=(0.6, 10.0, 1.0),
                      rough=0.55, bump=0.2)
    S.prism("desk", S.rect_px(-200, -200, 1000, 1500), -0.02, 0.0, coll, desk)
    paper_mesh("paper", 36, 44, 764, 1236, coll, paper_material())
    # 위에서 고르게 + 살짝 따뜻하게 (글씨가 잘 읽히게)
    # 왼쪽 위에서 비스듬히 (접힌 자국이 보이게) + 위에서 약하게 고르게 (글씨가 잘 읽히게)
    light(scene, "key", "AREA", (-1.3, 1.5, 1.1), (0.0, -0.02, 0.0), 60.0, (1.0, 0.92, 0.80), size=1.6)
    light(scene, "top", "AREA", (0.0, -0.02, 2.4), (0.0, -0.02, 0.0), 22.0, (1.0, 0.96, 0.90), size=2.6)
    S.set_world(scene, 0.015)
    ortho_front_camera(scene, "cam_letter")


# ---------------------------------------------------------------- 타이틀 배경

def build_title(scene, coll):
    """어두운 공방 구석의 녹색 금고, 바닥에 세운 손전등, 내려놓은 배낭. 로고·글자 자리는 비워 둠 (위·아래)."""
    v = dict(S.VARIANTS["small"])
    M = S.materials(v)
    safe = bpy.data.collections.new("title_safe")
    scene.collection.children.link(safe)
    # 금고 몸체(문 쪽 좌표: 문이 xy 평면, +z 가 앞) → 세워서 놓음
    S.prism("safe_body", S.rect_px(14, 26, 828, 1262), -0.70, 0.0, safe, M["body"], bevel=0.012, segs=4)
    S.prism("safe_rim", S.rect_px(22, 34, 820, 1254), 0.0, 0.004, safe, M["body"], bevel=0.003)
    S.build_door_face(safe, v, M)
    S.build_knob(safe, M, v["door_z"] + 0.002)
    for hy in (250, 1030):
        _, cy = S.px_to_world(0, hy)
        hx, _ = S.px_to_world(40, 0)
        S.cyl_y("hinge", 0.013, 0.16, (hx, cy, 0.018), safe, M["steel_dark"], bevel=0.003)
    for fx in (90, 750):
        fxw, _ = S.px_to_world(fx, 0)
        _, fy = S.px_to_world(0, 1262)
        S.box("foot", fxw - 0.05, fy - 0.035, -0.62, fxw + 0.05, fy, -0.08, safe, M["steel_dark"], bevel=0.004)
    root = bpy.data.objects.new("safe_root", None)
    scene.collection.objects.link(root)
    for ob in safe.objects:
        if ob.parent is None:
            ob.parent = root
    _, bottom = S.px_to_world(0, 1262)
    root.rotation_euler = (math.pi / 2, 0, math.radians(-24))
    root.location = (0.25, 0.55, -bottom + 0.035)
    # 방: 콘크리트 바닥, 뒤·왼쪽 널빤지 벽
    floor = R.textured("floor_concrete", (0.040, 0.040, 0.042), (0.075, 0.073, 0.070), 1.2, rough=0.85, bump=0.3)
    wall = [R.textured("wall_wood_%d" % i, (0.026 + 0.006 * i, 0.016 + 0.003 * i, 0.011),
                       (0.050 + 0.006 * i, 0.032, 0.020), 2.0, stretch=(10.0, 10.0, 0.5), rough=0.7, bump=0.3)
            for i in range(3)]
    S.box("floor", -4, -4, -0.05, 4, 4, 0.0, coll, floor)
    for i in range(20):                       # 뒤 벽: 세로 널빤지
        x0 = -2.0 + i * 0.2
        S.box("wall_back_%d" % i, x0 + 0.004, 1.55, 0.0, x0 + 0.196, 1.6, 3.0, coll, wall[i % 3], bevel=0.003)
    for i in range(16):                       # 왼쪽 벽
        y0 = -1.6 + i * 0.2
        S.box("wall_left_%d" % i, -1.35, y0 + 0.004, 0.0, -1.30, y0 + 0.196, 3.0, coll, wall[(i + 1) % 3], bevel=0.003)
    S.box("wall_rail", -2.0, 1.50, 0.85, 2.0, 1.55, 0.95, coll, wall[0], bevel=0.008)
    # 손전등: 바닥에 세움, 렌즈가 빛남
    body = R.textured("torch_body", (0.015, 0.015, 0.016), (0.03, 0.03, 0.032), 30.0, rough=0.4, metal=0.6)
    tx, ty = 0.48, -0.05
    S.prism("torch_body", S.circle(0.022, 48, tx, ty), 0.0, 0.17, coll, body, bevel=0.004)
    S.prism("torch_head", S.circle(0.030, 48, tx, ty), 0.17, 0.215, coll, body, bevel=0.005)
    S.prism("torch_lens", S.circle(0.025, 48, tx, ty), 0.215, 0.218, coll, emission("torch_lens", (1.0, 0.8, 0.5), 25.0))
    light(scene, "torch_glow", "POINT", (tx, ty, 0.25), None, 14.0, (1.0, 0.72, 0.42), size=0.03)
    light(scene, "torch_beam", "SPOT", (tx, ty, 0.23), (tx - 0.05, ty + 0.25, 2.0), 40.0, (1.0, 0.8, 0.55),
          size=0.02, spot=40, blend=0.7)
    # 배낭: 금고 왼쪽 바닥에 눕힘
    bag = R.textured("bag", (0.012, 0.012, 0.014), (0.03, 0.03, 0.034), 20.0, rough=0.8)
    S.box("bag", -0.40, -0.12, 0.0, -0.10, 0.13, 0.13, coll, bag, bevel=0.04)
    S.box("bag_pocket", -0.36, -0.15, 0.02, -0.14, -0.10, 0.10, coll, bag, bevel=0.015)
    S.box("bag_strap", -0.30, 0.13, 0.02, -0.26, 0.25, 0.04, coll, bag, bevel=0.01)
    # 빛: 왼쪽에서 따뜻한 열쇠 빛(화면 밖 손전등) + 차가운 어두운 채움
    light(scene, "key", "SPOT", (-1.0, -1.4, 1.3), (0.15, 0.55, 0.75), 300.0, (1.0, 0.84, 0.62), size=0.1,
          spot=34, blend=0.85)
    light(scene, "fill", "AREA", (1.5, -1.5, 2.0), (0.2, 0.5, 0.6), 26.0, (0.55, 0.68, 0.85), size=2.0)
    S.set_world(scene, 0.012)
    cam = bpy.data.objects.new("cam_title", bpy.data.cameras.new("cam_title"))
    cam.data.type = "PERSP"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.sensor_height = 24.0
    cam.data.lens = 30.0
    cam.data.clip_end = 30.0
    cam.location = (-0.28, -2.05, 0.92)
    S.aim(cam, (0.14, 0.45, 0.70), up=(0.0, 0.0, 1.0))
    scene.collection.objects.link(cam)
    scene.camera = cam
    scene.render.resolution_x, scene.render.resolution_y = S.SCREEN_W, S.SCREEN_H


# ---------------------------------------------------------------- 로고

def build_logo(scene, coll):
    path = next((p for p in LOGO_FONTS if os.path.isfile(p)), None)
    if path is None:
        raise SystemExit("로고 글꼴 Noto Serif Bold 를 찾지 못했습니다: %s" % LOGO_FONTS)
    font = bpy.data.fonts.load(path)
    M = S.materials(S.VARIANTS["small"])
    cu = bpy.data.curves.new("logo", "FONT")
    cu.body = "Silent Dial"
    cu.font = font
    cu.size = 0.2
    cu.space_character = 1.06
    cu.small_caps_scale = 0.78
    for ch in cu.body_format:
        ch.use_small_caps = True
    cu.align_x = "CENTER"
    cu.align_y = "CENTER"
    cu.extrude = 0.012
    cu.bevel_depth = 0.004
    cu.bevel_resolution = 3
    cu.materials.append(M["brass"])
    ob = bpy.data.objects.new("logo", cu)
    coll.objects.link(ob)
    vl = scene.view_layers[0]
    vl.update()
    # 글자 크기에 맞춰 카메라: 가로 640px, 위아래·양옆 여유 6%
    ev = ob.evaluated_get(vl.depsgraph)
    xs = [(ev.matrix_world @ v.co).x for v in ev.to_mesh().vertices]
    ys = [(ev.matrix_world @ v.co).y for v in ev.to_mesh().vertices]
    w, h = max(xs) - min(xs), max(ys) - min(ys)
    cx, cy = (max(xs) + min(xs)) / 2, (max(ys) + min(ys)) / 2
    ev.to_mesh_clear()
    span = w * 1.06
    H = int(math.ceil(LOGO_W * (h + w * 0.06) / span / 2.0) * 2)
    cam = bpy.data.objects.new("cam_logo", bpy.data.cameras.new("cam_logo"))
    cam.data.type = "ORTHO"
    cam.data.sensor_fit = "HORIZONTAL"
    cam.data.ortho_scale = span
    cam.location = (cx, cy, 2.0)
    scene.collection.objects.link(cam)
    scene.camera = cam
    scene.render.resolution_x, scene.render.resolution_y = LOGO_W, H
    scene.render.film_transparent = True
    light(scene, "key", "AREA", (-0.6, 0.5, 1.2), (0.0, 0.0, 0.0), 40.0, (1.0, 0.92, 0.80), size=1.0)
    light(scene, "rim", "AREA", (0.7, -0.4, 0.8), (0.0, 0.0, 0.0), 10.0, (0.85, 0.9, 1.0), size=0.8)
    S.set_world(scene, 0.25)
    print("[ui] 로고 크기 %d×%d (글꼴 %s)" % (LOGO_W, H, os.path.basename(path)))
    return LOGO_W, H


# ---------------------------------------------------------------- main

def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    out = os.path.abspath(argv[0]) if argv else RENDER
    blend = os.path.abspath(argv[1]) if len(argv) > 1 else os.path.join(REPO, "art", "blender", "ui.blend")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    os.makedirs(out, exist_ok=True)
    make_icons(out)
    make_smudge(out)
    for i, (name, fn) in enumerate((("bg_keypad", build_keypad), ("ui_letter_bg", build_letter),
                                    ("ui_title_bg", build_title), ("ui_logo", build_logo))):
        if i == 0:                         # 처음 장면을 그대로 씀 (빈 장면을 남기지 않게)
            sc = bpy.context.scene
            sc.name = name
            coll = bpy.data.collections.new(name + "_objects")
            sc.collection.children.link(coll)
        else:
            sc, coll = new_scene(name)
        fn(sc, coll)
    bpy.context.preferences.filepaths.save_version = 0
    bpy.ops.wm.save_as_mainfile(filepath=blend, compress=True)
    print("[ui] %s 저장 (장면: %s)" % (blend, ", ".join(s.name for s in bpy.data.scenes)))


if __name__ == "__main__":
    main()
