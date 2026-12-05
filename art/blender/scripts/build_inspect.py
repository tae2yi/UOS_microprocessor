"""조사 물건 확대 그림 (interface-contract §3.4, §4.3).

    blender -b --factory-startup -P art/blender/scripts/build_inspect.py -- [id ...] [--samples 96]
        → art/render/obj_<id>.png        800×1280 RGB, 먼지 없는 상태, 힌트 글씨 자리는 비워 둠
        → art/render/obj_<id>_dust.png   800×1280 RGBA, 먼지만 (inspect_dust 물건만)
        → art/inspect/inspect.csv        힌트 글씨 자리 (아래 HINTS 표에서 그대로 씀)
        → art/blender/inspect.blend      장면마다 하나 (참고용)

- 카메라는 표면을 정면으로 내려다보는 정사영이고 1px = 1mm 입니다. 화면 가운데 (400, 640) 이 월드 원점.
  그래서 힌트 자리 사각형을 픽셀로 정하면 그대로 장면 좌표가 되고, 그 자리의 종이·판도 같은 값으로 놓습니다.
- rotate_deg 는 **양수 = 화면에서 시계 방향** (Android Canvas.rotate 와 같은 방향). 사각형 가운데를 중심으로 돕니다.
- 먼지 레이어: 표면 바로 위의 먼지 판만 보이게 하고 나머지 물체는 holdout(투명하게 뚫음)으로 렌더합니다.
  깨끗한 그림 위에 먼지 레이어를 얹으면 먼지 쌓인 모습이 됩니다. 표면 전체는 알파 0.3~0.6 이라 물건 모양이 비치고,
  힌트 자리 위에는 가장자리가 부드러운 두꺼운 먼지가 한 겹 더 있어 합친 알파가 0.95 이상 (글씨가 보이지 않음).
"""

import argparse
import csv
import math
import os
import random
import sys

import bpy

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_rooms as R  # noqa: E402  (box, cyl, 재질 도우미)
import build_safe as BS  # noqa: E402  (prism, circle: 홈 있는 손잡이)
import render  # noqa: E402

REPO = render.REPO
W, H = 800, 1280

# 경비원 책상의 휴대용 무전기 (이슈 #33). 화면 픽셀 기준 몸통 가운데와 기울기(화면 시계 방향 +, 도).
# 표시창은 비워 두고 앱이 주파수 숫자를 그립니다: 표시창 사각형이 곧 inspect.csv 의 힌트 자리 (style lcd).
RADIO = (430, 700, -5)
RADIO_LCD = (0, -175, 224, 96)         # 몸통 가운데 기준 표시창 가운데 (dx, dy) 와 크기 (px)


def radio_xy(dx, dy):
    """무전기 로컬 오프셋 (px, 화면 아래가 +) → 화면 픽셀."""
    cx, cy, rot = RADIO
    a = math.radians(rot)
    return cx + dx * math.cos(a) - dy * math.sin(a), cy + dx * math.sin(a) + dy * math.cos(a)


def radio_lcd_hint():
    dx, dy, w, h = RADIO_LCD
    cx, cy = radio_xy(dx, dy)
    return (int(round(cx - w / 2)), int(round(cy - h / 2)), w, h, RADIO[2], "lcd", False)


# id: (hint_x, hint_y, hint_w, hint_h, rotate_deg, style, 먼지 있음)
HINTS = {
    "workbench":    (230, 560, 340, 130, -4, "scratch", True),
    "c_photo":      (420, 870, 280, 120, 6, "pencil", True),
    "c_clock":      (265, 805, 270, 60, 0, "scratch", True),
    "w_toolchest":  (170, 760, 460, 140, -2, "chalk", True),
    "s_calendar":   (220, 600, 360, 130, -3, "pencil", True),
    "v_portrait":   (275, 1045, 250, 50, 0, "scratch", True),
    "c_guard_desk": radio_lcd_hint(),      # 무전기 표시창 (아래 RADIO)
    "s_crate_note": (220, 560, 360, 200, 5, "pencil", False),
}
HINT_PAD, HINT_SOFT = 80, 60     # 두꺼운 먼지 판: 힌트 자리보다 80px 크고, 바깥 60px 에서 옅어짐 (안쪽 20px 여유)
INSPECT_HEADER = ["id", "hint_x", "hint_y", "hint_w", "hint_h", "rotate_deg", "style"]


