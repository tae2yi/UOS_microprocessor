"""여러 그림을 격자로 모아 PR 미리보기 JPG 를 만듭니다 (interface-contract §1: art/preview/, JPG, 가로 1200px 이하).

    blender -b --factory-startup -P art/blender/scripts/contact_sheet.py -- 출력.jpg 열수 그림1 그림2 ...

투명한 그림은 체크무늬 위에 얹습니다. 칸 크기는 가장 큰 그림에 맞추고, 작은 그림은 칸 가운데에 둡니다.
"""

import os
import sys

import bpy
import numpy as np

MAX_W = 1200
GAP = 16


def load(path):
    im = bpy.data.images.load(os.path.abspath(path), check_existing=False)
    w, h = im.size
    a = np.empty(w * h * 4, np.float32)
    im.pixels.foreach_get(a)
    bpy.data.images.remove(im)
    return a.reshape(h, w, 4)[::-1].copy()


def checker(h, w, cell=16):
    yy, xx = np.indices((h, w))
    c = (((yy // cell) + (xx // cell)) % 2) * 0.12 + 0.30
    return np.dstack([c, c, c]).astype(np.float32)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:]
    out, cols, paths = argv[0], int(argv[1]), argv[2:]
    imgs = [load(p) for p in paths]
    ch = max(i.shape[0] for i in imgs)
    cw = max(i.shape[1] for i in imgs)
    rows = (len(imgs) + cols - 1) // cols
    H, W = rows * ch + (rows - 1) * GAP, cols * cw + (cols - 1) * GAP
    sheet = np.ones((H, W, 3), np.float32)
    for k, im in enumerate(imgs):
        r, c = divmod(k, cols)
        y0, x0 = r * (ch + GAP), c * (cw + GAP)
        h, w = im.shape[:2]
        y0 += (ch - h) // 2
        x0 += (cw - w) // 2
        base = checker(h, w)
        a = im[..., 3:4]
        sheet[y0:y0 + h, x0:x0 + w] = im[..., :3] * a + base * (1 - a)
    rgba = np.dstack([sheet, np.ones((H, W, 1), np.float32)])
    img = bpy.data.images.new("sheet", W, H, alpha=False)
    img.pixels.foreach_set(np.ascontiguousarray(rgba[::-1]).ravel())
    if W > MAX_W:
        img.scale(MAX_W, int(round(H * MAX_W / W)))
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    img.filepath_raw = os.path.abspath(out)
    img.file_format = "JPEG"
    img.save()
    print("[contact_sheet] %s (%d×%d, %d장)" % (out, img.size[0], img.size[1], len(imgs)))


if __name__ == "__main__":
    main()
