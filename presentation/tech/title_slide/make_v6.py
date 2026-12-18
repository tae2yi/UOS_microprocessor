"""V5 디자인 덱에서 표지(1쪽)만 게임 타이틀 화면에 맞춰 다시 꾸밈.
usage: python make_v6.py <v5_design.pptx> <assets dir> <out.pptx>
- 배경: 타이틀 그림을 흐리게 번진 어두운 그림 (title_bg.jpg)
- 왼쪽: 게임 로고(블렌더 4배 렌더) + 'Open it by feel.' + 한글 이름(◆ 게임 메뉴 선택 표시처럼 ◆) + 설명
- 오른쪽: 타이틀 화면 캡처를 화면 테두리(베젤) 안에
글자 내용은 그대로: 제목 'Silent Dial'은 로고 그림으로 (그림 대체 텍스트 'Silent Dial'), 본문 두 줄은 글자 그대로.
"""
import sys
from pathlib import Path

from lxml import etree
from PIL import ImageFont
from pptx import Presentation
from pptx.dml.color import RGBColor
from pptx.enum.shapes import MSO_SHAPE
from pptx.enum.text import MSO_ANCHOR, PP_ALIGN
from pptx.util import Emu, Inches, Pt

SRC, ASSETS, OUT = sys.argv[1], Path(sys.argv[2]), sys.argv[3]
A = "{http://schemas.openxmlformats.org/drawingml/2006/main}"
P = "{http://schemas.openxmlformats.org/presentationml/2006/main}"
R = "{http://schemas.openxmlformats.org/officeDocument/2006/relationships}"
E = 914400

INK, DIM, BRASS = "EAE4D6", "8E8A82", "D4A85A"      # 게임 Overlay.java 색
TEXT2 = "B9B3A6"
PHONE = dict(x=8.64, y=0.60, w=3.94, h=6.30)        # make_title_assets.py와 같은 값
CX = 4.35                                            # 왼쪽 글자 묶음 가운데

prs = Presentation(SRC)
s = prs.slides[0]
names = [sh.name for sh in s.shapes]
print("slide1 before:", names)


def strip_style(sh):
    st = sh._element.find(P + "style")
    if st is not None:
        sh._element.remove(st)


def round_corners(sh, radius_in):
    geom = sh._element.find(f".//{A}prstGeom")
    geom.set("prst", "roundRect")
    for c in list(geom):
        geom.remove(c)
    av = etree.SubElement(geom, A + "avLst")
    gd = etree.SubElement(av, A + "gd")
    gd.set("name", "adj")
    gd.set("fmla", "val %d" % int(min(50000, radius_in / (min(sh.width, sh.height) / E) * 100000)))


def place(sh, x, y, w, h):
    sh.left, sh.top, sh.width, sh.height = Inches(x), Inches(y), Inches(w), Inches(h)


# ---- 정리: V5의 다이얼 아이콘, 제목 글상자(로고 그림으로 바뀜) ----
title_ph = body_ph = shot = None
for sh in list(s.shapes):
    if sh.name == "dial icon":
        sh._element.getparent().remove(sh._element)
    elif sh.is_placeholder and "TITLE" in str(sh.placeholder_format.type):
        title_ph = sh
    elif sh.is_placeholder:
        body_ph = sh
    elif sh.shape_type == 13:
        shot = sh
assert title_ph is not None and body_ph is not None and shot is not None
assert title_ph.text_frame.text.strip() == "Silent Dial", title_ph.text_frame.text
title_ph._element.getparent().remove(title_ph._element)

# ---- 배경 그림 ----
_, rid = s.part.get_or_add_image_part(str(ASSETS / "title_bg.jpg"))
cSld = s._element.find(P + "cSld")
old = cSld.find(P + "bg")
if old is not None:
    cSld.remove(old)
bg = etree.fromstring(
    f'<p:bg xmlns:p="{P[1:-1]}" xmlns:a="{A[1:-1]}" xmlns:r="{R[1:-1]}"><p:bgPr>'
    f'<a:blipFill dpi="0" rotWithShape="1"><a:blip r:embed="{rid}"/><a:srcRect/><a:stretch><a:fillRect/></a:stretch></a:blipFill>'
    f'<a:effectLst/></p:bgPr></p:bg>')
cSld.insert(0, bg)

# ---- 오른쪽: 화면 캡처 + 베젤 ----
pad = 0.075
bez = s.shapes.add_shape(MSO_SHAPE.ROUNDED_RECTANGLE, Inches(PHONE["x"] - pad), Inches(PHONE["y"] - pad),
                         Inches(PHONE["w"] + 2 * pad), Inches(PHONE["h"] + 2 * pad))
