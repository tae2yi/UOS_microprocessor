package uos.silentdial.gfx;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;

/**
 * 금고 화면을 살아 보이게 하는 연출 (규칙과 무관, 스냅샷만 읽음).
 * 다이얼: 스프링으로 따라가며 살짝 지나쳤다 돌아옴 (눈금마다 딸깍). 눈금이 바뀌는 순간 표시점에 작은 불빛.
 * 숫자 확정: 금빛 고리가 퍼짐. 틀림: 화면이 흔들리고 붉게. 적발: 더 세게.
 * 청진기: 정답에 가까울수록 고리가 빠르고 진하게 뜀 (진동과 같은 정보 → 치트 아님).
 * 손전등 빛은 숨 쉬듯 일렁이고, 문이 열릴 때 안에서 빛이 쏟아진다.
 *
 * 카메라 (12/06): 닫힌 금고 그림은 화면보다 크고(1200×1920 = 배치 800×1280의 1.5배) 화면은 그 일부를 확대해서 본다.
 * 몸을 숙이고 금고를 따는 느낌: 천천히 숨 쉬듯 흔들리고, 다이얼을 돌리는 쪽으로 살짝 따라가고, 눈금마다·청진기로 가까워질수록
 * 조금 다가가고, 틀리면 움찔하고, 문이 열릴 때 물러나 전체가 보인다. 배경·손잡이·효과는 모두 (camX, camY, zoom) 하나로 그린다
 * (손잡이만 아주 조금 더 움직임 = 시차). 글자·HUD는 카메라와 무관하게 화면에 고정.
 */
final class SafeFx {
    private static final float STEP = 360f / (GameConfig.DIAL_MAX + 1);

    // ---- 그림 자리 (배치 좌표 = 800×1280 기준. interface-contract §3.1) ----
    static final float ART_W = 800, ART_H = 1280;     // 닫힌 금고 그림이 덮는 배치 크기 (그림 픽셀은 이것의 1.5배)
    static final float ART_CX = 400, ART_CY = 620;    // 그 안의 다이얼 중심
    static final float KNOB_D = 400;                  // 손잡이 그림을 그리는 지름
    // ---- 카메라 조절값 ----
    static final float ZOOM = 1.25f;                  // 평소 확대 (1 = 그림 전체가 화면에 꼭 맞음)
    static final float ZOOM_MAX = 1.45f;              // 이보다 다가가지 않음 (그림 해상도 1.5배 안쪽)
    static final float DIAL_X = 400, DIAL_Y = 600;    // 평소 다이얼 중심의 화면 자리 (아래쪽 안내·데모 띠 y≥1015 와 겹치지 않게)
    static final float SWAY_X = 5f, SWAY_Y = 4f;      // 숨 쉬듯 떠다니는 폭 (px)
    static final float BREATH_ZOOM = 0.005f;          // 숨에 따른 확대 변화
    static final float PAN_TURN = 8f;                 // 다이얼을 돌리는 쪽으로 따라가는 폭 (px)
    static final float TURN_FULL_DPS = 160f;          // 이 속도(도/초)로 돌리면 따라가는 폭이 최대
    static final float PUSH_TURN = 0.02f;             // 돌리는 동안 다가감
    static final float PUSH_TICK = 0.010f;            // 눈금마다 톡 다가감
    static final float PUSH_STETHO = 0.03f;           // 청진기를 대면 다가감
    static final float PUSH_NEAR = 0.09f;             // 청진기 사용 중 정답에 가까울수록 (진동 세기와 같은 stethoNear 만 씀)
    static final float JOLT_WRONG = 9f, JOLT_CAUGHT = 14f;   // 틀림·적발 흔들림 (px)
    static final float JOLT_ZOOM = 0.035f;            // 틀렸을 때 움찔 물러남
    static final float PARALLAX = 0.14f, PARALLAX_MAX = 1.2f;   // 손잡이가 배경보다 더 움직이는 비율과 한계 (px. 눈금 읽기에 지장 없게 작게)
    static final float PULLBACK = 0.38f;              // 문 열림 진행의 이 비율까지 물러나 그림 전체가 보임

