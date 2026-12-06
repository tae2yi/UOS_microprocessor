"""금고 화면 장면을 코드로 만들어 .blend 로 저장합니다 (interface-contract §3.1).

    blender -b --factory-startup -P art/blender/scripts/build_safe.py -- small
        → art/blender/safe_small.blend  (장면 safe_small_bg, safe_small_open, safe_dial_knob)
    blender -b --factory-startup -P art/blender/scripts/build_safe.py -- main
        → art/blender/safe_main.blend   (장면 safe_main_bg, safe_main_open)
    그다음 렌더 (장면 이름 = 그림 이름):
    py tools/render.py still art/blender/safe_small.blend safe_small_bg --samples 256
    py tools/render.py still art/blender/safe_small.blend safe_small_open --samples 256
    py tools/render.py still art/blender/safe_small.blend safe_dial_knob --samples 256
    py tools/render.py still art/blender/safe_main.blend safe_main_bg --samples 256
    py tools/render.py still art/blender/safe_main.blend safe_main_open --samples 256

모습 (12/06 다시 만듦): 밤의 작업실에서 손전등으로 비춘 오래된 금고. 초록 에나멜 칠이 벗겨져 밑칠과 쇠가 보이고,
황동은 변색되고 닳은 곳만 반짝입니다. 외부 텍스처 없이 재질은 모두 절차적(노드)입니다.

단위와 좌표:
- "배치 px" = 800×1280 화면 기준 좌표, 1 배치 px = 1mm. 다이얼 중심이 월드 원점이고 배치 px (400, 620).
- 닫힌 그림(safe_*_bg)은 화면보다 크게 **1200×1920** 으로 렌더합니다 (배치 px × 1.5). 그림 안에서 다이얼 중심은
  (600, 930), 손잡이 지름은 600px, 링 안쪽 반지름은 310.5px. 앱이 이 그림을 확대해 800×1280 창으로 봅니다.
- 금고 문은 xy 평면, 카메라 쪽(+z)을 봅니다. 화면 위쪽 = +y.
- 닫힌 그림 카메라는 약한 원근(거리 1.8m, 정면). 다이얼 링 안쪽 테(z = 문 표면 + 13.5mm)가 정확히 1 배치 px = 1mm 이고
  카메라 축이 문과 수직이라 다이얼 자리는 찌그러지지 않은 원입니다.

다이얼 손잡이(safe_dial_knob):
- 640×640 캔버스를 손잡이 원이 거의 꽉 채웁니다 (지름 630px, 가장자리 5px 여유). 앱은 이 그림을 배치 지름 400px 로 그립니다.
- 숫자 n 은 12시에서 **시계 방향 n×3.6°** 자리. 값 n 을 위쪽 고정 눈금에 맞추려면 그림을 **반시계 방향 n×3.6°** 돌립니다.
- 빛은 축 위에서 대칭으로 줍니다. 그림을 돌려도 하이라이트 방향이 어색하지 않게 하려는 것입니다.
배경(safe_small_bg, safe_main_bg):
- 손잡이는 그리지 않고, 손잡이 모양의 보이지 않는 물체가 그림자만 드리웁니다 (둥글어서 돌려도 그림자가 같음).
- 빛: 보는 사람 쪽(왼쪽 위)에서 오는 따뜻한 손전등(좁은 중심 + 넓은 주변), 오른쪽 아래의 희미한 찬 빛. 가장자리는 어둠.
열린 금고(safe_*_open, 800×1280):
- 문이 왼쪽 경첩으로 약 70° 열리고 안이 보입니다. 카메라는 원근이고 살짝 위에서 내려다봅니다 (닫힌 그림과 구도가 다름).
- 작은 금고 선반에는 청진기, 메인 금고 선반에는 노트와 밀랍 봉인 편지 봉투. 글씨는 없습니다.
"""

import math
import os
import sys

import bmesh
import bpy
from mathutils import Matrix, Vector

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(HERE, "..", "..", ".."))

PX = 0.001                      # 배치 1px (m)
SCREEN_W, SCREEN_H = 800, 1280  # 배치 좌표계 (화면)
BG_SCALE = 1.5                  # 닫힌 그림 해상도 = 배치 px × 1.5 → 1200×1920
DIAL_PX = (400, 620)            # 다이얼 중심 (배치 px, contract §3.1)
KNOB_R = 200 * PX               # 손잡이 반지름 (배치 지름 400px)
KNOB_CANVAS, KNOB_DRAWN = 640, 630
CAM_DIST = 1.8                  # 닫힌 그림 카메라 거리 (m): 약한 원근
LIP_Z = 0.0135                  # 다이얼 링 안쪽 테 높이 (문 표면 기준). 이 높이가 1px = 1mm 기준면
GRAIN = 1.1                     # 필름 그레인 세기 (8비트 값 기준 표준편차). render.py still 이 장면 속성 sd_grain 을 읽음
FONT = r"C:\Windows\Fonts\bahnschrift.ttf"     # 눈금 숫자 글꼴 (DIN 풍). 없으면 블렌더 기본 글꼴

VARIANTS = {
    # door: 문 사각형 (배치 px: 왼쪽, 위, 오른쪽, 아래), ring_*: 다이얼 링 반지름(px), door_z: 문 앞판 두께(m)
    # 열린 장면: depth 금고 안 깊이, door_back 문 뒤쪽 두께, shelf_y 선반 윗면(닫힌 화면 기준 px), latches 잠금 막대 수
    "small": dict(door=(96, 100, 704, 1180), ring_in=207, ring_out=238,
                  paint=(0.085, 0.150, 0.070), wear=0.06, door_z=0.030, heavy=False, border=22,
                  hinge_y=(330, 950), hinge_r=0.015,
                  depth=0.40, door_back=0.07, shelf_y=790, latches=3, item="stethoscope", cam_x=0.09, lens=42.0),
    "main": dict(door=(100, 90, 700, 1190), ring_in=207, ring_out=240,
                 paint=(0.022, 0.078, 0.046), wear=0.0, door_z=0.045, heavy=True, border=30,
                 hinge_y=(300, 960), hinge_r=0.021,
                 depth=0.46, door_back=0.12, shelf_y=730, latches=5, item="documents", cam_x=0.15, lens=50.0),
}
GAP = 6                 # 문과 둘레 테 사이 틈(px)
FRAME_W = 56            # 메인 금고 문 둘레 테두리 폭(px)
FRAME_Z = 0.020         # 메인 금고 테두리 높이
LIP_W, LIP_H = 14, 0.008   # 작은 금고 문 둘레 낮은 턱


def px_to_world(px, py):
    return ((px - DIAL_PX[0]) * PX, (DIAL_PX[1] - py) * PX)


# ---------------------------------------------------------------- 재질 노드 도우미

class NT:
    """노드 트리를 짧게 쓰기 위한 도우미. 값이 소켓이면 잇고, 아니면 기본값으로 넣습니다."""

    def __init__(self, name):
        self.mat = bpy.data.materials.new(name)
        self.mat.use_nodes = True
        self.t = self.mat.node_tree
        self.bsdf = self.t.nodes["Principled BSDF"]
        self.out = next(n for n in self.t.nodes if n.type == "OUTPUT_MATERIAL")
        self.P = self.new("ShaderNodeTexCoord").outputs["Object"]
        self.geo = self.new("ShaderNodeNewGeometry")
        self._edge = {}
        self._cav = {}

    def new(self, typ, props=None, ins=None):
        n = self.t.nodes.new(typ)
        for k, v in (props or {}).items():
            setattr(n, k, v)
        for k, v in (ins or {}).items():
            self.put(n.inputs[k], v)
        return n

    def put(self, sock, v):
        if isinstance(v, bpy.types.NodeSocket):
            self.t.links.new(v, sock)
        elif isinstance(v, tuple) and len(v) == 3 and sock.type == "RGBA":
            sock.default_value = v + (1.0,)
        else:
            sock.default_value = v

    def set(self, **kw):
        for k, v in kw.items():
            self.put(self.bsdf.inputs[k.replace("_", " ")], v)

    def m(self, op, a, b=None, c=None, clamp=False):
        ins = {0: a}
        if b is not None:
            ins[1] = b
        if c is not None:
            ins[2] = c
        return self.new("ShaderNodeMath", {"operation": op, "use_clamp": clamp}, ins).outputs[0]

    def add(self, a, b):
        return self.m("ADD", a, b)

    def mul(self, a, b):
        return self.m("MULTIPLY", a, b)

    def inv(self, a):
        return self.m("SUBTRACT", 1.0, a)

    def sat(self, a):
        return self.m("ADD", a, 0.0, clamp=True)

    def maxv(self, a, b):
        return self.m("MAXIMUM", a, b)

    def ss(self, v, lo, hi, a=0.0, b=1.0):
        return self.new("ShaderNodeMapRange", {"interpolation_type": "SMOOTHSTEP"},
                        {0: v, 1: lo, 2: hi, 3: a, 4: b}).outputs[0]

    def lin(self, v, lo, hi, a=0.0, b=1.0):
        return self.new("ShaderNodeMapRange", None, {0: v, 1: lo, 2: hi, 3: a, 4: b}).outputs[0]

    def mix(self, fac, a, b, blend="MIX"):
        return self.new("ShaderNodeMix", {"data_type": "RGBA", "blend_type": blend},
                        {0: fac, 6: a, 7: b}).outputs[2]

    def noise(self, scale, detail=4.0, rough=0.55, vec=None, offset=0.0):
        v = vec if vec is not None else self.P
        if offset:
            v = self.new("ShaderNodeVectorMath", {"operation": "ADD"}, {0: v, 1: (offset, offset * 0.7, offset * 1.3)}
                         ).outputs[0]
        return self.new("ShaderNodeTexNoise", None, {"Vector": v, "Scale": scale, "Detail": detail,
                                                     "Roughness": rough}).outputs[0]

    def mapped(self, rot_z=0.0, scale=(1.0, 1.0, 1.0), vec=None):
        return self.new("ShaderNodeMapping", None, {"Vector": vec if vec is not None else self.P,
                                                    "Rotation": (0.0, 0.0, rot_z), "Scale": scale}).outputs[0]

    def xyz(self, vec=None):
        return self.new("ShaderNodeSeparateXYZ", None, {0: vec if vec is not None else self.P}).outputs

    def edge(self, radius=0.006, point=True):
        """모서리 근처 1, 평평한 곳 0 (둥글린 법선과 실제 법선의 차이). point=False: 베벨 없는 큰 판(꼭짓점 값이 면 전체로 번짐)."""
        if radius not in self._edge:
            bev = self.new("ShaderNodeBevel", {"samples": 6}, {"Radius": radius}).outputs[0]
            dot = self.new("ShaderNodeVectorMath", {"operation": "DOT_PRODUCT"},
                           {0: bev, 1: self.geo.outputs["Normal"]}).outputs["Value"]
            # 둥글린 모서리(베벨 모디파이어)는 위 방법으로 안 잡히므로 볼록한 정도(pointiness)도 함께 봄
            e = self.ss(self.inv(dot), 0.004, 0.11)
            if point:
                e = self.maxv(e, self.ss(self.geo.outputs["Pointiness"], 0.515, 0.59))
            self._edge[radius] = e
        return self._edge[radius]

    def cavity(self, dist=0.02):
        """구석·틈 1, 트인 곳 0 (주변 가림)."""
        if dist not in self._cav:
            ao = self.new("ShaderNodeAmbientOcclusion", {"samples": 8}, {"Distance": dist}).outputs["AO"]
            self._cav[dist] = self.inv(ao)
        return self._cav[dist]

    def up(self):
        """위를 보는 면(먼지가 앉는 곳) 1."""
        return self.ss(self.xyz(self.geo.outputs["Normal"])[1], 0.35, 0.92)

    def radius(self):
        s = self.xyz()
        return self.m("SQRT", self.add(self.mul(s[0], s[0]), self.mul(s[1], s[1]))), self.m("ARCTAN2", s[1], s[0])

    def bump(self, height, strength=0.5, dist=0.0006):
        b = self.new("ShaderNodeBump", None, {"Strength": strength, "Distance": dist, "Height": height})
        self.put(self.bsdf.inputs["Normal"], b.outputs[0])


