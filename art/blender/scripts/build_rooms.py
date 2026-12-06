"""방 배경 장면: art/map/objects.csv 의 발자국 안에 가구를 지어 room_<방>.blend 로 저장합니다.

    py tools/fetch_assets.py                       (처음 한 번: Poly Haven CC0 에셋을 저장소 밖에 받기)
    blender -b --factory-startup -P art/blender/scripts/build_rooms.py -- [방 ...] [--simple]
        → art/blender/room_<방>.blend
    그다음 렌더 (카메라 B: 방 전체 bg_room_<방>.png + 노멀 _n + 깊이 _z, art/map/camera.csv 의 그 방 줄):
    py tools/render.py room <방>

- 좌표표가 원본이고, 모델은 발자국(x, y, w, h) 안에 맞춰 넣습니다. 높이는 HEIGHT 표.
- 카메라 B (contract §3.2): 정사영, 바닥에서 50° 내려다보고 20° 돌려서 물체의 윗면·앞면(-y)과
  오른쪽 면(+x)이 보입니다. 그래서 카메라 쪽 벽(앞쪽, 오른쪽)은 낮게 잘라 내고, 방 밖은 검정입니다.
  가구는 모두 방 그림에 들어갑니다 (캐릭터를 가리는 것은 앱이 깊이 그림으로).
- 스타일 (contract §2, 12/05): 사실적인 재질. 바닥·벽은 Poly Haven 텍스처, 가구는 Poly Haven 모델
  (ASSET_MODELS). 에셋 폴더가 없거나 --simple 이면 예전의 단순한 모델·노이즈 재질로 짓습니다.
- 조명: 넓은 천장 빛 + 주변광만. 방향이 보이는 그림자는 넣지 않고, 물체 밑·구석의 은은한 어둠만 남깁니다.
  (sd_flat 컬렉션. bg_room_<방>.png, _n, _z 는 이 빛으로 렌더)
- 밤 분위기 (12/06, bg_room_<방>_a.png): sd_night 컬렉션에 달빛(모든 방 같은 방향 MOON_DIR), 창·천창,
  스탠드·벽등 같은 실제 조명, 옆방에서 문으로 새는 빛, 카메라에 안 보이는 천장·앞벽·오른쪽 벽(빛만 막음)을
  넣어 둡니다. 평소에는 렌더에서 꺼져 있고 render.py room 이 _a 를 뽑을 때만 켭니다. 빛나는 재질은
  SD_Night 노드 그룹 값(0 = 평평한 렌더, 1 = 밤)에 곱해 두어서 bg 렌더에는 빛이 들어가지 않습니다.
- 좌표표 id 에 맞는 만드는 함수가 없으면 kind 에 맞는 상자로 대신합니다.
"""

import glob
import math
import os
import random
import sys

import bpy
from mathutils import Euler, Matrix, Vector

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_map  # noqa: E402
import render  # noqa: E402

REPO = render.REPO
WALL_H = 3.2
FRONT_WALL_H = 0.12

# Poly Haven 에셋 (tools/fetch_assets.py 가 받는 곳과 같음). 원본은 저장소에 넣지 않습니다.
ASSET_DIR = os.environ.get("SD_ASSETS") or os.path.join(os.path.dirname(REPO), "UOS_assets", "polyhaven")
HQ = [os.path.isdir(ASSET_DIR)]
# 텍스처 한 장이 덮는 실제 크기 (m, Poly Haven 'dimensions')
TEX_SIZE = {"herringbone_parquet": 3.4, "plastered_wall_04": 3.2, "concrete_floor_worn_001": 3.0,
            "grey_plaster_02": 1.0, "garage_floor": 1.89, "painted_brick": 1.8, "marble_01": 1.5,
            "dark_wood": 2.0, "metal_plate_02": 2.0, "dirty_carpet": 0.6, "decrepit_wallpaper": 2.5,
            "wooden_panels": 2.1, "rusty_metal_02": 1.0, "old_wood_floor": 3.0,
            "green_metal_rust": 1.0}
# 방마다 바닥·벽·벽 아래 판자·벽 윗면
ROOM_SURF = {
    "corridor": {"floor": "herringbone_parquet", "wall": "plastered_wall_04", "wainscot": True},
    "workroom": {"floor": "old_wood_floor", "wall": "plastered_wall_04", "wainscot": False,
                 "wall_tint": (0.62, 0.64, 0.64), "floor_tint": (1.25, 1.12, 1.0)},
    "storage": {"floor": "garage_floor", "wall": "painted_brick", "wainscot": False,
                "wall_tint": (0.74, 0.69, 0.61), "wall_sat": 0.25},     # 하늘색 칠을 바랜 회갈색으로
    "vault": {"floor": "marble_01", "wall": "decrepit_wallpaper", "wainscot": True,
              "floor_tint": (0.80, 0.76, 0.70), "wall_tint": (0.55, 0.78, 0.66)},
}
# 방 안쪽 면 (월드 m): 뒤쪽 벽 앞면 y, 왼쪽 벽 안쪽 면 x, 오른쪽·앞쪽 벽(잘라 낸 벽) 안쪽 면
BACK_Y = (1280 - 270) / (90.0 * math.cos(math.radians(35.0)))
FRONT_Y = (1280 - 1250) / (90.0 * math.cos(math.radians(35.0)))
LEFT_X = 30 / 90.0
RIGHT_X = 770 / 90.0
OUT_Y = (1280 - 240) / (90.0 * math.cos(math.radians(35.0)))       # 뒤쪽 벽 바깥 면
# 달빛이 가는 방향 (모든 방 같음): 뒤쪽 왼편 위에서 카메라 쪽으로. 고도 약 24° (낮은 달: 창살 그림자가 길게)
MOON_DIR = Vector((0.40, -0.82, -0.40)).normalized()
# 창문 (12/06): 카메라를 보는 벽(뒤쪽, 왼쪽)에만. (벽, 게임 좌표 시작, 끝, 아래 z, 위 z, 모양)
#   뒤쪽 벽은 x 범위, 왼쪽 벽은 y 범위. 건물 배치: 작업실 | 복도 | 창고, 창고 뒤가 안쪽 방이라
#   복도 왼쪽 벽·창고 벽에는 바깥 창이 없습니다 (창고는 천창).
WINDOWS = {
    "corridor": [("back", 118, 238, 1.15, 2.72, "sash"), ("back", 428, 528, 1.15, 2.72, "sash")],
    "workroom": [("back", 330, 470, 1.32, 2.76, "factory"), ("back", 560, 700, 1.32, 2.76, "factory"),
                 ("left", 300, 480, 1.15, 2.76, "factory"), ("left", 700, 900, 1.15, 2.76, "factory")],
    "storage": [],
    "vault": [("back", 215, 272, 1.25, 2.80, "bars"), ("back", 525, 582, 1.25, 2.80, "bars"),
              ("left", 730, 870, 1.55, 2.70, "bars")],
}
# 문 건너편 방의 바닥 (문틈으로 조금 보임)
NEIGHBOUR_FLOOR = {"corridor": "old_wood_floor", "storage": "herringbone_parquet"}

HEIGHT = {"c_clock": 2.0, "c_guard_desk": 0.78, "c_cabinet": 2.1, "c_bench": 0.48, "c_photo": 0.75,
          "safe_small": 0.95, "w_toolchest": 1.05, "workbench": 0.9, "w_shelf": 2.0, "w_lathe": 1.15,
          "s_calendar": 1.75, "s_boxes": 1.85, "s_barrels": 1.6, "s_crate_note": 0.62,
          "safe_main": 1.6, "v_portrait": 2.0, "v_pillar": 3.2, "v_desk": 0.78, "s_keypad": 2.4}
LIGHT_ENERGY = 900.0        # 천장 넓은 빛 (W)
FLOOR_NORMAL = 2.5          # 바닥 노멀맵 세기: 90px/m 에서도 널 이음새·결이 노멀맵에 남게
WORLD_STRENGTH = 0.35


# ---------------------------------------------------------------- 재질

_M = {}


def _bsdf(m):
    return m.node_tree.nodes["Principled BSDF"]


def new_mat(name, color, rough=0.75, metal=0.0):
    m = bpy.data.materials.new(name)
    if m.node_tree is None:
        m.use_nodes = True
    b = _bsdf(m)
    b.inputs["Base Color"].default_value = tuple(color) + (1.0,)
    b.inputs["Roughness"].default_value = rough
    b.inputs["Metallic"].default_value = metal
    return m


def textured(name, c1, c2, scale, stretch=(1, 1, 1), rough=0.75, metal=0.0, bump=0.0):
    """노이즈로 두 색을 섞은 재질. stretch 로 결 방향(나뭇결) 표현."""
    m = new_mat(name, c1, rough, metal)
    nt = m.node_tree
    tc = nt.nodes.new("ShaderNodeTexCoord")
    mp = nt.nodes.new("ShaderNodeMapping")
    mp.inputs["Scale"].default_value = stretch
    nz = nt.nodes.new("ShaderNodeTexNoise")
    nz.inputs["Scale"].default_value = scale
    nz.inputs["Detail"].default_value = 6.0
    ramp = nt.nodes.new("ShaderNodeMix")
    ramp.data_type = "RGBA"
    ramp.inputs["A"].default_value = tuple(c1) + (1.0,)
    ramp.inputs["B"].default_value = tuple(c2) + (1.0,)
    nt.links.new(tc.outputs["Object"], mp.inputs["Vector"])
    nt.links.new(mp.outputs["Vector"], nz.inputs["Vector"])
    nt.links.new(nz.outputs["Fac"], ramp.inputs["Factor"])
    nt.links.new(ramp.outputs["Result"], _bsdf(m).inputs["Base Color"])
    if bump:
        bp = nt.nodes.new("ShaderNodeBump")
        bp.inputs["Strength"].default_value = bump
        bp.inputs["Distance"].default_value = 0.002
        nt.links.new(nz.outputs["Fac"], bp.inputs["Height"])
        nt.links.new(bp.outputs["Normal"], _bsdf(m).inputs["Normal"])
    return m


def planks(name, c1, c2, mortar):
    """바닥 널빤지: 세로(y) 방향으로 긴 판."""
    m = new_mat(name, c1, 0.7)
    nt = m.node_tree
    tc = nt.nodes.new("ShaderNodeTexCoord")
    mp = nt.nodes.new("ShaderNodeMapping")
    mp.inputs["Rotation"].default_value = (0, 0, math.radians(90))
    br = nt.nodes.new("ShaderNodeTexBrick")
    br.inputs["Scale"].default_value = 1.0
    br.inputs["Brick Width"].default_value = 2.4
    br.inputs["Row Height"].default_value = 0.22
    br.inputs["Mortar Size"].default_value = 0.006
    br.inputs["Color1"].default_value = tuple(c1) + (1.0,)
    br.inputs["Color2"].default_value = tuple(c2) + (1.0,)
    br.inputs["Mortar"].default_value = tuple(mortar) + (1.0,)
    br.offset = 0.37
    nz = nt.nodes.new("ShaderNodeTexNoise")
    nz.inputs["Scale"].default_value = 3.0
    mix = nt.nodes.new("ShaderNodeMix")
    mix.data_type = "RGBA"
    mix.blend_type = "MULTIPLY"
    mix.inputs["Factor"].default_value = 0.25
    nt.links.new(tc.outputs["Object"], mp.inputs["Vector"])
    nt.links.new(mp.outputs["Vector"], br.inputs["Vector"])
    nt.links.new(tc.outputs["Object"], nz.inputs["Vector"])
    nt.links.new(br.outputs["Color"], mix.inputs["A"])
    nt.links.new(nz.outputs["Color"], mix.inputs["B"])
    nt.links.new(mix.outputs["Result"], _bsdf(m).inputs["Base Color"])
    return m


def tex_path(tex, kind):
    return os.path.join(ASSET_DIR, "textures", tex, "%s_%s_1k.jpg" % (tex, kind))


def pbr(name, tex, tint=(1.0, 1.0, 1.0), rough=1.0, normal=1.0, scale=1.0, metal=0.0, rot=0.0, spec=0.25,
        sat=1.0, vary=0.0, hue=0.5, color=None):
    """Poly Haven 텍스처 재질 (색·거칠기·노멀맵). 좌표는 box() 의 미터 단위 UV.
    tint 는 색에 곱하고, rough 는 거칠기에 곱하고, scale 은 텍스처 한 장 크기에 곱합니다.
    spec(반사 세기)은 기본보다 낮춰, 천장 빛이 바닥에 비쳐 번들거리지 않게 합니다.
    sat 는 채도, vary 는 큰 얼룩(밝기 ±vary)으로 텍스처 반복이 덜 보이게 합니다.
    color 를 주면 텍스처의 밝기 변화(나뭇결)만 남기고 색을 그 값으로 바꿉니다 (tint 대신)."""
    m = bpy.data.materials.new(name)
    if m.node_tree is None:
        m.use_nodes = True
    nt = m.node_tree
    b = _bsdf(m)
    b.inputs["Specular IOR Level"].default_value = spec
    uv = nt.nodes.new("ShaderNodeTexCoord")
    mp = nt.nodes.new("ShaderNodeMapping")
    s = 1.0 / (TEX_SIZE.get(tex, 2.0) * scale)
    mp.inputs["Scale"].default_value = (s, s, s)
    mp.inputs["Rotation"].default_value = (0, 0, math.radians(rot))
    nt.links.new(uv.outputs["UV"], mp.inputs["Vector"])

    def img(kind, color):
        n = nt.nodes.new("ShaderNodeTexImage")
        n.image = bpy.data.images.load(tex_path(tex, kind), check_existing=True)
        n.image.colorspace_settings.name = "sRGB" if color else "Non-Color"
        nt.links.new(mp.outputs["Vector"], n.inputs["Vector"])
        return n

    diff = img("diff", True)
    mul = nt.nodes.new("ShaderNodeMix")
    mul.data_type = "RGBA"
    mul.blend_type = "MULTIPLY"
    mul.inputs["Factor"].default_value = 1.0
    mul.inputs["B"].default_value = tuple(tint) + (1.0,)
    nt.links.new(diff.outputs["Color"], mul.inputs["A"])
    col = mul.outputs["Result"]
    if color is not None:
        bw = nt.nodes.new("ShaderNodeRGBToBW")
        nt.links.new(diff.outputs["Color"], bw.inputs["Color"])
        mr = nt.nodes.new("ShaderNodeMapRange")
        mr.inputs["From Min"].default_value = 0.0
        mr.inputs["From Max"].default_value = 0.25
        mr.inputs["To Min"].default_value = 0.55
        mr.inputs["To Max"].default_value = 1.35
        nt.links.new(bw.outputs["Val"], mr.inputs["Value"])
        mul.inputs["B"].default_value = tuple(color) + (1.0,)
        nt.links.new(mr.outputs["Result"], mul.inputs["A"])
    if sat != 1.0 or hue != 0.5:
        hs = nt.nodes.new("ShaderNodeHueSaturation")
        hs.inputs["Saturation"].default_value = sat
        hs.inputs["Hue"].default_value = hue
        nt.links.new(col, hs.inputs["Color"])
        col = hs.outputs["Color"]
    if vary:
        nz = nt.nodes.new("ShaderNodeTexNoise")
        nz.inputs["Scale"].default_value = 0.35
        nz.inputs["Detail"].default_value = 2.0
        rng = nt.nodes.new("ShaderNodeMapRange")
        rng.inputs["To Min"].default_value = 1.0 - vary
        rng.inputs["To Max"].default_value = 1.0 + vary
        rng.inputs["From Min"].default_value = 0.3
        rng.inputs["From Max"].default_value = 0.7
        nt.links.new(uv.outputs["UV"], nz.inputs["Vector"])
        nt.links.new(nz.outputs["Fac"], rng.inputs["Value"])
        vm = nt.nodes.new("ShaderNodeMix")
        vm.data_type = "RGBA"
        vm.blend_type = "MULTIPLY"
        vm.inputs["Factor"].default_value = 1.0
        nt.links.new(col, vm.inputs["A"])
        nt.links.new(rng.outputs["Result"], vm.inputs["B"])
        col = vm.outputs["Result"]
    nt.links.new(col, b.inputs["Base Color"])
    rg = img("rough", False)
    rm = nt.nodes.new("ShaderNodeMath")
    rm.operation = "MULTIPLY"
    rm.inputs[1].default_value = rough
    rm.use_clamp = True
    nt.links.new(rg.outputs["Color"], rm.inputs[0])
    nt.links.new(rm.outputs["Value"], b.inputs["Roughness"])
    b.inputs["Metallic"].default_value = metal
    nm = img("nor_gl", False)
    nmap = nt.nodes.new("ShaderNodeNormalMap")
    nmap.inputs["Strength"].default_value = normal
    nt.links.new(nm.outputs["Color"], nmap.inputs["Color"])
    nt.links.new(nmap.outputs["Normal"], b.inputs["Normal"])
    return m


def make_materials(room=None):
    _M.clear()
    if HQ[0]:
        make_materials_hq(room)
        return
    _M.update(
        floor=planks("floor", (0.22, 0.14, 0.08), (0.27, 0.17, 0.10), (0.07, 0.05, 0.03)),
        floor_stone=textured("floor_stone", (0.11, 0.095, 0.08), (0.15, 0.13, 0.11), 2.5, bump=0.1),
        plaster=textured("plaster", (0.42, 0.38, 0.31), (0.48, 0.43, 0.35), 1.5, bump=0.05),
        wall_top=new_mat("wall_top", (0.14, 0.12, 0.10), 0.9),
        wainscot=textured("wainscot", (0.22, 0.13, 0.07), (0.28, 0.17, 0.09), 4, (1, 1, 10)),
        wood=textured("wood", (0.33, 0.20, 0.10), (0.42, 0.27, 0.14), 5, (1, 1, 12)),
        wood_dark=textured("wood_dark", (0.16, 0.09, 0.05), (0.22, 0.13, 0.07), 5, (1, 1, 12)),
        wood_light=textured("wood_light", (0.52, 0.38, 0.22), (0.60, 0.45, 0.27), 5, (1, 8, 1)),
        metal=new_mat("metal", (0.45, 0.45, 0.44), 0.4, 1.0),
        metal_dark=new_mat("metal_dark", (0.12, 0.13, 0.13), 0.5, 0.8),
        machine=new_mat("machine", (0.20, 0.28, 0.24), 0.6),
        brass=new_mat("brass", (0.62, 0.44, 0.20), 0.42, 1.0),
        safe=textured("safe", (0.035, 0.075, 0.048), (0.045, 0.09, 0.06), 6, rough=0.62),
        red=new_mat("red", (0.42, 0.06, 0.04), 0.55),
        paper=new_mat("paper", (0.80, 0.76, 0.66), 0.9),
        cloth=textured("cloth", (0.17, 0.06, 0.04), (0.21, 0.08, 0.05), 20),
        canvas=textured("canvas", (0.12, 0.10, 0.08), (0.30, 0.22, 0.14), 2.0),
        stone=textured("stone", (0.20, 0.18, 0.15), (0.25, 0.22, 0.18), 3, bump=0.15),
        glass=new_mat("glass", (0.05, 0.06, 0.07), 0.15),
        white=new_mat("white", (0.78, 0.76, 0.70), 0.7),
        lamp=new_mat("lamp", (0.20, 0.28, 0.18), 0.5),
        dark=new_mat("dark", (0.03, 0.03, 0.03), 0.9),
    )


