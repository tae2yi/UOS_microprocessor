#!/usr/bin/env python3
"""사일런트 다이얼 에셋 검사기.

docs/interface-contract.md 의 규칙(§1 파일 이름, §2 공통 규격, §3 그림 목록,
§4 좌표표, §6 검사 항목)을 검사합니다. 표준 라이브러리만 씁니다 (Python 3.8+).

    python3 tools/check_assets.py            # 저장소의 art/ 검사
    python3 tools/check_assets.py --strict   # 표에서 가리키는 그림이 없으면 오류로
    python3 tools/check_assets.py --art 경로  # 다른 art 폴더 검사 (시험용)

오류가 하나라도 있으면 종료 코드 1, 없으면 0 입니다.
아직 렌더하지 않은 그림(표에는 있지만 파일이 없음)은 기본으로 경고이고, --strict 에서 오류입니다.
"""

import argparse
import csv
import math
import os
import re
import struct
import sys
import zlib

# ---------------------------------------------------------------- 계약 값

SCREEN_W, SCREEN_H = 800, 1280          # §2 화면
MAX_TEX = 1024                          # 전체화면이 아닌 그림의 한 변 최대 (work-split §5.2)
FULLSCREEN_TARGET = 25                  # §5 전체화면 그림 25장까지 (12/05 계약 변경)
ROOM_MAX = 2048                         # §3.2 카메라 B 방 그림의 한 변 최대
SPRITE_CELL = 192                       # §3.3 칸 크기 (12/05 카메라 B, 예전 128)
SPRITE_SHEET = (5 * SPRITE_CELL, 4 * SPRITE_CELL)   # 960×768
GITHUB_HARD_MB, GITHUB_WARN_MB = 100, 50

ROOMS = ["corridor", "workroom", "storage", "vault"]   # §3.2
ROOMS_HEADER = ["id", "bg", "name_ko"]
OBJECTS_HEADER = ["id", "kind", "room", "x", "y", "w", "h", "blocks_move", "blocks_sight",
                  "fg", "fg_x", "fg_y", "inspect", "hint", "order", "target", "note"]
INSPECT_HEADER = ["id", "hint_x", "hint_y", "hint_w", "hint_h", "rotate_deg", "style"]
CAMERA_HEADER = ["room", "width", "height", "u0", "v0", "zmin", "zmax"]   # §4.4 카메라 B 방마다
LENS_HEADER = ["sprite", "facing", "x", "y"]                              # §3.3 손전등 렌즈 자리
SPRITES = ["player", "guard"]
FACINGS = 4                                                               # §3.3 행 0~3

KINDS = {"wall", "block", "hide", "inspect_dust", "inspect_clean", "safe_small", "safe_main",
         "keypad_door", "door", "spawn", "patrol", "exit"}
POINT_KINDS = {"spawn", "patrol"}                       # w, h 를 비워도 되는 종류
INSPECT_KINDS = {"inspect_dust", "inspect_clean"}
DOOR_KINDS = {"door", "keypad_door"}
FG_KINDS = {"block", "hide", "inspect_dust", "inspect_clean", "safe_small", "safe_main", "keypad_door"}
HINTS = {"S1", "M", "K", "PATROL", "DECOY"}
STYLES = {"scratch", "pencil", "chalk", "print", "lcd"}   # lcd: 무전기·기계 표시창 (이슈 #33)
ICONS = {"inspect", "safe", "keypad", "stetho", "alert", "question", "exit"}
PREFIXES = ("bg_", "fg_", "spr_", "safe_", "obj_", "ui_", "fx_")
FONT_EXT = (".ttf", ".otf", ".ttc")

NAME_RE = re.compile(r"^[a-z0-9_]+\.png$")
ID_RE = re.compile(r"^[a-z0-9_]+$")
NORMAL_RE = re.compile(r"^(bg_room_[a-z0-9]+|fg_[a-z0-9]+_[a-z0-9_]+|spr_(player|guard))_n\.png$")
DEPTH_RE = re.compile(r"^bg_room_([a-z0-9]+)_z\.png$")            # §3.8 깊이
AMBIENT_RE = re.compile(r"^bg_room_([a-z0-9]+)_a\.png$")          # 밤 분위기 층 (12/06 ingame spec §2). 방마다 있어도 없어도 됨
AMBIENT_LUM_MIN, AMBIENT_LUM_MAX = 0.015, 0.25     # 방 안 평균 밝기(sRGB 값)가 이 밖이면 경고: 너무 어둡거나 밝음
AMBIENT_OUTSIDE_MAX = 8                 # 방 밖(깊이 그림의 빈 곳)은 검정: 채널 값이 이보다 크면 오류
NORMAL_LEN_TOL = 0.1                    # §6 노멀맵: 디코드한 벡터 평균 길이가 1 ± 이 값
CREDITS = "CREDITS.md"                  # §2 에셋 출처 (art/CREDITS.md)

FULL = (SCREEN_W, SCREEN_H)
SAFE_BG = (1200, 1920)                 # §3.1 닫힌 금고 그림 (화면 × 1.5)
INTRO = (1080, 1728)                    # 이슈 #62 인트로 컷·타이틀 배경 (자막 자리 y>1300)
# (이름 정규식, 정확한 크기 또는 None, 최대 크기 또는 None, 투명 필요 여부)  — 위에서부터 처음 맞는 것
IMAGE_RULES = [
    # §3.7 노멀맵·§3.8 깊이: 짝이 되는 그림과 같은 크기·같은 투명 (fg_ 규칙보다 먼저).
    # bg_room_* 의 크기는 camera.csv 에 있는 방(카메라 B)이면 그 width, height (check_render)
    (r"bg_room_(?P<room>[a-z0-9]+)_n", FULL, None, False),
    (r"bg_room_(?P<room>[a-z0-9]+)_z", FULL, None, False),
    (r"bg_room_(?P<room>[a-z0-9]+)_a", FULL, None, False),        # 밤 분위기 층: 방 그림과 같은 크기, RGB
    (r"fg_(?P<room>[a-z0-9]+)_[a-z0-9_]+_n", None, FULL, True),
    (r"spr_(player|guard)_n", SPRITE_SHEET, None, True),
    # 닫힌 금고 그림은 화면보다 크게(×1.5): 앱이 확대해서 800×1280 창으로 봄 (12/06). 다이얼 중심 (600, 930)
    (r"safe_(small|main)_bg", SAFE_BG, None, False),
    (r"safe_(small|main)_open", FULL, None, False),
    (r"safe_dial_knob", (640, 640), None, True),
    (r"bg_room_(?P<room>[a-z0-9]+)", FULL, None, False),
    (r"bg_keypad", FULL, None, False),
    (r"fg_(?P<room>[a-z0-9]+)_[a-z0-9_]+", None, FULL, True),
    (r"spr_(player|guard)", SPRITE_SHEET, None, True),
    (r"obj_(?P<obj>[a-z0-9_]+)_dust", FULL, None, True),
    (r"obj_(?P<obj>[a-z0-9_]+)", FULL, None, False),
    (r"fx_smudge", (128, 128), None, True),
    (r"fx_[a-z0-9_]+", None, (MAX_TEX, MAX_TEX), True),
    (r"ui_intro_[1-8]", INTRO, None, False),
    (r"ui_end_[1-5]", INTRO, None, False),                  # 엔딩 컷 (12/08): 엔딩 영상을 못 틀 때 대신 쓰는 정지 그림
    (r"ui_title_bg", INTRO, None, False),
    (r"ui_letter_bg", FULL, None, False),
    (r"ui_logo", None, (640, MAX_TEX), True),
    (r"ui_icon_(?P<icon>[a-z0-9_]+)", (64, 64), None, True),
]
IMAGE_RULES = [(re.compile("^" + p + r"\.png$"), size, max_size, alpha)
               for p, size, max_size, alpha in IMAGE_RULES]