def scale3(c, k):
    return tuple(min(1.0, x * k) for x in c)


def mat_paint(name, color, wear=0.0, dial_r=None, dust=0.22, gloss=0.44, seed=0.0, edge_r=0.006, point=True):
    """오래된 에나멜 칠: 얼룩·흘러내린 자국, 모서리와 군데군데 벗겨져 밑칠(붉은 갈색)과 쇠가 보임, 긁힌 자국,
    기름 묻어 번들거리는 곳, 틈의 때와 녹, 위를 보는 면의 먼지."""
    n = NT(name)
    big = n.noise(3.2, 5.0, 0.6, offset=seed)
    med = n.noise(13.0, 6.0, 0.6, offset=seed + 3.1)
    fine = n.noise(260.0, 3.0, 0.5)
    col = n.mix(big, scale3(color, 0.70), scale3(color, 1.22))
    col = n.mix(n.mul(n.ss(med, 0.5, 0.85), 0.6), col, (color[0] * 1.4 + 0.008, color[1] * 1.1 + 0.004, color[2] * 0.7))
    # 위에서 아래로 흘러내린 자국
    streak = n.noise(1.0, 4.0, 0.6, vec=n.mapped(scale=(55.0, 2.2, 55.0)), offset=seed + 9.0)
    col = n.mix(n.mul(n.ss(streak, 0.56, 0.78), 0.45), col, scale3(color, 0.30))
    cav = n.cavity(0.022)
    edge = n.edge(edge_r, point)
    # 벗겨짐: 모서리는 많이, 평면은 드문드문
    chipn = n.noise(46.0, 9.0, 0.68, offset=seed + 17.0)
    patch = n.ss(n.noise(5.5, 3.0, 0.5, offset=seed + 23.0), 0.52, 0.80)
    w = n.add(n.add(chipn, n.mul(edge, 0.66)), n.mul(patch, 0.10 + wear * 2.2))
    thr = 0.75 - wear * 0.4
    primer = n.ss(w, thr, thr + 0.025)
    steel = n.ss(w, thr + 0.045, thr + 0.075)
    # 긁힌 자국: 가는 선 두 방향 + 다이얼 둘레의 둥근 자국
    scr = None
    for rot, sc, lo, sd in ((0.5, (520.0, 7.0, 7.0), 0.705, 31.0), (-1.1, (430.0, 5.0, 5.0), 0.715, 37.0),
                            (1.45, (700.0, 11.0, 11.0), 0.70, 43.0)):
        ln = n.noise(1.0, 2.0, 0.5, vec=n.mapped(rot, sc), offset=seed + sd)
        cl = n.ss(n.noise(7.0, 2.0, 0.5, offset=seed + sd + 1.0), 0.48, 0.70)
        s = n.mul(n.ss(ln, lo, lo + 0.03), cl)
        scr = s if scr is None else n.maxv(scr, s)
    grease_zone = n.ss(n.noise(4.0, 3.0, 0.5, offset=seed + 51.0), 0.42, 0.7)
    if dial_r:
        r, ang = n.radius()
        zone = n.mul(n.ss(r, dial_r, dial_r + 0.004), n.inv(n.ss(r, dial_r + 0.012, dial_r + 0.085)))
        arc = n.noise(1.0, 2.0, 0.5, vec=n.new("ShaderNodeCombineXYZ", None,
                                                 {0: n.mul(r, 950.0), 1: n.mul(ang, 2.2), 2: seed}).outputs[0])
        scr = n.maxv(scr, n.mul(n.ss(arc, 0.66, 0.69), zone))
        grease_zone = n.maxv(grease_zone, n.mul(zone, 0.9))
    primer = n.maxv(primer, n.mul(scr, 0.75))
    steel = n.maxv(steel, n.mul(n.ss(scr, 0.75, 1.0), 0.55))
    col = n.mix(primer, col, n.mix(med, (0.120, 0.055, 0.036), (0.180, 0.095, 0.066)))
    col = n.mix(steel, col, (0.30, 0.285, 0.26))
    # 녹: 벗겨진 쇠 일부와 틈
    rustn = n.noise(34.0, 6.0, 0.7, offset=seed + 61.0)
    rust = n.maxv(n.mul(steel, n.ss(rustn, 0.42, 0.62)),
                  n.mul(n.ss(n.mul(cav, n.add(rustn, 0.35)), 0.30, 0.55), 0.8))
    col = n.mix(rust, col, n.mix(fine, (0.085, 0.034, 0.013), (0.17, 0.075, 0.028)))
    # 틈의 때, 먼지
    grime = n.ss(n.mul(cav, n.add(med, 0.45)), 0.16, 0.50)
    col = n.mix(n.mul(grime, 0.82), col, (0.012, 0.010, 0.007))
    dustm = n.sat(n.add(n.mul(n.up(), n.lin(med, 0.2, 0.8, 0.55, 1.0)), n.mul(n.ss(cav, 0.25, 0.7), 0.35)))
    dustm = n.mul(dustm, dust)
    col = n.mix(dustm, col, (0.30, 0.27, 0.22))
    # 거칠기: 반광 에나멜, 기름 묻은 곳은 번들, 닦인 자국, 먼지·녹은 거침
    grease = n.mul(n.ss(n.noise(19.0, 5.0, 0.62, offset=seed + 71.0), 0.50, 0.66), grease_zone)
    rough = n.add(gloss, n.lin(med, 0.0, 1.0, -0.07, 0.12))
    rough = n.add(rough, n.mul(grease, -0.13))
    rough = n.add(rough, n.mul(n.ss(streak, 0.5, 0.8), 0.10))
    rough = n.add(rough, n.mul(primer, 0.30))
    rough = n.add(rough, n.mul(steel, -0.28))
    rough = n.add(rough, n.mul(rust, 0.45))
    rough = n.add(rough, n.mul(n.maxv(dustm, grime), 0.40))
    metal = n.mul(steel, n.inv(rust))
    n.set(Base_Color=col, Roughness=n.sat(rough), Metallic=n.sat(metal), Specular_IOR_Level=0.36)
    h = n.add(n.mul(fine, 0.10), n.mul(n.noise(60.0, 4.0, 0.6), 0.25))
    h = n.add(h, n.mul(n.maxv(primer, steel), -0.9))
    h = n.add(h, n.mul(n.mul(rust, rustn), 1.2))
    h = n.add(h, n.mul(n.noise(9.0, 2.0, 0.5, offset=seed + 5.0), 1.6))
    n.bump(h, 0.55, 0.0007)
    return n.mat


def mat_metal(name, bright, tarn, cav_col=(0.030, 0.026, 0.018), rough=0.24, tarnish=0.5, radial=False,
              rust=0.0, dust=0.3, seed=0.0, edge_r=0.004):
    """닳은 금속(황동·쇠): 변색 얼룩, 구석의 검은 때, 모서리와 튀어나온 곳은 닳아 반짝임, 잔 긁힘.
    radial=True 면 선반으로 깎은 둥근 결(이방성 반사)."""
    n = NT(name)
    big = n.noise(5.0, 4.0, 0.6, offset=seed)
    med = n.noise(34.0, 8.0, 0.70, offset=seed + 4.0)
    fine = n.noise(320.0, 3.0, 0.5)
    cav = n.cavity(0.016)
    edge = n.edge(edge_r)
    t = n.add(n.add(n.mul(med, 0.95), n.mul(big, 0.35)), n.add(n.mul(cav, 1.1), n.mul(edge, -0.75)))
    t = n.ss(t, 0.90 - tarnish, 1.50 - tarnish)
    col = n.mix(t, n.mix(fine, scale3(bright, 0.92), bright), n.mix(big, scale3(tarn, 0.7), tarn))
    cv = n.ss(n.mul(cav, n.add(med, 0.5)), 0.22, 0.60)
    col = n.mix(n.mul(cv, 0.92), col, cav_col)
    r_ = n.add(rough, n.mul(t, 0.26))
    r_ = n.add(r_, n.lin(fine, 0.0, 1.0, -0.04, 0.05))
    r_ = n.add(r_, n.mul(edge, -0.08))
    metal = n.inv(n.mul(cv, 0.75))
    if rust:
        rn = n.noise(38.0, 6.0, 0.7, offset=seed + 13.0)
        rm = n.mul(n.ss(n.add(n.mul(rn, 0.8), n.mul(cav, 0.9)), 1.06 - rust, 1.25 - rust), 0.95)
        col = n.mix(rm, col, n.mix(fine, (0.10, 0.036, 0.012), (0.22, 0.085, 0.028)))
        r_ = n.add(r_, n.mul(rm, 0.5))
        metal = n.mul(metal, n.inv(rm))
    dustm = n.mul(n.sat(n.add(n.mul(n.up(), 0.8), n.mul(cv, 0.3))), dust)
    col = n.mix(dustm, col, (0.30, 0.27, 0.22))
    r_ = n.add(r_, n.mul(dustm, 0.35))
    metal = n.mul(metal, n.inv(n.mul(dustm, 0.8)))
    n.set(Base_Color=col, Roughness=n.sat(r_), Metallic=n.sat(metal))
    # 잔 긁힘(닦은 자국) + 찍힌 자국
    scr = n.noise(1.0, 2.0, 0.5, vec=n.mapped(0.7, (900.0, 14.0, 14.0)), offset=seed + 21.0)
    h = n.add(n.mul(n.ss(scr, 0.62, 0.7), -0.5), n.mul(n.noise(75.0, 3.0, 0.5, offset=seed + 2.0), 0.5))
    if radial:
        r, _ = n.radius()
        rings = n.noise(1.0, 2.0, 0.6, vec=n.new("ShaderNodeCombineXYZ", None, {0: n.mul(r, 2600.0)}).outputs[0])
        h = n.add(h, n.mul(rings, 0.8))
        tan = n.new("ShaderNodeTangent", {"direction_type": "RADIAL", "axis": "Z"}).outputs[0]
        n.set(Anisotropic=0.55, Tangent=tan)
    n.bump(h, 0.35, 0.0003)
    return n.mat