    float angle, shakeX, shakeY, flicker;
    /** 카메라: 다이얼 중심의 화면 자리와 확대 (배치 px → 화면 px). 손잡이는 여기에 (knobDx, knobDy) 를 더한 자리. */
    float camX = DIAL_X, camY = DIAL_Y, zoom = ZOOM, knobDx, knobDy;
    private float zoomS = ZOOM, turnS, openZ0 = ZOOM, openX0 = DIAL_X, openY0 = DIAL_Y;
    private boolean wasOpening;

    private float vel, pulsePhase, nearK, stethoK;
    private boolean init;
    private int lastDial = -1, lastWrongs = -1, lastViolations = -1, lastEntered = -1, lastLock = -1, tickDir = 1;
    private long tickAt = -100000, setAt = -100000, wrongAt = -100000, caughtAt = -100000;

    /** 매 프레임 (금고 화면일 때만). target = 다이얼이 가리켜야 할 각도 (deg). */
    void update(RenderSnapshot s, long now, float dt, float target) {
        boolean play = (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE) && s.mode == Mode.SAFE;
        if (!init || Math.abs(wrap(target - angle)) > 120) { angle = target; vel = 0; init = true; }
        // 스프링 (ω = 34 rad/s, 감쇠비 0.42 → 한 번 지나쳤다 멈춤). 프레임이 길어도 흔들리지 않게 잘게 나눔
        float left = Math.min(dt, 0.1f);
        while (left > 1e-4f) {
            float h = Math.min(left, 0.006f);
            float d = wrap(target - angle);
            vel += (34f * 34f * d - 2 * 0.42f * 34f * vel) * h;
            angle += vel * h;
            left -= h;
        }
        if (s.dialValue != lastDial) {
            if (lastDial >= 0 && play) { tickAt = now; tickDir = wrap((s.dialValue - lastDial) * STEP) >= 0 ? 1 : -1; }
            lastDial = s.dialValue;
        }
        int entered = 0;
        if (s.entered != null) for (int v : s.entered) if (v >= 0) entered++;
        if (s.lockIndex != lastLock) { lastLock = s.lockIndex; lastEntered = entered; }
        if (entered > lastEntered && play) setAt = now;
        lastEntered = entered;
        if (lastWrongs >= 0 && s.wrongs > lastWrongs && play) wrongAt = now;
        lastWrongs = s.wrongs;
        if (lastViolations >= 0 && s.violations > lastViolations && play) caughtAt = now;
        lastViolations = s.violations;

        float w = Math.max(0, 1 - (now - wrongAt) / 380f), c = Math.max(0, 1 - (now - caughtAt) / 520f);
        float amp = w * w * JOLT_WRONG + c * c * JOLT_CAUGHT;
        shakeX = amp * (float) Math.sin(now * 0.085); shakeY = amp * 0.5f * (float) Math.cos(now * 0.117);
        // 손전등 빛의 숨: 아주 느린 일렁임 + 가끔 살짝 어두워짐
        double t = now / 1000.0;
        float dip = (float) Math.max(0, Math.sin(t * 0.83) * Math.sin(t * 2.9) - 0.82) * 0.5f;
        flicker = s.lightCovered || !play ? 0 : 0.018f + 0.016f * (float) Math.sin(t * 1.7) + 0.01f * (float) Math.sin(t * 7.3) + dip;

        float k = 1 - (float) Math.exp(-dt * 6);
        stethoK += ((play && s.stethoActive ? 1 : 0) - stethoK) * k;
        nearK += (s.stethoNear - nearK) * (1 - (float) Math.exp(-dt * 12));
        pulsePhase += dt * (0.9f + 5.5f * nearK);
        if (pulsePhase > 1000) pulsePhase -= 1000;
        camera(s, now, dt, play, w * w + c * c);
    }

