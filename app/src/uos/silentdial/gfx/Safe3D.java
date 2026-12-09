package uos.silentdial.gfx;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.util.Log;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;

/**
 * 메인 금고의 1인칭 3D 장면 (docs/upgrade.md, GLES 2.0). 스냅샷만 읽고 규칙에는 관여하지 않는다.
 * <p>
 * 그리기: 깊이 버퍼를 지우고 한 패스. 메시는 Sds(없으면 Safe3DFallback) 하나를 VBO/IBO에 올려 두고 부품마다
 * glDrawElements 한 번 (부품 행렬 uM만 바꿈, 프레임당 14번 안쪽). 빛은 화소 셰이더 하나(Shaders.safe3d):
 * 구운 색 × (주변광 + 손전등 스폿 + 금고 안 따뜻한 빛) + 스페큘러. FBO 없음.
 * 불티·쇳가루·연기·유리 파편·먼지·빛 번짐은 미리 만든 배열에서 화면 좌표로 옮겨 Painter.sprites 세 묶음으로 낸다.
 * <p>
 * 단계 (스냅샷 safeStage, 카메라는 단계가 바뀔 때 부드럽게 옮겨 감):
 * DRILL 드릴이 오른쪽 아래에서 구멍을 겨눈 중거리 · BLOW 구멍에 다가감 · PICK 구멍 정면 클로즈업 ·
 * DIAL 다이얼 정면 (구멍과 철사가 오른쪽 위에 남음) · OPENING 빗장 → 손잡이 휠 → 문 → 장부·편지 → 경보 (GameConfig.MAIN_OPEN_*).
 * <p>
 * 프레임 중 new 없음: 행렬·카메라·입자는 모두 미리 만든 배열. 행렬은 직접 계산 (android.opengl.Matrix JNI를 쓰지 않음).
 */
final class Safe3D {
    private static final String TAG = "SilentDial";
    // 부품 번호 = Sds.NAMES 순서
    private static final int BODY = 0, INTERIOR = 1, DOOR = 2, DIAL = 3, HANDLE = 4, CAP = 5, HOLE = 6, PLUG = 7, CHIPS = 8,
            DRILL = 9, BIT = 10, WRENCH = 11, WIRE = 12, LEDGER = 13, ENVELOPE = 14, GLASS = 15, PARTS = 16;
    /** 부품별 스페큘러 세기 (광택 그림이 있으면 거기에 곱해진다). */
    private static final float[] SPEC = { 0.10f, 0.05f, 0.20f, 0.16f, 0.60f, 0.35f, 0.30f, 0.40f, 0.70f, 0.35f, 0.90f, 0.60f, 0.70f, 0.08f, 0.05f, 1.5f };

    // 장면 상태: SafeStage 순서 0~3, 4 = 문 열림
    private static final int ST_DRILL = 0, ST_BLOW = 1, ST_PICK = 2, ST_DIAL = 3, ST_OPEN = 4;

    // ---- 조절값 ----
    static final float FOV_TAN = 0.4663f;                 // tan(세로 시야각 50° / 2)
    private static final float ASPECT = 800f / 1280f;
    private static final float DRILL_BACK = 0.035f;       // 방아쇠를 놓으면 날 끝이 이만큼 물러남 (m)
    private static final float DRILL_SINK = 0.020f;       // 흐려지기 전까지 날이 파고드는 깊이 (구멍 부품 깊이 +0.006..−0.020에 맞춤, 12/09)
    private static final float DRILL_PLUNGE = 0.024f;     // 관통 순간 쑥 들어가는 깊이
    private static final float PLUG_TURN = 1.40f;         // 실린더가 끝까지 돈 각도 (rad, 약 80°)
    private static final float DOOR_OPEN = 1.88f;         // 문이 다 열린 각도 (rad, 약 108°)
    private static final int ENTER_MS = 650;              // 맵에서 들어올 때 다가가며 밝아지는 시간

    private boolean ready, fallback, metalMap;
    private SceneRenderer.Prog prog;
    private int uVP, uM, uEye, uLPos, uL2Pos, uSpot, uAmb, uL2Col, uEmit, uPost, uLK, uMat;
    private int vbo, ibo, tex, texM;
    private final int[] pFirst = new int[PARTS], pCount = new int[PARTS];
    private final float[][] pivot = new float[PARTS][3], axis = new float[PARTS][3];

    // 행렬 (열 우선)
    private final float[] proj = new float[16], view = new float[16], vp = new float[16];
    private final float[] mI = new float[16], mDoor = new float[16], mA = new float[16], mB = new float[16];
    private final float[] v3 = new float[3], sc = new float[3], sc2 = new float[3];

    // 카메라
    private final float[] eye = new float[3], tgt = new float[3], fromEye = new float[3], fromTgt = new float[3];
    private final float[] pe = new float[3], pt = new float[3], right = new float[3], up = new float[3];
    private static final int KEYS = 11;
    private final float[] keyT = { 0, 700, 1200, 1900, 2900, 3900, 5900, 6800, 7900, 8500, 9000 };
    private final boolean[] keyEase = { true, true, false, true, false, true, false, true, false, true, false };
    private final float[][] keyEye = new float[KEYS][3], keyTgt = new float[KEYS][3];
    private float camDist = 1, nearZ = 0.05f, fadeOut, frameDt;

    // 장면 추적
    private long lastDraw, stateAt, enterAt, camAt;
    private int state = -1, camDur = 900;
    private float openT;                                  // 문 열림 시각 (ms, 스냅샷 openingMs를 프레임마다 부드럽게 따라감)
    // DRILL
    private float lockK;                                  // 과열 잠금 연출 0..1 (드릴이 더 물러남)
    private float engage, plunge, bitAngle, spin, drillGone, chipsGrow, heatS, sparkAcc, chipAcc, smokeAcc, shakeAmp;
    private boolean lastThrough;
    private int lastBreaks;
    private long throughAt = -100000, breakAt = -100000;
    // BLOW
    private float chipsShown, lastChips = 1;
    private long breathAt = -100000;
    private int lastBrush;
    // PICK
    private int lastAttempts, lastWire;
    private long attemptAt = -100000, wireAt = -100000, toolAt = -100000;
    private float attemptTurn, plugAngle, plugRest, wireDeg, wireVel;
    private boolean attemptSet, attemptLast;
    // PICK 화면 눈금 (Safe3DHud): 철사가 다이얼 0일 때 뻗는 방향(단위, 축에 수직), 철사 길이·실린더 반지름 (m). init에서 메시로 잼
    private final float[] wireTip = { 0, 1, 0 }, wirePerp = new float[3];
    private final float[] tipFix = new float[3];   // 날 끝(pivot[BIT])을 구멍 가운데(pivot[HOLE])로 옮기는 양 (에셋이 어긋나 있어도 정확히 겨누게)
    private float wireLen = 0.05f, plugR = 0.0068f;
    // drawOver에서 채움: 구멍 가운데 화면 자리, 철사 0·25 방향 1m의 화면 벡터 (px), 보이는 정도
    private float hudCx, hudCy, hudUx, hudUy, hudVx, hudVy, hudVis;
    // DIAL / OPENING
    private float dialK, doorAngle, handleAngle;
    private int bolts;
    private boolean motes;

    // 입자: x, y, z, vx, vy, vz, 나이, 수명, 크기(m), 종류, 씨앗
    private static final int NP = 180, PS = 11;
    private static final int K_SPARK = 0, K_CHIP = 1, K_SMOKE = 2, K_SHARD = 3, K_MOTE = 4, K_PUFF = 5;
    private final float[] pa = new float[NP * PS];
    private int pNext, seed = 12345;
    private static final int SPR = Painter.SPRITE, BATCH = 96;
    private final float[] sAdd = new float[BATCH * SPR], sSoft = new float[BATCH * SPR], sSolid = new float[BATCH * SPR];
    private int nAdd, nSoft, nSolid;
    private static final float[] CRACK = { 0.3f, 1.0f, 1.25f, 0.7f, 2.2f, 0.9f, 2.9f, 0.55f, 3.7f, 1.0f, 4.5f, 0.75f, 5.3f, 0.9f, 5.95f, 0.6f };   // 각도(rad), 길이