def mat_enamel(name, brass):
    """다이얼 눈금 띠의 검은 에나멜: 반짝이고 잔 긁힘, 모서리는 닳아 황동이 비침."""
    n = NT(name)
    med = n.noise(26.0, 6.0, 0.6)
    edge = n.edge(0.003, point=False)
    wearm = n.ss(n.add(n.mul(edge, 0.9), n.mul(n.noise(60.0, 8.0, 0.7), 0.5)), 0.72, 0.80)
    col = n.mix(wearm, n.mix(med, (0.010, 0.010, 0.011), (0.022, 0.021, 0.020)), brass)
    r, ang = n.radius()
    arc = n.noise(1.0, 2.0, 0.5, vec=n.new("ShaderNodeCombineXYZ", None,
                                             {0: n.mul(r, 1500.0), 1: n.mul(ang, 3.0)}).outputs[0])
    hair = n.ss(arc, 0.62, 0.68)
    smudge = n.ss(n.noise(15.0, 5.0, 0.6, offset=7.0), 0.45, 0.7)
    rough = n.add(n.add(0.17, n.mul(smudge, 0.07)), n.mul(hair, 0.16))
    col = n.mix(n.mul(hair, 0.10), col, (0.20, 0.19, 0.17))
    n.set(Base_Color=col, Roughness=n.sat(rough), Metallic=wearm)
    n.bump(n.add(n.mul(hair, -0.4), n.mul(wearm, -0.8)), 0.3, 0.0003)
    return n.mat


def mat_fill(name, color, dirt=0.35):
    """새긴 눈금에 채운 칠: 군데군데 때가 끼고 닳음."""
    n = NT(name)
    d = n.ss(n.noise(40.0, 6.0, 0.65), 0.50, 0.78)
    col = n.mix(n.mul(d, dirt), n.mix(n.noise(90.0, 3.0), scale3(color, 0.85), color), scale3(color, 0.25))
    n.set(Base_Color=col, Roughness=0.55)
    return n.mat


def mat_simple(name, color, rough=0.5, metal=0.0, noise=None, bump=None, spec=0.5):
    n = NT(name)
    col = color
    r = rough
    if noise:
        f = n.noise(noise[0], 8.0, 0.6)
        col = n.mix(f, scale3(color, 1 - noise[1]), scale3(color, 1 + noise[1]))
        r = n.lin(f, 0.0, 1.0, rough - 0.08, rough + 0.08)
    n.set(Base_Color=col, Roughness=r, Metallic=metal, Specular_IOR_Level=spec)
    if bump:
        n.bump(n.noise(bump[0], 10.0, 0.6), bump[1], 0.0005)
    return n.mat


def mat_gilt(name):
    """문에 손으로 그은 금색 줄: 많이 닳아 군데군데만 남음 (나머지는 투명)."""
    n = NT(name)
    keep = n.mul(n.ss(n.noise(30.0, 8.0, 0.7), 0.40, 0.56), n.ss(n.noise(4.0, 3.0, 0.5, offset=3.0), 0.30, 0.55))
    n.set(Base_Color=(0.62, 0.43, 0.16), Roughness=0.42, Metallic=0.85)
    tr = n.new("ShaderNodeBsdfTransparent")
    ms = n.new("ShaderNodeMixShader", None, {0: n.mul(keep, 0.85), 1: tr.outputs[0], 2: n.bsdf.outputs[0]})
    n.t.links.new(ms.outputs[0], n.out.inputs["Surface"])
    return n.mat


BRASS, BRASS_TARN = (0.80, 0.50, 0.15), (0.21, 0.105, 0.032)
STEEL, STEEL_TARN = (0.58, 0.56, 0.52), (0.15, 0.135, 0.12)


def materials(v):
    c = v["paint"]
    dial_r = (v["ring_out"] + 16) * PX
    M = dict(
        paint=mat_paint("paint", c, wear=v["wear"], dial_r=dial_r),
        body=mat_paint("body", scale3(c, 0.80), wear=v["wear"] + 0.03, seed=40.0, dust=0.45),
        wall=mat_paint("wall", scale3(c, 0.80), wear=v["wear"], seed=40.0, dust=0.3, point=False),
        cast=mat_paint("cast", scale3(c, 0.90), wear=v["wear"] + 0.02, seed=80.0, edge_r=0.0025),
        gap=mat_simple("gap", (0.004, 0.004, 0.0035), rough=0.9, spec=0.05),
        brass=mat_metal("brass", BRASS, BRASS_TARN, rough=0.34, tarnish=0.60, radial=True),
        brass_knob=mat_metal("brass_knob", BRASS, BRASS_TARN, rough=0.30, tarnish=0.42, radial=True, seed=2.0,
                             dust=0.0),
        black=mat_metal("black", (0.10, 0.065, 0.028), (0.030, 0.020, 0.010), rough=0.5, tarnish=0.8, seed=7.0),
        brass_flat=mat_metal("brass_flat", BRASS, BRASS_TARN, rough=0.30, tarnish=0.62, seed=9.0),
        brass_dark=mat_metal("brass_dark", scale3(BRASS, 0.55), scale3(BRASS_TARN, 0.5), rough=0.42, tarnish=0.85,
                             seed=5.0),
        steel=mat_metal("steel", STEEL, STEEL_TARN, cav_col=(0.02, 0.016, 0.012), rough=0.27, tarnish=0.58,
                        rust=0.20, seed=11.0),
        iron=mat_metal("iron", (0.30, 0.29, 0.27), (0.060, 0.052, 0.045), cav_col=(0.015, 0.011, 0.008), rough=0.38,
                       tarnish=0.80, rust=0.32, seed=17.0),
        enamel=None,
        fill=mat_fill("fill", (0.80, 0.72, 0.52)),
        engrave=mat_simple("engrave", (0.006, 0.005, 0.004), rough=0.75, spec=0.05),
        recess=mat_simple("recess", (0.006, 0.006, 0.005), rough=0.9, spec=0.05),
        gilt=mat_gilt("gilt"),
        chrome=mat_metal("chrome", (0.74, 0.73, 0.71), (0.22, 0.21, 0.20), rough=0.14, tarnish=0.30, seed=3.0,
                         dust=0.1),
        interior=mat_paint("interior", (0.050, 0.056, 0.050), wear=0.11, seed=120.0, dust=0.35, gloss=0.5, point=False),
        rubber=mat_simple("rubber", (0.022, 0.021, 0.020), rough=0.42, noise=(60.0, 0.2)),
        leather=mat_simple("leather", (0.13, 0.052, 0.022), rough=0.5, noise=(22.0, 0.45), bump=(320.0, 0.35)),
        pages=mat_simple("pages", (0.66, 0.59, 0.45), rough=0.9, noise=(400.0, 0.08)),
        paper=mat_simple("paper", (0.66, 0.58, 0.44), rough=0.85, noise=(9.0, 0.14), bump=(500.0, 0.05)),
        paper_flap=mat_simple("paper_flap", (0.58, 0.50, 0.37), rough=0.85, noise=(9.0, 0.14)),
        wax=mat_simple("wax", (0.34, 0.020, 0.016), rough=0.30, noise=(25.0, 0.20)),
        wax_dark=mat_simple("wax_dark", (0.16, 0.008, 0.006), rough=0.4),
    )
    M["enamel"] = mat_enamel("enamel", BRASS + (1.0,))
    return M


# ---------------------------------------------------------------- 메시 도우미

def mesh_object(name, verts, faces, coll, mat=None, smooth=False, bevel=0.0, segs=3, face_mat=None):
    me = bpy.data.meshes.new(name)
    me.from_pydata(verts, [], faces)
    me.update()
    ob = bpy.data.objects.new(name, me)
    coll.objects.link(ob)
    for m in (mat if isinstance(mat, (list, tuple)) else [mat] if mat else []):
        me.materials.append(m)
    if face_mat:
        for p, i in zip(me.polygons, face_mat):
            p.material_index = i
    if smooth:
        for p in me.polygons:
            p.use_smooth = True
    if bevel > 0:
        md = ob.modifiers.new("bevel", "BEVEL")
        md.width = bevel
        md.segments = segs
        md.limit_method = "ANGLE"
        md.angle_limit = math.radians(32)
        md.harden_normals = True
        for p in me.polygons:
            p.use_smooth = True
    return ob


def prism(name, outline, z0, z1, coll, mat=None, bevel=0.0, segs=3):
    """2D 다각형(반시계)을 z0~z1 로 세운 기둥."""
    n = len(outline)
    verts = [(x, y, z0) for x, y in outline] + [(x, y, z1) for x, y in outline]
    faces = [list(range(n - 1, -1, -1)), list(range(n, 2 * n))]
    faces += [[i, (i + 1) % n, n + (i + 1) % n, n + i] for i in range(n)]
    return mesh_object(name, verts, faces, coll, mat, bevel=bevel, segs=segs)


def ring_prism(name, outer, inner, z0, z1, coll, mat=None, bevel=0.0, segs=3):
    """같은 점 수의 바깥·안쪽 윤곽(반시계) 사이 띠를 z0~z1 로 세움 (액자 모양)."""
    n = len(outer)
    verts = ([(x, y, z0) for x, y in outer] + [(x, y, z0) for x, y in inner]
             + [(x, y, z1) for x, y in outer] + [(x, y, z1) for x, y in inner])
    bo, bi, to, ti = 0, n, 2 * n, 3 * n
    faces = []
    for i in range(n):
        j = (i + 1) % n
        faces.append([to + i, to + j, ti + j, ti + i])      # 윗면
        faces.append([bo + j, bo + i, bi + i, bi + j])      # 아랫면
        faces.append([bo + i, bo + j, to + j, to + i])      # 바깥 옆
        faces.append([bi + j, bi + i, ti + i, ti + j])      # 안쪽 옆
    return mesh_object(name, verts, faces, coll, mat, bevel=bevel, segs=segs)


