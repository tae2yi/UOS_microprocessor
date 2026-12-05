"""실시간 3D 캐릭터(build_models.py)의 뼈대 풀이와 동작 클립.

MakeHuman 기본 리그(뼈 163개)를 파이썬에서 직접 풉니다 (블렌더 제약·키프레임 없이):

- Spec  : 한 순간의 자세를 사람이 읽는 숫자로 적은 것 (엉덩이 위치·기울기, 가슴·머리 방향, 발 자리, 팔 각도, 손전등 방향).
          길이는 **모델 공간 m** (Z 위, −Y 가 앞, 발바닥 Z=0), 각도는 도.
- solve : Spec → 뼈마다 "쉼 자세에서 얼마나 돌았나"(아마추어 공간 회전 D)와 뼈 머리 위치. 다리와 오른팔은 2뼈 IK,
          왼팔은 FK, 척추·목은 골반/가슴/머리 사이를 나눠 돌립니다. 발은 발끝을 들면 뒤꿈치, 뒤꿈치를 들면 앞꿈치를
          축으로 돌아 바닥을 파고들지 않습니다. 손전등은 오른손에 붙어 있고, 손 방향을 손전등 방향에서 거꾸로 정합니다.
- CLIPS : 클립마다 위상(0~1)이나 시간 → Spec 을 주는 함수. 반복 클립은 위상의 주기 함수라 이음매가 저절로 이어집니다.

부호: yaw + = 왼쪽으로 돎(위에서 보아 반시계), pitch + = 앞으로 숙임, roll + = 왼쪽이 내려감,
      발 pitch + = 발끝 듦, 팔 flex + = 앞으로, abd + = 바깥으로, twist + = 안쪽으로 돌림.
"""

import math

from mathutils import Matrix, Quaternion, Vector

SPINE = ("spine05", "spine04", "spine03", "spine02", "spine01")
SPINE_W = (0.10, 0.28, 0.52, 0.80, 1.0)
NECK = ("neck01", "neck02", "neck03")
NECK_W = (0.25, 0.50, 0.75)
DOWN = Vector((0.0, 0.0, -1.0))
FWD = Vector((0.0, -1.0, 0.0))


# ---------------------------------------------------------------- 수학

def rx(deg):
    return Matrix.Rotation(math.radians(deg), 3, "X")


def ry(deg):
    return Matrix.Rotation(math.radians(deg), 3, "Y")


def rz(deg):
    return Matrix.Rotation(math.radians(deg), 3, "Z")


def rot(axis, deg):
    return Matrix.Rotation(math.radians(deg), 3, Vector(axis).normalized())


def frame(a, b):
    """열이 (a, b⊥, a×b⊥) 인 직교 행렬."""
    a = Vector(a).normalized()
    b = Vector(b)
    b = (b - a * b.dot(a)).normalized()
    c = a.cross(b)
    m = Matrix((a, b, c))
    m.transpose()
    return m


def map_frame(a0, b0, a, b):
    """(a0, b0) 틀을 (a, b) 틀로 옮기는 회전."""
    return frame(a, b) @ frame(a0, b0).transposed()


def slerp(m0, m1, t):
    q0, q1 = m0.to_quaternion(), m1.to_quaternion()
    return q0.slerp(q1, t).to_matrix()


def smooth(t):
    t = min(max(t, 0.0), 1.0)
    return t * t * (3.0 - 2.0 * t)


def smoother(t):
    t = min(max(t, 0.0), 1.0)
    return t * t * t * (t * (6.0 * t - 15.0) + 10.0)


def lerp(a, b, t):
    return a + (b - a) * t


def hermite(t, p0, p1, m0, m1):
    t2, t3 = t * t, t * t * t
    return (2 * t3 - 3 * t2 + 1) * p0 + (t3 - 2 * t2 + t) * m0 + (-2 * t3 + 3 * t2) * p1 + (t3 - t2) * m1


def wave(ph, at=0.0, n=1):
    """주기 함수: 위상 at 에서 +1 (cos). n = 한 주기에 몇 번."""
    return math.cos(2.0 * math.pi * n * (ph - at))


class Curve:
    """키 (x, y) 를 지나는 단조 3차 보간 (PCHIP: 키 사이에서 넘치지 않음). periodic 이면 x 는 0~1 주기."""

    def __init__(self, keys, periodic=False):
        keys = sorted(keys)
        self.periodic = periodic
        if periodic:
            keys = [(keys[-1][0] - 1.0, keys[-1][1])] + keys + [(keys[0][0] + 1.0, keys[0][1]),
                                                               (keys[1][0] + 1.0, keys[1][1])]
        self.x = [k[0] for k in keys]
        self.y = [k[1] for k in keys]
        n = len(keys)
        d = [(self.y[i + 1] - self.y[i]) / (self.x[i + 1] - self.x[i]) for i in range(n - 1)]
        m = [0.0] * n
        for i in range(1, n - 1):
            if d[i - 1] * d[i] > 0:
                w1 = 2 * (self.x[i + 1] - self.x[i]) + (self.x[i] - self.x[i - 1])
                w2 = (self.x[i + 1] - self.x[i]) + 2 * (self.x[i] - self.x[i - 1])
                m[i] = (w1 + w2) / (w1 / d[i - 1] + w2 / d[i])
        m[0], m[-1] = (0.0, 0.0) if not periodic else (m[0], m[-1])
        self.m = m

    def __call__(self, x):
        if self.periodic:
            x = x % 1.0
        xs = self.x
        if x <= xs[0]:
            return self.y[0]
        if x >= xs[-1]:
            return self.y[-1]
        i = 0
        while xs[i + 1] < x:
            i += 1
        h = xs[i + 1] - xs[i]
        return hermite((x - xs[i]) / h, self.y[i], self.y[i + 1], self.m[i] * h, self.m[i + 1] * h)


# ---------------------------------------------------------------- 뼈대

