"""방 미리보기 (카메라 B, contract §3.2·§3.8): 방 그림에 스프라이트를 세우고 앱처럼 깊이 그림(_z)으로
화소마다 가립니다. 옆에 노멀맵(_n), 깊이(가까움 노랑 → 멂 파랑), 깊이에서 되살린 높이(바닥은 회색)를 붙입니다.

    blender -b --factory-startup -P art/blender/scripts/preview_room.py -- art/preview/room_corridor_b.jpg corridor

가림 규칙 (contract 의 식만 씀):
- 캐릭터는 발 위치 F 에 선 세로 판. 기준점보다 h m 위 화소의 깊이 d = F·f − cos40°·h (기준점 아래는 h = 0)
- 방 화소의 높이 z = sin40°·(v0 − v)/95 − cos40°·d.  z 가 3cm 보다 낮으면 바닥(깔개 포함)이라 가리지 않음
- 그 밖에는 방 화소의 d 가 캐릭터 판보다 2cm 넘게 가까우면 가림
"""

import csv
import math
import os
import sys
import tempfile

import bpy  # noqa: F401  (contact_sheet 이 씀)
import numpy as np
import OpenImageIO as oiio

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import contact_sheet  # noqa: E402

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
ART = os.path.join(REPO, "art")
PX_PER_M = 95.0
SIN, COS = math.sin(math.radians(40)), math.cos(math.radians(40))
F = np.array([-math.sin(math.radians(20)) * SIN, math.cos(math.radians(20)) * SIN, -COS])   # 보는 방향 f
U = np.array([-math.sin(math.radians(20)) * COS, math.cos(math.radians(20)) * COS, SIN])    # 화면 위 u
R = np.array([math.cos(math.radians(20)), math.sin(math.radians(20)), 0.0])                 # 화면 오른쪽 r
CELL, ANCHOR = 192, (96, 172)                     # §3.3
FLOOR_Z, TOL = 0.03, 0.02

# 방마다 세워 볼 캐릭터: (시트, 행(0 아래 1 왼쪽 2 오른쪽 3 위), 열, 게임 좌표 x, y)
PLACES = {
    "corridor": [
        ("player", 3, 0, 400, 1150),     # 시작 위치, 위를 봄
        ("guard", 0, 0, 400, 560),       # 경비원 시작 위치
        ("player", 1, 1, 300, 760),      # 걷는 중
        ("player", 0, 0, 640, 305),      # 장식장 바로 뒤 (가려짐)
        ("guard", 0, 0, 232, 312),       # 경비원 책상 뒤, 의자 옆 (다리가 가려짐)
        ("guard", 2, 2, 175, 885),       # 긴 의자 바로 뒤
    ],
    "workroom": [
        ("player", 1, 0, 710, 680),      # 복도에서 들어온 자리
        ("guard", 0, 2, 450, 640),       # 순찰점 p2
        ("player", 0, 0, 370, 805),      # 키 큰 선반 바로 뒤 (가려짐)
        ("guard", 2, 1, 180, 505),       # 작업대 바로 뒤
        ("player", 3, 0, 175, 935),      # 선반 기계 바로 뒤
    ],
    "storage": [
        ("player", 2, 0, 90, 680),       # 복도에서 들어온 자리
        ("guard", 0, 0, 300, 720),       # 순찰점 p5
        ("player", 0, 0, 610, 545),      # 상자 더미 바로 뒤 (가려짐)
        ("player", 1, 0, 170, 1065),     # 통 더미 바로 뒤 (가려짐)
        ("guard", 3, 2, 420, 1080),      # 순찰점 p6
    ],
    "vault": [
        ("player", 3, 0, 400, 1150),     # 창고에서 들어온 자리
        ("player", 0, 0, 630, 685),      # 기둥 바로 뒤 (가려짐)
        ("guard", 2, 1, 250, 805),       # 책상 바로 뒤, 안락의자 옆
        ("player", 3, 2, 400, 420),      # 메인 금고 앞
    ],
}


def read(path, fmt=oiio.UINT8):
    return np.asarray(oiio.ImageBuf(path).get_pixels(fmt))


def camera_row(room):
    with open(os.path.join(ART, "map", "camera.csv"), newline="", encoding="utf-8-sig") as f:
        for r in csv.DictReader(f):
            if r["room"] == room:
                return {k: float(v) for k, v in r.items() if k != "room"}
    raise SystemExit("camera.csv 에 %s 이 없습니다" % room)


def room_depth(room, cam):
    z = read(os.path.join(ART, "render", "bg_room_%s_z.png" % room)).astype(np.float64)
    q = z[..., 0] * 256 + z[..., 1]
    d = cam["zmin"] + q / 65535.0 * (cam["zmax"] - cam["zmin"])
    d[z[..., 2] >= 128] = np.nan                 # 빈 곳
    return d


