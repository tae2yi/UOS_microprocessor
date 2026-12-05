#!/usr/bin/env python3
"""check_assets.py 시험. 표준 라이브러리만 씁니다.

    python3 tools/test_check_assets.py -v

예시 art 폴더(방 4개 블록아웃 + 계약 규격대로의 빈 그림)를 임시 폴더에 만들어
통과하는지 보고, 한 군데씩 일부러 틀리게 바꿔 실패하는지 봅니다.
예시만 따로 만들어 보려면:  python3 tools/test_check_assets.py --write-example 폴더
"""

import copy
import os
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


OBJECT_ROWS = [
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

INSPECT_ROWS = [
    ["c_photo", 300, 640, 260, 90, -4, "print"],
    ["workbench", 300, 640, 260, 90, -4, "scratch"],
    ["w_note", 200, 500, 300, 120, 0, "pencil"],
    ["s_calendar", 250, 300, 300, 200, 2, "pencil"],
    ["s_toolbox", 100, 900, 400, 100, 0, "chalk"],
    ["v_shelf", 220, 700, 360, 90, 0, "print"],
]

FULL = (800, 1280)
IMAGES = {   # 이름: (너비, 높이, 투명)
    "safe_small_bg.png": FULL + (False,),
    "safe_main_bg.png": FULL + (False,),
    "safe_dial_knob.png": (512, 512, True),
    "spr_player.png": (640, 512, True),
    "spr_guard.png": (640, 512, True),
    "fg_corridor_crate.png": (160, 220, True),
    "fg_workroom_pillar.png": (100, 380, True),
    "fg_storage_boxes.png": (180, 340, True),
    "fg_vault_pillar.png": (100, 380, True),
    "fx_smudge.png": (128, 128, True),
    "ui_icon_inspect.png": (64, 64, True),
}
for _r in ROOMS_ROWS:
    IMAGES[_r[1]] = FULL + (False,)
for _i in INSPECT_ROWS:
    IMAGES["obj_%s.png" % _i[0]] = FULL + (False,)
for _o in OBJECT_ROWS:
    if _o["kind"] == "inspect_dust":
        IMAGES["obj_%s_dust.png" % _o["inspect"]] = FULL + (True,)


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


def write_example(art, objects=None, images=None, rooms=None, inspect=None, with_render=True):
    write_csv(os.path.join(art, "map", "rooms.csv"), check_assets.ROOMS_HEADER,
              ROOMS_ROWS if rooms is None else rooms)
    write_csv(os.path.join(art, "map", "objects.csv"), H, OBJECT_ROWS if objects is None else objects)
    if inspect is not False:
        write_csv(os.path.join(art, "inspect", "inspect.csv"), check_assets.INSPECT_HEADER,
                  INSPECT_ROWS if inspect is None else inspect)
    if with_render:
        os.makedirs(os.path.join(art, "render"), exist_ok=True)
        for name, (w, h, a) in (IMAGES if images is None else images).items():
            write_png(os.path.join(art, "render", name), w, h, a)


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
        write_png(os.path.join(self.art, "render", "safe_small_bg.png"), 801, 1280, False)
        self.assertFails("크기 801×1280 (기대 800×1280)")

    def test_rgba_where_rgb_expected(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "bg_room_vault.png"), 800, 1280, True)
        self.assertFails("투명이 필요 없는 그림인데 RGBA")

    def test_rgb_where_alpha_expected(self):
        write_example(self.art)
        write_png(os.path.join(self.art, "render", "safe_dial_knob.png"), 512, 512, False)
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
        write_example(self.art, objects=without(OBJECT_ROWS, "s_boxes"),
                      images={k: v for k, v in IMAGES.items() if k != "fg_storage_boxes.png"})
        self.assertFails("방 storage 에 hide 가 없음")

    def test_hide_without_fg(self):
        write_example(self.art, objects=edited(OBJECT_ROWS, "v_pillar", fg="", fg_x="", fg_y=""),
                      images={k: v for k, v in IMAGES.items() if k != "fg_vault_pillar.png"})
        self.assertFails("hide 는 fg")

    def test_fg_outside_screen(self):
        write_example(self.art, objects=edited(OBJECT_ROWS, "c_crate", fg_x=700))
        self.assertFails("전경 그림 160×220 를 (700,300)에 두면 화면 밖으로")

    def test_fg_rendered_but_no_position(self):
        write_example(self.art, objects=edited(OBJECT_ROWS, "c_crate", fg_x="", fg_y=""))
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

    # ---- 노멀맵 (§3.7)
    FLOOR = (128, 201, 232)          # 55° 카메라에서 평평한 바닥

    def write_normals(self, credits=True, fill=FLOOR, fg_alpha=255, n_alpha=255):
        write_example(self.art)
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
        rep = self.run_check(strict=True)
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


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--write-example":
        write_example(os.path.abspath(sys.argv[2]))
        print("예시 art 폴더를 만들었습니다: %s" % sys.argv[2])
        sys.exit(0)
    unittest.main()
