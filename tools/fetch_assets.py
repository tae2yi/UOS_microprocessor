"""방 고품질 렌더에 쓰는 Poly Haven(CC0) 에셋을 받습니다 (interface-contract §2 에셋 출처).

    py tools/fetch_assets.py            # 없는 것만 받기
    py tools/fetch_assets.py --list     # 목록과 크기만 보기 (받지 않음)

받는 곳: 환경 변수 SD_ASSETS, 없으면 저장소 옆 ../UOS_assets/polyhaven.
원본은 저장소에 넣지 않습니다 (렌더한 PNG만 커밋, 출처는 art/CREDITS.md).
모델은 1K .blend와 그 텍스처, 텍스처는 1K Diffuse·nor_gl·Rough(있으면 AO).
표준 라이브러리만 씁니다.
"""

import json
import os
import sys
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEST = os.environ.get("SD_ASSETS") or os.path.join(os.path.dirname(ROOT), "UOS_assets", "polyhaven")
API = "https://api.polyhaven.com/files/%s"
UA = {"User-Agent": "silent-dial-asset-fetch"}
RES = "1k"

# 방마다 쓰는 것 (art/CREDITS.md와 같은 목록)
MODELS = [
    # 복도
    "vintage_grandfather_clock_01", "painted_wooden_table", "metal_office_desk", "vintage_cabinet_01",
    "painted_wooden_bench", "side_table_01", "standing_picture_frame_01", "vintage_radio_transceiver",
    "clipboard",
    # 작업실
    "metal_tool_chest", "WoodenTable_03", "bench_vice_01", "steel_frame_shelves_01", "old_drill_press",
    "metal_toolbox",
    # 창고
    "cardboard_box_01", "wooden_crate_01", "wooden_crate_02", "Barrel_01", "wooden_barrels_01",
    # 금고 방
    "fancy_picture_frame_01", "ClassicConsole_01",
    # 12/06 밤 분위기·소품 추가 (벽·가구 위·구석 장식). 쓴 곳은 art/CREDITS.md
    # 복도
    "potted_plant_01", "potted_plant_02", "painted_wooden_chair_01", "hanging_picture_frame_01",
    "hanging_picture_frame_02", "fancy_picture_frame_02", "ornate_mirror_01", "fire_alarm", "ceramic_vase_01",
    "brass_vase_01",
    # 작업실
    "hanging_industrial_lamp", "wall_clock", "handsaw_wood", "cross_pein_hammer", "pipe_wrench", "dartboard",
    "power_box_01", "metal_stool_01", "metal_trash_can", "wooden_broom", "tool_cart", "metal_jerrycan",
    "propane_tank", "wooden_military_crate",
    # 창고
    "worn_metal_rack", "cement_bag", "wooden_ladder", "old_tyre", "trashbag", "utility_box_01",
    "korean_fire_extinguisher_01",
    # 금고 방
    "drawer_cabinet", "book_encyclopedia_set_01", "marble_bust_01", "brass_candleholders", "ArmChair_01",
    "vintage_suitcase",
]
TEXTURES = [
    "herringbone_parquet", "plastered_wall_04",            # 복도
    "concrete_floor_worn_001", "grey_plaster_02",          # 작업실
    "garage_floor", "painted_brick",                       # 창고
    "marble_01", "dark_wood", "metal_plate_02",            # 금고 방, 금속
    # 12/06 추가: 양탄자·커튼, 금고 방 벽지, 문짝, 녹슨 배관, 작업실 마루, 초록 기계 칠
    "dirty_carpet", "decrepit_wallpaper", "wooden_panels", "rusty_metal_02", "old_wood_floor", "green_metal_rust",
]
MAPS = ("Diffuse", "nor_gl", "Rough", "AO")


def files(asset):
    req = urllib.request.Request(API % asset, headers=UA)
    with urllib.request.urlopen(req, timeout=60) as r:
        return json.load(r)


def plan(asset, kind):
    """(url, 받을 경로, 크기) 목록."""
    f = files(asset)
    out = []
    if kind == "model":
        b = f["blend"][RES]["blend"]
        base = os.path.join(DEST, "models", asset)
        out.append((b["url"], os.path.join(base, os.path.basename(b["url"])), b["size"]))
        for rel, e in b.get("include", {}).items():
            out.append((e["url"], os.path.join(base, *rel.split("/")), e["size"]))
    else:
        base = os.path.join(DEST, "textures", asset)
        for m in MAPS:
            if m in f and RES in f[m]:
                e = f[m][RES]
                fmt = "jpg" if "jpg" in e else "png"
                out.append((e[fmt]["url"], os.path.join(base, os.path.basename(e[fmt]["url"])), e[fmt]["size"]))
    return out


def fetch(url, path, size):
    if os.path.exists(path) and os.path.getsize(path) == size:
        return False
    os.makedirs(os.path.dirname(path), exist_ok=True)
    req = urllib.request.Request(url, headers=UA)
    tmp = path + ".part"
    with urllib.request.urlopen(req, timeout=120) as r, open(tmp, "wb") as fh:
        while True:
            chunk = r.read(1 << 20)
            if not chunk:
                break
            fh.write(chunk)
    if os.path.getsize(tmp) != size:
        os.remove(tmp)
        raise RuntimeError("크기가 다름: %s" % url)
    os.replace(tmp, path)
    return True


def main():
    only_list = "--list" in sys.argv
    total = got = 0
    for kind, names in (("model", MODELS), ("texture", TEXTURES)):
        for a in names:
            items = plan(a, kind)
            s = sum(i[2] for i in items)
            total += s
            if only_list:
                print("%-8s %-30s %6.1f MB" % (kind, a, s / 1e6))
                continue
            n = sum(fetch(*i) for i in items)
            got += n
            print("[fetch] %-30s %d/%d 파일 새로 받음" % (a, n, len(items)))
    print("[fetch] 전체 %.1f MB, 받는 곳 %s%s" % (total / 1e6, DEST, "" if only_list else ", 새 파일 %d개" % got))


if __name__ == "__main__":
    main()
