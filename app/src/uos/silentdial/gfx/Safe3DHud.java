package uos.silentdial.gfx;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;
import uos.silentdial.core.Types.SafeStage;

/**
 * 메인 금고 4단계의 게이지 (매 프레임 바뀌는 것 → 글자 층이 아니라 사각형으로, Painter.sprites 두 묶음).
 * 라벨 글자는 Overlay가 같은 자리에 그린다 (자리 상수는 여기 것을 같이 씀).
 * <pre>
 * DRILL  왼쪽 세로 = 드릴 강도(바늘)와 적정 구간(녹색), 위쪽 가로 = 천공 진행, 오른쪽 세로 = 과열
 * BLOW   입김 대기 막대, 좌/우로 쓸어 낸 횟수 칸
 * PICK   철사 칸 (고정한 것 / 지금 것 / 남은 것), 구멍 둘레의 각도 눈금 고리 (바늘 + 숫자 = 지금 다이얼 값, 고정된 철사 자리,
 *        지난 시도 점 = EASY·DEMO만, 밝기 = 가까운 정도), 실린더의 홈 표시, 아래쪽 "가까움" 막대 (마지막 시도의 pickTurn, SET 눈금)
 * </pre>
 * PICK 고리는 구멍의 화면 자리와 철사 방향을 frame()으로 받는다 (GL: Safe3D.pickFrame, flat: 2D 그림의 구멍).
 * <b>천공 진행 게이지는 drillBlur에 따라 읽을 수 없게 된다 (규칙이다, 장식이 아님).</b> 흐림이 BLUR_FULL을 넘으면 화면에 그리는 값은
 * 참값(drillProgress)과 무관한 시간 함수뿐이다: 채워진 끝이 70% 자리로 물러나고, 그 뒤 70~100% 구간에 제멋대로 일렁이는 얼룩만 남는다.
 * <p>
 * flat = 3D 장면 없이 2D 금고 그림 위에 그릴 때 (GLES 없는 VM의 CanvasView, 3D를 못 쓰는 GL): 구멍·쇳가루·철사도 단순한 도형으로 그려
 * 진행만 되게 한다.
 */
final class Safe3DHud {
    // 자리 (800×1280). Overlay의 라벨이 같이 쓴다
    static final float PRESS_X = 58, PRESS_W = 26, PRESS_Y = 430, PRESS_H = 460;
    static final float DEPTH_X = 170, DEPTH_W = 460, DEPTH_Y = 206, DEPTH_H = 16;
    static final float HEAT_X = 716, HEAT_W = 18, HEAT_Y = 600, HEAT_H = 290;
    static final float PIPS_Y = 978, WAIT_Y = 962;
    /** PICK 가까움 막대 (Overlay가 "LAST TRY"·"SET"을 같은 자리에). */
    static final float BAR_X = 170, BAR_W = 460, BAR_Y = 960, BAR_H = 22;
    /** PICK 눈금 고리 반지름 (px). 가운데는 구멍 (3D 카메라가 구멍을 y≈560에 둠, flat은 (400, 560) 고정 확대 그림). */
    static final float RING_R = 190;
    /** PICK 지금 각도 큰 숫자 자리 (고리 아래·막대 위 고정 자리, Overlay가 왼쪽에 "ANGLE"). */
    static final float ANGLE_X = 432, ANGLE_Y = 890, ANGLE_H = 44;
    /** flat(2D) PICK 확대 그림의 가운데. */
    static final float FLAT_CX = 400, FLAT_CY = 560;
    /** 흐림이 이 값을 넘으면 진행 게이지는 참값과 완전히 무관해진다. */
    static final float BLUR_FULL = 0.35f;

    private static final int SPR = Painter.SPRITE, MAX = 320;
    private final float[] solid = new float[MAX * SPR], soft = new float[MAX * SPR];
    private int nSolid, nSoft;
    private float needle = -1, heat, bandK;
    // PICK 고리 자리 (frame): 가운데, 철사 0 방향·25 방향 1m의 화면 벡터, 실린더 각도(rad)·반지름(m), 철사가 지금 가리키는 값, 보이는 정도
    private float fCx = 400, fCy = 620, fUx, fUy = -1, fVx = 1, fVy, fPlug, fPlugR, fWire, fVis, fRing = RING_R;