def X(px):
    return (px - W / 2) / 1000.0


def Y(py):
    return (H / 2 - py) / 1000.0


def S(px):
    return px / 1000.0


def pbox(l, t, r, b, z0, z1, m, bevel=0.002, name="box"):
    """픽셀 사각형 (왼, 위, 오른, 아래) 로 상자."""
    return R.box(X(l), Y(b), z0, X(r), Y(t), z1, m, bevel, name)


def rbox(cx, cy, w, h, z0, z1, m, rot_deg=0.0, bevel=0.002, name="rbox"):
    """가운데 (cx, cy) 픽셀, 크기 w×h 픽셀, 화면 시계 방향 rot_deg 로 돌린 상자."""
    ob = R.box(-S(w) / 2, -S(h) / 2, z0, S(w) / 2, S(h) / 2, z1, m, bevel, name)
    ob.location = (X(cx), Y(cy), 0)
    ob.rotation_euler = (0, 0, -math.radians(rot_deg))
    return ob


def pcyl(cx, cy, r_px, z0, z1, m, n=40, name="cyl"):
    return R.cyl(X(cx), Y(cy), S(r_px), z0, z1, m, n, name=name)


def hint_box(hid, z0, z1, m, pad=20, name="hint_surface"):
    """힌트 자리보다 pad 만큼 큰 판 (종이·명판 등)."""
    x, y, w, h, rot, _, _ = HINTS[hid]
    return rbox(x + w / 2, y + h / 2, w + 2 * pad, h + 2 * pad, z0, z1, m, rot, 0.001, name)


# ---------------------------------------------------------------- 먼지

