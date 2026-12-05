"""리깅된 고품질 캐릭터 (이슈 #40): MakeHuman(MPFB2) 사람 + 기본 리그 + 옷, 직접 지은 소품.

    set BLENDER_USER_RESOURCES=<에셋>/mpfb/blender_user
    blender -b -P art/blender/scripts/build_characters.py
        → art/blender/characters.blend  (모음 player, guard: 아마추어 + 메시 + 손전등. 텍스처는 저장소 밖을 가리킴)

- MPFB2 는 블렌더 확장(애드온)이라 --factory-startup 없이, 따로 둔 사용자 폴더(BLENDER_USER_RESOURCES)에서 돌립니다.
  사용자의 블렌더 설정은 건드리지 않습니다. 받는 곳: art/CREDITS.md "MakeHuman" 절.
- 스프라이트 렌더(build_sprites.py)는 이 .blend 를 읽어 포즈만 바꾸므로 MPFB 없이(--factory-startup) 돕니다.
- 생김새: docs/reference/characters/ (도둑 C1: 흑갈색 단발, 남색 후드, 검은 바지·운동화, 작은 배낭, 작은 손전등 /
  경비원 C4: 다부진 체격, 회색 반팔 제복, 짙은 회색 바지, 납작한 정모, 검은 벨트·주머니, 큰 손전등).
- 옷은 MakeHuman 옷 한 벌(윗옷+바지가 메시 하나)을 허리 높이로 재질을 둘로 나눠 단색으로 칠합니다.
  원래 무늬(로고, 청바지 색)는 버리고 노멀맵(주름)만 씁니다.
- 손전등은 뼈에 붙이지 않고, build_sprites 가 프레임마다 오른손 자리에 놓습니다 (앞을 보고 살짝 아래로).
"""

import math
import os
import sys

import bmesh
import bpy
from mathutils import Matrix, Vector

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render  # noqa: E402

try:
    from bl_ext.user_default.mpfb.services.humanservice import HumanService
    from bl_ext.user_default.mpfb.services.locationservice import LocationService
except ImportError:
    HumanService = None

REPO = render.REPO
OUT = os.path.join(REPO, "art", "blender", "characters.blend")

# 사람 몸 (MakeHuman 매크로 0~1), 피부, 머리카락, 옷 한 벌, 신발, 허리(윗옷/바지 나누는 높이, 리그 root 머리 기준 오프셋 m)
CHARS = {
    "player": dict(
        macro={"gender": 0.0, "age": 0.45, "muscle": 0.5, "weight": 0.42, "proportions": 0.75, "height": 0.55,
               "cupsize": 0.35, "firmness": 0.5, "race": {"asian": 0.85, "caucasian": 0.15, "african": 0.0}},
        skin="young_asian_female", hair="bob02", eyebrows="eyebrow001", suit="male_casualsuit02", shoes="shoes06",
        hair_color=(0.012, 0.008, 0.006), top=(0.014, 0.016, 0.042), pants=(0.020, 0.020, 0.024),
        shoe_color=(0.022, 0.024, 0.034), waist=-0.035),
    "guard": dict(
        macro={"gender": 1.0, "age": 0.70, "muscle": 0.72, "weight": 0.85, "proportions": 0.35, "height": 0.55,
               "cupsize": 0.5, "firmness": 0.5, "race": {"asian": 0.1, "caucasian": 0.9, "african": 0.0}},
        skin="middleage_caucasian_male", hair="short02", eyebrows="eyebrow002", suit="male_casualsuit06",
        shoes="shoes03", hair_color=(0.016, 0.010, 0.007), top=(0.16, 0.163, 0.172), pants=(0.040, 0.043, 0.052),
        shoe_color=(0.012, 0.012, 0.012), waist=-0.02),
}


def mat(name, color, rough=0.7, metal=0.0):
    m = bpy.data.materials.new(name)
    if m.node_tree is None:
        m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    b.inputs["Base Color"].default_value = (*color, 1.0)
    b.inputs["Roughness"].default_value = rough
    b.inputs["Metallic"].default_value = metal
    return m