def heights(d, cam):
    v = np.arange(d.shape[0], dtype=np.float64)[:, None] + 0.5
    return SIN * (cam["v0"] - v) / PX_PER_M - COS * d


def game_to_world(x, y):
    return np.array([x / 90.0, (1280.0 - y) / (90.0 * math.cos(math.radians(35))), 0.0])


def place(canvas, d_room, z_room, cam, cell, gx, gy):
    """cell(RGBA float)의 기준점을 발 위치에 맞추고, 깊이로 가린 뒤 canvas 에 얹습니다."""
    feet = game_to_world(gx, gy)
    uf, vf = cam["u0"] + PX_PER_M * feet @ R, cam["v0"] - PX_PER_M * feet @ U
    ox, oy = int(round(uf - ANCHOR[0])), int(round(vf - ANCHOR[1]))
    h_img, w_img = canvas.shape[:2]
    x0, y0, x1, y1 = max(0, ox), max(0, oy), min(w_img, ox + CELL), min(h_img, oy + CELL)
    if x1 <= x0 or y1 <= y0:
        return
    src = cell[y0 - oy:y1 - oy, x0 - ox:x1 - ox]
    v = np.arange(y0, y1, dtype=np.float64)[:, None] + 0.5
    d_card = feet @ F - COS * np.maximum(0.0, (vf - v) / (PX_PER_M * SIN))
    dr, zr = d_room[y0:y1, x0:x1], z_room[y0:y1, x0:x1]
    hidden = ~np.isnan(dr) & (zr > FLOOR_Z) & (dr < d_card - TOL)
    a = src[..., 3:4] * (~hidden)[..., None]
    canvas[y0:y1, x0:x1, :3] = src[..., :3] * a + canvas[y0:y1, x0:x1, :3] * (1 - a)


def paste(dst, src, x, y):
    """RGBA src 를 dst 의 (x, y)에 알파로 얹기 (가림 없이)."""
    h, w = src.shape[:2]
    x0, y0 = max(0, x), max(0, y)
    x1, y1 = min(dst.shape[1], x + w), min(dst.shape[0], y + h)
    if x1 <= x0 or y1 <= y0:
        return
    s = src[y0 - y:y1 - y, x0 - x:x1 - x]
    a = s[..., 3:4]
    dst[y0:y1, x0:x1, :3] = s[..., :3] * a + dst[y0:y1, x0:x1, :3] * (1 - a)


def ramp(t):
    """0 → 노랑(가까움), 1 → 파랑(멂)."""
    t = np.clip(t, 0, 1)[..., None]
    near, mid, far = np.array([1.0, 0.85, 0.2]), np.array([0.85, 0.25, 0.35]), np.array([0.15, 0.25, 0.85])
    return np.where(t < 0.5, near + (mid - near) * (t * 2), mid + (far - mid) * (t * 2 - 1))


def panels(room):
    cam = camera_row(room)
    color = read(os.path.join(ART, "render", "bg_room_%s.png" % room), oiio.FLOAT)[..., :3].copy()
    normal = read(os.path.join(ART, "render", "bg_room_%s_n.png" % room), oiio.FLOAT)[..., :3]
    d = room_depth(room, cam)
    z = heights(d, cam)
    sheets = {k: read(os.path.join(ART, "render", "spr_%s.png" % k), oiio.FLOAT) for k in ("player", "guard")}
    for who, row, col, gx, gy in sorted(PLACES.get(room, []), key=lambda p: p[4]):
        cell = sheets[who][row * CELL:(row + 1) * CELL, col * CELL:(col + 1) * CELL]
        place(color, d, z, cam, cell, gx, gy)
    empty = np.isnan(d)
    depth = ramp((np.nan_to_num(d) - cam["zmin"]) / (cam["zmax"] - cam["zmin"]))
    depth[empty] = 0
    hz = np.where((z < FLOOR_Z)[..., None], np.array([0.45, 0.45, 0.45]), ramp(1 - np.clip(z / 3.2, 0, 1)))
    hz[empty] = 0
    return [color, normal, depth, hz]


def save_png(arr, path):
    h, w = arr.shape[:2]
    buf = oiio.ImageBuf(oiio.ImageSpec(w, h, 3, oiio.UINT8))
    buf.set_pixels(oiio.ROI(0, w, 0, h, 0, 1, 0, 3), np.clip(np.rint(arr * 255), 0, 255).astype(np.uint8))
    buf.write(path)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:]
    out, rooms = argv[0], argv[1:] or ["corridor"]
    tmp = tempfile.mkdtemp(prefix="sd_prev_")
    paths = []
    for room in rooms:
        for i, p in enumerate(panels(room)):
            paths.append(os.path.join(tmp, "%s_%d.png" % (room, i)))
            save_png(p, paths[-1])
    sys.argv = [sys.argv[0], "--", out, "2"] + paths
    contact_sheet.main()


if __name__ == "__main__":
    main()