def dust_material(lo=0.50, hi=0.80, name="dust", edge_soft=None):
    """먼지 재질: 큰 얼룩 노이즈로 알파 lo~hi.
    edge_soft=(sx, sy) 를 주면 판 가장자리에서 Generated 좌표로 sx, sy 만큼 안쪽까지 옅어짐(힌트 자리용)."""
    m = bpy.data.materials.new(name)
    if m.node_tree is None:
        m.use_nodes = True
    nt = m.node_tree
    out = nt.nodes["Material Output"]
    bsdf = nt.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = (0.30, 0.28, 0.25, 1)
    bsdf.inputs["Roughness"].default_value = 1.0
    tr = nt.nodes.new("ShaderNodeBsdfTransparent")
    mix = nt.nodes.new("ShaderNodeMixShader")
    tc = nt.nodes.new("ShaderNodeTexCoord")
    big = nt.nodes.new("ShaderNodeTexNoise")
    big.inputs["Scale"].default_value = 5.0
    big.inputs["Detail"].default_value = 6.0
    big.inputs["Roughness"].default_value = 0.6
    fine = nt.nodes.new("ShaderNodeTexNoise")
    fine.inputs["Scale"].default_value = 180.0
    fine.inputs["Detail"].default_value = 2.0
    nt.links.new(tc.outputs["Object"], big.inputs["Vector"])
    nt.links.new(tc.outputs["Object"], fine.inputs["Vector"])
    # 큰 얼룩으로 진하기 (density-0.07 ~ 0.99), 고운 점으로 살짝 거칠게
    mr = nt.nodes.new("ShaderNodeMapRange")
    mr.inputs["From Min"].default_value = 0.30
    mr.inputs["From Max"].default_value = 0.70
    mr.inputs["To Min"].default_value = lo
    mr.inputs["To Max"].default_value = hi
    nt.links.new(big.outputs["Fac"], mr.inputs["Value"])
    mul = nt.nodes.new("ShaderNodeMath")
    mul.operation = "MULTIPLY_ADD"
    nt.links.new(fine.outputs["Fac"], mul.inputs[0])
    mul.inputs[1].default_value = 0.10
    nt.links.new(mr.outputs["Result"], mul.inputs[2])
    clamp = nt.nodes.new("ShaderNodeClamp")
    nt.links.new(mul.outputs["Value"], clamp.inputs["Value"])
    fac_out = clamp.outputs["Result"]
    if edge_soft:
        # Generated 좌표(0~1)로 가장자리까지 거리를 축마다 sx, sy 로 나눠 0~1 → 부드럽게
        sep = nt.nodes.new("ShaderNodeSeparateXYZ")
        nt.links.new(tc.outputs["Generated"], sep.inputs["Vector"])
        dist = None
        for comp, soft in zip(("X", "Y"), edge_soft):
            inv = nt.nodes.new("ShaderNodeMath")
            inv.operation = "SUBTRACT"
            inv.inputs[0].default_value = 1.0
            nt.links.new(sep.outputs[comp], inv.inputs[1])
            mn0 = nt.nodes.new("ShaderNodeMath")
            mn0.operation = "MINIMUM"
            nt.links.new(sep.outputs[comp], mn0.inputs[0])
            nt.links.new(inv.outputs["Value"], mn0.inputs[1])
            mn = nt.nodes.new("ShaderNodeMath")
            mn.operation = "DIVIDE"
            nt.links.new(mn0.outputs["Value"], mn.inputs[0])
            mn.inputs[1].default_value = soft
            if dist is None:
                dist = mn
            else:
                d2 = nt.nodes.new("ShaderNodeMath")
                d2.operation = "MINIMUM"
                nt.links.new(dist.outputs["Value"], d2.inputs[0])
                nt.links.new(mn.outputs["Value"], d2.inputs[1])
                dist = d2
        ramp = nt.nodes.new("ShaderNodeMapRange")
        ramp.inputs["From Min"].default_value = 0.0
        ramp.inputs["From Max"].default_value = 1.0
        ramp.interpolation_type = "SMOOTHSTEP"
        nt.links.new(dist.outputs["Value"], ramp.inputs["Value"])
        fm = nt.nodes.new("ShaderNodeMath")
        fm.operation = "MULTIPLY"
        nt.links.new(fac_out, fm.inputs[0])
        nt.links.new(ramp.outputs["Result"], fm.inputs[1])
        fac_out = fm.outputs["Value"]
    nt.links.new(fac_out, mix.inputs["Fac"])
    nt.links.new(tr.outputs["BSDF"], mix.inputs[1])
    nt.links.new(bsdf.outputs["BSDF"], mix.inputs[2])
    nt.links.new(mix.outputs["Shader"], out.inputs["Surface"])
    # 색도 얼룩마다 조금씩
    cm = nt.nodes.new("ShaderNodeMix")
    cm.data_type = "RGBA"
    cm.inputs["A"].default_value = (0.20, 0.185, 0.165, 1)
    cm.inputs["B"].default_value = (0.36, 0.34, 0.31, 1)
    nt.links.new(big.outputs["Fac"], cm.inputs["Factor"])
    nt.links.new(cm.outputs["Result"], bsdf.inputs["Base Color"])
    return m


DUST = []


def dust_plane(z, l=-10, t=-10, r=W + 10, b=H + 10, hid=None):
    """표면 전체의 옅은 먼지 + (hid 를 주면) 힌트 자리 위의 두꺼운 먼지 한 겹."""
    ob = pbox(l, t, r, b, z, z + 0.0002, R._M["dust"], 0, "dust")
    DUST.append(ob)
    if hid:
        x, y, w, h, rot, _, _ = HINTS[hid]
        pad = HINT_PAD
        thick = rbox(x + w / 2, y + h / 2, w + 2 * pad, h + 2 * pad, z + 0.0004, z + 0.0006,
                     R._M["dust_hint"], rot, 0, "dust_hint")
        DUST.append(thick)
    return ob


