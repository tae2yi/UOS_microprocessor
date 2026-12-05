"""금고 화면 미리보기: 배경 위에 손잡이를 앱처럼(지름 400px, 중심 (400, 620)) 돌려 얹은 그림을 나란히.

    blender -b --factory-startup -P art/blender/scripts/preview_safe.py -- \
        art/render/safe_small_bg.png art/render/safe_dial_knob.png art/preview/safe_small.jpg 0 37

값 n 을 위쪽 고정 눈금에 맞추려고 손잡이를 반시계 방향 n×3.6° 돌립니다 (build_safe.py 의 약속).
결과는 JPG, 가로 1200px 이하 (interface-contract §1 preview 규칙).
"""

import math
import os
import sys

import bpy
import numpy as np

DIAL = (400.0, 620.0)
KNOB_DRAWN_PX = 400.0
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
    out = bg.copy()
    kh, kw = knob.shape[:2]
    scale = kw / KNOB_DRAWN_PX          # 512 캔버스 전체를 지름 400px 로 줄여 그림
    half = KNOB_DRAWN_PX / 2 + 2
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
    im.pixels.foreach_set(np.ascontiguousarray(arr[::-1]).ravel())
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


def main():
    argv = sys.argv[sys.argv.index("--") + 1:]
    bg_path, knob_path, out = argv[:3]
    values = [float(v) for v in argv[3:]] or [0.0, 37.0]
    bg, knob = load(bg_path), load(knob_path)
    panels = [composite(bg, knob, v) for v in values]
    h = bg.shape[0]
    gap = np.ones((h, GAP, 4), np.float32)
    row = []
    for i, p in enumerate(panels):
        if i:
            row.append(gap)
        row.append(p)
    sheet = np.concatenate(row, 1)
    sheet[..., 3] = 1.0
    save_jpg(sheet, out)


main()
