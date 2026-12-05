"""방 미리보기: 앱의 그리는 순서(bg → fg 와 캐릭터를 발자국 아래쪽 y 순서로)를 흉내 내어
fg 물체마다 바로 뒤에 시험용 사람 모양을 세우고, 가려지는지 보여 줍니다.

    blender -b --factory-startup -P art/blender/scripts/preview_room.py -- art/preview/rooms.jpg [방 ...]

시험용 사람: 폭 36px, 키 110px (contract §3.3), 발이 물체 발자국 위쪽 끝에서 12px 뒤.
"""

import csv
import os
import sys

import bpy
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import contact_sheet  # noqa: E402  (load, 저장 규칙 재사용)

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
ART = os.path.join(REPO, "art")
FIG_W, FIG_H = 36, 110


def figure():
    """시험용 사람 모양 RGBA (주황 실루엣, 머리 + 몸)."""
    img = np.zeros((FIG_H, FIG_W, 4), np.float32)
    yy, xx = np.mgrid[0:FIG_H, 0:FIG_W] + 0.5
    head = (xx - FIG_W / 2) ** 2 + (yy - 14) ** 2 < 11 ** 2
    body = (np.abs(xx - FIG_W / 2) < FIG_W / 2 - 2) & (yy > 26) & (yy < FIG_H - 2)
    m = head | body
    img[m] = (0.95, 0.45, 0.10, 1.0)
    return img


def paste(dst, src, x, y):
    h, w = src.shape[:2]
    x0, y0 = max(0, x), max(0, y)
    x1, y1 = min(dst.shape[1], x + w), min(dst.shape[0], y + h)
    if x1 <= x0 or y1 <= y0:
        return
    s = src[y0 - y:y1 - y, x0 - x:x1 - x]
    a = s[..., 3:4]
    dst[y0:y1, x0:x1, :3] = s[..., :3] * a + dst[y0:y1, x0:x1, :3] * (1 - a)


def room_panel(room, rows):
    bg = contact_sheet.load(os.path.join(ART, "render", "bg_room_%s.png" % room))
    fig = figure()
    items = []                          # (정렬 y, 그림, x, y)
    for r in rows:
        if r["room"] != room or not r["fg"] or not r["fg_x"]:
            continue
        x, y, w, h = (int(r[k]) for k in ("x", "y", "w", "h"))
        fg = contact_sheet.load(os.path.join(ART, "render", r["fg"]))
        items.append((y + h, fg, int(r["fg_x"]), int(r["fg_y"])))
        foot = y - 12                   # 물체 바로 뒤
        items.append((foot, fig, x + w // 2 - FIG_W // 2, foot - FIG_H))
    for _, img, x, y in sorted(items, key=lambda t: t[0]):
        paste(bg, img, x, y)
    return bg


def main():
    argv = sys.argv[sys.argv.index("--") + 1:]
    out = argv[0]
    with open(os.path.join(ART, "map", "objects.csv"), newline="", encoding="utf-8-sig") as f:
        rows = list(csv.DictReader(f))
    rooms = argv[1:] or ["corridor", "workroom", "storage", "vault"]
    panels = [room_panel(r, rows) for r in rooms]
    tmp = []
    for room, p in zip(rooms, panels):
        path = os.path.join(bpy.app.tempdir or os.path.dirname(os.path.abspath(out)), "_preview_%s.png" % room)
        h, w = p.shape[:2]
        im = bpy.data.images.new("p_" + room, w, h, alpha=True)
        im.pixels.foreach_set(np.ascontiguousarray(p[::-1]).ravel())
        im.filepath_raw = path
        im.file_format = "PNG"
        im.save()
        tmp.append(path)
    sys.argv = [sys.argv[0], "--", out, str(len(tmp))] + tmp
    contact_sheet.main()
    for p in tmp:
        os.remove(p)


if __name__ == "__main__":
    main()