def _bsdf(m):
    return next(n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED")


def flat_color(m, color, rough=0.85):
    """MakeHuman 재질의 무늬(Base Color 텍스처)를 끊고 단색으로. 노멀맵 연결은 그대로 둡니다."""
    m = m.copy()
    b = _bsdf(m)
    for lk in list(b.inputs["Base Color"].links):
        m.node_tree.links.remove(lk)
    b.inputs["Base Color"].default_value = (*color, 1.0)
    for lk in list(b.inputs["Roughness"].links):
        m.node_tree.links.remove(lk)
    b.inputs["Roughness"].default_value = rough
    return m


def tint(m, color):
    """텍스처 밝기는 살리고 색만 color 로 (머리카락)."""
    m = m.copy()
    nt = m.node_tree
    b = _bsdf(m)
    links = list(b.inputs["Base Color"].links)
    if not links:
        b.inputs["Base Color"].default_value = (*color, 1.0)
        return m
    src = links[0].from_socket
    bw = nt.nodes.new("ShaderNodeRGBToBW")
    mul = nt.nodes.new("ShaderNodeMix")
    mul.data_type = "RGBA"
    mul.blend_type = "MULTIPLY"
    mul.inputs["Factor"].default_value = 1.0
    nt.links.new(src, bw.inputs["Color"])
    nt.links.new(bw.outputs["Val"], mul.inputs["A"])
    mul.inputs["B"].default_value = (*[c * 3.0 for c in color], 1.0)
    nt.links.new(mul.outputs["Result"], b.inputs["Base Color"])
    return m


def split_suit(ob, waist_z, top, pants):
    """옷 한 벌을 허리 높이로 둘로: 면 가운데가 waist_z 위면 윗옷, 아래면 바지 (쉼 자세에서는 팔이 허리 위)."""
    base = ob.data.materials[0]
    ob.data.materials.clear()
    ob.data.materials.append(flat_color(base, top))
    ob.data.materials.append(flat_color(base, pants))
    mw = ob.matrix_world
    for p in ob.data.polygons:
        p.material_index = 0 if (mw @ p.center).z > waist_z else 1


def human(kind):
    c = CHARS[kind]
    data = LocationService.get_user_data()
    bm = HumanService.create_human(macro_detail_dict=c["macro"])
    HumanService.add_builtin_rig(bm, "default")
    HumanService.set_character_skin(os.path.join(data, "skins", c["skin"], c["skin"] + ".mhmat"), bm,
                                    skin_type="MAKESKIN")
    parts = {}
    for typ, name, folder in (("Eyes", "low-poly", "eyes"), ("Eyebrows", c["eyebrows"], "eyebrows"),
                              ("Hair", c["hair"], "hair"), ("Clothes", c["suit"], "clothes"),
                              ("Clothes", c["shoes"], "clothes")):
        parts[name] = HumanService.add_mhclo_asset(os.path.join(data, folder, name, name + ".mhclo"), bm,
                                                   asset_type=typ, subdiv_levels=0)
    rig = bm.parent
    rig.name = kind + "_rig"
    bm.name = kind + "_body"
    for name, ob in parts.items():
        if ob is None:
            ob = next(o for o in rig.children if o.name.endswith(name))
        ob.name = "%s_%s" % (kind, name)
        parts[name] = ob
    waist = rig.data.bones["root"].head_local.z + c["waist"]
    split_suit(parts[c["suit"]], waist, c["top"], c["pants"])
    hair = parts[c["hair"]]
    hair.data.materials[0] = tint(hair.data.materials[0], c["hair_color"])
    shoes = parts[c["shoes"]]
    shoes.data.materials[0] = flat_color(shoes.data.materials[0], c["shoe_color"], 0.6)
    return rig, bm


# ---------------------------------------------------------------- 소품 (뼈에 붙임)

def mesh_obj(name, bmesh_fn, m, coll):
    bm_ = bmesh.new()
    bmesh_fn(bm_)
    me = bpy.data.meshes.new(name)
    bm_.to_mesh(me)
    bm_.free()
    for p in me.polygons:
        p.use_smooth = True
    me.materials.append(m)
    ob = bpy.data.objects.new(name, me)
    coll.objects.link(ob)
    return ob


def bevel_box(name, size, m, coll, bevel=0.01):
    ob = mesh_obj(name, lambda b: bmesh.ops.create_cube(b, size=1.0), m, coll)
    ob.scale = size
    mod = ob.modifiers.new("bevel", "BEVEL")
    mod.width = bevel
    mod.segments = 3
    mod.limit_method = "NONE"
    mod.use_clamp_overlap = True
    return ob


def cyl(name, r0, r1, depth, m, coll, segs=24):
    return mesh_obj(name, lambda b: bmesh.ops.create_cone(b, cap_ends=True, segments=segs, radius1=r0, radius2=r1,
                                                          depth=depth), m, coll)


def ball(name, r, m, coll):
    return mesh_obj(name, lambda b: bmesh.ops.create_uvsphere(b, u_segments=24, v_segments=12, radius=r), m, coll)


def to_bone(ob, rig, bone, loc, rot=(0, 0, 0), scale=None):
    """쉼 자세 월드 위치 loc 에 놓고 뼈에 붙입니다 (뼈와 같이 움직임)."""
    ob.location = loc
    ob.rotation_euler = rot
    if scale is not None:
        ob.scale = scale
    bpy.context.view_layer.update()
    mw = ob.matrix_world.copy()
    ob.parent = rig
    ob.parent_type = "BONE"
    ob.parent_bone = bone
    b = rig.data.bones[bone]
    ob.matrix_parent_inverse = (rig.matrix_world @ b.matrix_local @ Matrix.Translation((0, b.length, 0))).inverted()
    ob.matrix_world = mw
    return ob


def bone_head(rig, name):
    return rig.matrix_world @ rig.data.bones[name].head_local


def head_top(rig):
    """머리 꼭대기 (head 뼈 끝 = 맨머리 꼭대기, 머리카락 아래): z, x, y."""
    t = rig.matrix_world @ rig.data.bones["head"].tail_local
    return t.z, t.x, t.y


def flashlight(kind, coll, M):
    """손전등: 원점 = 손에 쥐는 자리, 앞 = -Y. 렌즈 원판은 이름 lens."""
    root = bpy.data.objects.new(kind + "_lamp", None)
    coll.objects.link(root)
    big = kind == "guard"
    L, R0, head_r, head_len = (0.22, 0.020, 0.033, 0.07) if big else (0.13, 0.013, 0.018, 0.035)
    body = cyl(kind + "_lamp_body", R0, R0, L, M["lamp"], coll)
    body.rotation_euler = (math.radians(90), 0, 0)
    body.location = (0, -L * 0.15, 0)
    head = cyl(kind + "_lamp_head", R0 * 1.05, head_r, head_len, M["lamp"], coll)
    head.rotation_euler = (math.radians(90), 0, 0)
    head.location = (0, -L * 0.65 - head_len / 2 + 0.01, 0)
    lens = cyl(kind + "_lens", head_r * 0.85, head_r * 0.85, 0.004, M["lens"], coll)
    lens.rotation_euler = (math.radians(90), 0, 0)
    lens.location = (0, -L * 0.65 - head_len + 0.012, 0)
    lens.name = kind + "_lens"
    for o in (body, head, lens):
        o.parent = root
    return root


def props_player(rig, coll, M):
    """후드(목 뒤에 내려 접힌 모자), 작은 배낭과 어깨끈."""
    n = bone_head(rig, "neck01")
    hood = ball("player_hood", 0.11, M["top"], coll)
    to_bone(hood, rig, "spine01", n + Vector((0, 0.065, -0.035)), scale=(1.15, 0.65, 0.55))
    sp = bone_head(rig, "spine01")
    back_y = sp.y + 0.065                     # 등 (윗옷 겉면): spine01 머리에서 뒤로
    bag = bevel_box("player_backpack", (0.22, 0.12, 0.27), M["bag"], coll, 0.045)
    to_bone(bag, rig, "spine02", Vector((0, back_y + 0.06, sp.z - 0.13)))
    pocket = bevel_box("player_pocket", (0.17, 0.03, 0.10), M["bag"], coll, 0.012)
    to_bone(pocket, rig, "spine02", Vector((0, back_y + 0.125, sp.z - 0.19)))
    for side in (-1, 1):
        x = side * 0.075
        strap = bevel_box("player_strap", (0.035, 0.012, 0.30), M["bag"], coll, 0.004)
        to_bone(strap, rig, "spine01", sp + Vector((x, -0.09, -0.07)), rot=(math.radians(-6), 0, 0))
        top = bevel_box("player_strap_top", (0.035, 0.20, 0.012), M["bag"], coll, 0.004)
        to_bone(top, rig, "spine01", sp + Vector((x, 0.03, 0.065)))


def props_guard(rig, coll, M):
    """납작한 정모(챙), 검은 벨트와 주머니 둘."""
    top_z, hx, hy = head_top(rig)
    crown = cyl("guard_cap_crown", 0.100, 0.112, 0.07, M["cap"], coll, 32)
    to_bone(crown, rig, "head", Vector((hx, hy + 0.008, top_z - 0.025)))
    plate = cyl("guard_cap_top", 0.122, 0.122, 0.016, M["cap"], coll, 32)
    to_bone(plate, rig, "head", Vector((hx, hy + 0.004, top_z + 0.012)), rot=(math.radians(-6), 0, 0),
            scale=(1.0, 1.08, 1.0))
    band = cyl("guard_cap_band", 0.103, 0.103, 0.028, M["cap_band"], coll, 32)
    to_bone(band, rig, "head", Vector((hx, hy + 0.008, top_z - 0.060)))
    visor = cyl("guard_cap_visor", 0.08, 0.08, 0.008, M["cap_band"], coll, 32)
    to_bone(visor, rig, "head", Vector((hx, hy - 0.085, top_z - 0.070)), rot=(math.radians(14), 0, 0),
            scale=(1.0, 0.65, 1.0))
    root = rig.data.bones["root"]
    wz = (rig.matrix_world @ root.head_local).z + 0.025
    belt = cyl("guard_belt", 0.175, 0.175, 0.045, M["belt"], coll, 40)
    to_bone(belt, rig, "root", Vector((0, 0.01, wz)), scale=(1.0, 0.78, 1.0))
    buckle = bevel_box("guard_buckle", (0.06, 0.012, 0.04), M["buckle"], coll, 0.004)
    to_bone(buckle, rig, "root", Vector((0, -0.128, wz)))
    for side in (-1, 1):
        pouch = bevel_box("guard_pouch", (0.06, 0.04, 0.08), M["belt"], coll, 0.01)
        to_bone(pouch, rig, "root", Vector((side * 0.165, -0.02, wz - 0.03)))


def prop_materials():
    return dict(
        top=mat("hood", CHARS["player"]["top"], 0.9),
        bag=mat("backpack", (0.016, 0.016, 0.018), 0.8),
        cap=mat("cap", (0.075, 0.077, 0.085), 0.6),
        cap_band=mat("cap_band", (0.010, 0.010, 0.010), 0.35),
        belt=mat("belt", (0.012, 0.012, 0.012), 0.5),
        buckle=mat("buckle", (0.45, 0.45, 0.45), 0.35, 1.0),
        lamp=mat("lamp_metal", (0.02, 0.02, 0.022), 0.4, 0.6),
        lens=mat("lens", (0.85, 0.85, 0.80), 0.1),
    )


def main():
    if HumanService is None:
        sys.exit("MPFB2 를 찾지 못했습니다. BLENDER_USER_RESOURCES 를 확인하세요 (art/CREDITS.md MakeHuman 절)")
    bpy.ops.wm.read_factory_settings(use_empty=True)
    for kind in ("player", "guard"):
        coll = bpy.data.collections.new(kind)
        bpy.context.scene.collection.children.link(coll)
        layer_coll = bpy.context.view_layer.layer_collection.children[coll.name]
        bpy.context.view_layer.active_layer_collection = layer_coll
        rig, bm = human(kind)
        for o in [rig] + list(rig.children_recursive):
            for c in list(o.users_collection):
                if c is not coll:
                    c.objects.unlink(o)
            if coll not in o.users_collection:
                coll.objects.link(o)
        M = prop_materials()                # 사람을 만든 뒤에 (MPFB 가 쓰이지 않는 재질을 지움)
        (props_player if kind == "player" else props_guard)(rig, coll, M)
        lamp = flashlight(kind, coll, M)
        lamp["kind"] = kind
        rig["lamp"] = lamp.name
        pts = [o.matrix_world @ Vector(v) for o in coll.all_objects if o.type == "MESH" and o.visible_get()
               for v in o.bound_box if o is not bm]
        top = max(p.z for p in pts)
        rig["height"] = top
        print("[characters] %s: 뼈 %d개, 키 %.3fm" % (kind, len(rig.data.bones), top))
    bpy.context.preferences.filepaths.save_version = 0
    bpy.ops.wm.save_as_mainfile(filepath=OUT, compress=True)
    print("[characters] %s 저장" % OUT)


if __name__ == "__main__":
    main()
