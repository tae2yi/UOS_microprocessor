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
- 좌표표 id 에 맞는 만드는 함수가 없으면 kind 에 맞는 상자로 대신합니다.
"""

import glob
import math
import os
import random
import sys

import bpy
from mathutils import Matrix, Vector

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
            "dark_wood": 2.0, "metal_plate_02": 2.0}
# 방마다 바닥·벽·벽 아래 판자·벽 윗면
ROOM_SURF = {
    "corridor": {"floor": "herringbone_parquet", "wall": "plastered_wall_04", "wainscot": True},
    "workroom": {"floor": "concrete_floor_worn_001", "wall": "plastered_wall_04", "wainscot": False,
                 "wall_tint": (0.62, 0.64, 0.64)},
    "storage": {"floor": "garage_floor", "wall": "painted_brick", "wainscot": False,
                "wall_tint": (0.74, 0.69, 0.61), "wall_sat": 0.25},     # 하늘색 칠을 바랜 회갈색으로
    "vault": {"floor": "marble_01", "wall": "plastered_wall_04", "wainscot": True,
              "floor_tint": (0.80, 0.76, 0.70)},
}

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
        machine=pbr("machine", "metal_plate_02", color=(0.10, 0.17, 0.13), metal=0.25),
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
    )


# ---------------------------------------------------------------- Poly Haven 모델

def asset_blend(name):
    found = glob.glob(os.path.join(ASSET_DIR, "models", name, "*.blend"))
    return found[0] if found else None


def place_asset(name, x0, y0, x1, y1, h=None, rot=0.0, stretch_x=1.0, back=True, z0=0.0, keep=None,
                scale=None):
    """Poly Haven 모델을 붙여 넣어 발자국 (x0..x1, y0..y1) 안에 세웁니다.
    rot: z 축으로 돌려 앞면이 카메라(-y)를 보게 하는 각도(°).
    크기: 발자국 너비·깊이와 높이 h 중 가장 작은 비율로 고르게 (scale 을 주면 그 값).
    stretch_x: 너비가 모자라면 x 방향만 이 배율까지 늘려 발자국을 채움 (나뭇결 방향 늘림).
    back: 뒤쪽(벽 쪽, y1)에 붙임. keep: 이 이름으로 시작하는 물체만 남김.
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
    if keep:
        for o in objs:
            if o.type == "MESH" and not o.name.startswith(tuple(keep)):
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
    rz = Matrix.Rotation(math.radians(rot), 4, "Z")
    rp = [rz @ (p - c) for p in pts]
    lo = Vector((min(p.x for p in rp), min(p.y for p in rp), min(p.z for p in rp)))
    hi = Vector((max(p.x for p in rp), max(p.y for p in rp), max(p.z for p in rp)))
    size = hi - lo
    fw, fd = x1 - x0, y1 - y0
    if scale is None:
        scale = min(fw / size.x, fd / size.y, (h / size.z) if h else 1e9)
    sx = min(max(1.0, fw / (size.x * scale)), stretch_x)
    # 바깥(위치·늘림) → 안쪽(회전) → 모델. 늘림이 월드 x 축을 따르게
    outer = bpy.data.objects.new("asset_" + name, None)
    inner = bpy.data.objects.new("asset_" + name + "_rot", None)
    COLL[0].objects.link(outer)
    COLL[0].objects.link(inner)
    inner.parent = outer
    inner.rotation_euler = (0, 0, math.radians(rot))
    cx = (x0 + x1) / 2 - (lo.x + hi.x) / 2 * scale * sx
    cy = (y1 - hi.y * scale) if back else ((y0 + y1) / 2 - (lo.y + hi.y) / 2 * scale)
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

def m_wall(x0, y0, x1, y1, h, r):
    side = (y1 - y0) > (x1 - x0)
    if r["_y"] >= 1200 or (side and r["_x"] >= 400):
        # 카메라 쪽 벽(앞쪽, 오른쪽): 잘라 낸 단면만 낮게. 카메라 B 는 오른쪽에서 비스듬히 보므로
        # 오른쪽 벽이 높으면 그 옆 바닥을 가림 (contract §3.2)
        box(x0, y0, 0, x1, y1, FRONT_WALL_H, _M["wall_top"], 0.005)
        return
    cut_r = not side and r["_x"] + r["_w"] >= 790    # 뒤쪽 벽 오른쪽 끝: 오른쪽 벽이 낮아 잘린 단면이 보임
    box(x0, y0, 0, x1, y1, h, _M["plaster"], 0.0)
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
    if (x1 - x0) > (y1 - y0) and wainscot:   # 뒤쪽 벽: 아래 판자벽 + 걸레받이
        box(x0, y0 - 0.025, 0, x1, y0 + 0.01, 1.0, _M["wainscot"], 0.006)
        box(x0, y0 - 0.035, 0.98, x1, y0 + 0.01, 1.04, _M["wood_dark"], 0.006)
        box(x0, y0 - 0.035, 0, x1, y0, 0.12, _M["wood_dark"], 0.004)
    elif (x1 - x0) > (y1 - y0):              # 판자벽 없는 방: 낮은 걸레받이만
        box(x0, y0 - 0.02, 0, x1, y0, 0.15, _M["wall_top"], 0.004)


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