def lathe(name, prof, coll, mat, cx=0.0, cy=0.0, z=0.0, n=160, mat_of=None, mod=None, bevel=0.0, segs=3):
    """단면 prof [(반지름, 높이), ...] 를 z축으로 돌린 회전체. 바깥 아래에서 시작해 위로, 안쪽으로 가면 법선이 바깥.
    mat_of(i) = i 번째 단면 구간의 재질 번호, mod(i, 각도) = 반지름에 더할 값 (손잡이 톱니)."""
    verts, faces, fmat, start = [], [], [], []
    for i, (r, h) in enumerate(prof):
        start.append(len(verts))
        if r < 1e-7:
            verts.append((cx, cy, z + h))
        else:
            for j in range(n):
                a = 2 * math.pi * j / n
                rr = r + (mod(i, a) if mod else 0.0)
                verts.append((cx + rr * math.cos(a), cy + rr * math.sin(a), z + h))
    for i in range(len(prof) - 1):
        a0, b0 = start[i], start[i + 1]
        pa, pb = prof[i][0] < 1e-7, prof[i + 1][0] < 1e-7
        if pa and pb:
            continue
        for j in range(n):
            k = (j + 1) % n
            if pb:
                faces.append([a0 + j, a0 + k, b0])
            elif pa:
                faces.append([a0, b0 + k, b0 + j])
            else:
                faces.append([a0 + j, a0 + k, b0 + k, b0 + j])
            fmat.append(mat_of(i) if mat_of else 0)
    return mesh_object(name, verts, faces, coll, mat, smooth=True, bevel=bevel, segs=segs, face_mat=fmat)


def ccw(pts):
    """다각형을 반시계 방향으로 (윗면 법선이 +z)."""
    area = sum(pts[i][0] * pts[(i + 1) % len(pts)][1] - pts[(i + 1) % len(pts)][0] * pts[i][1]
               for i in range(len(pts)))
    return pts if area > 0 else pts[::-1]


def circle(r, n, cx=0.0, cy=0.0, wobble=None):
    pts = []
    for i in range(n):
        a = 2 * math.pi * i / n
        rr = r + (wobble(a) if wobble else 0.0)
        pts.append((cx + rr * math.cos(a), cy + rr * math.sin(a)))
    return pts


def hull(circles, n=40):
    """원 여러 개 (cx, cy, r) 를 감싸는 볼록 윤곽 (반시계)."""
    pts = sorted(set(p for cx, cy, r in circles for p in circle(r, n, cx, cy)))

    def half(seq):
        out = []
        for p in seq:
            while len(out) >= 2 and ((out[-1][0] - out[-2][0]) * (p[1] - out[-2][1])
                                     - (out[-1][1] - out[-2][1]) * (p[0] - out[-2][0])) <= 0:
                out.pop()
            out.append(p)
        return out[:-1]
    return half(pts) + half(pts[::-1])


def rect_px(l, t, r, b):
    (x0, y1), (x1, y0) = px_to_world(l, t), px_to_world(r, b)
    return [(x0, y0), (x1, y0), (x1, y1), (x0, y1)]


def rrect(x0, y0, x1, y1, rad, n=8):
    """모서리가 둥근 사각형 (반시계). 점 수는 항상 4(n+1)."""
    pts = []
    for cx, cy, a0 in ((x1 - rad, y0 + rad, -90), (x1 - rad, y1 - rad, 0), (x0 + rad, y1 - rad, 90),
                       (x0 + rad, y0 + rad, 180)):
        for i in range(n + 1):
            a = math.radians(a0 + 90.0 * i / n)
            pts.append((cx + rad * math.cos(a), cy + rad * math.sin(a)))
    return pts


_font = []


def font():
    if not _font:
        f = None
        if os.path.isfile(FONT):
            try:
                f = bpy.data.fonts.load(FONT)
            except RuntimeError:
                f = None
        _font.append(f)
    return _font[0]


def text(name, body, size, coll, mat, x, y, z, rot):
    cu = bpy.data.curves.new(name, "FONT")
    cu.body = body
    cu.size = size
    cu.align_x = "CENTER"
    cu.align_y = "CENTER"
    cu.extrude = 0.00015
    if font():
        cu.font = font()
    ob = bpy.data.objects.new(name, cu)
    ob.location = (x, y, z)
    ob.rotation_euler = (0, 0, rot)
    cu.materials.append(mat)
    coll.objects.link(ob)
    return ob


def box(name, x0, y0, z0, x1, y1, z1, coll, mat=None, bevel=0.0, segs=3):
    return prism(name, [(x0, y0), (x1, y0), (x1, y1), (x0, y1)], z0, z1, coll, mat, bevel=bevel, segs=segs)


def rivet(name, cx, cy, z, r, coll, mat):
    """둥근 머리 리벳: 구의 윗부분 + 낮은 목."""
    prof = [(r * 1.02, 0.0), (r * 1.0, r * 0.12)]
    for k in range(1, 7):
        a = math.radians(15 * k)
        prof.append((r * math.cos(a), r * 0.12 + r * 0.62 * math.sin(a)))
    prof.append((0.0, r * 0.74))
    return lathe(name, prof, coll, mat, cx, cy, z, n=28)


def screw(name, cx, cy, z, r, coll, mat, slot_mat, ang=0.0):
    """일자 홈 나사: 낮은 둥근 머리 + 어두운 홈."""
    prof = [(r, 0.0), (r, r * 0.18), (r * 0.86, r * 0.36), (r * 0.5, r * 0.46), (0.0, r * 0.5)]
    lathe(name, prof, coll, mat, cx, cy, z, n=24)
    bar(name + "_slot", cx, cy, ang, -r * 0.88, r * 0.88, r * 0.24, z + r * 0.30, z + r * 0.52, coll, slot_mat)


def hex_bolt(name, cx, cy, z, r, coll, mat, ang=0.0):
    """육각 볼트 + 와셔."""
    lathe(name + "_washer", [(r * 1.5, 0.0), (r * 1.5, r * 0.16), (r * 1.3, r * 0.22), (0.0, r * 0.22)], coll, mat,
          cx, cy, z, n=32)
    pts = [(cx + r * 1.12 * math.cos(ang + math.pi / 3 * k), cy + r * 1.12 * math.sin(ang + math.pi / 3 * k))
           for k in range(6)]
    prism(name, pts, z + r * 0.2, z + r * 0.85, coll, mat, bevel=r * 0.16, segs=3)


def cyl_y(name, r, h, loc, coll, mat, bevel=0.0, n=48):
    """세로(y축) 원기둥, 가운데가 loc. 메시 좌표에 직접 넣어 물체 원점은 월드 원점."""
    x, y, z = loc
    prof_n = n
    verts = []
    for yy in (y - h / 2, y + h / 2):
        verts += [(x + r * math.cos(2 * math.pi * i / prof_n), yy, z + r * math.sin(2 * math.pi * i / prof_n))
                  for i in range(prof_n)]
    faces = [list(range(prof_n)), list(range(2 * prof_n - 1, prof_n - 1, -1))]
    faces += [[(i + 1) % prof_n, i, prof_n + i, prof_n + (i + 1) % prof_n] for i in range(prof_n)]
    return mesh_object(name, verts, faces, coll, mat, bevel=bevel)


def bar(name, cx, cy, a, r0, r1, w, z0, z1, coll, mat, bevel=0.0):
    """(cx, cy) 에서 각도 a 방향으로 r0~r1 까지 뻗은 폭 w 막대."""
    ux, uy = math.cos(a), math.sin(a)
    vx, vy = -uy * w / 2, ux * w / 2
    pts = [(cx + ux * r0 - vx, cy + uy * r0 - vy), (cx + ux * r1 - vx, cy + uy * r1 - vy),
           (cx + ux * r1 + vx, cy + uy * r1 + vy), (cx + ux * r0 + vx, cy + uy * r0 + vy)]
    return prism(name, ccw(pts), z0, z1, coll, mat, bevel=bevel)


def rod(name, p0, p1, r0, r1, coll, mat, n=24, bevel=0.0):
    """두 점을 잇는 둥근 막대 (끝 반지름 r0 → r1)."""
    p0, p1 = Vector(p0), Vector(p1)
    ax = (p1 - p0).normalized()
    side = ax.cross(Vector((0, 0, 1)))
    if side.length < 1e-6:
        side = Vector((1, 0, 0))
    side.normalize()
    up = side.cross(ax)
    verts = []
    for p, r in ((p0, r0), (p1, r1)):
        verts += [tuple(p + side * (r * math.cos(2 * math.pi * i / n)) + up * (r * math.sin(2 * math.pi * i / n)))
                  for i in range(n)]
    faces = [list(range(n - 1, -1, -1)), list(range(n, 2 * n))]
    faces += [[i, (i + 1) % n, n + (i + 1) % n, n + i] for i in range(n)]
    ob = mesh_object(name, verts, faces, coll, mat, smooth=True, bevel=bevel)
    bm = bmesh.new()
    bm.from_mesh(ob.data)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(ob.data)
    bm.free()
    return ob


def torus(name, R, r, coll, mat, cx=0.0, cy=0.0, z=0.0, n=128, m=20):
    verts, faces = [], []
    for i in range(n):
        a = 2 * math.pi * i / n
        for j in range(m):
            b = 2 * math.pi * j / m
            rr = R + r * math.cos(b)
            verts.append((cx + rr * math.cos(a), cy + rr * math.sin(a), z + r * math.sin(b)))
    for i in range(n):
        for j in range(m):
            i2, j2 = (i + 1) % n, (j + 1) % m
            faces.append([i * m + j, i2 * m + j, i2 * m + j2, i * m + j2])
    return mesh_object(name, verts, faces, coll, mat, smooth=True)


def sphere(name, r, loc, coll, mat, scale=(1.0, 1.0, 1.0)):
    me = bpy.data.meshes.new(name)
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=32, v_segments=16, radius=r)
    bm.to_mesh(me)
    bm.free()
    for p in me.polygons:
        p.use_smooth = True
    me.materials.append(mat)
    ob = bpy.data.objects.new(name, me)
    ob.location, ob.scale = loc, scale
    coll.objects.link(ob)
    return ob


def tube(name, pts, r, coll, mat, res=4):
    """점들을 부드럽게 잇는 관 (베지어 곡선 + 두께)."""
    cu = bpy.data.curves.new(name, "CURVE")
    cu.dimensions = "3D"
    cu.bevel_depth = r
    cu.bevel_resolution = res
    cu.use_fill_caps = True
    cu.resolution_u = 16
    sp = cu.splines.new("BEZIER")
    sp.bezier_points.add(len(pts) - 1)
    for bp, p in zip(sp.bezier_points, pts):
        bp.co = p
        bp.handle_left_type = bp.handle_right_type = "AUTO"
    cu.materials.append(mat)
    ob = bpy.data.objects.new(name, cu)
    coll.objects.link(ob)
    return ob


# ---------------------------------------------------------------- 다이얼 손잡이 (돌아가는 부분)

# 숫자판 단면 (mm): 황동 테 → 비스듬한 눈금 띠(검은 에나멜) → 숫자 띠(평평) → 황동 단
DIAL_PROF = [(200.0, 0.0), (200.0, 3.5), (197.5, 6.0), (160.0, 13.0), (117.0, 13.0), (115.0, 15.5), (107.0, 15.5),
             (105.0, 13.5), (99.0, 13.5)]
