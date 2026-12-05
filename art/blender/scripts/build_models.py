"""실시간 3D 캐릭터 모델 (ingame 규격 §1): art/model/player.sdm + .png, guard.sdm + .png.

    blender -b --factory-startup -P art/blender/scripts/build_models.py -- [player] [guard] [--mesh] [--tex 1024]
        → art/blender/models.blend   (게임용 메시 + 리그 + 구운 아틀라스. --mesh 이거나 파일이 없을 때 다시 만듦)
        → art/model/<name>.sdm, <name>.png   (임시 이름으로 쓰고 tools/sdm_info.py 검사를 통과하면 바꿔치기)

1) 메시 (stage_mesh): art/blender/characters.blend (build_characters.py, MakeHuman CC0 + 직접 지은 소품)를 읽어
   - 옷에 가려진 몸을 지우고(MPFB 마스크), 부위마다 삼각형 수를 줄이고, 소품·손전등을 뼈에 묶어 메시 하나로 합칩니다.
   - 손전등은 오른손(wrist.R)에 고정합니다. 쥔 자리·방향은 손 뼈에서 계산합니다.
   - UV 를 아틀라스 한 장으로 다시 싸고, 색(Diffuse Color)과 AO 만 굽습니다 (방향 있는 빛·그림자 없음).
     단색 소품은 아틀라스 아래쪽 색 칸을 가리킵니다. 머리카락 카드는 알파를 버리고 양면 메시로 만듭니다
     (알파 블렌딩 없이 불투명으로 그림. 뒷면 지우기를 켜도 꺼도 됨).
   - 장식: 쉼 자세 위치·노멀·부위 번호도 같은 UV 로 구워 무늬를 3D 좌표로 그리고(paint: 넥타이·주머니·표장·바지 옆줄,
     후드 끈·안감·밑창), 실루엣이 필요한 것은 작은 메시로 붙입니다 (guard_uniform: 벨트·버클·무전기·깃·견장·모자 표장,
     player_extras: 배낭 끈 버클, 앞머리 올림).
2) 동작 (model_anim.py): 뼈대를 파이썬으로 풀어 키프레임마다 자세를 만들고, 블렌더가 스키닝한 꼭짓점·노멀을 읽습니다.
3) 쓰기: SDM1 (tools/sdm_info.py 머리말 참고). 모델 공간 = m, Z 위, −Y 가 앞, 발바닥 Z=0, 제자리 동작.

텍스처 원본(MakeHuman 피부·옷)은 저장소 밖(../UOS_assets/mpfb, `py tools/fetch_mpfb.py`)에 있어야 --mesh 가 됩니다.
동작만 고칠 때는 --mesh 없이 돌리면 models.blend 를 그대로 씁니다 (MPFB 없이 됨).
"""

import argparse
import json
import math
import os
import struct
import sys
import zlib

import bmesh
import bpy
import numpy as np
from mathutils import Matrix, Vector
from mathutils.bvhtree import BVHTree

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", "..", ".."))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(REPO, "tools"))
import model_anim as anim  # noqa: E402
import sdm_info  # noqa: E402

CHAR_BLEND = os.path.join(REPO, "art", "blender", "characters.blend")
MODEL_BLEND = os.path.join(REPO, "art", "blender", "models.blend")
OUT_DIR = os.path.join(REPO, "art", "model")
SCALE = {"player": 1.321, "guard": 1.136}        # build_sprites.RIG_SCALE 와 같음 (카메라 B 에서 키 약 127px, 132px)

# 부위별 목표 삼각형 수
TRIS = {
    "player": dict(head=1500, hands=640, top=1050, pants=760, shoes=560, hair=620, eyes=120, hood=180),
    "guard": dict(head=1350, hands=840, top=1150, pants=760, shoes=540, hair=240, eyes=120),
}
# 아틀라스에서 부위가 차지하는 넓이 배율 (평균 텍셀 밀도 기준)
UV_GAIN = dict(head=1.9, eyes=1.6, hands=0.9, suit=1.0, pants=0.9, shoes=0.9, hair=0.9, hood=0.6)
PART_ID = dict(head=1, hands=2, suit=3, shoes=4, hair=5, eyes=6, hood=7, prop=8, pants=9)   # suit = 윗옷
SWATCH = 16             # 단색 칸 한 변 (1024 기준 px)
STRIP = 2 * SWATCH      # 아틀라스 아래쪽 색 칸 띠 높이
AO_MIX = 0.72           # 구운 AO 를 얼마나 곱하나
AO_DIST = 0.30          # AO 가 보는 거리 (m, 리그 치수)
SKIN_AO = 0.5           # 얼굴·목 AO 의 바닥 (머리카락·깃 밑이 까맣게 죽지 않게)
GUARD_PANTS = (0.027, 0.029, 0.037)     # 경비원 바지 (characters.blend 보다 조금 어둡게)
GAIN = {"player": 1.0, "guard": 1.0}


def log(*a):
    print("[models]", *a)
    sys.stdout.flush()


# ---------------------------------------------------------------- PNG (표준 라이브러리)

def write_png_rgb(path, rgb):
    """rgb: (h, w, 3) uint8, 맨 윗줄부터."""
    h, w = rgb.shape[:2]
    raw = np.concatenate([np.zeros((h, 1), np.uint8), rgb.reshape(h, w * 3)], axis=1).tobytes()

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    with open(path, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n")
        f.write(chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)))
        f.write(chunk(b"IDAT", zlib.compress(raw, 9)))
        f.write(chunk(b"IEND", b""))


def to_srgb(x):
    x = np.clip(x, 0.0, 1.0)
    return np.where(x <= 0.0031308, x * 12.92, 1.055 * np.power(x, 1.0 / 2.4) - 0.055)


# ---------------------------------------------------------------- 메시 도우미

def scene():
    return bpy.context.scene


def depsgraph():
    dg = bpy.context.evaluated_depsgraph_get()
    dg.update()
    return dg


def eval_mesh(ob, keep=("MASK", "BEVEL", "DECIMATE")):
    """모디파이어(keep 종류만)를 적용한 메시 복사본."""
    for m in ob.modifiers:
        m.show_viewport = m.type in keep
    dg = depsgraph()
    return bpy.data.meshes.new_from_object(ob.evaluated_get(dg), preserve_all_data_layers=True, depsgraph=dg)


def new_object(name, me):
    ob = bpy.data.objects.new(name, me)
    scene().collection.objects.link(ob)
    return ob


def tri_count(me):
    return sum(len(p.vertices) - 2 for p in me.polygons)


def decimate_to(ob, target):
    n = tri_count(ob.data)
    if n <= target:
        return
    md = ob.modifiers.new("dec", "DECIMATE")
    md.ratio = target / n
    md.use_collapse_triangulate = True
    me = eval_mesh(ob)
    ob.modifiers.clear()
    old = ob.data
    ob.data = me
    bpy.data.meshes.remove(old)


def halve_rings(me):
    """원통·원뿔(create_cone)의 둘레 칸 수를 반으로: 옆면 세로 모서리를 하나 걸러 녹입니다."""
    bm = bmesh.new()
    bm.from_mesh(me)
    side = [e for e in bm.edges if len(e.link_faces) == 2 and all(len(f.verts) == 4 for f in e.link_faces)]
    if len(side) >= 8:
        side.sort(key=lambda e: math.atan2(sum(v.co.y for v in e.verts), sum(v.co.x for v in e.verts)))
        bmesh.ops.dissolve_edges(bm, edges=side[::2], use_verts=True)
    bm.to_mesh(me)
    bm.free()


def unwrap(ob):
    """UV 가 없는 소품에 UVMap 을 만듦 (아틀라스에 구울 것만)."""
    me = ob.data
    if "UVMap" not in me.uv_layers:
        me.uv_layers.new(name="UVMap")
    bpy.ops.object.select_all(action="DESELECT")
    ob.select_set(True)
    bpy.context.view_layer.objects.active = ob
    bpy.ops.object.mode_set(mode="EDIT")
    bpy.ops.mesh.select_all(action="SELECT")
    bpy.ops.uv.smart_project(angle_limit=math.radians(80.0), island_margin=0.02)
    bpy.ops.object.mode_set(mode="OBJECT")


