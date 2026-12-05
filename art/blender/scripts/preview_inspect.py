"""조사 물건 미리보기: 물건마다 [먼지 얹은 모습 | 깨끗한 모습 + 힌트 자리(빨간 테두리)] 를 나란히.

    blender -b --factory-startup -P art/blender/scripts/preview_inspect.py -- art/preview/inspect.jpg [폴더] [id ...]

폴더를 주면 그 폴더의 obj_*.png 와 그 안의 inspect.csv 를, 아니면 art/render 와 art/inspect/inspect.csv 를 씁니다.
id 를 주면 그 물건만 (예: c_guard_desk).
"""

import csv
import math
import os
import sys
import tempfile

import bpy
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import contact_sheet  # noqa: E402

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))


def rect_outline(img, x, y, w, h, rot, color=(1.0, 0.1, 0.1), t=3):
    """가운데 기준 시계 방향 rot 도 돌린 사각형 테두리."""
    H, W = img.shape[:2]
    cx, cy = x + w / 2.0, y + h / 2.0
    a = math.radians(rot)
    yy, xx = np.mgrid[0:H, 0:W].astype(np.float32) + 0.5
    dx, dy = xx - cx, yy - cy
    # 화면에서 시계 방향 a 로 돌린 사각형 → 점을 반시계로 되돌려 축 정렬 사각형과 비교
    u = math.cos(a) * dx + math.sin(a) * dy
    v = -math.sin(a) * dx + math.cos(a) * dy
    inside = (np.abs(u) <= w / 2) & (np.abs(v) <= h / 2)
    inner = (np.abs(u) <= w / 2 - t) & (np.abs(v) <= h / 2 - t)
    img[inside & ~inner, :3] = color


def main():
    argv = sys.argv[sys.argv.index("--") + 1:]
    out = argv[0]
    folders = [a for a in argv[1:] if os.path.isdir(a)]
    only = [a for a in argv[1:] if not os.path.isdir(a)]
    src = folders[0] if folders else os.path.join(REPO, "art", "render")
    csv_path = os.path.join(src, "inspect.csv") if folders else os.path.join(REPO, "art", "inspect", "inspect.csv")
    with open(csv_path, newline="", encoding="utf-8-sig") as f:
        rows = [r for r in csv.DictReader(f) if not only or r["id"] in only]
    tmp = tempfile.mkdtemp(prefix="sd_insp_")
    paths = []
    for r in rows:
        clean = contact_sheet.load(os.path.join(src, "obj_%s.png" % r["id"]))
        dust_path = os.path.join(src, "obj_%s_dust.png" % r["id"])
        dusty = clean.copy()
        if os.path.isfile(dust_path):
            d = contact_sheet.load(dust_path)
            dusty[..., :3] = d[..., :3] * d[..., 3:4] + clean[..., :3] * (1 - d[..., 3:4])
        marked = clean.copy()
        rect_outline(marked, *(float(r[k]) for k in ("hint_x", "hint_y", "hint_w", "hint_h", "rotate_deg")))
        for tag, img in (("a", dusty), ("b", marked)):
            p = os.path.join(tmp, "%s_%s.png" % (r["id"], tag))
            h, w = img.shape[:2]
            im = bpy.data.images.new(tag, w, h, alpha=True)
            im.pixels.foreach_set(np.ascontiguousarray(img[::-1]).ravel())
            im.filepath_raw = p
            im.file_format = "PNG"
            im.save()
            paths.append(p)
    sys.argv = [sys.argv[0], "--", out, str(min(4, len(paths)))] + paths
    contact_sheet.main()


if __name__ == "__main__":
    main()