    /** PICK 눈금 고리를 둘 자리 (Safe3D.pickFrame 또는 flat()). u·v = 철사가 다이얼 0·25를 가리킬 때의 방향 1m가 화면에서 몇 px인지. */
    void frame(float cx, float cy, float ux, float uy, float vx, float vy, float plug, float plugR, float wire, float vis) {
        fCx = cx; fCy = cy; fUx = ux; fUy = uy; fVx = vx; fVy = vy; fPlug = plug; fPlugR = plugR; fWire = wire; fVis = vis; fRing = RING_R;
    }

    void draw(Painter p, RenderSnapshot s, long now, float dt, SafeFx fx, boolean flat) {
        if (s.phase != Phase.PLAYING && s.phase != Phase.ESCAPE || s.mode != Mode.SAFE || s.safeStage == null) return;
        nSolid = nSoft = 0;
        float oy = s.presentation ? 150 : 0;
        double t = now / 1000.0;
        SafeStage st = s.safeStage;
        if (flat) flat(s, now, fx);
        if (st == SafeStage.DRILL) {
            // ---- 강도: 구간 위는 붉게(과함), 구간은 녹색 (그 안에서 돌리고 있으면 밝게 맥박), 바늘은 누르는 동안 떨림 ----
            float lo = clamp(s.drillZoneLo), hi = clamp(Math.max(s.drillZoneHi, s.drillZoneLo));
            boolean in = s.drillOn && s.drillBand == 0;
            bandK += ((in ? 1 : 0) - bandK) * (1 - (float) Math.exp(-dt * 10));
            rect(PRESS_X - 7, PRESS_Y - 7, PRESS_W + 14, PRESS_H + 14, 0.03f, 0.035f, 0.04f, 0.70f);
            rect(PRESS_X, PRESS_Y, PRESS_W, PRESS_H, 0.15f, 0.16f, 0.18f, 0.92f);
            rect(PRESS_X, PRESS_Y, PRESS_W, PRESS_H * (1 - hi), 0.50f, 0.13f, 0.09f, s.drillOn && s.drillBand > 0 ? 0.85f : 0.45f);
            float g = 0.62f + 0.38f * bandK * (0.8f + 0.2f * (float) Math.sin(t * 9));
            rect(PRESS_X, PRESS_Y + PRESS_H * (1 - hi), PRESS_W, PRESS_H * (hi - lo), 0.20f * g, 0.86f * g, 0.40f * g, 0.95f);
            for (int i = 0; i <= 10; i++) rect(PRESS_X - 15, PRESS_Y + PRESS_H * i / 10f - 1, i % 5 == 0 ? 10 : 6, 2, 0.9f, 0.88f, 0.82f, 0.45f);
            float pr = clamp(s.drillPressure);
            if (needle < 0) needle = pr;
            needle += (pr - needle) * (1 - (float) Math.exp(-dt * 18));
            float jit = s.drillOn ? (s.drillBand > 0 ? 3.5f : s.drillBand == 0 ? 1.6f : 0.6f) * (float) Math.sin(now * 0.61) : 0;
            float ny = PRESS_Y + PRESS_H * (1 - needle) + jit;
            rect(PRESS_X - 10, ny - 3, PRESS_W + 20, 6, 0.98f, 0.86f, 0.55f, 1f);
            sprite(solid, PRESS_X + PRESS_W + 16, ny, 6, 6, 0.785f, 0.98f, 0.86f, 0.55f, 1f, true);

            // ---- 진행: 흐려지기 전에는 또렷한 막대, 그 뒤로는 참값을 섞지 않는다 ----
            float w = clamp(s.drillBlur / BLUR_FULL);
            w = w * w * (3 - 2 * w);
            float prog = clamp(s.drillProgress), base = prog + (0.70f - prog) * w, y = DEPTH_Y + oy;
            rect(DEPTH_X - 7, y - 7, DEPTH_W + 14, DEPTH_H + 14, 0.03f, 0.035f, 0.04f, 0.70f);
            rect(DEPTH_X, y, DEPTH_W, DEPTH_H, 0.15f, 0.16f, 0.18f, 0.92f);
            rect(DEPTH_X, y, DEPTH_W * base, DEPTH_H, 0.86f, 0.70f, 0.38f, 1f);
            for (int i = 0; i < 12; i++) {   // 얼룩: 끝이 제각각인 옅은 띠 + 번진 점. w = 0이면 길이 0, w = 1이면 시간만의 함수
                float nz = 0.5f + 0.5f * (float) (Math.sin(t * (1.3 + 0.37 * i) + i * 2.4) * Math.sin(t * (0.7 + 0.21 * i) + i * 1.1));
                float len = prog + (0.70f + 0.31f * nz - prog) * w;
                if (len <= base) continue;
                rect(DEPTH_X + DEPTH_W * base, y, DEPTH_W * (len - base), DEPTH_H, 0.86f, 0.70f, 0.38f, 0.11f);
                sprite(soft, DEPTH_X + DEPTH_W * len, y + DEPTH_H / 2, 26, 15, 0, 0.86f, 0.70f, 0.38f, 0.16f * w, false);
            }
            float tick = 1 - w;   // 눈금도 같이 번져 사라짐
            for (int i = 1; i < 4; i++) rect(DEPTH_X + DEPTH_W * i / 4f - 1, y - 4, 2, DEPTH_H + 8, 0.95f, 0.92f, 0.85f, i == 3 ? 0.8f : 0.5f * tick);
            rect(DEPTH_X + DEPTH_W - 3, y - 6, 3, DEPTH_H + 12, 0.95f, 0.35f, 0.25f, 0.9f);   // 끝 = 관통

            // ---- 과열 ----
            heat += (clamp(s.drillHeat) - heat) * (1 - (float) Math.exp(-dt * 8));
            float blink = heat > 0.7f ? 0.7f + 0.3f * (float) Math.sin(t * 14) : 1;
            if (s.drillLocked) {   // 과열 잠금: 게이지 테두리가 빨갛게 깜빡이고, 아래에 잠금이 풀릴 때까지 남은 막대
                float b = 0.55f + 0.45f * (float) Math.sin(t * 12);
                rect(HEAT_X - 12, HEAT_Y - 12, HEAT_W + 24, HEAT_H + 24, 0.95f, 0.12f, 0.08f, 0.75f * b);
                rect(HEAT_X - 30, HEAT_Y + HEAT_H + 54, 78, 6, 0.9f, 0.88f, 0.82f, 0.25f);
                rect(HEAT_X - 30, HEAT_Y + HEAT_H + 54, 78 * clamp(s.drillLockFrac), 6, 0.95f, 0.25f, 0.15f, 0.95f);
            }
            rect(HEAT_X - 7, HEAT_Y - 7, HEAT_W + 14, HEAT_H + 14, 0.03f, 0.035f, 0.04f, 0.70f);
            rect(HEAT_X, HEAT_Y, HEAT_W, HEAT_H, 0.15f, 0.16f, 0.18f, 0.92f);
            rect(HEAT_X, HEAT_Y + HEAT_H * (1 - heat), HEAT_W, HEAT_H * heat, 0.95f, 0.62f - 0.45f * heat, 0.16f - 0.10f * heat, blink);
        } else if (st == SafeStage.BLOW) {
            // 입김 대기 (센서가 다시 감지할 수 있을 때까지), 쓸어 낸 횟수
            if (s.breathWaitMs > 0) {
                float f = clamp(s.breathWaitMs / (float) GameConfig.BREATH_REARM_MS);
                rect(300, WAIT_Y, 200, 4, 0.9f, 0.88f, 0.82f, 0.25f);
                rect(300, WAIT_Y, 200 * (1 - f), 4, 0.83f, 0.66f, 0.35f, 0.95f);
            }
            int need = Math.max(0, Math.min(16, s.brushNeeded));
            float x0 = 400 - (need * 22 - 6) / 2f;
            for (int i = 0; i < need; i++) {
                boolean done = i < s.brushCount;
                rect(x0 + i * 22, PIPS_Y, 16, 7, done ? 0.83f : 0.9f, done ? 0.66f : 0.88f, done ? 0.35f : 0.82f, done ? 1f : 0.22f);
            }
        } else if (st == SafeStage.PICK) {
            int n = Math.max(0, Math.min(3, s.wireCount));
            float x0 = 400 - (n * 30 - 10) / 2f, y = DEPTH_Y + oy + 26;
            for (int i = 0; i < n; i++) {
                boolean done = i < s.wireIndex, cur = i == s.wireIndex;
                float a = done ? 1f : cur ? 0.55f + 0.35f * (float) Math.sin(t * 5) : 0.22f;
                rect(x0 + i * 30, y, 20, 6, done ? 0.83f : 0.92f, done ? 0.66f : 0.90f, done ? 0.35f : 0.84f, a);
            }
            pick(s, t);
        }
        p.sprites(soft, nSoft, true, false);
        p.sprites(solid, nSolid, false, false);
    }