def woven(name, c1, c2):
    """양탄자: 얼룩진 두 색 + 촘촘한 올(벽돌 무늬를 아주 작게 써서 범프로)."""
    m = textured(name, c1, c2, 6.0)
    nt = m.node_tree
    tc = nt.nodes.new("ShaderNodeTexCoord")
    br = nt.nodes.new("ShaderNodeTexBrick")
    br.inputs["Scale"].default_value = 160.0
    br.inputs["Mortar Size"].default_value = 0.08
    br.inputs["Brick Width"].default_value = 0.5
    br.inputs["Row Height"].default_value = 0.25
    bp = nt.nodes.new("ShaderNodeBump")
    bp.inputs["Strength"].default_value = 0.35
    bp.inputs["Distance"].default_value = 0.001
    nt.links.new(tc.outputs["Object"], br.inputs["Vector"])
    nt.links.new(br.outputs["Fac"], bp.inputs["Height"])
    nt.links.new(bp.outputs["Normal"], _bsdf(m).inputs["Normal"])
    _bsdf(m).inputs["Roughness"].default_value = 0.95
    _bsdf(m).inputs["Specular IOR Level"].default_value = 0.2
    return m


def make_materials_hq(room):
    """사실적인 재질 (contract §2, 12/05). 이름은 단순 재질과 같아서 만드는 함수를 그대로 씁니다."""
    surf = ROOM_SURF.get(room, ROOM_SURF["corridor"])
    _M.update(
        floor=pbr("floor", surf["floor"], rot=90 if surf["floor"] == "herringbone_parquet" else 0,
                  rough=1.4, spec=0.15, vary=0.12, normal=FLOOR_NORMAL, tint=surf.get("floor_tint", (1.0, 1.0, 1.0))),
        plaster=pbr("plaster", surf["wall"], tint=surf.get("wall_tint", (0.92, 0.88, 0.80)), normal=1.5, vary=0.06,
                    scale=surf.get("wall_scale", 1.0), sat=surf.get("wall_sat", 1.0)),
        desk_top=textured("desk_top", (0.34, 0.22, 0.13), (0.44, 0.30, 0.18), 5, (1, 12, 1), rough=0.6, bump=0.2),
        wall_top=pbr("wall_top", "grey_plaster_02", tint=(0.42, 0.40, 0.38), normal=0.8, scale=2.5),
        wainscot=pbr("wainscot", "dark_wood", tint=(0.85, 0.80, 0.75), rot=90),
        wood=pbr("wood", "dark_wood", color=(0.20, 0.12, 0.065), rot=90),
        wood_dark=pbr("wood_dark", "dark_wood", tint=(0.6, 0.55, 0.5), rot=90),
        wood_light=pbr("wood_light", "dark_wood", color=(0.40, 0.27, 0.15), rot=90),
        metal=pbr("metal", "metal_plate_02", tint=(0.8, 0.8, 0.8), metal=1.0, rough=0.8),
        metal_dark=pbr("metal_dark", "metal_plate_02", tint=(0.25, 0.26, 0.27), metal=0.7),
        machine=pbr("machine", "green_metal_rust", tint=(0.80, 0.92, 0.86), metal=0.2, rough=1.1),
        brass=new_mat("brass", (0.62, 0.44, 0.20), 0.38, 1.0),
        safe=pbr("safe", "metal_plate_02", tint=(0.07, 0.15, 0.10), metal=0.4, rough=0.9),
        red=pbr("red", "metal_plate_02", tint=(0.7, 0.12, 0.08), metal=0.2),
        paper=new_mat("paper", (0.80, 0.76, 0.66), 0.9),
        cloth=woven("cloth", (0.16, 0.05, 0.035), (0.24, 0.09, 0.05)),
        canvas=textured("canvas", (0.12, 0.10, 0.08), (0.30, 0.22, 0.14), 2.0),
        stone=pbr("stone", "marble_01", tint=(0.75, 0.72, 0.68)),
        glass=new_mat("glass", (0.05, 0.06, 0.07), 0.15),
        white=new_mat("white", (0.78, 0.76, 0.70), 0.7),
        lamp=new_mat("lamp", (0.20, 0.28, 0.18), 0.5),
        dark=new_mat("dark", (0.03, 0.03, 0.03), 0.6),
        trim=pbr("trim", "grey_plaster_02", tint=(0.86, 0.82, 0.74), normal=0.6, scale=2.0),
        panel=pbr("panel", "wooden_panels", tint=(0.55, 0.50, 0.46), scale=0.5),
        door=pbr("door", "wooden_panels", tint=(0.62, 0.55, 0.48), scale=1.0, rot=90),
        carpet=pbr("carpet", "dirty_carpet", color=(0.36, 0.075, 0.055), normal=1.5, rough=1.3, spec=0.1),
        carpet_dark=pbr("carpet_dark", "dirty_carpet", color=(0.12, 0.035, 0.035), normal=1.5, rough=1.3, spec=0.1),
        carpet_gold=pbr("carpet_gold", "dirty_carpet", color=(0.55, 0.38, 0.14), normal=1.5, rough=1.3, spec=0.1),
        carpet_blue=pbr("carpet_blue", "dirty_carpet", color=(0.06, 0.11, 0.17), normal=1.5, rough=1.3, spec=0.1),
        carpet_green=pbr("carpet_green", "dirty_carpet", color=(0.07, 0.15, 0.11), normal=1.5, rough=1.3, spec=0.1),
        velvet=pbr("velvet", "dirty_carpet", color=(0.05, 0.13, 0.12), normal=0.6, rough=1.2, spec=0.1, scale=0.4),
        rust=pbr("rust", "rusty_metal_02", tint=(0.55, 0.50, 0.46), metal=0.6, rough=1.1),
        pipe=pbr("pipe", "green_metal_rust", tint=(0.75, 0.80, 0.80), metal=0.3, sat=0.5),
        inlay=pbr("inlay", "dark_wood", tint=(0.42, 0.36, 0.32), rot=0, spec=0.15),
        iron=new_mat("iron", (0.045, 0.047, 0.05), 0.55, 0.9),
        stone_dark=pbr("stone_dark", "marble_01", tint=(0.16, 0.19, 0.18), spec=0.2),
        glassy=new_mat("glassy", (0.30, 0.36, 0.34), 0.12),
        enamel=new_mat("enamel", (0.06, 0.16, 0.12), 0.35),
        cream=new_mat("cream", (0.74, 0.69, 0.56), 0.6),
        blueprint=new_mat("blueprint", (0.07, 0.16, 0.33), 0.85),
        yellow=new_mat("yellow", (0.62, 0.45, 0.05), 0.7),
        leather=new_mat("leather", (0.10, 0.045, 0.025), 0.55),
        shell=new_mat("shell", (0.32, 0.32, 0.33), 0.9),
        pane=glow("pane", (0.22, 0.42, 0.95), PANE_GLOW, base=(0.035, 0.05, 0.07), rough=0.25, vary=0.55),
        bulb=glow("bulb", (1.0, 0.62, 0.28), 30.0, base=(0.85, 0.80, 0.66), rough=0.3),
        bulb_dim=glow("bulb_dim", (1.0, 0.66, 0.34), 6.0, base=(0.85, 0.80, 0.66), rough=0.3),
        shade_warm=glow("shade_warm", (1.0, 0.60, 0.26), 1.6, base=(0.72, 0.62, 0.42), rough=0.6),
        shade_green=glow("shade_green", (0.10, 0.9, 0.35), 0.12, base=(0.05, 0.22, 0.12), rough=0.25),
        led_red=glow("led_red", (1.0, 0.06, 0.03), 14.0, base=(0.30, 0.02, 0.02), rough=0.3),
        led_green=glow("led_green", (0.1, 1.0, 0.25), 9.0, base=(0.03, 0.22, 0.06), rough=0.3),
        exit_sign=glow("exit_sign", (0.1, 1.0, 0.35), 5.0, base=(0.05, 0.30, 0.12), rough=0.4),
    )


PANE_GLOW = 0.55            # 창 유리의 밤하늘 빛 (밤 렌더에서만)
NIGHT_GROUP = "SD_Night"
NIGHT_VALUE = "sd_night_value"


def night_group():
    """밤 렌더 스위치: 값 0(평평한 렌더) / 1(밤). render.py 가 _a 를 뽑을 때 1 로 바꿉니다."""
    g = bpy.data.node_groups.get(NIGHT_GROUP)
    if g is not None:
        return g
    g = bpy.data.node_groups.new(NIGHT_GROUP, "ShaderNodeTree")
    g.interface.new_socket("Fac", in_out="OUTPUT", socket_type="NodeSocketFloat")
    v = g.nodes.new("ShaderNodeValue")
    v.name = NIGHT_VALUE
    v.outputs[0].default_value = 0.0
    out = g.nodes.new("NodeGroupOutput")
    g.links.new(v.outputs[0], out.inputs[0])
    return g


def glow(name, color, strength, base=None, rough=0.5, vary=0.0):
    """밤 렌더에서만 빛나는 재질 (전구, 갓, 표시등, 창 유리). 평평한 렌더에서는 base 색의 보통 재질.
    vary: 밝기에 큰 얼룩(±vary)을 넣음 (창밖 밤하늘이 고르지 않게)."""
    m = new_mat(name, base or color, rough)
    nt = m.node_tree
    b = _bsdf(m)
    gn = nt.nodes.new("ShaderNodeGroup")
    gn.node_tree = night_group()
    mul = nt.nodes.new("ShaderNodeMath")
    mul.operation = "MULTIPLY"
    mul.inputs[1].default_value = strength
    nt.links.new(gn.outputs[0], mul.inputs[0])
    out = mul.outputs["Value"]
    if vary:
        tc = nt.nodes.new("ShaderNodeTexCoord")
        nz = nt.nodes.new("ShaderNodeTexNoise")
        nz.inputs["Scale"].default_value = 1.1
        nz.inputs["Detail"].default_value = 3.0
        rng = nt.nodes.new("ShaderNodeMapRange")
        rng.inputs["From Min"].default_value = 0.3
        rng.inputs["From Max"].default_value = 0.7
        rng.inputs["To Min"].default_value = 1.0 - vary
        rng.inputs["To Max"].default_value = 1.0 + vary
        m2 = nt.nodes.new("ShaderNodeMath")
        m2.operation = "MULTIPLY"
        nt.links.new(tc.outputs["Object"], nz.inputs["Vector"])
        nt.links.new(nz.outputs["Fac"], rng.inputs["Value"])
        nt.links.new(out, m2.inputs[0])
        nt.links.new(rng.outputs["Result"], m2.inputs[1])
        out = m2.outputs["Value"]
    b.inputs["Emission Color"].default_value = tuple(color) + (1.0,)
    nt.links.new(out, b.inputs["Emission Strength"])
    return m


# ---------------------------------------------------------------- Poly Haven 모델

def asset_blend(name):
    found = glob.glob(os.path.join(ASSET_DIR, "models", name, "*.blend"))
    return found[0] if found else None


def place_asset(name, x0, y0, x1, y1, h=None, rot=0.0, stretch_x=1.0, back=True, z0=0.0, keep=None,
                scale=None, anchor=None, tilt=(0.0, 0.0), only=None):
    """Poly Haven 모델을 붙여 넣어 발자국 (x0..x1, y0..y1) 안에 세웁니다.
    rot: z 축으로 돌려 앞면이 카메라(-y)를 보게 하는 각도(°). tilt: 그 전에 x·y 축으로 기울이는 각도(°).
    크기: 발자국 너비·깊이와 높이 h 중 가장 작은 비율로 고르게 (scale 을 주면 그 값).
    stretch_x: 너비가 모자라면 x 방향만 이 배율까지 늘려 발자국을 채움 (나뭇결 방향 늘림).
    anchor: "back" 뒤쪽(y1)에 붙임, "left" 왼쪽(x0)에 붙임, "center" 가운데 (기본: back 인자에 따라).
    keep: 이 이름으로 시작하는 물체만 남김. only: 이름을 받아 남길지 정하는 함수.
    반환: 놓인 모습의 월드 경계 (x0, y0, z0, x1, y1, z1)."""
    path = asset_blend(name)
    if path is None:
        raise FileNotFoundError(name)
    with bpy.data.libraries.load(path, link=False) as (src, dst):
        dst.collections = [c for c in src.collections if c == name]
    coll = dst.collections[0]
    for child in list(coll.children):            # 리그 위젯 모음은 렌더에서 뺌
        if child.name.startswith("wdg"):
            coll.children.unlink(child)
    objs = [o for o in coll.all_objects if o is not None]
    drop = [o for o in objs if o.type == "MESH" and (
        o.name.startswith("wdg") or (keep and not o.name.startswith(tuple(keep))) or (only and not only(o.name)))]
    if drop:
        for o in drop:
            bpy.data.objects.remove(o)
        objs = [o for o in coll.all_objects if o is not None]
    COLL[0].children.link(coll)
    bpy.context.view_layer.update()
    meshes = [o for o in objs if o.type == "MESH" and not o.hide_render]
    for o in objs:
        if o.type not in ("MESH", "ARMATURE", "EMPTY"):
            o.hide_render = True                 # 글자·곡선 같은 보조 물체
    pts = [o.matrix_world @ Vector(c) for o in meshes for c in o.bound_box]
    c = Vector((sum(p.x for p in pts) / len(pts), sum(p.y for p in pts) / len(pts), 0.0))
    eul = Euler((math.radians(tilt[0]), math.radians(tilt[1]), math.radians(rot)), "XYZ")
    rz = eul.to_matrix().to_4x4()
    rp = [rz @ (p - c) for p in pts]
    lo = Vector((min(p.x for p in rp), min(p.y for p in rp), min(p.z for p in rp)))
    hi = Vector((max(p.x for p in rp), max(p.y for p in rp), max(p.z for p in rp)))
    size = hi - lo
    fw, fd = x1 - x0, y1 - y0
    if scale is None:
        scale = min(fw / size.x, fd / size.y, (h / size.z) if h else 1e9)
    sx = min(max(1.0, fw / (size.x * scale)), stretch_x)
    if anchor is None:
        anchor = "back" if back else "center"
    # 바깥(위치·늘림) → 안쪽(회전) → 모델. 늘림이 월드 x 축을 따르게
    outer = bpy.data.objects.new("asset_" + name, None)
    inner = bpy.data.objects.new("asset_" + name + "_rot", None)
    COLL[0].objects.link(outer)
    COLL[0].objects.link(inner)
    inner.parent = outer
    inner.rotation_euler = eul
    cx = (x0 + x1) / 2 - (lo.x + hi.x) / 2 * scale * sx
    cy = (y0 + y1) / 2 - (lo.y + hi.y) / 2 * scale
    if anchor == "back":
        cy = y1 - hi.y * scale
    elif anchor == "front":
        cy = y0 - lo.y * scale
    elif anchor == "left":
        cx = x0 - lo.x * scale * sx
    elif anchor == "right":
        cx = x1 - hi.x * scale * sx
    outer.location = (cx, cy, z0 - lo.z * scale)
    outer.scale = (scale * sx, scale, scale)
    for o in objs:
        if o.parent is None:
            o.parent = inner
            o.matrix_parent_inverse = Matrix.Translation(-c)
    bpy.context.view_layer.update()
    wp = [o.matrix_world @ Vector(cc) for o in meshes for cc in o.bound_box]
    return (min(p.x for p in wp), min(p.y for p in wp), min(p.z for p in wp),
            max(p.x for p in wp), max(p.y for p in wp), max(p.z for p in wp))


def try_asset(name, *a, **kw):
    """place_asset 과 같지만 에셋이 없으면 None (장식은 빠져도 방은 지어지게)."""
    try:
        return place_asset(name, *a, **kw)
    except FileNotFoundError:
        print("[build_rooms] 장식 에셋 %s 없음 (py tools/fetch_assets.py)" % name)
        return None


# ---------------------------------------------------------------- 도형

COLL = [None]


def _uv_box(me):
    """면마다 가장 가까운 축으로 투영한 미터 단위 UV (텍스처 재질과 노멀맵의 접선 방향용)."""
    uv = me.uv_layers.new(name="UVMap")
    for p in me.polygons:
        n = p.normal
        ax = max(range(3), key=lambda i: abs(n[i]))
        for li in p.loop_indices:
            v = me.vertices[me.loops[li].vertex_index].co
            if ax == 2:
                u, w = (v.x if n.z > 0 else -v.x), v.y
            elif ax == 1:
                u, w = (v.x if n.y < 0 else -v.x), v.z
            else:
                u, w = (v.y if n.x > 0 else -v.y), v.z
            uv.data[li].uv = (u, w)


def _obj(name, verts, faces, m, bevel):
    me = bpy.data.meshes.new(name)
    me.from_pydata(verts, [], faces)
    _uv_box(me)
    me.materials.append(m)
    ob = bpy.data.objects.new(name, me)
    COLL[0].objects.link(ob)
    if bevel:
        md = ob.modifiers.new("bevel", "BEVEL")
        md.width = bevel
        md.segments = 2
        md.limit_method = "ANGLE"
        md.harden_normals = True
        for p in me.polygons:
            p.use_smooth = True
    return ob


def box(x0, y0, z0, x1, y1, z1, m, bevel=0.008, name="box"):
    x0, x1 = min(x0, x1), max(x0, x1)
    y0, y1 = min(y0, y1), max(y0, y1)
    v = [(x0, y0, z0), (x1, y0, z0), (x1, y1, z0), (x0, y1, z0),
         (x0, y0, z1), (x1, y0, z1), (x1, y1, z1), (x0, y1, z1)]
    f = [(3, 2, 1, 0), (4, 5, 6, 7), (0, 1, 5, 4), (1, 2, 6, 5), (2, 3, 7, 6), (3, 0, 4, 7)]
    bev = min(bevel, (x1 - x0) / 3, (y1 - y0) / 3, (z1 - z0) / 3) if bevel else 0
    return _obj(name, v, f, m, bev)


def cyl(cx, cy, r0, z0, z1, m, n=32, r1=None, bevel=0.0, name="cyl"):
    """세로 원기둥 (r1 을 주면 원뿔대)."""
    r1 = r0 if r1 is None else r1
    v = [(cx + r0 * math.cos(2 * math.pi * i / n), cy + r0 * math.sin(2 * math.pi * i / n), z0) for i in range(n)]
    v += [(cx + r1 * math.cos(2 * math.pi * i / n), cy + r1 * math.sin(2 * math.pi * i / n), z1) for i in range(n)]
    f = [tuple(range(n - 1, -1, -1)), tuple(range(n, 2 * n))]
    f += [(i, (i + 1) % n, n + (i + 1) % n, n + i) for i in range(n)]
    return _obj(name, v, f, m, bevel)


def disc_front(cx, cz, r, y_front, depth, m, n=40, name="disc"):
    """앞(-y)을 보는 원판: 축이 y."""
    y0, y1 = y_front, y_front + depth
    v = [(cx + r * math.cos(2 * math.pi * i / n), y0, cz + r * math.sin(2 * math.pi * i / n)) for i in range(n)]
    v += [(cx + r * math.cos(2 * math.pi * i / n), y1, cz + r * math.sin(2 * math.pi * i / n)) for i in range(n)]
    f = [tuple(range(n)), tuple(range(2 * n - 1, n - 1, -1))]
    f += [(i, n + i, n + (i + 1) % n, (i + 1) % n) for i in range(n)]
    return _obj(name, v, f, m, 0)


