"""키패드·UI 미리보기 한 장.

    blender -b --factory-startup -P art/blender/scripts/preview_ui.py -- art/preview/ui.jpg

윗줄: 키패드(코드에 든 키 3개에 지문 자국을 앱처럼 겹침) | 타이틀 배경 + 로고(앱처럼 위쪽 가운데) | 편지지.
아랫줄: 아이콘 7개를 어두운 판 위에 실제 크기와 3배로.
"""

import os
import sys
import tempfile

import bpy
import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import contact_sheet  # noqa: E402
import preview_room  # noqa: E402  (paste)

RENDER = os.path.join(preview_room.ART, "render")
KEYS = {"up": (400, 470), "left": (250, 620), "center": (400, 620), "right": (550, 620), "down": (400, 770)}
SMUDGED = ("up", "left", "center")           # 미리보기용 예시 (실제 코드는 게임이 정함)
ICONS = ("inspect", "safe", "keypad", "stetho", "alert", "question", "exit")
GAP = 16


def load(name):
    return contact_sheet.load(os.path.join(RENDER, name))


def main():
    out = sys.argv[sys.argv.index("--") + 1]
    keypad = load("bg_keypad.png")
    smudge = load("fx_smudge.png")
    for k in SMUDGED:
        x, y = KEYS[k]
        preview_room.paste(keypad, smudge, x - 64, y - 64)
    title = load("ui_title_bg.png")
    logo = load("ui_logo.png")
    preview_room.paste(title, logo, (800 - logo.shape[1]) // 2, 150)
    letter = load("ui_letter_bg.png")
    top = [keypad, title, letter]
    W = 800 * 3 + GAP * 2
    row1 = np.ones((1280, W, 4), np.float32)
    for i, p in enumerate(top):
        row1[:, i * (800 + GAP):i * (800 + GAP) + 800] = p
    row2 = np.zeros((520, W, 4), np.float32)
    row2[..., :3] = 0.07
    row2[..., 3] = 1.0
    step = W // len(ICONS)
    for i, n in enumerate(ICONS):
        ic = load("ui_icon_%s.png" % n)
        big = np.repeat(np.repeat(ic, 3, 0), 3, 1)
        x = i * step + (step - 192) // 2
        preview_room.paste(row2, big, x, 40)
        preview_room.paste(row2, ic, x + 64, 300)
    sheet = np.concatenate([row1, np.ones((GAP, W, 4), np.float32), row2], 0)
    path = os.path.join(tempfile.mkdtemp(prefix="sd_ui_"), "ui.png")
    h, w = sheet.shape[:2]
    im = bpy.data.images.new("ui", w, h, alpha=True)
    im.pixels.foreach_set(np.ascontiguousarray(sheet[::-1]).ravel())
    im.filepath_raw = path
    im.file_format = "PNG"
    im.save()
    sys.argv = [sys.argv[0], "--", out, "1", path]
    contact_sheet.main()


if __name__ == "__main__":
    main()