# ---------------------------------------------------------------- 장면별

def sc_workbench():
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, M["wood_light"], 0, "top")
    for sy in (300, 480, 780, 960, 1140):                       # 판자 이음매 (힌트 자리 밖)
        pbox(-20, sy - 2, W + 20, sy + 2, 0.0, 0.0006, M["wood_dark"], 0, "seam")
    pbox(60, 160, 740, 200, 0.0, 0.004, M["metal"], 0.001, "ruler")
    for i in range(0, 69):
        ln = 18 if i % 10 == 0 else (12 if i % 5 == 0 else 7)
        pbox(70 + i * 9.6, 162, 71.5 + i * 9.6, 162 + ln, 0.004, 0.0045, M["dark"], 0, "tick")
    # 망치, 연필, 나사, 바이스
    rbox(260, 1030, 300, 34, 0, 0.03, M["wood"], 18, 0.006, "hammer_handle")
    rbox(395, 1074, 50, 120, 0, 0.045, M["metal_dark"], 18, 0.006, "hammer_head")
    rbox(560, 860, 260, 16, 0, 0.016, M["red"], -30, 0.004, "pencil")
    rnd = random.Random(7)
    for _ in range(9):
        pcyl(520 + rnd.random() * 200, 960 + rnd.random() * 160, 9, 0, 0.008, M["metal"], 16, "screw")
    pbox(680, 360, 820, 560, 0, 0.09, M["machine"], 0.01, "vise")
    pbox(650, 420, 690, 500, 0, 0.05, M["metal"], 0.004, "vise_jaw")
    dust_plane(0.0015, hid="workbench")


def sc_c_photo():
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, M["wood_dark"], 0, "table")
    pbox(150, 160, 650, 780, 0.0, 0.02, M["brass"], 0.006, "frame")
    pbox(190, 200, 610, 740, 0.02, 0.021, R.new_mat("sky", (0.42, 0.48, 0.52), 0.9), 0, "photo_sky")
    pbox(190, 520, 610, 740, 0.021, 0.022, R.new_mat("ground", (0.25, 0.24, 0.17), 0.9), 0, "photo_ground")
    # 사람 셋 (얼굴 없이 도형만): 할아버지, 어머니, 아이
    for cx, top, w, col in ((300, 380, 110, (0.12, 0.10, 0.09)), (420, 400, 100, (0.45, 0.33, 0.25)),
                            (510, 520, 70, (0.20, 0.24, 0.32))):
        m = R.new_mat("fig_%d" % cx, col, 0.9)
        pbox(cx - w / 2, top + 70, cx + w / 2, 740, 0.022, 0.023, m, 0.002, "body")
        pcyl(cx, top + 30, 34 * w / 100, 0.022, 0.023, R.new_mat("face_%d" % cx, (0.55, 0.42, 0.33), 0.9), 32, "head")
    hint_box("c_photo", 0.0, 0.003, M["paper"], 20, "card")
    pcyl(170, 1080, 70, 0, 0.20, M["white"], 40, "vase")
    pcyl(170, 1080, 40, 0.20, 0.201, M["dark"], 40, "vase_mouth")
    dust_plane(0.025, hid="c_photo")


