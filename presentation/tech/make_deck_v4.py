"""사용자가 고친 V2 위에 V4: 5쪽 사진 배치, 그래픽 두 장(미리 굽기 / 실시간 3D)으로 재구성.
usage: python make_v3.py <user_v2.pptx> <out_v3.pptx> <presentation dir>"""
import copy
import sys

from lxml import etree
from pptx import Presentation
from pptx.util import Emu, Inches, Pt

SRC, OUT, PRES = sys.argv[1], sys.argv[2], sys.argv[3]
E = 914400
A = "{http://schemas.openxmlformats.org/drawingml/2006/main}"
P = "{http://schemas.openxmlformats.org/presentationml/2006/main}"
prs = Presentation(SRC)
slides = list(prs.slides)


def find(slide, prefix):
    for sh in slide.shapes:
        if sh.name.startswith(prefix):
            return sh
    raise KeyError(prefix)


def place(sh, x, y, w=None, h=None):
    sh.left, sh.top = Emu(int(x * E)), Emu(int(y * E))
    if w is not None:
        sh.width = Emu(int(w * E))
    if h is not None:
        sh.height = Emu(int(h * E))


def set_lines(txBody, lines, size=None):
    """첫 문단의 pPr·첫 런의 rPr을 본으로 문단을 다시 만듦. lines 항목은 str 또는 [(text, bold)]."""
    ps = txBody.findall(A + "p")
    tpl_p = ps[0]
    tpl_ppr = tpl_p.find(A + "pPr")
    tpl_rpr = tpl_p.find(A + "r").find(A + "rPr")
    for p in ps:
        txBody.remove(p)
    for line in lines:
        runs = [(line, False)] if isinstance(line, str) else line
        p = etree.SubElement(txBody, A + "p")
        if tpl_ppr is not None:
            p.append(copy.deepcopy(tpl_ppr))
        for text, bold in runs:
            r = etree.SubElement(p, A + "r")
            rpr = copy.deepcopy(tpl_rpr)
            rpr.set("lang", "ko-KR")
            if size:
                rpr.set("sz", str(int(size * 100)))
            if bold:
                rpr.set("b", "1")
            elif "b" in rpr.attrib:
                del rpr.attrib["b"]
            r.append(rpr)
            etree.SubElement(r, A + "t").text = text
        end = etree.SubElement(p, A + "endParaRPr")
        end.set("lang", "ko-KR")
        if size:
            end.set("sz", str(int(size * 100)))


def img_ratio(sh):
    w, h = sh.image.size
    return w / h


# ---------------- 5쪽: 카드 안에 사진 두 장씩 ----------------
s5 = slides[4]
CARD_Y, CARD_H = 1.35, 5.5
PIC_H, PIC_BOTTOM, GAP = 2.6, CARD_Y + CARD_H - 0.25, 0.15
for name in ("진동", "그래픽", "네트워크"):
    box = find(s5, "box " + name)
    bx = box.left / E
    place(box, bx, CARD_Y, None, CARD_H)
    place(find(s5, "head " + name), bx + 0.3, CARD_Y + 0.2, None, 0.6)
    place(find(s5, "items " + name), bx + 0.3, CARD_Y + 0.85, None, 1.6)
    # 이 카드 안의 사진 (지금 x로 판단, 왼쪽→오른쪽 순서 유지)
    pics = sorted([sh for sh in s5.shapes if sh.shape_type == 13 and bx - 0.2 <= sh.left / E <= bx + 3.84],
                  key=lambda sh: sh.left)
    assert len(pics) == 2, (name, [p.name for p in pics])
    ws = [PIC_H * img_ratio(p) for p in pics]
    total = sum(ws) + GAP
    x = bx + (3.84 - total) / 2
    for p, w in zip(pics, ws):
        place(p, x, PIC_BOTTOM - PIC_H, w, PIC_H)
        x += w + GAP
s5.notes_slide.notes_text_frame.text = s5.notes_slide.notes_text_frame.text.replace(
    "다음 세 장이 각 칸의 자세한 그림.", "다음 장부터 각 칸의 자세한 그림 (그래픽은 두 장: (1) 미리 굽기 · (2) 실시간 3D).")