def m_exit(x0, y0, x1, y1, h, r):
    box(x0 + 0.05, y0 + 0.05, 0, x1 - 0.05, y1 - 0.03, 0.012, _M["cloth"], 0.004)


def m_keypad_door(x0, y0, x1, y1, h, r):
    if r["_y"] >= 1200:                      # 안쪽 방 앞쪽(잘라 낸 벽): 문턱 철판과 낮은 문틀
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


def hq_cabinet(x0, y0, x1, y1, h, r):
    place_asset("vintage_cabinet_01", x0, y0, x1, y1, h)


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


def hq_toolchest(x0, y0, x1, y1, h, r):
    place_asset("metal_tool_chest", x0, y0, x1, y1, h)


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


HQ_BUILDERS = {"c_clock": hq_clock, "c_guard_desk": hq_guard_desk, "c_cabinet": hq_cabinet,
               "c_bench": hq_bench, "c_photo": hq_photo,
               "w_toolchest": hq_toolchest, "workbench": hq_workbench, "w_shelf": hq_shelf,
               "s_boxes": hq_boxes, "s_barrels": hq_barrels, "s_crate_note": hq_crate_note,
               "v_desk": hq_vault_desk}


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



def decorate(room, scene, coll):
    COLL[0] = coll
    S = render.PX_PER_M
    if room == "corridor":                   # 가운데 긴 양탄자
        x0, y0 = render.px_to_floor(300, 1180)
        x1, y1 = render.px_to_floor(500, 450)
        box(x0, y0, 0, x1, y1, 0.01, _M["cloth"], 0.004, "rug")
        box(x0 + 0.08, y0 + 0.08, 0.01, x1 - 0.08, y1 - 0.08, 0.012, _M["wood_dark"], 0, "rug_line")
        box(x0 + 0.11, y0 + 0.11, 0.012, x1 - 0.11, y1 - 0.11, 0.013, _M["cloth"], 0, "rug_in")
        if HQ[0]:                            # 뒤쪽 벽 풍경화 (책상 위)
            _, yb = render.px_to_floor(0, 270)
            xa, _ = render.px_to_floor(105, 0)
            xb, _ = render.px_to_floor(265, 0)
            try:
                place_asset("fancy_picture_frame_01", xa, yb - 0.06, xb, yb - 0.025, z0=1.45, scale=1.6)
            except FileNotFoundError:
                pass
    if room == "workroom":                   # 뒤쪽 벽 공구판
        _, yb = render.px_to_floor(0, 270)
        x0, _ = render.px_to_floor(80, 0)
        x1, _ = render.px_to_floor(300, 0)
        box(x0, yb - 0.02, 1.25, x1, yb, 2.3, _M["wood_light"], 0.006, "pegboard")
        rnd = random.Random("pegboard")
        for i in range(7):
            px = x0 + 0.15 + i * (x1 - x0 - 0.3) / 7
            ln = 0.15 + rnd.random() * 0.35
            box(px, yb - 0.04, 2.15 - ln, px + 0.04, yb - 0.02, 2.15, _M["metal"] if i % 2 else _M["wood_dark"], 0.003)
    if room == "workroom" and HQ[0]:         # 바닥 기름 얼룩 (평평해서 막는 물체로 보이지 않음)
        for i, (px, py, rx) in enumerate(((180, 1080, 0.5), (640, 380, 0.35), (470, 640, 0.22))):
            stain(*render.px_to_floor(px, py), rx, i)
    if room == "storage":                    # 뒤쪽 벽 높은 선반
        _, yb = render.px_to_floor(0, 270)
        for a, b in ((560, 760), (40, 100)):
            x0, _ = render.px_to_floor(a, 0)
            x1, _ = render.px_to_floor(b, 0)
            box(x0, yb - 0.35, 2.0, x1, yb, 2.04, _M["wood"], 0.004, "wall_shelf")
            px = x0 + 0.05
            while px < x1 - 0.3:
                box(px, yb - 0.30, 2.04, px + 0.25, yb - 0.05, 2.30, _M["wood_light"], 0.008, "shelf_box")
                px += 0.32
    if room == "vault":                      # 돌바닥 위 양탄자
        x0, y0 = render.px_to_floor(250, 760)
        x1, y1 = render.px_to_floor(550, 420)
        box(x0, y0, 0, x1, y1, 0.01, _M["cloth"], 0.004, "rug")
        if HQ[0]:                            # 왼쪽 벽 안쪽 면의 그림 (머리 위 높이라 막는 것 없음)
            xw, _ = render.px_to_floor(30, 0)
            _, ya = render.px_to_floor(0, 640)
            _, yb = render.px_to_floor(0, 420)
            try:
                place_asset("fancy_picture_frame_01", xw + 0.025, ya, xw + 0.06, yb, z0=1.45, scale=1.8, rot=90,
                            back=False)
            except FileNotFoundError:
                pass
    del S


# ---------------------------------------------------------------- 방 하나

def build_room(room, rows):
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.name = "room_%s" % room
    make_materials(room)
    base = bpy.data.collections.new("room")
    scene.collection.children.link(base)
    COLL[0] = base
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
    scene.collection.objects.link(ceil)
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