def sc_c_clock():
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, M["wood_dark"], 0, "case")
    pbox(60, 60, 740, 1220, 0.0, 0.006, M["wood"], 0.004, "panel")
    pcyl(400, 450, 270, 0.006, 0.03, M["brass"], 96, "bezel")
    pcyl(400, 450, 240, 0.03, 0.032, M["white"], 96, "face")
    for i in range(12):
        a = math.radians(i * 30)
        ln = 34 if i % 3 == 0 else 20
        cx, cy = 400 + math.sin(a) * (205 - ln / 2), 450 - math.cos(a) * (205 - ln / 2)
        rbox(cx, cy, 10, ln, 0.032, 0.034, M["dark"], i * 30, 0, "tick")
    rbox(400 + math.sin(math.radians(300)) * 60, 450 - math.cos(math.radians(300)) * 60, 14, 120,
         0.034, 0.037, M["dark"], 300, 0.002, "hour_hand")
    rbox(400 + math.sin(math.radians(50)) * 85, 450 - math.cos(math.radians(50)) * 85, 9, 170,
         0.037, 0.040, M["dark"], 50, 0.002, "minute_hand")
    pcyl(400, 450, 14, 0.040, 0.043, M["brass"], 24, "cap")
    pbox(240, 790, 560, 880, 0.006, 0.012, M["brass"], 0.003, "plate")
    for sx, sy in ((252, 802), (548, 802), (252, 868), (548, 868)):
        pcyl(sx, sy, 6, 0.012, 0.014, M["metal_dark"], 16, "plate_screw")
    pbox(280, 930, 520, 1200, 0.002, 0.004, M["glass"], 0.003, "window")
    rbox(400, 1040, 8, 190, 0.004, 0.006, M["brass"], 0, 0, "rod")
    pcyl(400, 1140, 60, 0.006, 0.012, M["brass"], 48, "bob")
    dust_plane(0.045, hid="c_clock")


def sc_w_toolchest():
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, M["red"], 0, "body")
    for i, top in enumerate((120, 400, 680, 960)):
        pbox(40, top, 760, top + 260, 0.0, 0.015, M["red"], 0.006, "drawer")
        pbox(330, top + 28, 470, top + 52, 0.015, 0.03, M["metal"], 0.004, "handle")
    pbox(-20, -20, W + 20, 80, 0.0, 0.02, M["metal_dark"], 0.004, "lid_edge")
    dust_plane(0.032, hid="w_toolchest")


def sc_s_calendar():
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, M["plaster"], 0, "wall")
    pbox(100, 200, 700, 1100, 0.0, 0.003, M["paper"], 0.001, "paper")
    pbox(100, 215, 700, 330, 0.003, 0.004, M["red"], 0, "header")
    pbox(100, 190, 700, 215, 0.003, 0.008, M["metal_dark"], 0.002, "binding")
    for i in range(6):
        pcyl(160 + i * 96, 200, 9, 0.008, 0.012, M["metal"], 16, "ring")
    for c in range(8):                                    # 7칸 × 5줄 (숫자 없음)
        pbox(130 + c * 77 - 1, 400, 130 + c * 77 + 1, 1060, 0.003, 0.0035, M["canvas"], 0, "vline")
    for r in range(6):
        pbox(130, 400 + r * 132 - 1, 669, 400 + r * 132 + 1, 0.003, 0.0035, M["canvas"], 0, "hline")
    pcyl(400, 160, 8, 0.0, 0.02, M["metal"], 16, "nail")
    dust_plane(0.009, hid="s_calendar")


def sc_v_portrait():
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, R.textured("wall_green", (0.06, 0.08, 0.065), (0.08, 0.10, 0.08), 2.0), 0, "wall")
    pbox(110, 110, 690, 990, 0.0, 0.05, M["brass"], 0.012, "frame")
    pbox(140, 140, 660, 960, 0.05, 0.051, M["wood_dark"], 0.002, "frame_in")
    pbox(160, 160, 640, 940, 0.051, 0.052, R.textured("umber", (0.13, 0.08, 0.05), (0.20, 0.13, 0.07), 1.5), 0, "canvas")
    body = pcyl(400, 860, 190, 0.052, 0.053, R.new_mat("coat", (0.05, 0.045, 0.045), 0.9), 64, "body")
    body.scale = (1, 80 / 190, 1)
    body.location = (0, Y(860) * (1 - 80 / 190), 0)       # y 방향으로 눌러도 가운데 유지
    pcyl(400, 600, 95, 0.052, 0.053, R.new_mat("face_p", (0.42, 0.30, 0.22), 0.9), 48, "head")
    pbox(250, 1030, 550, 1110, 0.0, 0.006, M["brass"], 0.003, "plate")
    for sx, sy in ((262, 1070), (538, 1070)):
        pcyl(sx, sy, 6, 0.006, 0.008, M["metal_dark"], 16, "plate_screw")
    dust_plane(0.06, hid="v_portrait")