    /**
     * PICK: 구멍 둘레의 각도 눈금 고리와 가까움 막대. 고리의 각 θ(다이얼 값 v → v × 2π / 100, 시계 방향)는
     * 가운데 + (u cos θ + v sin θ) × 반지름. 숫자는 7세그먼트 사각형 (글자 층을 매 프레임 다시 그리지 않으려고).
     * 자리 (800×1280, 12/09 화면 보고 고침): 고리 가운데 = 구멍 (≈ 400, 560), 반지름 190, 어두운 띠 168~212, 10마다 숫자 반지름 232,
     * 지금 각도 큰 숫자 (ANGLE_X, ANGLE_Y), 막대 BAR_Y 960 (안내 상자 1014보다 위).
     */
    private void pick(RenderSnapshot s, double t) {
        float vis = fVis;
        float ul = (float) Math.sqrt(fUx * fUx + fUy * fUy), vl = (float) Math.sqrt(fVx * fVx + fVy * fVy);
        boolean live = s.wireIndex < s.wireCount && !s.relockOpen;
        if (vis > 0.01f && ul + vl > 1e-3f) {
            float k = 2 * fRing / (ul + vl);   // 1m 벡터 → 고리 반지름 px
            // 바탕: 고리 밑의 반투명 어두운 띠 (36조각) → 밝은 눈금이 금고 표면 위에서도 또렷하게
            for (int i = 0; i < 36; i++) tick(i * (GameConfig.DIAL_MAX + 1) / 36f, k, fRing, 44, (float) (Math.PI * fRing / 36) + 1.5f, 0.02f, 0.02f, 0.03f, 0.62f * vis, true);
            for (int v = 0; v < GameConfig.DIAL_MAX + 1; v += 5) {   // 눈금: 5마다, 10마다 길게, 25마다 더 길고 굵게
                boolean q = v % 25 == 0, ten = v % 10 == 0;
                float len = q ? 34 : ten ? 24 : 14;
                tick(v, k, fRing + 20 - len / 2, len, q ? 3f : ten ? 2.2f : 1.6f, 0.97f, 0.95f, 0.88f, (q || ten ? 1f : 0.8f) * vis, false);
            }
            for (int v = 0; v < GameConfig.DIAL_MAX + 1; v += 10) {   // 10마다 숫자 (고리 바깥)
                float[] q = at(v, k, fRing + 42);
                number(v, q[0], q[1], 17, 0.92f * vis, false);
            }
            // 고정된 철사: 그 각도에 놋쇠 마름모 + 안쪽 짧은 선 ("set" 표시)
            int fixed = s.wireAngles == null ? 0 : Math.min(3, s.wireAngles.length);
            for (int i = 0; i < fixed; i++) {
                tick(s.wireAngles[i], k, fRing - 34, 22, 2f, 0.83f, 0.66f, 0.35f, 0.7f * vis, false);
                dot(s.wireAngles[i], k, fRing, 8, 0.785f, 0.83f, 0.66f, 0.35f, vis);
            }
            // 지난 시도 (EASY·DEMO): 고리 위의 점 (지름 14~22px). 가까울수록 밝은 금색, 멀수록 어두운 회색
            int hn = Math.min(s.pickHistCount, Math.min(s.pickHistAngles.length, s.pickHistTurn.length));
            for (int i = 0; i < hn; i++) {
                float c = clamp(s.pickHistTurn[i]), r = 7 + 4 * c;
                dot(s.pickHistAngles[i], k, fRing, r + 2, 0.785f, 0.02f, 0.02f, 0.02f, 0.8f * vis);   // 테두리
                dot(s.pickHistAngles[i], k, fRing, r, 0.785f, 0.32f + 0.68f * c, 0.32f + 0.52f * c, 0.32f + 0.08f * c, vis);
            }
            // 바늘: 굵은 금색 + 끝 마커 (숫자는 고정 자리에 크게)
            if (live) {
                tick(s.dialValue, k, fRing - 18, 64, 3.5f, 0.02f, 0.02f, 0.02f, 0.6f * vis, false);   // 그림자
                tick(s.dialValue, k, fRing - 18, 60, 2.6f, 1f, 0.84f, 0.40f, vis, false);
                dot(s.dialValue, k, fRing + 18, 9, 0.785f, 1f, 0.84f, 0.40f, vis);
            }
            // 실린더의 홈: 실린더와 같이 도는 짧은 선 (철사 0 방향에서 시작, 렌치로 돌린 만큼 시계 방향)
            if (fPlugR > 0) {
                float c = (float) Math.cos(fPlug), sn = (float) Math.sin(fPlug);
                float gx = (fUx * c + fVx * sn) * fPlugR, gy = (fUy * c + fVy * sn) * fPlugR;
                float gl = (float) Math.sqrt(gx * gx + gy * gy);
                if (gl > 2) {
                    float rot = (float) Math.atan2(gy, gx);
                    sprite(solid, fCx + gx * 0.55f, fCy + gy * 0.55f, gl * 0.45f, 2.2f, rot, 0.05f, 0.04f, 0.03f, 0.85f * vis, true);
                    sprite(solid, fCx + gx * 1.08f, fCy + gy * 1.08f, 3.5f, 3.5f, 0.785f, 0.98f, 0.80f, 0.45f, vis, true);
                }
            }
        }
        // 지금 각도: 고정 자리의 큰 숫자 (바늘이 어디를 가리키든 막대와 겹치지 않게)
        if (live) number(s.dialValue, ANGLE_X, ANGLE_Y, ANGLE_H, 1f, true);
        // 가까움 막대: 마지막 시도의 pickTurn. 시도마다 0에서 차오름, SET 눈금 (그 위 = 고정)
        float bx = BAR_X, by = BAR_Y, setK = clamp(s.pickSetTurn);
        rect(bx - 7, by - 7, BAR_W + 14, BAR_H + 14, 0.03f, 0.035f, 0.04f, 0.80f);
        rect(bx, by, BAR_W, BAR_H, 0.15f, 0.16f, 0.18f, 0.92f);
        rect(bx + BAR_W * setK, by, BAR_W * (1 - setK), BAR_H, 0.20f, 0.55f, 0.30f, 0.45f);
        if (s.pickAttempts > 0) {
            float grow = clamp(s.pickAttemptMs / 320f);
            grow = 1 - (1 - grow) * (1 - grow) * (1 - grow);
            float val = clamp(s.pickTurn) * grow;
            boolean set = s.pickTurn >= 0.999f;
            float fade = set ? 1 - clamp((s.pickAttemptMs - 700) / 300f) : 1;   // 고정 뒤: 잠시 가득 찼다가 다음 철사를 위해 비움 (1초)
            float c = clamp(s.pickTurn);
            rect(bx, by, BAR_W * val, BAR_H, set ? 0.30f : 0.40f + 0.55f * c, set ? 0.90f : 0.55f + 0.25f * c, set ? 0.45f : 0.85f - 0.55f * c, fade);
            if (s.pickAttemptMs < 400) sprite(soft, bx + BAR_W * val, by + BAR_H / 2, 26, 20, 0, 1f, 0.9f, 0.7f, 0.6f * (1 - s.pickAttemptMs / 400f) * fade, false);
        }
        for (int i = 1; i < 4; i++) rect(bx + BAR_W * i / 4f - 1, by - 3, 2, BAR_H + 6, 0.95f, 0.92f, 0.85f, 0.35f);
        rect(bx + BAR_W * setK - 2, by - 9, 4, BAR_H + 18, 0.83f, 0.66f, 0.35f, 1f);   // SET 눈금
    }