PNG_SIG = b"\x89PNG\r\n\x1a\n"
COLOR_NAMES = {0: "흑백", 2: "RGB", 3: "팔레트", 4: "흑백+투명", 6: "RGBA"}


# ---------------------------------------------------------------- 결과 모으기

class Report:
    def __init__(self, root, strict):
        self.root = root
        self.strict = strict
        self.errors = []
        self.warnings = []
        self.pending = []   # 아직 없는 그림 (strict 가 아닐 때)
        self.infos = []

    def _where(self, path, line=None, item=None):
        rel = os.path.relpath(path, self.root).replace(os.sep, "/") if path else ""
        if line is not None:
            rel += ":%d" % line
        if item:
            rel += " (%s)" % item
        return rel

    def error(self, msg, path=None, line=None, item=None):
        self.errors.append((self._where(path, line, item), msg))

    def warn(self, msg, path=None, line=None, item=None):
        self.warnings.append((self._where(path, line, item), msg))

    def missing(self, msg, path=None, line=None, item=None):
        """아직 렌더하지 않은 그림: 기본은 '대기'로 묶어 한 번에 보여 주고, --strict 면 오류."""
        if self.strict:
            self.error(msg, path, line, item)
        else:
            self.pending.append((self._where(path, line, item), msg))

    def info(self, msg):
        self.infos.append(msg)


# ---------------------------------------------------------------- PNG

def read_png_info(path):
    """(너비, 높이, 비트 깊이, 색 형식, tRNS 여부). PNG 가 아니면 ValueError."""
    with open(path, "rb") as f:
        if f.read(8) != PNG_SIG:
            raise ValueError("PNG 파일이 아님")
        info = None
        trns = False
        while True:
            head = f.read(8)
            if len(head) < 8:
                break
            length, ctype = struct.unpack(">I4s", head)
            if ctype == b"IHDR":
                w, h, depth, color = struct.unpack(">IIBB", f.read(10))
                info = [w, h, depth, color]
                f.seek(length - 10 + 4, 1)
            else:
                if ctype == b"tRNS":
                    trns = True
                if ctype in (b"IDAT", b"IEND"):
                    break
                f.seek(length + 4, 1)
        if info is None:
            raise ValueError("IHDR 가 없음")
        return info[0], info[1], info[2], info[3], trns