class Skel:
    """리그의 쉼 자세 자료. scale = 리그 치수 → 모델 m, floor = 리그 공간에서 발바닥 높이."""

    def __init__(self, rig, kind, scale, meta):
        self.rig, self.kind, self.scale = rig, kind, scale
        self.names = [b.name for b in rig.data.bones]
        self.parent = {b.name: (b.parent.name if b.parent else None) for b in rig.data.bones}
        self.rest = {b.name: b.matrix_local.copy() for b in rig.data.bones}
        self.rest_inv = {n: m.inverted() for n, m in self.rest.items()}
        self.rest3 = {n: m.to_3x3() for n, m in self.rest.items()}
        self.head = {b.name: b.head_local.copy() for b in rig.data.bones}
        self.tail = {b.name: b.tail_local.copy() for b in rig.data.bones}
        self.floor = meta["floor"]
        self.meta = meta
        h = self.head
        self.leg = {}
        self.arm = {}
        for S in ("L", "R"):
            H, K, A = h["upperleg01." + S], h["lowerleg01." + S], h["foot." + S]
            d0 = (A - H).normalized()
            p0 = (FWD - d0 * FWD.dot(d0)).normalized()
            toes = [h["toe%d-1.%s" % (i, S)] for i in range(1, 6)]
            ball_y = sum(t.y for t in toes) / 5.0
            ball_z = sum(t.z for t in toes) / 5.0
            self.leg[S] = dict(
                H=H, K=K, A=A, l1=(K - H).length, l2=(A - K).length, t0=(K - H).normalized(),
                s0=(A - K).normalized(), h0=p0.cross(d0).normalized(),
                heel=Vector((0.0, meta["heel_y"] - 0.012 - A.y, self.floor - A.z)),
                ball=Vector((0.0, ball_y - A.y, self.floor - A.z)),
                # 뒤꿈치를 들 때의 축: 발가락 뼈 머리. 여기를 축으로 돌려야 바닥에 남은 발가락이 미끄러지지 않음
                ballp=Vector((0.0, ball_y - A.y, ball_z - A.z)),
                tip=Vector((0.0, meta["toe_y"] - A.y, self.floor - A.z)),
                center=Vector((0.0, (meta["heel_y"] + meta["toe_y"]) / 2.0 - A.y, 0.0)))
            Sh, E, W = h["upperarm01." + S], h["lowerarm01." + S], h["wrist." + S]
            u0, f0 = (E - Sh).normalized(), (W - E).normalized()
            k0 = (h["finger3-1." + S] - W).normalized()
            self.arm[S] = dict(S=Sh, E=E, W=W, l1=(E - Sh).length, l2=(W - E).length, u0=u0, f0=f0,
                               h0=u0.cross(f0).normalized(), k0=k0)
        self.hipmid = (h["upperleg01.L"] + h["upperleg01.R"]) / 2.0
        # 모델 m 로 본 치수 (클립이 씀)
        s = scale
        self.leg_len = (self.leg["L"]["l1"] + self.leg["L"]["l2"]) * s
        self.ank_h = (h["foot.L"].z - self.floor) * s
        self.hip_w = (h["upperleg01.L"].x - h["upperleg01.R"].x) * s
        self.hip_h = (self.hipmid.z - self.floor) * s
        self.sh_h = (h["upperarm01.L"].z - self.floor) * s
        self.arm_len = (self.arm["L"]["l1"] + self.arm["L"]["l2"]) * s
        self.height = meta["height"] * s
        # 손전등 (오른손에 고정): 쉼 자세의 쥔 자리·앞 방향·렌즈 가운데
        self.lamp_l0 = Vector(meta["lamp_dir"])
        self.lamp_g0 = Vector(meta["lamp_grip"])
        self.lens0 = Vector(meta["lens"])
        self.top0 = Vector(meta["head_top"])

    def to_rig(self, p):
        """모델 m → 리그 공간."""
        return Vector((p[0] / self.scale, p[1] / self.scale, p[2] / self.scale + self.floor))

    def to_model(self, p):
        return Vector((p.x * self.scale, p.y * self.scale, (p.z - self.floor) * self.scale))


class Pose:
    def __init__(self, sk):
        self.sk = sk
        self.D = {}             # 뼈 → 아마추어 공간 회전 (쉼 자세 기준)
        self.local = {}         # 뼈 → 부모를 따라간 뒤 뼈 축으로 더 도는 회전 (손가락)
        self.root_pos = sk.head["root"].copy()
        self._d, self._p = {}, {}

    def set(self, name, d):
        self.D[name] = d
        self._d.clear()
        self._p.clear()

    def delta(self, name):
        if name in self.D:
            return self.D[name]
        if name in self._d:
            return self._d[name]
        par = self.sk.parent[name]
        d = self.delta(par) if par else Matrix.Identity(3)
        if name in self.local:
            r = self.sk.rest3[name]
            d = d @ r @ self.local[name] @ r.transposed()
        self._d[name] = d
        return d

    def pos(self, name):
        if name in self._p:
            return self._p[name]
        par = self.sk.parent[name]
        if par is None:
            p = self.root_pos + (self.sk.head[name] - self.sk.head["root"])
        else:
            p = self.pos(par) + self.delta(par) @ (self.sk.head[name] - self.sk.head[par])
        self._p[name] = p
        return p

    def point(self, name, rest_point):
        """뼈에 붙은 점(쉼 자세 좌표)의 지금 위치."""
        return self.pos(name) + self.delta(name) @ (Vector(rest_point) - self.sk.head[name])

    def matrix(self, name):
        m = (self.delta(name) @ self.sk.rest3[name]).to_4x4()
        m.translation = self.pos(name)
        return m

    def apply(self):
        """블렌더 포즈 뼈에 씁니다 (matrix_basis)."""
        sk = self.sk
        mats = {}
        for pb in sk.rig.pose.bones:
            n = pb.name
            m = self.matrix(n)
            mats[n] = m
            par = sk.parent[n]
            if par is None:
                basis = sk.rest_inv[n] @ m
            else:
                basis = (mats[par] @ sk.rest_inv[par] @ sk.rest[n]).inverted() @ m
            loc, q, _ = basis.decompose()
            pb.rotation_mode = "QUATERNION"
            pb.rotation_quaternion = q
            pb.location = loc if par is None else (0.0, 0.0, 0.0)
            pb.scale = (1.0, 1.0, 1.0)


# ---------------------------------------------------------------- 자세 적기