def sc_c_guard_desk():
    """경비원 책상: 휴대용 무전기(안테나, 빈 표시창, 다이얼 손잡이)가 주인공. 옆에 순찰 일지 클립보드, 펜, 커피."""
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, M["wood"], 0, "desk")
    # 순찰 일지: 왼쪽 위에 작게, 화면 밖으로 조금 잘림
    board = R.new_mat("board", (0.30, 0.20, 0.12), 0.8)
    rbox(95, 330, 300, 420, 0.0, 0.006, board, 8, 0.004, "clipboard")
    rbox(95, 345, 270, 370, 0.006, 0.007, M["paper"], 8, 0.0, "sheet")
    rbox(115, 128, 110, 50, 0.006, 0.02, M["metal"], 8, 0.006, "clip")
    for i in range(6):
        a = math.radians(8)
        dy = -90 + i * 45
        rbox(95 - dy * math.sin(a), 345 + dy * math.cos(a), 220, 2, 0.007, 0.0075, M["canvas"], 8, 0.0, "row")
    rbox(140, 1010, 18, 300, 0.0, 0.018, R.new_mat("pen", (0.05, 0.07, 0.18), 0.4), 25, 0.006, "pen")
    pcyl(690, 1135, 62, 0.0, 0.10, M["white"], 48, "mug")
    pcyl(690, 1135, 50, 0.10, 0.101, R.new_mat("coffee", (0.08, 0.04, 0.02), 0.2), 48, "coffee")
    # 무전기
    body = R.textured("radio_body", (0.018, 0.019, 0.021), (0.034, 0.035, 0.038), 40, rough=0.55, bump=0.05)
    face = R.new_mat("radio_face", (0.030, 0.031, 0.034), 0.62)
    rubber = R.new_mat("rubber", (0.012, 0.012, 0.012), 0.75)
    gloss = R.new_mat("bezel", (0.008, 0.008, 0.009), 0.22)
    lcd = R.new_mat("lcd", (0.20, 0.235, 0.17), 0.38)
    tick = R.new_mat("tick", (0.55, 0.55, 0.52), 0.5)
    led = bpy.data.materials.new("led")
    led.use_nodes = True
    lb = led.node_tree.nodes["Principled BSDF"]
    lb.inputs["Base Color"].default_value = (1.0, 0.05, 0.02, 1.0)
    lb.inputs["Emission Color"].default_value = (1.0, 0.05, 0.02, 1.0)
    lb.inputs["Emission Strength"].default_value = 4.0
    rot = RADIO[2]

    def part(dx, dy, w, h, z0, z1, m, bevel=0.002, name="radio", extra=0.0):
        cx, cy = radio_xy(dx, dy)
        return rbox(cx, cy, w, h, z0, z1, m, rot + extra, bevel, name)

    part(0, 0, 300, 600, 0.0, 0.085, body, 0.022, "radio_body")
    part(0, 10, 272, 560, 0.085, 0.088, face, 0.006, "radio_face")
    part(-85, -312, 74, 44, 0.0, 0.072, rubber, 0.012, "antenna_base")
    part(-85, -480, 46, 300, 0.008, 0.056, rubber, 0.021, "antenna")
    part(75, -316, 62, 40, 0.012, 0.076, rubber, 0.01, "top_knob")
    part(-160, -40, 22, 150, 0.018, 0.068, face, 0.008, "ptt")
    dx, dy, lw, lh = RADIO_LCD
    part(dx, dy, lw + 30, lh + 28, 0.088, 0.092, gloss, 0.004, "lcd_bezel")
    part(dx, dy, lw, lh, 0.092, 0.0925, lcd, 0.0, "lcd_glass")        # 비어 있는 표시창
    cx, cy = radio_xy(95, -262)
    R.cyl(X(cx), Y(cy), S(8), 0.088, 0.094, led, 16, name="led")
    for i in range(6):                                                 # 스피커 구멍 (가로 홈)
        part(0, -88 + i * 19, 200, 8, 0.088, 0.0884, M["dark"], 0.0, "grille")
    # 다이얼 손잡이: 홈이 있는 고무 손잡이 + 금속 뚜껑 + 표시 선, 둘레 눈금 (숫자 없음)
    kx, ky = radio_xy(0, 140)
    for k in range(19):
        ang = -135 + 15 * k
        ln = 18 if k % 3 == 0 else 11
        rr = 96 + ln / 2
        a = math.radians(ang)
        part(rr * math.sin(a), 140 - rr * math.cos(a), 4, ln, 0.088, 0.0884, tick, 0.0, "tick", extra=ang)
    BS.prism("dial_knob", BS.circle(S(80), 120, X(kx), Y(ky),
                                    wobble=lambda t: S(3.5) * max(0.0, math.cos(30 * t)) ** 0.5),
             0.088, 0.135, R.COLL[0], rubber, bevel=0.006, segs=3)
    BS.prism("dial_cap", BS.circle(S(56), 64, X(kx), Y(ky)), 0.135, 0.139, R.COLL[0], M["metal_dark"],
             bevel=0.003, segs=3)
    a = math.radians(-40)
    part(32 * math.sin(a), 140 - 32 * math.cos(a), 6, 36, 0.139, 0.1394, tick, 0.0, "dial_index", extra=-40)
    for bx in (-108, 108):                                             # 작은 버튼 둘
        cx, cy = radio_xy(bx, 262)
        R.cyl(X(cx), Y(cy), S(17), 0.088, 0.099, face, 24, name="button")