    /** 막대가 비어 있어 "PRESS CENTER TO PROBE"를 보일 때 (Overlay도 같은 조건). 고정 뒤 1초가 지나면 다시 빈 막대. */
    static boolean pickPrompt(RenderSnapshot s) {
        return s.pickAttempts == 0 || s.pickTurn >= 0.999f && s.pickAttemptMs >= 1000;
    }

    /** 고리 위 다이얼 값 v, 가운데에서 r px 자리 (공유 배열: 바로 써야 함). */
    private final float[] atXY = new float[2];
    private float[] at(float v, float k, float r) {
        float th = v * (float) (2 * Math.PI / (GameConfig.DIAL_MAX + 1));
        float c = (float) Math.cos(th), sn = (float) Math.sin(th);
        float dx = (fUx * c + fVx * sn) * k, dy = (fUy * c + fVy * sn) * k, dl = Math.max(1e-3f, (float) Math.sqrt(dx * dx + dy * dy));
        atXY[0] = fCx + dx / dl * r; atXY[1] = fCy + dy / dl * r;
        return atXY;
    }

    /** 고리 위 다이얼 값 v 자리의 반지름 방향 짧은 선 (r = 가운데까지의 거리 px, len = 길이). */
    private void tick(float v, float k, float r, float len, float half, float cr, float cg, float cb, float a, boolean across) {
        float th = v * (float) (2 * Math.PI / (GameConfig.DIAL_MAX + 1));
        float c = (float) Math.cos(th), sn = (float) Math.sin(th);
        float dx = (fUx * c + fVx * sn) * k, dy = (fUy * c + fVy * sn) * k, dl = Math.max(1e-3f, (float) Math.sqrt(dx * dx + dy * dy));
        dx /= dl; dy /= dl;
        // across = 고리 밑 띠 조각 (len = 띠 두께, half = 둘레 방향 반폭). 그리는 법은 같음
        sprite(solid, fCx + dx * r, fCy + dy * r, len / 2, half, (float) Math.atan2(dy, dx), cr, cg, cb, a, true);
    }