    /** 카메라 한 프레임. jolt = 틀림·적발 직후 1→0. */
    private void camera(RenderSnapshot s, long now, float dt, boolean play, float jolt) {
        double t = now / 1000.0;
        float turn = Math.max(-1, Math.min(1, vel / TURN_FULL_DPS));
        turnS += (turn - turnS) * (1 - (float) Math.exp(-dt * 5));
        float tick = Math.max(0, 1 - (now - tickAt) / 220f);
        float zt = ZOOM;
        if (play) zt += PUSH_TURN * Math.min(1, Math.abs(turnS)) + stethoK * (PUSH_STETHO + PUSH_NEAR * nearK);
        zoomS += (zt - zoomS) * (1 - (float) Math.exp(-dt * 3.2f));
        float z = zoomS + PUSH_TICK * tick * tick + BREATH_ZOOM * (float) Math.sin(t * 0.82) - JOLT_ZOOM * jolt;
        float px = SWAY_X * (float) Math.sin(t * 0.61) + 0.4f * SWAY_X * (float) Math.sin(t * 1.37 + 1.0) + PAN_TURN * turnS;
        float py = SWAY_Y * (float) Math.cos(t * 0.47) + 0.4f * SWAY_Y * (float) Math.sin(t * 1.13);
        float cx = DIAL_X + px + shakeX, cy = DIAL_Y + py + shakeY;
        boolean opening = (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE) && s.mode == Mode.OPENING;
        if (opening) {   // 물러나며 그림 전체가 화면에 꼭 맞게 → 그 뒤 문이 열림
            if (!wasOpening) { openZ0 = zoom; openX0 = camX; openY0 = camY; }
            float u = Math.min(1, s.openingFrac / PULLBACK);
            u = u * u * (3 - 2 * u);
            z = openZ0 + (1 - openZ0) * u;
            cx = openX0 + (ART_CX - openX0) * u;
            cy = openY0 + (ART_CY - openY0) * u;
            zoomS = z;   // 다음 금고에서는 여기서부터 다시 다가감
        }
        wasOpening = opening;
        z = Math.max(1, Math.min(ZOOM_MAX, z));
        // 그림이 화면을 항상 덮게
        cx = Math.max(800 - (ART_W - ART_CX) * z, Math.min(ART_CX * z, cx));
        cy = Math.max(1280 - (ART_H - ART_CY) * z, Math.min(ART_CY * z, cy));
        zoom = z; camX = cx; camY = cy;
        float far = opening ? 0 : 1;
        knobDx = far * Math.max(-PARALLAX_MAX, Math.min(PARALLAX_MAX, px * PARALLAX));
        knobDy = far * Math.max(-PARALLAX_MAX, Math.min(PARALLAX_MAX, py * PARALLAX));
    }

    private static float wrap(float d) {
        d %= 360f;
        return d > 180 ? d - 360 : d < -180 ? d + 360 : d;
    }