def assign_all(ob, group):
    vg = ob.vertex_groups.get(group) or ob.vertex_groups.new(name=group)
    vg.add(list(range(len(ob.data.vertices))), 1.0, "REPLACE")


def tag_part(ob, part):
    me = ob.data
    at = me.attributes.get("part") or me.attributes.new("part", "INT", "FACE")
    at.data.foreach_set("value", [PART_ID[part]] * len(me.polygons))
    for p in me.polygons:
        p.use_smooth = True


def split_by_z(me, z):
    """면 가운데가 z 보다 위/아래인 두 메시로."""
    out = []
    for upper in (True, False):
        m = me.copy()
        bm = bmesh.new()
        bm.from_mesh(m)
        kill = [f for f in bm.faces if (f.calc_center_median().z > z) != upper]
        bmesh.ops.delete(bm, geom=kill, context="FACES")
        bm.to_mesh(m)
        bm.free()
        out.append(m)
    bpy.data.meshes.remove(me)
    return out


def drop_materials(me, words):
    """이름에 words 가 든 재질의 면을 지움."""
    idx = {i for i, m in enumerate(me.materials) if m and any(w in m.name for w in words)}
    if not idx:
        return
    bm = bmesh.new()
    bm.from_mesh(me)
    bmesh.ops.delete(bm, geom=[f for f in bm.faces if f.material_index in idx], context="FACES")
    bm.to_mesh(me)
    bm.free()


def tuck_under(ob, cover, depth=0.014, reach=0.02):
    """옷(cover) 바로 밑이나 밖으로 나온 몸(ob) 꼭짓점을 옷 겉면 아래 depth 로 밀어 넣습니다.
    삼각형을 줄이면 가려져 있던 살이 옷을 뚫고 나오기 때문입니다. 옷 가장자리 밖(드러난 살)은 건드리지 않습니다."""
    bvh = BVHTree.FromObject(cover, depsgraph())
    n = 0
    for v in ob.data.vertices:
        hit = bvh.find_nearest(v.co, 0.06)
        if hit[0] is None:
            continue
        c, nor = hit[0], hit[1]
        d = v.co - c
        dn = d.dot(nor)
        if (d - nor * dn).length < 0.004 and dn > -reach:
            v.co = c - nor * depth
            n += 1
    return n


def split_loose(me):
    """이어지지 않은 조각마다 메시 하나씩 (평균 높이가 높은 것부터)."""
    bm = bmesh.new()
    bm.from_mesh(me)
    bm.verts.ensure_lookup_table()
    seen, comps = set(), []
    for v in bm.verts:
        if v.index in seen:
            continue
        stack, comp = [v], []
        seen.add(v.index)
        while stack:
            a = stack.pop()
            comp.append(a.index)
            for e in a.link_edges:
                b = e.other_vert(a)
                if b.index not in seen:
                    seen.add(b.index)
                    stack.append(b)
        comps.append((sum(bm.verts[i].co.z for i in comp) / len(comp), set(comp)))
    bm.free()
    out = []
    for _, comp in sorted(comps, key=lambda c: -c[0]):
        m = me.copy()
        b2 = bmesh.new()
        b2.from_mesh(m)
        bmesh.ops.delete(b2, geom=[v for v in b2.verts if v.index not in comp], context="VERTS")
        b2.to_mesh(m)
        b2.free()
        out.append(m)
    bpy.data.meshes.remove(me)
    return out


def inflate(ob, d):
    """꼭짓점을 노멀 쪽으로 d 만큼 (옷을 살짝 두껍게: 밑의 살·바지와 겹쳐 깜빡이지 않게)."""
    me = ob.data
    for v in me.vertices:
        v.co = v.co + v.normal * d


def drape(ob, cover, lift=(0.007, 0.019)):
    """납작한 끈(상자)을 옷 겉면에 붙입니다: 길이 방향으로 잘게 나눈 뒤 꼭짓점마다 상자의 얇은 방향으로 내리쏘아
    옷 겉면 위(안쪽 면 lift[0], 겉쪽 면 lift[1])로 옮기고, 가장 가까운 옷 꼭짓점의 뼈 가중치를 받아 옷과 같이 움직이게 합니다."""
    from mathutils.kdtree import KDTree
    me = ob.data
    bm = bmesh.new()
    bm.from_mesh(me)
    e = min(bm.edges, key=lambda e: e.calc_length())
    ax = (e.verts[1].co - e.verts[0].co).normalized()          # 상자의 얇은 방향 (기울어진 상자도 맞게)
    long_edges = [e for e in bm.edges if e.calc_length() > 0.08]
    if long_edges:
        bmesh.ops.subdivide_edges(bm, edges=long_edges, cuts=5, use_grid_fill=True)
    bm.to_mesh(me)
    bm.free()
    bvh = BVHTree.FromObject(cover, depsgraph())
    center = sum((v.co for v in me.vertices), Vector()) / len(me.vertices)
    if bvh.find_nearest(center, 0.3)[1].dot(ax) < 0:
        ax = -ax                                                # 옷 바깥쪽을 보게
    cme = cover.data
    kd = KDTree(len(cme.vertices))
    for v in cme.vertices:
        kd.insert(v.co, v.index)
    kd.balance()
    names = {g.index: g.name for g in cover.vertex_groups}
    ob.vertex_groups.clear()
    for v in me.vertices:
        side = (v.co - center).dot(ax)
        up = lift[1] if side >= 0.0 else lift[0]
        o = v.co - ax * side                                    # 상자 가운데 면 위의 점
        h = bvh.find_nearest(o, 0.3)
        ray = bvh.ray_cast(o + ax * 0.25, -ax, 0.5)
        if ray[0] is not None and (ray[0] - h[0]).length < 0.06:
            h = ray
            v.co = h[0] + ax * (up / max(0.6, abs(h[1].dot(ax))))
        else:                                                   # 빗나가면 가장 가까운 점
            v.co = h[0] + h[1] * up
        _, idx, _ = kd.find(h[0])
        for g in cme.vertices[idx].groups:
            if g.weight > 0.0:
                vg = ob.vertex_groups.get(names[g.group]) or ob.vertex_groups.new(name=names[g.group])
                vg.add([v.index], g.weight, "REPLACE")