class Foot:
    __slots__ = ("x", "y", "lift", "pitch", "yaw", "toe", "knee", "plant")

    def __init__(self, x=0.0, y=0.0, lift=0.0, pitch=0.0, yaw=0.0, toe=0.0, knee=0.0, plant=1.0):
        self.x, self.y, self.lift, self.pitch, self.yaw = x, y, lift, pitch, yaw
        self.toe = toe          # 발가락을 발등 쪽으로 꺾은 각도
        self.knee = knee        # 무릎이 발 방향에서 바깥으로 벌어진 각도
        self.plant = plant      # 1 = 디딘 발 (다리가 모자라면 골반을 내림)


class Spec:
    """한 순간의 자세. 값은 모두 숫자라 Spec 끼리 섞을 수 있습니다 (mix)."""

    FIELDS = ("hip_x", "hip_y", "hip_z", "pel_yaw", "pel_roll", "pel_pitch", "chest_yaw", "chest_roll",
              "chest_pitch", "head_yaw", "head_pitch", "head_roll", "shrug_l", "shrug_r", "clav_l", "clav_r",
              "l_flex", "l_abd", "l_twist", "l_elbow", "l_pron", "l_wrist", "l_curl",
              "grip_x", "grip_y", "grip_z", "pole_x", "pole_y", "pole_z", "lamp_yaw", "lamp_pitch", "lamp_roll")

    def __init__(self):
        for f in self.FIELDS:
            setattr(self, f, 0.0)
        self.l_curl = 25.0
        self.pole_x, self.pole_y, self.pole_z = -0.5, 0.8, -0.3
        self.foot = {"L": Foot(), "R": Foot()}

    def copy(self):
        s = Spec()
        for f in self.FIELDS:
            setattr(s, f, getattr(self, f))
        for S in "LR":
            for k in Foot.__slots__:
                setattr(s.foot[S], k, getattr(self.foot[S], k))
        return s


def mix(a, b, t):
    s = Spec()
    for f in Spec.FIELDS:
        setattr(s, f, lerp(getattr(a, f), getattr(b, f), t))
    for S in "LR":
        for k in Foot.__slots__:
            setattr(s.foot[S], k, lerp(getattr(a.foot[S], k), getattr(b.foot[S], k), t))
    return s


def _ik(S, T, l1, l2, pole):
    """2뼈 IK: 뿌리 S, 끝 T, 꺾이는 관절이 pole 쪽으로. (관절 위치, 닿은 끝, 경첩 축)."""
    d = T - S
    dist = d.length
    lim = (l1 + l2) * 0.9995
    if dist > lim:
        d *= lim / dist
        dist = lim
    lo = abs(l1 - l2) + 1e-4
    if dist < lo:
        d *= lo / max(dist, 1e-9)
        dist = lo
    dn = d / dist
    p = pole - dn * pole.dot(dn)
    if p.length < 1e-6:
        p = Vector((1.0, 0.0, 0.0)) - dn * dn.x
    p.normalize()
    a = (l1 * l1 - l2 * l2 + dist * dist) / (2.0 * dist)
    hgt = math.sqrt(max(l1 * l1 - a * a, 0.0))
    return S + dn * a + p * hgt, S + d, p.cross(dn).normalized()