def sc_s_crate_note():
    M = R._M
    pbox(-20, -20, W + 20, H + 20, -0.04, 0.0, M["wood_light"], 0, "lid")
    for sy in (260, 520, 780, 1040):
        pbox(-20, sy - 3, W + 20, sy + 3, 0.0, 0.0008, M["wood"], 0, "seam")
    for sy in (130, 390, 650, 910, 1160):
        for sx in (60, 740):
            pcyl(sx, sy, 9, 0.0, 0.003, M["metal_dark"], 16, "nail")
    hint_box("s_crate_note", 0.0, 0.002, R.new_mat("note", (0.78, 0.72, 0.56), 0.9), 40, "note")
    x, y, w, h, rot, _, _ = HINTS["s_crate_note"]
    cx, cy = x + w / 2, y + h / 2
    a = math.radians(rot)                                  # 쪽지 윗변 가운데의 못
    nx, ny = cx + math.sin(a) * (h / 2 + 22), cy - math.cos(a) * (h / 2 + 22)
    pcyl(nx, ny, 10, 0.002, 0.006, M["metal"], 16, "pin")


SCENES = {"workbench": sc_workbench, "c_photo": sc_c_photo, "c_clock": sc_c_clock,
          "w_toolchest": sc_w_toolchest, "s_calendar": sc_s_calendar, "v_portrait": sc_v_portrait,
          "c_guard_desk": sc_c_guard_desk, "s_crate_note": sc_s_crate_note}


# ---------------------------------------------------------------- 빛·카메라·렌더

def setup(scene):
    cam = bpy.data.objects.new("cam_" + scene.name, bpy.data.cameras.new("cam_" + scene.name))
    cam.data.type = "ORTHO"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.ortho_scale = H / 1000.0
    cam.data.clip_end = 10
    cam.location = (0, 0, 3.0)
    scene.collection.objects.link(cam)
    scene.camera = cam
    key = bpy.data.objects.new("key", bpy.data.lights.new("key_" + scene.name, "AREA"))
    key.data.shape = "DISK"
    key.data.size = 1.2
    key.data.energy = 50.0
    key.data.color = (1.0, 0.94, 0.85)
    key.location = (-0.7, 0.9, 1.6)
    key.rotation_euler = (math.radians(-28), math.radians(-22), 0)
    scene.collection.objects.link(key)
    fill = bpy.data.objects.new("fill", bpy.data.lights.new("fill_" + scene.name, "AREA"))
    fill.data.size = 2.0
    fill.data.energy = 9.0
    fill.data.color = (0.85, 0.9, 1.0)
    fill.location = (0.9, -0.8, 1.8)
    fill.rotation_euler = (math.radians(22), math.radians(25), 0)
    scene.collection.objects.link(fill)
    w = bpy.data.worlds.new("world_" + scene.name)
    if w.node_tree is None:
        w.use_nodes = True
    w.node_tree.nodes["Background"].inputs["Strength"].default_value = 0.03
    scene.world = w