DIAL_MAT = [0, 0, 1, 1, 0, 0, 0, 0]
# 손잡이 단면 (mm): 받침 → 톱니 낸 비스듬한 옆면 → 어깨 → 윗면의 둥근 홈 → 살짝 볼록한 가운데
GRIP_PROF = [(100.0, 13.0), (100.0, 19.0), (98.0, 21.5), (96.0, 23.0), (71.0, 43.0), (68.0, 46.5), (62.0, 48.5),
             (56.0, 48.5), (54.5, 47.0), (51.0, 47.0), (49.5, 48.5), (25.0, 50.0), (0.0, 50.4)]
GRIP_TEETH, GRIP_DEPTH = 72, 2.6
KNOB_TOP = 0.0504
KNOB_NEAR, KNOB_FAR = 0.72, 0.8       # 손잡이 그림의 둥근 빛 세기 (가까운 고리, 먼 고리)


def dial_z(r_mm):
    """숫자판 윗면 높이(mm): 눈금·숫자를 얹을 자리."""
    for (r0, z0), (r1, z1) in zip(DIAL_PROF[2:], DIAL_PROF[3:]):
        if r1 <= r_mm <= r0:
            return z0 + (z1 - z0) * (r0 - r_mm) / max(1e-9, r0 - r1)
    return 13.0


def build_knob(coll, M, z_base):
    """숫자판 + 손잡이. 반지름 KNOB_R. z_base 는 놓일 높이."""
    mm = 0.001
    lathe("dial_face", [(r * mm, z * mm) for r, z in DIAL_PROF], coll, [M["brass_knob"], M["enamel"]], z=z_base, n=256,
          mat_of=lambda i: DIAL_MAT[i], bevel=0.0007, segs=3)
    # 눈금 100개: 10마다 길고 굵게, 5마다 중간. 비스듬한 띠 위에 얹음
    verts, faces = [], []
    for k in range(100):
        a = math.radians(k * 3.6)
        ln = 31.0 if k % 10 == 0 else (22.0 if k % 5 == 0 else 13.0)
        wd = 3.6 if k % 10 == 0 else (2.7 if k % 5 == 0 else 2.2)
        r1 = 194.5
        r0 = r1 - ln
        ux, uy = math.sin(a), math.cos(a)           # 바깥쪽
        vx, vy = math.cos(a), -math.sin(a)          # 옆쪽
        hw = wd / 2
        b = len(verts)
        for r, s in ((r0, -1), (r0, 1), (r1, 1), (r1, -1)):
            verts.append(((ux * r + s * vx * hw) * mm, (uy * r + s * vy * hw) * mm, z_base + (dial_z(r) + 0.12) * mm))
        faces.append([b, b + 3, b + 2, b + 1])
    mesh_object("ticks", verts, faces, coll, M["fill"])
    # 숫자 0~90: 윗부분이 바깥을 향하게
    for k in range(0, 100, 10):
        a = math.radians(k * 3.6)
        r = 138.0 * mm
        text("num_%02d" % k, str(k), 0.0335, coll, M["fill"],
             math.sin(a) * r, math.cos(a) * r, z_base + 13.05 * mm, -a)
    # 손잡이: 비스듬한 옆면에 톱니
    flank = (3, 4)

    def teeth(i, a):
        if i not in flank:
            return 0.0
        return -GRIP_DEPTH * mm * (0.5 - 0.5 * math.cos(GRIP_TEETH * a)) ** 0.8

    lathe("grip", [(r * mm, z * mm) for r, z in GRIP_PROF], coll, M["brass_knob"], z=z_base, n=GRIP_TEETH * 12,
          mod=teeth, bevel=0.0008, segs=3)


# ---------------------------------------------------------------- 문 앞면

def bezel(coll, v, M):
    """다이얼 자리: 받침 테(나사 8개) → 볼록한 바깥 벽 → 윗면 → 안쪽 빗면 → 깎아 낸 안쪽 턱 → 우묵한 바닥."""
    z = v["door_z"]
    ri, ro = v["ring_in"], v["ring_out"]
    prof = [(ro + 16, 0.0), (ro + 16, 2.6), (ro + 3, 3.2), (ro + 1.5, 5.0), (ro, 9.0), (ro - 2.5, 13.5),
            (ro - 5, 18.5), (ro - 9, 22.0), (ri + 18, 22.0), (ri + 5, LIP_Z * 1000), (ri, LIP_Z * 1000),
            (ri, 1.0), (60.0, 1.0), (58.0, 4.0), (24.0, 4.0), (22.0, 9.0), (0.0, 9.0)]
    lathe("ring", [(r * PX, h * 0.001) for r, h in prof], coll, [M["brass"], M["iron"]], z=z, n=256,
          mat_of=lambda i: 1 if i >= 11 else 0, bevel=0.0009, segs=3)
    for k in range(8):
        a = math.radians(22.5 + 45 * k)
        r = (ro + 9.5) * PX
        screw("ring_screw", r * math.cos(a), r * math.sin(a), z + 0.0028, 0.0042, coll, M["brass_flat"],
              M["recess"], ang=a * 2.3 + k)
    # 위쪽 고정 눈금: 안쪽 빗면에 새긴 긴 삼각형 + 윗면의 가는 선 (검은 칠)
    def zt(r):
        if r <= ri + 5:
            return LIP_Z * 1000
        if r >= ri + 18:
            return 22.0
        return LIP_Z * 1000 + (22.0 - LIP_Z * 1000) * (r - ri - 5) / 13.0
    verts = [(0.0, r * PX, z + (zt(r) + 0.15) * 0.001) for r in (ri + 1.0,)]
    verts += [(s * 10.5 * PX, (ri + 18) * PX, z + 0.02215) for s in (-1, 1)]
    verts += [(s * 2.0 * PX, r * PX, z + 0.02215) for r in (ri + 18, ro - 10) for s in (-1, 1)]
    faces = [[0, 2, 1], [3, 4, 6, 5]]
    mesh_object("index_mark", verts, faces, coll, M["engrave"])


def nameplate(coll, v, M):
    """글씨 없는 황동 이름판: 돋운 테두리, 어둡게 변색된 바탕, 마름모 장식, 일자 나사."""
    z = v["door_z"]
    if v["heavy"]:
        (x0, y1), (x1, y0) = px_to_world(288, 192), px_to_world(512, 258)
        outer = rrect(x0, y0, x1, y1, 0.007)
        prism("plate", outer, z, z + 0.0032, coll, M["brass_flat"], bevel=0.001)
        ring_prism("plate_rim", rrect(x0 + 0.004, y0 + 0.004, x1 - 0.004, y1 - 0.004, 0.005),
                   rrect(x0 + 0.0085, y0 + 0.0085, x1 - 0.0085, y1 - 0.0085, 0.003), z + 0.003, z + 0.0046, coll,
                   M["brass_flat"], bevel=0.0005)
        prism("plate_field", rrect(x0 + 0.0085, y0 + 0.0085, x1 - 0.0085, y1 - 0.0085, 0.003), z + 0.003,
              z + 0.0034, coll, M["black"])
        cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
        prism("plate_gem", [(cx - 0.030, cy), (cx, cy - 0.013), (cx + 0.030, cy), (cx, cy + 0.013)], z + 0.0034,
              z + 0.0052, coll, M["brass_flat"], bevel=0.0009)
        for s in (-1, 1):
            box("plate_rule", cx + s * 0.040 - 0.004 * 0 + (0.0 if s > 0 else -0.045), cy - 0.0014,
                z + 0.0034, cx + s * 0.040 + (0.045 if s > 0 else 0.0), cy + 0.0014, z + 0.0046, coll,
                M["brass_flat"], bevel=0.0004)
        for sx in (x0 + 0.0, x1 - 0.0):
            pass
        for sx, sy, k in ((x0 + 0.016, cy, 0), (x1 - 0.016, cy, 1)):
            screw("plate_screw", sx, sy, z + 0.0034, 0.0042, coll, M["steel"], M["recess"], ang=0.6 + k * 1.3)
    else:
        cx, cy = px_to_world(400, 232)
        a, b = 0.078, 0.034
        oval = [(cx + a * math.cos(t), cy + b * math.sin(t)) for t in (2 * math.pi * i / 72 for i in range(72))]
        mid = [(cx + (a - 0.005) * math.cos(t), cy + (b - 0.005) * math.sin(t))
               for t in (2 * math.pi * i / 72 for i in range(72))]
        inner = [(cx + (a - 0.010) * math.cos(t), cy + (b - 0.010) * math.sin(t))
                 for t in (2 * math.pi * i / 72 for i in range(72))]
        prism("plate", oval, z, z + 0.003, coll, M["brass_flat"], bevel=0.001)
        ring_prism("plate_rim", mid, inner, z + 0.0028, z + 0.0044, coll, M["brass_flat"], bevel=0.0005)
        prism("plate_field", inner, z + 0.0028, z + 0.0032, coll, M["black"])
        prism("plate_gem", [(cx - 0.022, cy), (cx, cy - 0.010), (cx + 0.022, cy), (cx, cy + 0.010)], z + 0.0032,
              z + 0.0048, coll, M["brass_flat"], bevel=0.0008)
        for s, k in ((-1, 0), (1, 1)):
            screw("plate_screw", cx + s * 0.048, cy, z + 0.0032, 0.0036, coll, M["steel"], M["recess"],
                  ang=1.1 + k * 0.9)


def escutcheon(coll, v, M, px, py):
    """열쇠 구멍 덮개: 물방울 모양 황동 판, 열쇠 구멍, 옆으로 젖혀 둔 덮개, 고정 나사."""
    z = v["door_z"]
    cx, cy = px_to_world(px, py)
    prism("esc_plate", hull([(cx, cy + 0.027, 0.011), (cx, cy, 0.019), (cx, cy - 0.030, 0.011)]), z, z + 0.003,
          coll, M["brass_flat"], bevel=0.001)
    prism("esc_hole", circle(0.0058, 24, cx, cy + 0.003), z + 0.003, z + 0.0031, coll, M["recess"])
    prism("esc_slot", [(cx - 0.0026, cy - 0.014), (cx + 0.0026, cy - 0.014), (cx + 0.0026, cy + 0.003),
                       (cx - 0.0026, cy + 0.003)], z + 0.003, z + 0.0031, coll, M["recess"])
    # 덮개: 위쪽 나사를 축으로 100° 젖혀 둠
    piv = (cx, cy + 0.027)
    a = math.radians(-90 + 104)
    ex, ey = piv[0] + 0.029 * math.cos(a), piv[1] + 0.029 * math.sin(a)
    prism("esc_flap", hull([(piv[0], piv[1], 0.0075), (ex, ey, 0.0125)]), z + 0.003, z + 0.0052, coll,
          M["brass_flat"], bevel=0.0008)
    screw("esc_pivot", piv[0], piv[1], z + 0.0052, 0.0040, coll, M["steel"], M["recess"], ang=0.4)
    screw("esc_screw", cx, cy - 0.030, z + 0.003, 0.0036, coll, M["steel"], M["recess"], ang=2.0)


