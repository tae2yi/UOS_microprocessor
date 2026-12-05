"""밤 분위기 층 미리보기 (12/06): 방마다 [bg(알베도) | _a(손전등 끈 밤) | 게임 화면 흉내] 를 나란히 붙입니다.

    blender -b --factory-startup -P art/blender/scripts/preview_night.py -- art/preview/rooms_night.jpg
    blender -b --factory-startup -P art/blender/scripts/preview_night.py -- 출력.jpg corridor vault --dir 렌더폴더 --full 폴더

게임 화면 흉내는 앱의 합성식(ingame spec §2)을 그대로 씁니다:  final = _a × ambientGain + bg × Σ 손전등.
손전등은 깊이 그림(_z)에서 되살린 화소의 월드 위치와 노멀맵(_n)으로 계산한 따뜻한 원뿔 빛입니다
(거리 감쇠 + 원뿔 가장자리 + N·L, 가구 그림자는 깊이 그림을 따라가는 화면 공간 광선으로 대강).
실제 앱의 셰이더와 값이 같지는 않고, 두 층이 합쳐졌을 때의 인상을 보는 용도입니다.
--dir: bg_room_* 를 읽을 폴더 (기본 art/render). --full: 방마다 합성 그림을 원래 크기 JPG 로도 저장.
"""

import math
import os
import sys
import tempfile

import bpy  # noqa: F401
import numpy as np
import OpenImageIO as oiio

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import contact_sheet  # noqa: E402
import preview_room as pr  # noqa: E402

AMBIENT_GAIN = 1.0
WARM = np.array([1.0, 0.80, 0.52])
COOL = np.array([0.62, 0.80, 1.0])
# 방마다 세울 사람: (시트, 게임 좌표 x, y, 보는 방향 (게임 좌표 dx, dy), 빛 색)
SHOTS = {
    "corridor": [("player", 400, 1010, (0.10, -1.0), WARM), ("guard", 330, 470, (0.75, 0.65), COOL)],
    "workroom": [("player", 520, 800, (-0.80, -0.60), WARM)],
    "storage": [("player", 300, 600, (0.95, 0.30), WARM)],
    "vault": [("player", 410, 800, (-0.05, -1.0), WARM)],
}


def smooth(a, b, x):
    t = np.clip((x - a) / (b - a), 0.0, 1.0)
    return t * t * (3 - 2 * t)


def world_pos(d, cam):
    h, w = d.shape
    u = np.arange(w, dtype=np.float64)[None, :] + 0.5
    v = np.arange(h, dtype=np.float64)[:, None] + 0.5
    a = (u - cam["u0"]) / pr.PX_PER_M
    b = (cam["v0"] - v) / pr.PX_PER_M
    return a[..., None] * pr.R + b[..., None] * pr.U + np.nan_to_num(d)[..., None] * pr.F


def shadow(P, L, d, cam, steps=110, sub=2):
    """화소 → 빛 위치로 가는 선분을 따라가며 깊이 그림에 가려지는지 봅니다 (화면 공간, 대강).
    반 해상도에서 화소마다 출발점을 조금씩 달리해 (계단 무늬 방지) 세고, 끝에 살짝 흐립니다."""
    h, w = d.shape
    Ps = P[::sub, ::sub]
    lit = np.ones(Ps.shape[:2], np.float32)
    dn = np.nan_to_num(d, nan=1e9)
    rnd = np.random.default_rng(7).random(Ps.shape[:2])
    for k in range(2, steps):
        t = ((k + rnd) / steps)[..., None]
        Q = Ps + (L - Ps) * t
        uq = np.clip((cam["u0"] + pr.PX_PER_M * (Q @ pr.R)).astype(np.int32), 0, w - 1)
        vq = np.clip((cam["v0"] - pr.PX_PER_M * (Q @ pr.U)).astype(np.int32), 0, h - 1)
        dq = Q @ pr.F
        gap = dq - dn[vq, uq]
        # 그 화소에 보이는 면이 선분의 점보다 카메라 쪽 = 뭔가에 가려짐. 너무 멀리 앞에 있는 것(높은 벽 윗면 등)은 빼고
        lit[(gap > 0.10) & (gap < 1.2) & (t[..., 0] > 0.03)] = 0.0
    lit = np.repeat(np.repeat(lit, sub, axis=0), sub, axis=1)[:h, :w]
    return render_blur(lit[..., None], 2)[..., 0]


def render_blur(a, radius):
    import render
    return render._blur(a.astype(np.float32), radius)


def flashlight(P, N, d, cam, gx, gy, gdir, color):
    feet = pr.game_to_world(gx, gy)
    dw = np.array([gdir[0] / 90.0, -gdir[1] / (90.0 * math.cos(math.radians(35))), 0.0])
    dw /= np.linalg.norm(dw)
    L = feet + np.array([0.0, 0.0, 1.05]) + dw * 0.30
    aim = dw + np.array([0.0, 0.0, -0.22])
    aim /= np.linalg.norm(aim)
    v = P - L
    dist = np.linalg.norm(v, axis=2)
    vn = v / np.maximum(dist, 1e-4)[..., None]
    ca = vn @ aim
    cone = smooth(math.cos(math.radians(36)), math.cos(math.radians(13)), ca)
    core = smooth(math.cos(math.radians(15)), math.cos(math.radians(4)), ca)
    att = 1.0 / (1.0 + (dist / 3.2) ** 2)
    ndl = np.clip(-(N * vn).sum(axis=2), 0.0, 1.0)
    lit = shadow(P, L, d, cam)
    lit = np.minimum(lit, 1.0) * 0.85 + 0.15
    li = (3.4 * cone + 1.6 * core) * att * (0.45 + 0.55 * ndl) * lit
    li += 0.22 * np.exp(-((np.linalg.norm((P - feet)[..., :2], axis=2) / 0.8) ** 2))     # 발밑에 번진 빛
    return li[..., None] * color


