"""사용자가 고친 V4에 디자인만 입혀 V5. 내용(글·그림·순서)은 그대로.
usage: python make_v5.py <user_v4.pptx> <out_v5.pptx>

- 테마: 카드 바탕(lt2)·옅은 테두리(accent6)만 조금 정리
- 어두운 장 (표지 · 시연 · 감사합니다): 배경 14171D, 글자 흰색/회색, 황동색 다이얼 아이콘
- 본문 레이아웃: 왼쪽 아래 작은 다이얼 아이콘 + SILENT DIAL (쪽 번호는 오른쪽 아래 그대로)
- 카드: 둥근 모서리, 테두리 없음 / 게임 화면 사진: 둥근 모서리
"""
import copy
import sys

from lxml import etree
from pptx import Presentation
from pptx.dml.color import RGBColor
from pptx.enum.dml import MSO_THEME_COLOR
from pptx.enum.shapes import MSO_CONNECTOR, MSO_SHAPE
from pptx.enum.text import MSO_ANCHOR, PP_ALIGN
from pptx.opc.constants import RELATIONSHIP_TYPE as RT
from pptx.util import Emu, Inches, Pt

SRC, OUT = sys.argv[1], sys.argv[2]
A = "{http://schemas.openxmlformats.org/drawingml/2006/main}"
P = "{http://schemas.openxmlformats.org/presentationml/2006/main}"
E = 914400

DARK_BG = RGBColor(0x14, 0x17, 0x1D)
WHITE = "FFFFFF"
SOFT = "A8AFBA"      # 어두운 장의 보조 글자
DIM = "6E7685"       # 어두운 장의 쪽 번호
BRASS = RGBColor(0xC9, 0xA4, 0x5C)
RUST = RGBColor(0xB4, 0x58, 0x1C)

prs = Presentation(SRC)
slides = list(prs.slides)
layouts = {l.name: l for l in prs.slide_layouts}

# ---------------- 테마 색 ----------------
master = prs.slide_master
theme = master.part.part_related_by(RT.THEME)
xml = theme.blob.decode("utf-8")
for old, new in (('<a:lt2><a:srgbClr val="F2F2F2"/>', '<a:lt2><a:srgbClr val="F3F4F6"/>'),
                 ('<a:accent6><a:srgbClr val="C9CED8"/>', '<a:accent6><a:srgbClr val="E1E4EA"/>'),
                 ('name="Silent Dial Draft"', 'name="Silent Dial"')):
    xml = xml.replace(old, new)
theme._blob = xml.encode("utf-8")


# ---------------- 도우미 ----------------
def strip_style(sh):
    """add_shape가 붙이는 테마 스타일(그림자 등)을 떼고 색은 직접 준다."""
    st = sh._element.find(P + "style")
    if st is not None:
        sh._element.remove(st)


def dial_icon(shapes, x, y, d, color, line_pt):
    """다이얼 아이콘: 고리 + 위쪽 눈금 + 가운데 점. 도형 셋을 묶어 돌려줌."""
    ring = shapes.add_shape(MSO_SHAPE.OVAL, Inches(x), Inches(y), Inches(d), Inches(d))
    strip_style(ring)
    ring.fill.background()
    ring.line.color.rgb = color
    ring.line.width = Pt(line_pt)
    cx = x + d / 2
    tick = shapes.add_connector(MSO_CONNECTOR.STRAIGHT, Inches(cx), Inches(y + d * 0.14), Inches(cx), Inches(y + d * 0.36))
    strip_style(tick)
    tick.line.color.rgb = color
    tick.line.width = Pt(line_pt)
    dot_d = d * 0.2
    dot = shapes.add_shape(MSO_SHAPE.OVAL, Inches(cx - dot_d / 2), Inches(y + d / 2 - dot_d / 2), Inches(dot_d), Inches(dot_d))
    strip_style(dot)
    dot.fill.solid()
    dot.fill.fore_color.rgb = color
    dot.line.fill.background()
    grp = shapes.add_group_shape([ring, tick, dot])
    grp.name = "dial icon"
    return grp


def round_corners(sh, radius_in):
    geom = sh._element.find(f".//{A}prstGeom")
    geom.set("prst", "roundRect")
    for c in list(geom):
        geom.remove(c)
    av = etree.SubElement(geom, A + "avLst")
    gd = etree.SubElement(av, A + "gd")
    adj = int(min(50000, radius_in / (min(sh.width, sh.height) / E) * 100000))
    gd.set("name", "adj")
    gd.set("fmla", f"val {adj}")


def set_fill(rpr, hex_):
    for f in rpr.findall(A + "solidFill"):
        rpr.remove(f)
    sf = etree.Element(A + "solidFill")
    etree.SubElement(sf, A + "srgbClr").set("val", hex_)
    # solidFill은 rPr 자식 중 ln 다음, latin/ea 앞이어야 함
    ln = rpr.find(A + "ln")
    if ln is not None:
        ln.addnext(sf)
    else:
        rpr.insert(0, sf)


def make_dark(slide):
    bg = slide.background.fill
    bg.solid()
    bg.fore_color.rgb = DARK_BG
    for sh in slide.shapes:
        if not sh.has_text_frame:
            continue
        is_num = sh.is_placeholder and sh.placeholder_format.type is not None and "SLIDE_NUMBER" in str(sh.placeholder_format.type)
        for rpr in sh._element.iter(A + "rPr", A + "endParaRPr"):
            was = rpr.find(f"{A}solidFill/{A}schemeClr")
            muted = was is not None and was.get("val") in ("tx2", "dk2")
            set_fill(rpr, DIM if is_num else SOFT if muted else WHITE)


def text_of(sh):
    return sh.text_frame.text if sh.has_text_frame else ""