def solve(sk, s):
    """Spec → Pose. 돌려주는 Pose 에 info(dict: 소켓, 발 디딤점, 골반을 얼마나 내렸나)가 붙습니다."""
    P = Pose(sk)
    k = sk.scale
    Dp = rz(s.pel_yaw) @ ry(s.pel_roll) @ rx(s.pel_pitch)
    Dc = rz(s.chest_yaw) @ ry(s.chest_roll) @ rx(s.chest_pitch)
    Dh = rz(s.head_yaw) @ ry(s.head_roll) @ rx(s.head_pitch)
    P.D["root"] = Dp
    hip = sk.to_rig((s.hip_x, s.hip_y, s.hip_z))
    P.root_pos = hip - Dp @ (sk.hipmid - sk.head["root"])

    # 발: 평평할 때의 발목 자리 → 뒤꿈치나 앞꿈치를 축으로 기울임
    feet = {}
    for S in "LR":
        L, f = sk.leg[S], s.foot[S]
        yaw = rz(f.yaw)
        Df = yaw @ rx(-f.pitch)
        flat = Vector((f.x / k, f.y / k, L["A"].z + f.lift / k)) - yaw @ L["center"]
        piv = L["heel"] if f.pitch > 0 else L["ballp"]
        A = flat + yaw @ piv - Df @ piv
        toe_pitch = f.pitch + f.toe
        Dt = yaw @ rx(-toe_pitch)
        ball = A + Df @ L["ballp"]
        low = min((ball + Dt @ (L["tip"] - L["ballp"])).z, (A + Df @ L["heel"]).z,
                  (ball + Dt @ (L["ball"] - L["ballp"])).z)
        if low < sk.floor:
            A.z += sk.floor - low
        # 기울인 발은 신발 밑창(뼈 사이에서 부드럽게 휨)이 축 아래로 조금 내려오므로 그만큼 듦
        A.z += 0.002 * min(1.0, -f.pitch / 30.0) if f.pitch < 0 else 0.004 * min(1.0, f.pitch / 20.0)
        feet[S] = (A, Df, Dt, yaw)
    # 디딘 발에 다리가 닿게 골반을 내림
    drop = 0.0
    for S in "LR":
        if s.foot[S].plant < 0.5:
            continue
        L = sk.leg[S]
        H = P.pos("upperleg01." + S)
        A = feet[S][0]
        lim = (L["l1"] + L["l2"]) * 0.998
        dxy2 = (A.x - H.x) ** 2 + (A.y - H.y) ** 2
        zmax = A.z + math.sqrt(max(lim * lim - dxy2, 0.0))
        drop = max(drop, H.z - zmax)
    if drop > 0.0:
        P.root_pos.z -= drop
        P._p.clear()

    for b, w in zip(SPINE, SPINE_W):
        P.D[b] = slerp(Dp, Dc, w)
    for b, w in zip(NECK, NECK_W):
        P.D[b] = slerp(Dc, Dh, w)
    P.D["head"] = Dh

    # 다리
    plant = {}
    for S in "LR":
        L, f = sk.leg[S], s.foot[S]
        A, Df, Dt, yaw = feet[S]
        H = P.pos("upperleg01." + S)
        side = 1.0 if S == "L" else -1.0
        pole = rz(f.yaw * 0.7 + s.pel_yaw * 0.3 + side * f.knee) @ FWD
        K, A2, h = _ik(H, A, L["l1"], L["l2"], pole)
        Dth = map_frame(L["t0"], L["h0"], K - H, h)
        Dsh = map_frame(L["s0"], L["h0"], A2 - K, h)
        for b in ("upperleg01.", "upperleg02."):
            P.D[b + S] = Dth
        for b in ("lowerleg01.", "lowerleg02."):
            P.D[b + S] = Dsh
        P.D["foot." + S] = Df
        for i in range(1, 6):
            P.D["toe%d-1.%s" % (i, S)] = Dt
        P._d.clear()
        P._p.clear()
        plant[S] = sk.to_model(A2 + Df @ (L["heel"] if f.pitch > 0 else L["ballp"]))

    # 어깨
    Dcl = {"L": Dc @ ry(-s.shrug_l) @ rz(-s.clav_l), "R": Dc @ ry(s.shrug_r) @ rz(s.clav_r)}
    for S in "LR":
        P.D["clavicle." + S] = Dcl[S]
        P.D["shoulder01." + S] = Dcl[S]
    P._d.clear()
    P._p.clear()

    # 왼팔 (FK)
    A = sk.arm["L"]
    B = rz(s.chest_yaw) @ ry(s.chest_roll * 0.5)
    R = B @ rx(-s.l_flex) @ ry(-s.l_abd)
    u = R @ DOWN
    a = rot(u, s.l_twist) @ (R @ Vector((-1.0, 0.0, 0.0)))
    f = rot(a, s.l_elbow) @ u
    Du = map_frame(A["u0"], A["h0"], u, a)
    Dl = map_frame(A["f0"], A["h0"], f, a)
    P.D["shoulder01.L"] = slerp(Dcl["L"], Du, 0.25)
    for b in ("upperarm01.L", "upperarm02.L"):
        P.D[b] = Du
    P.D["lowerarm01.L"] = rot(f, s.l_pron * 0.3) @ Dl
    P.D["lowerarm02.L"] = rot(f, s.l_pron * 0.7) @ Dl
    P.D["wrist.L"] = rot(f, s.l_pron) @ rot(a, s.l_wrist) @ Dl
    for i in range(1, 6):
        for j in range(1, 4):
            P.local["finger%d-%d.L" % (i, j)] = rx(s.l_curl * (0.45 if i == 1 else 1.0))

    # 오른팔 (IK) + 손전등: 손전등 방향 l, 손등 축 k 는 아래팔 방향에 가깝게
    A = sk.arm["R"]
    l = rz(s.lamp_yaw) @ rx(s.lamp_pitch) @ FWD          # lamp_pitch + = 아래로
    grip = sk.to_rig((s.grip_x, s.grip_y, s.grip_z))
    pole = rz(s.chest_yaw) @ Vector((s.pole_x, s.pole_y, s.pole_z))
    k0 = A["k0"]
    l0 = sk.lamp_l0
    fdir = Vector((0.0, -0.35, -1.0)).normalized()
    Dhand = Matrix.Identity(3)
    for it in range(4):
        kd = fdir - l * fdir.dot(l)
        if kd.length < 1e-4:
            kd = DOWN - l * DOWN.dot(l)
        Dhand = rot(l, s.lamp_roll) @ map_frame(l0, k0, l, kd)
        W = grip - Dhand @ (sk.lamp_g0 - A["W"])
        Sh = P.pos("upperarm01.R")
        E, W2, h = _ik(Sh, W, A["l1"], A["l2"], pole)
        Du = map_frame(A["u0"], A["h0"], E - Sh, h)
        P.D["shoulder01.R"] = slerp(Dcl["R"], Du, 0.25)
        P._d.clear()
        P._p.clear()
        fdir = (W2 - E).normalized()
    Dl = map_frame(A["f0"], A["h0"], W2 - E, h)
    for b in ("upperarm01.R", "upperarm02.R"):
        P.D[b] = Du
    # 손이 아래팔 축으로 돌아간 만큼(비틀림)을 아래팔에 나눠 줌
    q = (Dhand @ Dl.transposed()).to_quaternion()
    proj = Vector((q.x, q.y, q.z)).dot(fdir)
    tw = Quaternion((q.w, fdir.x * proj, fdir.y * proj, fdir.z * proj))
    if tw.magnitude > 1e-6:
        tw.normalize()
        ang = math.degrees(tw.angle) * (1.0 if Vector(tw.axis).dot(fdir) >= 0 else -1.0)
        if ang > 180.0:
            ang -= 360.0
    else:
        ang = 0.0
    P.D["lowerarm01.R"] = rot(fdir, ang * 0.3) @ Dl
    P.D["lowerarm02.R"] = rot(fdir, ang * 0.75) @ Dl
    P.D["wrist.R"] = Dhand
    for i in range(1, 6):
        for j in range(1, 4):
            P.local["finger%d-%d.R" % (i, j)] = rx(35.0 if i == 1 else 72.0)
    P._d.clear()
    P._p.clear()

    wrist_bend = math.degrees(math.acos(max(-1.0, min(1.0, (Dhand @ k0).dot(fdir)))))
    reach = (P.pos("wrist.R") + Dhand @ (sk.lamp_g0 - A["W"]) - grip).length * k
    P.info = dict(
        lens=(sk.to_model(P.point("wrist.R", sk.lens0)), (Dhand @ l0).normalized()),
        head=(sk.to_model(P.point("head", sk.top0)), (Dh @ FWD).normalized()),
        plant=plant, drop=drop * k, wrist_bend=wrist_bend, grip_miss=reach, twist=ang)
    return P


# ---------------------------------------------------------------- 걸음 (걷기·달리기 공통)

