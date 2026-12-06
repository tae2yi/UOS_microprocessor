#!/usr/bin/env python3
"""check_assets.py 시험. 표준 라이브러리만 씁니다.

    python3 tools/test_check_assets.py -v

예시 art 폴더(방 4개 블록아웃 + 계약 규격대로의 빈 그림)를 임시 폴더에 만들어
통과하는지 보고, 한 군데씩 일부러 틀리게 바꿔 실패하는지 봅니다.
기본 예시는 카메라 B(12/05) 다 끝난 상태: camera.csv 4개 방, 방 그림·_n·_z, fg 없음, lens.csv.
밤 분위기 층(_a, 12/06)은 선택이라 기본 예시에는 없고, 그 시험에서만 따로 씁니다.
legacy=True 는 예전(55° 카메라, 800×1280 방 그림 + 잘라 낸 fg) 상태입니다.
예시만 따로 만들어 보려면:  python3 tools/test_check_assets.py --write-example 폴더
"""

import copy
import os
import re
import struct
import sys
import tempfile
import unittest
import zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check_assets  # noqa: E402

H = check_assets.OBJECTS_HEADER

ROOMS_ROWS = [
    ["corridor", "bg_room_corridor.png", "복도"],
    ["workroom", "bg_room_workroom.png", "작업실"],
    ["storage", "bg_room_storage.png", "창고"],
    ["vault", "bg_room_vault.png", "안쪽 방"],
]


def obj(id, kind, room, x, y, w="", h="", bm="", bs="", fg="", fg_x="", fg_y="",
        inspect="", hint="", order="", target="", note=""):
    return dict(zip(H, [id, kind, room, str(x), str(y), str(w), str(h), str(bm), str(bs),
                        fg, str(fg_x), str(fg_y), inspect, hint, str(order), target, note]))


LEGACY_ROWS = [
    # corridor
    obj("c_wall_back", "wall", "corridor", 0, 0, 800, 300, 1, 1),
    obj("c_crate", "hide", "corridor", 560, 420, 140, 90, 1, 1, "fg_corridor_crate.png", 548, 300),
    obj("c_photo", "inspect_dust", "corridor", 80, 360, 100, 60, 1, 0, inspect="c_photo", hint="S1"),
    obj("c_to_work", "door", "corridor", 700, 700, 100, 160, target="workroom:w_from_c"),
    obj("c_from_w", "spawn", "corridor", 640, 780),
    obj("player_start", "spawn", "corridor", 120, 1150),
    obj("guard_start", "spawn", "corridor", 400, 700),
    obj("c_exit", "exit", "corridor", 0, 1180, 160, 100),
    obj("p1", "patrol", "corridor", 200, 650, order=1),
    obj("p2", "patrol", "corridor", 600, 650, order=2),
    # workroom
    obj("w_wall_back", "wall", "workroom", 0, 0, 800, 300, 1, 1),
    obj("safe_small", "safe_small", "workroom", 340, 320, 120, 80, 1, 0),
    obj("w_pillar", "hide", "workroom", 120, 700, 80, 80, 1, 1, "fg_workroom_pillar.png", 110, 420),
    obj("workbench", "inspect_dust", "workroom", 520, 600, 200, 90, 1, 0, inspect="workbench", hint="K"),
    obj("w_note", "inspect_clean", "workroom", 60, 400, 80, 50, 0, 0, inspect="w_note", hint="DECOY"),
    obj("w_to_c", "door", "workroom", 0, 700, 60, 160, target="corridor:c_from_w"),
    obj("w_from_c", "spawn", "workroom", 100, 900),
    obj("w_to_s", "door", "workroom", 740, 1000, 60, 160, target="storage:s_from_w"),
    obj("w_from_s", "spawn", "workroom", 680, 1080),
    # storage
    obj("s_wall_back", "wall", "storage", 0, 0, 800, 300, 1, 1),
    obj("s_boxes", "hide", "storage", 300, 600, 160, 120, 1, 1, "fg_storage_boxes.png", 290, 380),
    obj("s_calendar", "inspect_dust", "storage", 60, 320, 90, 40, 0, 0, inspect="s_calendar", hint="M"),
    obj("s_toolbox", "inspect_clean", "storage", 600, 340, 120, 70, 1, 0, inspect="s_toolbox", hint="DECOY"),
    obj("s_to_w", "door", "storage", 0, 1000, 60, 160, target="workroom:w_from_s"),
    obj("s_from_w", "spawn", "storage", 120, 1080),
    obj("s_keypad", "keypad_door", "storage", 340, 300, 120, 40, 1, 1, target="vault:v_from_s"),
    obj("s_from_v", "spawn", "storage", 400, 400),
    # vault
    obj("v_wall_back", "wall", "vault", 0, 0, 800, 300, 1, 1),
    obj("safe_main", "safe_main", "vault", 300, 320, 200, 120, 1, 0),
    obj("v_pillar", "hide", "vault", 600, 700, 80, 80, 1, 1, "fg_vault_pillar.png", 590, 420),
    obj("v_shelf", "inspect_clean", "vault", 80, 500, 140, 60, 1, 0, inspect="v_shelf", hint="DECOY"),
    obj("v_keypad", "keypad_door", "vault", 340, 1240, 120, 40, 1, 1, target="storage:s_from_v"),
    obj("v_from_s", "spawn", "vault", 400, 1180),
]