# ---------------- 레이아웃 ----------------
for name in ("TITLE", "SECTION"):
    f = layouts[name].background.fill
    f.solid()
    f.fore_color.rgb = DARK_BG

# 본문 레이아웃 바닥글: 다이얼 아이콘 + SILENT DIAL (도형은 임시로 2쪽에 만들어 레이아웃으로 옮김)
content = layouts["CONTENT"]
tmp = slides[1]
icon = dial_icon(tmp.shapes, 0.5, 7.06, 0.2, RUST, 1.25)
tb = tmp.shapes.add_textbox(Inches(0.78), Inches(7.01), Inches(2.0), Inches(0.3))
tb.name = "footer mark"
tf = tb.text_frame
tf.margin_left = tf.margin_right = tf.margin_top = tf.margin_bottom = 0
tf.vertical_anchor = MSO_ANCHOR.MIDDLE
r = tf.paragraphs[0].add_run()
r.text = "SILENT DIAL"
r.font.size = Pt(9)
r.font.bold = True
r.font.color.theme_color = MSO_THEME_COLOR.TEXT_2
r._r.get_or_add_rPr().set("spc", "200")
lay_tree = content.shapes._spTree
for el in (icon._element, tb._element):
    el.getparent().remove(el)
    lay_tree.append(el)

# ---------------- 어두운 장 ----------------
s_title, s_demo, s_end = slides[0], slides[9], slides[12]
assert "Silent Dial" in text_of(s_title.shapes[0]) or any("Silent Dial" in text_of(s) for s in s_title.shapes)
assert any("시연" in text_of(s) for s in s_demo.shapes)
assert any("감사합니다" in text_of(s) for s in s_end.shapes)

# 감사합니다 장: 본문 레이아웃 → 구역(SECTION) 레이아웃 (바닥글 없이 어둡게)
for rel in s_end.part.rels.values():
    if rel.reltype == RT.SLIDE_LAYOUT:
        rel._target = layouts["SECTION"].part

for s in (s_title, s_demo, s_end):
    make_dark(s)

# 표지: '사일런트 다이얼'은 황동색, 표지 그림은 둥근 모서리 + 옅은 테두리, 제목 위에 다이얼 아이콘
for sh in s_title.shapes:
    if sh.has_text_frame:
        for run in sh._element.iter(A + "r"):
            if "사일런트" in "".join(run.itertext()):
                set_fill(run.find(A + "rPr"), "C9A45C")
    if sh.shape_type == 13:
        round_corners(sh, 0.12)
        sh.line.color.rgb = RGBColor(0x2C, 0x32, 0x3C)
        sh.line.width = Pt(1)
title_box = [sh for sh in s_title.shapes if "Silent Dial" in text_of(sh)][0]
dial_icon(s_title.shapes, 0.5, title_box.top / E - 0.35, 0.5, BRASS, 2.25)

# 시연 · 감사합니다: 가운데 글자 위에 다이얼 아이콘
for s in (s_demo, s_end):
    t = [sh for sh in s.shapes if sh.is_placeholder and "TITLE" in str(sh.placeholder_format.type)][0]
    d = 0.55
    dial_icon(s.shapes, 13.333 / 2 - d / 2, t.top / E - 0.55, d, BRASS, 2.25)

# ---------------- 본문 장 ----------------
SHOT = ("title screen", "story_", "play_", "hq_", "leaderboard", "rt3d drill", "rt3d dial", "rt3d characters")
for s in slides:
    if s in (s_title, s_demo, s_end):
        continue
    for sh in s.shapes:
        if sh.shape_type == 13 and sh.name.startswith(SHOT):
            round_corners(sh, 0.07)
        if sh.name.startswith("box "):            # 5쪽 카드
            round_corners(sh, 0.14)
            sh.line.fill.background()
        if sh.has_text_frame:                       # 검정으로 박힌 글자는 테마 글자색으로
            for c in sh._element.iter(A + "srgbClr"):
                if c.get("val") == "000000":
                    c.tag = A + "schemeClr"
                    c.set("val", "tx1")

# 바닥글 자리(7.0" 아래)까지 내려온 묶음은 위쪽 기준으로 조금 줄여 띄움 (11쪽 사진 12장)
FOOT_TOP = 6.86
for s in slides:
    if s in (s_title, s_demo, s_end):
        continue
    body = [sh for sh in s.shapes if not sh.is_placeholder]
    if not body:
        continue
    # 1) 글상자는 틀만 바닥글 위까지 줄임 (글은 위쪽 정렬이라 자리 그대로) — 많이 줄어야 하면 2)로
    for sh in body:
        if sh.has_text_frame and sh.shape_type == 17:
            y, h = sh.top / E, sh.height / E
            if y + h > FOOT_TOP and (FOOT_TOP - y) >= 0.6 * h:
                sh.height = Emu(int((FOOT_TOP - y) * E))
    # 2) 그래도 넘치면 (11쪽 사진 12장) 묶음 전체를 위쪽 기준으로 줄임
    top = min(sh.top for sh in body) / E
    bottom = max(sh.top + sh.height for sh in body) / E
    if bottom <= FOOT_TOP:
        continue
    k = (FOOT_TOP - top) / (bottom - top)
    left = min(sh.left for sh in body) / E
    right = max(sh.left + sh.width for sh in body) / E
    cx = (left + right) / 2
    for sh in body:
        x, y, w, h = sh.left / E, sh.top / E, sh.width / E, sh.height / E
        sh.left = Emu(int((cx + (x - cx) * k) * E)); sh.top = Emu(int((top + (y - top) * k) * E))
        sh.width = Emu(int(w * k * E)); sh.height = Emu(int(h * k * E))
    print("fit above footer: slide", slides.index(s) + 1, round(k, 3))

prs.save(OUT)
print("saved", OUT)