# ---------------- 그래픽 두 장 공통 ----------------
def clone(slide, src_sh, name, x, y, w, h, lines, size=None):
    el = copy.deepcopy(src_sh._element)
    slide.shapes._spTree.append(el)
    cnv = el.find(f".//{P}cNvPr")
    cnv.set("id", str(max(int(c.get("id")) for c in slide.shapes._spTree.iter(f"{P}cNvPr")) + 1))
    cnv.set("name", name)
    sh = [s for s in slide.shapes if s._element is el][0]
    place(sh, x, y, w, h)
    set_lines(el.find(f"{P}txBody"), lines, size)
    return sh


SUB_SRC = find(slides[2], "subtitle")
CONTENT_Y = 1.75

# ---------------- 7쪽: 그래픽 (1) 저택은 미리 굽기 ----------------
s7 = slides[6]
title7 = find(s7, "Text 0")
set_lines(title7.text_frame._txBody, ["기술적 특징 ② 그래픽 (1) 저택은 미리 굽기"])
clone(s7, SUB_SRC, "subtitle", 0.5, 1.1, 12.33, 0.45,
      ["움직이지 않는 방은 PC(블렌더)에서 한 번 굽고, 보드는 손전등 빛과 그림자만 계산"])
IMG_W = 7.6
baked = find(s7, "05_gfx_baked_layers")
bh = IMG_W / img_ratio(baked)
place(baked, 0.5, CONTENT_Y, IMG_W, bh)
old_perf = find(s7, "06_gfx_perf")
old_perf._element.getparent().remove(old_perf._element)
perf = s7.shapes.add_picture(PRES + "/tech/06_gfx_perf_wide.png", Inches(0.5), Inches(CONTENT_Y + bh + 0.3), width=Inches(12.33))
perf.name = "06_gfx_perf.png"
perf._element.find(f".//{P}cNvPr").set("descr", "보드 실측 성능과 최적화")
pts = find(s7, "points")
place(pts, 8.4, CONTENT_Y, 12.83 - 8.4, bh)
for t_el in pts._element.iter(A + "t"):   # 숫자와 단위가 줄에서 떨어지지 않게
    t_el.text = t_el.text.replace(" ms", "\u00a0ms").replace(" fps", "\u00a0fps")
for pp in pts._element.iter(A + "spcPts"):
    pp.set("val", "1200")
nt = s7.notes_slide.notes_text_frame
lines = [l for l in nt.text.split("\n") if not l.startswith("덧붙이기: 3D 캐릭터")]
lines += ["덧붙이기: 그리는 동안 메모리를 새로 잡지 않음 (GC 한 번에 10~14ms 멈추는 것 방지).",
          "다음 장: 움직이는 금고와 캐릭터만 실시간 3D."]
nt.text = "\n".join(lines)

# ---------------- 새 장: 그래픽 (2) 금고 · 캐릭터는 실시간 3D ----------------
ns = prs.slides.add_slide(s7.slide_layout)
for ph in list(ns.placeholders):  # 레이아웃에서 따라온 자리 표시자는 지우고 7쪽 것을 복사
    ph._element.getparent().remove(ph._element)
ns.shapes._spTree.append(copy.deepcopy(title7._element))
set_lines(find(ns, "Text 0").text_frame._txBody, ["기술적 특징 ② 그래픽 (2) 금고 · 캐릭터는 실시간 3D"])
ns.shapes._spTree.append(copy.deepcopy(find(s7, "Slide Number")._element))
clone(ns, SUB_SRC, "subtitle", 0.5, 1.1, 12.33, 0.45,
      ["모양·색은 블렌더에서 굽고, 움직임과 빛은 보드 GPU가 매 프레임 계산 (OpenGL ES 2.0)"])

G = PRES + "/gameplay/"
cols = [
    (G + "play_05_drill.gif", "drill", "드릴",
     ["다이얼로 맞춘 세기에 따라 드릴이 파고들고 날 도는 속도가 바뀜", "불티·쇳가루·연기는 미리 만든 입자"]),
    (G + "play_09_dial.gif", "dial", "다이얼",
     ["보드 다이얼을 돌린 만큼 3D 다이얼이 같이 돎", "단계마다 카메라가 부드럽게 옮겨 감 (드릴 → 입김 → 철사 → 다이얼)"]),
    (PRES + "/tech/08_characters_3d.png", "characters", "캐릭터 (도둑 · 경비원)",
     ["리깅·동작은 블렌더에서 키프레임으로 구움", "보드는 키프레임 사이를 섞어 그리고, 가구 뒤 가림·손전등 그림자까지 계산"]),
]
MEDIA_H = 3.35
head_src, items_src = find(s5, "head 진동"), find(s5, "items 진동")
for i, (path, key, head, items) in enumerate(cols):
    cx = 0.5 + i * (3.84 + 0.405)
    pic = ns.shapes.add_picture(path, Inches(cx), Inches(CONTENT_Y), height=Inches(MEDIA_H))
    if pic.width > Inches(3.84):
        r = pic.height / pic.width
        pic.width = Inches(3.84); pic.height = Emu(int(Inches(3.84) * r))
    pic.name = "rt3d " + key
    pic._element.find(f".//{P}cNvPr").set("descr", head)
    clone(ns, head_src, "rt3d head " + key, cx, CONTENT_Y + MEDIA_H + 0.15, 3.84, 0.45, [[(head, True)]], size=20)
    clone(ns, items_src, "rt3d items " + key, cx, CONTENT_Y + MEDIA_H + 0.7, 3.84, 1.25, items, size=14)