class Gait:
    """걸음 하나의 숫자. 길이 m (모델), 각도 도. 위상 0 = 오른발이 닿는 순간, 왼발은 0.5 뒤."""

    def __init__(self, **kw):
        self.T = 1.0                # 한 주기(두 걸음) 시간 s
        self.speed = 1.0            # 바닥 속도 m/s: 디딘 발이 뒤로 밀리는 속도
        self.beta = 0.6             # 한 발이 바닥에 있는 비율
        self.front = None           # 발 가운데가 닿는 자리 (원점 앞 m). None = 디디는 구간의 한가운데가 land_bias
        self.land_bias = 0.0
        self.step_w = 0.2           # 두 발 사이 너비
        self.toe_out = 6.0
        self.knee_out = 2.0
        self.lift = 0.10            # 넘기는 발 높이
        self.lift_skew = 0.85       # < 1 이면 일찍 높아짐
        self.pitch = [(0.0, 0.0)]   # 발 pitch 키 (위상, 도)
        self.hip_k = 0.97           # 엉덩이 높이 = 발목 높이 + 다리 길이 × hip_k
        self.hip_y = 0.0
        self.bob = 0.03
        self.bob_at = 0.06          # 가장 낮은 위상 (걷기: 두 발 디딤, 달리기: 디딤 한가운데)
        self.sway = 0.03
        self.surge = 0.0
        self.pel_yaw = 6.0
        self.pel_roll = 4.0
        self.pel_roll_at = 0.18
        self.pel_pitch = 2.0
        self.chest_yaw = 7.0
        self.chest_roll = -1.5      # + = 디딘 쪽으로 어깨가 기움
        self.lean = 4.0
        self.lean_osc = 1.0
        self.head_pitch = 0.0
        self.head_follow = 0.15
        self.arm = dict(mid=2.0, amp=20.0, lag=0.03, abd=12.0, twist=10.0, elbow=22.0, elbow_amp=10.0, pron=0.0,
                        curl=28.0)
        self.grip = (-0.30, -0.16, 0.95)      # 손전등 쥔 자리 (모델 m)
        self.grip_swing = (0.0, 0.02, 0.5)    # 좌우 흔들림, 앞뒤 흔들림 m, 몸 출렁임을 따라가는 비율
        self.pole = (-0.5, 0.8, -0.3)
        self.lamp = (0.0, 10.0)               # yaw, 아래로 pitch
        self.lamp_sweep = (0.0, 0.0)          # yaw 흔들림(주기 1), pitch 흔들림(주기 2)
        self.shrug = 0.0
        for a, b in kw.items():
            if not hasattr(self, a):
                raise KeyError(a)
            setattr(self, a, b)
        self.stride = self.speed * self.T
        if self.front is None:
            self.front = self.stride * self.beta / 2.0 + self.land_bias
        self._pitch = Curve(self.pitch, periodic=True)

    def spec(self, sk, ph):
        g = self
        s = Spec()
        toe_off = -g._pitch(g.beta)
        for S, off in (("R", 0.0), ("L", 0.5)):
            p = (ph + off) % 1.0
            side = 1.0 if S == "L" else -1.0
            f = s.foot[S]
            f.x = side * g.step_w / 2.0
            f.yaw = side * g.toe_out
            f.knee = g.knee_out
            f.pitch = g._pitch(p)
            y_back = -g.front + g.stride * g.beta
            if p < g.beta:
                f.y = -g.front + g.stride * p
                f.lift = 0.0
                f.toe = max(0.0, -f.pitch)
                f.plant = 1.0
            else:
                u = (p - g.beta) / (1.0 - g.beta)
                m = g.stride * (1.0 - g.beta)
                f.y = hermite(u, y_back, -g.front, m, m)
                f.lift = g.lift * math.sin(math.pi * u ** g.lift_skew) ** 2
                f.toe = max(0.0, toe_off * (1.0 - smooth(u / 0.35)))
                f.plant = 0.0
            f.toe = min(f.toe, 60.0)
        s.hip_z = sk.ank_h + sk.leg_len * g.hip_k - g.bob * wave(ph, g.bob_at, 2)
        s.hip_x = -g.sway * wave(ph, g.beta / 2.0)
        s.hip_y = g.hip_y + g.surge * wave(ph, g.bob_at + 0.125, 2)
        s.pel_yaw = g.pel_yaw * wave(ph, 0.0)
        s.pel_roll = g.pel_roll * wave(ph, g.pel_roll_at)
        s.pel_pitch = g.pel_pitch
        s.chest_yaw = -g.chest_yaw * wave(ph, 0.02)
        s.chest_roll = g.chest_roll * wave(ph, g.pel_roll_at + 0.5)
        s.chest_pitch = g.lean + g.lean_osc * wave(ph, g.bob_at, 2)
        s.head_yaw = s.chest_yaw * g.head_follow
        s.head_pitch = g.head_pitch
        s.head_roll = 0.0
        a = g.arm
        sw = wave(ph, a["lag"])                      # 오른발이 앞일 때 왼팔이 앞
        s.l_flex = a["mid"] + a["amp"] * sw
        s.l_abd = a["abd"]
        s.l_twist = a["twist"]
        s.l_elbow = a["elbow"] + a["elbow_amp"] * wave(ph, a["lag"] + 0.04)
        s.l_pron = a["pron"]
        s.l_curl = a["curl"]
        s.clav_l = 4.0 * sw
        s.shrug_l = s.shrug_r = g.shrug
        gx, gy, gz = g.grip
        s.grip_x = gx + s.hip_x * 0.6 + g.grip_swing[0] * wave(ph, 0.25)
        s.grip_y = gy + g.grip_swing[1] * wave(ph, 0.5 + a["lag"])
        s.grip_z = gz - g.bob * wave(ph, g.bob_at + 0.06, 2) * g.grip_swing[2]
        s.pole_x, s.pole_y, s.pole_z = g.pole
        s.lamp_yaw = g.lamp[0] + g.lamp_sweep[0] * wave(ph, 0.25)
        s.lamp_pitch = g.lamp[1] + g.lamp_sweep[1] * wave(ph, g.bob_at, 2)
        return s


# ---------------------------------------------------------------- 캐릭터별 기본 자세와 클립