# 카메라 B 방: 잘라 낸 전경(fg)을 쓰지 않음 (§3.2)
OBJECT_ROWS = [dict(r, fg="", fg_x="", fg_y="") for r in LEGACY_ROWS]

INSPECT_ROWS = [
    ["c_photo", 300, 640, 260, 90, -4, "print"],
    ["workbench", 300, 640, 260, 90, -4, "scratch"],
    ["w_note", 200, 500, 300, 120, 0, "pencil"],
    ["s_calendar", 250, 300, 300, 200, 2, "pencil"],
    ["s_toolbox", 100, 900, 400, 100, 0, "chalk"],
    ["v_shelf", 220, 700, 360, 90, 0, "print"],
]

FULL = (800, 1280)
ROOM_B = (240, 300)                  # 예시의 카메라 B 방 그림 크기 (실제는 약 1300×1420, 검사가 빠르게 작게)
FLOOR_B = (128, 209, 225)            # 카메라 B 에서 평평한 바닥 노멀 (§3.7)
DEPTH_FILL = (10, 20, 0)             # 깊이 값 (R 위, G 아래, B = 0)
COMMON_IMAGES = {   # 이름: (너비, 높이, 투명[, 채울 값])
    "safe_small_bg.png": (1200, 1920, False),      # 닫힌 금고 그림은 화면 × 1.5 (§3.1)
    "safe_main_bg.png": (1200, 1920, False),
    "safe_dial_knob.png": (640, 640, True),
    "spr_player.png": (960, 768, True),
    "spr_guard.png": (960, 768, True),
    "fx_smudge.png": (128, 128, True),
    "ui_icon_inspect.png": (64, 64, True),
}
for _i in INSPECT_ROWS:
    COMMON_IMAGES["obj_%s.png" % _i[0]] = FULL + (False,)
for _o in LEGACY_ROWS:
    if _o["kind"] == "inspect_dust":
        COMMON_IMAGES["obj_%s_dust.png" % _o["inspect"]] = FULL + (True,)
IMAGES = dict(COMMON_IMAGES)
for _r in ROOMS_ROWS:
    IMAGES[_r[1]] = ROOM_B + (False,)
    IMAGES[_r[1][:-4] + "_n.png"] = ROOM_B + (False, FLOOR_B)
    IMAGES[_r[1][:-4] + "_z.png"] = ROOM_B + (False, DEPTH_FILL)