def legs(x0, y0, x1, y1, z1, m, t=0.05, inset=0.02):
    for lx, ly in ((x0 + inset, y0 + inset), (x1 - inset - t, y0 + inset),
                   (x0 + inset, y1 - inset - t), (x1 - inset - t, y1 - inset - t)):
        box(lx, ly, 0, lx + t, ly + t, z1, m, 0.004)


# ---------------------------------------------------------------- 물건별 모델
# 인자: (x0, y0, x1, y1) 바닥 발자국(월드 m, y0 이 카메라 쪽), h 높이, r 좌표표 행

class Wall:
    """벽 안쪽 면 기준 좌표로 물건을 붙입니다 (뒤쪽 벽과 왼쪽 벽에 같은 코드를 쓰려고).
    u = 벽을 따라 (뒤쪽 벽: 월드 x, 왼쪽 벽: 월드 y), v = 벽 면에서의 깊이 (방 안쪽이 −, 벽 속이 +), z = 높이."""

    def __init__(self, side):
        self.side = side
        self.face = BACK_Y if side == "back" else LEFT_X

    def box(self, u0, v0, z0, u1, v1, z1, m, bevel=0.004, name="wallbit"):
        if self.side == "back":
            return box(u0, self.face + v0, z0, u1, self.face + v1, z1, m, bevel, name)
        return box(self.face - v1, u0, z0, self.face - v0, u1, z1, m, bevel, name)

    def pt(self, u, v, z):
        return Vector((u, self.face + v, z)) if self.side == "back" else Vector((self.face - v, u, z))

    def rod(self, u, v, z0, z1, r, m, n=10, name="rod"):
        """세로 막대."""
        p = self.pt(u, v, 0)
        return cyl(p.x, p.y, r, z0, z1, m, n, name=name)

    def hrod(self, u0, u1, v, z, r, m, n=10, name="hrod"):
        """벽을 따라 누운 막대 (배관, 커튼 봉)."""
        ob = cyl(0, 0, r, 0, abs(u1 - u0), m, n, name=name)
        p = self.pt(min(u0, u1), v, z)
        ob.location = p
        ob.rotation_euler = (0, math.radians(90), 0) if self.side == "back" else (math.radians(-90), 0, 0)
        return ob

    def asset(self, name, u, z, scale=1.0, out=0.0, **kw):
        """벽에 거는 모델: 가운데 u, 아래 끝 z, 벽에서 out 만큼 띄움."""
        if self.side == "back":
            return try_asset(name, u - 0.5, self.face - 1.0, u + 0.5, self.face - out, z0=z, scale=scale,
                             anchor="back", **kw)
        return try_asset(name, self.face + out, u - 0.5, self.face + 1.0, u + 0.5, z0=z, scale=scale,
                         rot=90 + kw.pop("rot", 0), anchor="left", **kw)

    def u_of(self, g0, g1=None):
        """게임 좌표(뒤쪽 벽: x, 왼쪽 벽: y) → u. 두 값을 주면 (작은 u, 큰 u)."""
        f = (lambda g: g / render.PX_PER_M) if self.side == "back" else (lambda g: render.px_to_floor(0, g)[1])
        if g1 is None:
            return f(g0)
        a, b = f(g0), f(g1)
        return min(a, b), max(a, b)


def room_windows(room, side, a0, a1):
    """그 방 그 벽에서 u 범위 (a0, a1) 안에 있는 창: [(u0, u1, z0, z1, 모양)]."""
    wl = Wall(side)
    out = []
    for sd, g0, g1, z0, z1, style in WINDOWS.get(room, []):
        if sd != side:
            continue
        u0, u1 = wl.u_of(g0, g1)
        if a0 - 1e-6 <= u0 and u1 <= a1 + 1e-6:
            out.append((u0, u1, z0, z1, style))
    return sorted(out)


def window(wl, u0, u1, z0, z1, style):
    """창: 벽 구멍 둘레 틀, 창턱, 창살, 유리. 유리는 밤 렌더에서 밤하늘 빛을 내고 달빛(그림자 광선)은 통과시킵니다."""
    fm = {"sash": _M["wood_dark"], "factory": _M["metal_dark"], "bars": _M["wall_top"]}[style]
    c = 0.08 if style != "bars" else 0.10
    for a, b, za, zb in ((u0 - c, u0, z0 - c, z1 + c), (u1, u1 + c, z0 - c, z1 + c),
                         (u0 - c, u1 + c, z1, z1 + c)):
        wl.box(a, -0.03, za, b, 0.02, zb, fm, 0.006, "win_casing")
    wl.box(u0 - c - 0.03, -0.10, z0 - 0.06, u1 + c + 0.03, 0.03, z0, fm, 0.008, "win_sill")
    f = 0.045
    v0, v1 = 0.11, 0.16
    sm = fm if style != "bars" else _M["iron"]
    for a, b, za, zb in ((u0, u0 + f, z0, z1), (u1 - f, u1, z0, z1), (u0, u1, z0, z0 + f), (u0, u1, z1 - f, z1)):
        wl.box(a, v0, za, b, v1, zb, sm, 0.003, "win_frame")
    w = u1 - u0
    if style == "sash":                      # 위아래 두 짝, 짝마다 2×2 칸
        zm = (z0 + z1) / 2
        wl.box(u0, v0 - 0.01, zm - 0.03, u1, v1, zm + 0.03, sm, 0.003, "win_rail")
        wl.box((u0 + u1) / 2 - 0.015, v0 + 0.01, z0, (u0 + u1) / 2 + 0.015, v1, z1, sm, 0, "win_bar")
        for zz in ((z0 + zm) / 2, (zm + z1) / 2):
            wl.box(u0, v0 + 0.01, zz - 0.015, u1, v1, zz + 0.015, sm, 0, "win_bar")
    elif style == "factory":                 # 철제 격자창: 가로 약 0.42m, 세로 약 0.36m 칸
        nx = max(2, int(round(w / 0.42)))
        nz = max(2, int(round((z1 - z0) / 0.37)))
        for i in range(1, nx):
            uu = u0 + w * i / nx
            wl.box(uu - 0.012, v0 + 0.01, z0, uu + 0.012, v1, z1, sm, 0, "win_bar")
        for j in range(1, nz):
            zz = z0 + (z1 - z0) * j / nz
            wl.box(u0, v0 + 0.01, zz - 0.012, u1, v1, zz + 0.012, sm, 0, "win_bar")
    else:                                    # 쇠창살: 세로 봉 + 가로 띠 둘
        n = max(3, int(round(w / 0.13)))
        for i in range(1, n):
            wl.rod(u0 + w * i / n, 0.06, z0, z1, 0.014, _M["iron"], 8, "win_bar")
        for zz in (z0 + (z1 - z0) * 0.3, z0 + (z1 - z0) * 0.7):
            wl.box(u0, 0.045, zz - 0.02, u1, 0.075, zz + 0.02, _M["iron"], 0, "win_bar")
    pane = wl.box(u0, 0.13, z0, u1, 0.14, z1, _M["pane"], 0, "win_pane")
    pane.visible_shadow = False              # 달빛은 통과 (유리 자체는 밤하늘 빛을 냄)
    pane.visible_glossy = False              # 바닥에 창이 번들거리며 비치지 않게


def m_wall(x0, y0, x1, y1, h, r):
    side = (y1 - y0) > (x1 - x0)
    if r["_y"] >= 1200 or (side and r["_x"] >= 400):
        # 카메라 쪽 벽(앞쪽, 오른쪽): 잘라 낸 단면만 낮게. 카메라 B 는 오른쪽에서 비스듬히 보므로
        # 오른쪽 벽이 높으면 그 옆 바닥을 가림 (contract §3.2)
        box(x0, y0, 0, x1, y1, FRONT_WALL_H, _M["wall_top"], 0.005)
        return
    cut_r = not side and r["_x"] + r["_w"] >= 790    # 뒤쪽 벽 오른쪽 끝: 오른쪽 벽이 낮아 잘린 단면이 보임
    wl = Wall("left" if side else "back")
    a0, a1 = (y0, y1) if side else (x0, x1)
    T = (x1 - x0) if side else (y1 - y0)
    wins = room_windows(r["room"], wl.side, a0, a1) if HQ[0] else []
    cur = a0
    for u0, u1, z0, z1, style in wins:       # 창 구멍을 남기고 벽을 조각으로
        wl.box(cur, 0, 0, u0, T, h, _M["plaster"], 0.0, "wall")
        wl.box(u0, 0, 0, u1, T, z0, _M["plaster"], 0.0, "wall")
        wl.box(u0, 0, z1, u1, T, h, _M["plaster"], 0.0, "wall")
        window(wl, u0, u1, z0, z1, style)
        cur = u1
    wl.box(cur, 0, 0, a1, T, h, _M["plaster"], 0.0, "wall")
    if HQ[0]:                               # 두꺼운 윗면 마감(갓): 벽 두께가 보이게 (ref_10)
        box(x0 - 0.03, y0 - 0.03, h - 0.12, x1 + (0.0 if cut_r else 0.03), y1, h + 0.03, _M["wall_top"], 0.01)
    else:
        box(x0, y1 - 0.004, h - 0.03, x1, y1, h, _M["wall_top"], 0)        # 윗면 띠
        box(x0, y0, h - 0.002, x1, y1, h + 0.001, _M["wall_top"], 0)
    if r["_y"] + r["_h"] >= 1240 and side:
        box(x0, y0 - 0.004, 0, x1, y0 + 0.004, h, _M["wall_top"], 0)       # 앞쪽에서 잘린 옆 벽 끝면은 어둡게
    if cut_r:
        box(x1 - 0.004, y0 - 0.04, 0, x1 + 0.002, y1, h + 0.03, _M["wall_top"], 0)   # 잘린 끝면은 어둡게
    wainscot = not HQ[0] or ROOM_SURF.get(r["room"], {}).get("wainscot", True)
    if side and not HQ[0]:
        return
    if not side:
        a0 = max(a0, LEFT_X)                 # 뒤쪽 벽의 장식은 방 안쪽 구간만 (왼쪽 벽 두께 안은 빼고)
    if wainscot:                             # 아래 판자벽 + 틀(세로대) + 걸레받이
        wl.box(a0, -0.025, 0, a1, 0.01, 1.0, _M["wainscot"], 0.006, "wainscot")
        wl.box(a0, -0.04, 0.97, a1, 0.01, 1.04, _M["wood_dark"], 0.006, "wainscot_rail")
        wl.box(a0, -0.04, 0, a1, 0.0, 0.13, _M["wood_dark"], 0.004, "skirting")
        if HQ[0]:
            n = max(1, int(round((a1 - a0) / 0.62)))
            for i in range(n + 1):
                uu = a0 + (a1 - a0) * i / n
                wl.box(max(a0, uu - 0.04), -0.036, 0.13, min(a1, uu + 0.04), 0.0, 0.97, _M["wood_dark"], 0.004,
                       "wainscot_stile")
            wl.box(a0, -0.034, 0.80, a1, 0.0, 0.86, _M["wood_dark"], 0.004, "wainscot_rail2")
    else:                                    # 판자벽 없는 방: 걸레받이만
        wl.box(a0, -0.022, 0, a1, 0.0, 0.16, _M["wall_top"], 0.004, "skirting")
    if HQ[0] and ROOM_SURF.get(r["room"], {}).get("cornice", wainscot):   # 천장 몰딩 (잘린 벽 윗면 바로 아래)
        wl.box(a0, -0.05, 2.93, a1, 0.0, 3.08, _M["trim"], 0.012, "cornice")
        wl.box(a0, -0.025, 2.86, a1, 0.0, 2.93, _M["trim"], 0.008, "cornice2")


DOOR_SPILL = []             # 밤 조명이 쓸 문 자리: (왼쪽/오른쪽, y0, y1)
FRONT_GAPS = []             # 앞벽의 문 자리 (출구, 안쪽 방 키패드 문): (x0, x1)


def door_leaf(wl, u_hinge, direction, w, zt=2.25):
    """벽에 붙여 활짝 열어 둔 문짝 (경첩 u_hinge 에서 direction(±1) 쪽으로 w). 벽에서 5cm 두께라 길을 막지 않음."""
    u0, u1 = sorted((u_hinge, u_hinge + direction * w))
    wl.box(u0, -0.065, 0.02, u1, -0.015, zt, _M["door"], 0.006, "door_leaf")
    for a, b, za, zb in ((u0, u0 + 0.10, 0.02, zt), (u1 - 0.10, u1, 0.02, zt), (u0, u1, 0.02, 0.22),
                         (u0, u1, zt - 0.14, zt), (u0, u1, 1.02, 1.14)):
        wl.box(a, -0.075, za, b, -0.06, zb, _M["door"], 0.004, "door_rail")    # 문 울거미 (살짝 도드라짐)
    uk = u_hinge + direction * (w - 0.09)
    p = wl.pt(uk, -0.10, 1.05)
    cyl(p.x, p.y, 0.028, 1.02, 1.08, _M["brass"], 12, name="door_knob")
    for zz in (0.25, 1.1, 1.95):             # 경첩
        wl.box(u_hinge - 0.015, -0.08, zz, u_hinge + 0.015, -0.01, zz + 0.10, _M["brass"], 0.003, "hinge")


def m_door(x0, y0, x1, y1, h, r):
    # 옆 벽 문: 벽 두께 안의 문턱 + 벽 끝의 진한 나무 문틀 기둥
    wt = 30.0 / render.PX_PER_M
    right = r["_x"] >= 400
    a, b = (x1 - wt, x1) if right else (x0, x0 + wt)
    box(a, y0, -0.005, b, y1, 0.012, _M["wood_dark"], 0.004)
    t = 0.10
    post_h = FRONT_WALL_H + 0.05 if right else 2.3      # 오른쪽 벽은 낮게 잘라 내므로 문틀도 낮게
    for yy in (y0 - t, y1):
        box(a - 0.02, yy, 0, b + 0.02, yy + t, post_h, _M["wood_dark"], 0.006)
    DOOR_SPILL.append(("right" if right else "left", y0, y1))
    if right or not HQ[0]:
        return
    # 왼쪽 벽 문 (12/06): 문 위 벽과 윗틀, 건너편 방 바닥 한 줄, 활짝 열어 벽에 붙인 문짝 둘
    box(a, y0, post_h, b, y1, WALL_H, _M["plaster"], 0.0, "lintel")
    box(a - 0.03, y0, WALL_H - 0.12, b + 0.03, y1, WALL_H + 0.03, _M["wall_top"], 0.01, "lintel_cap")
    box(a - 0.02, y0 - t, post_h, b + 0.02, y1 + t, post_h + 0.12, _M["wood_dark"], 0.006, "door_head")
    wl = Wall("left")
    if ROOM_SURF.get(r["room"], {}).get("wainscot", True):
        wl.box(y0, -0.05, 2.93, y1, 0.0, 3.08, _M["trim"], 0.012, "cornice")
        wl.box(y0, -0.025, 2.86, y1, 0.0, 2.93, _M["trim"], 0.008, "cornice2")
    nb = NEIGHBOUR_FLOOR.get(r["room"])
    if nb:
        if "floor_nb" not in _M:
            _M["floor_nb"] = pbr("floor_nb", nb, rot=90 if nb == "herringbone_parquet" else 0, rough=1.4, spec=0.15,
                                 normal=FLOOR_NORMAL, tint=(1.25, 1.12, 1.0) if nb == "old_wood_floor" else (1, 1, 1))
        box(a - 0.33, y0, -0.03, a, y1, 0.0, _M["floor_nb"], 0, "floor_next")
    w = (y1 - y0) / 2
    door_leaf(wl, y1 + t, 1, w)
    door_leaf(wl, y0 - t, -1, w)


def m_exit(x0, y0, x1, y1, h, r):
    FRONT_GAPS.append((x0, x1))
    box(x0 + 0.05, y0 + 0.05, 0, x1 - 0.05, y1 - 0.03, 0.012, _M["cloth"], 0.004)


def m_keypad_door(x0, y0, x1, y1, h, r):
    if r["_y"] >= 1200:                      # 안쪽 방 앞쪽(잘라 낸 벽): 문턱 철판과 낮은 문틀
        FRONT_GAPS.append((x0, x1))
        box(x0, y0, 0, x1, y1, 0.02, _M["metal_dark"], 0.004)
        box(x0 - 0.12, y0, 0, x0, y1, FRONT_WALL_H + 0.05, _M["metal_dark"], 0.004)
        box(x1, y0, 0, x1 + 0.12, y1, FRONT_WALL_H + 0.05, _M["metal_dark"], 0.004)
        return
    # 창고 뒤쪽 벽: 철문 + 문틀 + 키패드
    box(x0 - 0.10, y0 - 0.02, 0, x1 + 0.10, y1, h + 0.12, _M["metal_dark"], 0.01)
    box(x0, y0 - 0.04, 0, x1, y1, h, _M["metal"], 0.01)
    for zz in (0.5, 1.2, 1.9):
        box(x0 + 0.06, y0 - 0.05, zz, x1 - 0.06, y0 - 0.03, zz + 0.04, _M["metal_dark"], 0.004)
    kx = x1 + 0.16
    box(kx, y1 - 0.08, 1.15, kx + 0.24, y1 + 0.0, 1.55, _M["metal_dark"], 0.01)
    box(kx + 0.03, y1 - 0.09, 1.20, kx + 0.21, y1 - 0.07, 1.50, _M["dark"], 0.004)
    if HQ[0]:                                # 12/06: 키패드의 빨간 잠금 표시등, 문 위 벽 (전에는 뚫려 있었음)
        led(kx + 0.12, y1 - 0.095, 1.46, energy=0.35, light_at=(kx + 0.12, y1 - 0.20, 1.46))
        if h + 0.12 < WALL_H - 0.15:
            box(x0, BACK_Y, h + 0.12, x1, OUT_Y, WALL_H, _M["plaster"], 0.0, "lintel")
            box(x0 + 0.03, BACK_Y - 0.03, WALL_H - 0.12, x1 - 0.03, OUT_Y, WALL_H + 0.03, _M["wall_top"], 0.0,
                "lintel_cap")


def m_safe(x0, y0, x1, y1, h, r, big=False):
    box(x0, y0, 0, x1, y1, h, _M["safe"], 0.02)
    inset = 0.08 if big else 0.06
    box(x0 + inset, y0 - 0.015, inset + 0.06, x1 - inset, y0 + 0.01, h - inset, _M["safe"], 0.012)
    cx = (x0 + x1) / 2
    cz = h * 0.58
    disc_front(cx, cz, 0.15 if big else 0.10, y0 - 0.03, 0.03, _M["brass"])
    disc_front(cx, cz, 0.06 if big else 0.04, y0 - 0.06, 0.04, _M["brass"])
    hx = x1 - inset - 0.10
    box(hx - 0.02, y0 - 0.06, cz - 0.20, hx + 0.02, y0 - 0.015, cz + 0.02, _M["metal"], 0.008)
    if big:
        for zz in (0.25, h - 0.35):
            box(x0 - 0.03, y0 - 0.02, zz, x0 + 0.05, y0 + 0.06, zz + 0.12, _M["metal_dark"], 0.008)
        box(x0, y0, 0, x1, y1, 0.08, _M["metal_dark"], 0.006)