    /** GL 문맥이 생겼을 때 한 번. 못 만들면 false → 부르는 쪽은 2D 금고 그림으로 그린다. */
    boolean init(AssetManager am) {
        ready = false;
        try {
            Sds m = Sds.load(am, "safe_main");
            fallback = m == null;
            if (fallback) m = Safe3DFallback.build();
            for (int i = 0; i < PARTS; i++) {
                Sds.Part p = m.part(Sds.NAMES[i]);
                pFirst[i] = p.first; pCount[i] = p.count;
                System.arraycopy(p.pivot, 0, pivot[i], 0, 3);
                System.arraycopy(p.axis, 0, axis[i], 0, 3);
                Sds.normalize(axis[i]);
            }
            // 축 방향을 맞춤: 문 경첩은 위(+y), 나머지는 보는 사람 쪽(+z). 그래야 각도의 부호가 에셋과 무관하게 같다
            if (axis[DOOR][1] < 0) flip(axis[DOOR]);
            for (int i = DIAL; i <= WIRE; i++) if (axis[i][2] < 0) flip(axis[i]);
            metalMap = m.metal != null;
            measure(m);
            for (int i = 0; i < 3; i++) tipFix[i] = pivot[HOLE][i] - pivot[BIT][i];
            float fix = (float) Math.sqrt(tipFix[0] * tipFix[0] + tipFix[1] * tipFix[1] + tipFix[2] * tipFix[2]);
            if (fix > 0.05f) { Log.w(TAG, "safe3d: bit tip " + fix + " m from the hole, not moved"); tipFix[0] = tipFix[1] = tipFix[2] = 0; }
            prog = new SceneRenderer.Prog(Shaders.VS_S3, Shaders.safe3d(metalMap), "aPos", "aUV", "aNrm");
            uVP = prog.u("uVP"); uM = prog.u("uM"); uEye = prog.u("uEye"); uLPos = prog.u("uLPos"); uL2Pos = prog.u("uL2Pos");
            uSpot = prog.u("uSpot"); uAmb = prog.u("uAmb"); uL2Col = prog.u("uL2Col"); uEmit = prog.u("uEmit"); uPost = prog.u("uPost");
            uLK = prog.u("uLK"); uMat = prog.u("uMat");
            GLES20.glUseProgram(prog.id);
            GLES20.glUniform1i(prog.u("uTex"), 0);
            if (metalMap) GLES20.glUniform1i(prog.u("uTexM"), 1);
            int[] id = new int[2];
            GLES20.glGenBuffers(2, id, 0);
            vbo = id[0]; ibo = id[1];
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, m.vertexCount * Sds.STRIDE, m.vertices, GLES20.GL_STATIC_DRAW);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ibo);
            GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, m.indexCount * 2, m.index, GLES20.GL_STATIC_DRAW);
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
            tex = texture(m.texture);
            texM = metalMap ? texture(m.metal) : 0;
            Log.i(TAG, "safe3d: " + m.source + ", " + m.indexCount / 3 + " tri, hole at (" + pivot[HOLE][0] + ", " + pivot[HOLE][1] + ")");
            m.release();
            identity(mI);
            keys();
            state = -1; lastDraw = 0;
            ready = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "safe3d off (2D safe instead): " + e);
        }
        return ready;
    }

    boolean ready() { return ready; }

    /** 철사 끝 방향과 길이, 실린더 반지름을 메시에서 잰다 (PICK 눈금 고리를 진짜 철사 방향에 맞추려고). 못 재면 대체 메시 값 그대로. */
    private void measure(Sds m) {
        try {
            float len = reach(m, WIRE, v3);
            if (len > 0.004f) { wireLen = len; copy(wireTip, v3); }
            float r = reach(m, PLUG, v3);
            if (r > 0.001f) plugR = r;
        } catch (RuntimeException e) {
            Log.w(TAG, "safe3d: wire/plug size not measured: " + e);
        }
        float[] a = axis[WIRE], t = wireTip;   // 다이얼 25 방향 = 축 둘레로 시계 방향 90° = −(축 × 끝)
        wirePerp[0] = -(a[1] * t[2] - a[2] * t[1]); wirePerp[1] = -(a[2] * t[0] - a[0] * t[2]); wirePerp[2] = -(a[0] * t[1] - a[1] * t[0]);
    }

    /** 부품 id의 꼭짓점 가운데 축에 수직으로 pivot에서 가장 먼 것까지의 거리. dir = 그쪽 단위 벡터. */
    private float reach(Sds m, int id, float[] dir) {
        java.nio.ByteBuffer vb = m.vertices.duplicate().order(m.vertices.order()), ib = m.index.duplicate().order(m.index.order());
        float[] p = pivot[id], a = axis[id];
        float best = 0;
        for (int i = pFirst[id], e = pFirst[id] + pCount[id]; i < e; i++) {
            int v = (ib.getShort(i * 2) & 0xffff) * Sds.STRIDE;
            float x = vb.getFloat(v) - p[0], y = vb.getFloat(v + 4) - p[1], z = vb.getFloat(v + 8) - p[2];
            float k = x * a[0] + y * a[1] + z * a[2];
            x -= a[0] * k; y -= a[1] * k; z -= a[2] * k;
            float d = (float) Math.sqrt(x * x + y * y + z * z);
            if (d > best) { best = d; dir[0] = x / d; dir[1] = y / d; dir[2] = z / d; }
        }
        return best;
    }

    /** PICK 눈금 고리의 자리를 HUD에 넘긴다 (drawOver 다음, Safe3DHud.draw 앞). */
    void pickFrame(Safe3DHud hud) {
        hud.frame(hudCx, hudCy, hudUx, hudUy, hudVx, hudVy, plugAngle, plugR, wireDeg / 3.6f, hudVis);
    }

    private static void flip(float[] v) { v[0] = -v[0]; v[1] = -v[1]; v[2] = -v[2]; }

    private static int texture(Bitmap b) {
        int[] id = new int[1];
        GLES20.glGenTextures(1, id, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
        int w = b.getWidth(), h = b.getHeight();
        if ((w & (w - 1)) == 0 && (h & (h - 1)) == 0) {   // 2의 거듭제곱이면 밉맵 (멀리서 볼 때 눈금·긁힌 자국이 지글거리지 않게)
            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_NEAREST);
        } else GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        return id[0];
    }

    /** 문 열림 카메라 길 (부품 자리에서 한 번 계산). 0번은 열리기 시작한 순간의 자리로 그때 채운다. */
    private void keys() {
        float[] w = pivot[HANDLE], l = pivot[LEDGER];
        key(1, 0.10f, -0.04f, 1.85f, 0f, -0.04f, 0f);                                        // 물러나 문 전체
        key(2, 0.09f, -0.05f, 1.74f, 0f, -0.05f, 0f);
        key(3, w[0] + 0.17f, w[1] + 0.12f, w[2] + 0.66f, w[0], w[1] + 0.03f, w[2]);          // 손잡이 휠
        key(4, w[0] + 0.15f, w[1] + 0.10f, w[2] + 0.58f, w[0], w[1] + 0.03f, w[2]);
        key(5, 0.42f, 0.06f, 1.72f, 0.02f, -0.06f, -0.05f);                                  // 문이 열리는 것을 비켜서서
        key(6, 0.30f, 0.04f, 1.38f, 0f, -0.08f, -0.15f);
        key(7, l[0] + 0.14f, l[1] + 0.20f, l[2] + 0.86f, l[0] + 0.05f, l[1], l[2]);          // 선반의 장부·편지
        key(8, l[0] + 0.12f, l[1] + 0.17f, l[2] + 0.74f, l[0] + 0.05f, l[1], l[2]);
        key(9, 0.35f, 0.05f, 1.30f, 0.9f, 0.10f, 0.4f);                                      // 경보: 고개를 돌려 탈출로
        key(10, 0.50f, 0f, 1.50f, 2.5f, 0f, 1.2f);
    }

    private void key(int i, float ex, float ey, float ez, float tx, float ty, float tz) {
        keyEye[i][0] = ex; keyEye[i][1] = ey; keyEye[i][2] = ez; keyTgt[i][0] = tx; keyTgt[i][1] = ty; keyTgt[i][2] = tz;
    }

    // ------------------------------------------------------------------
    // 한 프레임
    // ------------------------------------------------------------------

    /**
     * 금고 장면의 3D 메시를 지금 뷰포트에 그린다. gray·dark·lightOn은 SceneRenderer의 손전등 가림 값, fx는 이미 update()한 SafeFx
     * (다이얼 스프링·흔들림·딸깍). 드로우콜 수를 돌려준다. 돌아올 때 GL 상태는 SceneRenderer의 평소 상태(깊이 끔, 섞기 켬,
     * 버퍼 묶음 없음, 텍스처 단위 0)지만 셰이더·텍스처·정점 포인터는 바뀌어 있으므로 부른 쪽이 캐시를 버려야 한다.
     * 그다음 drawOver()로 장면 위의 2D 효과를 그린다.
     */
    int draw(RenderSnapshot s, long now, float dt, float gray, float dark, float lightOn, SafeFx fx) {
        boolean live = s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE;
        if (!live) dt = 0;   // 일시정지: 멈춘 채로 보임
        int st = s.mode == Mode.OPENING ? ST_OPEN : s.safeStage == null ? ST_DIAL : s.safeStage.ordinal();
        boolean entered = lastDraw == 0 || now - lastDraw > 250;
        lastDraw = now;
        track(s, now, dt, st, entered);
        camera(s, now, st, fx);
        float fade = Math.min(1f, (now - enterAt) / 400f);
        fadeOut = st == ST_OPEN ? clamp((openT - (GameConfig.MAIN_OPENING_MS - 320)) / 300f) : 0;   // 경보 끝: 어두워지며 맵으로
        frameDt = dt;
        return render(s, now, st, gray, dark, lightOn, fx, fade * (1 - fadeOut));
    }

    /** 스냅샷 변화 → 움직임 상태. */
    private void track(RenderSnapshot s, long now, float dt, int st, boolean entered) {
        if (entered) {   // 장면에 막 들어옴: 지난 연출을 잇지 않고 지금 상태에 맞춤
            state = st; stateAt = now - 10000; enterAt = now; camAt = now; camDur = ENTER_MS;
            if (st == ST_OPEN) { openT = s.openingMs; pose(ST_DIAL, keyEye[0], keyTgt[0]); }   // 열리는 도중에 들어옴 (일시정지에서 돌아옴 등)
            pose(st, pe, pt);
            for (int i = 0; i < 3; i++) { fromTgt[i] = pt[i]; fromEye[i] = pt[i] + (pe[i] - pt[i]) * 1.4f; eye[i] = fromEye[i]; tgt[i] = pt[i]; }
            engage = s.drillOn ? 1 : 0; plunge = s.drillThrough ? 1 : 0; spin = 0; drillGone = st == ST_DRILL ? 0 : 1;
            lastThrough = s.drillThrough; lastBreaks = s.glassBreaks; lastBrush = s.brushCount;
            chipsShown = lastChips = s.chipsAlpha; chipsGrow = clamp(s.drillProgress / GameConfig.DRILL_BLUR_FROM);
            lastAttempts = s.pickAttempts; lastWire = s.wireIndex; attemptAt = wireAt = toolAt = throughAt = breakAt = breathAt = now - 100000;
            plugRest = st >= ST_DIAL || s.relockOpen ? PLUG_TURN : 0; plugAngle = plugRest;
            wireDeg = s.dialValue * 3.6f; wireVel = 0;
            dialK = st >= ST_DIAL ? 1 : 0;
            openT = s.openingMs; bolts = 0; doorAngle = 0; handleAngle = 0; motes = false;
            heatS = s.drillHeat; shakeAmp = 0;
            for (int i = 0; i < NP; i++) pa[i * PS + 7] = 0;
        } else if (st != state) {
            copy(fromEye, eye); copy(fromTgt, tgt);
            camAt = now; camDur = st == ST_DIAL ? 1300 : st == ST_PICK ? 950 : 750;
            if (st == ST_OPEN) { copy(keyEye[0], eye); copy(keyTgt[0], tgt); openT = s.openingMs; bolts = 0; motes = false; }
            if (st == ST_PICK) { toolAt = now; wireAt = now + 250; wireDeg = s.dialValue * 3.6f; wireVel = 0; }
            state = st; stateAt = now;
        }
        float k6 = 1 - (float) Math.exp(-dt * 6), k12 = 1 - (float) Math.exp(-dt * 12), k25 = 1 - (float) Math.exp(-dt * 25);

        // ---- DRILL ----
        boolean on = st == ST_DRILL && s.drillOn;
        engage += ((on ? 1 : 0) - engage) * k12;
        plunge += ((st == ST_DRILL && s.drillThrough ? 1 : 0) - plunge) * (s.drillThrough ? k25 : k6);
        float spinT = !on ? 0 : s.drillThrough ? 300f : s.drillBand < 0 ? 14f : s.drillBand == 0 ? 55f : 75f;
        spin += (spinT - spin) * (spinT > spin ? k12 : 1 - (float) Math.exp(-dt * 4));
        bitAngle += spin * dt;
        if (bitAngle > 6283f) bitAngle -= 6283f;
        drillGone += ((st == ST_DRILL ? 0 : 1) - drillGone) * (1 - (float) Math.exp(-dt * 3.5f));
        if (st == ST_DRILL) chipsGrow += (clamp(s.drillProgress / GameConfig.DRILL_BLUR_FROM) - chipsGrow) * k6;   // 흐려진 뒤로는 더 쌓이지 않음 (진행을 드러내지 않게)
        else chipsGrow = 1;
        heatS += (s.drillHeat - heatS) * k6;
        float shakeT = !on ? 0 : s.drillThrough ? 0.6f : s.drillBand < 0 ? 0.35f : s.drillBand == 0 ? 1.0f : 1.9f;
        shakeAmp += (shakeT - shakeAmp) * k12;
        float[] h = pivot[HOLE];
        if (on && !s.drillThrough && s.drillBand >= 0 && dt > 0) {   // 불티 (구간 안·초과), 쇳가루 (안), 연기 (초과)
            boolean over = s.drillBand > 0;
            sparkAcc += dt * (over ? 120 : 70);
            while (sparkAcc >= 1) {
                sparkAcc -= 1;
                float a = rnd() * 6.283f, sp = 0.5f + rnd() * 1.2f, oz = 0.25f + rnd() * 0.75f;
                emit(K_SPARK, h[0], h[1], h[2] + 0.002f, (float) Math.cos(a) * sp, (float) Math.sin(a) * sp + 0.25f, oz * sp * 0.8f,
                        0.10f + rnd() * 0.26f, over ? 0.0036f : 0.0028f, over ? 1 : 0);
            }
            chipAcc += dt * (over ? 8 : 28);
            while (chipAcc >= 1) {
                chipAcc -= 1;
                float a = rnd() * 6.283f, sp = 0.05f + rnd() * 0.22f;
                emit(K_CHIP, h[0], h[1], h[2] + 0.003f, (float) Math.cos(a) * sp, (float) Math.sin(a) * sp * 0.6f, 0.05f + rnd() * 0.2f, 0.5f + rnd() * 0.5f, 0.0022f, rnd());
            }
        }
        lockK += ((st == ST_DRILL && s.drillLocked ? 1 : 0) - lockK) * k6;
        if ((on && (s.drillBand > 0 || heatS > 0.55f) || st == ST_DRILL && s.drillLocked) && dt > 0) {   // 과열 잠금 중에도 연기
            smokeAcc += dt * (6 + 14 * heatS);
            while (smokeAcc >= 1) {
                smokeAcc -= 1;
                emit(K_SMOKE, h[0] + (rnd() - 0.5f) * 0.012f, h[1] + 0.004f, h[2] + 0.012f, (rnd() - 0.5f) * 0.04f, 0.10f + rnd() * 0.08f, 0.03f, 0.9f + rnd() * 0.6f, 0.016f, rnd());
            }
        }
        if (s.drillThrough && !lastThrough && st == ST_DRILL) {   // 관통: 마지막 불티가 터지고 날이 쑥 들어감
            throughAt = now;
            for (int i = 0; i < 16; i++) {
                float a = rnd() * 6.283f, sp = 0.6f + rnd() * 1.4f;
                emit(K_SPARK, h[0], h[1], h[2] + 0.002f, (float) Math.cos(a) * sp, (float) Math.sin(a) * sp, 0.4f + rnd() * 0.8f, 0.18f + rnd() * 0.25f, 0.0032f, 0);
            }
        }
        lastThrough = s.drillThrough;
        if (s.glassBreaks > lastBreaks) {   // 유리 파손: 파편이 구멍에서 튀어나옴
            breakAt = now;
            for (int i = 0; i < 30; i++) {
                float a = rnd() * 6.283f, sp = 0.25f + rnd() * 0.9f;
                emit(K_SHARD, h[0] + (rnd() - 0.5f) * 0.01f, h[1] + (rnd() - 0.5f) * 0.01f, h[2] + 0.004f, (float) Math.cos(a) * sp, (float) Math.sin(a) * sp + 0.3f,
                        0.5f + rnd() * 1.3f, 0.5f + rnd() * 0.6f, 0.003f + rnd() * 0.006f, rnd() * 6.283f);
            }
        }
        lastBreaks = s.glassBreaks;

        // ---- BLOW: 쇳가루가 걷히는 만큼 흩날림 ----
        float ca = st <= ST_BLOW ? s.chipsAlpha : 0;
        if (st == ST_DRILL) ca = 1;
        if (st == ST_BLOW && ca < lastChips - 0.0005f && dt > 0) {
            float drop = lastChips - ca;
            boolean brush = s.brushCount != lastBrush;
            if (!brush && drop > 0.02f && now - breathAt > 1500) breathAt = now;
            int n = Math.min(40, (int) (drop * 150) + 1);
            float side = (s.brushCount & 1) == 0 ? -1 : 1;
            for (int i = 0; i < n; i++) {
                float a = rnd() * 6.283f, r = rnd() * 0.012f, sp = 0.12f + rnd() * 0.45f;
                float vx = brush ? side * (0.25f + rnd() * 0.35f) : (float) Math.cos(a) * sp, vy = brush ? (rnd() - 0.4f) * 0.2f : (float) Math.sin(a) * sp * 0.8f - 0.05f;
                emit(K_CHIP, h[0] + (float) Math.cos(a) * r, h[1] + (float) Math.sin(a) * r - rnd() * 0.02f, h[2] + 0.003f, vx, vy, 0.03f + rnd() * 0.25f, 0.5f + rnd() * 0.7f, 0.0016f + rnd() * 0.0016f, rnd());
            }
        }
        lastBrush = s.brushCount; lastChips = ca;
        chipsShown += (ca - chipsShown) * k12;

        // ---- PICK: 텐션 렌치로 돌려 봄 ----
        if (s.pickAttempts > lastAttempts) {
            attemptAt = now; attemptTurn = clamp(s.pickTurn); attemptSet = s.pickTurn >= 0.999f;
            attemptLast = attemptSet && (s.relockOpen || s.wireIndex >= s.wireCount);
            if (attemptLast) plugRest = PLUG_TURN;
        }
        lastAttempts = s.pickAttempts;
        if (s.wireIndex != lastWire) { wireAt = now + 380; lastWire = s.wireIndex; }   // 고정되는 것을 본 뒤 다음 철사가 들어옴
        if (st >= ST_DIAL || s.relockOpen) plugRest = PLUG_TURN; else if (!attemptLast) plugRest = 0;
        long am = now - attemptAt;
        float turn;
        if (attemptSet) {   // 끝까지 돌고 → (마지막이 아니면) 천천히 제자리로
            float u = clamp(am / 190f);
            turn = PLUG_TURN * (1 - (1 - u) * (1 - u) * (1 - u));
            if (!attemptLast && am > 460) { float r = clamp((am - 460) / 380f); turn *= 1 - r * r * (3 - 2 * r); }
            if (attemptLast || am > 840) { if (am > 840) attemptSet = false; if (attemptLast && am > 190) turn = PLUG_TURN; }
        } else if (am < 450) {   // 돌다 멈추고 튕겨 돌아옴
            float lim = PLUG_TURN * attemptTurn;
            if (am < 130) { float u = am / 130f; turn = lim * (1 - (1 - u) * (1 - u)); }
            else if (am < 200) turn = lim * (1 + 0.035f * (float) Math.sin(am * 0.35f));
            else { float u = (am - 200) / 250f; turn = lim * (float) (Math.exp(-u * 5.5) * Math.cos(u * 11.0)); }
        } else turn = plugRest;
        if (attemptSet || am < 450) plugAngle = turn; else plugAngle += (plugRest - plugAngle) * k12;
        // 지금 잡은 철사: 다이얼 값을 스프링으로 따라감. 걸려서 튕기면 떨림
        float target = s.dialValue * 3.6f;
        float left = dt;
        while (left > 1e-4f) {
            float hh = Math.min(left, 0.006f);
            wireVel += (28f * 28f * (target - wireDeg) - 2 * 0.5f * 28f * wireVel) * hh;
            wireDeg += wireVel * hh;
            left -= hh;
        }

        // ---- DIAL: 보조 걸쇠가 풀리면 다이얼이 돌기 시작 ----
        dialK += ((st >= ST_DIAL ? 1 : 0) - dialK) * (1 - (float) Math.exp(-dt * 4));

        // ---- OPENING ----
        if (st == ST_OPEN) {
            openT += dt * 1000;
            float d = s.openingMs - openT;
            if (Math.abs(d) > 200) openT = s.openingMs; else openT += d * 0.08f;
            opening(now);
        } else { doorAngle = 0; handleAngle = 0; }
    }

    /** 문 열림 박자 (openT ms): 빗장 세 번 → 휠 → 문 → 장부 → 경보. */
    private void opening(long now) {
        float t = openT;
        final float B = GameConfig.MAIN_OPEN_BOLT_MS, W = GameConfig.MAIN_OPEN_WHEEL_MS, D = GameConfig.MAIN_OPEN_DOOR_MS;
        // 빗장: 볼트가 하나씩 물러나며 문 가장자리에서 먼지가 인다
        while (bolts < 3 && t >= B + 160 + bolts * 310) {
            float y = 0.34f - bolts * 0.36f, x = -pivot[DOOR][0] * 0.96f;   // 경첩 반대쪽 가장자리
            for (int i = 0; i < 9; i++)
                emit(K_PUFF, x + (rnd() - 0.5f) * 0.02f, y + (rnd() - 0.5f) * 0.12f, 0.01f, (rnd() - 0.5f) * 0.10f, (rnd() - 0.3f) * 0.08f, 0.05f + rnd() * 0.12f, 0.8f + rnd() * 0.6f, 0.03f, rnd());
            bolts++;
        }
        // 손잡이 휠: 천천히 붙었다가 한 바퀴 넘게 돌고 '철컥'
        float wu = clamp((t - W - 150) / (D - W - 450));
        float we = wu * wu * (3 - 2 * wu);
        handleAngle = -7.6f * (0.35f * wu + 0.65f * we) - 0.10f * (float) Math.sin(clamp((t - (D - 300)) / 250f) * Math.PI);
        // 문: 빗장이 다 풀리면 살짝 뜨고, 휠이 끝나면 조금 더, 그다음 묵직하게 (느리게 출발 → 끝에서 살짝 되돌아옴)
        float pop = 0.006f * smooth((t - B - 800) / 250f) + 0.03f * smooth((t - (D - 260)) / 260f);
        float du = clamp((t - D) / 2700f);
        float de = du * du * du * (du * (du * 6 - 15) + 10);
        de = (float) Math.pow(de, 1.15);
        float settle = 0.022f * (float) (Math.exp(-Math.max(0, t - D - 2700) / 260.0) * Math.sin(Math.max(0, t - D - 2700) / 110.0));
        doorAngle = pop + (DOOR_OPEN - 0.036f) * de + (t > D + 2700 ? settle : 0);
        // 열린 틈으로 먼지가 따뜻한 빛에 떠다님
        if (!motes && t > D + 500) {
            motes = true;
            for (int i = 0; i < 26; i++)
                emit(K_MOTE, (rnd() - 0.5f) * 0.5f, (rnd() - 0.5f) * 0.9f, -0.2f + rnd() * 0.7f, (rnd() - 0.5f) * 0.02f, 0.004f + rnd() * 0.012f, 0.01f + rnd() * 0.03f, 4.5f + rnd() * 2.5f, 0.004f, rnd());
        }
    }

    /** 단계별 카메라 자리 (눈, 보는 곳). 부품 pivot에서 계산한다. */
    private void pose(int st, float[] e, float[] t) {
        float[] h = pivot[HOLE], d = pivot[DIAL];
        switch (st) {
            case ST_DRILL: set(e, h[0] - 0.16f, h[1] + 0.10f, h[2] + 0.62f); set(t, h[0] + 0.05f, h[1] - 0.06f, h[2]); break;
            case ST_BLOW: set(e, h[0] - 0.03f, h[1] + 0.05f, h[2] + 0.27f); set(t, h[0], h[1] - 0.018f, h[2]); break;
            // PICK: 구멍이 화면 가운데보다 조금 위(y≈560)에 오게 (아래는 각도 숫자·가까움 막대 자리, 12/09)
            case ST_PICK: set(e, h[0] + 0.028f, h[1] - 0.068f, h[2] + 0.185f); set(t, h[0], h[1] - 0.016f, h[2] + 0.008f); break;
            case ST_OPEN: openPose(e, t); break;
            // DIAL: 조금 다가가고 조금 아래를 봄 → 문 위 명판이 화면 위로 벗어나 단계 줄·의심도와 겹치지 않음 (12/09, 다이얼은 가운데 조금 위)
            default: set(e, d[0] + 0.03f, d[1] - 0.05f, d[2] + 0.85f); set(t, d[0] + 0.03f, d[1] - 0.05f, d[2]); break;
        }
    }

    private void openPose(float[] e, float[] t) {
        int i = 0;
        while (i < KEYS - 2 && openT >= keyT[i + 1]) i++;
        float u = clamp((openT - keyT[i]) / (keyT[i + 1] - keyT[i]));
        if (keyEase[i]) u = u * u * (3 - 2 * u);
        for (int k = 0; k < 3; k++) {
            e[k] = keyEye[i][k] + (keyEye[i + 1][k] - keyEye[i][k]) * u;
            t[k] = keyTgt[i][k] + (keyTgt[i + 1][k] - keyTgt[i][k]) * u;
        }
    }

    private void camera(RenderSnapshot s, long now, int st, SafeFx fx) {
        pose(st, pe, pt);
        float u = st == ST_OPEN ? 1 : clamp((now - camAt) / (float) camDur);
        u = u * u * (3 - 2 * u);
        for (int i = 0; i < 3; i++) { eye[i] = fromEye[i] + (pe[i] - fromEye[i]) * u; tgt[i] = fromTgt[i] + (pt[i] - fromTgt[i]) * u; }
        float dx = eye[0] - tgt[0], dy = eye[1] - tgt[1], dz = eye[2] - tgt[2];
        float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float m = dist * FOV_TAN * 2 / 1280f;   // 보는 곳 깊이에서 화면 1px의 크기 (m)
        double t = now / 1000.0;
        // 숨·손떨림 (SafeFx와 같은 느낌), 틀림·적발 움찔, 드릴 진동
        float sx = 5f * (float) Math.sin(t * 0.61) + 2f * (float) Math.sin(t * 1.37 + 1.0), sy = 4f * (float) Math.cos(t * 0.47) + 1.6f * (float) Math.sin(t * 1.13);
        float push = 0.005f * (float) Math.sin(t * 0.82);
        if (st == ST_DIAL) { sx += (fx.panX - sx) * dialK; sy += (fx.panY - sy) * dialK; push = fx.push * dialK; }
        else { sx += fx.shakeX; sy += fx.shakeY; }
        if (shakeAmp > 0.01f) { sx += shakeAmp * 1.6f * (float) Math.sin(now * 0.71); sy += shakeAmp * 1.3f * (float) Math.cos(now * 0.93); }
        long tm = now - throughAt, am = now - attemptAt, bm = now - breakAt;
        if (tm < 260) push += 0.05f * (1 - tm / 260f);                     // 관통: 저항이 사라져 몸이 쏠림
        if (am < 160) push += 0.012f * attemptTurn * (1 - am / 160f);     // 렌치를 돌려 봄
        if (bm < 450) { float q = 1 - bm / 450f; sx += 14f * q * q * (float) Math.sin(now * 0.09); sy += 9f * q * q * (float) Math.cos(now * 0.13); push -= 0.04f * q; }
        if (st == ST_OPEN) {
            for (int i = 0; i < 3; i++) {   // 빗장·휠 '철컥'
                float q = openT - (GameConfig.MAIN_OPEN_BOLT_MS + 160 + i * 310);
                if (q >= 0 && q < 200) sy += 7f * (1 - q / 200f) * (float) Math.cos(q * 0.07);
            }
            float q = openT - (GameConfig.MAIN_OPEN_DOOR_MS - 260);
            if (q >= 0 && q < 260) sy += 10f * (1 - q / 260f) * (float) Math.cos(q * 0.06);
            float al = openT - GameConfig.MAIN_OPEN_ALARM_MS;
            if (al > 0) { sx += 6f * (float) Math.sin(now * 0.05); sy += 4f * (float) Math.cos(now * 0.067); }
        }
        float k = 1f / (1 + push);
        eye[0] = tgt[0] + dx * k - sx * m; eye[1] = tgt[1] + dy * k + sy * m; eye[2] = tgt[2] + dz * k;
        tgt[0] -= sx * m * 0.85f; tgt[1] += sy * m * 0.85f;
        camDist = dist * k;
        nearZ = Math.max(0.012f, Math.min(0.25f, camDist * 0.22f));
        lookAt((float) (0.004 * Math.sin(t * 0.5)));
        perspective(nearZ, 8f);
        mul(vp, proj, view);
    }

    // ------------------------------------------------------------------
    // 3D 메시
    // ------------------------------------------------------------------

    private int render(RenderSnapshot s, long now, int st, float gray, float dark, float lightOn, SafeFx fx, float fade) {
        int n = 0;
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthFunc(GLES20.GL_LEQUAL);
        GLES20.glDepthMask(true);
        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glEnable(GLES20.GL_CULL_FACE);
        GLES20.glUseProgram(prog.id);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ibo);
        GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, Sds.STRIDE, 0);
        GLES20.glVertexAttribPointer(2, 3, GLES20.GL_BYTE, true, Sds.STRIDE, 12);
        GLES20.glVertexAttribPointer(1, 2, GLES20.GL_UNSIGNED_SHORT, true, Sds.STRIDE, 16);
        GLES20.glEnableVertexAttribArray(2);
        if (metalMap) { GLES20.glActiveTexture(GLES20.GL_TEXTURE1); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texM); GLES20.glActiveTexture(GLES20.GL_TEXTURE0); }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);

        // ---- 프레임 유니폼: 카메라, 손전등(왼손에 든 것처럼 눈의 왼쪽 위, 보는 곳 둘레를 천천히 떠다님), 금고 안 빛, 경보 ----
        double t = now / 1000.0;
        GLES20.glUniformMatrix4fv(uVP, 1, false, vp, 0);
        GLES20.glUniform3f(uEye, eye[0], eye[1], eye[2]);
        float lo = Math.min(0.14f, camDist * 0.16f);
        float lx = eye[0] - right[0] * lo + up[0] * lo * 0.8f, ly = eye[1] - right[1] * lo + up[1] * lo * 0.8f, lz = eye[2] - right[2] * lo + up[2] * lo * 0.8f;
        float wob = camDist * 0.05f;
        float ax = tgt[0] + wob * (float) (Math.sin(t * 0.37) + 0.3 * Math.sin(t * 1.9)) - lx, ay = tgt[1] + wob * (float) (0.8 * Math.cos(t * 0.29) + 0.25 * Math.sin(t * 1.4)) + camDist * 0.04f - ly,
                az = tgt[2] - lz;
        float al = (float) Math.sqrt(ax * ax + ay * ay + az * az);
        GLES20.glUniform3f(uLPos, lx, ly, lz);
        GLES20.glUniform3f(uSpot, ax / al, ay / al, az / al);
        float alarm = st == ST_OPEN ? clamp((openT - GameConfig.MAIN_OPEN_ALARM_MS) / 120f) : 0;
        float pulse = alarm * (0.5f + 0.5f * (float) Math.sin((openT - GameConfig.MAIN_OPEN_ALARM_MS) * 0.0157f));   // 0.4초마다 번쩍
        float on = lightOn * (1 - 3.0f * fx.flicker) * (1 - 0.45f * alarm);
        // 가까이 볼수록 원뿔을 넓힘: 클로즈업에서 화면이 한 점만 밝지 않게
        float wide = clamp((0.5f - camDist) / 0.4f);
        GLES20.glUniform4f(uLK, 0.875f - 0.20f * wide, 0.988f - 0.05f * wide, 1.30f * on, 0.30f);
        GLES20.glUniform3f(uAmb, 0.050f + 0.60f * pulse, 0.060f + 0.02f * pulse, 0.078f + 0.01f * pulse);
        float warm = st == ST_OPEN ? smooth(doorAngle / 0.9f) * (1 - 0.5f * alarm) : 0;
        GLES20.glUniform3f(uL2Pos, pivot[LEDGER][0] + 0.10f, pivot[LEDGER][1] + 0.42f, pivot[LEDGER][2] + 0.22f);
        GLES20.glUniform3f(uL2Col, 1.7f * warm, 1.15f * warm, 0.56f * warm);
        GLES20.glUniform3f(uEmit, 1.0f, 0.30f, 0.06f);
        GLES20.glUniform3f(uPost, gray, fade * (1 - 0.5f * dark), 0);

        // ---- 부품 ----
        rotAbout(mDoor, pivot[DOOR], axis[DOOR], pivot[DOOR][0] <= 0 ? -doorAngle : doorAngle);   // 경첩이 왼쪽이면 오른쪽 끝이 앞으로
        // 조금이라도 뚫었으면 덮개 대신 구멍 (날이 안으로 들어간 것·물러난 뒤의 자국이 보이게, 맵에 나갔다 와도). 관통 전에는 실린더를 그리지 않음
        boolean bored = s.drillThrough || s.glassBreaks > 0;
        boolean holeOpen = st != ST_DRILL || bored || s.drillProgress > 0.03f || chipsGrow > 0.04f;
        boolean plugShown = st != ST_DRILL || bored;
        float pickLit = st == ST_PICK ? 2.4f : 1f;   // 구멍 안은 손전등 없이도 조금 보이게 (이 단계는 CDS를 쓰지 않음)
        // 가까운 것부터 (깊이 검사로 뒤쪽 화소를 덜 칠함)
        if (drillGone < 0.97f) {   // 드릴: 날 축을 따라 들락날락, 해머 떨림. 단계가 끝나면 오른쪽 아래로 빠짐
            float[] a = axis[DRILL];
            float ham = engage * shakeAmp * 0.0009f * (float) Math.sin(now * 0.19);
            float off = DRILL_BACK * (1 - engage) - engage * (DRILL_SINK * chipsGrow) - plunge * DRILL_PLUNGE + ham + drillGone * 0.45f + 0.04f * lockK;   // 과열: 더 물러나 식힘
            float ox = a[0] * off + drillGone * 0.10f + tipFix[0], oy = a[1] * off - drillGone * 0.22f + tipFix[1], oz = a[2] * off + tipFix[2];
            identity(mA); mA[12] = ox; mA[13] = oy; mA[14] = oz;
            n += part(DRILL, mA, SPEC[DRILL], heatS * 0.25f, 1, 1);
            rotAbout(mA, pivot[BIT], axis[BIT], bitAngle); mA[12] += ox; mA[13] += oy; mA[14] += oz;
            n += part(BIT, mA, SPEC[BIT], heatS, 1, 1);
        }
        if (st >= ST_PICK) {   // 텐션 렌치와 철사: 실린더와 같이 돈다
            float slide = st == ST_PICK ? 0.05f * (1 - smooth((now - toolAt) / 420f)) : 0;
            float[] a = axis[PLUG];
            rotAbout(mB, pivot[WRENCH], axis[WRENCH], -plugAngle); mB[12] += a[0] * slide; mB[13] += a[1] * slide; mB[14] += a[2] * slide;
            mul(mA, mDoor, mB);
            n += part(WRENCH, mA, st == ST_PICK ? SPEC[WRENCH] * 0.4f : SPEC[WRENCH], 0, 1, st == ST_PICK ? pickLit * 0.35f : pickLit);   // PICK: 렌치는 어둡게 (지금 철사가 눈에 띄게)
            int fixed = s.wireAngles == null ? 0 : Math.min(3, s.wireAngles.length);
            float setLit = st == ST_PICK ? pickLit * 0.35f : pickLit;   // PICK: 고정된 철사는 어둡게, 지금 철사만 밝게
            for (int i = 0; i < fixed; i++) {
                rotAbout(mB, pivot[WIRE], axis[WIRE], (float) Math.toRadians(-s.wireAngles[i] * 3.6f) - plugAngle);
                mul(mA, mDoor, mB);
                n += part(WIRE, mA, st == ST_PICK ? SPEC[WIRE] * 0.4f : SPEC[WIRE], 0, 1, setLit);
            }
            if (st == ST_PICK && s.wireIndex < s.wireCount && fixed < 3 && now >= wireAt) {
                long am = now - attemptAt;
                float kick = am < 450 && !attemptSet ? 7f * (1 - attemptTurn) * (float) (Math.exp(-am / 110.0) * Math.sin(am * 0.045)) : 0;
                float in = 0.06f * (1 - smooth((now - wireAt) / 380f));
                rotAbout(mB, pivot[WIRE], axis[WIRE], (float) Math.toRadians(-(wireDeg + kick)) - plugAngle);
                mB[12] += a[0] * in; mB[13] += a[1] * in; mB[14] += a[2] * in;
                mul(mA, mDoor, mB);
                GLES20.glUniform3f(uEmit, 1.0f, 0.74f, 0.28f);   // 지금 철사: 밝은 금색 틴트 (달아오름 색 자리를 잠깐 빌림)
                n += part(WIRE, mA, SPEC[WIRE] * 1.6f, 0.55f, 1, pickLit * 3.2f);
                GLES20.glUniform3f(uEmit, 1.0f, 0.30f, 0.06f);
            }
        }
        rotAbout(mB, pivot[DIAL], axis[DIAL], (float) Math.toRadians(-fx.angle) * dialK - (st == ST_OPEN ? 9.4f * smooth(openT / 1100f) : 0));
        mul(mA, mDoor, mB);
        n += part(DIAL, mA, SPEC[DIAL], 0, 1, 1);
        rotAbout(mB, pivot[HANDLE], axis[HANDLE], handleAngle);
        mul(mA, mDoor, mB);
        n += part(HANDLE, mA, SPEC[HANDLE], 0, 1, 1);
        if (holeOpen) {
            if (plugShown) {
                rotAbout(mB, pivot[PLUG], axis[PLUG], -plugAngle);
                mul(mA, mDoor, mB);
                n += part(PLUG, mA, SPEC[PLUG], 0, 1, pickLit);
            }
            n += part(HOLE, mDoor, SPEC[HOLE], heatS * 0.5f, 1, pickLit);
        } else n += part(CAP, mDoor, SPEC[CAP], heatS * 0.6f, 1, 1);
        n += part(DOOR, mDoor, SPEC[DOOR], 0, 1, 1);
        if (st == ST_OPEN && doorAngle > 0.004f) {   // 문이 뜨기 전에는 안이 보이지 않음
            float lift = openT - (GameConfig.MAIN_OPEN_LEDGER_MS + 900);
            n += lifted(LEDGER, lift);
            n += lifted(ENVELOPE, lift - 130);
            n += part(INTERIOR, mI, SPEC[INTERIOR], 0, 1, 1);
        }
        n += part(BODY, mI, SPEC[BODY], 0, 1, 1);
        // 반투명: 쇳가루 더미 (걷히는 중), 깨지는 유리판
        float chipA = st == ST_DRILL ? clamp(chipsGrow * 4) : chipsShown;
        if (st <= ST_BLOW && chipA > 0.01f) {
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glDepthMask(false);
            scaleAbout(mA, pivot[CHIPS], st == ST_DRILL ? 0.35f + 0.65f * chipsGrow : 1 + 0.25f * (1 - chipsShown));
            n += part(CHIPS, mA, SPEC[CHIPS], 0, chipA, 1.3f);
            GLES20.glDepthMask(true);
            GLES20.glDisable(GLES20.GL_BLEND);
        }
        long bm = now - breakAt;
        if (bm < 240) {   // 유리판이 깨지며 앞으로 튀어나옴 (파편은 입자)
            float q = bm / 240f;
            GLES20.glEnable(GLES20.GL_BLEND);
            scaleAbout(mA, pivot[GLASS], 1 + q * 0.8f); mA[14] += 0.02f + q * 0.05f;
            n += part(GLASS, mA, SPEC[GLASS], 0, 0.8f * (1 - q), 4f);
            GLES20.glDisable(GLES20.GL_BLEND);
        }

        GLES20.glDisableVertexAttribArray(2);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthMask(false);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        return n;
    }

    /** 장부·편지: 선반에서 들려 올라와 화면 아래(품 안)로 사라진다. ms = 집기 시작한 뒤 지난 시간. */
    private int lifted(int id, float ms) {
        if (ms <= 0) return part(id, mI, SPEC[id], 0, 1, 1);
        if (ms > 1050) return 0;
        float a = smooth(ms / 420f), b = smooth((ms - 380) / 620f);
        float[] pv = pivot[id];
        // 들어 올림 → 눈 아래쪽으로
        float tx = eye[0] - up[0] * camDist * 0.75f, ty = eye[1] - up[1] * camDist * 0.75f, tz = eye[2] - up[2] * camDist * 0.75f;
        v3[0] = 1; v3[1] = 0; v3[2] = 0;
        rotAbout(mA, pv, v3, 0.5f * a + 0.5f * b);
        mA[12] += (tx - pv[0]) * b; mA[13] += 0.10f * a + (ty - pv[1]) * b; mA[14] += 0.03f * a + (tz - pv[2]) * b;
        return part(id, mA, SPEC[id], 0, 1, 1);
    }

    private int part(int id, float[] m, float spec, float heat, float alpha, float amb) {
        if (pCount[id] == 0) return 0;
        GLES20.glUniformMatrix4fv(uM, 1, false, m, 0);
        GLES20.glUniform4f(uMat, spec, heat, alpha, amb);
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, pCount[id], GLES20.GL_UNSIGNED_SHORT, pFirst[id] * 2);
        return 1;
    }

    // ------------------------------------------------------------------
    // 장면 위: 입자, 빛 번짐, 번쩍임, 다이얼 효과
    // ------------------------------------------------------------------

    /** draw() 다음에: 입자·빛 번짐·번쩍임·다이얼 효과를 Painter로 (드로우콜 3 + 다이얼 효과 몇 개). */
    void drawOver(RenderSnapshot s, long now, SafeFx fx, Painter p, float lightOn) {
        final int st = state;
        final float dt = frameDt, out = fadeOut;
        nAdd = nSoft = nSolid = 0;
        float[] h = pivot[HOLE];
        boolean holeSeen = st != ST_OPEN && project(h[0], h[1], h[2] + 0.002f, sc);
        float ppm = holeSeen ? 640f / (sc[2] * FOV_TAN) : 0;   // 구멍 깊이에서 1m = 몇 px
        // 달아오른 빛 (과열), 관통 번쩍, 입김, 철사 고정 반짝임
        if (holeSeen && st == ST_DRILL && heatS > 0.04f) add(sc[0], sc[1], 0.05f * ppm, 0.05f * ppm, 0, 1f, 0.28f, 0.06f, 0.55f * heatS);
        long tm = now - throughAt;
        if (holeSeen && tm < 220) add(sc[0], sc[1], 0.09f * ppm, 0.09f * ppm, 0, 1f, 0.9f, 0.7f, 0.5f * (1 - tm / 220f));
        long hm = now - breathAt;
        if (holeSeen && hm < 700) { float q = hm / 700f; soft(sc[0], sc[1] + 30 * q, (0.03f + 0.08f * q) * ppm, (0.025f + 0.06f * q) * ppm, 0, 0.85f, 0.88f, 0.92f, 0.20f * (1 - q)); }
        long am = now - attemptAt;
        if (holeSeen && st == ST_PICK && attemptSet && am < 520) {
            float q = am / 520f;
            add(sc[0], sc[1], (0.012f + 0.03f * q) * ppm, (0.012f + 0.03f * q) * ppm, 0, 1f, 0.86f, 0.55f, 0.75f * (1 - q) * lightOn);
        }
        hudVis = 0;
        float[] wp = pivot[WIRE];
        if (st == ST_PICK && project(wp[0], wp[1], wp[2] + 0.002f, sc2)) {
            // 눈금 고리 자리: 철사 0 방향·25 방향으로 1cm 옮긴 점을 화면에 비춰 1m당 px 벡터로 (비스듬히 봐도 철사와 눈금이 맞음)
            hudCx = sc2[0]; hudCy = sc2[1];
            float[] t = wireTip, q = wirePerp;
            if (project(wp[0] + t[0] * 0.01f, wp[1] + t[1] * 0.01f, wp[2] + 0.002f + t[2] * 0.01f, v3)) { hudUx = (v3[0] - hudCx) * 100; hudUy = (v3[1] - hudCy) * 100; }
            if (project(wp[0] + q[0] * 0.01f, wp[1] + q[1] * 0.01f, wp[2] + 0.002f + q[2] * 0.01f, v3)) { hudVx = (v3[0] - hudCx) * 100; hudVy = (v3[1] - hudCy) * 100; }
            hudVis = smooth((now - stateAt) / (float) camDur);   // 카메라가 다가가는 동안 서서히
            if (s.wireIndex < s.wireCount && now >= wireAt) {   // 지금 철사를 따라 옅은 빛 (어두운 구멍 안에서도 어느 것을 움직이는지 보이게)
                double th = Math.toRadians(wireDeg) + plugAngle;
                float cs = (float) Math.cos(th), sn = (float) Math.sin(th);
                float ex = (hudUx * cs + hudVx * sn) * wireLen, ey = (hudUy * cs + hudVy * sn) * wireLen;
                float ll = (float) Math.sqrt(ex * ex + ey * ey);
                if (ll > 1) add(hudCx + ex * 0.5f, hudCy + ey * 0.5f, ll * 0.52f, 9f, (float) Math.atan2(ey, ex), 1f, 0.80f, 0.35f, 0.40f * hudVis);   // 금색 윤곽 빛
            }
        }
        if (st == ST_OPEN) openGlow(now, lightOn);
        particles(dt);
        // 유리 파손: 금이 사방으로 가고 붉게 번쩍
        long bm = now - breakAt;
        if (bm < 1500) {
            float q = bm / 1500f, grow = clamp(bm / 90f);
            if (holeSeen) for (int i = 0; i < CRACK.length; i += 2) {
                float len = CRACK[i + 1] * 0.055f * ppm * grow, a = CRACK[i];
                solid(sc[0] + (float) Math.cos(a) * len / 2, sc[1] + (float) Math.sin(a) * len / 2, len / 2, 1.3f, a, 0.86f, 0.95f, 1f, 0.8f * (1 - q));
            }
            if (bm < 420) { float f = 1 - bm / 420f; solid(400, 640, 400, 640, 0, 0.85f, 0.08f, 0.03f, 0.55f * f * f); }
        }
        float alarm = st == ST_OPEN ? clamp((openT - GameConfig.MAIN_OPEN_ALARM_MS) / 120f) : 0;
        if (alarm > 0) {   // 경보등: 화면 가장자리가 붉게 맥박
            float pulse = 0.5f + 0.5f * (float) Math.sin((openT - GameConfig.MAIN_OPEN_ALARM_MS) * 0.0157f);
            for (int i = 0; i < 4; i++) add((i & 1) * 800, (i >> 1) * 1280, 520, 640, 0, 0.95f, 0.06f, 0.03f, alarm * (0.25f + 0.45f * pulse));
        }
        p.sprites(sSoft, nSoft, true, false);
        p.sprites(sAdd, nAdd, true, true);
        // 다이얼 효과 (딸깍 불빛, 확정 고리): 화면에 비친 다이얼 자리·크기에 맞춰 SafeFx가 그대로 그린다
        float[] d = pivot[DIAL];
        if (st == ST_DIAL && doorAngle < 0.001f && project(d[0], d[1], d[2] + 0.03f, sc2)) {
            fx.camX = sc2[0]; fx.camY = sc2[1]; fx.zoom = 0.64f / (sc2[2] * FOV_TAN);   // 1mm = 몇 px
            fx.draw(p, s, now, false, true);
        } else fx.draw(p, s, now, false, false);
        if (out > 0) solid(400, 640, 400, 640, 0, 0.05f, 0, 0, out);
        p.sprites(sSolid, nSolid, false, false);
    }

    /** 문이 열리는 동안: 문 가장자리 틈에서 새는 빛, 안에서 쏟아지는 따뜻한 빛, 장부를 집을 때의 반짝임. */
    private void openGlow(long now, float lightOn) {
        float u = clamp((openT - GameConfig.MAIN_OPEN_DOOR_MS) / 2700f);
        if (doorAngle > 0.003f) {
            // 문의 열리는 쪽 가장자리 (경첩 반대편)의 가운데를 화면으로
            float[] pv = pivot[DOOR];
            float ex = -pv[0], c = (float) Math.cos(doorAngle), sn = (float) Math.sin(doorAngle), rx = ex - pv[0];
            float wx = pv[0] + rx * c, wz = pv[2] + Math.abs(rx) * sn;
            float burst = (float) Math.sin(Math.min(1f, u * 1.35f + smooth(doorAngle / 0.03f) * 0.12f) * Math.PI);
            if (project((wx + ex) * 0.5f, -0.02f, wz * 0.5f, sc2)) {
                float ppm = 640f / (sc2[2] * FOV_TAN);
                add(sc2[0], sc2[1], (0.05f + 0.30f * u) * ppm, 0.75f * ppm, 0, 1f, 0.86f, 0.62f, 0.50f * burst);
                add(sc2[0], sc2[1], (0.012f + 0.05f * u) * ppm, 0.62f * ppm, 0, 1f, 0.96f, 0.86f, 0.75f * burst);
            }
            if (project(0.02f, pivot[LEDGER][1] + 0.12f, -0.2f, sc2)) {
                float ppm = 640f / (sc2[2] * FOV_TAN), e = smooth(u);
                add(sc2[0], sc2[1], 0.55f * ppm, 0.85f * ppm, 0, 1f, 0.78f, 0.50f, 0.20f * e * (1 - clamp((openT - GameConfig.MAIN_OPEN_ALARM_MS) / 300f)));
            }
        }
        float lm = openT - (GameConfig.MAIN_OPEN_LEDGER_MS + 900);
        if (lm > 0 && lm < 900 && project(pivot[LEDGER][0], pivot[LEDGER][1] + 0.05f, pivot[LEDGER][2], sc2)) {
            float q = lm / 900f, ppm = 640f / (sc2[2] * FOV_TAN);
            add(sc2[0], sc2[1], (0.16f + 0.3f * q) * ppm, (0.12f + 0.2f * q) * ppm, 0, 1f, 0.88f, 0.60f, 0.35f * (float) Math.sin(q * Math.PI));
        }
    }

    /** 입자를 한 걸음 옮기고 화면 좌표의 조각으로 담는다. */
    private void particles(float dt) {
        for (int i = 0; i < NP; i++) {
            int o = i * PS;
            float life = pa[o + 7];
            if (life <= 0) continue;
            float age = pa[o + 6] + dt;
            if (age >= life) { pa[o + 7] = 0; continue; }
            pa[o + 6] = age;
            int kind = (int) pa[o + 9];
            float g = kind == K_SPARK ? -3.2f : kind == K_CHIP ? -2.2f : kind == K_SHARD ? -4.5f : kind == K_SMOKE ? 0.12f : 0;
            pa[o + 4] += g * dt;
            if (kind == K_SMOKE || kind == K_PUFF || kind == K_CHIP) { float dr = 1 - Math.min(1f, dt * (kind == K_CHIP ? 1.2f : 2.2f)); pa[o + 3] *= dr; pa[o + 5] *= dr; if (kind != K_CHIP) pa[o + 4] *= dr; }
            float x = pa[o] += pa[o + 3] * dt, y = pa[o + 1] += pa[o + 4] * dt, z = pa[o + 2] += pa[o + 5] * dt;
            if (!project(x, y, z, sc2)) continue;
            float q = age / life, px = 640f / (sc2[2] * FOV_TAN), r = pa[o + 8] * px, sd = pa[o + 10];
            switch (kind) {
                case K_SPARK: {   // 날아가는 쪽으로 길쭉하게, 흰빛 → 주황 → 붉게 (과열이면 처음부터 붉음)
                    if (!project(x - pa[o + 3] * 0.028f, y - pa[o + 4] * 0.028f, z - pa[o + 5] * 0.028f, v3)) break;
                    float ddx = sc2[0] - v3[0], ddy = sc2[1] - v3[1], len = (float) Math.sqrt(ddx * ddx + ddy * ddy);
                    float hot = sd > 0.5f ? 0.35f : 1f;
                    add((sc2[0] + v3[0]) / 2, (sc2[1] + v3[1]) / 2, Math.max(r, len * 0.6f), Math.max(1.6f, r), (float) Math.atan2(ddy, ddx),
                            1f, (0.92f - 0.5f * q) * (0.55f + 0.45f * hot), (0.70f - 0.65f * q) * hot, 0.95f * (1 - q * q));
                    break;
                }
                case K_CHIP: soft(sc2[0], sc2[1], Math.max(1.5f, r), Math.max(1.5f, r), 0, 0.62f + 0.3f * sd, 0.64f + 0.3f * sd, 0.68f + 0.3f * sd, 0.9f * (1 - q * q)); break;
                case K_SMOKE: { float rr = r * (1 + 2.2f * q); soft(sc2[0], sc2[1], rr, rr, 0, 0.55f, 0.53f, 0.50f, 0.16f * (float) Math.sin(q * Math.PI)); break; }
                case K_PUFF: { float rr = r * (0.6f + 2.4f * q); soft(sc2[0], sc2[1], rr, rr, 0, 0.62f, 0.58f, 0.50f, 0.20f * (1 - q)); break; }
                case K_MOTE: add(sc2[0], sc2[1], Math.max(1.6f, r), Math.max(1.6f, r), 0, 1f, 0.85f, 0.6f, 0.45f * (float) Math.sin(q * Math.PI) * (0.6f + 0.4f * (float) Math.sin(age * 3 + sd * 6))); break;
                default: solid(sc2[0], sc2[1], Math.max(1.5f, r), Math.max(1f, r * 0.55f), sd + age * (6 + sd), 0.80f, 0.92f, 0.98f, 0.85f * (1 - q * q)); break;
            }
        }
    }

    private void emit(int kind, float x, float y, float z, float vx, float vy, float vz, float life, float size, float sd) {
        int o = pNext * PS;
        pNext = (pNext + 1) % NP;
        pa[o] = x; pa[o + 1] = y; pa[o + 2] = z; pa[o + 3] = vx; pa[o + 4] = vy; pa[o + 5] = vz;
        pa[o + 6] = 0; pa[o + 7] = life; pa[o + 8] = size; pa[o + 9] = kind; pa[o + 10] = sd;
    }

    private void add(float x, float y, float hw, float hh, float rot, float r, float g, float b, float a) { nAdd = put(sAdd, nAdd, x, y, hw, hh, rot, r, g, b, a); }
    private void soft(float x, float y, float hw, float hh, float rot, float r, float g, float b, float a) { nSoft = put(sSoft, nSoft, x, y, hw, hh, rot, r, g, b, a); }
    private void solid(float x, float y, float hw, float hh, float rot, float r, float g, float b, float a) { nSolid = put(sSolid, nSolid, x, y, hw, hh, rot, r, g, b, a); }

    private static int put(float[] v, int n, float x, float y, float hw, float hh, float rot, float r, float g, float b, float a) {
        if (n >= BATCH || a <= 0.004f) return n;
        int o = n * SPR;
        v[o] = x; v[o + 1] = y; v[o + 2] = hw; v[o + 3] = hh; v[o + 4] = rot; v[o + 5] = r; v[o + 6] = g; v[o + 7] = b; v[o + 8] = Math.min(1f, a);
        return n + 1;
    }

    private float rnd() {
        seed = seed * 1103515245 + 12345;
        return ((seed >>> 8) & 0xffff) / 65536f;
    }

    // ------------------------------------------------------------------
    // 행렬 (열 우선, 프레임 중 할당 없음)
    // ------------------------------------------------------------------

    /** 월드 점 → 화면(800×1280) 좌표 out[0..1], 눈에서의 깊이 out[2]. 카메라 뒤면 false. */
    private boolean project(float x, float y, float z, float[] out) {
        float w = vp[3] * x + vp[7] * y + vp[11] * z + vp[15];
        if (w < nearZ) return false;
        out[0] = ((vp[0] * x + vp[4] * y + vp[8] * z + vp[12]) / w * 0.5f + 0.5f) * 800f;
        out[1] = (0.5f - (vp[1] * x + vp[5] * y + vp[9] * z + vp[13]) / w * 0.5f) * 1280f;
        out[2] = w;
        return true;
    }

    private void lookAt(float roll) {
        float fx = tgt[0] - eye[0], fy = tgt[1] - eye[1], fz = tgt[2] - eye[2];
        float fl = (float) Math.sqrt(fx * fx + fy * fy + fz * fz);
        fx /= fl; fy /= fl; fz /= fl;
        float ux = (float) Math.sin(roll), uy = (float) Math.cos(roll);   // 위쪽 = (sin, cos, 0)
        float rx = fy * 0 - fz * uy, ry = fz * ux - fx * 0, rz = fx * uy - fy * ux;
        float rl = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
        rx /= rl; ry /= rl; rz /= rl;
        float vx = ry * fz - rz * fy, vy = rz * fx - rx * fz, vz = rx * fy - ry * fx;
        right[0] = rx; right[1] = ry; right[2] = rz; up[0] = vx; up[1] = vy; up[2] = vz;
        float[] m = view;
        m[0] = rx; m[4] = ry; m[8] = rz; m[12] = -(rx * eye[0] + ry * eye[1] + rz * eye[2]);
        m[1] = vx; m[5] = vy; m[9] = vz; m[13] = -(vx * eye[0] + vy * eye[1] + vz * eye[2]);
        m[2] = -fx; m[6] = -fy; m[10] = -fz; m[14] = fx * eye[0] + fy * eye[1] + fz * eye[2];
        m[3] = 0; m[7] = 0; m[11] = 0; m[15] = 1;
    }

    private void perspective(float near, float far) {
        float[] m = proj;
        for (int i = 0; i < 16; i++) m[i] = 0;
        m[0] = 1f / (FOV_TAN * ASPECT); m[5] = 1f / FOV_TAN;
        m[10] = (far + near) / (near - far); m[11] = -1; m[14] = 2 * far * near / (near - far);
    }

    private static void identity(float[] m) {
        for (int i = 0; i < 16; i++) m[i] = (i % 5 == 0) ? 1 : 0;
    }

    /** m = 점 p를 지나는 축 a(단위 벡터) 둘레로 rad 회전 (오른손 법칙). */
    private static void rotAbout(float[] m, float[] p, float[] a, float rad) {
        float c = (float) Math.cos(rad), s = (float) Math.sin(rad), t = 1 - c, x = a[0], y = a[1], z = a[2];
        m[0] = t * x * x + c; m[1] = t * x * y + s * z; m[2] = t * x * z - s * y; m[3] = 0;
        m[4] = t * x * y - s * z; m[5] = t * y * y + c; m[6] = t * y * z + s * x; m[7] = 0;
        m[8] = t * x * z + s * y; m[9] = t * y * z - s * x; m[10] = t * z * z + c; m[11] = 0;
        m[12] = p[0] - (m[0] * p[0] + m[4] * p[1] + m[8] * p[2]);
        m[13] = p[1] - (m[1] * p[0] + m[5] * p[1] + m[9] * p[2]);
        m[14] = p[2] - (m[2] * p[0] + m[6] * p[1] + m[10] * p[2]);
        m[15] = 1;
    }

    private static void scaleAbout(float[] m, float[] p, float s) {
        identity(m);
        m[0] = m[5] = m[10] = s;
        m[12] = p[0] * (1 - s); m[13] = p[1] * (1 - s); m[14] = p[2] * (1 - s);
    }

    /** out = a · b (out은 a, b와 다른 배열). */
    private static void mul(float[] out, float[] a, float[] b) {
        for (int c = 0; c < 4; c++) {
            float b0 = b[c * 4], b1 = b[c * 4 + 1], b2 = b[c * 4 + 2], b3 = b[c * 4 + 3];
            out[c * 4] = a[0] * b0 + a[4] * b1 + a[8] * b2 + a[12] * b3;
            out[c * 4 + 1] = a[1] * b0 + a[5] * b1 + a[9] * b2 + a[13] * b3;
            out[c * 4 + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3;
            out[c * 4 + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3;
        }
    }

    private static void set(float[] v, float x, float y, float z) { v[0] = x; v[1] = y; v[2] = z; }
    private static void copy(float[] dst, float[] src) { dst[0] = src[0]; dst[1] = src[1]; dst[2] = src[2]; }
    private static float clamp(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
    private static float smooth(float v) { v = clamp(v); return v * v * (3 - 2 * v); }
}