def stance(sk, kind):
    """서 있는 기본 자세 (idle 의 가운데, 한 번 재생 클립의 시작)."""
    s = Spec()
    if kind == "player":
        # 살짝 웅크린 경계 자세: 무릎을 굽히고 윗몸을 조금 숙임, 왼발이 반 발 앞
        w = 0.24
        s.foot["L"] = Foot(x=w / 2, y=-0.07, yaw=10.0, knee=4.0)
        s.foot["R"] = Foot(x=-w / 2, y=0.06, yaw=-12.0, knee=4.0)
        s.hip_z = sk.ank_h + sk.leg_len * 0.925
        s.hip_y = 0.085
        s.pel_pitch, s.chest_pitch, s.head_pitch = 6.0, 13.0, 2.0
        s.pel_yaw, s.chest_yaw = -4.0, -2.0
        s.l_flex, s.l_abd, s.l_twist, s.l_elbow, s.l_curl = 4.0, 16.0, 10.0, 32.0, 30.0
        s.grip_x, s.grip_y, s.grip_z = -0.30, -0.13, 0.93
        s.pole_x, s.pole_y, s.pole_z = -0.55, 0.8, -0.25
        s.lamp_yaw, s.lamp_pitch = 0.0, 10.0
    else:
        # 떡 버티고 선 자세: 발을 어깨 너비로, 배를 내밀고 손전등은 아래로
        w = 0.34
        s.foot["L"] = Foot(x=w / 2, y=-0.02, yaw=12.0, knee=3.0)
        s.foot["R"] = Foot(x=-w / 2, y=0.02, yaw=-12.0, knee=3.0)
        s.hip_z = sk.ank_h + sk.leg_len * 0.978
        s.hip_y = 0.08
        s.pel_pitch, s.chest_pitch, s.head_pitch = -2.0, 1.0, 0.0
        s.l_flex, s.l_abd, s.l_twist, s.l_elbow, s.l_curl = -2.0, 17.0, 12.0, 16.0, 30.0
        s.grip_x, s.grip_y, s.grip_z = -0.37, -0.10, 1.03
        s.pole_x, s.pole_y, s.pole_z = -0.6, 0.8, -0.2
        s.lamp_yaw, s.lamp_pitch = 0.0, 28.0
    return s


def breathe(s, ph, amount=1.0):
    """숨: 가슴이 들리고 어깨가 올라감 (ph 0~1 한 번)."""
    b = (1.0 - wave(ph)) * 0.5 * amount
    s.chest_pitch -= 2.2 * b
    s.shrug_l += 3.0 * b
    s.shrug_r += 3.0 * b
    s.hip_z += 0.006 * b
    s.grip_z += 0.010 * b
    s.head_pitch += 0.8 * b
    return s


def shift_weight(s, x, sk):
    """몸무게를 옆으로 (x: −1 오른발 ~ +1 왼발). 골반이 디딘 쪽으로 가고 반대쪽 엉덩이가 내려감."""
    s.hip_x += 0.045 * x
    s.pel_roll += -3.5 * x
    s.chest_roll += 1.5 * x
    s.head_roll += 0.5 * x
    s.grip_x += 0.03 * x
    return s


# 가끔 고개를 돌려 살핌: 왼쪽을 길게 → 돌아옴 → 오른쪽을 흘끗 (한 주기에 한 번씩)
_GLANCE = Curve([(0.0, 0.0), (0.38, 0.0), (0.50, 1.0), (0.64, 1.0), (0.76, 0.0), (0.84, -0.5), (0.92, -0.5)],
                periodic=True)


def player_idle(sk, ph):
    s = stance(sk, "player")
    breathe(s, ph * 2.0, 1.8)
    sway = wave(ph, 0.1)
    shift_weight(s, 1.0 * sway, sk)
    s.hip_z += -0.022 * wave(ph, 0.35)            # 무릎이 굽었다 펴짐
    s.pel_yaw += 3.5 * wave(ph, 0.2)
    s.chest_yaw += 5.0 * wave(ph, 0.3)
    look = _GLANCE(ph)
    s.head_yaw += 27.0 * look + 4.0 * wave(ph, 0.42)
    s.head_pitch -= 3.0 * abs(look)
    s.chest_yaw += 6.0 * look
    s.lamp_yaw += 6.0 * wave(ph, 0.5) + 7.0 * look
    s.lamp_pitch += 2.5 * wave(ph, 0.2, 2)
    s.grip_x += 0.018 * wave(ph, 0.55)
    s.l_flex += 5.0 * wave(ph, 0.6)
    s.l_elbow += 7.0 * wave(ph, 0.7)
    return s


PLAYER_WALK = Gait(
    T=0.6, speed=2.44, beta=0.44, land_bias=0.0, step_w=0.17, toe_out=5.0, knee_out=4.0,
    lift=0.15, lift_skew=0.8,
    # 앞꿈치로 가볍게 디디고(살짝 발끝 내림), 디딤 뒤쪽에서 뒤꿈치가 들리고, 넘길 때 뒤꿈치가 엉덩이 쪽으로
    pitch=[(0.0, -4.0), (0.06, 0.0), (0.22, 0.0), (0.34, -22.0), (0.44, -46.0), (0.56, -68.0), (0.74, -30.0),
           (0.90, -6.0)],
    hip_k=0.885, hip_y=0.06, bob=0.024, bob_at=0.22, sway=0.014, surge=0.008,
    pel_yaw=10.0, pel_roll=3.5, pel_roll_at=0.20, pel_pitch=10.0,
    chest_yaw=11.0, chest_roll=-1.5, lean=21.0, lean_osc=1.2, head_pitch=4.0, head_follow=0.12,
    arm=dict(mid=-8.0, amp=24.0, lag=0.02, abd=17.0, twist=20.0, elbow=62.0, elbow_amp=12.0, pron=0.0, curl=32.0),
    grip=(-0.29, -0.22, 0.89), grip_swing=(0.006, 0.022, 0.55), pole=(-0.55, 0.8, -0.25),
    lamp=(0.0, 9.0), lamp_sweep=(2.0, 1.5))


def player_walk(sk, ph):
    return PLAYER_WALK.spec(sk, ph)


def ease_out_back(t, k=1.4):
    """끝을 살짝 지나쳤다가 돌아옴."""
    t = min(max(t, 0.0), 1.0) - 1.0
    return t * t * ((k + 1.0) * t + k) + 1.0