def m_clock(x0, y0, x1, y1, h, r):
    cx = (x0 + x1) / 2
    w = x1 - x0
    box(x0, y0, 0, x1, y1, 0.35, _M["wood_dark"], 0.01)
    box(x0 + w * 0.12, y0 + 0.02, 0.35, x1 - w * 0.12, y1 - 0.02, 1.45, _M["wood"], 0.01)
    box(cx - w * 0.18, y0 + 0.01, 0.55, cx + w * 0.18, y0 + 0.03, 1.30, _M["glass"], 0.004)
    disc_front(cx, 0.75, w * 0.12, y0 + 0.0, 0.01, _M["brass"])
    box(x0, y0, 1.45, x1, y1, h, _M["wood_dark"], 0.012)
    disc_front(cx, 1.72, w * 0.32, y0 - 0.01, 0.012, _M["white"])
    box(cx - 0.004, y0 - 0.02, 1.72, cx + 0.004, y0 - 0.012, 1.86, _M["dark"], 0)
    box(cx, y0 - 0.02, 1.716, cx + 0.10, y0 - 0.012, 1.724, _M["dark"], 0)


def m_desk(x0, y0, x1, y1, h, r, items=True):
    box(x0, y0, h - 0.05, x1, y1, h, _M["wood"], 0.012)
    legs(x0, y0, x1, y1, h - 0.05, _M["wood_dark"])
    box(x1 - 0.45, y0 + 0.05, h - 0.30, x1 - 0.05, y1 - 0.05, h - 0.05, _M["wood_dark"], 0.008)
    if not items:
        return
    if r["id"] == "c_guard_desk":            # 무전기(무전 도청, 이슈 #33) + 작은 순찰 일지 + 스탠드
        box(x0 + 0.08, y0 + 0.14, h, x0 + 0.36, y0 + 0.50, h + 0.012, _M["paper"], 0.003)
        radio(x0 + 0.50, y0 + 0.16, h)
        cyl(x1 - 0.35, y1 - 0.25, 0.08, h, h + 0.03, _M["lamp"])
        cyl(x1 - 0.35, y1 - 0.25, 0.012, h + 0.03, h + 0.38, _M["metal"], 12)
        cyl(x1 - 0.35, y1 - 0.25, 0.16, h + 0.32, h + 0.48, _M["lamp"], 32, r1=0.07)
    else:                                    # 서류 몇 장
        rnd = random.Random(r["id"])
        for i in range(3):
            px = x0 + 0.2 + rnd.random() * (x1 - x0 - 0.7)
            py = y0 + 0.1 + rnd.random() * (y1 - y0 - 0.5)
            box(px, py, h, px + 0.30, py + 0.22, h + 0.004 * (i + 1), _M["paper"], 0)


def radio(bx0, by0, h):
    """책상 위에 누운 무전기 (조사 그림 obj_c_guard_desk 와 같은 모양): 몸통, 빈 표시창, 다이얼, 안테나."""
    box(bx0, by0, h, bx0 + 0.17, by0 + 0.34, h + 0.06, _M["dark"], 0.015)
    box(bx0 + 0.03, by0 + 0.22, h + 0.06, bx0 + 0.14, by0 + 0.30, h + 0.064, _M["lamp"], 0.003)
    cyl(bx0 + 0.085, by0 + 0.10, 0.045, h + 0.06, h + 0.085, _M["metal_dark"], 20)
    box(bx0 + 0.02, by0 + 0.34, h + 0.01, bx0 + 0.06, by0 + 0.56, h + 0.045, _M["dark"], 0.015)


def m_cabinet(x0, y0, x1, y1, h, r):
    box(x0, y0, 0.08, x1, y1, h, _M["wood"], 0.012)
    box(x0 - 0.02, y0 - 0.02, h - 0.08, x1 + 0.02, y1, h + 0.02, _M["wood_dark"], 0.01)
    box(x0, y0, 0, x1, y1, 0.10, _M["wood_dark"], 0.006)
    mid = (x0 + x1) / 2
    for a, b in ((x0 + 0.06, mid - 0.02), (mid + 0.02, x1 - 0.06)):
        box(a, y0 - 0.02, 0.2, b, y0 + 0.01, h - 0.15, _M["wood_dark"], 0.008)
        box(a + 0.04, y0 - 0.03, 0.26, b - 0.04, y0 - 0.01, h - 0.21, _M["wood"], 0.006)
    for kx in (mid - 0.07, mid + 0.05):
        box(kx, y0 - 0.06, 1.05, kx + 0.02, y0 - 0.02, 1.12, _M["brass"], 0.004)


def m_bench(x0, y0, x1, y1, h, r):
    box(x0, y0, h - 0.05, x1, y1, h, _M["wood"], 0.01)
    legs(x0, y0, x1, y1, h - 0.05, _M["wood_dark"], 0.06, 0.08)
    box(x0, y1 - 0.06, h, x1, y1, h + 0.45, _M["wood"], 0.01)


def m_photo(x0, y0, x1, y1, h, r):
    box(x0, y0, h - 0.04, x1, y1, h, _M["wood_dark"], 0.01)
    legs(x0, y0, x1, y1, h - 0.04, _M["wood_dark"], 0.045, 0.05)
    box(x0 + 0.08, y0 + 0.08, 0.15, x1 - 0.08, y1 - 0.08, 0.18, _M["wood_dark"], 0.004)
    cx = x0 + (x1 - x0) * 0.35
    box(cx - 0.16, y1 - 0.22, h, cx + 0.16, y1 - 0.18, h + 0.26, _M["brass"], 0.004)
    box(cx - 0.13, y1 - 0.225, h + 0.03, cx + 0.13, y1 - 0.215, h + 0.23, _M["canvas"], 0)
    cyl(x1 - 0.30, (y0 + y1) / 2, 0.07, h, h + 0.22, _M["white"], 24, r1=0.05)


def m_workbench(x0, y0, x1, y1, h, r):
    box(x0, y0, h - 0.08, x1, y1, h, _M["wood_light"], 0.012)
    legs(x0, y0, x1, y1, h - 0.08, _M["wood"], 0.09, 0.05)
    box(x0 + 0.08, y0 + 0.08, 0.18, x1 - 0.08, y1 - 0.08, 0.22, _M["wood"], 0.006)
    # 바이스와 공구
    box(x0 + 0.10, y0 - 0.08, h - 0.05, x0 + 0.40, y0 + 0.20, h + 0.14, _M["machine"], 0.01)
    box(x0 + 0.20, y0 - 0.14, h + 0.02, x0 + 0.30, y0 - 0.08, h + 0.06, _M["metal"], 0.004)
    rnd = random.Random("workbench")
    for i in range(4):
        px = x0 + 0.8 + i * 0.35
        box(px, y0 + 0.2 + rnd.random() * 0.3, h, px + 0.05, y0 + 0.5 + rnd.random() * 0.3, h + 0.03,
            _M["metal"] if i % 2 else _M["wood_dark"], 0.004)
    box(x1 - 0.55, y1 - 0.45, h, x1 - 0.15, y1 - 0.15, h + 0.18, _M["wood"], 0.008)


def m_toolchest(x0, y0, x1, y1, h, r):
    box(x0, y0, 0, x1, y1, h, _M["red"], 0.015)
    n = 5
    for i in range(n):
        z = 0.08 + i * (h - 0.25) / n
        box(x0 + 0.05, y0 - 0.015, z, x1 - 0.05, y0 + 0.01, z + (h - 0.25) / n - 0.03, _M["red"], 0.008)
        box((x0 + x1) / 2 - 0.12, y0 - 0.035, z + 0.05, (x0 + x1) / 2 + 0.12, y0 - 0.015, z + 0.07,
            _M["metal"], 0.003)
    box(x0 - 0.01, y0 - 0.01, h - 0.12, x1 + 0.01, y1 + 0.01, h, _M["metal_dark"], 0.01)


def m_shelf(x0, y0, x1, y1, h, r):
    t = 0.04
    box(x0, y0, 0, x0 + t, y1, h, _M["wood_dark"], 0.004)
    box(x1 - t, y0, 0, x1, y1, h, _M["wood_dark"], 0.004)
    box(x0, y1 - 0.02, 0, x1, y1, h, _M["wood"], 0)
    rnd = random.Random(r["id"])
    for i in range(5):
        z = 0.05 + i * (h - 0.1) / 4
        box(x0, y0, z, x1, y1, z + 0.03, _M["wood"], 0.004)
        if i == 4:
            break
        px = x0 + t + 0.02
        while px < x1 - t - 0.15:
            w = 0.10 + rnd.random() * 0.22
            hh = 0.12 + rnd.random() * 0.25
            mm = rnd.choice([_M["wood_light"], _M["paper"], _M["metal"], _M["red"], _M["machine"]])
            if rnd.random() < 0.3:
                cyl(px + w / 2, (y0 + y1) / 2, min(w, y1 - y0) / 2.4, z + 0.03, z + 0.03 + hh, _M["glass"], 16)
            else:
                box(px, y0 + 0.04, z + 0.03, min(px + w, x1 - t - 0.02), y1 - 0.06, z + 0.03 + hh, mm, 0.004)
            px += w + 0.04


def m_lathe(x0, y0, x1, y1, h, r):
    box(x0 + 0.05, y0 + 0.05, 0, x0 + 0.45, y1 - 0.05, h - 0.35, _M["machine"], 0.012)
    box(x1 - 0.45, y0 + 0.05, 0, x1 - 0.05, y1 - 0.05, h - 0.35, _M["machine"], 0.012)
    box(x0, y0 + 0.15, h - 0.35, x1, y1 - 0.15, h - 0.25, _M["metal_dark"], 0.008)
    box(x0, y0 + 0.1, h - 0.25, x0 + 0.45, y1 - 0.1, h, _M["machine"], 0.015)
    disc_front(x0 + 0.62, h - 0.12, 0.10, y0 + 0.30, 0.20, _M["metal"])
    box(x1 - 0.40, y0 + 0.2, h - 0.25, x1 - 0.12, y1 - 0.2, h - 0.08, _M["machine"], 0.01)
    if HQ[0]:                                # 12/06: 켜진 채 남은 빨간 표시등, 손바퀴, 바닥 쇳가루 깔판
        led(x0 + 0.12, y0 + 0.085, h - 0.07, energy=0.3, light_at=(x0 + 0.12, y0 - 0.05, h - 0.02))
        disc_front(x1 - 0.26, h - 0.30, 0.09, y0 + 0.14, 0.02, _M["metal"], 20, "lathe_wheel")
        box(x0 - 0.1, y0 - 0.25, 0, x1 + 0.1, y0 + 0.02, 0.006, _M["metal_dark"], 0.002, "lathe_mat")


def m_calendar(x0, y0, x1, y1, h, r):
    yb = y1 - 0.02                      # 벽에 붙임 (발자국의 뒤쪽 끝 = 벽 앞면)
    box(x0 + 0.05, yb, h - 0.65, x1 - 0.05, yb + 0.015, h, _M["paper"], 0.003)
    box(x0 + 0.05, yb - 0.005, h - 0.12, x1 - 0.05, yb + 0.012, h - 0.02, _M["red"], 0.002)
    for i in range(4):
        for j in range(5):
            gx = x0 + 0.12 + j * (x1 - x0 - 0.24) / 5
            gz = h - 0.22 - i * 0.11
            box(gx, yb - 0.004, gz, gx + 0.06, yb, gz + 0.06, _M["canvas"], 0)


def m_boxes(x0, y0, x1, y1, h, r):
    rnd = random.Random(r["id"])
    w, d = x1 - x0, y1 - y0
    layers = [[(0, 0, 0.5, 1), (0.5, 0, 1, 1)], [(0.08, 0.1, 0.55, 0.9), (0.55, 0.15, 0.95, 0.85)], [(0.25, 0.2, 0.7, 0.8)]]
    z = 0
    lh = h / 3
    for layer in layers:
        for a, b, c, e in layer:
            j = rnd.uniform(-0.03, 0.03)
            bx0, by0, bx1, by1 = x0 + a * w + 0.01 + j, y0 + b * d + 0.01, x0 + c * w - 0.01 + j, y0 + e * d - 0.01
            box(bx0, by0, z, bx1, by1, z + lh - 0.01, _M["wood_light"], 0.012)
            for zz in (z + 0.03, z + lh - 0.07):
                box(bx0 - 0.005, by0 - 0.012, zz, bx1 + 0.005, by0, zz + 0.04, _M["wood"], 0.003)
        z += lh


