"""스프라이트 미리보기: 왼쪽은 복도(카메라 B)에 캐릭터를 세운 모습(깊이 그림으로 가림, preview_room 과 같은 규칙),
오른쪽은 시트 두 장과 기준점(빨간 점)·렌즈 자리(초록 점, art/map/lens.csv).
두 번째 출력 경로를 주면 턴어라운드 시안 아래에 같은 방향의 서 있는 칸(3배 확대)을 놓은 비교 그림도 만듭니다.

    blender -b --factory-startup -P art/blender/scripts/preview_sprites.py --         art/preview/sprites.jpg art/preview/sprites_turnaround.jpg
"""

import csv
import os
import sys
import tempfile

import bpy
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import contact_sheet  # noqa: E402
import preview_room  # noqa: E402  (깊이 가림, paste)

ART = preview_room.ART
CELL, ANCHOR = preview_room.CELL, preview_room.ANCHOR      # 192, (96, 172) — contract §3.3
ROW = {"down": 0, "left": 1, "right": 2, "up": 3}

# (시트, 방향, 열, 발 x, 발 y) — 복도 배치 (게임 좌표)
PLACES = [
    ("player", "down", 0, 400, 1120),       # 시작 위치 근처
    ("player", "left", 1, 300, 780),
    ("guard", "right", 3, 520, 640),
    ("guard", "down", 2, 400, 840),
    ("player", "up", 0, 640, 305),          # 장식장 바로 뒤 (가려짐)
    ("player", "right", 2, 175, 885),       # 긴 의자 바로 뒤
]


def cell(sheet, direction, col):
    r = ROW[direction]
    return sheet[r * CELL:(r + 1) * CELL, col * CELL:(col + 1) * CELL]


def room_panel(sheets):
    import OpenImageIO as oiio
    cam = preview_room.camera_row("corridor")
    bg = preview_room.read(os.path.join(ART, "render", "bg_room_corridor.png"), oiio.FLOAT)[..., :3].copy()
    d = preview_room.room_depth("corridor", cam)
    z = preview_room.heights(d, cam)
    for who, direction, col, fx, fy in sorted(PLACES, key=lambda p: p[4]):
        preview_room.place(bg, d, z, cam, cell(sheets[who], direction, col), fx, fy)
    return np.dstack([bg, np.ones(bg.shape[:2] + (1,), np.float32)])


def lens_points():
    with open(os.path.join(ART, "map", "lens.csv"), newline="", encoding="utf-8-sig") as f:
        return [(r["sprite"], int(r["facing"]), int(r["x"]), int(r["y"])) for r in csv.DictReader(f)]


def sheets_panel(sheets):
    out = []
    for who in ("player", "guard"):
        s = sheets[who].copy()
        base = contact_sheet.checker(s.shape[0], s.shape[1])
        rgb = s[..., :3] * s[..., 3:4] + base * (1 - s[..., 3:4])
        for r in range(4):
            for c in range(5):
                y, x = r * CELL + ANCHOR[1], c * CELL + ANCHOR[0]
                rgb[y - 1:y + 2, x - 1:x + 2] = (1.0, 0.1, 0.1)
        for k, facing, lx, ly in lens_points():
            if k == who:
                y, x = facing * CELL + ly, lx
                rgb[y - 1:y + 2, x - 1:x + 2] = (0.1, 1.0, 0.2)
                rgb[r * CELL, c * CELL:(c + 1) * CELL] = 0.15          # 칸 경계
                rgb[r * CELL:(r + 1) * CELL, c * CELL] = 0.15
        out.append(np.dstack([rgb, np.ones(rgb.shape[:2] + (1,), np.float32)]))
    gap = np.ones((16, out[0].shape[1], 4), np.float32)
    return np.concatenate([out[0], gap, out[1]], 0)


REF = os.path.join(preview_room.REPO, "docs", "reference", "characters")
TURN = (("player", "thief_turnaround.jpg"), ("guard", "guard_turnaround.jpg"))
TURN_X = (0.176, 0.395, 0.598, 0.80)        # 시안에서 앞·왼쪽·오른쪽·뒤 인물의 가로 위치 (비율)
TURN_ROWS = ("down", "left", "right", "up")
ZOOM = 2


def resize(img, w, h):
    """bpy 이미지 scale 로 크기 바꾸기 (0번 행 = 위)."""
    ih, iw = img.shape[:2]
    im = bpy.data.images.new("rs", iw, ih, alpha=True)
    im.pixels.foreach_set(np.ascontiguousarray(img[::-1]).ravel())
    im.scale(w, h)
    a = np.empty(w * h * 4, np.float32)
    im.pixels.foreach_get(a)
    bpy.data.images.remove(im)
    return a.reshape(h, w, 4)[::-1].copy()


def turnaround_panel(sheets, width=1200):
    """캐릭터마다 [시안 | 그 아래 서 있는 칸 4개를 같은 가로 위치에 3배로]."""
    parts = []
    for who, name in TURN:
        ref = contact_sheet.load(os.path.join(REF, name))
        rh = int(round(ref.shape[0] * width / ref.shape[1]))
        parts.append(resize(ref, width, rh))
        size = CELL * ZOOM
        strip = np.zeros((size, width, 4), np.float32)
        strip[..., :3] = 0.80
        strip[..., 3] = 1.0
        for fx, d in zip(TURN_X, TURN_ROWS):
            big = np.repeat(np.repeat(cell(sheets[who], d, 0), ZOOM, 0), ZOOM, 1)
            preview_room.paste(strip, big, int(fx * width - size / 2), 0)
        parts.append(strip)
        parts.append(np.ones((16, width, 4), np.float32))
    return np.concatenate(parts[:-1], 0)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:]
    out = argv[0]
    sheets = {k: contact_sheet.load(os.path.join(ART, "render", "spr_%s.png" % k)) for k in ("player", "guard")}
    panels = [room_panel(sheets), sheets_panel(sheets)]
    tmp = tempfile.mkdtemp(prefix="sd_prev_")
    paths = []
    for i, p in enumerate(panels):
        path = os.path.join(tmp, "p%d.png" % i)
        h, w = p.shape[:2]
        im = bpy.data.images.new("p%d" % i, w, h, alpha=True)
        im.pixels.foreach_set(np.ascontiguousarray(p[::-1]).ravel())
        im.filepath_raw = path
        im.file_format = "PNG"
        im.save()
        paths.append(path)
    sys.argv = [sys.argv[0], "--", out, "2"] + paths
    contact_sheet.main()
    if len(argv) > 1:
        p = turnaround_panel(sheets)
        path = os.path.join(tmp, "turn.png")
        h, w = p.shape[:2]
        im = bpy.data.images.new("turn", w, h, alpha=True)
        im.pixels.foreach_set(np.ascontiguousarray(p[::-1]).ravel())
        im.filepath_raw = path
        im.file_format = "PNG"
        im.save()
        sys.argv = [sys.argv[0], "--", argv[1], "1", path]
        contact_sheet.main()


if __name__ == "__main__":
    main()