    /** 고리 위 다이얼 값 v 자리의 점 (rot = 0.785이면 마름모). */
    private void dot(float v, float k, float r, float size, float rot, float cr, float cg, float cb, float a) {
        float th = v * (float) (2 * Math.PI / (GameConfig.DIAL_MAX + 1));
        float c = (float) Math.cos(th), sn = (float) Math.sin(th);
        float dx = (fUx * c + fVx * sn) * k, dy = (fUy * c + fVy * sn) * k, dl = Math.max(1e-3f, (float) Math.sqrt(dx * dx + dy * dy));
        sprite(rot == 0 ? soft : solid, fCx + dx / dl * r, fCy + dy / dl * r, size, size, rot, cr, cg, cb, a, rot != 0);
    }

    // 7세그먼트: a b c d e f g (위, 오른쪽 위, 오른쪽 아래, 아래, 왼쪽 아래, 왼쪽 위, 가운데)
    private static final int[] SEG = { 0x3f, 0x06, 0x5b, 0x4f, 0x66, 0x6d, 0x7d, 0x07, 0x7f, 0x6f };

    /** 두 자리 숫자 (00~99), 가운데 (x, y), 글자 높이 h. 사각형 14개까지. */
    private void number(int v, float x, float y, float h, float a, boolean twoDigits) {
        v = Math.max(0, Math.min(99, v));
        float w = h * 0.5f, gap = h * 0.24f;
        if (twoDigits) {
            rect(x - w - gap / 2 - 10, y - h / 2 - 8, 2 * w + gap + 20, h + 16, 0.03f, 0.035f, 0.04f, 0.80f * a);
            digit(v / 10, x - (w + gap) / 2, y, w, h, a);
            digit(v % 10, x + (w + gap) / 2, y, w, h, a);
        } else if (v < 10) digit(v, x, y, w, h, a);
        else { digit(v / 10, x - (w + gap) / 2, y, w, h, a); digit(v % 10, x + (w + gap) / 2, y, w, h, a); }
    }