    /** 금고 그림·다이얼 위에 그리는 것. */
    void draw(Painter p, RenderSnapshot s, long now) {
        if (s.phase != Phase.PLAYING && s.phase != Phase.ESCAPE) return;
        final float CX = camX, CY = camY, Z = zoom, ox = 0, oy = 0;   // 흔들림은 카메라에 들어 있음
        double t = now / 1000.0;
        if (!s.lightCovered) {   // 손에 든 빛이 살짝 떠다님: 밝은 자리, 다이얼에 비친 반짝임(화면에 고정), 반대로 움직이는 구석 그늘
            float wx = 46 * (float) Math.sin(t * 0.37) + 12 * (float) Math.sin(t * 1.9), wy = 34 * (float) Math.cos(t * 0.29) + 9 * (float) Math.sin(t * 1.4);
            p.glow(CX + wx, CY - 60 * Z + wy, 430 * Z, 470 * Z, 0x16ffd9a0, true);
            p.glow(CX - 50 * Z + wx * 0.3f, CY - 66 * Z + wy * 0.3f, 100 * Z, 62 * Z, 0x12fff2d8, true);
            for (int i = 0; i < 4; i++)
                p.glow((i & 1) * 800 - wx * 1.6f, (i >> 1) * 1280 - wy * 1.6f, 400, 440, 0x3c000000, false);
        }
        long tm = now - tickAt;
        if (tm < 150) {   // 딸깍: 위쪽 표시점에서 작은 불빛이 도는 방향으로 튐
            float u = tm / 150f, a = (1 - u) * (1 - u);
            float ty = CY - 214 * Z + oy, tx = CX + ox + tickDir * 10 * u;
            p.glow(tx, ty, 26, 14, ((int) (a * 210) << 24) | 0xffe6b0, true);
            p.glow(CX + ox, ty, 7, 7, ((int) (a * 255) << 24) | 0xffffff, true);
        }
        long sm = now - setAt;
        if (sm < 620) {   // 숫자 확정: 금빛 고리
            float u = sm / 620f, e = 1 - (1 - u) * (1 - u);
            int a = (int) ((1 - u) * 220);
            p.ring(CX + ox, CY + oy, (196 + 120 * e) * Z, (a << 24) | 0xffd27a);
            p.ring(CX + ox, CY + oy, (196 + 60 * e) * Z, ((int) (a * 0.6f) << 24) | 0xfff0c0);
            p.glow(CX + ox, CY + oy, (300 + 160 * e) * Z, (300 + 160 * e) * Z, ((int) ((1 - u) * (1 - u) * 110) << 24) | 0xffd890, true);
        }
        if (stethoK > 0.02f) {   // 청진기: 울림판에서 번지는 고리 (가까울수록 빠르고 진함)
            float ph = pulsePhase % 1f;
            float a = stethoK * (0.22f + 0.78f * nearK);
            p.ring(CX + ox, CY + oy, (208 + 46 * ph) * Z, ((int) (a * (1 - ph) * 230) << 24) | 0x9fd8ff);
            float ph2 = (pulsePhase + 0.5f) % 1f;
            p.ring(CX + ox, CY + oy, (208 + 46 * ph2) * Z, ((int) (a * (1 - ph2) * 150) << 24) | 0x9fd8ff);
            p.glow(CX + ox, CY + oy, 250 * Z, 250 * Z, ((int) (stethoK * nearK * (0.5f + 0.5f * Math.cos(ph * 6.283)) * 60) << 24) | 0x8fd0ff, true);
        }
        long wm = now - wrongAt;
        if (wm < 380) {
            float u = wm / 380f;
            p.rect(0, 0, 800, 1280, ((int) ((1 - u) * (1 - u) * 90) << 24) | 0xc02010);
            p.ring(CX + ox, CY + oy, (200 + 30 * u) * Z, ((int) ((1 - u) * 200) << 24) | 0xff5a3c);
        }
        long cm = now - caughtAt;
        if (cm < 520) {
            float u = cm / 520f;
            p.rect(0, 0, 800, 1280, ((int) ((1 - u) * (1 - u) * 150) << 24) | 0xd01808);
        }
    }

    /** 문이 열리는 동안 (f 0→1, w = 줄어든 문의 오른쪽 끝, sx = 가로로 줄어든 비율): 문 가장자리에서 빛이 새고, 다 열리면 안이 환해진다. */
    void drawOpening(Painter p, float f, float w, float sx) {
        final float CX = camX * sx, CY = camY;
        float e = f * f * (3 - 2 * f);
        float burst = (float) Math.sin(Math.min(1f, f * 1.25f) * Math.PI);   // 틈이 벌어질 때 가장 밝음
        // 문 가장자리 틈
        p.glow(w, 640, 60 + 240 * e, 900, ((int) (burst * 150) << 24) | 0xffe2a8, true);
        p.glow(w, 640, 18 + 30 * e, 760, ((int) (burst * 220) << 24) | 0xfff6dc, true);
        // 안쪽에서 쏟아지는 따뜻한 빛
        p.glow(w + (800 - w) * 0.5f, 660, 240 + 420 * e, 520 + 300 * e, ((int) (e * (0.6f + 0.4f * burst) * 105) << 24) | 0xffcf8a, true);
        if (f < 0.22f) {   // 빗장이 풀리는 순간
            float u = f / 0.22f;
            p.ring(CX, CY, (190 + 200 * u) * zoom, ((int) ((1 - u) * 230) << 24) | 0xffe2a8);
            p.rect(0, 0, 800, 1280, ((int) ((1 - u) * (1 - u) * 60) << 24) | 0xfff0d0);
        }
    }
}