_tree = ns.notes_slide.shapes._spTree  # 노트 마스터에 자리 표시자가 없어 7쪽 노트 모양을 복사
for _el in list(_tree)[2:]:
    _tree.remove(_el)
for _sh in s7.notes_slide.shapes:
    _tree.append(copy.deepcopy(_sh._element))
ns.notes_slide.notes_text_frame.text = "\n".join([
    "한 줄 요약: 앞 장의 방은 그림을 통째로 구웠고, 여기는 3D 모델을 매 프레임 그림. 단 모양·색·캐릭터 동작은 블렌더에서 미리 만들어 둠.",
    "1. 드릴: 메인 금고는 부품 16개로 나눈 3D 모델 하나 (safe_main.sds). 드릴·날도 그 부품. 가운데 버튼을 누르면 드릴이 붙고(떼면 3.5cm 물러남), "
    "다이얼로 맞춘 세기가 적정 구간보다 낮음/안/높음이면 날이 14/55/75로 돌고 관통하면 300. 진행만큼 최대 2cm 파고들고 관통 순간 2.4cm 쑥. 흔들림·과열 색도 매 프레임.",
    "2. 다이얼: 보드 가변저항 값 → 3D 다이얼 각도 (스프링처럼 한 번 살짝 지나쳤다 멈춤). 단계(드릴 → 입김 → 철사 → 다이얼 → 열림)가 바뀌면 카메라가 부드럽게 옮겨 감. "
    "빛은 화소 셰이더 하나 = 구운 색 × (주변광 + 손전등 + 금고 안 따뜻한 빛) + 광택. 프레임당 드로우콜 14번 안쪽.",
    "3. 캐릭터: MakeHuman 몸 + 직접 만든 후드·배낭·정모·손전등 (도둑 6,560 / 경비원 6,088 삼각형). 뼈 풀기·스키닝은 블렌더에서 끝내고 키프레임마다 꼭짓점을 통째로 저장(자체 형식 SDM). "
    "보드에는 뼈대가 없고, 정점 셰이더가 키프레임 둘을 섞음(동작이 바뀔 때는 두 동작도 섞음). 그래도 그림이 아닌 3D 모델이라 방 깊이와 비교해 가구 뒤에 가려지고 손전등 그림자도 드리움.",
    "참고: 작은 금고는 닫힘·열림 2D 그림을 바꿔 끼우는 방식. 메인 금고도 3D를 못 띄우면 2D 그림으로 그림.",
    "덧붙이기: android.opengl.Matrix는 CheckJNI 때문에 6배 느려서 행렬은 Java로 직접 계산.",
    "사진: 왼쪽·가운데는 실제 게임 화면 GIF, 오른쪽은 게임에 들어간 모델 파일을 블렌더로 다시 읽어 그린 것 (앞·옆·뒤·게임 카메라).",
])

# 새 장을 7쪽 바로 뒤로
sldIdLst = prs.slides._sldIdLst
ids = list(sldIdLst)
new_el = ids[-1]
sldIdLst.remove(new_el)
sldIdLst.insert(7, new_el)
# 구역 목록에도 7쪽 뒤에 넣기
pres_el = prs.part._element
s7_id = ids[6].get("id")
P14 = "{http://schemas.microsoft.com/office/powerpoint/2010/main}"
for sid in pres_el.iter(P14 + "sldId"):
    if sid.get("id") == s7_id:
        new = copy.deepcopy(sid); new.set("id", new_el.get("id"))
        sid.addnext(new)
        print("section updated")
        break
prs.save(OUT)
print("saved", OUT)