    private void digit(int d, float cx, float cy, float w, float h, float a) {
        int m = SEG[d];
        float t = Math.max(2.2f, h * 0.12f), x0 = cx - w / 2, y0 = cy - h / 2, hh = h / 2;
        if ((m & 1) != 0) rect(x0, y0, w, t, 0.98f, 0.86f, 0.55f, a);
        if ((m & 2) != 0) rect(x0 + w - t, y0, t, hh, 0.98f, 0.86f, 0.55f, a);
        if ((m & 4) != 0) rect(x0 + w - t, y0 + hh, t, hh, 0.98f, 0.86f, 0.55f, a);
        if ((m & 8) != 0) rect(x0, y0 + h - t, w, t, 0.98f, 0.86f, 0.55f, a);
        if ((m & 16) != 0) rect(x0, y0 + hh, t, hh, 0.98f, 0.86f, 0.55f, a);
        if ((m & 32) != 0) rect(x0, y0, t, hh, 0.98f, 0.86f, 0.55f, a);
        if ((m & 64) != 0) rect(x0, y0 + hh - t / 2, w, t, 0.98f, 0.86f, 0.55f, a);
    }

    /** 2D 금고 그림 위 (3D가 없을 때): 구멍, 쇳가루, 실린더와 철사. 그림의 카메라(fx)에 맞춰 다이얼 오른쪽 위에. */
    private void flat(RenderSnapshot s, long now, SafeFx fx) {
        float z = fx.zoom, hx = fx.camX + Safe3DFallback.HX * 1000 * z, hy = fx.camY - Safe3DFallback.HY * 1000 * z, r = 13 * z;
        SafeStage st = s.safeStage;
        boolean open = st != SafeStage.DRILL || s.drillThrough || s.glassBreaks > 0 || s.drillProgress > 0.03f;   // 조금이라도 뚫었으면 구멍
        if (!open) sprite(solid, hx, hy, r * 1.5f, r * 1.5f, 0.785f, 0.55f, 0.58f, 0.62f, 1f, true);
        else sprite(soft, hx, hy, r * 1.25f, r * 1.25f, 0, 0.02f, 0.02f, 0.02f, 1f, false);
        if (st == SafeStage.DRILL && s.drillOn) {   // 돌고 있음: 구간 안이면 불빛, 과하면 붉게
            float f = 0.6f + 0.4f * (float) Math.sin(now * 0.05);
            if (s.drillBand >= 0) sprite(soft, hx, hy, r * 3, r * 3, 0, 1f, s.drillBand > 0 ? 0.3f : 0.75f, 0.2f, 0.7f * f, false);
            rect(hx + r, hy + r, 90 * z, 12 * z, 0.25f, 0.5f, 0.55f, 1f);
        }
        if (st == SafeStage.BLOW)
            for (int i = 0; i < 7; i++) {
                double a = i * 0.9;
                sprite(soft, hx + (float) Math.cos(a) * r * (0.6f + 0.2f * i), hy + (float) Math.sin(a) * r * 0.7f + i * 3 * z, r, r * 0.8f, 0, 0.6f, 0.62f, 0.66f, clamp(s.chipsAlpha), false);
            }
        if (st == SafeStage.PICK) {   // 3D와 같은 배치: 구멍을 (FLAT_CX, FLAT_CY)에 크게 (확대 그림)
            z = 2.1f; hx = FLAT_CX; hy = FLAT_CY; r = 13 * z;
            sprite(soft, hx, hy, 150, 150, 0, 0.30f, 0.29f, 0.27f, 0.95f, false);   // 금고 표면
            sprite(soft, hx, hy, r * 1.25f, r * 1.25f, 0, 0.02f, 0.02f, 0.02f, 1f, false);
        }
        if (st == SafeStage.PICK || st == SafeStage.DIAL) {
            sprite(solid, hx, hy, r * 0.7f, r * 0.7f, 0.785f, 0.72f, 0.56f, 0.28f, 1f, true);
            float turn = st == SafeStage.DIAL || s.relockOpen ? 1 : s.pickAttemptMs < 450 ? clamp(s.pickTurn) * (float) Math.sin(clamp(s.pickAttemptMs / 450f) * Math.PI) : 0;
            float tr = turn * 1.4f;
            wire(hx, hy, 90 + (float) Math.toDegrees(tr), 60 * z, 3.2f * z, 0.36f, 0.37f, 0.40f);   // 렌치 (아래로 꽂힘, 돌려 보면 같이 돎): 어둡게
            int fixed = s.wireAngles == null ? 0 : Math.min(3, s.wireAngles.length);
            for (int i = 0; i < fixed; i++) wire(hx, hy, s.wireAngles[i] * 3.6f - 90, 70 * z, 2f * z, 0.48f, 0.40f, 0.26f);   // 고정된 철사: 어둡게
            if (st == SafeStage.PICK && s.wireIndex < s.wireCount) {   // 지금 철사: 밝은 금색 + 윤곽
                wire(hx, hy, s.dialValue * 3.6f - 90, 80 * z, 3.6f * z, 0.05f, 0.04f, 0.02f);
                wire(hx, hy, s.dialValue * 3.6f - 90, 78 * z, 2.2f * z, 1f, 0.86f, 0.42f);
            }
            // 눈금 고리 (단순): 다이얼 0 = 위, 시계 방향. 1m = 1000 × z px, 실린더 홈은 렌치와 같이 돎
            frame(hx, hy, 0, -1000 * z, 1000 * z, 0, tr, 0.0068f, s.dialValue, 1);
            if (st == SafeStage.DIAL) fRing = 96 * z;
        }
    }