def player_interact(sk, t, dur):
    """왼손을 앞으로 뻗고 몸을 숙여 들여다봄. 끝 자세에서 멈춤."""
    a = stance(sk, "player")
    b = a.copy()
    b.hip_z -= 0.07
    b.hip_y -= 0.05
    b.pel_pitch, b.chest_pitch, b.head_pitch = 20.0, 36.0, 22.0
    b.chest_yaw, b.pel_yaw, b.head_yaw = -9.0, -6.0, -4.0     # 왼어깨가 앞으로
    b.l_flex, b.l_abd, b.l_twist, b.l_elbow, b.l_curl, b.l_pron = 70.0, 6.0, 12.0, 30.0, 12.0, 35.0
    b.clav_l = 10.0
    b.grip_x, b.grip_y, b.grip_z = -0.26, -0.42, 0.82
    b.lamp_yaw, b.lamp_pitch = 8.0, 24.0                      # 손전등으로 물건을 비춤
    b.foot["L"].y -= 0.0
    u = t / dur
    body = ease_out_back(smooth(u / 0.85) if u < 0.85 else 1.0, 0.9)
    arm = ease_out_back(smooth((u - 0.12) / 0.80), 1.2)
    s = mix(a, b, body)
    for f in ("l_flex", "l_abd", "l_twist", "l_elbow", "l_curl", "l_pron", "clav_l"):
        setattr(s, f, lerp(getattr(a, f), getattr(b, f), arm))
    # 뻗기 전에 살짝 움츠림 (예비 동작)
    ant = math.sin(math.pi * smooth(u / 0.3)) if u < 0.3 else 0.0
    s.hip_z += 0.012 * ant
    s.chest_pitch -= 3.0 * ant
    s.l_elbow += 14.0 * ant
    return s


def player_caught(sk, t, dur):
    """들켰다: 움찔 놀라 몸을 펴고 두 손을 반쯤 듦."""
    a = stance(sk, "player")
    b = a.copy()
    b.hip_z = sk.ank_h + sk.leg_len * 0.985
    b.hip_y += 0.03
    b.pel_pitch, b.chest_pitch, b.head_pitch = -3.0, -7.0, -6.0
    b.pel_yaw, b.chest_yaw, b.head_yaw = 0.0, 0.0, 0.0
    b.shrug_l = b.shrug_r = 14.0
    b.l_flex, b.l_abd, b.l_twist, b.l_elbow, b.l_curl, b.l_pron = 18.0, 34.0, -30.0, 118.0, 6.0, -40.0
    b.grip_x, b.grip_y, b.grip_z = -0.40, -0.16, 1.50
    b.pole_x, b.pole_y, b.pole_z = -0.8, 0.5, -0.6
    b.lamp_yaw, b.lamp_pitch = 50.0, -65.0                    # 손을 들어 손전등이 위를 봄
    b.foot["L"].y += 0.03
    b.foot["R"].y -= 0.0
    u = t / dur
    # 0~0.12 움찔(더 웅크림) → 0.5 까지 튀어 오름(지나침) → 가라앉음
    flinch = math.sin(math.pi * min(u / 0.24, 1.0)) if u < 0.24 else 0.0
    rise = ease_out_back(smoother((u - 0.10) / 0.50), 2.2)
    s = mix(a, b, rise)
    s.hip_z -= 0.035 * flinch
    s.shrug_l += 10.0 * flinch
    s.shrug_r += 10.0 * flinch
    s.chest_pitch += 4.0 * flinch
    s.head_pitch -= 6.0 * flinch
    # 가라앉으며 무릎이 살짝 굽음
    settle = smooth((u - 0.6) / 0.4)
    s.hip_z -= 0.02 * settle
    s.shrug_l -= 5.0 * settle
    s.shrug_r -= 5.0 * settle
    return s


def guard_idle(sk, ph):
    s = stance(sk, "guard")
    breathe(s, ph, 2.6)
    shift_weight(s, 1.5 * wave(ph, 0.15), sk)
    s.hip_z -= 0.006 + 0.008 * wave(ph, 0.15, 2)      # 무게를 옮길 때 무릎이 살짝 굽음
    s.chest_yaw += 4.0 * wave(ph, 0.4)
    s.pel_yaw += 2.0 * wave(ph, 0.3)
    s.head_yaw += 13.0 * wave(ph, 0.55)
    s.head_pitch += 2.5 * wave(ph, 0.2, 2)
    s.lamp_yaw += 10.0 * wave(ph, 0.6)
    s.lamp_pitch += 5.0 * wave(ph, 0.1, 2)
    s.grip_y += 0.020 * wave(ph, 0.3)
    s.l_flex += 5.0 * wave(ph, 0.65)
    s.l_elbow += 6.0 * wave(ph, 0.75)
    return s


GUARD_WALK = Gait(
    T=16.0 / 15.0, speed=1.33, beta=0.62, land_bias=-0.03, step_w=0.24, toe_out=9.0, knee_out=3.0,
    lift=0.075, lift_skew=0.8,
    # 뒤꿈치로 쿵 디디고 → 평평 → 뒤꿈치 들림 → 발끝으로 밀고 → 넘기며 발끝 듦
    pitch=[(0.0, 20.0), (0.07, 4.0), (0.12, 0.0), (0.36, 0.0), (0.50, -16.0), (0.62, -50.0), (0.70, -48.0),
           (0.84, -6.0), (0.94, 18.0)],
    hip_k=0.975, hip_y=0.07, bob=0.030, bob_at=0.06, sway=0.050, surge=0.010,
    pel_yaw=7.5, pel_roll=5.5, pel_roll_at=0.20, pel_pitch=0.0,
    chest_yaw=8.5, chest_roll=3.5, lean=3.5, lean_osc=1.0, head_pitch=1.0, head_follow=0.2,
    arm=dict(mid=3.0, amp=22.0, lag=0.03, abd=18.0, twist=12.0, elbow=22.0, elbow_amp=9.0, pron=0.0, curl=30.0),
    grip=(-0.38, -0.12, 1.03), grip_swing=(0.01, 0.06, 0.6), pole=(-0.6, 0.8, -0.2),
    lamp=(0.0, 24.0), lamp_sweep=(11.0, 2.5))


def guard_walk(sk, ph):
    return GUARD_WALK.spec(sk, ph)


