"""금고 화면 미리보기: 배경 위에 손잡이를 앱처럼(지름 400px, 중심 (400, 620)) 돌려 얹은 그림을 나란히.

    blender -b --factory-startup -P art/blender/scripts/preview_safe.py -- \
        art/render/safe_small_bg.png art/render/safe_dial_knob.png art/preview/safe_small.jpg 0 37

금고마다 한 줄로 (닫힌 그림 전체 / 앱 화면에 보이는 모습 / 열린 그림), 작은 금고와 메인 금고:

    blender -b --factory-startup -P art/blender/scripts/preview_safe.py -- --all art/preview/safes.jpg

값 n 을 위쪽 고정 눈금에 맞추려고 손잡이를 반시계 방향 n×3.6° 돌립니다 (build_safe.py 의 약속).
결과는 JPG, 가로 1200px 이하 (interface-contract §1 preview 규칙).
"""

import math
import os
import sys

import bpy
import numpy as np

KNOB_DRAWN_PX = 400.0
APP_ZOOM, APP_DIAL_Y = 1.25, 600.0     # 앱의 기본 금고 카메라 (SafeFx.ZOOM, SafeFx.DIAL_Y)
MAX_W = 1200
GAP = 16


def load(path):
    im = bpy.data.images.load(os.path.abspath(path), check_existing=False)
    w, h = im.size
    a = np.empty(w * h * 4, np.float32)
    im.pixels.foreach_get(a)
    bpy.data.images.remove(im)
    return a.reshape(h, w, 4)[::-1].copy()          # 0번 행 = 위


def bilinear(img, x, y):
    h, w = img.shape[:2]
    x = np.clip(x, 0, w - 1.001)
    y = np.clip(y, 0, h - 1.001)
    x0, y0 = np.floor(x).astype(int), np.floor(y).astype(int)
    fx, fy = (x - x0)[..., None], (y - y0)[..., None]
    p = img
    return (p[y0, x0] * (1 - fx) * (1 - fy) + p[y0, x0 + 1] * fx * (1 - fy)
            + p[y0 + 1, x0] * (1 - fx) * fy + p[y0 + 1, x0 + 1] * fx * fy)


def composite(bg, knob, value):
    """배경(닫힌 그림, 800×1280 의 몇 배든) 위에 손잡이를 얹음. 다이얼 자리는 배치 좌표 (400, 620) × 배율."""
    out = bg.copy()
    kh, kw = knob.shape[:2]
    k = bg.shape[1] / 800.0             # 닫힌 그림 배율 (1200×1920 이면 1.5)
    DIAL = (400.0 * k, 620.0 * k)
    scale = kw / (KNOB_DRAWN_PX * k)    # 캔버스 전체를 배치 지름 400px 로 그림
    half = KNOB_DRAWN_PX * k / 2 + 2
    x0, x1 = int(DIAL[0] - half), int(DIAL[0] + half)
    y0, y1 = int(DIAL[1] - half), int(DIAL[1] + half)
    ys, xs = np.mgrid[y0:y1, x0:x1].astype(np.float32) + 0.5
    # 화면에서 반시계 θ 로 돌린 그림 → 화면 점을 시계 θ 로 되돌려 원본에서 찾음 (y 아래가 +)
    th = math.radians(value * 3.6)
    dx, dy = xs - DIAL[0], ys - DIAL[1]
    sx = math.cos(th) * dx - math.sin(th) * dy
    sy = math.sin(th) * dx + math.cos(th) * dy
    u = sx * scale + kw / 2 - 0.5
    v = sy * scale + kh / 2 - 0.5
    # 미리 곱한 알파로 섞기
    pre = knob.copy()
    pre[..., :3] *= pre[..., 3:4]
    s = bilinear(pre, u, v)
    inside = ((u >= 0) & (u <= kw - 1) & (v >= 0) & (v <= kh - 1))[..., None]
    s = s * inside
    reg = out[y0:y1, x0:x1]
    reg[..., :3] = s[..., :3] + reg[..., :3] * (1 - s[..., 3:4])
    return out


def save_jpg(arr, path):
    h, w = arr.shape[:2]
    im = bpy.data.images.new("preview", w, h, alpha=False)
    im.pixels.foreach_set(np.ascontiguousarray(arr[::-1], dtype=np.float32).ravel())
    if w > MAX_W:
        im.scale(MAX_W, int(round(h * MAX_W / w)))
    im.filepath_raw = os.path.abspath(path)
    im.file_format = "JPEG"
    os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
    scene = bpy.context.scene
    scene.render.image_settings.file_format = "JPEG"
    scene.render.image_settings.quality = 88
    im.save()
    print("[preview] %s (%d×%d)" % (path, im.size[0], im.size[1]))


def grid(rows):
    """같은 크기 그림들의 2차원 목록 → 사이에 흰 틈을 둔 한 장."""
    h, w = rows[0][0].shape[:2]
    lines = []
    for i, row in enumerate(rows):
        if i:
            lines.append(np.ones((GAP, w * len(row) + GAP * (len(row) - 1), 4), np.float32))
        cells = []
        for j, p in enumerate(row):
            if j:
                cells.append(np.ones((h, GAP, 4), np.float32))
            cells.append(p)
        lines.append(np.concatenate(cells, 1))
    sheet = np.concatenate(lines, 0)
    sheet[..., 3] = 1.0
    return sheet


def window(img, x0, y0, w, h, out_w=800, out_h=1280):
    """그림의 (x0, y0) 에서 w×h 영역을 out_w×out_h 로 (줄일 때는 2×2 점 평균)."""
    ys, xs = np.mgrid[0:out_h, 0:out_w].astype(np.float32)
    acc = 0
    for oy in (0.25, 0.75):
        for ox in (0.25, 0.75):
            acc = acc + bilinear(img, x0 + (xs + ox) * w / out_w - 0.5, y0 + (ys + oy) * h / out_h - 0.5)
    return acc / 4


def app_view(bg, zoom=APP_ZOOM, dial_y=APP_DIAL_Y):
    """앱 금고 화면의 기본 카메라로 본 모습 (SafeFx.ZOOM, DIAL_Y 와 같은 값): 다이얼을 화면 (400, dial_y) 에 두고 zoom 배."""
    k = bg.shape[1] / 800.0
    w, h = 800.0 / zoom * k, 1280.0 / zoom * k
    return window(bg, 400.0 * k - 400.0 / zoom * k, 620.0 * k - dial_y / zoom * k, w, h)


def main_all(out):
    """금고마다 한 줄: 닫힌 그림 전체(손잡이 얹음) / 앱 화면에 보이는 모습 / 열린 그림."""
    render = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "render")
    knob = load(os.path.join(render, "safe_dial_knob.png"))
    rows = []
    for variant, value in (("small", 0.0), ("main", 37.0)):
        bg = composite(load(os.path.join(render, "safe_%s_bg.png" % variant)), knob, value)
        full = window(bg, 0, 0, bg.shape[1], bg.shape[0])
        rows.append([full, app_view(bg), load(os.path.join(render, "safe_%s_open.png" % variant))])
    save_jpg(grid(rows), out)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:]
    if argv[0] == "--all":
        return main_all(argv[1])
    bg_path, knob_path, out = argv[:3]
    values = [float(v) for v in argv[3:]] or [0.0, 37.0]
    bg, knob = load(bg_path), load(knob_path)
    panels = [composite(bg, knob, v) for v in values]
    save_jpg(grid([panels]), out)


main()