LEGACY_IMAGES = dict(COMMON_IMAGES, **{
    "fg_corridor_crate.png": (160, 220, True),
    "fg_workroom_pillar.png": (100, 380, True),
    "fg_storage_boxes.png": (180, 340, True),
    "fg_vault_pillar.png": (100, 380, True),
})
for _r in ROOMS_ROWS:
    LEGACY_IMAGES[_r[1]] = FULL + (False,)
CAMERA_ROWS = [[r[0], ROOM_B[0], ROOM_B[1], 30, 280, -3, 9] for r in ROOMS_ROWS]
LENS_ROWS = [[k, f, 90 + f, 100] for k in ("player", "guard") for f in range(4)]


def write_png(path, w, h, alpha, depth=8, color=None, fill=None):
    """단색 PNG. fill 이 없으면 모두 0 (헤더 검사용), 있으면 픽셀마다 그 값 (예: (128, 201, 232))."""
    color = color if color is not None else (6 if alpha else 2)
    ch = {2: 3, 6: 4, 0: 1, 3: 1}[color]
    if fill is not None:
        row = b"\x00" + bytes(fill) * w
    else:
        row = b"\x00" + b"\x00" * (w * ch * depth // 8)
    raw = zlib.compress(row * h, 9)

    def chunk(t, data):
        return struct.pack(">I", len(data)) + t + data + struct.pack(">I", zlib.crc32(t + data) & 0xffffffff)

    with open(path, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n")
        f.write(chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, depth, color, 0, 0, 0)))
        if color == 3:
            f.write(chunk(b"PLTE", b"\x00\x00\x00"))
        f.write(chunk(b"IDAT", raw))
        f.write(chunk(b"IEND", b""))


def write_csv(path, header, rows):
    import csv
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", newline="", encoding="utf-8") as f:
        wr = csv.writer(f, lineterminator="\n")
        wr.writerow(header)
        for r in rows:
            wr.writerow([r[k] for k in header] if isinstance(r, dict) else r)


def write_example(art, objects=None, images=None, rooms=None, inspect=None, with_render=True, legacy=False,
                  camera=None, lens=None):
    write_csv(os.path.join(art, "map", "rooms.csv"), check_assets.ROOMS_HEADER,
              ROOMS_ROWS if rooms is None else rooms)
    default_rows = LEGACY_ROWS if legacy else OBJECT_ROWS
    write_csv(os.path.join(art, "map", "objects.csv"), H, default_rows if objects is None else objects)
    if not legacy:
        write_csv(os.path.join(art, "map", "camera.csv"), check_assets.CAMERA_HEADER,
                  CAMERA_ROWS if camera is None else camera)
        with open(os.path.join(art, "CREDITS.md"), "w", encoding="utf-8") as f:
            f.write("# credits\n")
    if lens is not False:
        write_csv(os.path.join(art, "map", "lens.csv"), check_assets.LENS_HEADER, LENS_ROWS if lens is None else lens)
    if inspect is not False:
        write_csv(os.path.join(art, "inspect", "inspect.csv"), check_assets.INSPECT_HEADER,
                  INSPECT_ROWS if inspect is None else inspect)
    if with_render:
        os.makedirs(os.path.join(art, "render"), exist_ok=True)
        default_images = LEGACY_IMAGES if legacy else IMAGES
        for name, spec in (default_images if images is None else images).items():
            write_png(os.path.join(art, "render", name), spec[0], spec[1], spec[2],
                      fill=spec[3] if len(spec) > 3 else None)


def edited(rows, oid, **changes):
    out = copy.deepcopy(rows)
    for r in out:
        if r["id"] == oid:
            r.update({k: str(v) for k, v in changes.items()})
    return out


def without(rows, *ids):
    return [r for r in copy.deepcopy(rows) if r["id"] not in ids]


class CheckAssetsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.art = os.path.join(self.tmp.name, "art")

    def tearDown(self):
        self.tmp.cleanup()

    def run_check(self, strict=False):
        return check_assets.run(self.art, strict)

    def assertFails(self, needle, strict=False):
        rep = self.run_check(strict)
        msgs = ["%s: %s" % e for e in rep.errors]
        self.assertTrue(any(needle in m for m in msgs),
                        "오류에 '%s' 이 없음. 실제 오류: %s" % (needle, msgs))

    # ---- 통과해야 하는 것
    def test_no_art_folder(self):
        self.assertEqual(self.run_check().errors, [])

    def test_empty_art_folder(self):
        for d in ("render", "map", "inspect", "blender", "fonts"):
            os.makedirs(os.path.join(self.art, d))
        rep = self.run_check(strict=True)
        self.assertEqual(rep.errors, [])
        self.assertEqual(rep.warnings, [])
        self.assertEqual(rep.pending, [])

    def test_example_passes_strict(self):
        write_example(self.art)
        rep = self.run_check(strict=True)
        self.assertEqual(rep.errors, [])
        self.assertEqual(rep.warnings, [])

    def test_blockout_without_images_warns_only(self):
        write_example(self.art, inspect=False, with_render=False)
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        self.assertTrue(rep.pending)
        self.assertTrue(self.run_check(strict=True).errors)

    # ---- 그림
    def test_wrong_size(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "safe_small_bg.png"), 800, 1280, False)
        self.assertFails("크기 800×1280 (기대 1200×1920)")

    def test_intro_shots_pass(self):
        write_example(self.art)
        for n in ["ui_intro_%d.png" % i for i in range(1, 7)] + ["ui_title_bg.png"]:
            write_png(os.path.join(self.art, "render", n), 1080, 1728, False)
        rep = self.run_check(True)
        self.assertEqual(rep.errors, [])

    def test_intro_not_counted_in_fullscreen(self):
        write_example(self.art)
        before = " ".join(map(str, self.run_check().infos))
        for i in range(1, 7):
            write_png(os.path.join(self.art, "render", "ui_intro_%d.png" % i), 1080, 1728, False)
        after = " ".join(map(str, self.run_check().infos))
        full = lambda t: re.search(r"전체화면 (\d+)장", t).group(1)
        self.assertEqual(full(before), full(after))
        self.assertIn("인트로 샷 6장", after)

    def test_intro_wrong_size(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "ui_intro_3.png"), 800, 1280, False)
        self.assertFails("크기 800×1280 (기대 1080×1728)")

    def test_title_bg_is_intro_size(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "ui_title_bg.png"), 800, 1280, False)
        self.assertFails("크기 800×1280 (기대 1080×1728)")

    def test_rgba_where_rgb_expected(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "bg_room_vault.png"), ROOM_B[0], ROOM_B[1], True)
        self.assertFails("투명이 필요 없는 그림인데 RGBA")

    def test_rgb_where_alpha_expected(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "safe_dial_knob.png"), 640, 640, False)
        self.assertFails("투명이 필요한 그림인데 RGB")

    def test_palette_and_16bit(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "fx_smudge.png"), 128, 128, True, color=3)
        write_png(os.path.join(self.art, "render", "ui_icon_inspect.png"), 64, 64, True, depth=16)
        self.assertFails("색 형식 팔레트")
        self.assertFails("비트 깊이 16")

    def test_bad_file_name(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "Safe-Small.png"), 800, 1280, False)
        self.assertFails("소문자·숫자·밑줄만")

    def test_unknown_prefix_and_subfolder(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "img_test.png"), 64, 64, True)
        os.makedirs(os.path.join(self.art, "render", "old"))
        self.assertFails("접두어가 계약에 없음")
        self.assertFails("하위 폴더")

    def test_dust_without_clean(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "obj_ghost_dust.png"), 800, 1280, True)
        self.assertFails("먼지 레이어만 있고 obj_ghost.png 이 없음")

    def test_clean_object_with_dust(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "obj_w_note_dust.png"), 800, 1280, True)
        self.assertFails("깨끗한 물건인데 먼지 레이어")

    def test_blend_backup(self):
        write_example(self.art)
        os.makedirs(os.path.join(self.art, "blender"))
        open(os.path.join(self.art, "blender", "safe.blend1"), "wb").close()
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        self.assertTrue(any("자동 백업" in m for _, m in rep.warnings))

    def test_font_without_license(self):
        os.makedirs(os.path.join(self.art, "fonts"))
        open(os.path.join(self.art, "fonts", "NotoSansKR.otf"), "wb").close()
        self.assertFails("라이선스 파일")

    # ---- 좌표표
    def test_wrong_header(self):
        write_example(self.art)
        rows = [{k: r[k] for k in H} for r in OBJECT_ROWS]
        path = os.path.join(self.art, "map", "objects.csv")
        with open(path, "w", encoding="utf-8") as f:
            f.write("id,kind,room,x,y,w,h\n")
        self.assertFails("열 이름이 계약과 다름")
        del rows

    def test_unknown_kind(self):
        write_example(self.art, objects=edited(OBJECT_ROWS, "c_crate", kind="hid"))
        self.assertFails("kind 'hid' 는 계약에 없음")

    def test_out_of_screen(self):
        write_example(self.art, objects=edited(OBJECT_ROWS, "s_toolbox", x=760))
        self.assertFails("방 그림 800×1280 밖으로")

    def test_door_target_missing_spawn(self):
        write_example(self.art, objects=edited(OBJECT_ROWS, "c_to_work", target="workroom:nowhere"))
        self.assertFails("target 도착점 'nowhere' 이 spawn 으로 없음")

    def test_one_way_door(self):
        write_example(self.art, objects=without(OBJECT_ROWS, "w_to_c"))
        self.assertFails("돌아오는 문이 없음")

    def test_spawn_on_door(self):
        write_example(self.art, objects=edited(OBJECT_ROWS, "c_from_w", x=750))
        self.assertFails("도착점이 'c_to_work' 위에 있음")

    def test_patrol_line_blocked(self):
        rows = copy.deepcopy(OBJECT_ROWS) + [obj("c_bench", "block", "corridor", 380, 620, 60, 60, 1, 0)]
        write_example(self.art, objects=rows)
        self.assertFails("순찰 1→2 직선이 'c_bench' 에 막힘")

    def test_room_without_hide(self):
        write_example(self.art, objects=without(OBJECT_ROWS, "s_boxes"))
        self.assertFails("방 storage 에 hide 가 없음")

    def test_legacy_example_passes(self):
        """예전(55° 카메라) 상태: 오류 없음. camera.csv 가 없어 대기만."""
        write_example(self.art, legacy=True)
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        self.assertEqual(rep.warnings, [])
        self.assertTrue(any("camera.csv 가 아직 없음" in m for _, m in rep.pending))

    def test_hide_without_fg(self):
        write_example(self.art, legacy=True, objects=edited(LEGACY_ROWS, "v_pillar", fg="", fg_x="", fg_y=""),
                      images={k: v for k, v in LEGACY_IMAGES.items() if k != "fg_vault_pillar.png"})
        self.assertFails("hide 는 fg")

    def test_fg_outside_screen(self):
        write_example(self.art, legacy=True, objects=edited(LEGACY_ROWS, "c_crate", fg_x=700))
        self.assertFails("전경 그림 160×220 를 (700,300)에 두면 화면 밖으로")

    def test_fg_rendered_but_no_position(self):
        write_example(self.art, legacy=True, objects=edited(LEGACY_ROWS, "c_crate", fg_x="", fg_y=""))
        self.assertFails("fg_x, fg_y 가 비어 있음")

    def test_k_hint_in_keypad_room(self):
        write_example(self.art, objects=edited(OBJECT_ROWS, "workbench", room="storage"))
        self.assertFails("K 힌트는 키패드 문과 다른 방")

    def test_s1_only_next_to_small_safe(self):
        write_example(self.art, objects=edited(OBJECT_ROWS, "c_photo", room="workroom"))
        self.assertFails("S1 힌트가 모두 작은 금고와 같은 방")

    def test_missing_player_start(self):
        write_example(self.art, objects=without(OBJECT_ROWS, "player_start"))
        self.assertFails("spawn 'player_start' 이 없음")

    def test_inspect_csv_missing_id(self):
        write_example(self.art, inspect=[r for r in INSPECT_ROWS if r[0] != "v_shelf"])
        self.assertFails("inspect.csv 에 'v_shelf' 이 없음")

    def test_inspect_bad_style(self):
        write_example(self.art, inspect=[r if r[0] != "w_note" else r[:6] + ["crayon"] for r in INSPECT_ROWS])
        self.assertFails("style 'crayon'")

    def test_inspect_lcd_style(self):
        """무전기 표시창 style lcd (이슈 #33) 는 통과."""
        write_example(self.art, inspect=[r if r[0] != "w_note" else r[:6] + ["lcd"] for r in INSPECT_ROWS])
        self.assertEqual(self.run_check().errors, [])

    def test_rooms_wrong_bg(self):
        rooms = [r if r[0] != "vault" else ["vault", "bg_vault.png", "안쪽 방"] for r in ROOMS_ROWS]
        write_example(self.art, rooms=rooms)
        self.assertFails("bg 는 'bg_room_vault.png'")

    # ---- 노멀맵 (§3.7): 예전 상태(fg 노멀맵이 있는)로 시험
    FLOOR = (128, 201, 232)          # 55° 카메라에서 평평한 바닥

    def write_normals(self, credits=True, fill=FLOOR, fg_alpha=255, n_alpha=255):
        write_example(self.art, legacy=True)
        r = os.path.join(self.art, "render")
        for room in ("corridor", "workroom", "storage", "vault"):
            write_png(os.path.join(r, "bg_room_%s_n.png" % room), 800, 1280, False, fill=fill)
        write_png(os.path.join(r, "fg_corridor_crate.png"), 160, 220, True, fill=(90, 60, 40, fg_alpha))
        write_png(os.path.join(r, "fg_corridor_crate_n.png"), 160, 220, True, fill=tuple(fill) + (n_alpha,))
        if credits:
            with open(os.path.join(self.art, "CREDITS.md"), "w", encoding="utf-8") as f:
                f.write("# credits\n")

    def test_normal_maps_pass(self):
        """방 4장 + fg 노멀맵: 통과하고, 노멀맵은 전체화면 25장 상한에 세지 않음."""
        self.write_normals()
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        self.assertEqual(rep.warnings, [])

    def test_normal_without_base(self):
        self.write_normals()
        write_png(os.path.join(self.art, "render", "fg_vault_desk_n.png"), 50, 50, True, fill=self.FLOOR + (255,))
        self.assertFails("짝이 되는 그림 fg_vault_desk.png 이 없음")

    def test_normal_wrong_size(self):
        self.write_normals()
        write_png(os.path.join(self.art, "render", "fg_corridor_crate_n.png"), 160, 221, True,
                  fill=self.FLOOR + (255,))
        self.assertFails("fg_corridor_crate.png(160×220)와 다름")

    def test_normal_alpha_differs(self):
        self.write_normals(n_alpha=128)
        self.assertFails("알파가 fg_corridor_crate.png 과 다름")

    def test_normal_flipped_z(self):
        """Vector Transform(World→Camera)을 그대로 쓰면 바닥이 (128, 201, 23)."""
        self.write_normals(fill=(128, 201, 23))
        self.assertFails("Z 가 뒤집힘")

    def test_normal_color_managed(self):
        """색 관리(sRGB 변환)를 거친 값은 벡터 길이가 1 에서 멀어짐."""
        self.write_normals(fill=(188, 228, 242))
        self.assertFails("디코드한 벡터 평균 길이")

    def test_normal_needs_credits(self):
        self.write_normals(credits=False)
        self.assertFails("CREDITS.md 이 없음")


    # ---- 카메라 B (§3.2, §3.8, §4.4, §3.3 렌즈 자리)
    def test_camera_b_room_wrong_size(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "bg_room_corridor.png"), 800, 1280, False)
        self.assertFails("크기 800×1280 (기대 240×300)")

    def test_camera_b_normal_size_follows_camera(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "bg_room_vault_n.png"), 800, 1280, False, fill=FLOOR_B)
        self.assertFails("bg_room_vault_n.png: 크기 800×1280 (기대 240×300)")

    def test_depth_bad_blue(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "bg_room_storage_z.png"), ROOM_B[0], ROOM_B[1], False,
                  fill=(10, 20, 7))
        self.assertFails("B 가 0(깊이 값) 도 255(빈 곳) 도 아닌 픽셀")

    def test_depth_bad_empty(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "bg_room_storage_z.png"), ROOM_B[0], ROOM_B[1], False,
                  fill=(10, 20, 255))
        self.assertFails("빈 곳(B = 255)인데 (255, 255, 255) 가 아닌 픽셀")

    def test_depth_missing_is_pending(self):
        write_example(self.art, images={k: v for k, v in IMAGES.items() if k != "bg_room_vault_z.png"})
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        self.assertTrue(any("bg_room_vault_z.png 이 아직 없음" in m for _, m in rep.pending))
        self.assertFails("bg_room_vault_z.png 이 아직 없음", strict=True)

    def test_depth_for_room_without_camera(self):
        write_example(self.art, legacy=True)
        write_png(os.path.join(self.art, "render", "bg_room_vault_z.png"), 800, 1280, False, fill=DEPTH_FILL)
        self.assertFails("camera.csv 에 없는 방의 깊이 그림")

    def test_camera_csv_missing_room(self):
        """7a: 복도만 카메라 B. 나머지 방은 예전 그림 그대로 대기 (strict 에서는 오류)."""
        images = dict(LEGACY_IMAGES)
        for k in [k for k in images if k.startswith("fg_corridor_")]:
            del images[k]
        for k in [k for k in IMAGES if k.startswith("bg_room_corridor")]:
            images[k] = IMAGES[k]
        rows = [dict(r, fg="", fg_x="", fg_y="") if r["room"] == "corridor" else r for r in LEGACY_ROWS]
        write_example(self.art, objects=rows, images=images, camera=CAMERA_ROWS[:1])
        with open(os.path.join(self.art, "CREDITS.md"), "w", encoding="utf-8") as f:
            f.write("# credits\n")
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        self.assertEqual(rep.warnings, [])
        self.assertTrue(any("camera.csv 에 방 'vault' 이 아직 없음" in m for _, m in rep.pending))
        self.assertFails("camera.csv 에 방 'workroom' 이 아직 없음", strict=True)

    def test_camera_bad_values(self):
        write_example(self.art, camera=[r if r[0] != "vault" else ["vault", 240, 300, 30, 280, 9, -3]
                                        for r in CAMERA_ROWS])
        self.assertFails("zmin(9) 이 zmax(-3) 보다 작아야 함")
        write_example(self.art, camera=[r if r[0] != "vault" else ["vault", 3000, 300, 30, 280, -3, 9]
                                        for r in CAMERA_ROWS])
        self.assertFails("width, height 는 1~2048")

    def test_fg_left_in_camera_b_room(self):
        write_example(self.art, objects=LEGACY_ROWS)
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        self.assertTrue(any("카메라 B 방(camera.csv)인데 fg 가 남아 있음" in m for _, m in rep.warnings))

    def test_old_fg_image_in_camera_b_room(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "fg_corridor_crate.png"), 160, 220, True)
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        self.assertTrue(any("카메라 B 방의 예전 전경 그림" in m for _, m in rep.warnings))

    def test_old_sprite_size(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "spr_guard.png"), 640, 512, True)
        self.assertFails("크기 640×512 (기대 960×768)")

    # ---- 밤 분위기 층 bg_room_<방>_a.png (12/06 ingame spec §2: 방마다 선택)
    AMBIENT = (20, 30, 40)               # 어두운 청록: 밝기 약 11%

    def write_ambient(self, rooms=("corridor", "workroom", "storage", "vault"), size=ROOM_B, alpha=False, fill=None):
        for room in rooms:
            write_png(os.path.join(self.art, "render", "bg_room_%s_a.png" % room), size[0], size[1], alpha,
                      fill=(self.AMBIENT if fill is None else fill) + ((255,) if alpha else ()))

    def test_ambient_passes(self):
        write_example(self.art)
        self.write_ambient()
        rep = self.run_check(strict=True)
        self.assertEqual(rep.errors, [])
        self.assertEqual(rep.warnings, [])
        self.assertTrue(any("밤 분위기 층 4장" in m for m in rep.infos))

    def test_ambient_is_optional_per_room(self):
        """없는 방이 있어도 대기·오류가 아님 (strict 에서도)."""
        write_example(self.art)
        self.write_ambient(rooms=("corridor",))
        rep = self.run_check(strict=True)
        self.assertEqual(rep.errors, [])
        self.assertEqual(rep.warnings, [])
        self.assertEqual(rep.pending, [])

    def test_ambient_not_counted_in_fullscreen(self):
        """예전 800×1280 방 그림이어도 _a 는 전체화면 25장에 세지 않음 (_n, _z 와 같음)."""
        write_example(self.art, legacy=True)
        before = " ".join(map(str, self.run_check().infos))
        self.write_ambient(size=(800, 1280))
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        after = " ".join(map(str, rep.infos))
        full = lambda t: re.search(r"전체화면 (\d+)장", t).group(1)
        self.assertEqual(full(before), full(after))

    def test_ambient_wrong_size(self):
        write_example(self.art)
        self.write_ambient(rooms=("vault",), size=(800, 1280))
        self.assertFails("bg_room_vault_a.png: 크기 800×1280 (기대 240×300)")

    def test_ambient_rgba(self):
        write_example(self.art)
        self.write_ambient(rooms=("vault",), alpha=True)
        self.assertFails("bg_room_vault_a.png: 투명이 필요 없는 그림인데 RGBA")

    def test_ambient_without_base(self):
        write_example(self.art, images={k: v for k, v in IMAGES.items() if k != "bg_room_vault.png"})
        self.write_ambient(rooms=("vault",))
        self.assertFails("짝이 되는 그림 bg_room_vault.png 이 없음")

    def test_ambient_too_bright_or_dark_warns(self):
        write_example(self.art)
        self.write_ambient(rooms=("storage",), fill=(90, 100, 110))
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        self.assertTrue(any("너무 밝음" in m for _, m in rep.warnings), rep.warnings)
        self.write_ambient(rooms=("storage",), fill=(2, 3, 4))
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        self.assertTrue(any("너무 어두움" in m for _, m in rep.warnings), rep.warnings)

    def test_ambient_outside_room_must_be_black(self):
        """깊이 그림의 빈 곳(방 밖)에 빛이 있으면: 다른 카메라로 렌더했거나 방 밖을 안 지운 것."""
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "bg_room_storage_z.png"), ROOM_B[0], ROOM_B[1], False,
                  fill=(255, 255, 255))
        self.write_ambient(rooms=("storage",))
        self.assertFails("방 밖(깊이 그림의 빈 곳)인데 검정이 아닌 픽셀")

    def test_lens_missing_facing(self):
        write_example(self.art, lens=LENS_ROWS[:-1])
        self.assertFails("guard 방향 3 의 렌즈 자리가 없음")

    def test_lens_outside_cell(self):
        write_example(self.art, lens=[r if r[:2] != ["player", 0] else ["player", 0, 200, 100] for r in LENS_ROWS])
        self.assertFails("칸(192×192) 안의 픽셀")

    def test_lens_missing_file_is_pending(self):
        write_example(self.art, lens=False)
        rep = self.run_check()
        self.assertEqual(rep.errors, [])
        self.assertTrue(any("lens.csv 가 아직 없음" in m for _, m in rep.pending))


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--write-example":
        write_example(os.path.abspath(sys.argv[2]))
        print("예시 art 폴더를 만들었습니다: %s" % sys.argv[2])
        sys.exit(0)
    unittest.main()