    /** (x, y)에서 deg 방향(0 = 오른쪽, 시계 방향)으로 뻗은 막대. */
    private void wire(float x, float y, float deg, float len, float half, float r, float g, float b) {
        float a = (float) Math.toRadians(deg);
        sprite(solid, x + (float) Math.cos(a) * len / 2, y + (float) Math.sin(a) * len / 2, len / 2, half, a, r, g, b, 1f, true);
    }

    private void rect(float x, float y, float w, float h, float r, float g, float b, float a) {
        if (w <= 0 || h <= 0) return;
        sprite(solid, x + w / 2, y + h / 2, w / 2, h / 2, 0, r, g, b, a, true);
    }

    private void sprite(float[] v, float x, float y, float hw, float hh, float rot, float r, float g, float b, float a, boolean isSolid) {
        int n = isSolid ? nSolid : nSoft;
        if (n >= MAX || a <= 0.004f) return;
        int o = n * SPR;
        v[o] = x; v[o + 1] = y; v[o + 2] = hw; v[o + 3] = hh; v[o + 4] = rot; v[o + 5] = r; v[o + 6] = g; v[o + 7] = b; v[o + 8] = Math.min(1f, a);
        if (isSolid) nSolid++; else nSoft++;
    }

    private static float clamp(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
}