def panels(room, src, cam_csv):
    pr.ART = pr.ART                                   # 스프라이트는 저장소의 art/render
    cam = camera_row(room, cam_csv)

    def rd(suffix, fmt=oiio.FLOAT):
        return pr.read(os.path.join(src, "bg_room_%s%s.png" % (room, suffix)), fmt)[..., :3]

    bg, amb = rd("").copy(), rd("_a").copy()
    z = rd("_z", oiio.UINT8).astype(np.float64)
    d = cam["zmin"] + (z[..., 0] * 256 + z[..., 1]) / 65535.0 * (cam["zmax"] - cam["zmin"])
    d[z[..., 2] >= 128] = np.nan
    nc = rd("_n").astype(np.float64) * 2.0 - 1.0
    N = nc[..., 0:1] * pr.R + nc[..., 1:2] * pr.U + nc[..., 2:3] * (-pr.F)
    P = world_pos(d, cam)
    light = np.zeros_like(bg, dtype=np.float64)
    for who, gx, gy, gdir, color in SHOTS[room]:
        light += flashlight(P, N, d, cam, gx, gy, gdir, color)
    comp = np.clip(amb * AMBIENT_GAIN + bg * light, 0.0, 1.0)
    comp[np.isnan(d)] = 0.0
    hz = pr.heights(d, cam)
    for who, gx, gy, gdir, color in sorted(SHOTS[room], key=lambda s: s[2]):
        sheet = pr.read(os.path.join(pr.ART, "render", "spr_%s.png" % who), oiio.FLOAT)
        row = (1 if gdir[0] < 0 else 2) if abs(gdir[0]) > abs(gdir[1]) else (3 if gdir[1] < 0 else 0)
        cell = sheet[row * pr.CELL:(row + 1) * pr.CELL, 0:pr.CELL].copy()
        feet = pr.game_to_world(gx, gy)
        fu = int(np.clip(cam["u0"] + pr.PX_PER_M * feet @ pr.R, 0, amb.shape[1] - 1))
        fv = int(np.clip(cam["v0"] - pr.PX_PER_M * feet @ pr.U, 0, amb.shape[0] - 1))
        local = amb[max(0, fv - 20):fv + 20, max(0, fu - 20):fu + 20].mean(axis=(0, 1))
        cell[..., :3] = cell[..., :3] * (0.30 * color + 2.2 * local)            # 캐릭터는 주변 밝기 + 자기 빛 조금
        pr.place(comp, d, hz, cam, cell, gx, gy)
    return [bg, amb, np.clip(comp, 0, 1)]


def camera_row(room, path):
    import csv
    with open(path, newline="", encoding="utf-8-sig") as f:
        for r in csv.DictReader(f):
            if r["room"] == room:
                return {k: float(v) for k, v in r.items() if k != "room"}
    raise SystemExit("camera.csv 에 %s 이 없습니다" % room)


def save_jpg(arr, path, quality=88):
    h, w = arr.shape[:2]
    buf = oiio.ImageBuf(oiio.ImageSpec(w, h, 3, oiio.UINT8))
    buf.set_pixels(oiio.ROI(0, w, 0, h, 0, 1, 0, 3), np.clip(np.rint(arr * 255), 0, 255).astype(np.uint8))
    buf.specmod().attribute("CompressionQuality", quality)
    buf.write(path)


def main():
    argv = sys.argv[sys.argv.index("--") + 1:]
    src = os.path.join(pr.ART, "render")
    cam_csv = os.path.join(pr.ART, "map", "camera.csv")
    full = None
    for key in ("--dir", "--camera-csv", "--full"):
        if key in argv:
            i = argv.index(key)
            val = os.path.abspath(argv[i + 1])
            del argv[i:i + 2]
            if key == "--dir":
                src = val
            elif key == "--camera-csv":
                cam_csv = val
            else:
                full = val
    out, rooms = argv[0], argv[1:] or ["corridor", "workroom", "storage", "vault"]
    tmp = tempfile.mkdtemp(prefix="sd_night_prev_")
    paths = []
    for room in rooms:
        ps = panels(room, src, cam_csv)
        for i, p in enumerate(ps):
            paths.append(os.path.join(tmp, "%s_%d.png" % (room, i)))
            pr.save_png(p, paths[-1])
        if full:
            os.makedirs(full, exist_ok=True)
            save_jpg(ps[2], os.path.join(full, "night_%s.jpg" % room))
            save_jpg(ps[1], os.path.join(full, "amb_%s.jpg" % room))
            save_jpg(ps[0], os.path.join(full, "bg_%s.jpg" % room))
    sys.argv = [sys.argv[0], "--", out, "3"] + paths
    contact_sheet.main()


if __name__ == "__main__":
    main()