def wheel_handle(coll, v, M, px, py):
    """메인 금고 바퀴 손잡이: 볼트로 고정한 받침, 굵은 축, 살 5개, 둥근 테."""
    z = v["door_z"]
    wx, wy = px_to_world(px, py)
    lathe("wheel_base", [(0.056, 0.0), (0.056, 0.006), (0.050, 0.009), (0.036, 0.011), (0.034, 0.020), (0.0, 0.020)],
          coll, M["steel"], wx, wy, z, n=96, bevel=0.001)
    for k in range(6):
        a = math.radians(30 + 60 * k)
        hex_bolt("wheel_bolt", wx + 0.044 * math.cos(a), wy + 0.044 * math.sin(a), z + 0.0085, 0.0048, coll,
                 M["iron"], ang=a)
    lathe("wheel_hub", [(0.030, 0.018), (0.030, 0.050), (0.033, 0.054), (0.033, 0.066), (0.029, 0.071),
                        (0.016, 0.073), (0.015, 0.079), (0.011, 0.082), (0.0, 0.083)],
          coll, [M["steel"], M["brass_flat"]], wx, wy, z, n=96, mat_of=lambda i: 1 if i >= 5 else 0, bevel=0.0012)
    R = 0.100
    torus("wheel_rim", R, 0.0105, coll, M["steel"], wx, wy, z + 0.052)
    for k in range(5):
        a = math.radians(90 + 72 * k + 14)
        p0 = (wx + 0.026 * math.cos(a), wy + 0.026 * math.sin(a), z + 0.060)
        p1 = (wx + R * math.cos(a), wy + R * math.sin(a), z + 0.052)
        rod("wheel_spoke", p0, p1, 0.0095, 0.0068, coll, M["steel"])
        lathe("wheel_boss", [(0.0135, -0.012), (0.0135, 0.0105), (0.010, 0.0135), (0.0, 0.0135)], coll, M["steel"],
              wx + R * math.cos(a), wy + R * math.sin(a), z + 0.052, n=32, bevel=0.001)


def lever_handle(coll, v, M, px, py):
    """작은 금고 손잡이: 둥근 받침, 축, 한쪽으로 뻗은 레버와 둥근 끝."""
    z = v["door_z"]
    hx, hy = px_to_world(px, py)
    lathe("handle_base", [(0.046, 0.0), (0.046, 0.005), (0.040, 0.008), (0.030, 0.010), (0.028, 0.016), (0.0, 0.016)],
          coll, M["steel"], hx, hy, z, n=96, bevel=0.001)
    for k in range(3):
        a = math.radians(90 + 120 * k)
        screw("handle_screw", hx + 0.037 * math.cos(a), hy + 0.037 * math.sin(a), z + 0.0065, 0.0040, coll,
              M["iron"], M["recess"], ang=a * 1.7)
    lathe("handle_hub", [(0.024, 0.014), (0.024, 0.040), (0.022, 0.046), (0.012, 0.049), (0.0, 0.050)],
          coll, M["steel"], hx, hy, z, n=64, bevel=0.0012)
    a = math.radians(-14)
    L = 0.135
    p0 = (hx - 0.018 * math.cos(a), hy - 0.018 * math.sin(a), z + 0.031)
    p1 = (hx + L * math.cos(a), hy + L * math.sin(a), z + 0.031)
    rod("handle_lever", p0, p1, 0.0125, 0.0085, coll, M["steel"])
    sphere("handle_ball", 0.0155, p1, coll, M["steel"], scale=(1.0, 1.0, 0.92))


def rivet_line(name, p0, p1, step, z, r, coll, mat, skip_ends=False):
    """배치 px p0~p1 사이에 step(px) 간격으로 리벳."""
    n = max(1, int(round(math.hypot(p1[0] - p0[0], p1[1] - p0[1]) / step)))
    for i in range(n + 1):
        if skip_ends and i in (0, n):
            continue
        cx, cy = px_to_world(p0[0] + (p1[0] - p0[0]) * i / n, p0[1] + (p1[1] - p0[1]) * i / n)
        rivet(name, cx, cy, z, r, coll, mat)


def hinge_x(v):
    return v["door"][0] - 12


def hinge_z(v):
    return v["door_z"] - 0.002


def hinge_door_leaves(coll, v, M):
    """경첩의 문 쪽 날개: 끝이 둥글게 좁아지는 띠 + 볼트. 문과 함께 돕니다."""
    z = v["door_z"]
    R = v["hinge_r"]
    hx, _ = px_to_world(hinge_x(v), 0)
    ln = 0.150 if v["heavy"] else 0.105
    hh = R * 2.55
    for hy in v["hinge_y"]:
        _, cy = px_to_world(0, hy)
        x0, x1 = hx + R * 0.2, hx + ln
        pts = [(x0, cy - hh), (x0 + ln * 0.25, cy - hh)]
        tip_r = hh * 0.42
        for k in range(13):
            a = math.radians(-90 + 15 * k)
            pts.append((x1 - tip_r + tip_r * math.cos(a), cy + tip_r * math.sin(a)))
        pts += [(x0 + ln * 0.25, cy + hh), (x0, cy + hh)]
        prism("hinge_leaf", pts, z - 0.001, z + 0.0055, coll, M["cast"], bevel=0.0018)
        for fx, fy in ((0.20, 0.55), (0.20, -0.55), (0.52, 0.0), (0.80, 0.0)):
            if fx > 0.75 and not v["heavy"]:
                continue
            rivet("hinge_bolt", x0 + ln * fx, cy + hh * fy, z + 0.0055, R * 0.26, coll, M["iron"])


def hinge_body(coll, v, M, z_body):
    """경첩의 몸체 쪽: 마디 3개인 통, 위아래 둥근 꼭지, 몸체 쪽 날개와 볼트."""
    R = v["hinge_r"]
    hx, _ = px_to_world(hinge_x(v), 0)
    hz = hinge_z(v)
    kl = R * 2.5
    hh = R * 2.55
    for hy in v["hinge_y"]:
        _, cy = px_to_world(0, hy)
        for k in (-1, 0, 1):
            cyl_y("hinge_knuckle", R, kl - 0.0015, (hx, cy + k * kl, hz), coll, M["cast"], bevel=0.0022)
        cyl_y("hinge_pin", R * 0.45, kl * 3 + R * 0.9, (hx, cy, hz), coll, M["iron"], bevel=0.001, n=24)
        for k in (-1, 1):
            sphere("hinge_cap", R * 0.62, (hx, cy + k * (kl * 1.5 + R * 0.55), hz), coll, M["iron"],
                   scale=(1.0, 0.8, 1.0))
        x0 = hx - R * 2.7
        box("hinge_leaf_body", x0, cy - hh, z_body - 0.001, hx - R * 0.2, cy + hh, z_body + 0.0055, coll, M["cast"],
            bevel=0.0018)
        for fy in (-0.55, 0.55):
            rivet("hinge_bolt", x0 + R * 0.95, cy + hh * fy, z_body + 0.0055, R * 0.26, coll, M["iron"])


def build_door_face(coll, v, M):
    """문 앞판과 그 위에 붙은 것들 (닫힌 위치, 월드 좌표). 다이얼 손잡이는 넣지 않습니다."""
    z = v["door_z"]
    l, t, r, b = v["door"]
    prism("door", rect_px(l, t, r, b), 0.0, z, coll, M["paint"], bevel=0.007, segs=4)
    # 문 가장자리의 돋은 테 (리벳 줄이 놓이는 곳)
    bw = v["border"]
    ring_prism("door_border", rect_px(l + 3, t + 3, r - 3, b - 3), rect_px(l + bw, t + bw, r - bw, b - bw),
               z - 0.002, z + 0.0035, coll, M["paint"], bevel=0.0022, segs=3)
    bezel(coll, v, M)
    nameplate(coll, v, M)
    hinge_door_leaves(coll, v, M)
    i = bw / 2 + 1.5
    if v["heavy"]:
        # 가장자리 리벳 줄, 금색 줄, 바퀴 손잡이, 열쇠 구멍
        for p0, p1, skip in (((l + i, t + i), (r - i, t + i), False), ((l + i, b - i), (r - i, b - i), False),
                             ((l + i, t + i), (l + i, b - i), True), ((r - i, t + i), (r - i, b - i), True)):
            rivet_line("door_rivet", p0, p1, 54, z + 0.0035, 0.0058, coll, M["iron"], skip_ends=skip)
        g = bw + 13
        ring_prism("gilt_line", rect_px(l + g, t + g, r - g, b - g), rect_px(l + g + 3, t + g + 3, r - g - 3, b - g - 3),
                   z + 0.00006, z + 0.00012, coll, M["gilt"])
        wheel_handle(coll, v, M, 400, 1032)
        escutcheon(coll, v, M, 606, 1020)
    else:
        for bx, by in ((l + i, t + i), (r - i, t + i), (l + i, b - i), (r - i, b - i)):
            cx, cy = px_to_world(bx, by)
            rivet("door_bolt", cx, cy, z + 0.0035, 0.0062, coll, M["iron"])
        lever_handle(coll, v, M, 372, 1000)
        escutcheon(coll, v, M, 590, 990)


def door_surround(coll, v, M):
    """문 둘레 (몸체 쪽): 메인은 볼트 박은 두꺼운 테, 작은 금고는 낮은 턱. 문과의 사이에 실제 틈. 경첩 통."""
    l, t, r, b = v["door"]
    if v["heavy"]:
        w, zt = FRAME_W, FRAME_Z
    else:
        w, zt = LIP_W, LIP_H
    ring_prism("frame", rect_px(l - GAP - w, t - GAP - w, r + GAP + w, b + GAP + w),
               rect_px(l - GAP, t - GAP, r + GAP, b + GAP), -0.001, zt, coll, M["body"], bevel=0.0035, segs=3)
    if v["heavy"]:
        m = w / 2 + GAP
        k = 0
        for p0, p1 in (((l - m, t - m), (r + m, t - m)), ((l - m, b + m), (r + m, b + m)),
                       ((l - m, t - m + 92), (l - m, b + m - 92)), ((r + m, t - m + 92), (r + m, b + m - 92))):
            n = max(1, int(round(math.hypot(p1[0] - p0[0], p1[1] - p0[1]) / 92)))
            for i in range(n + 1):
                px, py = p0[0] + (p1[0] - p0[0]) * i / n, p0[1] + (p1[1] - p0[1]) * i / n
                if p0[0] == p1[0] and p0[0] < l and any(abs(py - hy) < 95 for hy in v["hinge_y"]):
                    continue        # 경첩 자리
                cx, cy = px_to_world(px, py)
                hex_bolt("frame_bolt", cx, cy, zt, 0.0082, coll, M["iron"], ang=0.37 * k)
                k += 1
    else:
        for bx, by in ((40, 44), (760, 44), (40, 1236), (760, 1236), (760, 640)):
            cx, cy = px_to_world(bx, by)
            rivet("body_rivet", cx, cy, 0.0, 0.0075, coll, M["iron"])
    hinge_body(coll, v, M, zt)