GUARD_RUN = Gait(
    T=12.0 / 18.0, speed=2.22, beta=0.40, land_bias=0.0, step_w=0.20, toe_out=7.0, knee_out=3.0,
    lift=0.20, lift_skew=0.75,
    pitch=[(0.0, 8.0), (0.05, 0.0), (0.20, 0.0), (0.31, -24.0), (0.40, -52.0), (0.54, -74.0), (0.74, -28.0),
           (0.90, 6.0)],
    hip_k=0.93, hip_y=0.07, bob=0.042, bob_at=0.20, sway=0.02, surge=0.012,
    pel_yaw=9.0, pel_roll=4.0, pel_roll_at=0.20, pel_pitch=6.0,
    chest_yaw=12.0, chest_roll=2.0, lean=13.0, lean_osc=2.0, head_pitch=3.0, head_follow=0.15,
    arm=dict(mid=4.0, amp=34.0, lag=0.02, abd=17.0, twist=24.0, elbow=84.0, elbow_amp=12.0, pron=0.0, curl=45.0),
    # 손전등은 낮게 들고 팔꿈치를 조금 벌림: 높이 들면 손목이 70° 가까이 꺾임
    grip=(-0.40, -0.16, 1.04), grip_swing=(0.01, 0.08, 0.9), pole=(-0.75, 0.65, -0.3),
    lamp=(0.0, 10.0), lamp_sweep=(5.0, 4.0), shrug=3.0)


def guard_run(sk, ph):
    return GUARD_RUN.spec(sk, ph)


# 두리번: 왼쪽 → 멈춤 → 오른쪽 → 멈춤 (머리가 먼저, 윗몸과 손전등이 따라감)
_LOOK = Curve([(0.0, 0.0), (0.16, 1.0), (0.38, 1.0), (0.5, 0.0), (0.66, -1.0), (0.88, -1.0)], periodic=True)


def guard_look(sk, ph):
    s = stance(sk, "guard")
    breathe(s, ph * 2.0, 1.0)
    head = _LOOK(ph + 0.035)
    body = _LOOK(ph)
    lamp = _LOOK(ph - 0.05)
    s.head_yaw += 52.0 * head
    s.head_pitch += 3.0 * abs(head)
    s.chest_yaw += 27.0 * body
    s.pel_yaw += 9.0 * body
    s.chest_pitch += 4.0 * abs(body)
    shift_weight(s, 0.8 * body, sk)
    # 손전등을 들어 보는 쪽을 비춤
    up = 0.35 + 0.65 * abs(lamp)
    yaw = 40.0 * lamp
    s.lamp_yaw = yaw
    s.lamp_pitch = lerp(26.0, 12.0, up)
    c, sn = math.cos(math.radians(yaw * 0.55)), math.sin(math.radians(yaw * 0.55))
    gx, gy = -0.36, -0.22 - 0.06 * up
    s.grip_x = gx * c - gy * sn + 0.045 * 0.8 * body
    s.grip_y = gx * sn + gy * c
    s.grip_z = 1.03 + 0.08 * up
    s.l_flex += 5.0 * body
    s.l_abd += 3.0 * abs(body)
    s.l_elbow += 10.0 * abs(body)
    return s


def guard_alert(sk, t, dur):
    """도둑을 봄: 움찔 물러났다가 한 발 내디디며 손전등을 앞으로 겨눔."""
    a = stance(sk, "guard")
    b = a.copy()
    b.hip_z = sk.ank_h + sk.leg_len * 0.955
    b.hip_y -= 0.07
    b.pel_pitch, b.chest_pitch, b.head_pitch = 8.0, 17.0, 1.0
    b.pel_yaw, b.chest_yaw = 8.0, 14.0                         # 오른어깨(손전등)가 앞으로
    b.foot["L"].y += 0.10
    b.foot["R"].y -= 0.10
    b.foot["L"].pitch = -10.0
    b.foot["L"].toe = 10.0
    b.grip_x, b.grip_y, b.grip_z = -0.25, -0.44, 1.16
    b.pole_x, b.pole_y, b.pole_z = -0.7, 0.5, -0.5
    b.lamp_yaw, b.lamp_pitch = 0.0, 6.0
    b.l_flex, b.l_abd, b.l_twist, b.l_elbow, b.l_curl = -14.0, 26.0, 10.0, 48.0, 50.0
    b.shrug_l = b.shrug_r = 4.0
    u = t / dur
    flinch = math.sin(math.pi * min(u / 0.34, 1.0)) if u < 0.34 else 0.0
    go = ease_out_back(smoother((u - 0.16) / 0.62), 1.6)
    s = mix(a, b, go)
    s.hip_y += 0.035 * flinch
    s.chest_pitch -= 7.0 * flinch
    s.head_pitch -= 5.0 * flinch
    s.shrug_l += 12.0 * flinch
    s.shrug_r += 12.0 * flinch
    s.grip_z += 0.05 * flinch
    s.l_abd += 8.0 * flinch
    # 오른발을 살짝 들어 내디딤
    step = math.sin(math.pi * smooth((u - 0.2) / 0.4)) if 0.2 < u < 0.6 else 0.0
    s.foot["R"].lift = 0.05 * step
    s.foot["R"].plant = 0.0 if step > 0.05 else 1.0
    return s


# 클립 표: 이름 → dict(fn, n 키프레임, fps, loop, speed). 반복 클립의 fn 은 위상, 한 번 재생은 (시간, 길이).
CLIPS = {
    "player": [
        dict(name="idle", fn=player_idle, n=30, fps=12.0, loop=1, speed=0.0),
        dict(name="walk", fn=player_walk, n=12, fps=20.0, loop=1, speed=2.44, gait=PLAYER_WALK),
        dict(name="interact", fn=player_interact, n=11, fps=14.0, loop=0, speed=0.0),
        dict(name="caught", fn=player_caught, n=13, fps=15.0, loop=0, speed=0.0),
    ],
    "guard": [
        dict(name="idle", fn=guard_idle, n=28, fps=8.75, loop=1, speed=0.0),
        dict(name="walk", fn=guard_walk, n=16, fps=15.0, loop=1, speed=1.33, gait=GUARD_WALK),
        dict(name="look", fn=guard_look, n=30, fps=10.0, loop=1, speed=0.0),
        dict(name="run", fn=guard_run, n=12, fps=18.0, loop=1, speed=2.22, gait=GUARD_RUN),
        dict(name="alert", fn=guard_alert, n=10, fps=15.0, loop=0, speed=0.0),
    ],
}


def clip_spec(sk, clip, i):
    """클립의 i 번째 키프레임 Spec."""
    if clip["loop"]:
        return clip["fn"](sk, i / clip["n"])
    dur = (clip["n"] - 1) / clip["fps"]
    return clip["fn"](sk, i / clip["fps"], dur)