def read_png_rows(path):
    """8bit RGB/RGBA PNG 의 픽셀: (너비, 높이, 채널 수, [행 bytes, ...]). 필터를 푼 값. 비월(interlace)은 ValueError."""
    with open(path, "rb") as f:
        data = f.read()
    if data[:8] != PNG_SIG:
        raise ValueError("PNG 파일이 아님")
    pos, idat, head = 8, [], None
    while pos + 8 <= len(data):
        length, ctype = struct.unpack(">I4s", data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR":
            head = struct.unpack(">IIBBBBB", body)
        elif ctype == b"IDAT":
            idat.append(body)
        elif ctype == b"IEND":
            break
    if head is None:
        raise ValueError("IHDR 가 없음")
    w, h, depth, color, _, _, interlace = head
    if depth != 8 or color not in (2, 6) or interlace:
        raise ValueError("8bit RGB/RGBA, 비월 없음만 읽음")
    ch = 3 if color == 2 else 4
    raw = zlib.decompress(b"".join(idat))
    stride = w * ch
    rows, prev = [], bytearray(stride)
    for y in range(h):
        i = y * (stride + 1)
        ft, line = raw[i], bytearray(raw[i + 1:i + 1 + stride])
        if ft == 1:
            for x in range(ch, stride):
                line[x] = (line[x] + line[x - ch]) & 255
        elif ft == 2:
            line = bytearray((a + b) & 255 for a, b in zip(line, prev))
        elif ft == 3:
            for x in range(stride):
                left = line[x - ch] if x >= ch else 0
                line[x] = (line[x] + ((left + prev[x]) >> 1)) & 255
        elif ft == 4:
            for x in range(stride):
                a = line[x - ch] if x >= ch else 0
                b = prev[x]
                c = prev[x - ch] if x >= ch else 0
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[x] = (line[x] + (a if pa <= pb and pa <= pc else (b if pb <= pc else c))) & 255
        elif ft != 0:
            raise ValueError("알 수 없는 PNG 필터 %d" % ft)
        rows.append(line)
        prev = line
    return w, h, ch, rows


# ---------------------------------------------------------------- CSV

def read_csv(path, header, report):
    """(행 목록 [(줄 번호, dict)], 헤더가 맞는지). 셀 앞뒤 공백은 지움."""
    try:
        with open(path, newline="", encoding="utf-8-sig") as f:
            rows = list(csv.reader(f))
    except UnicodeDecodeError:
        report.error("UTF-8 로 읽을 수 없음 (UTF-8 로 저장)", path)
        return [], False
    rows = [r for r in rows if any(c.strip() for c in r)]
    if not rows:
        report.error("빈 파일 (첫 줄에 열 이름이 있어야 함)", path)
        return [], False
    got = [c.strip() for c in rows[0]]
    if got != header:
        report.error("열 이름이 계약과 다름. 기대: %s / 실제: %s" % (",".join(header), ",".join(got)), path, 1)
        return [], False
    out = []
    line = 1
    for r in rows[1:]:
        line += 1
        if len(r) != len(header):
            report.error("열 수가 %d개 (기대 %d개)" % (len(r), len(header)), path, line)
            continue
        out.append((line, {k: v.strip() for k, v in zip(header, r)}))
    return out, True


def parse_int(s):
    try:
        return int(s)
    except (TypeError, ValueError):
        return None


# ---------------------------------------------------------------- 기하

def point_of(o):
    """순찰점·도착점의 위치. 사각형이면 가운데."""
    w, h = o.get("_w") or 0, o.get("_h") or 0
    return (o["_x"] + w / 2.0, o["_y"] + h / 2.0)


def point_in_rect(p, r):
    x, y, w, h = r
    return x < p[0] < x + w and y < p[1] < y + h


def segment_hits_rect(p, q, r):
    """선분 p-q 가 사각형 r 의 안쪽을 지나는지 (모서리에 스치는 것은 통과). Liang-Barsky."""
    x0, y0 = p
    dx, dy = q[0] - x0, q[1] - y0
    rx, ry, rw, rh = r
    t0, t1 = 0.0, 1.0
    for pk, qk in ((-dx, x0 - rx), (dx, rx + rw - x0), (-dy, y0 - ry), (dy, ry + rh - y0)):
        if pk == 0:
            if qk <= 0:
                return False
            continue
        t = qk / float(pk)
        if pk < 0:
            if t >= t1:
                return False
            t0 = max(t0, t)
        else:
            if t <= t0:
                return False
            t1 = min(t1, t)
    return t1 - t0 > 1e-9


# ---------------------------------------------------------------- 그림 검사

def check_render(art, rep, camera=None):
    """art/render 의 PNG. camera: check_camera 결과 (카메라 B 방의 그림 크기). 반환: {파일 이름: (w, h, 색 형식)}"""
    camera = camera or {}
    render = os.path.join(art, "render")
    images = {}
    if not os.path.isdir(render):
        return images
    full_count = 0
    intro_count = 0
    mem = 0
    for name in sorted(os.listdir(render)):
        path = os.path.join(render, name)
        if name.startswith("."):
            continue
        if os.path.isdir(path):
            rep.error("art/render 에는 하위 폴더를 두지 않음 (평평하게)", path)
            continue
        if not name.lower().endswith(".png"):
            rep.error("PNG 가 아닌 파일", path)
            continue
        if not NAME_RE.match(name):
            rep.error("파일 이름은 소문자·숫자·밑줄만 (예: safe_small_bg.png)", path)
            continue
        if not name.startswith(PREFIXES):
            rep.error("접두어가 계약에 없음 (%s)" % " ".join(PREFIXES), path)
            continue
        try:
            w, h, depth, color, trns = read_png_info(path)
        except (ValueError, struct.error, OSError) as e:
            rep.error("PNG 를 읽을 수 없음: %s" % e, path)
            continue
        images[name] = (w, h, color)
        mem += w * h * 4
        if name.startswith("ui_intro_") or name.startswith("ui_end_"):
            intro_count += 1                     # §5 인트로·엔딩 샷은 25장에 안 셈 (게임 중에는 메모리에 없음)
        elif ((w, h) in (FULL, INTRO) and not NORMAL_RE.match(name) and not DEPTH_RE.match(name)
              and not AMBIENT_RE.match(name)):                                 # 노멀·깊이·밤 분위기 층도 안 셈
            full_count += 1
        if depth != 8:
            rep.error("비트 깊이 %d (8bit 로 저장)" % depth, path)
        if color not in (2, 6):
            rep.error("색 형식 %s (RGB 또는 RGBA 로 저장)" % COLOR_NAMES.get(color, color), path)
        elif color == 2 and trns:
            rep.error("RGB 에 tRNS 투명색이 있음 (투명이 필요하면 RGBA 로)", path)

        rule = next(((size, max_size, alpha, m) for rx, size, max_size, alpha in IMAGE_RULES
                     for m in [rx.match(name)] if m), None)
        if rule is None:
            rep.warn("계약서 그림 목록(§3)에 없는 이름. 필요하면 맥 세션에 먼저 [질문]", path)
            if (w, h) not in (FULL, INTRO) and (w > MAX_TEX or h > MAX_TEX):
                rep.error("%d×%d: 전체화면이 아닌 그림은 한 변 %d 이하" % (w, h, MAX_TEX), path)
            continue
        size, max_size, alpha, m = rule
        room = m.groupdict().get("room")
        if name.startswith("bg_room_") and room in camera:
            size = camera[room]["size"]          # 카메라 B 방: camera.csv 의 width, height (§3.2, §4.4)
        elif DEPTH_RE.match(name):
            rep.error("camera.csv 에 없는 방의 깊이 그림 (깊이는 카메라 B 방만, §3.8)", path)
        if size and (w, h) != size:
            rep.error("크기 %d×%d (기대 %d×%d)" % (w, h, size[0], size[1]), path)
        if max_size and (w > max_size[0] or h > max_size[1]):
            rep.error("크기 %d×%d (최대 %d×%d)" % (w, h, max_size[0], max_size[1]), path)
        if color in (2, 6):
            if alpha and color != 6:
                rep.error("투명이 필요한 그림인데 RGB (RGBA 로 저장)", path)
            if not alpha and color != 2:
                rep.error("투명이 필요 없는 그림인데 RGBA (RGB 로 저장)", path)
        gd = m.groupdict()
        if gd.get("icon") and gd["icon"] not in ICONS:
            rep.warn("아이콘 이름 '%s' 은 계약 목록(%s)에 없음" % (gd["icon"], ", ".join(sorted(ICONS))), path)

    if images:
        rep.info("render PNG %d개 (전체화면 %d장, 인트로 샷 %d장 따로, 텍스처 메모리 약 %.1fMB)" % (len(images), full_count, intro_count, mem / 1048576.0))
    if full_count > FULLSCREEN_TARGET:
        rep.warn("전체화면 그림이 %d장. 계약 상한 %d장을 넘으면 맥과 먼저 상의 (§5)" % (full_count, FULLSCREEN_TARGET))
    return images


def check_blender(art, rep):
    base = os.path.join(art, "blender")
    if not os.path.isdir(base):
        return
    for dirpath, _, files in os.walk(base):
        for name in files:
            path = os.path.join(dirpath, name)
            if name.endswith(".blend1") or re.search(r"\.blend\d+$", name):
                rep.warn("블렌더 자동 백업 파일 (.gitignore 에 있어 커밋되지 않음, 지워도 됨)", path)
                continue
            mb = os.path.getsize(path) / 1048576.0
            if mb > GITHUB_HARD_MB:
                rep.error("%.0fMB: GitHub 는 100MB 넘는 파일을 받지 않음. 레포 밖에 두고 경로만 적기" % mb, path)
            elif mb > GITHUB_WARN_MB:
                rep.warn("%.0fMB: 50MB 를 넘음. 커지면 레포 밖으로" % mb, path)


def check_fonts(art, rep):
    base = os.path.join(art, "fonts")
    if not os.path.isdir(base):
        return
    for dirpath, _, files in os.walk(base):
        fonts = [f for f in files if f.lower().endswith(FONT_EXT)]
        lic = [f for f in files if re.match(r"(?i)^(ofl|license|licence|copying)", f)]
        if fonts and not lic:
            rep.error("글꼴 옆에 라이선스 파일(OFL.txt 등)이 없음: %s" % ", ".join(sorted(fonts)), dirpath)


# ---------------------------------------------------------------- 좌표표 검사

def check_rooms(art, rep, images):
    path = os.path.join(art, "map", "rooms.csv")
    if not os.path.isfile(path):
        return None
    rows, ok = read_csv(path, ROOMS_HEADER, rep)
    if not ok:
        return set(ROOMS)   # 헤더가 틀려도 objects 검사는 계약 방 이름으로 계속
    ids = set()
    for line, r in rows:
        rid = r["id"]
        if rid in ids:
            rep.error("방 id 가 겹침", path, line, rid)
        ids.add(rid)
        if rid not in ROOMS:
            rep.error("계약에 없는 방 (%s)" % ", ".join(ROOMS), path, line, rid)
        want = "bg_room_%s.png" % rid
        if r["bg"] != want:
            rep.error("bg 는 '%s' 이어야 함 (실제 '%s')" % (want, r["bg"]), path, line, rid)
        elif images is not None and want not in images:
            rep.missing("배경 그림 %s 이 아직 없음" % want, path, line, rid)
        if not r["name_ko"]:
            rep.error("name_ko 가 비어 있음", path, line, rid)
    for rid in ROOMS:
        if rid not in ids:
            rep.error("방 '%s' 이 없음" % rid, path)
    for name in images or {}:
        m = re.match(r"^bg_room_([a-z0-9]+)\.png$", name)
        if m and m.group(1) not in ids:
            rep.error("rooms.csv 에 없는 방의 배경", os.path.join(art, "render", name))
    return ids


def check_objects(art, rep, rooms, images, inspect_ids, camera=None):
    camera = camera or {}
    path = os.path.join(art, "map", "objects.csv")
    if not os.path.isfile(path):
        return set()
    if rooms is None:
        rep.error("objects.csv 가 있는데 rooms.csv 가 없음", path)
        rooms = set(ROOMS)
    rows, ok = read_csv(path, OBJECTS_HEADER, rep)
    if not ok:
        return set()
    render = os.path.join(art, "render")
    objs = []
    seen = {}

    def err(msg, line, o):
        rep.error(msg, path, line, o.get("id") or "?")

    for line, o in rows:
        oid, kind, room = o["id"], o["kind"], o["room"]
        if not ID_RE.match(oid):
            err("id 는 소문자·숫자·밑줄만", line, o)
        if oid in seen:
            err("id 가 겹침 (%d번째 줄과)" % seen[oid], line, o)
        seen[oid] = line
        if kind not in KINDS:
            err("kind '%s' 는 계약에 없음 (%s)" % (kind, ", ".join(sorted(KINDS))), line, o)
            continue
        if room not in rooms:
            err("room '%s' 는 rooms.csv 에 없음" % room, line, o)
            continue

        # 좌표
        x, y = parse_int(o["x"]), parse_int(o["y"])
        if x is None or y is None:
            err("x, y 는 정수여야 함", line, o)
            continue
        if kind in POINT_KINDS and o["w"] in ("", "0") and o["h"] in ("", "0"):
            w, h = 0, 0
        else:
            w, h = parse_int(o["w"]), parse_int(o["h"])
            if w is None or h is None or w <= 0 or h <= 0:
                err("w, h 는 양의 정수여야 함 (점은 spawn·patrol 만)", line, o)
                continue
        if x < 0 or y < 0 or x + w > SCREEN_W or y + h > SCREEN_H:
            err("사각형 (%d,%d,%d,%d) 이 방 그림 %d×%d 밖으로 나감" % (x, y, w, h, SCREEN_W, SCREEN_H), line, o)
        o.update(_line=line, _x=x, _y=y, _w=w, _h=h)

        flags = {}
        for col in ("blocks_move", "blocks_sight"):
            if o[col] not in ("", "0", "1"):
                err("%s 는 0, 1 또는 빈칸" % col, line, o)
            flags[col] = o[col] == "1"
        o["_bm"], o["_bs"] = flags["blocks_move"], flags["blocks_sight"]

        # 종류별 필수 열
        need_bm = kind in ("wall", "block", "hide", "keypad_door")
        need_bs = kind in ("wall", "hide")
        if need_bm and not o["_bm"]:
            err("%s 는 blocks_move=1 이어야 함" % kind, line, o)
        if need_bs and not o["_bs"]:
            err("%s 는 blocks_sight=1 이어야 함" % kind, line, o)
        if kind in POINT_KINDS and (o["_bm"] or o["_bs"]):
            err("%s 는 점이라 막는 속성을 쓸 수 없음" % kind, line, o)

        if kind == "hide" and not o["fg"] and room not in camera:
            err("hide 는 fg(캐릭터를 가리는 전경 그림)가 있어야 함", line, o)
        if kind in INSPECT_KINDS:
            if not o["inspect"]:
                err("조사 물건은 inspect(확대 그림 id)가 있어야 함", line, o)
            if not o["hint"]:
                err("조사 물건은 hint 가 있어야 함 (%s)" % ", ".join(sorted(HINTS)), line, o)
        else:
            if o["inspect"]:
                err("inspect 는 조사 물건(inspect_dust, inspect_clean)만", line, o)
            if o["hint"]:
                err("hint 는 조사 물건만", line, o)
        if o["hint"] and o["hint"] not in HINTS:
            err("hint '%s' 는 계약에 없음 (%s)" % (o["hint"], ", ".join(sorted(HINTS))), line, o)
        if o["inspect"] and not ID_RE.match(o["inspect"]):
            err("inspect id 는 소문자·숫자·밑줄만", line, o)

        if kind == "patrol":
            order = parse_int(o["order"])
            if order is None or order < 1:
                err("patrol 은 order 가 1 이상의 정수여야 함", line, o)
            o["_order"] = order
        elif o["order"]:
            err("order 는 patrol 만", line, o)

        if kind in DOOR_KINDS:
            if not o["target"]:
                err("%s 는 target(방:spawn_id)이 있어야 함" % kind, line, o)
        elif o["target"]:
            err("target 은 door, keypad_door 만", line, o)

        # 전경 그림 (카메라 B 방은 쓰지 않음: 가림은 깊이 그림으로, §3.2)
        if room in camera:
            if o["fg"] or o["fg_x"] or o["fg_y"]:
                rep.warn("카메라 B 방(camera.csv)인데 fg 가 남아 있음: fg, fg_x, fg_y 를 비우기 (§3.2)", path, line, oid)
        elif o["fg"]:
            if kind not in FG_KINDS:
                err("fg 는 %s 만" % ", ".join(sorted(FG_KINDS)), line, o)
            elif not re.match(r"^fg_%s_[a-z0-9_]+\.png$" % re.escape(room), o["fg"]):
                err("fg 파일 이름은 fg_%s_<물체>.png" % room, line, o)
            else:
                fx, fy = parse_int(o["fg_x"]), parse_int(o["fg_y"])
                if (o["fg_x"] or o["fg_y"]) and (fx is None or fy is None):
                    err("fg_x, fg_y 는 정수여야 함", line, o)
                elif o["fg"] not in (images or {}):
                    rep.missing("전경 그림 %s 이 아직 없음" % o["fg"], path, line, oid)
                elif fx is None:
                    err("%s 이 있는데 fg_x, fg_y 가 비어 있음 (렌더 스크립트로 채우기)" % o["fg"], line, o)
                else:
                    fw, fh, _ = images[o["fg"]]
                    if fx < 0 or fy < 0 or fx + fw > SCREEN_W or fy + fh > SCREEN_H:
                        err("전경 그림 %d×%d 를 (%d,%d)에 두면 화면 밖으로 나감" % (fw, fh, fx, fy), line, o)
        elif o["fg_x"] or o["fg_y"]:
            err("fg 가 비었는데 fg_x, fg_y 가 있음", line, o)

        # 조사 그림
        if kind in INSPECT_KINDS and o["inspect"] and images is not None:
            iid = o["inspect"]
            if "obj_%s.png" % iid not in images:
                rep.missing("확대 그림 obj_%s.png 이 아직 없음" % iid, path, line, oid)
            dust = "obj_%s_dust.png" % iid
            if kind == "inspect_dust" and dust not in images:
                rep.missing("먼지 레이어 %s 이 아직 없음" % dust, path, line, oid)
            if kind == "inspect_clean" and dust in images:
                err("깨끗한 물건인데 먼지 레이어 %s 이 있음" % dust, line, o)
            if inspect_ids is None:
                rep.missing("art/inspect/inspect.csv 가 아직 없음 (%s 의 힌트 자리)" % iid, path, line, oid)
            elif iid not in inspect_ids:
                err("inspect.csv 에 '%s' 이 없음" % iid, line, o)

        objs.append(o)

    if not objs:
        return set()
    check_map_rules(path, rep, rooms, objs)
    used_fg = {o["fg"] for o in objs}
    for name in sorted(images or {}):
        if not name.startswith("fg_"):
            continue
        m = re.match(r"^fg_([a-z0-9]+)_", name)
        if m and m.group(1) in camera:
            rep.warn("카메라 B 방의 예전 전경 그림: 더는 쓰지 않음 (지워도 됨, §3.2)", os.path.join(render, name))
        elif not NORMAL_RE.match(name) and name not in used_fg:
            rep.warn("objects.csv 의 fg 열에서 쓰지 않는 전경 그림", os.path.join(render, name))
    return {o["inspect"] for o in objs if o["inspect"]}


def check_map_rules(path, rep, rooms, objs):
    """§4.2 배치 규칙과 방 사이 연결."""
    by_id = {o["id"]: o for o in objs}
    by_room = {r: [o for o in objs if o["room"] == r] for r in rooms}

    def err(msg, o=None):
        rep.error(msg, path, o["_line"] if o else None, o["id"] if o else None)

    def warn(msg, o=None):
        rep.warn(msg, path, o["_line"] if o else None, o["id"] if o else None)

    # 필수 물체
    for sid in ("player_start", "guard_start"):
        o = by_id.get(sid)
        if o is None:
            err("spawn '%s' 이 없음" % sid)
        elif o["kind"] != "spawn":
            err("%s 는 kind=spawn 이어야 함" % sid, o)
    for kind in ("safe_small", "safe_main"):
        n = sum(1 for o in objs if o["kind"] == kind)
        if n != 1:
            err("%s 가 %d개 (1개여야 함)" % (kind, n))
    exits = [o for o in objs if o["kind"] == "exit"]
    if not exits:
        err("exit 가 없음")
    for o in exits:
        if o["room"] != "corridor":
            err("exit 는 corridor 에 둠", o)
    if not any(o["kind"] == "keypad_door" for o in objs):
        err("keypad_door 가 없음")

    # 문과 도착점
    links = {r: set() for r in rooms}
    for o in objs:
        if o["kind"] not in DOOR_KINDS or not o["target"]:
            continue
        m = re.match(r"^([a-z0-9_]+):([a-z0-9_]+)$", o["target"])
        if not m:
            err("target 형식은 '방:spawn_id' (실제 '%s')" % o["target"], o)
            continue
        troom, tspawn = m.groups()
        t = by_id.get(tspawn)
        if troom not in rooms:
            err("target 방 '%s' 이 없음" % troom, o)
        elif t is None or t["kind"] != "spawn":
            err("target 도착점 '%s' 이 spawn 으로 없음" % tspawn, o)
        elif t["room"] != troom:
            err("target 도착점 '%s' 은 %s 방에 있음 ('%s' 아님)" % (tspawn, t["room"], troom), o)
        elif troom == o["room"]:
            err("문이 같은 방으로 이어짐", o)
        else:
            links[o["room"]].add(troom)
            o["_troom"] = troom
    for o in objs:
        if "_troom" in o and o["room"] not in links[o["_troom"]]:
            err("반대쪽 %s 방에 이 방(%s)으로 돌아오는 문이 없음" % (o["_troom"], o["room"]), o)
    for kd in [o for o in objs if o["kind"] == "keypad_door"]:
        if {kd["room"], kd.get("_troom")} != {"storage", "vault"}:
            err("keypad_door 는 storage ↔ vault 사이", kd)
    start = by_id.get("player_start")
    if start is not None and start["room"] in rooms:
        reach, todo = {start["room"]}, [start["room"]]
        while todo:
            for nxt in links[todo.pop()]:
                if nxt not in reach:
                    reach.add(nxt)
                    todo.append(nxt)
        for r in rooms:
            if r not in reach:
                err("player_start 에서 문으로 갈 수 없는 방: %s" % r)

    # 점이 막힌 곳이나 문 위에 있지 않은지
    for o in objs:
        if o["kind"] not in ("spawn", "patrol"):
            continue
        p = point_of(o)
        for b in by_room[o["room"]]:
            if b is o:
                continue
            rect = (b["_x"], b["_y"], b["_w"], b["_h"])
            if b["_bm"] and point_in_rect(p, rect):
                err("%s 위치가 지나갈 수 없는 '%s' 안에 있음" % (o["kind"], b["id"]), o)
            if o["kind"] == "spawn" and b["kind"] in ("door", "exit") and point_in_rect(p, rect):
                err("도착점이 '%s' 위에 있음 (나타나자마자 다시 닿음)" % b["id"], o)

    # 숨을 곳
    for r in rooms:
        n = sum(1 for o in by_room[r] if o["kind"] == "hide")
        if n < 1:
            err("방 %s 에 hide 가 없음 (방마다 1개 이상)" % r)
        elif r == "vault" and n > 1:
            warn("vault 의 hide 가 %d개 (계약: 숨을 곳 적게, 1개)" % n)

    # 순찰
    patrols = sorted([o for o in objs if o["kind"] == "patrol" and o.get("_order")], key=lambda o: o["_order"])
    orders = [o["_order"] for o in patrols]
    for i in range(1, len(orders)):
        if orders[i] == orders[i - 1]:
            err("patrol order %d 이 겹침" % orders[i], patrols[i])
    if len(patrols) < 2:
        warn("patrol 순찰점이 %d개 (경비원이 돌려면 2개 이상)" % len(patrols))
    elif orders != list(range(1, len(orders) + 1)):
        warn("patrol order 가 1부터 빠짐없이 이어지지 않음: %s" % orders)
    if len(patrols) >= 2:
        pairs = list(zip(patrols, patrols[1:]))
        if len(patrols) > 2:
            pairs.append((patrols[-1], patrols[0]))   # 마지막 → 처음 (2개면 같은 선)
        for a, b in pairs:
            if a["room"] != b["room"]:
                continue   # 방이 다르면 문을 거쳐 감
            p, q = point_of(a), point_of(b)
            for blk in by_room[a["room"]]:
                # keypad_door 도 열리기 전에는 벽 (blocks_move=1)
                if blk["_bm"] and segment_hits_rect(p, q, (blk["_x"], blk["_y"], blk["_w"], blk["_h"])):
                    err("순찰 %d→%d 직선이 '%s' 에 막힘" % (a["_order"], b["_order"], blk["id"]), a)

    # 조사 물건과 힌트 배치
    insp = [o for o in objs if o["kind"] in INSPECT_KINDS]
    decoy = sum(1 for o in insp if o["hint"] == "DECOY")
    if not 4 <= len(insp) <= 8:
        warn("조사 물건이 %d개 (계약: 6개 안팎)" % len(insp))
    if insp and not 1 <= decoy <= 3:
        warn("DECOY 가 %d개 (계약: 2개쯤)" % decoy)
    for h in ("S1", "M", "K"):
        if insp and not any(o["hint"] == h for o in insp):
            err("hint=%s 자리가 없음" % h)
    small_rooms = {o["room"] for o in objs if o["kind"] == "safe_small"}
    s1 = [o for o in insp if o["hint"] == "S1"]
    if s1 and small_rooms and all(o["room"] in small_rooms for o in s1):
        err("S1 힌트가 모두 작은 금고와 같은 방에 있음 (하나 이상은 다른 방에)")
    kp_rooms = {o["room"] for o in objs if o["kind"] == "keypad_door"}
    for o in insp:
        if o["hint"] == "K" and o["room"] in kp_rooms:
            err("K 힌트는 키패드 문과 다른 방에 둠", o)


def check_inspect(art, rep, images):
    """반환: inspect.csv 의 id 집합, 파일이 없으면 None"""
    path = os.path.join(art, "inspect", "inspect.csv")
    if not os.path.isfile(path):
        return None
    rows, ok = read_csv(path, INSPECT_HEADER, rep)
    ids = {}
    for line, r in rows:
        iid = r["id"]
        if not ID_RE.match(iid):
            rep.error("id 는 소문자·숫자·밑줄만", path, line, iid)
        if iid in ids:
            rep.error("id 가 겹침", path, line, iid)
        ids[iid] = line
        vals = [parse_int(r[k]) for k in ("hint_x", "hint_y", "hint_w", "hint_h")]
        if None in vals:
            rep.error("hint_x, hint_y, hint_w, hint_h 는 정수", path, line, iid)
        else:
            x, y, w, h = vals
            if w <= 0 or h <= 0 or x < 0 or y < 0 or x + w > SCREEN_W or y + h > SCREEN_H:
                rep.error("힌트 자리 (%d,%d,%d,%d) 가 확대 그림 %d×%d 밖" % (x, y, w, h, SCREEN_W, SCREEN_H),
                          path, line, iid)
        try:
            float(r["rotate_deg"] or "0")
        except ValueError:
            rep.error("rotate_deg 는 숫자", path, line, iid)
        if r["style"] not in STYLES:
            rep.error("style '%s' 는 계약에 없음 (%s)" % (r["style"], ", ".join(sorted(STYLES))), path, line, iid)
        if images is not None and "obj_%s.png" % iid not in images:
            rep.missing("확대 그림 obj_%s.png 이 아직 없음" % iid, path, line, iid)
    return set(ids) if ok else set()


def check_normals(art, rep, images):
    """§3.7 노멀맵 `_n`: 짝이 되는 그림, 같은 크기, (fg_·spr_) 같은 알파, 디코드한 벡터 길이. §2 CREDITS.md."""
    render = os.path.join(art, "render")
    normals = sorted(n for n in images if NORMAL_RE.match(n))
    for name in normals:
        path = os.path.join(render, name)
        base = name[:-6] + ".png"
        if base not in images:
            rep.error("짝이 되는 그림 %s 이 없음" % base, path)
            continue
        if images[base][:2] != images[name][:2]:
            rep.error("크기 %d×%d 가 %s(%d×%d)와 다름" % (images[name][:2] + (base,) + images[base][:2]), path)
            continue
        try:
            w, h, ch, rows = read_png_rows(path)
        except (ValueError, zlib.error, struct.error, OSError) as e:
            rep.error("노멀맵을 읽을 수 없음: %s" % e, path)
            continue
        if ch == 4:
            try:
                _, _, bch, brows = read_png_rows(os.path.join(render, base))
            except (ValueError, zlib.error, struct.error, OSError) as e:
                rep.error("%s 을 읽을 수 없음: %s" % (base, e), path)
                continue
            if bch != 4 or any(r[3::4] != b[3::4] for r, b in zip(rows, brows)):
                rep.error("알파가 %s 과 다름 (같은 알파여야 함, §3.7)" % base, path)
        total = zsum = 0.0
        count = 0
        for r in rows[::2]:                         # 두 줄에 한 줄, 네 픽셀에 한 픽셀이면 충분
            for x in range(0, w * ch, ch * 4):
                if ch == 4 and r[x + 3] != 255:     # 가장자리는 덮인 비율만큼 짧아서 뺌
                    continue
                vx, vy, vz = (r[x] / 127.5 - 1.0, r[x + 1] / 127.5 - 1.0, r[x + 2] / 127.5 - 1.0)
                total += math.sqrt(vx * vx + vy * vy + vz * vz)
                zsum += vz
                count += 1
        if not count:
            rep.warn("불투명한 픽셀이 없어 벡터 길이를 재지 못함", path)
            continue
        mean = total / count
        if abs(mean - 1.0) > NORMAL_LEN_TOL:
            rep.error("디코드한 벡터 평균 길이 %.2f (1 근처여야 함: 카메라 공간 n×0.5+0.5, 색 관리 없이, §3.7)" % mean, path)
        if zsum / count < 0:
            rep.error("B(카메라 쪽) 평균이 음수: Z 가 뒤집힘 (블렌더 Vector Transform 의 Camera 공간은 Z 반대, §3.7)",
                      path)
    if normals:
        rep.info("노멀맵 %d장" % len(normals))
        if not os.path.isfile(os.path.join(art, CREDITS)):
            rep.error("고품질 렌더(노멀맵)가 있는데 art/%s 이 없음 (쓴 외부 에셋의 이름·주소·라이선스, §2)" % CREDITS,
                      os.path.join(art, CREDITS))


# ---------------------------------------------------------------- 카메라 B (§3.2, §3.8, §4.4)

def parse_float(s):
    try:
        v = float(s)
    except (TypeError, ValueError):
        return None
    return v if math.isfinite(v) else None


def check_camera(art, rep):
    """art/map/camera.csv. 반환: {방: {"size": (w, h), "u0", "v0", "zmin", "zmax"}} (카메라 B 로 렌더한 방),
    파일이 없으면 None."""
    path = os.path.join(art, "map", "camera.csv")
    if not os.path.isfile(path):
        return None
    rows, ok = read_csv(path, CAMERA_HEADER, rep)
    if not ok:
        return {}
    out = {}
    for line, r in rows:
        room = r["room"]
        if room not in ROOMS:
            rep.error("계약에 없는 방 (%s)" % ", ".join(ROOMS), path, line, room)
            continue
        if room in out:
            rep.error("방이 겹침", path, line, room)
            continue
        w, h = parse_int(r["width"]), parse_int(r["height"])
        nums = {k: parse_float(r[k]) for k in ("u0", "v0", "zmin", "zmax")}
        if w is None or h is None or not (0 < w <= ROOM_MAX and 0 < h <= ROOM_MAX):
            rep.error("width, height 는 1~%d 의 정수 (실제 %r, %r)" % (ROOM_MAX, r["width"], r["height"]), path, line, room)
            continue
        bad = [k for k, v in nums.items() if v is None]
        if bad:
            rep.error("%s 는 숫자여야 함" % ", ".join(bad), path, line, room)
            continue
        if nums["zmin"] >= nums["zmax"]:
            rep.error("zmin(%g) 이 zmax(%g) 보다 작아야 함" % (nums["zmin"], nums["zmax"]), path, line, room)
            continue
        out[room] = dict(size=(w, h), **nums)
    return out


def check_camera_rooms(art, rep, rooms, camera):
    """rooms.csv 의 방이 모두 camera.csv 에 있는지 (§6). 없는 방은 아직 카메라 B 로 렌더하지 않은 것: 대기."""
    path = os.path.join(art, "map", "camera.csv")
    if not rooms:
        return
    if camera is None:
        rep.missing("art/map/camera.csv 가 아직 없음 (카메라 B 로 방을 렌더하면 render.py 가 씀, §4.4)", path)
        return
    for room in [r for r in ROOMS if r in rooms]:
        if room not in camera:
            rep.missing("camera.csv 에 방 '%s' 이 아직 없음 (카메라 B 로 아직 렌더하지 않음)" % room, path)


def check_depth(art, rep, images, camera):
    """카메라 B 방: _n, _z 가 있는지, _z 의 B 가 0(값) 또는 255(빈 곳)인지 (§3.8)."""
    render = os.path.join(art, "render")
    for room in sorted(camera):
        for name in ("bg_room_%s_n.png" % room, "bg_room_%s_z.png" % room):
            if name not in images:
                rep.missing("카메라 B 방의 %s 이 아직 없음" % name, os.path.join(render, name))
        name = "bg_room_%s_z.png" % room
        if name not in images or images[name][:2] != camera[room]["size"]:
            continue
        path = os.path.join(render, name)
        try:
            w, h, ch, rows = read_png_rows(path)
        except (ValueError, zlib.error, struct.error, OSError) as e:
            rep.error("깊이 그림을 읽을 수 없음: %s" % e, path)
            continue
        if ch != 3:
            continue                              # RGB 가 아니면 check_render 가 이미 오류
        bad_b = bad_empty = empty = 0
        for r in rows:
            bb = r[2::3]
            n255 = bb.count(255)
            bad_b += len(bb) - bb.count(0) - n255
            empty += n255
            if n255:
                rr, gg = r[0::3], r[1::3]
                bad_empty += sum(1 for i, v in enumerate(bb) if v == 255 and (rr[i] != 255 or gg[i] != 255))
        if bad_b:
            rep.error("B 가 0(깊이 값) 도 255(빈 곳) 도 아닌 픽셀 %d개 (색 관리 없이 R·G 16bit, B = 0, §3.8)" % bad_b,
                      path)
        if bad_empty:
            rep.error("빈 곳(B = 255)인데 (255, 255, 255) 가 아닌 픽셀 %d개 (§3.8)" % bad_empty, path)
        if empty == w * h:
            rep.error("깊이 값이 하나도 없음 (모두 빈 곳)", path)
        rep.info("깊이 %s: 빈 곳 %.0f%%" % (name, 100.0 * empty / (w * h)))


def check_ambient(art, rep, images):
    """밤 분위기 층 `bg_room_<방>_a.png` (ingame spec §2, 방마다 선택): 짝이 되는 방 그림과 같은 크기 (RGB 는
    check_render), 방 안 평균 밝기가 너무 어둡거나 밝으면 경고, 방 밖(깊이 그림의 빈 곳)이 검정이 아니면 오류."""
    render = os.path.join(art, "render")
    names = sorted(n for n in images if AMBIENT_RE.match(n))
    notes = []
    for name in names:
        path = os.path.join(render, name)
        base = name[:-6] + ".png"
        if base not in images:
            rep.error("짝이 되는 그림 %s 이 없음" % base, path)
            continue
        if images[base][:2] != images[name][:2]:
            rep.error("크기 %d×%d 가 %s(%d×%d)와 다름" % (images[name][:2] + (base,) + images[base][:2]), path)
            continue
        try:
            w, h, ch, rows = read_png_rows(path)
        except (ValueError, zlib.error, struct.error, OSError) as e:
            rep.error("밤 분위기 층을 읽을 수 없음: %s" % e, path)
            continue
        if ch != 3:
            continue                              # RGB 가 아니면 check_render 가 이미 오류
        zrows = None                              # 깊이 그림이 있으면 그 빈 곳(B = 255)이 방 밖
        zname = name[:-6] + "_z.png"
        if zname in images and images[zname][:2] == (w, h):
            try:
                _, _, zch, zrows = read_png_rows(os.path.join(render, zname))
                if zch != 3:
                    zrows = None
            except (ValueError, zlib.error, struct.error, OSError):
                zrows = None
        total = 0.0
        count = outside_bad = 0
        step = 4                                  # 두 줄에 한 줄, 네 픽셀에 한 픽셀이면 충분
        for y in range(0, h, 2):
            r = rows[y]
            rr, gg, bb = r[0::3 * step], r[1::3 * step], r[2::3 * step]
            if zrows is None:
                total += 0.2126 * sum(rr) + 0.7152 * sum(gg) + 0.0722 * sum(bb)
                count += len(rr)
                continue
            zb = zrows[y][2::3 * step]
            if 255 not in zb:
                total += 0.2126 * sum(rr) + 0.7152 * sum(gg) + 0.0722 * sum(bb)
                count += len(rr)
                continue
            for i, e in enumerate(zb):
                if e == 255:
                    if max(rr[i], gg[i], bb[i]) > AMBIENT_OUTSIDE_MAX:
                        outside_bad += 1
                else:
                    total += 0.2126 * rr[i] + 0.7152 * gg[i] + 0.0722 * bb[i]
                    count += 1
        if outside_bad:
            rep.error("방 밖(깊이 그림의 빈 곳)인데 검정이 아닌 픽셀 (표본 %d개). 방 그림과 같은 카메라로 렌더하고 "
                      "방 밖은 검정으로 (ingame spec §2)" % outside_bad, path)
        if not count:
            rep.warn("방 안 픽셀이 없어 밝기를 재지 못함", path)
            continue
        mean = total / count / 255.0
        if mean > AMBIENT_LUM_MAX:
            rep.warn("방 안 평균 밝기 %.1f%% 가 %.0f%% 를 넘음: 밤 분위기 층이 너무 밝음 (손전등 빛이 묻힘)"
                     % (mean * 100.0, AMBIENT_LUM_MAX * 100.0), path)
        elif mean < AMBIENT_LUM_MIN:
            rep.warn("방 안 평균 밝기 %.1f%% 가 %.1f%% 보다 낮음: 밤 분위기 층이 너무 어두움 (손전등 밖이 안 보임)"
                     % (mean * 100.0, AMBIENT_LUM_MIN * 100.0), path)
        notes.append("%s %.1f%%" % (AMBIENT_RE.match(name).group(1), mean * 100.0))
    if names:
        rep.info("밤 분위기 층 %d장 (방 안 평균 밝기: %s)" % (len(names), ", ".join(notes) or "-"))


def check_lens(art, rep, images):
    """art/map/lens.csv: 두 스프라이트 × 방향 4개, 칸 안의 픽셀 (§3.3)."""
    path = os.path.join(art, "map", "lens.csv")
    if not os.path.isfile(path):
        if any("spr_%s.png" % k in images for k in SPRITES):
            rep.missing("art/map/lens.csv 가 아직 없음 (스프라이트 손전등 렌즈 자리, §3.3)", path)
        return
    rows, ok = read_csv(path, LENS_HEADER, rep)
    if not ok:
        return
    seen = set()
    for line, r in rows:
        sprite, facing = r["sprite"], parse_int(r["facing"])
        item = "%s,%s" % (sprite, r["facing"])
        if sprite not in SPRITES:
            rep.error("sprite 는 %s 중 하나" % ", ".join(SPRITES), path, line, item)
            continue
        if facing is None or not 0 <= facing < FACINGS:
            rep.error("facing 은 0~%d (스프라이트 시트의 행)" % (FACINGS - 1), path, line, item)
            continue
        if (sprite, facing) in seen:
            rep.error("같은 sprite, facing 이 겹침", path, line, item)
        seen.add((sprite, facing))
        x, y = parse_float(r["x"]), parse_float(r["y"])
        if x is None or y is None or not (0 <= x <= SPRITE_CELL and 0 <= y <= SPRITE_CELL):
            rep.error("x, y 는 칸(%d×%d) 안의 픽셀 (실제 %r, %r)" % (SPRITE_CELL, SPRITE_CELL, r["x"], r["y"]),
                      path, line, item)
    for sprite in SPRITES:
        for facing in range(FACINGS):
            if (sprite, facing) not in seen:
                rep.error("%s 방향 %d 의 렌즈 자리가 없음 (두 스프라이트 × 방향 4개)" % (sprite, facing), path)


# ---------------------------------------------------------------- 실행

def run(art, strict=False, root=None):
    rep = Report(root or os.path.dirname(os.path.abspath(art)), strict)
    if not os.path.isdir(art):
        rep.info("art 폴더가 없음: 검사할 것이 없습니다")
        return rep
    found = check_camera(art, rep)
    camera = found or {}
    images = check_render(art, rep, camera)
    check_normals(art, rep, images)
    check_depth(art, rep, images, camera)
    check_ambient(art, rep, images)
    check_lens(art, rep, images)
    check_blender(art, rep)
    check_fonts(art, rep)
    inspect_ids = check_inspect(art, rep, images)
    rooms = check_rooms(art, rep, images)
    check_camera_rooms(art, rep, rooms, found)
    used = check_objects(art, rep, rooms, images, inspect_ids, camera)

    for iid in sorted((inspect_ids or set()) - used):
        if os.path.isfile(os.path.join(art, "map", "objects.csv")):
            rep.warn("objects.csv 의 inspect 열에서 쓰지 않는 id: %s" % iid, os.path.join(art, "inspect", "inspect.csv"))
    for name in sorted(images):
        m = re.match(r"^obj_([a-z0-9_]+?)(_dust)?\.png$", name)
        if not m:
            continue
        if m.group(2) and "obj_%s.png" % m.group(1) not in images:
            rep.error("먼지 레이어만 있고 obj_%s.png 이 없음" % m.group(1), os.path.join(art, "render", name))
        if not m.group(2) and used and m.group(1) not in used:
            rep.warn("objects.csv 에서 쓰지 않는 확대 그림", os.path.join(art, "render", name))
    if not images and rooms is None and inspect_ids is None:
        rep.info("검사할 그림·좌표표가 아직 없습니다")
    return rep


def print_report(rep, out=sys.stdout):
    for where, msg in rep.errors:
        print("[오류] %s: %s" % (where, msg), file=out)
    for where, msg in rep.warnings:
        print("[경고] %s: %s" % (where, msg), file=out)
    if rep.pending:
        print("[대기] 표에는 있지만 아직 없는 그림·표 %d개 (--strict 에서는 오류):" % len(rep.pending), file=out)
        for where, msg in rep.pending:
            print("       %s: %s" % (where, msg), file=out)
    for msg in rep.infos:
        print("정보: %s" % msg, file=out)
    verdict = "실패" if rep.errors else "통과"
    print("결과: 오류 %d, 경고 %d, 대기 %d → %s%s" % (len(rep.errors), len(rep.warnings), len(rep.pending),
                                               verdict, " (--strict)" if rep.strict else ""), file=out)


def main(argv=None):
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except (AttributeError, ValueError):
            pass
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.dirname(here)
    ap = argparse.ArgumentParser(description="사일런트 다이얼 에셋 검사기 (docs/interface-contract.md §6)")
    ap.add_argument("--art", default=os.path.join(root, "art"), help="검사할 art 폴더 (기본: 저장소의 art/)")
    ap.add_argument("--strict", action="store_true", help="표에서 가리키는 그림이 없으면 오류로 (최종 확인용)")
    args = ap.parse_args(argv)
    rep = run(os.path.abspath(args.art), args.strict)
    print("check_assets: %s%s" % (args.art, "  [strict]" if args.strict else ""))
    print_report(rep)
    return 1 if rep.errors else 0


if __name__ == "__main__":
    sys.exit(main())