def knob_shadow_proxy(scene, v, M):
    """손잡이 그림자 대역 (카메라에는 안 보임)."""
    z = v["door_z"] + 0.002
    shadow = bpy.data.collections.new("knob_shadow_proxy")
    scene.collection.children.link(shadow)
    prism("proxy_face", circle(KNOB_R, 128), z, z + 0.013, shadow, M["recess"])
    prism("proxy_grip", circle(0.096, 96), z + 0.013, z + KNOB_TOP, shadow, M["recess"])
    for ob in shadow.objects:
        ob.visible_camera = False
        ob.visible_glossy = False
        ob.visible_diffuse = False


def aim(ob, target, up=(0.0, 1.0, 0.0)):
    """ob 의 -Z 가 target 을, +Y 가 화면 위(up, 이 장면에서는 월드 +y)를 향하게."""
    f = (Vector(target) - ob.location).normalized()
    rt = f.cross(Vector(up)).normalized()
    u = rt.cross(f)
    ob.rotation_euler = Matrix((rt, u, -f)).transposed().to_euler()


def light(scene, name, kind, loc, target, energy, color, **kw):
    ob = bpy.data.objects.new(name, bpy.data.lights.new(name, kind))
    ob.data.energy = energy
    ob.data.color = color
    for k, val in kw.items():
        setattr(ob.data, k, val)
    ob.location = loc
    aim(ob, target)
    scene.collection.objects.link(ob)
    return ob


def torch(scene, loc, target, energy, core_deg=34.0, wide_deg=74.0, wide=0.30):
    """손전등: 좁고 밝은 중심 + 넓고 약한 주변 빛 (같은 자리의 스포트 두 개)."""
    warm = (1.0, 0.80, 0.56)
    light(scene, "torch_core", "SPOT", loc, target, energy, warm, spot_size=math.radians(core_deg), spot_blend=1.0,
          shadow_soft_size=0.022)
    light(scene, "torch_wide", "SPOT", loc, target, energy * wide, (1.0, 0.76, 0.50),
          spot_size=math.radians(wide_deg), spot_blend=1.0, shadow_soft_size=0.03)


def build_bg(scene, v, M):
    coll = bpy.data.collections.new("safe_body")
    scene.collection.children.link(coll)
    # 금고 몸체 (화면 밖까지), 문틈 바닥
    prism("body", rect_px(-300, -300, 1100, 1580), -0.03, 0.0, coll, M["wall"])
    door_surround(coll, v, M)
    build_door_face(coll, v, M)
    knob_shadow_proxy(scene, v, M)

    # 빛: 보는 사람 쪽 왼쪽 위의 손전등, 오른쪽 아래에서 스치는 희미한 찬 빛, 아주 어두운 주변광
    torch(scene, (-0.26, 0.36, 1.55), (0.0, 0.035, 0.0), 165.0, core_deg=27.0, wide_deg=56.0)
    light(scene, "fill", "AREA", (1.5, -1.1, 0.75), (0.0, -0.1, 0.0), 5.0, (0.50, 0.68, 1.0), shape="DISK", size=1.6)
    light(scene, "bounce", "AREA", (-0.9, -1.5, 1.2), (0.0, 0.0, 0.0), 1.2, (1.0, 0.72, 0.45), shape="DISK", size=2.0)
    set_world(scene, 0.006)

    # 카메라: 정면, 약한 원근. 다이얼 링 안쪽 테 높이에서 1 배치 px = 1mm, 다이얼 중심 = 배치 px (400, 620)
    cam = bpy.data.objects.new("cam_bg", bpy.data.cameras.new("cam_bg"))
    cam.data.type = "PERSP"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.sensor_height = 24.0
    cam.data.lens = 24.0 * CAM_DIST / (SCREEN_H * PX)
    cx, cy = px_to_world(SCREEN_W / 2, SCREEN_H / 2)
    cam.location = (cx, cy, v["door_z"] + LIP_Z + CAM_DIST)
    cam.data.clip_end = 10.0
    scene.collection.objects.link(cam)
    scene.camera = cam
    scene.render.resolution_x, scene.render.resolution_y = int(SCREEN_W * BG_SCALE), int(SCREEN_H * BG_SCALE)
    scene["sd_grain"] = GRAIN


# ---------------------------------------------------------------- 열린 금고 장면

OPEN_DEG = 70           # 문 열린 각도
LIP = 28                # 문이 구멍보다 사방으로 큰 폭(px)


def parent_keep(ob, parent, parent_loc):
    """parent 가 parent_loc 에 있고 회전이 없을 때, ob 의 지금 월드 위치를 그대로 두고 자식으로."""
    ob.parent = parent
    ob.matrix_parent_inverse = Matrix.Translation(parent_loc).inverted()


def build_open(scene, v, M):
    l, t, r, b = v["door"]
    D, zd = v["depth"], v["door_z"]
    body = bpy.data.collections.new("safe_open_body")
    scene.collection.children.link(body)
    # 금고 앞면 (가운데 구멍, 구멍 가장자리는 안쪽 벽이 보이게 1px 넓게)
    ol, ot, orr, obt = l + LIP, t + LIP, r - LIP, b - LIP
    X0, Y0, X1, Y1 = -800, -800, 1600, 2400
    for i, rc in enumerate(((X0, Y0, X1, ot - 1), (X0, obt + 1, X1, Y1), (X0, ot - 1, ol - 1, obt + 1),
                            (orr + 1, ot - 1, X1, obt + 1))):
        prism("front_%d" % i, rect_px(*rc), -0.03, 0.0, body, M["wall"])
    door_surround(body, v, M)
    # 안쪽 상자
    x0, y1 = px_to_world(ol, ot)
    x1, y0 = px_to_world(orr, obt)
    T = 0.03
    box("in_back", x0 - T, y0 - T, -D - T, x1 + T, y1 + T, -D, body, M["interior"])
    box("in_left", x0 - T, y0, -D, x0, y1, -0.0005, body, M["interior"])
    box("in_right", x1, y0, -D, x1 + T, y1, -0.0005, body, M["interior"])
    box("in_top", x0 - T, y1, -D, x1 + T, y1 + T, -0.0005, body, M["interior"])
    box("in_bottom", x0 - T, y0 - T, -D, x1 + T, y0, -0.0005, body, M["interior"])
    _, ys = px_to_world(0, v["shelf_y"])
    box("shelf", x0, ys - 0.016, -D, x1, ys, -0.03, body, M["interior"], bevel=0.003)
    for sx in (x0 + 0.004, x1 - 0.022):
        box("shelf_rail", sx, ys - 0.034, -D, sx + 0.018, ys - 0.016, -0.04, body, M["iron"], bevel=0.002)
    if v["heavy"]:
        # 선반 아래 서랍 두 칸
        dh = 0.17
        mid = (x0 + x1) / 2
        for i, (a0, a1) in enumerate(((x0 + 0.012, mid - 0.006), (mid + 0.006, x1 - 0.012))):
            box("drawer_%d" % i, a0, y0 + 0.010, -D, a1, y0 + 0.010 + dh, -0.07, body, M["wall"], bevel=0.004)
            pc = (a0 + a1) / 2
            box("drawer_pull_%d" % i, pc - 0.035, y0 + 0.010 + dh * 0.55, -0.07, pc + 0.035, y0 + 0.010 + dh * 0.55 + 0.012,
                -0.055, body, M["brass_flat"], bevel=0.004)
        box("drawer_case", x0, y0 + 0.010 + dh, -D, x1, y0 + 0.024 + dh, -0.06, body, M["interior"], bevel=0.003)

    # 문: 닫힌 위치에서 만든 뒤 경첩 축으로 돌림
    door = bpy.data.collections.new("safe_open_door")
    scene.collection.children.link(door)
    build_door_face(door, v, M)
    build_knob(door, M, zd + 0.002)
    pl = LIP + 5
    bx0, by1 = px_to_world(l + pl, t + pl)
    bx1, by0 = px_to_world(r - pl, b - pl)
    box("door_back", bx0, by0, -v["door_back"], bx1, by1, 0.0, door, M["wall"], bevel=0.005)
    box("door_back_plate", bx0 + 0.03, by0 + 0.03, -v["door_back"] - 0.004, bx1 - 0.03, by1 - 0.03,
        -v["door_back"], door, M["iron"], bevel=0.002)
    n = v["latches"]
    for i in range(n):
        yy = by0 + 0.07 + (by1 - by0 - 0.14) * i / (n - 1)
        lat = prism("latch", circle(0.014, 40), 0.0, 0.065, door, M["chrome"], bevel=0.003)
        lat.rotation_euler = (0, math.pi / 2, 0)
        lat.location = (bx1 - 0.035, yy, -v["door_back"] * 0.5)
    hx, _ = px_to_world(hinge_x(v), 0)
    hz = hinge_z(v)
    pivot = bpy.data.objects.new("door_pivot", None)
    pivot.location = (hx, 0.0, hz)
    scene.collection.objects.link(pivot)
    for ob in door.objects:
        if ob.parent is None:
            parent_keep(ob, pivot, (hx, 0.0, hz))
    pivot.rotation_euler = (0, -math.radians(OPEN_DEG), 0)

    # 선반 위 물건: 선반 윗면 앞 가운데가 원점, 로컬 x = 오른쪽, y = 안쪽(깊이), z = 위
    items = bpy.data.collections.new("safe_open_items")
    scene.collection.children.link(items)
    root = bpy.data.objects.new("shelf_root", None)
    root.location = (0.0, ys, 0.0)
    root.rotation_euler = (-math.pi / 2, 0, 0)
    scene.collection.objects.link(root)
    (stethoscope if v["item"] == "stethoscope" else documents)(items, M, root)

    # 빛: 보는 사람 오른쪽 위의 손전등이 선반 위 물건을 비춤 (열린 문이 왼쪽을 가림), 문 바깥면을 스치는 약한 빛, 찬 채움 빛
    torch(scene, (0.34, ys + 0.80, 1.55), (v["cam_x"] + 0.06, ys + 0.03, -0.20), 200.0, core_deg=22.0, wide_deg=58.0, wide=0.2)
    light(scene, "door_key", "AREA", (-0.75, ys + 0.75, 1.25), (-0.25, ys + 0.10, 0.30), 2.5, (1.0, 0.80, 0.56),
          shape="DISK", size=0.5)
    light(scene, "fill", "AREA", (1.3, -0.6, 1.3), (0.0, 0.0, 0.0), 3.0, (0.50, 0.68, 1.0), shape="DISK", size=1.6)
    set_world(scene, 0.006)

    # 카메라: 원근, 살짝 위에서 금고 안을 내려다봄
    cam = bpy.data.objects.new("cam_open", bpy.data.cameras.new("cam_open"))
    cam.data.type = "PERSP"
    cam.data.sensor_fit = "VERTICAL"
    cam.data.sensor_height = 24.0
    cam.data.lens = v["lens"]
    cam.data.clip_end = 20.0
    cam.location = (v["cam_x"], ys + 0.95, 1.80)
    aim(cam, (v["cam_x"] + 0.03, ys - 0.06, -0.22))
    scene.collection.objects.link(cam)
    scene.camera = cam
    scene.render.resolution_x, scene.render.resolution_y = SCREEN_W, SCREEN_H
    scene["sd_grain"] = GRAIN


