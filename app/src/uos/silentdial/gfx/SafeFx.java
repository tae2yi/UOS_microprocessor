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
 */
final class SafeFx {
    private static final float CX = 400, CY = 620, STEP = 360f / (GameConfig.DIAL_MAX + 1);

    float angle, shakeX, shakeY, flicker;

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
        float amp = w * w * 9 + c * c * 14;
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
    }

    private static float wrap(float d) {
        d %= 360f;
        return d > 180 ? d - 360 : d < -180 ? d + 360 : d;
    }

    /** 금고 그림·다이얼 위에 그리는 것. */
    void draw(Painter p, RenderSnapshot s, long now) {
        if (s.phase != Phase.PLAYING && s.phase != Phase.ESCAPE) return;
        float ox = shakeX, oy = shakeY;
        double t = now / 1000.0;
        if (!s.lightCovered) {   // 손에 든 빛이 살짝 떠다님
            float lx = CX + 46 * (float) Math.sin(t * 0.37) + ox, ly = CY - 60 + 34 * (float) Math.cos(t * 0.29) + oy;
            p.glow(lx, ly, 430, 470, 0x16ffd9a0, true);
        }
        long tm = now - tickAt;
        if (tm < 150) {   // 딸깍: 위쪽 표시점에서 작은 불빛이 도는 방향으로 튐
            float u = tm / 150f, a = (1 - u) * (1 - u);
            float ty = CY - 214 + oy, tx = CX + ox + tickDir * 10 * u;
            p.glow(tx, ty, 26, 14, ((int) (a * 210) << 24) | 0xffe6b0, true);
            p.glow(CX + ox, ty, 7, 7, ((int) (a * 255) << 24) | 0xffffff, true);
        }
        long sm = now - setAt;
        if (sm < 620) {   // 숫자 확정: 금빛 고리
            float u = sm / 620f, e = 1 - (1 - u) * (1 - u);
            int a = (int) ((1 - u) * 220);
            p.ring(CX + ox, CY + oy, 196 + 120 * e, (a << 24) | 0xffd27a);
            p.ring(CX + ox, CY + oy, 196 + 60 * e, ((int) (a * 0.6f) << 24) | 0xfff0c0);
            p.glow(CX + ox, CY + oy, 300 + 160 * e, 300 + 160 * e, ((int) ((1 - u) * (1 - u) * 110) << 24) | 0xffd890, true);
        }
        if (stethoK > 0.02f) {   // 청진기: 울림판에서 번지는 고리 (가까울수록 빠르고 진함)
            float ph = pulsePhase % 1f;
            float a = stethoK * (0.22f + 0.78f * nearK);
            p.ring(CX + ox, CY + oy, 208 + 46 * ph, ((int) (a * (1 - ph) * 230) << 24) | 0x9fd8ff);
            float ph2 = (pulsePhase + 0.5f) % 1f;
            p.ring(CX + ox, CY + oy, 208 + 46 * ph2, ((int) (a * (1 - ph2) * 150) << 24) | 0x9fd8ff);
            p.glow(CX + ox, CY + oy, 250, 250, ((int) (stethoK * nearK * (0.5f + 0.5f * Math.cos(ph * 6.283)) * 60) << 24) | 0x8fd0ff, true);
        }
        long wm = now - wrongAt;
        if (wm < 380) {
            float u = wm / 380f;
            p.rect(0, 0, 800, 1280, ((int) ((1 - u) * (1 - u) * 90) << 24) | 0xc02010);
            p.ring(CX + ox, CY + oy, 200 + 30 * u, ((int) ((1 - u) * 200) << 24) | 0xff5a3c);
        }
        long cm = now - caughtAt;
        if (cm < 520) {
            float u = cm / 520f;
            p.rect(0, 0, 800, 1280, ((int) ((1 - u) * (1 - u) * 150) << 24) | 0xd01808);
        }
    }

    /** 문이 열리는 동안 (f 0→1, w = 줄어든 문의 폭): 문 가장자리에서 빛이 새고, 다 열리면 안이 환해진다. */
    void drawOpening(Painter p, float f, float w) {
        float e = f * f * (3 - 2 * f);
        float burst = (float) Math.sin(Math.min(1f, f * 1.25f) * Math.PI);   // 틈이 벌어질 때 가장 밝음
        // 문 가장자리 틈
        p.glow(w, 640, 60 + 240 * e, 900, ((int) (burst * 150) << 24) | 0xffe2a8, true);
        p.glow(w, 640, 18 + 30 * e, 760, ((int) (burst * 220) << 24) | 0xfff6dc, true);
        // 안쪽에서 쏟아지는 따뜻한 빛
        p.glow(w + (800 - w) * 0.5f, 660, 240 + 420 * e, 520 + 300 * e, ((int) (e * (0.6f + 0.4f * burst) * 105) << 24) | 0xffcf8a, true);
        if (f < 0.22f) {   // 빗장이 풀리는 순간
            float u = f / 0.22f;
            p.ring(CX, CY, 190 + 200 * u, ((int) ((1 - u) * 230) << 24) | 0xffe2a8);
            p.rect(0, 0, 800, 1280, ((int) ((1 - u) * (1 - u) * 60) << 24) | 0xfff0d0);
        }
    }
}