def build(hid, scene):
    R.make_materials()
    R._M["dust"] = dust_material(0.30, 0.62, "dust")
    _, _, w, h, _, _, _ = HINTS[hid]
    R._M["dust_hint"] = dust_material(0.90, 0.98, "dust_hint",
                                      edge_soft=(HINT_SOFT / (w + 2 * HINT_PAD), HINT_SOFT / (h + 2 * HINT_PAD)))
    coll = bpy.data.collections.new(hid)
    scene.collection.children.link(coll)
    R.COLL[0] = coll
    DUST.clear()
    SCENES[hid]()
    for d in DUST:                     # 먼지 판끼리, 물건 위로 그림자를 만들지 않게
        d.visible_shadow = False
    setup(scene)


def render_one(hid, scene, out, samples):
    render.setup_gpu(scene)
    dusty = HINTS[hid][6]
    for d in DUST:
        d.hide_render = True
    render.apply_common(scene, W, H, alpha=False, samples=samples)
    render.render_to(scene, os.path.join(out, "obj_%s.png" % hid))
    if dusty:
        others = [o for o in scene.objects if o.type == "MESH" and o not in DUST]
        for d in DUST:
            d.hide_render = False
        for o in others:
            o.is_holdout = True
        render.apply_common(scene, W, H, alpha=True, samples=samples)
        render.render_to(scene, os.path.join(out, "obj_%s_dust.png" % hid))
        for o in others:
            o.is_holdout = False


def write_csv(ids):
    path = os.path.join(REPO, "art", "inspect", "inspect.csv")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    rows = {}
    if os.path.isfile(path):
        with open(path, newline="", encoding="utf-8-sig") as f:
            rows = {r["id"]: r for r in csv.DictReader(f)}
    for hid in ids:
        x, y, w, h, rot, style, _ = HINTS[hid]
        rows[hid] = dict(id=hid, hint_x=x, hint_y=y, hint_w=w, hint_h=h, rotate_deg=rot, style=style)
    with open(path, "w", newline="", encoding="utf-8") as f:
        wr = csv.DictWriter(f, INSPECT_HEADER, lineterminator="\n")
        wr.writeheader()
        for hid in [k for k in HINTS if k in rows] + sorted(k for k in rows if k not in HINTS):
            wr.writerow(rows[hid])
    print("[inspect] %s (%d줄)" % (path, len(rows)))


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser(prog="build_inspect.py")
    ap.add_argument("ids", nargs="*")
    ap.add_argument("--samples", type=int, default=96)
    ap.add_argument("--out", default=os.path.join(REPO, "art", "render"))
    ap.add_argument("--no-save", action="store_true")
    a = ap.parse_args(argv)
    ids = a.ids or list(HINTS)
    bpy.ops.wm.read_factory_settings(use_empty=True)
    for i, hid in enumerate(ids):
        scene = bpy.context.scene if i == 0 else bpy.data.scenes.new(hid)
        scene.name = "obj_" + hid
        build(hid, scene)
        render_one(hid, scene, os.path.abspath(a.out), a.samples)
    write_csv(ids)
    if not a.no_save:
        bpy.context.preferences.filepaths.save_version = 0
        path = os.path.join(REPO, "art", "blender", "inspect.blend")
        bpy.ops.wm.save_as_mainfile(filepath=path, compress=True)
        print("[inspect] %s 저장" % path)


if __name__ == "__main__":
    main()