def on_shelf(ob, root):
    ob.parent = root
    return ob


def annulus(name, r_in, r_out, z0, z1, coll, mat=None, n=96, bevel=0.0):
    return ring_prism(name, circle(r_out, n), circle(r_in, n), z0, z1, coll, mat, bevel=bevel)


def stethoscope(coll, M, root):
    """청진기: 가슴 판 + 고무관 + Y 갈래 + 황동 귀걸이 관 + 귀꽂이. 선반 로컬 좌표(m)."""
    objs = []
    cx, cy = 0.20, 0.13
    objs.append(prism("chest_head", circle(0.025, 96, cx, cy), 0.0, 0.010, coll, M["chrome"], bevel=0.0025, segs=4))
    objs.append(annulus("chest_rim", 0.0205, 0.0255, 0.0085, 0.0118, coll, M["brass_flat"], n=96, bevel=0.001))
    objs[-1].location = (cx, cy, 0.0)
    objs.append(prism("chest_diaphragm", circle(0.0205, 96, cx, cy), 0.0095, 0.0108, coll, M["rubber"]))
    objs.append(tube("chest_stem", [(cx - 0.022, cy - 0.002, 0.006), (cx - 0.045, cy - 0.006, 0.005)], 0.0038,
                     coll, M["chrome"]))
    r = 0.0048
    main = [(cx - 0.044, cy - 0.006), (0.10, 0.115), (0.03, 0.125), (-0.03, 0.165), (-0.04, 0.225),
            (0.00, 0.272), (0.08, 0.288), (0.15, 0.275), (0.195, 0.255)]
    objs.append(tube("tube_main", [(a, b_, r) for a, b_ in main], r, coll, M["rubber"]))
    yx, yy = 0.200, 0.252
    objs.append(sphere("y_joint", 0.0072, (yx, yy, 0.0068), coll, M["chrome"], scale=(1.4, 1.0, 0.9)))
    rb, rbr = 0.0040, 0.0028
    for name, rub, brass, tip in (
            ("a", [(yx, yy), (0.228, 0.236), (0.255, 0.230)],
             [(0.255, 0.230), (0.292, 0.240), (0.312, 0.268), (0.310, 0.305)], (0.306, 0.316)),
            ("b", [(yx, yy), (0.222, 0.272), (0.240, 0.290)],
             [(0.240, 0.290), (0.255, 0.322), (0.252, 0.356), (0.238, 0.375)], (0.231, 0.383))):
        objs.append(tube("tube_" + name, [(a, b_, rb) for a, b_ in rub], rb, coll, M["rubber"]))
        objs.append(tube("binaural_" + name, [(a, b_, rbr) for a, b_ in brass], rbr, coll, M["brass_flat"]))
        objs.append(sphere("eartip_" + name, 0.0068, (tip[0], tip[1], 0.0060), coll, M["rubber"],
                           scale=(1.0, 1.0, 0.85)))
    objs.append(tube("spring", [(0.262, 0.236, 0.0055), (0.258, 0.262, 0.0062), (0.246, 0.292, 0.0055)], 0.0018,
                     coll, M["chrome"]))
    holder = item_root("stethoscope", root, coll, -0.115, -0.065, 2)
    holder.scale = (1.45, 1.45, 1.45)
    for ob in objs:
        on_shelf(ob, holder)


def item_root(name, root, coll, x, y, deg):
    e = bpy.data.objects.new(name, None)
    e.parent = root
    e.location = (x, y, 0.0)
    e.rotation_euler = (0, 0, math.radians(deg))
    coll.objects.link(e)
    return e


def documents(coll, M, root):
    """노트(가죽 표지, 고무줄, 황동 모서리)와 밀랍 봉인 편지 봉투. 글씨 없음."""
    nb = item_root("notebook", root, coll, 0.045, 0.225, 9)
    W, L, H = 0.165, 0.228, 0.028
    parts = [
        box("nb_bottom", -W / 2, -L / 2, 0.0, W / 2, L / 2, 0.0035, coll, M["leather"], bevel=0.0015),
        box("nb_pages", -W / 2 + 0.006, -L / 2 + 0.004, 0.0035, W / 2 - 0.004, L / 2 - 0.004, H - 0.0035, coll,
            M["pages"]),
        box("nb_top", -W / 2, -L / 2, H - 0.0035, W / 2, L / 2, H, coll, M["leather"], bevel=0.0015),
        box("nb_spine", -W / 2 - 0.002, -L / 2, 0.0, -W / 2 + 0.012, L / 2, H, coll, M["leather"], bevel=0.0065,
            segs=6),
        box("nb_band", W / 2 - 0.036, -L / 2 - 0.0012, -0.0006, W / 2 - 0.028, L / 2 + 0.0012, H + 0.0012, coll,
            M["rubber"], bevel=0.0005),
    ]
    for sy in (-1, 1):
        c = (W / 2, sy * L / 2)
        tri = ccw([c, (c[0] - 0.026, c[1]), (c[0], c[1] - sy * 0.026)])
        parts.append(prism("nb_corner", tri, H - 0.0004, H + 0.0008, coll, M["brass_dark"], bevel=0.0004))
    for p in parts:
        p.parent = nb
    env = item_root("envelope", root, coll, 0.185, 0.115, -8)
    W, L, H = 0.186, 0.104, 0.0035
    parts = [box("env_body", -W / 2, -L / 2, 0.0, W / 2, L / 2, H, coll, M["paper"], bevel=0.0008)]
    tip = (0.0, L / 2 - 0.066)
    tri = ccw([(-W / 2 + 0.002, L / 2 - 0.002), (W / 2 - 0.002, L / 2 - 0.002), tip])
    parts.append(prism("env_flap", tri, H, H + 0.0007, coll, M["paper_flap"], bevel=0.0003))
    seal = prism("env_seal", circle(0.0165, 96, tip[0], tip[1] + 0.002,
                                    wobble=lambda a: 0.0012 * math.sin(5 * a) + 0.0007 * math.sin(11 * a + 1)),
                 H + 0.0007, H + 0.0048, coll, M["wax"], bevel=0.0018, segs=4)
    parts.append(seal)
    ring = annulus("env_seal_ring", 0.0092, 0.0106, H + 0.0046, H + 0.0052, coll, M["wax_dark"], n=96)
    ring.location = (tip[0], tip[1] + 0.002, 0.0)
    parts.append(ring)
    for p in parts:
        p.parent = env


def build_knob_scene(scene, M):
    coll = bpy.data.collections.new("dial_knob")
    scene.collection.children.link(coll)
    build_knob(coll, M, 0.0)
    # 축 위의 손전등(닫힌 그림과 같은 거리·색) + 축 대칭인 둥근 빛: 돌려도 어색하지 않게
    # (축 바로 위의 빛은 평평한 면에 그대로 비쳐 하얗게 날아가므로 쓰지 않음. 손전등이 비치는 반짝임은 앱이 화면에 고정해 덧그림)
    n = 16
    for i in range(n):
        a = 2 * math.pi * i / n
        light(scene, "knob_near_%d" % i, "AREA", (0.62 * math.cos(a), 0.62 * math.sin(a), 1.5), (0.0, 0.0, 0.0),
              KNOB_NEAR, (1.0, 0.80, 0.56), shape="DISK", size=0.20)
        light(scene, "knob_far_%d" % i, "AREA", (1.3 * math.cos(a), 1.3 * math.sin(a), 0.9), (0.0, 0.0, 0.0),
              KNOB_FAR, (1.0, 0.78, 0.54), shape="DISK", size=0.5)
        light(scene, "knob_low_%d" % i, "AREA", (1.3 * math.cos(a), 1.3 * math.sin(a), 0.33), (0.0, 0.0, 0.03),
              KNOB_FAR * 1.5, (1.0, 0.78, 0.54), shape="DISK", size=0.4)
    set_world(scene, 0.006)
    cam = bpy.data.objects.new("cam_knob", bpy.data.cameras.new("cam_knob"))
    cam.data.type = "ORTHO"
    cam.data.ortho_scale = 2 * KNOB_R * KNOB_CANVAS / KNOB_DRAWN
    cam.location = (0, 0, 2.0)
    cam.data.clip_end = 10.0
    scene.collection.objects.link(cam)
    scene.camera = cam
    scene.render.resolution_x = scene.render.resolution_y = KNOB_CANVAS
    scene.render.film_transparent = True


def set_world(scene, strength):
    w = bpy.data.worlds.new(scene.name + "_world")
    if w.node_tree is None:
        w.use_nodes = True
    bg = w.node_tree.nodes["Background"]
    bg.inputs["Color"].default_value = (0.55, 0.70, 1.0, 1.0)
    bg.inputs["Strength"].default_value = strength
    scene.world = w


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    variant = argv[0] if argv else "small"
    out = argv[1] if len(argv) > 1 else os.path.join(REPO, "art", "blender", "safe_%s.blend" % variant)
    v = VARIANTS[variant]
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bg_scene = bpy.context.scene
    bg_scene.name = "safe_%s_bg" % variant
    M = materials(v)
    build_bg(bg_scene, v, M)
    names = [bg_scene.name]
    open_scene = bpy.data.scenes.new("safe_%s_open" % variant)
    build_open(open_scene, v, M)
    names.append(open_scene.name)
    if variant == "small":
        knob_scene = bpy.data.scenes.new("safe_dial_knob")
        build_knob_scene(knob_scene, M)
        names.append(knob_scene.name)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    bpy.context.preferences.filepaths.save_version = 0      # .blend1 백업을 만들지 않음
    bpy.ops.wm.save_as_mainfile(filepath=os.path.abspath(out), compress=True)
    print("[build_safe] %s 저장 (장면: %s)" % (out, ", ".join(names)))


if __name__ == "__main__":
    main()