strip_style(bez)
bez.name = "screen bezel"
round_corners(bez, 0.2)
bez.fill.solid()
bez.fill.fore_color.rgb = RGBColor(0x06, 0x07, 0x09)
bez.line.color.rgb = RGBColor(0x34, 0x39, 0x42)
bez.line.width = Pt(0.75)
etree.SubElement(bez._element.spPr, A + "effectLst").append(etree.fromstring(
    f'<a:outerShdw xmlns:a="{A[1:-1]}" blurRad="635000" dist="0" dir="0" algn="ctr" rotWithShape="0">'
    f'<a:srgbClr val="000000"><a:alpha val="75000"/></a:srgbClr></a:outerShdw>'))
place(shot, PHONE["x"], PHONE["y"], PHONE["w"], PHONE["h"])
round_corners(shot, 0.13)
ln = shot._element.spPr.find(A + "ln")
if ln is not None:
    shot._element.spPr.remove(ln)
tree = s.shapes._spTree
tree.remove(bez._element)
shot._element.addprevious(bez._element)              # 베젤은 캡처 바로 뒤

# ---- 왼쪽: 로고 + 한 줄 ----
LOGO_W = 6.1
logo_path = ASSETS / "title_logo.png"
from PIL import Image  # noqa: E402

lw, lh = Image.open(logo_path).size
logo_h = LOGO_W * lh / lw
y = 2.25
logo = s.shapes.add_picture(str(logo_path), Inches(CX - LOGO_W / 2), Inches(y), Inches(LOGO_W), Inches(logo_h))
logo.name = "title logo"
logo._element.find(f".//{P}cNvPr").set("descr", "Silent Dial")
y += logo_h + 0.20

TAG_W = 2.35
tw, th = Image.open(ASSETS / "title_tagline.png").size
tag_h = TAG_W * th / tw
tag = s.shapes.add_picture(str(ASSETS / "title_tagline.png"), Inches(CX - TAG_W / 2), Inches(y), Inches(TAG_W), Inches(tag_h))
tag.name = "tagline"
tag._element.find(f".//{P}cNvPr").set("descr", "Open it by feel.")
y += tag_h + 0.62

# ---- 본문 두 줄 (글자 그대로, 꾸밈만) ----
place(body_ph, CX - 3.65, y, 7.3, 1.15)
tf = body_ph.text_frame
tf.margin_left = tf.margin_right = tf.margin_top = tf.margin_bottom = 0
tf.vertical_anchor = MSO_ANCHOR.TOP
tf.word_wrap = True
paras = tf.paragraphs
assert len(paras) == 2, [p.text for p in paras]
NAME_PT, NAME_SPC, DESC_PT = 16, 4.0, 20
for i, p in enumerate(paras):
    p.alignment = PP_ALIGN.CENTER
    pPr = p._p.get_or_add_pPr()
    for k in ("marL", "indent"):
        pPr.set(k, "0")
    for c in list(pPr):
        if c.tag in (A + "lnSpc", A + "spcBef", A + "spcAft", A + "buNone", A + "buChar", A + "buAutoNum"):
            pPr.remove(c)
    etree.SubElement(pPr, A + "lnSpc").append(etree.fromstring(f'<a:spcPct xmlns:a="{A[1:-1]}" val="100000"/>'))
    etree.SubElement(pPr, A + "spcBef").append(etree.fromstring(f'<a:spcPts xmlns:a="{A[1:-1]}" val="{0 if i == 0 else 1100}"/>'))
    etree.SubElement(pPr, A + "buNone")
    for r in p.runs:
        r.font.size = Pt(NAME_PT if i == 0 else DESC_PT)
        r.font.bold = i == 0
        r.font.color.rgb = RGBColor.from_string(INK if i == 0 else TEXT2)
        rPr = r._r.get_or_add_rPr()
        if i == 0:
            rPr.set("spc", str(int(NAME_SPC * 100)))
        elif "spc" in rPr.attrib:
            del rPr.attrib["spc"]

# ◆ 사일런트 다이얼 ◆ — 게임 메뉴에서 고른 줄 표시와 같은 황동 마름모 (글자 폭은 맑은 고딕 굵게로 잼)
name = paras[0].text
f = ImageFont.truetype(r"C:\Windows\Fonts\malgunbd.ttf", 1000)
name_w = (f.getlength(name) / 1000 * NAME_PT + NAME_SPC * (len(name) - 1)) / 72
line_mid = y + NAME_PT / 72 * 0.68
D = 0.085
for side in (-1, 1):
    dx = CX + side * (name_w / 2 + 0.26) - D / 2
    dm = s.shapes.add_shape(MSO_SHAPE.DIAMOND, Inches(dx), Inches(line_mid - D / 2), Inches(D), Inches(D))
    strip_style(dm)
    dm.name = "diamond"
    dm.fill.solid()
    dm.fill.fore_color.rgb = RGBColor.from_string(BRASS)
    dm.line.fill.background()

print("slide1 after:", [sh.name for sh in s.shapes])
prs.save(OUT)
print("saved", OUT)
