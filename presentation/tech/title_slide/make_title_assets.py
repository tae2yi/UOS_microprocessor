"""표지 장 그림 3개: 배경(3840x2160), 로고(여백 잘라냄), 'Open it by feel.' 글씨.
usage: python make_title_assets.py <repo> <logo_4x.png> <outdir>
배경 = 거의 검정 + 화면 캡처 뒤로 타이틀 그림을 흐리게 깔아 빛이 번지게 (왼쪽 글자 자리는 어둡게).
"""
import random
import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

REPO, LOGO, OUT = Path(sys.argv[1]), Path(sys.argv[2]), Path(sys.argv[3])
OUT.mkdir(parents=True, exist_ok=True)
W, H = 3840, 2160
PPI = W / 13.333
PHONE = dict(x=8.64, y=0.60, w=3.94, h=6.30)          # 슬라이드 인치 (make_v6.py와 같은 값)

art = Image.open(REPO / "art/render/ui_title_bg.png").convert("RGB")
a = np.asarray(art).astype(np.float32) / 255.0
base = a[:120].reshape(-1, 3).mean(0)                   # 그림 맨 위 검정과 같은 색으로
print("art top black:", (base * 255).round())

# ---- 배경 ----
bg = np.ones((H, W, 3), np.float32) * np.maximum(base, np.array([0.035, 0.040, 0.050]))
pcx, pcy = (PHONE["x"] + PHONE["w"] / 2) * PPI, (PHONE["y"] + PHONE["h"] / 2) * PPI
sh = int(H * 1.35)
sw = int(art.width * sh / art.height)
big = art.resize((sw, sh), Image.LANCZOS).filter(ImageFilter.GaussianBlur(90))
amb = np.zeros((H, W, 3), np.float32)
ox, oy = int(pcx - sw / 2), int(pcy - sh / 2)
src = np.asarray(big).astype(np.float32) / 255.0
x0, y0 = max(0, ox), max(0, oy)
x1, y1 = min(W, ox + sw), min(H, oy + sh)
amb[y0:y1, x0:x1] = src[y0 - oy:y1 - oy, x0 - ox:x1 - ox]
yy, xx = np.mgrid[0:H, 0:W].astype(np.float32)
# 흐린 그림이 끝나는 가장자리가 줄로 보이지 않게 창(window)을 부드럽게
win = np.zeros((H, W), np.float32)
win[y0:y1, x0:x1] = 1.0
win = np.asarray(Image.fromarray((win * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(160))).astype(np.float32) / 255.0
win = np.clip((win - 0.5) * 2.0, 0, 1) * (win > 0)
# 캡처 둘레로 타원형으로 퍼지고, 왼쪽(글자 자리)으로 갈수록 사라짐
d = np.sqrt(((xx - pcx) / (sw * 0.95)) ** 2 + ((yy - pcy) / (sh * 0.55)) ** 2)
mask = np.clip(1.0 - d, 0, 1) ** 1.6
left = np.clip((xx - W * 0.40) / (W * 0.25), 0, 1)
mask *= 0.25 + 0.75 * left
mask *= win
bg = bg * (1 - mask[..., None] * 0.9) + amb * 1.05 * mask[..., None]
# 아주 옅은 비네트
v = np.sqrt(((xx - W / 2) / (W * 0.75)) ** 2 + ((yy - H / 2) / (H * 0.75)) ** 2)
bg *= (1 - np.clip(v - 0.55, 0, 1) * 0.55)[..., None]
img = Image.fromarray((np.clip(bg, 0, 1) * 255 + np.random.uniform(-1.2, 1.2, bg.shape)).clip(0, 255).astype(np.uint8))

# 게임 타이틀처럼 떠다니는 먼지 몇 개 (캡처 둘레만, 아주 옅게)
dust = Image.new("RGBA", (W, H), (0, 0, 0, 0))
dd = ImageDraw.Draw(dust)
rnd = random.Random(7)
for _ in range(46):
    x = rnd.gauss(pcx - 250, 620)
    y = rnd.uniform(H * 0.08, H * 0.92)
    if abs(x - pcx) < PHONE["w"] * PPI / 2 + 40 and abs(y - pcy) < PHONE["h"] * PPI / 2 + 40:
        continue
    r = rnd.uniform(1.6, 4.2)
    al = int(rnd.uniform(25, 80))
    dd.ellipse([x - r, y - r, x + r, y + r], fill=(234, 222, 200, al))
dust = dust.filter(ImageFilter.GaussianBlur(1.6))
img = Image.alpha_composite(img.convert("RGBA"), dust).convert("RGB")
img.save(OUT / "title_bg.jpg", quality=92)

# ---- 로고: 투명 여백 잘라냄 ----
logo = Image.open(LOGO).convert("RGBA")
bb = logo.getchannel("A").point(lambda v: 255 if v > 6 else 0).getbbox()
logo = logo.crop((bb[0] - 8, bb[1] - 8, bb[2] + 8, bb[3] + 8))
logo.save(OUT / "title_logo.png")
print("logo", logo.size)

# ---- 'Open it by feel.' (게임과 같은 글꼴·색: Cormorant Garamond Medium Italic, #D4A85A) ----
font = ImageFont.truetype(str(REPO / "app/fonts/CormorantGaramond-MediumItalic.ttf"), 260)
text = "Open it by feel."
spacing = 6
ws = [font.getlength(ch) for ch in text]
tw = int(sum(ws) + spacing * (len(text) - 1)) + 80
tag = Image.new("RGBA", (tw, 420), (0, 0, 0, 0))
td = ImageDraw.Draw(tag)
x = 40
for ch, w in zip(text, ws):
    td.text((x, 40), ch, font=font, fill=(212, 168, 90, 238))
    x += w + spacing
tag = tag.crop(tag.getchannel("A").getbbox())
pad = Image.new("RGBA", (tag.width + 24, tag.height + 24), (0, 0, 0, 0))
pad.paste(tag, (12, 12))
pad.save(OUT / "title_tagline.png")
print("tagline", pad.size)