def m_barrels(x0, y0, x1, y1, h, r):
    d = y1 - y0
    rr = min(d / 2, (x1 - x0) / 4.0)
    n = max(2, int((x1 - x0) // (2 * rr)))
    for i in range(n):
        cx = x0 + rr + i * (x1 - x0 - 2 * rr) / max(1, n - 1) if n > 1 else (x0 + x1) / 2
        cy = (y0 + y1) / 2
        cyl(cx, cy, rr * 0.92, 0, h, _M["wood"], 36)
        for zz in (0.12, h / 2 - 0.03, h - 0.15):
            cyl(cx, cy, rr * 0.95, zz, zz + 0.05, _M["metal_dark"], 36)
        cyl(cx, cy, rr * 0.85, h, h + 0.01, _M["wood_dark"], 36)


def m_crate(x0, y0, x1, y1, h, r):
    box(x0, y0, 0, x1, y1, h, _M["wood_light"], 0.012)
    for zz in (0.04, h - 0.10):
        box(x0 - 0.005, y0 - 0.015, zz, x1 + 0.005, y0, zz + 0.06, _M["wood"], 0.004)
    box(x0 - 0.005, y0 - 0.015, 0.04, x0 + 0.06, y0, h - 0.04, _M["wood"], 0.004)
    box(x1 - 0.06, y0 - 0.015, 0.04, x1 + 0.005, y0, h - 0.04, _M["wood"], 0.004)
    box(x0 + 0.25, y0 + 0.2, h, x0 + 0.55, y0 + 0.45, h + 0.004, _M["paper"], 0)


def m_portrait(x0, y0, x1, y1, h, r):
    yb = y1 - 0.02
    box(x0, yb - 0.04, h - 1.0, x1, yb, h, _M["brass"], 0.01)
    box(x0 + 0.08, yb - 0.045, h - 0.92, x1 - 0.08, yb - 0.04, h - 0.08, _M["canvas"], 0)
    # 단순한 실루엣 (얼굴 없이 어깨와 머리)
    cx = (x0 + x1) / 2
    box(cx - 0.32, yb - 0.05, h - 0.92, cx + 0.32, yb - 0.045, h - 0.62, _M["wood_dark"], 0)
    disc_front(cx, h - 0.47, 0.14, yb - 0.052, 0.004, _M["wood"])


def m_pillar(x0, y0, x1, y1, h, r):
    # 고품질: 벽과 같은 회벽 기둥에 벽 윗면과 같은 회색 받침·머리 (대리석 무늬는 타일 줄눈이 보여서 안 씀)
    shaft = _M["plaster"] if HQ[0] else _M["stone"]
    cap = _M["wall_top"] if HQ[0] else _M["stone"]
    box(x0 - 0.04, y0 - 0.04, 0, x1 + 0.04, y1 + 0.04, 0.18, cap, 0.01)
    box(x0 + 0.03, y0 + 0.03, 0.18, x1 - 0.03, y1 - 0.03, h - 0.20, shaft, 0.01)
    box(x0 - 0.04, y0 - 0.04, h - 0.20, x1 + 0.04, y1 + 0.04, h, cap, 0.01)


def m_generic(x0, y0, x1, y1, h, r):
    box(x0, y0, 0, x1, y1, h, _M["wood"], 0.01)


BUILDERS = {
    "c_clock": m_clock, "c_guard_desk": m_desk, "c_cabinet": m_cabinet, "c_bench": m_bench,
    "c_photo": m_photo, "workbench": m_workbench, "w_toolchest": m_toolchest, "w_shelf": m_shelf,
    "w_lathe": m_lathe, "s_calendar": m_calendar, "s_boxes": m_boxes, "s_barrels": m_barrels,
    "s_crate_note": m_crate, "v_portrait": m_portrait, "v_pillar": m_pillar, "v_desk": m_desk,
    "safe_small": m_safe, "safe_main": lambda *a: m_safe(*a, big=True),
}
KIND_BUILDERS = {"wall": m_wall, "door": m_door, "exit": m_exit, "keypad_door": m_keypad_door}


# ---------------------------------------------------------------- 고품질: Poly Haven 모델로 (contract §2, 12/05)
# 모델은 발자국 안에 맞춰 넣고, 조사 그림과 모양이 이어져야 하는 것(무전기)은 직접 지은 모델을 둡니다.

def hq_clock(x0, y0, x1, y1, h, r):
    place_asset("vintage_grandfather_clock_01", x0, y0, x1, y1, h)


def hq_guard_desk(x0, y0, x1, y1, h, r):
    b = place_asset("metal_office_desk", x0, y0, x1, y1, h)
    # 철제 책상에 나무 상판 (조사 그림 obj_c_guard_desk 의 갈색 책상면과 맞춤)
    box(b[0] + 0.01, b[1] + 0.01, b[5], b[3] - 0.01, b[4] - 0.01, b[5] + 0.025, _M["desk_top"], 0.008, "desk_top")
    top = b[5] + 0.025
    place_asset("clipboard", x0 + 0.10, b[1] + 0.10, x0 + 0.45, b[1] + 0.55, z0=top, scale=1.0, rot=-8, back=False)
    radio(x0 + 0.62, b[1] + 0.14, top)
    # 12/06: 켜 둔 스탠드, 무전기 표시등, 서류 더미, 머그잔
    led(x0 + 0.62 + 0.15, b[1] + 0.14 + 0.19, top + 0.062, "led_green", (0.1, 1.0, 0.25), 0.12, 0.009)
    banker_lamp(b[3] - 0.34, b[4] - 0.24, top, lit=True)
    paper_stack(b[3] - 0.78, b[1] + 0.30, top, 0.04, 12)
    mug(x0 + 1.02, b[1] + 0.50, top)


def hq_cabinet(x0, y0, x1, y1, h, r):
    b = place_asset("vintage_cabinet_01", x0, y0, x1, y1, h)
    cx = (b[0] + b[3]) / 2
    try_asset("ceramic_vase_01", cx - 0.62, b[4] - 0.45, cx - 0.38, b[4] - 0.15, z0=b[5] - 0.22, scale=0.8, back=False)


def hq_bench(x0, y0, x1, y1, h, r):
    place_asset("painted_wooden_bench", x0, y0, x1, y1, 0.95, stretch_x=1.7)


def hq_photo(x0, y0, x1, y1, h, r):
    b = place_asset("ClassicConsole_01", x0, y0, x1, y1, 0.8, stretch_x=1.25)
    top, yb = b[5], b[4]
    cx = x0 + (x1 - x0) * 0.35
    place_asset("standing_picture_frame_01", cx - 0.2, yb - 0.30, cx + 0.2, yb - 0.08, z0=top, scale=1.6,
                rot=10, back=False)
    place_asset("standing_picture_frame_01", cx + 0.25, yb - 0.32, cx + 0.55, yb - 0.12, z0=top, scale=1.2,
                rot=-15, back=False)
    try_asset("brass_vase_01", x1 - 0.42, yb - 0.38, x1 - 0.18, yb - 0.14, z0=top, scale=0.55, back=False)


def hq_toolchest(x0, y0, x1, y1, h, r):
    b = place_asset("metal_tool_chest", x0, y0, x1, y1, h)
    try_asset("metal_jerrycan", b[0] + 0.10, b[1] + 0.08, b[0] + 0.50, b[4] - 0.08, z0=b[5], scale=0.75, back=False,
              rot=15)


def hq_workbench(x0, y0, x1, y1, h, r):
    """작업대는 발자국(2.7×1.4m)에 맞는 에셋이 없어 직접 짓고, 위에 바이스·공구함을 올립니다."""
    box(x0, y0, h - 0.07, x1, y1, h, _M["wood_light"], 0.012)
    legs(x0, y0, x1, y1, h - 0.07, _M["wood"], 0.09, 0.05)
    box(x0 + 0.08, y0 + 0.08, 0.16, x1 - 0.08, y1 - 0.08, 0.20, _M["wood"], 0.006)
    place_asset("bench_vice_01", x0 + 0.05, y0 - 0.05, x0 + 0.45, y0 + 0.40, z0=h, scale=1.3, rot=90, back=False)
    place_asset("metal_toolbox", x0 + 1.0, y1 - 0.55, x0 + 1.6, y1 - 0.10, z0=h, scale=1.5, rot=-12)
    place_asset("old_drill_press", x1 - 0.70, y1 - 0.70, x1 - 0.10, y1 - 0.05, z0=h, scale=0.8)
    rnd = random.Random("workbench")
    for i in range(4):                       # 잔 공구 (나무 손잡이·쇠막대)
        px = x0 + 0.8 + i * 0.32
        box(px, y0 + 0.2 + rnd.random() * 0.3, h, px + 0.04, y0 + 0.45 + rnd.random() * 0.3, h + 0.03,
            _M["metal"] if i % 2 else _M["wood_dark"], 0.004)
    # 12/06: 켜 둔 작업등 (작업대 앞쪽 위 낮게), 도면, 다이얼 부품, 작업대 밑 상자
    # 등은 작업대 앞 가장자리 위, 꼭대기 2.45m 아래: 등이 가리는 바닥이 작업대가 이미 가리는 뒤쪽 0.7m 안에 들어옴
    pendant(x0 + 1.25, y0 + 0.14, h + 0.58, lit=True, energy=110.0, scale=0.7, cord=False)
    flat(x0 + 1.05, y0 + 0.30, h, 0.60, 0.42, 0.002, _M["blueprint"], -8, "bench_blueprint")
    for i, (dx, dy, rr) in enumerate(((0.62, 0.22, 0.07), (0.72, 0.36, 0.045), (1.52, 0.18, 0.055))):
        cyl(x0 + dx, y0 + dy, rr, h, h + 0.025, _M["brass"], 24, name="dial_part")
        cyl(x0 + dx, y0 + dy, rr * 0.45, h + 0.025, h + 0.05, _M["brass"], 16, name="dial_part")
    try_asset("wooden_crate_01", x0 + 0.25, y0 + 0.25, x0 + 0.95, y1 - 0.25, 0.42, z0=0.20, back=False)
    try_asset("metal_toolbox", x0 + 1.5, y0 + 0.3, x0 + 2.1, y1 - 0.3, z0=0.20, scale=1.4, back=False, rot=8)


def hq_shelf(x0, y0, x1, y1, h, r):
    """철제 선반 두 개를 나란히 (발자국 너비 2m)."""
    mid = (x0 + x1) / 2
    shelves = [place_asset("steel_frame_shelves_01", a, y0, b, y1, h) for a, b in ((x0, mid), (mid, x1))]
    top = shelves[0][5]
    levels = [0.299, 0.533, 0.771]           # 선반 판 윗면 높이 (모델에서 잰 0.64·1.14·1.65m ÷ 2.14m)
    for i, (sx0, sy0, _, sx1, sy1, _) in enumerate(shelves):
        for j, f in enumerate(levels):
            if (i + j) % 3 == 2:
                continue
            z = top * f
            name = ("cardboard_box_01", "metal_toolbox", "wooden_crate_01")[(i + j) % 3]
            place_asset(name, sx0 + 0.08, sy0 + 0.05, sx1 - 0.08, sy1 - 0.04, 0.32, z0=z, rot=0 if j % 2 else 90)


def stack(x0, y0, x1, y1, layers):
    """에셋 더미: layers = [[(에셋, fx0, fx1, fy0, fy1, 높이, 회전[, keep]), ...], ...]
    (f = 발자국 안의 비율, fy0 이 앞). 각 물건은 아래층에서 겹치는 물건들 윗면 중 가장 높은 곳에 올립니다."""
    below = []                               # (x0, y0, x1, y1, 윗면)
    w, d = x1 - x0, y1 - y0
    for layer in layers:
        placed = []
        for item in layer:
            name, fa, fb, ga, gb, hh, rot = item[:7]
            keep = item[7] if len(item) > 7 else None
            rx0, rx1, ry0, ry1 = x0 + fa * w, x0 + fb * w, y0 + ga * d, y0 + gb * d
            z = max([t for (bx0, by0, bx1, by1, t) in below
                     if bx0 < rx1 and rx0 < bx1 and by0 < ry1 and ry0 < by1] or [0.0])
            b = place_asset(name, rx0, ry0, rx1, ry1, hh, rot=rot, z0=z, keep=keep, back=keep is None)
            placed.append((b[0], b[1], b[3], b[4], b[5]))
        below = placed + below


def hq_boxes(x0, y0, x1, y1, h, r):
    """숨는 곳(hide): 캐릭터(약 2m)가 뒤에 서면 거의 가리게, 뒤쪽 왼편이 높은 계단 모양 더미 (약 1.9m).
    받은 상자 모델은 낮고 납작해서(나무 상자 0.32~0.45m) 크게 키우고 4층으로 쌓습니다."""
    stack(x0, y0, x1, y1, [
        [("wooden_crate_02", 0.00, 0.92, 0.50, 1.00, 0.70, 0),          # 뒤: 긴 나무 상자
         ("cardboard_box_01", 0.00, 0.30, 0.00, 0.48, 0.48, 0),          # 앞: 종이 상자 셋
         ("cardboard_box_01", 0.32, 0.62, 0.00, 0.48, 0.48, 3),
         ("cardboard_box_01", 0.66, 0.96, 0.02, 0.48, 0.46, -5)],
        [("wooden_crate_02", 0.04, 0.84, 0.52, 0.98, 0.60, 2),
         ("cardboard_box_01", 0.02, 0.30, 0.02, 0.46, 0.45, -4),
         ("cardboard_box_01", 0.34, 0.62, 0.04, 0.46, 0.42, 6)],
        [("cardboard_box_01", 0.08, 0.36, 0.56, 0.98, 0.50, 0),
         ("cardboard_box_01", 0.40, 0.66, 0.56, 0.98, 0.45, -6)],
        [("cardboard_box_01", 0.12, 0.32, 0.62, 0.95, 0.34, 8)],
    ])


def hq_barrels(x0, y0, x1, y1, h, r):
    """숨는 곳(hide): 통 두 개 위에 나무 상자·종이 상자 (약 1.4~1.7m)."""
    stack(x0, y0, x1, y1, [
        [("wooden_barrels_01", 0.00, 0.55, 0.25, 1.00, 1.06, 0, ["wooden_barrels_01_barrel01"]),
         ("wooden_barrels_01", 0.52, 1.00, 0.00, 0.75, 1.00, 15, ["wooden_barrels_01_barrel02"])],
        [("wooden_crate_02", 0.00, 0.55, 0.30, 0.95, 0.40, 8),
         ("cardboard_box_01", 0.58, 0.95, 0.05, 0.65, 0.40, -10)],
        [("cardboard_box_01", 0.10, 0.40, 0.40, 0.85, 0.30, 20)],
    ])


def hq_crate_note(x0, y0, x1, y1, h, r):
    b = place_asset("wooden_crate_02", x0, y0, x1, y1, h)
    top = b[5]
    cx, cy = (b[0] + b[3]) / 2, (b[1] + b[4]) / 2
    box(cx - 0.20, cy - 0.10, top, cx + 0.10, cy + 0.12, top + 0.004, _M["paper"], 0, "note")   # 메모


def hq_vault_desk(x0, y0, x1, y1, h, r):
    """금고 방 책상: Poly Haven 나무 탁자 + 서류·작은 금속 상자."""
    b = place_asset("WoodenTable_03", x0, y0, x1, y1, h, stretch_x=1.4)
    top = b[5]
    cx = (b[0] + b[3]) / 2
    box(cx - 0.55, b[1] + 0.15, top, cx - 0.15, b[1] + 0.45, top + 0.006, _M["paper"], 0, "papers")
    box(cx + 0.20, b[1] + 0.20, top, cx + 0.50, b[1] + 0.40, top + 0.12, _M["metal_dark"], 0.008, "cash_box")
    # 12/06: 꺼진 스탠드, 책 더미, 잉크병
    banker_lamp(b[3] - 0.30, b[4] - 0.22, top, lit=False)
    try_asset("book_encyclopedia_set_01", b[0] + 0.12, b[4] - 0.30, b[0] + 0.70, b[4] - 0.08, z0=top, scale=1.0,
              back=False, rot=4)
    cyl(cx - 0.02, b[1] + 0.42, 0.035, top, top + 0.06, _M["glassy"], 12, name="ink")


HQ_BUILDERS = {"c_clock": hq_clock, "c_guard_desk": hq_guard_desk, "c_cabinet": hq_cabinet,
               "c_bench": hq_bench, "c_photo": hq_photo,
               "w_toolchest": hq_toolchest, "workbench": hq_workbench, "w_shelf": hq_shelf,
               "s_boxes": hq_boxes, "s_barrels": hq_barrels, "s_crate_note": hq_crate_note,
               "v_desk": hq_vault_desk}



# ---------------------------------------------------------------- 밤 조명 (sd_night, bg_room_<방>_a.png)

NIGHT = [None]              # sd_night 컬렉션 (밤 렌더에서만 켬)
WARM = (1.0, 0.62, 0.30)    # 백열등
MOON = (0.42, 0.62, 1.0)


def night_light(kind, loc, energy, color=WARM, radius=0.03, name="lamp", size=None, aim=None, spot=None,
                glossy=True):
    """밤 렌더용 빛. 카메라에는 안 보이게. aim 을 주면 그 점을 향함. size 는 AREA 의 (가로, 세로)."""
    li = bpy.data.lights.new(name, kind)
    li.energy = energy
    li.color = color
    if kind in ("POINT", "SPOT"):
        li.shadow_soft_size = radius
    if kind == "SPOT":
        li.spot_size = math.radians(spot[0])
        li.spot_blend = spot[1]
    if kind == "AREA":
        li.shape = "RECTANGLE"
        li.size, li.size_y = size
    if kind == "SUN":
        li.angle = math.radians(radius)
    ob = bpy.data.objects.new(name, li)
    ob.location = loc
    if aim is not None:
        ob.rotation_euler = (Vector(aim) - Vector(loc)).to_track_quat("-Z", "Y").to_euler()
    ob.visible_camera = False
    if not glossy:
        ob.visible_glossy = False
    NIGHT[0].objects.link(ob)
    return ob


def shell(x0, y0, z0, x1, y1, z1, name="shell"):
    """카메라에 안 보이고 빛만 막는 상자 (천장, 잘라 낸 앞·오른쪽 벽, 옆방). 밤 렌더에서만 켜짐."""
    keep = COLL[0]
    COLL[0] = NIGHT[0]
    ob = box(x0, y0, z0, x1, y1, z1, _M["shell"], 0, name)
    ob.visible_camera = False
    COLL[0] = keep
    return ob


# 방마다 밤 빛 세기. moon: 달빛 (W/m²), fill: 방 전체에 깔리는 청록 주변광 (W), sky: 창 유리 빛 배율,
# spill: 문으로 새어 드는 옆방 빛 {왼쪽/오른쪽: (색, W)}, skylight: 천창이 바닥에 떨구는 달빛 자리 (게임 좌표 x0, y0, x1, y1)
NIGHT_ROOM = {
    "corridor": {"moon": 9.0, "fill": 170.0, "spill": {"left": (WARM, 55.0), "right": ((1.0, 0.72, 0.45), 26.0)}},
    "workroom": {"moon": 9.0, "fill": 160.0, "spill": {"right": ((1.0, 0.70, 0.42), 22.0)}},
    "storage": {"moon": 10.0, "fill": 125.0, "spill": {"left": ((1.0, 0.70, 0.42), 40.0)},
                "skylight": (355, 770, 575, 1010)},
    "vault": {"moon": 9.0, "fill": 118.0, "spill": {}},
}
FILL_COLOR = (0.10, 0.36, 0.85)
WORLD_NIGHT = ((0.05, 0.10, 0.22), 0.6)


def night_setup(room, scene):
    """달, 주변광, 빛 가리개(천장·앞벽·오른쪽 벽·옆방), 문으로 새는 빛, 밤 월드."""
    cfg = NIGHT_ROOM[room]
    H = WALL_H + 0.02
    # 천장은 왼쪽 벽·뒤쪽 벽의 바깥 면까지만 (더 나가면 처마가 되어 창으로 드는 달빛을 막음)
    x0, x1, y0, y1 = -0.05, RIGHT_X + 2.2, -1.6, OUT_Y + 0.02
    sky = cfg.get("skylight")
    if sky:                                  # 천장에 천창 구멍: 달빛이 바닥의 (sx0..sx1, sy0..sy1) 에 떨어지게
        k = H / -MOON_DIR.z
        fx0, fy0 = render.px_to_floor(sky[0], sky[3])
        fx1, fy1 = render.px_to_floor(sky[2], sky[1])
        hx0, hx1 = fx0 - MOON_DIR.x * k, fx1 - MOON_DIR.x * k
        hy0, hy1 = fy0 - MOON_DIR.y * k, fy1 - MOON_DIR.y * k
        shell(x0, y0, H, x1, hy0, H + 0.25, "ceiling")
        shell(x0, hy1, H, x1, y1, H + 0.25, "ceiling")
        shell(x0, hy0, H, hx0, hy1, H + 0.25, "ceiling")
        shell(hx1, hy0, H, x1, hy1, H + 0.25, "ceiling")
        nx, ny = 4, 3                        # 천창 살
        for i in range(nx + 1):
            xx = hx0 + (hx1 - hx0) * i / nx
            shell(xx - 0.035, hy0, H + 0.02, xx + 0.035, hy1, H + 0.12, "skylight_bar")
        for j in range(ny + 1):
            yy = hy0 + (hy1 - hy0) * j / ny
            shell(hx0, yy - 0.035, H + 0.02, hx1, yy + 0.035, H + 0.12, "skylight_bar")
        night_light("AREA", ((hx0 + hx1) / 2, (hy0 + hy1) / 2, H + 0.3), 30.0, MOON, name="skylight_glow",
                    size=(hx1 - hx0, hy1 - hy0), glossy=False)
    else:
        shell(x0, y0, H, x1, y1, H + 0.25, "ceiling")
    # 앞벽: 잘라 낸 낮은 벽까지 감쌈 (잘린 단면은 밤에 검게). 출구·키패드 문 자리는 닫힌 문 두께만
    cur = -1.6
    for a, b in sorted(FRONT_GAPS):
        shell(cur, y0, -0.3, a, FRONT_Y, H, "front_wall")
        shell(a, y0, -0.3, b, 0.03, H, "front_door")
        shell(a, 0.03, 2.3, b, FRONT_Y, H, "front_wall")
        cur = b
    shell(cur, y0, -0.3, x1, FRONT_Y, H, "front_wall")
    # 오른쪽 벽: 문 자리는 비움 (옆방 빛이 문 모양으로 들어오게)
    rd = [(a, b) for sd, a, b in DOOR_SPILL if sd == "right"]
    cur = y0
    for a, b in sorted(rd):
        shell(RIGHT_X, cur, -0.3, x1, a, H, "right_wall")
        shell(RIGHT_X, a, 2.2, x1, b, H, "right_wall")
        shell(RIGHT_X + 0.5, a - 0.3, -0.3, x1, b + 0.3, 2.2, "right_room")
        cur = b
    shell(RIGHT_X, cur, -0.3, x1, y1, H, "right_wall")
    shell(-1.6, y0, -0.3, x1, y1, -0.031, "under")
    # 왼쪽 벽 문 뒤: 옆방 (달빛이 문으로 곧장 들어오지 않게 막고, 그 안에서 옆방 빛이 나옴)
    for sd, a, b in DOOR_SPILL:
        col, en = cfg["spill"].get(sd, (WARM, 0.0))
        if sd == "left":
            shell(-1.6, a - 0.4, -0.3, -1.4, b + 0.4, 2.6, "next_room")
            shell(-1.6, a - 0.6, -0.3, 0.0, a - 0.4, 2.6, "next_room")
            shell(-1.6, b + 0.4, -0.3, 0.0, b + 0.6, 2.6, "next_room")
            shell(-1.6, a - 0.6, 2.4, 0.0, b + 0.6, 2.6, "next_room")
            if en:
                night_light("AREA", (-1.0, (a + b) / 2, 1.7), en, col, name="door_spill", size=(1.6, 1.2),
                            aim=(1.2, (a + b) / 2 - 0.3, 0.0))
        elif en:
            night_light("AREA", (RIGHT_X + 0.35, (a + b) / 2, 1.5), en, col, name="door_spill", size=(1.6, 1.3),
                        aim=(RIGHT_X - 2.0, (a + b) / 2, 0.0))
    if room == "corridor":                   # 출구 위 비상구 표시등의 초록 빛 (잘라 낸 앞벽에 달려 있어 등은 안 보임)
        ex, _ = render.px_to_floor(400, 0)
        night_light("SPOT", (ex, FRONT_Y + 0.08, 2.25), 26.0, (0.20, 1.0, 0.42), radius=0.12, name="exit_glow",
                    aim=(ex, FRONT_Y + 0.9, 0.0), spot=(95, 0.8))
    if room == "vault":                      # 키패드 문 아래 틈으로 새는 창고 빛
        ex, _ = render.px_to_floor(400, 0)
        night_light("AREA", (ex, FRONT_Y + 0.03, 0.03), 2.5, (1.0, 0.70, 0.42), name="door_leak", size=(1.2, 0.03),
                    aim=(ex, FRONT_Y + 2.0, 0.0))
    # 달: 모든 방 같은 방향
    moon = night_light("SUN", (4.0, 20.0, 12.0), cfg["moon"], MOON, radius=1.0, name="moon")
    moon.rotation_euler = MOON_DIR.to_track_quat("-Z", "Y").to_euler()
    # 방 전체의 은은한 청록 주변광 (천장 바로 아래 넓은 빛: 물체 밑·구석이 어둡게 남음)
    fx, fy = render.px_to_floor(400, 760)
    night_light("AREA", (fx, fy, WALL_H - 0.08), cfg["fill"], FILL_COLOR, name="night_fill", size=(8.0, 13.0),
                aim=(fx, fy, 0.0), glossy=False)
    w = bpy.data.worlds.new("world_night")
    if w.node_tree is None:
        w.use_nodes = True
    w.node_tree.nodes["Background"].inputs["Color"].default_value = WORLD_NIGHT[0] + (1,)
    w.node_tree.nodes["Background"].inputs["Strength"].default_value = WORLD_NIGHT[1]
    w.use_fake_user = True


# ---------------------------------------------------------------- 방 장식 도우미

def flat(cx, cy, z, w, d, h, m, ang=0.0, name="flat", bevel=0.0):
    """바닥·책상 위에 놓인 납작한 것 (종이, 깔개 무늬). 가운데 (cx, cy), z 축으로 ang° 돌림."""
    ob = box(-w / 2, -d / 2, 0, w / 2, d / 2, h, m, bevel, name)
    ob.location = (cx, cy, z)
    ob.rotation_euler = (0, 0, math.radians(ang))
    return ob


def fl(gx, gy):
    return render.px_to_floor(gx, gy)


def rug(x0, y0, x1, y1, field="carpet", border="carpet_dark", line="carpet_gold", motif="carpet_blue", n=None):
    """무늬 깔개 (높이 1.5cm 아래라 캐릭터를 가리지 않음): 테두리, 금색 줄, 가운데 마름모 무늬, 끝 술."""
    x0, x1 = min(x0, x1), max(x0, x1)
    y0, y1 = min(y0, y1), max(y0, y1)
    box(x0, y0, 0, x1, y1, 0.009, _M[border], 0.003, "rug")
    box(x0 + 0.10, y0 + 0.10, 0.009, x1 - 0.10, y1 - 0.10, 0.0105, _M[line], 0, "rug_line")
    box(x0 + 0.135, y0 + 0.135, 0.0105, x1 - 0.135, y1 - 0.135, 0.012, _M[field], 0, "rug_field")
    box(x0 + 0.30, y0 + 0.30, 0.012, x1 - 0.30, y1 - 0.30, 0.0125, _M[line], 0, "rug_line2")
    box(x0 + 0.32, y0 + 0.32, 0.0125, x1 - 0.32, y1 - 0.32, 0.013, _M[field], 0, "rug_field2")
    w, d = x1 - x0, y1 - y0
    long_y = d >= w
    L, S = (d, w) if long_y else (w, d)
    n = n or max(1, int(round(L / (S * 1.15))))
    for i in range(n):                       # 마름모 무늬
        t = (i + 0.5) / n
        cx, cy = ((x0 + x1) / 2, y0 + d * t) if long_y else (x0 + w * t, (y0 + y1) / 2)
        r = min(S * 0.30, L / n * 0.36)
        flat(cx, cy, 0.013, r * 1.42, r * 1.42, 0.0006, _M[line], 45, "rug_motif")
        flat(cx, cy, 0.0136, r * 1.28, r * 1.28, 0.0006, _M[motif], 45, "rug_motif")
        flat(cx, cy, 0.0142, r * 0.62, r * 0.62, 0.0006, _M[line], 45, "rug_motif")
        flat(cx, cy, 0.0148, r * 0.46, r * 0.46, 0.0006, _M[field], 45, "rug_motif")
    k = int(S / 0.07)                        # 양 끝 술
    for e in (0, 1):
        for i in range(k):
            t = (i + 0.5) / k
            if long_y:
                yy = y0 - 0.09 if e == 0 else y1
                box(x0 + S * t - 0.012, yy, 0, x0 + S * t + 0.012, yy + 0.09, 0.004, _M["cream"], 0, "rug_fringe")
            else:
                xx = x0 - 0.09 if e == 0 else x1
                box(xx, y0 + S * t - 0.012, 0, xx + 0.09, y0 + S * t + 0.012, 0.004, _M["cream"], 0, "rug_fringe")


def inlay_border(inset, m="inlay", width=0.11):
    """바닥 가장자리를 도는 쪽매 띠 (높이 2mm)."""
    x0, x1, y0, y1 = LEFT_X + inset, RIGHT_X - inset, FRONT_Y + inset, BACK_Y - inset
    for a in ((x0, y0, x1, y0 + width), (x0, y1 - width, x1, y1), (x0, y0, x0 + width, y1), (x1 - width, y0, x1, y1)):
        box(a[0], a[1], 0, a[2], a[3], 0.002, _M[m], 0, "floor_inlay")
    for cx, cy in ((x0, y0), (x1 - width, y0), (x0, y1 - width), (x1 - width, y1 - width)):
        flat(cx + width / 2, cy + width / 2, 0.002, width * 1.9, width * 1.9, 0.001, _M[m], 45, "floor_inlay")


def curtains(wl, u0, u1, z0=0.22, z1=2.84):
    """창 양옆으로 묶어 둔 두꺼운 커튼과 놋쇠 봉."""
    wl.hrod(u0 - 0.30, u1 + 0.30, -0.10, z1 + 0.03, 0.016, _M["brass"], 10, "curtain_rod")
    for side, ua in ((-1, u0 - 0.24), (1, u1 - 0.06)):
        for i in range(5):
            uu = ua + 0.035 + i * 0.06
            p = wl.pt(uu, -0.09 - 0.02 * (i % 2), 0)
            cyl(p.x, p.y, 0.042, z0, z1, _M["velvet"], 10, r1=0.036, name="curtain")
        wl.box(ua - 0.01, -0.15, 1.28, ua + 0.31, -0.04, 1.33, _M["brass"], 0.004, "curtain_tie")


def sconce(wl, u, z, lit=False, energy=7.0):
    """벽등: 놋쇠 받침과 팔, 위로 벌어진 유리 갓. lit 이면 밤 렌더에서 켜짐."""
    wl.box(u - 0.05, -0.02, z - 0.10, u + 0.05, 0.0, z + 0.10, _M["brass"], 0.006, "sconce_plate")
    wl.box(u - 0.012, -0.15, z - 0.03, u + 0.012, -0.02, z - 0.006, _M["brass"], 0.004, "sconce_arm")
    p = wl.pt(u, -0.15, z)
    cyl(p.x, p.y, 0.035, z - 0.03, z + 0.02, _M["brass"], 12, name="sconce_cup")
    cyl(p.x, p.y, 0.045, z + 0.02, z + 0.17, _M["shade_warm"] if lit else _M["cream"], 16, r1=0.085, name="sconce_shade")
    if lit:
        night_light("POINT", (p.x, p.y, z + 0.14), energy, WARM, radius=0.05, name="sconce_light")
        q = wl.pt(u, -0.30, z + 0.05)        # 갓이 가리는 아래쪽을 조금 채움
        night_light("POINT", (q.x, q.y, q.z), energy * 0.35, WARM, radius=0.08, name="sconce_light2")


def bulkhead(wl, u, z, lit=True, energy=9.0, color=(1.0, 0.74, 0.42)):
    """철망 씌운 벽등 (창고·작업실)."""
    wl.box(u - 0.09, -0.03, z - 0.09, u + 0.09, 0.0, z + 0.09, _M["metal_dark"], 0.008, "bulkhead_base")
    p = wl.pt(u, -0.03, z)
    ob = cyl(0, 0, 0.06, 0, 0.10, _M["bulb_dim"] if lit else _M["cream"], 14, r1=0.045, name="bulkhead_glass")
    ob.location = p
    ob.rotation_euler = (math.radians(90), 0, 0) if wl.side == "back" else (0, math.radians(90), 0)
    for k in range(4):                       # 철망
        dz = -0.06 + k * 0.04
        wl.box(u - 0.075, -0.145, z + dz - 0.004, u + 0.075, -0.03, z + dz + 0.004, _M["iron"], 0, "bulkhead_cage")
    wl.box(u - 0.004, -0.15, z - 0.075, u + 0.004, -0.03, z + 0.075, _M["iron"], 0, "bulkhead_cage")
    if lit:
        q = wl.pt(u, -0.22, z - 0.02)
        night_light("POINT", (q.x, q.y, q.z), energy, color, radius=0.06, name="bulkhead_light")


def banker_lamp(x, y, z, lit=True, energy=5.0):
    """책상 스탠드: 놋쇠 받침·기둥과 초록 유리 갓. 빛은 갓 아래로만."""
    cyl(x, y, 0.085, z, z + 0.022, _M["brass"], 20, name="lamp_base")
    cyl(x, y, 0.012, z + 0.022, z + 0.30, _M["brass"], 10, name="lamp_stem")
    box(x - 0.17, y - 0.085, z + 0.30, x + 0.17, y + 0.065, z + 0.365, _M["shade_green"] if lit else _M["enamel"],
        0.03, "lamp_shade")
    box(x - 0.11, y - 0.05, z + 0.275, x + 0.11, y + 0.03, z + 0.30, _M["bulb"] if lit else _M["cream"], 0.008,
        "lamp_bulb")
    if lit:
        night_light("SPOT", (x, y - 0.02, z + 0.262), energy * 6.0, WARM, radius=0.05, name="desk_lamp",
                    aim=(x, y - 0.10, z), spot=(155, 0.5))


def pendant(x, y, z, lit=True, energy=60.0, scale=0.9, cord=True):
    """천장에서 내린 작업등. 가구 발자국 위에 달되, 높은 물체는 화면에서 그 뒤쪽 바닥을 가리므로
    (높이 h 면 뒤로 0.79h m) 등의 꼭대기가 가구가 이미 가리는 범위를 넘지 않게 scale 과 cord 를 고릅니다.
    cord=False: 줄 없이 등 꼭대기에서 끝냄 (천장은 어차피 잘라 내 안 보임)."""
    b = try_asset("hanging_industrial_lamp", x - 0.3, y - 0.3, x + 0.3, y + 0.3, z0=z, scale=scale, back=False)
    top = b[5] if b else z + 0.25
    if b is None:
        cyl(x, y, 0.22, z, z + 0.16, _M["enamel"], 24, r1=0.06, name="pendant_shade")
    if cord:
        cyl(x, y, 0.006, top - 0.02, WALL_H + 0.02, _M["dark"], 6, name="pendant_cord")
    cyl(x, y, 0.035, z + 0.02, z + 0.09, _M["bulb"] if lit else _M["cream"], 12, name="pendant_bulb")
    if lit:
        # 빛은 갓 바로 아래에 (갓·전구 메시 안에 두면 막혀서 안 나옴)
        night_light("SPOT", (x, y, z - 0.04), energy, WARM, radius=0.06, name="pendant_light",
                    aim=(x, y, 0.0), spot=(140, 0.6))


def led(x, y, z, m="led_red", color=(1.0, 0.06, 0.03), energy=0.25, s=0.014, light_at=None):
    """작은 표시등 (밤 렌더에서 빛남) + 둘레에 번지는 빛."""
    box(x - s, y - s, z - s, x + s, y + s, z + s, _M[m], 0.004, "led")
    night_light("POINT", light_at or (x, y - 0.04, z + 0.04), energy, color, radius=0.02, name="led_light")


def pipe_run(wl, u0, u1, z, r=0.035, m="pipe", v=None, step=1.6):
    """벽을 따라 가는 배관과 받침쇠."""
    v = -(r + 0.03) if v is None else v
    wl.hrod(u0, u1, v, z, r, _M[m], 12, "pipe")
    n = max(1, int((u1 - u0) / step))
    for i in range(n + 1):
        uu = u0 + 0.15 + (u1 - u0 - 0.3) * i / n
        wl.box(uu - 0.02, v - r - 0.008, z - r - 0.008, uu + 0.02, 0.0, z + r + 0.008, _M["metal_dark"], 0.003,
               "pipe_clamp")


def pipe_drop(wl, u, z0, z1, r=0.035, m="pipe", v=None, valve=None):
    v = -(r + 0.03) if v is None else v
    wl.rod(u, v, z0, z1, r, _M[m], 12, "pipe")
    for zz in (z0 + 0.25, (z0 + z1) / 2, z1 - 0.2):
        wl.box(u - r - 0.01, v - r - 0.008, zz - 0.02, u + r + 0.01, 0.0, zz + 0.02, _M["metal_dark"], 0.003,
               "pipe_clamp")
    if valve:                                # 밸브 손잡이 (빨간 바퀴)
        p = wl.pt(u, v - r - 0.03, valve)
        ob = cyl(0, 0, 0.075, 0, 0.015, _M["red"], 16, name="valve")
        ob.location = p
        ob.rotation_euler = (math.radians(90), 0, 0) if wl.side == "back" else (0, math.radians(90), 0)


def books_row(x0, y0, x1, z, depth=0.16, seed=0, hmin=0.17, hmax=0.27, lean=True):
    """책 한 줄 (책등이 앞 -y 를 봄)."""
    rnd = random.Random("books%s" % seed)
    cols = [(0.20, 0.05, 0.04), (0.05, 0.10, 0.16), (0.07, 0.14, 0.09), (0.26, 0.17, 0.08), (0.10, 0.07, 0.06),
            (0.30, 0.26, 0.18), (0.16, 0.06, 0.10)]
    x = x0
    while x < x1 - 0.03:
        w = rnd.uniform(0.025, 0.055)
        h = rnd.uniform(hmin, hmax)
        key = "book%d" % rnd.randrange(len(cols))
        if key not in _M:
            _M[key] = new_mat(key, cols[int(key[4:])], 0.6)
        if x + w > x1:
            break
        box(x, y0 + rnd.uniform(0, 0.02), z, x + w, y0 + depth, z + h, _M[key], 0.003, "book")
        if rnd.random() < 0.5:
            box(x - 0.001, y0 - 0.001, z + h * 0.72, x + w + 0.001, y0 + 0.03, z + h * 0.78, _M["brass"], 0, "book_band")
        x += w + 0.002
        if lean and rnd.random() < 0.08:
            x += rnd.uniform(0.03, 0.09)


def papers(cx, cy, z, n=4, seed=0, spread=0.25, m="paper"):
    """흩어진 종이 몇 장."""
    rnd = random.Random("papers%s" % seed)
    for i in range(n):
        flat(cx + rnd.uniform(-spread, spread), cy + rnd.uniform(-spread, spread), z + 0.0012 * i, 0.21, 0.297,
             0.001, _M[m], rnd.uniform(-70, 70), "paper")


def paper_stack(cx, cy, z, h=0.05, ang=0.0):
    flat(cx, cy, z, 0.22, 0.30, h, _M["paper"], ang, "paper_stack", 0.002)
    flat(cx + 0.01, cy - 0.005, z + h, 0.21, 0.297, 0.002, _M["cream"], ang + 6, "paper_stack")


def mug(x, y, z):
    cyl(x, y, 0.04, z, z + 0.09, _M["white"], 14, name="mug")
    cyl(x, y, 0.033, z + 0.085, z + 0.091, _M["leather"], 14, name="mug_coffee")
    box(x + 0.038, y - 0.008, z + 0.02, x + 0.065, y + 0.008, z + 0.07, _M["white"], 0.004, "mug_handle")


def wall_board(wl, u0, u1, z0, z1, m="wood", frame="wood_dark"):
    wl.box(u0, -0.02, z0, u1, 0.0, z1, _M[m], 0.004, "board")
    for a, b, za, zb in ((u0 - 0.025, u1 + 0.025, z1, z1 + 0.03), (u0 - 0.025, u1 + 0.025, z0 - 0.03, z0),
                         (u0 - 0.025, u0, z0, z1), (u1, u1 + 0.025, z0, z1)):
        wl.box(a, -0.03, za, b, 0.0, zb, _M[frame], 0.003, "board_frame")


def key_board(wl, u, z):
    """경비원의 열쇠 걸이판."""
    wall_board(wl, u - 0.26, u + 0.26, z, z + 0.40)
    rnd = random.Random("keys")
    for j in range(2):
        for i in range(5):
            uu = u - 0.20 + i * 0.10
            zz = z + 0.32 - j * 0.17
            wl.box(uu - 0.006, -0.035, zz - 0.006, uu + 0.006, -0.02, zz + 0.006, _M["brass"], 0, "hook")
            if rnd.random() < 0.75:
                wl.box(uu - 0.012, -0.03, zz - 0.085, uu + 0.012, -0.024, zz - 0.01, _M["brass"] if i % 2 else
                       _M["metal"], 0.003, "key")


def blueprint(wl, u, z, w=0.62, h=0.46, ring=True):
    """벽에 붙인 금고 설계도: 파란 종이에 흰 선 (글자는 없음)."""
    wl.box(u - w / 2, -0.006, z, u + w / 2, 0.0, z + h, _M["blueprint"], 0, "blueprint")
    for k in range(1, 4):
        zz = z + h * k / 4
        wl.box(u - w / 2 + 0.03, -0.007, zz - 0.002, u + w / 2 - 0.03, -0.006, zz + 0.002, _M["cream"], 0, "bp_line")
    for k in range(1, 5):
        uu = u - w / 2 + w * k / 5
        wl.box(uu - 0.002, -0.007, z + 0.03, uu + 0.002, -0.006, z + h - 0.03, _M["cream"], 0, "bp_line")
    if ring and wl.side == "back":
        disc_front(u - w * 0.15, z + h * 0.52, h * 0.30, wl.face - 0.008, 0.001, _M["cream"], 28, "bp_ring")
        disc_front(u - w * 0.15, z + h * 0.52, h * 0.27, wl.face - 0.009, 0.001, _M["blueprint"], 28, "bp_ring")
        disc_front(u - w * 0.15, z + h * 0.52, h * 0.08, wl.face - 0.010, 0.001, _M["cream"], 20, "bp_ring")
    for uu in (u - w / 2 + 0.02, u + w / 2 - 0.02):
        wl.box(uu - 0.008, -0.012, z + h - 0.03, uu + 0.008, -0.006, z + h - 0.014, _M["brass"], 0, "pin")


def floor_grate(cx, cy, w=0.5, d=0.5):
    """바닥 배수구 덮개 (납작)."""
    box(cx - w / 2, cy - d / 2, 0, cx + w / 2, cy + d / 2, 0.006, _M["metal_dark"], 0.002, "grate")
    n = int(w / 0.07)
    for i in range(n):
        xx = cx - w / 2 + 0.04 + i * (w - 0.08) / max(1, n - 1)
        box(xx - 0.012, cy - d / 2 + 0.05, 0.006, xx + 0.012, cy + d / 2 - 0.05, 0.0065, _M["dark"], 0, "grate_slot")


def floor_line(x0, y0, x1, y1, m="yellow", w=0.07, gaps=0, seed=0):
    """바닥에 칠한 선 (닳아서 군데군데 끊김)."""
    rnd = random.Random("line%s" % seed)
    horiz = abs(x1 - x0) >= abs(y1 - y0)
    L = abs(x1 - x0) if horiz else abs(y1 - y0)
    t = 0.0
    while t < L - 0.05:
        seg = min(L - t, rnd.uniform(0.5, 1.4) if gaps else L)
        if horiz:
            box(min(x0, x1) + t, y0 - w / 2, 0, min(x0, x1) + t + seg, y0 + w / 2, 0.0015, _M[m], 0, "floor_line")
        else:
            box(x0 - w / 2, min(y0, y1) + t, 0, x0 + w / 2, min(y0, y1) + t + seg, 0.0015, _M[m], 0, "floor_line")
        t += seg + (rnd.uniform(0.06, 0.25) if gaps else 0)


def hazard(x0, y0, x1, y1, n=9):
    """노랑·검정 띠 (납작)."""
    box(x0, y0, 0, x1, y1, 0.0015, _M["yellow"], 0, "hazard")
    w = (x1 - x0) / n
    for i in range(0, n, 2):
        box(x0 + w * i, y0, 0.0015, x0 + w * (i + 1), y1, 0.002, _M["dark"], 0, "hazard")


def lean_board(x, y, z, length, w, t, m, tilt, ang=0.0):
    """벽에 기대 세운 판자·파이프."""
    ob = box(-w / 2, -t / 2, 0, w / 2, t / 2, length, m, 0.004, "lean")
    ob.location = (x, y, z)
    ob.rotation_euler = (math.radians(tilt[0]), math.radians(tilt[1]), math.radians(ang))
    return ob

# ---------------------------------------------------------------- 방 장식 (충돌 없는 것만)

def stain(cx, cy, r, seed):
    """바닥 얼룩: 납작한 원판에 노이즈로 가장자리가 들쭉날쭉한 반투명 어둠."""
    m = bpy.data.materials.new("stain_%d" % seed)
    if m.node_tree is None:
        m.use_nodes = True
    nt = m.node_tree
    b = _bsdf(m)
    b.inputs["Base Color"].default_value = (0.015, 0.013, 0.012, 1)
    b.inputs["Roughness"].default_value = 0.35
    tc = nt.nodes.new("ShaderNodeTexCoord")
    nz = nt.nodes.new("ShaderNodeTexNoise")
    nz.inputs["Scale"].default_value = 3.0
    nz.inputs["Detail"].default_value = 6.0
    nz.noise_dimensions = "4D"
    nz.inputs["W"].default_value = seed
    gr = nt.nodes.new("ShaderNodeTexGradient")
    gr.gradient_type = "SPHERICAL"
    mp = nt.nodes.new("ShaderNodeMapping")
    mp.inputs["Scale"].default_value = (1.0 / r, 1.0 / r, 1.0)
    mp.inputs["Location"].default_value = (0, 0, 0)
    mul = nt.nodes.new("ShaderNodeMath")
    mul.operation = "MULTIPLY"
    ramp = nt.nodes.new("ShaderNodeMapRange")
    ramp.inputs["From Min"].default_value = 0.18
    ramp.inputs["From Max"].default_value = 0.32
    ramp.inputs["To Max"].default_value = 0.4
    nt.links.new(tc.outputs["Object"], mp.inputs["Vector"])
    nt.links.new(mp.outputs["Vector"], gr.inputs["Vector"])
    nt.links.new(tc.outputs["Object"], nz.inputs["Vector"])
    nt.links.new(gr.outputs["Fac"], mul.inputs[0])
    nt.links.new(nz.outputs["Fac"], mul.inputs[1])
    nt.links.new(mul.outputs["Value"], ramp.inputs["Value"])
    nt.links.new(ramp.outputs["Result"], b.inputs["Alpha"])
    ob = cyl(0, 0, r * 1.3, 0.001, 0.0015, m, 32, name="stain")
    ob.location = (cx, cy, 0)
    return ob



def hq_chair(x0, y0, x1, y1, h, r):
    place_asset("painted_wooden_chair_01", x0, y0, x1, y1, h, back=False)


def hq_plant(x0, y0, x1, y1, h, r):
    place_asset("potted_plant_01", x0, y0, x1, y1, h, back=False, scale=1.05)


def hq_plant_table(x0, y0, x1, y1, h, r):
    """작은 탁자 위 화분."""
    b = place_asset("side_table_01", x0, y0, x1, y1, 0.6, back=False)
    cx, cy = (b[0] + b[3]) / 2, (b[1] + b[4]) / 2
    place_asset("potted_plant_02", cx - 0.3, cy - 0.3, cx + 0.3, cy + 0.3, z0=b[5], scale=0.75, back=False)


def hq_coatrack(x0, y0, x1, y1, h, r):
    """옷걸이(외투·모자)와 우산꽂이. 직접 지음."""
    cx, cy = (x0 + x1) / 2 + 0.02, y1 - 0.30
    cyl(cx, cy, 0.19, 0, 0.03, _M["wood_dark"], 20, name="rack_base")
    cyl(cx, cy, 0.022, 0.03, 1.78, _M["wood_dark"], 10, name="rack_pole")
    cyl(cx, cy, 0.035, 1.78, 1.83, _M["brass"], 10, name="rack_top")
    for k in range(4):
        ang = math.radians(45 + 90 * k)
        lean_board(cx + 0.02 * math.cos(ang), cy + 0.02 * math.sin(ang), 1.58, 0.17, 0.018, 0.018, _M["wood_dark"],
                   (0, 50), math.degrees(ang))
    if "coat" not in _M:
        _M["coat"] = textured("coat", (0.05, 0.06, 0.09), (0.08, 0.09, 0.12), 40, rough=0.9, bump=0.2)
    cyl(cx + 0.13, cy - 0.05, 0.15, 0.62, 1.50, _M["coat"], 14, r1=0.07, name="coat")       # 걸어 둔 외투
    cyl(cx + 0.13, cy - 0.05, 0.05, 1.50, 1.60, _M["coat"], 10, r1=0.02, name="coat_collar")
    cyl(cx - 0.10, cy + 0.06, 0.13, 1.62, 1.635, _M["metal_dark"], 18, name="hat_brim")      # 경비원 모자
    cyl(cx - 0.10, cy + 0.06, 0.085, 1.635, 1.72, _M["metal_dark"], 18, r1=0.095, name="hat")
    ux, uy = (x0 + x1) / 2, y0 + 0.20                                                       # 우산꽂이
    cyl(ux, uy, 0.13, 0, 0.48, _M["brass"], 20, r1=0.15, name="umbrella_stand")
    cyl(ux, uy, 0.12, 0.47, 0.485, _M["dark"], 20, name="umbrella_stand_in")
    for k, (dx, dy, tl) in enumerate(((0.03, 0.02, (10, 6)), (-0.04, -0.02, (-8, -9)))):
        ob = cyl(0, 0, 0.022, 0, 0.82, _M["dark"] if k else _M["carpet_blue"], 8, r1=0.012, name="umbrella")
        ob.location = (ux + dx, uy + dy, 0.06)
        ob.rotation_euler = (math.radians(tl[0]), math.radians(tl[1]), 0)
        ob2 = cyl(0, 0, 0.012, 0.82, 0.95, _M["wood_light"], 8, name="umbrella_handle")
        ob2.location, ob2.rotation_euler = ob.location, ob.rotation_euler


def hq_stool(x0, y0, x1, y1, h, r):
    place_asset("metal_stool_01", x0, y0, x1, y1, 0.62, back=False)


def hq_bin(x0, y0, x1, y1, h, r):
    """쓰레기통과 벽에 기대 세운 빗자루."""
    place_asset("metal_trash_can", x0 + 0.02, y0, x1, y1 - 0.12, 0.85, back=False,
                only=lambda n: n.startswith("metal_trash_can_rust"))
    try_asset("wooden_broom", x0, y1 - 0.14, x0 + 0.4, y1, z0=0.0, scale=1.0, tilt=(8, 0), anchor="back")


def hq_cart(x0, y0, x1, y1, h, r):
    b = place_asset("tool_cart", x0, y0, x1, y1, 0.95, back=False)
    cx, cy = (b[0] + b[3]) / 2, (b[1] + b[4]) / 2
    try_asset("metal_jerrycan", cx - 0.5, cy - 0.2, cx - 0.1, cy + 0.2, z0=b[5], scale=0.8, back=False, rot=20)
    try_asset("pipe_wrench", cx + 0.05, cy - 0.2, cx + 0.5, cy + 0.2, z0=b[5] + 0.02, scale=1.0, back=False,
              tilt=(90, 0), rot=35)


def hq_stock(x0, y0, x1, y1, h, r):
    """구석에 기대 세운 판자·쇠파이프와 가스통."""
    rnd = random.Random("stock")
    for i in range(5):
        yy = y0 + 0.25 + i * (y1 - y0 - 0.4) / 5
        lean_board(x0 + 0.34, yy, 0, rnd.uniform(1.7, 2.5), rnd.uniform(0.12, 0.2), 0.03,
                   _M["wood_light"] if i % 2 else _M["wood"], (0, -9 - rnd.uniform(0, 3)), 90)
    for i in range(3):
        ob = cyl(0, 0, 0.022, 0, 2.3 + 0.2 * i, _M["metal"], 8, name="stock_pipe")
        ob.location = (x0 + 0.42, y0 + 0.05 + 0.06 * i, 0)
        ob.rotation_euler = (0, math.radians(-11), 0)
    try_asset("propane_tank", x0 + 0.05, y0, x1, y0 + 0.4, 0.6, back=False)


def hq_rack(x0, y0, x1, y1, h, r):
    """뒤쪽 벽에 붙인 철제 선반 둘 + 상자."""
    mid = (x0 + x1) / 2
    for i, (a, b) in enumerate(((x0, mid), (mid, x1))):
        s = place_asset("worn_metal_rack", a, y0, b, y1, h)
        top = s[5]
        for j, f in enumerate((0.035, 0.345, 0.655)):
            if (i + j) % 4 == 3:
                continue
            name = ("cardboard_box_01", "wooden_crate_01", "metal_toolbox", "cardboard_box_01")[(i * 2 + j) % 4]
            try_asset(name, s[0] + 0.08, s[1] + 0.05, s[3] - 0.08, s[4] - 0.05, 0.36, z0=top * f + 0.03,
                      rot=0 if j % 2 else 90, back=False)


def hq_rack_left(x0, y0, x1, y1, h, r):
    """왼쪽 벽에 붙인 철제 선반 둘 (앞면이 방 안쪽 +x) + 상자."""
    mid = (y0 + y1) / 2
    for i, (a, b) in enumerate(((y0, mid), (mid, y1))):
        s = place_asset("steel_frame_shelves_01", x0, a, x1, b, h, rot=90, anchor="left")
        top = s[5]
        for j, f in enumerate((0.299, 0.533, 0.771)):
            if (i + j) % 3 == 1:
                continue
            name = ("wooden_crate_01", "cardboard_box_01", "metal_toolbox")[(i + j) % 3]
            try_asset(name, s[0] + 0.05, s[1] + 0.08, s[3] - 0.04, s[4] - 0.08, 0.30, z0=top * f, rot=90, back=False)


def hq_sacks(x0, y0, x1, y1, h, r):
    """포대 더미."""
    rnd = random.Random("sacks")
    z = 0.0
    for i in range(4):
        b = place_asset("cement_bag", x0, y0, x1, y1, z0=z, scale=1.0, rot=90 + rnd.uniform(-12, 12), back=False)
        z = b[5] - 0.02


def hq_junk(x0, y0, x1, y1, h, r):
    """사다리와 낡은 타이어 더미."""
    place_asset("wooden_ladder", x0, y1 - 1.05, x1, y1, 1.6, rot=90, anchor="left", scale=1.15)
    z = 0.0
    for i in range(3):
        b = place_asset("old_tyre", x0 + 0.02, y0 + 0.02, x0 + 0.66, y0 + 0.66, z0=z, scale=1.0, tilt=(90, 0),
                        rot=i * 25, back=False)
        z = b[5] - 0.01


def hq_crates2(x0, y0, x1, y1, h, r):
    """군용 나무 상자 더미."""
    stack(x0, y0, x1, y1, [
        [("wooden_military_crate", 0.0, 1.0, 0.00, 0.50, 0.50, 90), ("wooden_military_crate", 0.0, 1.0, 0.50, 1.00, 0.50, 90)],
        [("wooden_military_crate", 0.0, 1.0, 0.45, 1.00, 0.50, 90), ("cardboard_box_01", 0.1, 0.9, 0.02, 0.42, 0.40, 8)],
        [("cardboard_box_01", 0.15, 0.85, 0.55, 0.95, 0.36, -12)],
    ])


def hq_bags(x0, y0, x1, y1, h, r):
    place_asset("trashbag", x0, y0 + 0.2, x1 - 0.1, y1, 0.6, back=False)
    try_asset("trashbag", x0 + 0.15, y0, x1, y0 + 0.5, 0.5, back=False, rot=140)


def hq_drawers(x0, y0, x1, y1, h, r):
    """서류 서랍장 + 위에 책·시계."""
    b = place_asset("drawer_cabinet", x0, y0, x1, y1, h)
    try_asset("book_encyclopedia_set_01", b[0] + 0.05, b[1] + 0.05, b[0] + 0.65, b[4] - 0.05, z0=b[5], scale=1.0,
              back=False)
    try_asset("brass_vase_01", b[3] - 0.32, b[1] + 0.08, b[3] - 0.05, b[4] - 0.08, z0=b[5], scale=0.7, back=False)


def hq_bust(x0, y0, x1, y1, h, r):
    """받침대 위 흉상."""
    box(x0 + 0.02, y0 + 0.02, 0, x1 - 0.02, y1 - 0.02, 0.10, _M["wall_top"], 0.01, "pedestal")
    box(x0 + 0.06, y0 + 0.06, 0.10, x1 - 0.06, y1 - 0.06, 1.02, _M["stone"], 0.008, "pedestal")
    box(x0 + 0.02, y0 + 0.02, 1.02, x1 - 0.02, y1 - 0.02, 1.10, _M["wall_top"], 0.01, "pedestal")
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
    try_asset("marble_bust_01", cx - 0.2, cy - 0.2, cx + 0.2, cy + 0.2, z0=1.10, scale=1.0, back=False)


def hq_candle_table(x0, y0, x1, y1, h, r):
    b = place_asset("side_table_01", x0, y0, x1, y1, 0.62, back=False)
    cx, cy = (b[0] + b[3]) / 2, (b[1] + b[4]) / 2
    try_asset("brass_candleholders", cx - 0.25, cy - 0.15, cx + 0.25, cy + 0.15, z0=b[5], scale=0.5, back=False)


def hq_armchair(x0, y0, x1, y1, h, r):
    place_asset("ArmChair_01", x0, y0, x1, y1, h, back=False)


def hq_cases(x0, y0, x1, y1, h, r):
    """여행 가방 더미."""
    b = place_asset("vintage_suitcase", x0, y0, x1, y1 - 0.1, z0=0, scale=1.0, tilt=(90, 0), rot=8, back=False,
                    keep=["vintage_suitcase_01"])
    try_asset("vintage_suitcase", x0, y0, x1, y1 - 0.2, z0=b[5], scale=0.9, tilt=(90, 0), rot=-14, back=False,
              keep=["vintage_suitcase_02"])


def hq_tanks(x0, y0, x1, y1, h, r):
    """구석의 가스통 둘 (직접 지음: 통 + 목 + 밸브 보호대)."""
    for i, (fx, fy, col, hh) in enumerate(((0.30, 0.62, "red", 1.05), (0.70, 0.36, "metal", 1.18))):
        cx, cy = x0 + (x1 - x0) * fx, y0 + (y1 - y0) * fy
        cyl(cx, cy, 0.125, 0.0, hh, _M[col], 24, bevel=0.02, name="gas_tank")
        cyl(cx, cy, 0.125, hh, hh + 0.10, _M[col], 24, r1=0.045, name="gas_tank_neck")
        cyl(cx, cy, 0.04, hh + 0.10, hh + 0.17, _M["brass"], 12, name="gas_valve")
        cyl(cx, cy, 0.128, hh * 0.55, hh * 0.55 + 0.03, _M["metal_dark"], 24, name="gas_band")
        cyl(cx, cy, 0.135, 0.0, 0.04, _M["metal_dark"], 24, name="gas_foot")


def hq_parts(x0, y0, x1, y1, h, r):
    """공구판 아래 부품 상자: 군용 나무 상자 + 위에 공구함·깡통."""
    b = place_asset("wooden_military_crate", x0, y0, x1, y1, 0.46)
    try_asset("metal_toolbox", b[0] + 0.08, b[1] + 0.06, b[0] + 0.62, b[4] - 0.06, 0.24, z0=b[5], back=False, rot=6)
    rnd = random.Random("parts")
    px = b[0] + 0.78
    while px < b[3] - 0.12:
        rr = rnd.uniform(0.05, 0.08)
        cyl(px, (b[1] + b[4]) / 2 + rnd.uniform(-0.08, 0.08), rr, b[5], b[5] + rnd.uniform(0.10, 0.2),
            rnd.choice([_M["metal"], _M["red"], _M["cream"], _M["brass"]]), 14, name="tin")
        px += rr * 2 + rnd.uniform(0.03, 0.10)


HQ_BUILDERS.update({
    "w_tanks": hq_tanks, "w_parts": hq_parts,
    "c_chair": hq_chair, "c_plant": hq_plant, "c_plant2": hq_plant_table, "c_coatrack": hq_coatrack,
    "w_stool": hq_stool, "w_bin": hq_bin, "w_cart": hq_cart, "w_stock": hq_stock,
    "s_rack": hq_rack, "s_rack_l": hq_rack_left, "s_sacks": hq_sacks, "s_junk": hq_junk, "s_crates2": hq_crates2,
    "s_bags": hq_bags,
    "v_drawers": hq_drawers, "v_bust": hq_bust, "v_side": hq_candle_table, "v_chair": hq_armchair,
    "v_cases": hq_cases,
})
HEIGHT.update({"c_chair": 0.96, "c_plant": 1.45, "c_plant2": 1.3, "c_coatrack": 1.85, "w_stool": 0.62, "w_bin": 1.4,
               "w_cart": 0.95, "w_stock": 2.4, "s_rack": 1.9, "s_rack_l": 2.1, "s_sacks": 0.7, "s_junk": 1.6,
               "s_crates2": 1.3, "s_bags": 0.6, "v_drawers": 1.88, "v_bust": 1.6, "v_side": 1.1, "v_chair": 1.07,
               "v_cases": 0.6, "w_tanks": 1.35, "w_parts": 0.72})


def deco_corridor():
    bw, lw = Wall("back"), Wall("left")
    x0, y0 = fl(300, 1180)
    x1, y1 = fl(500, 450)
    rug(x0, y0, x1, y1, motif="carpet_dark")  # 가운데 긴 양탄자
    inlay_border(0.40)
    for g0, g1 in ((118, 238), (428, 528)):  # 창 커튼
        u0, u1 = bw.u_of(g0, g1)
        curtains(bw, u0, u1)
    key_board(bw, bw.u_of(66), 1.42)
    sconce(bw, bw.u_of(289), 1.92, lit=True, energy=6.0)
    bw.asset("fancy_picture_frame_01", bw.u_of(648), 1.42, scale=1.5, out=0.02)      # 장식장 위 풍경화
    bw.asset("hanging_picture_frame_01", bw.u_of(561), 1.50, scale=0.75, out=0.01)
    lw.asset("hanging_picture_frame_02", lw.u_of(322), 1.55, scale=1.25, out=0.01)
    lw.asset("ornate_mirror_01", lw.u_of(408), 1.42, scale=1.35, out=0.01)
    lw.asset("fancy_picture_frame_02", lw.u_of(474), 1.48, scale=1.0, out=0.01)
    sconce(lw, lw.u_of(874), 1.88, lit=True, energy=5.0)
    lw.asset("hanging_picture_frame_01", lw.u_of(922), 1.42, scale=0.9, out=0.01)
    lw.asset("hanging_picture_frame_02", lw.u_of(1000), 1.55, scale=1.0, out=0.01)
    lw.asset("fire_alarm", lw.u_of(1075), 1.45, scale=1.8, out=0.0)
    # 긴 의자 위 접어 둔 신문
    bx, by = fl(205, 938)
    flat(bx, by, 0.50, 0.30, 0.22, 0.012, _M["paper"], 18, "newspaper", 0.003)
    # 바닥에 떨어진 종이 (문 옆)
    px, py = fl(118, 770)
    papers(px, py, 0.003, 2, "c", 0.18)


def deco_workroom():
    bw, lw = Wall("back"), Wall("left")
    # 뒤쪽 벽 공구판 + 공구
    x0, x1 = bw.u_of(80, 300)
    wall_board(bw, x0, x1, 1.25, 2.30, "wood_light")
    rnd = random.Random("pegboard")
    for i in range(6):
        px = x0 + 0.95 + i * (x1 - x0 - 1.1) / 6
        ln = 0.15 + rnd.random() * 0.35
        bw.box(px, -0.04, 2.15 - ln, px + 0.04, -0.02, 2.15, _M["metal"] if i % 2 else _M["wood_dark"], 0.003, "tool")
    bw.asset("handsaw_wood", x0 + 0.42, 1.80, scale=1.0, out=0.02, rot=90)
    bw.asset("cross_pein_hammer", x0 + 0.20, 1.40, scale=1.1, out=0.02)
    bw.asset("pipe_wrench", x0 + 0.62, 1.34, scale=1.0, out=0.02)
    bw.asset("wall_clock", bw.u_of(190), 2.40, scale=1.2, out=0.0)
    blueprint(bw, bw.u_of(515), 1.42, 0.60, 0.46)
    blueprint(bw, bw.u_of(512), 1.98, 0.50, 0.38, ring=False)
    bw.asset("power_box_01", bw.u_of(738), 1.75, scale=0.62, out=0.0)
    pipe_run(bw, LEFT_X + 0.1, RIGHT_X + 0.25, 2.96, 0.04)
    pipe_run(bw, LEFT_X + 0.1, bw.u_of(738), 3.07, 0.022, "rust")
    pipe_drop(bw, bw.u_of(738), 2.2, 3.07, 0.022, "rust")
    pipe_drop(bw, bw.u_of(312), 0.0, 2.96, 0.04, valve=1.1)
    # 왼쪽 벽: 창 사이 선반과 배관
    pipe_run(lw, FRONT_Y + 0.1, BACK_Y - 0.1, 2.96, 0.04)
    ya, yb = lw.u_of(690, 495)
    lw.box(ya, -0.26, 1.55, yb, 0.0, 1.59, _M["wood"], 0.004, "wall_shelf")
    for uu in (ya + 0.15, yb - 0.15):
        lw.box(uu - 0.015, -0.24, 1.35, uu + 0.015, 0.0, 1.55, _M["metal_dark"], 0.003, "shelf_bracket")
    rnd = random.Random("jars")
    uu = ya + 0.1
    while uu < yb - 0.2:
        rr = rnd.uniform(0.045, 0.075)
        p = lw.pt(uu + rr, -0.13, 0)
        cyl(p.x, p.y, rr, 1.59, 1.59 + rnd.uniform(0.12, 0.26), rnd.choice([_M["glassy"], _M["metal"], _M["brass"],
            _M["red"], _M["cream"]]), 12, name="jar")
        uu += rr * 2 + rnd.uniform(0.02, 0.12)
    blueprint(lw, lw.u_of(1010), 1.35, 0.9, 0.6, ring=False)
    lw.asset("dartboard", lw.u_of(1120), 1.45, scale=1.0, out=0.0)
    bulkhead(lw, lw.u_of(960), 2.35, lit=False)
    # 바닥: 기름 얼룩, 작업대 밑 깔개, 떨어진 도면
    for i, (px, py, rx) in enumerate(((180, 1080, 0.5), (640, 380, 0.35), (470, 640, 0.22), (560, 930, 0.3))):
        stain(*fl(px, py), rx, i)
    mx0, my0 = fl(70, 700)
    mx1, my1 = fl(290, 628)
    box(mx0, my0, 0, mx1, my1, 0.008, _M["carpet_green"], 0.003, "bench_mat")
    px, py = fl(360, 700)
    papers(px, py, 0.002, 3, "w", 0.3, "blueprint")
    px, py = fl(610, 520)
    papers(px, py, 0.002, 2, "w2", 0.2)
    # 선반 기계 둘레 안전선, 문에서 들어오는 통로 선, 배수구, 톱밥·쇳가루 자리
    ax0, ay0 = fl(70, 1075)
    ax1, ay1 = fl(285, 925)
    for i, a in enumerate(((ax0, ay0, ax1, ay0), (ax1, ay0, ax1, ay1), (ax0, ay1, ax1, ay1))):
        floor_line(*a, gaps=1, seed=20 + i)
    lx0, ly = fl(500, 760)
    lx1, _ = fl(760, 760)
    floor_line(lx0, ly, lx1, ly, gaps=1, seed=30, w=0.06)
    _, ly2 = fl(500, 600)
    floor_line(lx0, ly2, lx1, ly2, gaps=1, seed=31, w=0.06)
    floor_grate(*fl(560, 1090), w=0.45, d=0.45)
    rnd = random.Random("dust")
    for i in range(46):                      # 작업대·선반 기계 옆 톱밥과 쇳가루
        gx, gy = rnd.choice(((180, 660), (330, 580), (175, 1065), (290, 1000)))
        px, py = fl(gx + rnd.gauss(0, 34), gy + rnd.gauss(0, 20))
        flat(px, py, 0.001, rnd.uniform(0.03, 0.09), rnd.uniform(0.012, 0.03), 0.002,
             _M["wood_light"] if gy < 800 else _M["metal"], rnd.uniform(0, 180), "shaving")
    for i, (px, py, rx) in enumerate(((700, 560, 0.28), (420, 1150, 0.4))):
        stain(*fl(px, py), rx, 40 + i)


def deco_storage():
    bw, lw = Wall("back"), Wall("left")
    x0, x1 = bw.u_of(40, 100)                # 뒤쪽 벽 왼쪽 높은 선반
    bw.box(x0, -0.35, 2.0, x1, 0.0, 2.04, _M["wood"], 0.004, "wall_shelf")
    px = x0 + 0.05
    while px < x1 - 0.3:
        bw.box(px, -0.30, 2.04, px + 0.25, -0.05, 2.30, _M["wood_light"], 0.008, "shelf_box")
        px += 0.32
    bulkhead(bw, bw.u_of(400), 2.72, lit=True, energy=14.0)
    bw.asset("utility_box_01", bw.u_of(538), 1.15, scale=0.72, out=0.0)
    bw.asset("korean_fire_extinguisher_01", bw.u_of(300), 0.75, scale=0.85, out=0.0)
    pipe_run(bw, LEFT_X + 0.1, RIGHT_X + 0.25, 2.98, 0.045)
    pipe_run(bw, LEFT_X + 0.1, RIGHT_X + 0.25, 2.84, 0.028, "rust")
    pipe_drop(bw, bw.u_of(538), 1.9, 2.84, 0.028, "rust")
    pipe_drop(bw, bw.u_of(262), 0.0, 2.98, 0.045, valve=1.25)
    pipe_run(lw, FRONT_Y + 0.1, BACK_Y - 0.1, 2.98, 0.045)
    pipe_run(lw, FRONT_Y + 0.1, BACK_Y - 0.1, 0.32, 0.03, "rust", step=1.2)
    bulkhead(lw, lw.u_of(1010), 2.3, lit=False)
    lw.asset("fire_alarm", lw.u_of(860), 1.5, scale=1.8, out=0.0)
    # 키패드 문 앞 경고 띠, 상자 자리 표시선, 배수구, 얼룩
    hx0, hy1 = fl(335, 276)
    hx1, hy0 = fl(465, 292)
    hazard(hx0, hy0, hx1, hy1)
    ax0, ay0 = fl(495, 705)
    ax1, ay1 = fl(725, 535)
    for i, a in enumerate(((ax0, ay0, ax1, ay0), (ax0, ay1, ax1, ay1), (ax0, ay0, ax0, ay1), (ax1, ay0, ax1, ay1))):
        floor_line(*a, gaps=1, seed=i)
    lx, ly0 = fl(250, 1240)
    _, ly1 = fl(250, 330)
    floor_line(lx, ly0, lx, ly1, gaps=1, seed=9)
    floor_grate(*fl(385, 850))
    for i, (px, py, rx) in enumerate(((330, 930, 0.6), (600, 800, 0.4), (180, 520, 0.45), (480, 420, 0.3),
                                      (660, 1150, 0.35))):
        stain(*fl(px, py), rx, 10 + i)
    px, py = fl(450, 1000)
    papers(px, py, 0.002, 2, "s", 0.25, "cream")
    # 문 앞 빗금 구역 (물건 두지 말 것), 두 번째 짐 자리, 바닥에 깔린 골판지
    zx0, zy0 = fl(45, 765)
    zx1, zy1 = fl(170, 595)
    for i, a in enumerate(((zx0, zy0, zx1, zy0), (zx0, zy1, zx1, zy1), (zx1, zy0, zx1, zy1))):
        floor_line(*a, gaps=0, seed=40 + i, w=0.06)
    n = 7
    for i in range(1, n):
        yy = zy0 + (zy1 - zy0) * i / n
        ob = box(-0.62, -0.025, 0, 0.62, 0.025, 0.0015, _M["yellow"], 0, "hatch")
        ob.location = ((zx0 + zx1) / 2, yy, 0)
        ob.rotation_euler = (0, 0, math.radians(38))
    bx0, by0 = fl(575, 1050)
    bx1, by1 = fl(735, 940)
    for i, a in enumerate(((bx0, by0, bx1, by0), (bx0, by1, bx1, by1), (bx0, by0, bx0, by1), (bx1, by0, bx1, by1))):
        floor_line(*a, gaps=1, seed=50 + i)
    if "cardboard" not in _M:
        _M["cardboard"] = textured("cardboard", (0.36, 0.26, 0.16), (0.45, 0.33, 0.20), 30, rough=0.9, bump=0.15)
    for gx, gy, w, d, ang in ((330, 1150, 0.9, 0.6, 12), (640, 400, 0.7, 0.5, -20), (350, 1175, 0.6, 0.45, 40)):
        px, py = fl(gx, gy)
        flat(px, py, 0.001, w, d, 0.006, _M["cardboard"], ang, "cardboard", 0.002)
    rnd = random.Random("skid")
    if "skid" not in _M:
        _M["skid"] = new_mat("skid", (0.16, 0.14, 0.11), 0.6)
    for gx, gy, L in ((300, 500, 2.0), (317, 500, 2.0)):      # 수레 바퀴 자국 (흐릿하게)
        px, py = fl(gx, gy)
        ob = box(-0.025, 0, 0, 0.025, L, 0.0012, _M["skid"], 0, "skid")
        ob.location = (px, py, 0)
        ob.rotation_euler = (0, 0, math.radians(-8))


def deco_vault():
    bw, lw = Wall("back"), Wall("left")
    x0, y0 = fl(250, 770)
    x1, y1 = fl(550, 410)
    rug(x0, y0, x1, y1, field="carpet_blue", border="carpet_dark", line="carpet_gold", motif="carpet", n=1)
    inlay_border(0.35, "stone_dark", 0.14)
    inlay_border(0.62, "stone_dark", 0.04)
    # 왼쪽 벽 그림과 꺼진 벽등
    lw.asset("fancy_picture_frame_01", lw.u_of(530), 1.42, scale=1.8, out=0.02)
    sconce(lw, lw.u_of(660), 1.9)
    sconce(lw, lw.u_of(400), 1.9)
    lw.asset("ornate_mirror_01", lw.u_of(985), 1.40, scale=1.5, out=0.01)
    lw.asset("hanging_picture_frame_01", lw.u_of(1100), 1.45, scale=1.0, out=0.01)
    # 초상화 위 그림 조명 (켜져 있음)
    u0, u1 = bw.u_of(90, 210)
    um = (u0 + u1) / 2
    bw.box(um - 0.012, -0.20, 2.10, um + 0.012, 0.0, 2.124, _M["brass"], 0.004, "picture_light_arm")
    bw.hrod(um - 0.32, um + 0.32, -0.20, 2.10, 0.028, _M["brass"], 10, "picture_light")
    bw.box(um - 0.28, -0.215, 2.066, um + 0.28, -0.185, 2.078, _M["bulb_dim"], 0, "picture_light_bulb")
    night_light("AREA", (um, BACK_Y - 0.21, 2.06), 7.0, WARM, name="picture_light", size=(0.5, 0.04),
                aim=(um, BACK_Y - 0.03, 1.45))
    # 금고 위 경보 감지기 (빨간 표시등)
    us = bw.u_of(400)
    bw.box(us - 0.10, -0.06, 2.05, us + 0.10, 0.0, 2.21, _M["cream"], 0.01, "alarm_box")
    led(us + 0.05, BACK_Y - 0.068, 2.17, energy=0.5, light_at=(us + 0.05, BACK_Y - 0.16, 2.17))
    sconce(bw, bw.u_of(640), 2.25)
    bw.asset("hanging_picture_frame_02", bw.u_of(735), 2.0, scale=0.9, out=0.01)
    # 바닥에 떨어진 서류
    px, py = fl(300, 930)
    papers(px, py, 0.003, 3, "v", 0.22)


DECO = {"corridor": deco_corridor, "workroom": deco_workroom, "storage": deco_storage, "vault": deco_vault}


def decorate(room, scene, coll):
    COLL[0] = coll
    if not HQ[0]:
        decorate_simple(room)
        return
    DECO[room]()


def decorate_simple(room):
    """--simple (에셋 없음): 예전의 단순한 장식."""
    if room == "corridor":
        x0, y0 = render.px_to_floor(300, 1180)
        x1, y1 = render.px_to_floor(500, 450)
        box(x0, y0, 0, x1, y1, 0.01, _M["cloth"], 0.004, "rug")
    if room == "workroom":
        _, yb = render.px_to_floor(0, 270)
        x0, _ = render.px_to_floor(80, 0)
        x1, _ = render.px_to_floor(300, 0)
        box(x0, yb - 0.02, 1.25, x1, yb, 2.3, _M["wood_light"], 0.006, "pegboard")
    if room == "vault":
        x0, y0 = render.px_to_floor(250, 760)
        x1, y1 = render.px_to_floor(550, 420)
        box(x0, y0, 0, x1, y1, 0.01, _M["cloth"], 0.004, "rug")


# ---------------------------------------------------------------- 방 하나

def build_room(room, rows):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.name = "room_%s" % room
    make_materials(room)
    base = bpy.data.collections.new("room")
    scene.collection.children.link(base)
    COLL[0] = base
    del DOOR_SPILL[:]
    del FRONT_GAPS[:]
    NIGHT[0] = bpy.data.collections.new("sd_night")      # 밤 렌더(_a)에서만 켜는 빛과 가리개
    scene.collection.children.link(NIGHT[0])
    NIGHT[0].hide_render = True
    flat_coll = bpy.data.collections.new("sd_flat")      # 평평한 렌더(bg, _n, _z)의 빛
    scene.collection.children.link(flat_coll)
    # 바닥: 방 바깥 테두리(벽 바깥 면)까지만. 방 밖은 렌더에서 검정 (카메라 B, contract §3.2)
    fx0, fy0 = render.px_to_floor(0, 1280)
    fx1, fy1 = render.px_to_floor(800, 240)
    floor = _M["floor_stone"] if room == "vault" and "floor_stone" in _M else _M["floor"]
    box(fx0, fy0, -0.03, fx1, fy1, 0.0, floor, 0, "floor")

    for r in rows:              # 가구도 모두 방 그림에 (카메라 B 는 잘라 낸 전경을 쓰지 않음, §3.2)
        if r["room"] != room or r["kind"] in ("spawn", "patrol"):
            continue
        COLL[0] = base
        x0, y0, x1, y1 = build_map.rect_world(r)
        h = HEIGHT.get(r["id"], build_map.HEIGHT_BY_KIND.get(r["kind"], 0.8))
        if r["kind"] == "wall":
            h = WALL_H
        fn = BUILDERS.get(r["id"]) or KIND_BUILDERS.get(r["kind"]) or m_generic
        hq = HQ_BUILDERS.get(r["id"]) if HQ[0] else None
        if hq:
            try:
                hq(x0, y0, x1, y1, h, r)
                fn = None
            except FileNotFoundError as e:
                print("[build_rooms] %s: 에셋 %s 없음 → 단순 모델" % (r["id"], e))
        if fn:
            fn(x0, y0, x1, y1, h, r)
    # 점(spawn·patrol)은 빈 물체로 (발자국 맞추기용)
    for r in rows:
        if r["room"] == room and r["kind"] in ("spawn", "patrol"):
            em = bpy.data.objects.new(r["id"], None)
            px, py = build_map.point_world(r)
            em.location = (px, py, 0)
            base.objects.link(em)
    decorate(room, scene, base)

    # 빛 (contract §2): 방 전체를 덮는 넓은 천장 빛 + 주변광. 방향이 보이는 그림자(해)는 넣지 않고,
    # 넓은 빛이 만드는 물체 밑·구석의 은은한 어둠만 남깁니다.
    ceil = bpy.data.objects.new("ceiling_light", bpy.data.lights.new("ceiling_light", "AREA"))
    ceil.data.shape = "RECTANGLE"
    ceil.data.size, ceil.data.size_y = 9.0, 12.0
    ceil.data.energy = LIGHT_ENERGY
    ceil.data.color = (1.0, 0.95, 0.88)
    cx, cy = render.px_to_floor(400, 760)
    ceil.location = (cx, cy, 6.0)
    flat_coll.objects.link(ceil)
    if HQ[0]:
        night_setup(room, scene)
    w = bpy.data.worlds.new("world")
    if w.node_tree is None:
        w.use_nodes = True
    w.node_tree.nodes["Background"].inputs["Color"].default_value = (0.80, 0.80, 0.82, 1)
    w.node_tree.nodes["Background"].inputs["Strength"].default_value = WORLD_STRENGTH
    scene.world = w
    render.setup_room_camera(scene)
    return scene


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    if "--simple" in argv:
        argv.remove("--simple")
        HQ[0] = False
    print("[build_rooms] %s" % ("고품질: 에셋 %s" % ASSET_DIR if HQ[0] else "단순 모델 (에셋 없음 또는 --simple)"))
    rows = build_map.read_objects()
    rooms = argv or build_map.read_rooms()
    for room in rooms:
        build_room(room, rows)
        path = os.path.join(REPO, "art", "blender", "room_%s.blend" % room)
        bpy.context.preferences.filepaths.save_version = 0
        bpy.ops.wm.save_as_mainfile(filepath=path, compress=True)
        print("[build_rooms] %s 저장" % path)


if __name__ == "__main__":
    main()