def bsdf(m):
    return next(n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED")


def base_color(m):
    return tuple(bsdf(m).inputs["Base Color"].default_value[:3])


def cloth_detail(m, strength=0.75):
    """단색 옷에 MakeHuman 옷의 AO 그림(주름·솔기)을 곱합니다 (방향 없는 음영)."""
    nt = m.node_tree
    ao = nt.nodes.get("aomapTexture")
    b = bsdf(m)
    if ao is None or ao.image is None or b.inputs["Base Color"].links:
        return
    mul = nt.nodes.new("ShaderNodeMix")
    mul.data_type = "RGBA"
    mul.blend_type = "MULTIPLY"
    mul.inputs["Factor"].default_value = strength
    mul.inputs["A"].default_value = b.inputs["Base Color"].default_value
    nt.links.new(ao.outputs["Color"], mul.inputs["B"])
    nt.links.new(mul.outputs["Result"], b.inputs["Base Color"])


# ---------------------------------------------------------------- 덧붙이는 소품 (제복 장식, 버클)

Z = Vector((0.0, 0.0, 1.0))


def smooth01(t):
    t = min(max(t, 0.0), 1.0)
    return t * t * (3.0 - 2.0 * t)


def flat_mat(name, color, rough=0.7):
    m = bpy.data.materials.get(name)
    if m is None:
        m = bpy.data.materials.new(name)
        if m.node_tree is None:
            m.use_nodes = True
    b = bsdf(m)
    b.inputs["Base Color"].default_value = (*color, 1.0)
    b.inputs["Roughness"].default_value = rough
    return m


def box_mesh(name, size, loc, mat, rot=None):
    """상자 (size = 로컬 x, y, z 길이). rot 의 열이 로컬 축."""
    bm = bmesh.new()
    bmesh.ops.create_cube(bm, size=1.0)
    R = rot or Matrix.Identity(3)
    loc = Vector(loc)
    for v in bm.verts:
        v.co = loc + R @ Vector((v.co.x * size[0], v.co.y * size[1], v.co.z * size[2]))
    me = bpy.data.meshes.new(name)
    bm.to_mesh(me)
    bm.free()
    me.materials.append(mat)
    return me


def weights_from(ob, cover, at=None, index=None):
    """cover 의 가장 가까운 꼭짓점의 뼈 가중치를 받습니다 (옷과 같이 움직이게).
    at 을 주면 그 한 점의 가중치를 모든 꼭짓점에 (단단한 소품), index 는 꼭짓점마다 cover 꼭짓점 번호."""
    from mathutils.kdtree import KDTree
    cme = cover.data
    kd = KDTree(len(cme.vertices))
    for v in cme.vertices:
        kd.insert(v.co, v.index)
    kd.balance()
    names = {g.index: g.name for g in cover.vertex_groups}
    ob.vertex_groups.clear()
    for v in ob.data.vertices:
        if index is not None:
            idx = index[v.index]
        else:
            idx = kd.find(at if at is not None else v.co)[1]
        for g in cme.vertices[idx].groups:
            if g.weight > 0.0:
                vg = ob.vertex_groups.get(names[g.group]) or ob.vertex_groups.new(name=names[g.group])
                vg.add([v.index], g.weight, "REPLACE")


def taper_hem(top, pants, z0):
    """윗옷을 바지에 넣어 입은 것처럼: 벨트(z0) 아래의 윗옷 자락을 밑단으로 갈수록 바지 겉면에 붙입니다."""
    bvh = BVHTree.FromObject(pants, depsgraph())
    vs = [v for v in top.data.vertices if v.co.z < z0 and abs(v.co.x) < 0.30]
    if not vs:
        return z0
    zmin = min(v.co.z for v in vs)
    for v in vs:
        hit = bvh.find_nearest(v.co, 0.15)
        if hit[0] is not None:
            v.co = v.co.lerp(hit[0] + hit[1] * 0.004, smooth01((z0 - v.co.z) / max(z0 - zmin, 1e-4)))
    return zmin


def build_belt(name, cover, z0, z1, mat, segs=32, lift=(0.003, 0.013)):
    """cover(윗옷) 겉면을 따라 두른 띠. 돌려주는 것: 메시, at(각도°) → (겉면 위 점, 바깥 방향, 접선).
    각도 0 = 앞(−Y), + = 캐릭터 왼쪽(+X)."""
    bvh = BVHTree.FromObject(cover, depsgraph())
    vs = [v.co for v in cover.data.vertices if z0 - 0.03 < v.co.z < z1 + 0.03]
    cx = (min(v.x for v in vs) + max(v.x for v in vs)) / 2.0
    cy = (min(v.y for v in vs) + max(v.y for v in vs)) / 2.0

    def direction(th):
        return Vector((math.sin(th), -math.cos(th), 0.0))

    rad = []
    for i in range(segs):
        d = direction(2.0 * math.pi * i / segs)
        r = 0.0
        for z in np.linspace(z0, z1, 4):
            hit = bvh.ray_cast(Vector((cx, cy, z)) + d * 0.6, -d, 0.6)
            if hit[0] is not None:
                r = max(r, 0.6 - hit[3])
        rad.append(r)
    rad = [max(rad[i], (rad[i - 1] + rad[(i + 1) % segs]) / 2.0) for i in range(segs)]
    bm = bmesh.new()
    prof = ((z0 - 0.004, lift[0]), (z0 + 0.004, lift[1]), (z1 - 0.004, lift[1]), (z1 + 0.004, lift[0]))
    rings = []
    for i in range(segs):
        d = direction(2.0 * math.pi * i / segs)
        rings.append([bm.verts.new(Vector((cx, cy, z)) + d * (rad[i] + l)) for z, l in prof])
    for i in range(segs):
        a, b = rings[i], rings[(i + 1) % segs]
        for j in range(3):
            bm.faces.new((a[j], b[j], b[j + 1], a[j + 1]))
    me = bpy.data.meshes.new(name)
    bm.to_mesh(me)
    bm.free()
    me.materials.append(mat)

    def at(deg):
        th = math.radians(deg)
        f = (th / (2.0 * math.pi) * segs) % segs
        i = int(f)
        r = rad[i] + (rad[(i + 1) % segs] - rad[i]) * (f - i)
        d = direction(th)
        return Vector((cx, cy, (z0 + z1) / 2.0)) + d * (r + lift[1]), d, Vector((math.cos(th), math.sin(th), 0.0))

    return me, at


def neck_loop(top):
    """윗옷 목둘레(가장 높은 열린 가장자리): [(자리, 꼭짓점 번호, 각도°)] 를 각도 순으로, 가운데. 각도 0 = 앞, + = 왼쪽."""
    bm = bmesh.new()
    bm.from_mesh(top.data)
    seen, loops = set(), []
    for e in bm.edges:
        if not e.is_boundary or e in seen:
            continue
        loop, cur, prev = [e.verts[0]], e.verts[1], e
        seen.add(e)
        while cur is not loop[0]:
            loop.append(cur)
            nxt = [x for x in cur.link_edges if x.is_boundary and x is not prev and x not in seen]
            if not nxt:
                break
            prev = nxt[0]
            seen.add(prev)
            cur = prev.other_vert(cur)
        loops.append(loop)
    neck = max(loops, key=lambda L: sum(v.co.z for v in L) / len(L))
    c = sum((v.co for v in neck), Vector()) / len(neck)
    pts = [(v.co.copy(), v.index, math.degrees(math.atan2(v.co.x - c.x, -(v.co.y - c.y)))) for v in neck]
    bm.free()
    pts.sort(key=lambda p: p[2])
    return pts, c


def build_collar(name, top, mat, gap=15.0):
    """목둘레를 따라 접어 내린 셔츠 깃 (앞은 gap° 만큼 벌어짐)."""
    pts, c = neck_loop(top)
    bvh = BVHTree.FromObject(top, depsgraph())
    bm = bmesh.new()
    rows, index = [], []
    for p, idx, ang in pts:
        if abs(ang) < gap:
            rows.append(None)
            continue
        d = Vector((p.x - c.x, p.y - c.y, 0.0)).normalized()
        f = smooth01(1.0 - (abs(ang) - gap) / 70.0)          # 앞쪽일수록 1: 깃 끝이 길고 넓음
        q = p + d * (0.016 + 0.014 * f) - Z * (0.030 + 0.034 * f)
        hit = bvh.find_nearest(q, 0.1)
        if hit[0] is not None:
            q = hit[0] + hit[1] * 0.008
        rows.append((bm.verts.new(p + Z * 0.012 + d * 0.005), bm.verts.new(q)))
        index += [idx, idx]
    n = len(rows)
    for i in range(n):
        a, b = rows[i], rows[(i + 1) % n]
        if a and b:
            bm.faces.new((a[0], a[1], b[1], b[0]))
    me = bpy.data.meshes.new(name)
    bm.to_mesh(me)
    bm.free()
    me.materials.append(mat)
    front = [p.z for p, _, ang in pts if abs(ang) < 35.0]
    return me, index, (min(front) if front else c.z)


def lift_fringe(hair, eyes):
    """앞머리를 눈썹 위로 올림 (알파를 버린 머리카락 카드가 얼굴을 덮어 위에서 보면 얼굴이 안 보임)."""
    ez = max(v.co.z for v in eyes.data.vertices)
    ey = max(v.co.y for v in eyes.data.vertices)
    lim = ez + 0.034
    n = 0
    for v in hair.data.vertices:
        k = smooth01((ey + 0.055 - v.co.y) / 0.035)        # 눈보다 5.5cm 뒤부터 서서히 (옆머리는 그대로)
        if k > 0.0 and v.co.z < lim:
            v.co.z += (lim + (v.co.z - lim) * 0.15 - v.co.z) * k
            n += 1
    return n


def guard_uniform(rig, by, add, info):
    """경비원 제복 장식: 넣어 입은 셔츠, 벨트·버클·무전기·주머니, 깃, 견장, 모자 표장."""
    b = rig.data.bones
    top, pants = by["top"], by["pants"]
    wz = b["root"].head_local.z + 0.025
    z0, z1 = wz - 0.024, wz + 0.024
    info["hem"] = taper_hem(top, pants, z0)
    info["belt"] = (z0, z1)
    shirt = info["top_color"]
    M = dict(belt=flat_mat("sd_belt", (0.009, 0.009, 0.010)), metal=flat_mat("sd_metal", (0.58, 0.58, 0.60), 0.4),
             gold=flat_mat("sd_gold", (0.83, 0.60, 0.15), 0.4), dark=flat_mat("sd_epaulette", (0.018, 0.019, 0.024)),
             radio=flat_mat("sd_radio", (0.030, 0.031, 0.034)), led=flat_mat("sd_led", (0.75, 0.16, 0.10)),
             collar=flat_mat("sd_collar", tuple(c * 0.92 for c in shirt)))
    me, at = build_belt("belt", top, z0, z1, M["belt"])
    weights_from(add("belt", me, "prop"), top)

    def stick(name, deg, size, mat, dz=0.0, out=0.0, side=0.0):
        """벨트 위 각도 deg 자리에 상자를 붙임 (size = 너비, 두께, 높이)."""
        p, d, t = at(deg)
        R = Matrix((t, -d, Z)).transposed()
        c = p + d * (size[1] / 2.0 - 0.003 + out) + Z * dz + t * side
        weights_from(add(name, box_mesh(name, size, c, mat, R), "prop"), top, at=p)

    stick("buckle", 0.0, (0.062, 0.012, 0.056), M["metal"])
    stick("buckle_in", 0.0, (0.034, 0.012, 0.030), M["belt"], out=0.003)
    stick("radio", 56.0, (0.054, 0.036, 0.110), M["radio"], dz=-0.012)
    stick("radio_ant", 56.0, (0.010, 0.010, 0.060), M["belt"], dz=0.070, out=0.020, side=0.016)
    stick("radio_led", 56.0, (0.016, 0.006, 0.014), M["led"], dz=0.022, out=0.034, side=-0.010)
    stick("pouch", -58.0, (0.074, 0.036, 0.078), M["radio"], dz=-0.008)
    stick("pouch_flap", -58.0, (0.078, 0.006, 0.030), M["belt"], dz=0.018, out=0.035)
    stick("pouch_back", 158.0, (0.085, 0.030, 0.064), M["radio"], dz=-0.004)

    me, index, info["neck_z"] = build_collar("collar", top, M["collar"])
    weights_from(add("collar", me, "prop"), top, index=index)

    c0, c1 = b["clavicle.L"].tail_local, b["shoulder01.L"].tail_local
    for s in (1.0, -1.0):
        x = s * (c0.x * 0.4 + c1.x * 0.6)
        ep = add("epaulette", box_mesh("epaulette", (0.105, 0.054, 0.012), (x, c0.y + 0.018, c0.z + 0.035), M["dark"]),
                 "prop")
        drape(ep, top, lift=(0.004, 0.014))
        btn = add("ep_button", box_mesh("ep_button", (0.016, 0.016, 0.008),
                                         (s * (c0.x + 0.012), c0.y + 0.018, c0.z + 0.045), M["metal"]), "prop")
        drape(btn, top, lift=(0.012, 0.019))

    crown = by["cap_crown"]
    ys = [v.co.y for v in crown.data.vertices]
    zs = [v.co.z for v in crown.data.vertices]
    xs = [v.co.x for v in crown.data.vertices]
    badge = add("cap_badge", box_mesh("cap_badge", (0.046, 0.014, 0.046),
                                      ((min(xs) + max(xs)) / 2.0, min(ys) + 0.004, (min(zs) + max(zs)) / 2.0 - 0.004),
                                      M["gold"], Matrix.Rotation(math.radians(45.0), 3, "Y")), "prop")
    assign_all(badge, "head")


def player_extras(rig, by, add, info):
    """도둑: 앞머리 올림, 배낭 끈 버클, 목둘레 높이(후드 끈 그림용)."""
    n = lift_fringe(by["hair"], by["eyes"])
    log("player: 앞머리 꼭짓점 %d개를 눈썹 위로 올림" % n)
    pts, c = neck_loop(by["top"])
    front = [p.z for p, _, ang in pts if abs(ang) < 35.0]
    info["neck_z"] = min(front) if front else c.z
    metal = flat_mat("sd_strap_buckle", (0.42, 0.43, 0.46), 0.4)
    zt = rig.data.bones["spine01"].head_local.z - 0.045
    done = set()
    for name, p in list(by.items()):
        if name.startswith("strap") and "top" not in name and p.name not in done:
            done.add(p.name)
            near = [v.co for v in p.data.vertices if abs(v.co.z - zt) < 0.035]
            if not near:
                continue
            c = sum(near, Vector()) / len(near)
            bk = add("strap_buckle", box_mesh("strap_buckle", (0.052, 0.012, 0.026), c, metal), "prop")
            drape(bk, by["top"], lift=(0.018, 0.028))


# ---------------------------------------------------------------- 손전등 자리

def lamp_rest(rig, radius):
    """쉼 자세에서 손전등 로컬(원점 = 쥔 자리, 앞 = −Y) → 리그 공간 행렬, 앞 방향."""
    b = rig.data.bones
    W = b["wrist.R"].head_local
    k0 = (b["finger3-1.R"].head_local - W).normalized()                 # 손등 축 (손목 → 손가락 뿌리)
    t0 = b["finger2-1.R"].head_local - b["finger5-1.R"].head_local       # 새끼 → 검지 (엄지 쪽)
    t0 = (t0 - k0 * t0.dot(k0)).normalized()
    palm = b["finger3-1.R"].matrix_local.to_3x3() @ Vector((0.0, 0.0, 1.0))   # 손가락이 굽는 쪽 (rx + 가 굽힘)
    n0 = k0.cross(t0).normalized()
    if n0.dot(palm) < 0:
        n0 = -n0
    grip = (b["wrist.R"].tail_local + b["finger3-1.R"].head_local) / 2.0 + n0 * (radius * 0.9 + 0.004)
    l0 = (t0 + k0 * 0.30).normalized()      # 손안에서 비스듬히: 팔을 늘어뜨리면 앞쪽 바닥(약 17° 아래)을 비춤
    y = -l0
    z = (-k0 - y * (-k0).dot(y)).normalized()
    x = y.cross(z)
    m = Matrix((x, y, z)).transposed().to_4x4()
    m.translation = grip
    return m, l0


# ---------------------------------------------------------------- 1) 메시

def stage_mesh(kind, tex):
    sc = scene()
    with bpy.data.libraries.load(CHAR_BLEND, link=False) as (src, dst):
        dst.collections = [kind]
    coll = dst.collections[0]
    sc.collection.children.link(coll)
    rig = next(o for o in coll.all_objects if o.type == "ARMATURE")
    bones = rig.data.bones
    for im in bpy.data.images:
        if (im.source == "FILE" and im.filepath and im.packed_file is None
                and not os.path.isfile(bpy.path.abspath(im.filepath))):
            sys.exit("텍스처가 없습니다: %s  (py tools/fetch_mpfb.py)" % im.filepath)
    src_objs = [o for o in coll.all_objects if o.type == "MESH"]
    tris = TRIS[kind]
    parts = []
    info = {}

    def add(name, me, part, target=None):
        ob = new_object("%s_%s" % (kind, name), me)
        if target:
            decimate_to(ob, target)
        tag_part(ob, part)
        parts.append(ob)
        return ob

    lamp_root = bpy.data.objects[rig["lamp"]]
    lamp_parts = [o for o in src_objs if o.parent is lamp_root]
    lamp_r = max(max(abs(v.co.x) for v in o.data.vertices) for o in lamp_parts if "body" in o.name)
    G, l0 = lamp_rest(rig, lamp_r)
    lens_rest = None
    shoe_y = []
    for o in src_objs:
        n = o.name[len(kind) + 1:]
        if o in lamp_parts:
            halve_rings(o.data)
            me = eval_mesh(o)
            me.transform(G @ lamp_root.matrix_world.inverted() @ o.matrix_world)
            p = add(n, me, "prop")
            assign_all(p, "wrist.R")
            if "lens" in n:
                c = sum((v.co for v in me.vertices), Vector()) / len(me.vertices)
                lens_rest = c + l0 * 0.003
        elif kind == "guard" and n.split(".")[0] in ("belt", "buckle", "pouch"):
            continue                    # 벨트 둘레는 guard_uniform 이 윗옷 겉면에 맞춰 새로 지음
        elif o.parent_type == "BONE":
            box = bool(o.modifiers)
            for md in list(o.modifiers):
                if md.type == "BEVEL":
                    md.segments = 2 if "backpack" in n else 1
                    if "strap" in n:
                        o.modifiers.remove(md)
            if not box and "hood" not in n:
                halve_rings(o.data)
            me = eval_mesh(o)
            me.transform(o.matrix_world)
            if "strap" in n:            # 남색 윗옷 위에서 보이게 배낭보다 밝은 회색
                me.materials[0] = flat_mat("sd_strap", (0.070, 0.073, 0.085), 0.8)
            p = add(n, me, "hood" if "hood" in n else "prop", tris.get("hood") if "hood" in n else None)
            assign_all(p, o.parent_bone)
            if "hood" in n:
                unwrap(p)
        elif n == "body":
            me = eval_mesh(o, keep=("MASK",))
            drop_materials(me, ("genitals", "nipple", "toenails"))
            head, rest = split_by_z(me, bones["neck01"].head_local.z - 0.10)
            add("head", head, "head", tris["head"])
            add("hands", rest, "hands", tris["hands"])
        elif "eyebrow" in n:
            continue
        elif n == "low-poly":
            add("eyes", eval_mesh(o, keep=()), "eyes", tris["eyes"])
        elif "shoes" in n:
            me = eval_mesh(o, keep=())
            shoe_y += [v.co.y for v in me.vertices]
            floor = min(v.co.z for v in me.vertices)
            add("shoes", me, "shoes", tris["shoes"])
        elif "suit" in n:
            me = eval_mesh(o, keep=())
            if kind == "guard":
                bsdf(me.materials[1]).inputs["Base Color"].default_value = (*GUARD_PANTS, 1.0)
            info["top_color"], info["pants_color"] = base_color(me.materials[0]), base_color(me.materials[1])
            for m in me.materials:
                cloth_detail(m)
            # 윗옷과 바지는 떨어진 조각: 조각째로 재질을 정함 (build_characters 는 높이로만 나눠 허리에서 색이 섞임)
            pieces = split_loose(me)
            for i, piece in enumerate(pieces):
                for poly in piece.polygons:
                    poly.material_index = 0 if i == 0 else 1
            inflate(add("top", pieces[0], "suit", tris["top"]), 0.004)
            for i, piece in enumerate(pieces[1:]):
                inflate(add("pants" if i == 0 else "pants%d" % i, piece, "pants", tris["pants"]), 0.002)
        else:
            add("hair", eval_mesh(o, keep=()), "hair", tris["hair"])

    # 옷·신발 밑의 살을 밀어 넣음
    by = {p.name[len(kind) + 1:]: p for p in parts}
    for body, cover, depth, reach in (("pants", "top", 0.012, 0.02), ("shoes", "pants", 0.010, 0.015),
                                      ("hands", "top", 0.022, 0.03), ("head", "top", 0.022, 0.03),
                                      ("hands", "pants", 0.02, 0.03), ("hands", "shoes", 0.015, 0.02)):
        n = tuck_under(by[body], by[cover], depth, reach)
        if n:
            log("%s: %s 꼭짓점 %d개를 %s 밑으로 밀어 넣음" % (kind, body, n, cover))
    for name, p in by.items():
        if "strap" in name:
            drape(p, by["top"])
            zs = [v.co.z for v in p.data.vertices]
            ys = [v.co.y for v in p.data.vertices]
            log("%s: %s 를 윗옷에 붙임 (꼭짓점 %d, z %.2f~%.2f, y %.2f~%.2f)" % (
                kind, name, len(zs), min(zs), max(zs), min(ys), max(ys)))
    for name, p in list(by.items()):
        by.setdefault(name.split(".")[0], p)          # 블렌더가 붙인 .001 을 뗀 이름으로도 찾게
    (guard_uniform if kind == "guard" else player_extras)(rig, by, add, info)
    # 합치기
    bpy.ops.object.select_all(action="DESELECT")
    for p in parts:
        p.select_set(True)
    bpy.context.view_layer.objects.active = parts[0]
    bpy.ops.object.join()
    ob = bpy.context.view_layer.objects.active
    ob.name = kind + "_model"
    me = ob.data
    me.name = kind + "_model"
    for vg in list(ob.vertex_groups):
        if vg.name not in bones:
            ob.vertex_groups.remove(vg)
    top = max(v.co.z for v in me.vertices)
    hb = bones["head"]
    meta = dict(floor=floor, heel_y=max(shoe_y), toe_y=min(shoe_y), height=top - floor,
                lamp_dir=list(l0), lamp_grip=list(G.translation), lens=list(lens_rest),
                head_top=[hb.tail_local.x, hb.tail_local.y, top])
    log("%s: 합친 메시 꼭짓점 %d, 삼각형 %d, 키 %.3f m (×%.3f = %.3f m)" %
        (kind, len(me.vertices), tri_count(me), top - floor, SCALE[kind], (top - floor) * SCALE[kind]))

    # 원본은 지움 (리그와 게임 메시만 남김. AO 를 구울 때 원본이 가리면 안 됨)
    for o in list(coll.all_objects):
        if o is not rig:
            bpy.data.objects.remove(o)
    for c in list(ob.users_collection):
        c.objects.unlink(ob)
    coll.objects.link(ob)
    hide = [o for o in sc.objects if o is not ob and o.type == "MESH"]
    for o in hide:
        o.hide_render = True
    atlas = bake_atlas(kind, ob, tex, rig, meta, info)
    for o in hide:
        o.hide_render = False
    finish_mesh(kind, ob, atlas)
    md = ob.modifiers.new("armature", "ARMATURE")
    md.object = rig
    rig["sd_meta"] = json.dumps(meta)
    rig["sd_model"] = ob.name
    log("%s: 게임 메시 꼭짓점 %d, 삼각형 %d" % (kind, len(me.vertices), tri_count(me)))
    return rig, ob


def part_of_loops(me):
    part = np.zeros(len(me.polygons), np.int32)
    me.attributes["part"].data.foreach_get("value", part)
    tot = np.zeros(len(me.polygons), np.int32)
    me.polygons.foreach_get("loop_total", tot)
    return part, np.repeat(part, tot)


def bake_atlas(kind, ob, tex, rig, meta, info):
    """아틀라스 UV 를 만들고 색·AO 를 구워 (tex, tex, 3) 선형 색을 돌려줍니다 (맨 아랫줄부터)."""
    sc = scene()
    me = ob.data
    bpy.ops.object.select_all(action="DESELECT")
    ob.select_set(True)
    bpy.context.view_layer.objects.active = ob
    src = me.uv_layers["UVMap"]
    at = me.uv_layers.new(name="atlas", do_init=True)
    me.uv_layers.active = at
    src.active_render = True
    part, lpart = part_of_loops(me)
    prop = PART_ID["prop"]
    for p, pid in zip(me.polygons, part):
        p.select = bool(pid != prop)
        p.hide = bool(pid == prop)
    sc.tool_settings.use_uv_select_sync = True
    bpy.ops.object.mode_set(mode="EDIT")
    bpy.ops.mesh.select_all(action="SELECT")
    bpy.ops.uv.select_all(action="SELECT")
    bpy.ops.uv.average_islands_scale()
    bpy.ops.object.mode_set(mode="OBJECT")
    me = ob.data
    at = me.uv_layers["atlas"]
    uv = np.zeros(len(me.loops) * 2, np.float32)
    at.data.foreach_get("uv", uv)
    uv = uv.reshape(-1, 2)
    for name, gain in UV_GAIN.items():
        uv[lpart == PART_ID[name]] *= math.sqrt(gain)
    at.data.foreach_set("uv", uv.ravel())
    bpy.ops.object.mode_set(mode="EDIT")
    bpy.ops.mesh.select_all(action="SELECT")
    bpy.ops.uv.select_all(action="SELECT")
    bpy.ops.uv.pack_islands(rotate=True, margin=3.0 / tex, shape_method="AABB")
    bpy.ops.mesh.reveal()
    bpy.ops.object.mode_set(mode="OBJECT")
    me = ob.data
    at = me.uv_layers["atlas"]
    uv = np.zeros(len(me.loops) * 2, np.float32)
    at.data.foreach_get("uv", uv)
    uv = uv.reshape(-1, 2)
    strip = STRIP / 1024.0
    uv[:, 0] = uv[:, 0] * (1.0 - 2.0 / tex) + 1.0 / tex
    uv[:, 1] = strip + uv[:, 1] * (1.0 - strip - 1.0 / tex)
    # 단색 소품: 재질마다 색 칸 하나
    mat_idx = np.zeros(len(me.polygons), np.int32)
    me.polygons.foreach_get("material_index", mat_idx)
    tot = np.zeros(len(me.polygons), np.int32)
    me.polygons.foreach_get("loop_total", tot)
    lmat = np.repeat(mat_idx, tot)
    swatches = []
    cell = SWATCH / 1024.0
    for mi in sorted(set(mat_idx[part == prop].tolist())):
        k = len(swatches)
        cx, cy = (k + 0.5) * cell * 1.5 + cell * 0.25, strip * 0.5
        sel = (lpart == prop) & (lmat == mi)
        uv[sel] = (cx, cy)
        swatches.append((cx, cy, base_color(me.materials[mi])))
    at.data.foreach_set("uv", uv.ravel())

    def bake(btype, samples):
        img = bpy.data.images.new("sd_bake_" + btype, tex, tex, alpha=True, float_buffer=True)
        img.colorspace_settings.name = "Non-Color"
        for m in me.materials:
            nt = m.node_tree
            node = nt.nodes.get("sd_bake") or nt.nodes.new("ShaderNodeTexImage")
            node.name = "sd_bake"
            node.image = img
            for n in nt.nodes:
                n.select = False
            node.select = True
            nt.nodes.active = node
        sc.render.engine = "CYCLES"
        sc.cycles.device = "CPU"
        sc.cycles.samples = samples
        sc.cycles.use_denoising = False
        sc.render.bake.margin = max(4, tex // 128)
        sc.render.bake.use_clear = True
        sc.render.bake.use_selected_to_active = False
        kw = dict(uv_layer="atlas", margin=max(4, tex // 128), use_clear=True, use_selected_to_active=False,
                  target="IMAGE_TEXTURES")
        if btype == "DIFFUSE":
            bpy.ops.object.bake(type="DIFFUSE", pass_filter={"COLOR"}, **kw)
        else:
            bpy.ops.object.bake(type=btype, **kw)
        px = np.empty(tex * tex * 4, np.float32)
        img.pixels.foreach_get(px)
        bpy.data.images.remove(img)
        return px.reshape(tex, tex, 4)

    if sc.world is None:
        sc.world = bpy.data.worlds.new("world")
    sc.world.light_settings.distance = AO_DIST
    col = bake("DIFFUSE", 4)
    ao = bake("AO", 96)
    cover = col[..., 3] > 0.5
    a = np.clip(ao[..., 0], 0.0, 1.0) ** 0.9

    # 쉼 자세 위치·노멀·부위 번호를 같은 UV 로 구워, 무늬를 3D 좌표로 그림
    saved = list(me.materials)
    tmp = bpy.data.materials.new("sd_data")
    if tmp.node_tree is None:
        tmp.use_nodes = True
    nt = tmp.node_tree
    nt.nodes.clear()
    n_out = nt.nodes.new("ShaderNodeOutputMaterial")
    n_em = nt.nodes.new("ShaderNodeEmission")
    n_geo = nt.nodes.new("ShaderNodeNewGeometry")
    n_at = nt.nodes.new("ShaderNodeAttribute")
    n_at.attribute_name = "part"
    n_vm = nt.nodes.new("ShaderNodeVectorMath")
    n_vm.operation = "MULTIPLY_ADD"
    nt.links.new(n_em.outputs["Emission"], n_out.inputs["Surface"])
    nt.links.new(n_vm.outputs["Vector"], n_em.inputs["Color"])
    for i in range(len(saved)):
        me.materials[i] = tmp
    maps = {}
    for key, sock, k, off in (("pos", n_geo.outputs["Position"], 0.25, 0.5), ("nrm", n_geo.outputs["Normal"], 0.5, 0.5),
                              ("part", n_at.outputs["Fac"], 1.0 / 16.0, 0.0)):
        for ln in list(n_vm.inputs[0].links):
            nt.links.remove(ln)
        nt.links.new(sock, n_vm.inputs[0])
        n_vm.inputs[1].default_value = (k, k, k)
        n_vm.inputs[2].default_value = (off, off, off)
        px = bake("EMIT", 1)
        maps[key] = (px[..., :3] - off) / k
        maps["valid"] = px[..., 3] > 0.5
    for i, m in enumerate(saved):
        me.materials[i] = m
    bpy.data.materials.remove(tmp)
    maps["part"] = np.where(maps["valid"], np.round(maps["part"][..., 0]), 0).astype(np.int32)
    ids, cnt = np.unique(maps["part"], return_counts=True)
    log("%s: 부위 그림 %s" % (kind, ", ".join("%d:%d" % (i, c) for i, c in zip(ids, cnt))))
    paint(kind, col, a, maps, rig, meta, info)
    # 눈알은 눈꺼풀에 가려 AO 가 까맣게 나오므로 밝게 둠
    uvp = np.zeros(len(me.loops) * 2, np.float32)
    me.uv_layers["atlas"].data.foreach_get("uv", uvp)
    uvp = uvp.reshape(-1, 2) * tex
    for p, pid in zip(me.polygons, part):
        if pid == PART_ID["eyes"]:
            q = uvp[p.loop_start:p.loop_start + p.loop_total]
            x0, y0 = np.floor(q.min(axis=0)).astype(int) - 1
            x1, y1 = np.ceil(q.max(axis=0)).astype(int) + 1
            a[y0:y1, x0:x1] = np.maximum(a[y0:y1, x0:x1], 0.85)
    rgb = col[..., :3] * (1.0 - AO_MIX + AO_MIX * a)[..., None] * GAIN[kind]
    # 빈 곳은 둘레 색으로 번지게 채움 (밉맵에서 검정이 새지 않게)
    rgb[~cover] = 0.0
    w = cover.astype(np.float32)
    for _ in range(48):
        if w.min() > 0:
            break
        acc = np.zeros_like(rgb)
        cnt = np.zeros_like(w)
        for dy, dx in ((0, 1), (0, -1), (1, 0), (-1, 0)):
            acc += np.roll(rgb * w[..., None], (dy, dx), (0, 1))
            cnt += np.roll(w, (dy, dx), (0, 1))
        fill = (w == 0) & (cnt > 0)
        rgb[fill] = acc[fill] / cnt[fill][:, None]
        w[fill] = 1.0
    rgb[w == 0] = rgb[cover].mean(axis=0)
    for cx, cy, c in swatches:
        x0, y0 = int(round((cx - cell * 0.75) * tex)), 0
        x1, y1 = int(round((cx + cell * 0.75) * tex)), int(round(strip * tex))
        rgb[y0:y1, x0:x1] = c
    log("%s: 아틀라스 %d×%d, 섬 덮은 넓이 %.0f%%, 색 칸 %d개" % (kind, tex, tex, cover.mean() * 100, len(swatches)))
    return rgb

def paint(kind, col, ao, maps, rig, meta, info):
    """구운 색(col)·AO(ao) 위에 무늬를 그립니다. 좌표는 쉼 자세의 리그 공간(m): −Y 가 앞, +X 가 캐릭터 왼쪽."""
    P, N, part = maps["pos"], maps["nrm"], maps["part"]
    x, y, z = P[..., 0], P[..., 1], P[..., 2]
    nx, ny = N[..., 0], N[..., 1]
    nz = N[..., 2]
    rgb = col[..., :3]
    b = rig.data.bones

    def put(mask, color, k=1.0):
        rgb[mask] = rgb[mask] * (1.0 - k) + np.asarray(color, np.float32) * k

    def mul(mask, f):
        rgb[mask] *= f

    def is_(name):
        return part == PART_ID[name]

    skin = is_("head")
    ao[skin] = SKIN_AO + (1.0 - SKIN_AO) * ao[skin]
    top, pants, shoes = is_("suit"), is_("pants"), is_("shoes")
    front = ny < -0.2
    shirt = np.asarray(info["top_color"], np.float32)

    if kind == "player":
        # 운동화 밑창 (회색), 후드 안감, 후드 끈, 밑단·소매 끝 (골지)
        put(shoes & (z < meta["floor"] + 0.026), (0.34, 0.35, 0.37))
        hc = b["neck01"].head_local
        hood = is_("hood")
        inside = ((x - hc.x) / 0.1265) ** 2 + ((y - hc.y - 0.062) / 0.0715) ** 2 < 0.60
        put(hood & inside & (nz > 0.35), (0.050, 0.056, 0.105))
        mul(hood & ~inside & (nz > 0.35), 1.5)
        zn = info["neck_z"]
        for s in (1.0, -1.0):
            dx = np.abs(x - s * 0.027)
            put(top & front & (dx < 0.0065) & (z < zn + 0.02) & (z > zn - 0.125), (0.55, 0.56, 0.60))
            put(top & front & (dx < 0.0095) & (z < zn - 0.110) & (z > zn - 0.135), (0.62, 0.63, 0.66))
        torso = top & (np.abs(x) < 0.19)
        if torso.any():
            zt = z[torso].min()
            mul(torso & (z < zt + 0.040), 1.9)
        for S, s in (("L", 1.0), ("R", -1.0)):
            w = b["wrist." + S].head_local
            e = b["lowerarm01." + S].head_local
            ax = np.asarray((w - e).normalized(), np.float32)
            t = (x - w.x) * ax[0] + (y - w.y) * ax[1] + (z - w.z) * ax[2]      # 손목에서 팔 축으로 잰 거리
            mul(top & (s * x > 0.25) & (t > -0.050), 1.9)
    else:
        z0, z1 = info["belt"]
        zn = info["neck_z"]
        zc = b["breast.L"].tail_local.z
        px = 0.105
        trousers = np.asarray(info["pants_color"], np.float32)
        # 넣어 입은 셔츠: 벨트 아래 자락은 바지 색
        put(top & (z < z0 + 0.006), trousers)
        # 넥타이 (목에서 배까지, 매듭은 넓게, 끝은 뾰족하게)
        tip = z1 + 0.115
        u = np.clip((zn - z) / max(zn - tip, 1e-4), 0.0, 1.0)
        half = np.where(u < 0.10, 0.030, 0.019 + 0.014 * u)
        half = np.minimum(half, (z - tip) * 0.9 + 0.004)
        put(top & front & (np.abs(x) < half) & (z < zn + 0.03) & (z > tip), (0.011, 0.012, 0.017))
        # 단추 줄 (넥타이 아래)
        mul(top & front & (np.abs(np.abs(x) - 0.017) < 0.003) & (z <= tip) & (z > z1), 0.72)
        for bz in (tip - 0.035, tip - 0.085):
            put(top & front & (x ** 2 + (z - bz) ** 2 < 0.0075 ** 2), (0.04, 0.04, 0.045))
        # 가슴 주머니 둘 (덮개 + 단추)
        for s in (1.0, -1.0):
            dx = np.abs(x - s * px)
            body = top & front & (dx < 0.050) & (z > zc - 0.095) & (z < zc + 0.022)
            mul(body, 0.90)
            mul(body & ((dx > 0.043) | (z < zc - 0.087)), 0.62)
            flap = top & front & (dx < 0.054) & (z > zc - 0.022 - 0.012 * (1.0 - dx / 0.054)) & (z < zc + 0.026)
            mul(flap, 0.72)
            put(top & front & (dx ** 2 + (z - zc + 0.012) ** 2 < 0.0075 ** 2), (0.50, 0.50, 0.52))
        # 왼가슴 금속 표장(방패 모양), 오른가슴 이름표
        bzc = zc + 0.078
        dx = np.abs(x - px)
        shield = (z < bzc + 0.030) & (z > bzc - 0.040) & (dx < 0.028 * np.clip((z - bzc + 0.040) / 0.035, 0.0, 1.0) ** 0.6)
        put(top & front & shield, (0.83, 0.60, 0.15))
        put(top & front & shield & (dx < 0.012) & (np.abs(z - bzc) < 0.012), (0.95, 0.80, 0.40))
        put(top & front & (np.abs(x + px) < 0.032) & (np.abs(z - (zc + 0.060)) < 0.0095), (0.62, 0.62, 0.64))
        # 소매 끝 접은 단
        if top.any():
            xm = np.abs(x[top]).max()
            mul(top & (np.abs(x) > xm - 0.034), 0.80)
        # 바지 옆줄
        stripe = (0.30, 0.31, 0.35)
        for s in (1.0, -1.0):
            leg = pants & (s * x > 0.02)
            if not leg.any():
                continue
            zl = z[leg]
            edges = np.arange(zl.min(), zl.max() + 0.03, 0.03)
            zs, yc = [], []
            for lo in edges:
                m = leg & (z >= lo) & (z < lo + 0.03)
                if m.sum() > 8:
                    zs.append(lo + 0.015)
                    yc.append((np.percentile(y[m], 2) + np.percentile(y[m], 98)) / 2.0)
            mid = np.interp(z, zs, yc)
            put(leg & (s * nx > 0.55) & (np.abs(y - mid) < 0.011), stripe)



def finish_mesh(kind, ob, rgb):
    """재질 하나로 바꾸고, 삼각형으로 나누고, 소품 모서리를 세우고, 머리카락을 양면으로."""
    me = ob.data
    tex = rgb.shape[0]
    img = bpy.data.images.new(kind + "_atlas", tex, tex, alpha=False)
    px = np.ones((tex, tex, 4), np.float32)
    px[..., :3] = to_srgb(rgb)
    img.pixels.foreach_set(px.ravel())
    img.pack()
    mat = bpy.data.materials.new(kind + "_model")
    if mat.node_tree is None:
        mat.use_nodes = True
    nt = mat.node_tree
    node = nt.nodes.new("ShaderNodeTexImage")
    node.image = img
    b = bsdf(mat)
    nt.links.new(node.outputs["Color"], b.inputs["Base Color"])
    b.inputs["Roughness"].default_value = 0.9
    me.materials.clear()
    me.materials.append(mat)
    me.uv_layers.remove(me.uv_layers["UVMap"])
    me.uv_layers["atlas"].active_render = True
    bm = bmesh.new()
    bm.from_mesh(me)
    part = bm.faces.layers.int["part"]
    for f in bm.faces:
        f.material_index = 0
    bmesh.ops.triangulate(bm, faces=bm.faces[:])
    hard = (PART_ID["prop"],)
    for e in bm.edges:
        fs = e.link_faces
        if len(fs) == 2 and fs[0][part] in hard and fs[1][part] in hard:
            e.smooth = e.calc_face_angle(0.0) < math.radians(38.0)
    # 머리카락 카드: 안쪽 면을 한 겹 더 (뒤집어서 2mm 안으로)
    hair = [f for f in bm.faces if f[part] == PART_ID["hair"]]
    if hair:
        bm.normal_update()
        dup = bmesh.ops.duplicate(bm, geom=hair)
        new_faces = [g for g in dup["geom"] if isinstance(g, bmesh.types.BMFace)]
        new_verts = [g for g in dup["geom"] if isinstance(g, bmesh.types.BMVert)]
        for v in new_verts:
            v.co -= v.normal * 0.002
        bmesh.ops.reverse_faces(bm, faces=new_faces)
    bm.to_mesh(me)
    bm.free()
    me.update()


# ---------------------------------------------------------------- 2) 동작 → 3) SDM

def find_model(kind):
    rig = bpy.data.objects.get(kind + "_rig")
    ob = bpy.data.objects.get(kind + "_model")
    if rig is None or ob is None or "sd_meta" not in rig:
        return None
    return rig, ob


def stage_export(kind, out_dir, only=None, verbose=True):
    rig, ob = find_model(kind)
    meta = json.loads(rig["sd_meta"])
    k = SCALE[kind]
    sk = anim.Skel(rig, kind, k, meta)
    me = ob.data
    nl = len(me.loops)
    lv = np.zeros(nl, np.int32)
    me.loops.foreach_get("vertex_index", lv)
    uv = np.zeros(nl * 2, np.float32)
    me.uv_layers[0].data.foreach_get("uv", uv)
    uv = uv.reshape(-1, 2)
    cn = np.zeros(nl * 3, np.float32)
    me.corner_normals.foreach_get("vector", cn)
    cn = cn.reshape(-1, 3)
    uq = np.round(np.clip(uv, 0.0, 1.0) * 65535.0).astype(np.int64)
    uq[:, 1] = 65535 - uq[:, 1]                       # v = 0 이 PNG 맨 윗줄
    key = np.column_stack([lv, uq, np.round(cn * 64.0).astype(np.int64)])
    _, first, inverse = np.unique(key, axis=0, return_index=True, return_inverse=True)
    inverse = inverse.reshape(-1)
    nv = len(first)
    if nv > 65535:
        sys.exit("%s: 꼭짓점 %d > 65535" % (kind, nv))
    ls = np.zeros(len(me.polygons), np.int32)
    me.polygons.foreach_get("loop_start", ls)
    tri = np.stack([inverse[ls], inverse[ls + 1], inverse[ls + 2]], axis=1).astype(np.uint16)
    ev_vert = lv[first]
    ev_uv = uq[first].astype(np.uint16)

    clips = [c for c in anim.CLIPS[kind] if not only or c["name"] in only]
    if verbose:
        log("%s 치수(모델 m): 키 %.2f, 엉덩이 %.2f, 다리 %.2f, 발목 %.2f, 엉덩이 너비 %.2f, 어깨 %.2f, 팔 %.2f" % (
            kind, sk.height, sk.hip_h, sk.leg_len, sk.ank_h, sk.hip_w, sk.sh_h, sk.arm_len))
    frames_p, frames_n, socks, table = [], [], [], []
    vl = bpy.context.view_layer
    co = np.zeros(len(me.vertices) * 3, np.float32)
    for c in clips:
        stats = dict(drop=0.0, wrist=0.0, miss=0.0, zmin=9.0)
        first_frame = len(frames_p)
        for i in range(c["n"]):
            P = anim.solve(sk, anim.clip_spec(sk, c, i))
            P.apply()
            vl.update()
            dg = bpy.context.evaluated_depsgraph_get()
            em = ob.evaluated_get(dg).data
            em.vertices.foreach_get("co", co)
            em.corner_normals.foreach_get("vector", cn.ravel())
            pos = co.reshape(-1, 3)[ev_vert].astype(np.float64)
            pos[:, 2] -= sk.floor
            pos *= k
            n = cn.reshape(-1, 3)[first].astype(np.float64)
            n /= np.maximum(np.linalg.norm(n, axis=1, keepdims=True), 1e-9)
            frames_p.append(pos)
            frames_n.append(n)
            lens, head = P.info["lens"], P.info["head"]
            socks.append([*lens[0], *lens[1], *head[0], *head[1]])
            stats["drop"] = max(stats["drop"], P.info["drop"])
            stats["wrist"] = max(stats["wrist"], P.info["wrist_bend"])
            stats["miss"] = max(stats["miss"], P.info["grip_miss"])
            stats["zmin"] = min(stats["zmin"], pos[:, 2].min())
        table.append((c, first_frame))
        if verbose:
            dur = c["n"] / c["fps"] if c["loop"] else (c["n"] - 1) / c["fps"]
            msg = "%s %-8s %2d키 %5.2ffps %.2fs  골반 내림 최대 %.3f m, 손목 꺾임 최대 %.0f°, 손 못 닿음 %.3f m, 최저 z %.3f" % (
                kind, c["name"], c["n"], c["fps"], dur, stats["drop"], stats["wrist"], stats["miss"], stats["zmin"])
            g = c.get("gait")
            if g:
                msg += "\n         보폭(두 걸음) %.3f m × %.3f 회/s = %.3f m/s, 디딤 비율 %.2f, 한 걸음 %.3f m" % (
                    g.stride, 1.0 / g.T, g.stride / g.T, g.beta, g.stride / 2)
            log(msg)
    P = anim.solve(sk, anim.stance(sk, kind))
    P.apply()
    vl.update()

    pos = np.stack(frames_p)
    nrm = np.stack(frames_n)
    pos_scale = float(np.abs(pos).max()) / 32767.0 * 1.0001
    rec = np.zeros((len(frames_p), nv), dtype=[("p", "<i2", 3), ("pp", "<i2"), ("n", "i1", 3), ("np", "i1")])
    rec["p"] = np.round(pos / pos_scale).astype(np.int16)
    rec["n"] = np.clip(np.round(nrm * 127.0), -127, 127).astype(np.int8)
    names = ("lens", "head")
    buf = bytearray()
    buf += sdm_info.HEADER.pack(b"SDM1", 1, nv, tri.size, len(frames_p), len(table), pos_scale, len(names), 0,
                                float(sk.height), 0.0)
    for c, f0 in table:
        buf += sdm_info.CLIP.pack(c["name"].encode("ascii"), f0, c["n"], c["fps"], c["loop"], b"\0\0\0", c["speed"])
    for n in names:
        buf += struct.pack("<16s", n.encode("ascii"))
    buf += ev_uv.astype("<u2").tobytes()
    buf += tri.astype("<u2").tobytes()
    buf += b"\0" * (-len(buf) % 4)
    buf += rec.tobytes()
    buf += np.asarray(socks, "<f4").tobytes()

    os.makedirs(out_dir, exist_ok=True)
    tmp = os.path.join(out_dir, "%s.sdm.tmp" % kind)
    with open(tmp, "wb") as f:
        f.write(buf)
    m = sdm_info.read_sdm(tmp)
    err, warn = sdm_info.check(m, kind if not only else None)
    for w in warn:
        log("경고:", w)
    if err:
        for e in err:
            log("오류:", e)
        sys.exit("%s: 검사 실패, %s 를 남겨 둡니다" % (kind, tmp))
    dst = os.path.join(out_dir, "%s.sdm" % kind)
    os.replace(tmp, dst)
    # 텍스처: models.blend 에 담긴 아틀라스를 그대로 PNG 로
    img = bpy.data.images[kind + "_atlas"]
    w, h = img.size
    px = np.empty(w * h * 4, np.float32)
    img.pixels.foreach_get(px)
    rgb = np.round(px.reshape(h, w, 4)[::-1, :, :3] * 255.0).astype(np.uint8)
    png = os.path.join(out_dir, "%s.png" % kind)
    write_png_rgb(png + ".tmp", rgb)
    os.replace(png + ".tmp", png)
    log("%s: %s (%.2f MB, 꼭짓점 %d, 삼각형 %d, 키프레임 %d), %s (%d×%d, %.0f KB)" % (
        kind, dst, len(buf) / 1048576.0, nv, tri.shape[0], len(frames_p), png, w, h, os.path.getsize(png) / 1024.0))


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser(prog="build_models.py")
    ap.add_argument("kinds", nargs="*", default=[])
    ap.add_argument("--mesh", action="store_true", help="characters.blend 에서 게임 메시와 아틀라스를 다시 만듦")
    ap.add_argument("--tex", type=int, default=1024, choices=(512, 1024))
    ap.add_argument("--out", default=OUT_DIR)
    ap.add_argument("--clips", default="", help="쉼표로 나눈 클립 이름만 (시험용: 규격 검사를 건너뜀)")
    ap.add_argument("--no-export", action="store_true")
    a = ap.parse_args(argv)
    kinds = a.kinds or ["player", "guard"]
    if a.mesh or not os.path.isfile(MODEL_BLEND):
        bpy.ops.wm.read_factory_settings(use_empty=True)
        for kind in ("player", "guard"):
            stage_mesh(kind, a.tex)
        bpy.context.preferences.filepaths.save_version = 0
        bpy.ops.wm.save_as_mainfile(filepath=MODEL_BLEND, compress=True)
        log("%s 저장 (%.1f MB)" % (MODEL_BLEND, os.path.getsize(MODEL_BLEND) / 1048576.0))
    else:
        bpy.ops.wm.open_mainfile(filepath=MODEL_BLEND)
    if a.no_export:
        return
    only = [c for c in a.clips.split(",") if c]
    for kind in kinds:
        if find_model(kind) is None:
            sys.exit("models.blend 에 %s 가 없습니다. --mesh 로 다시 만드세요" % kind)
        stage_export(kind, os.path.abspath(a.out), only)


if __name__ == "__main__":
    main()
