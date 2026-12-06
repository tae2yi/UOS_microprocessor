package uos.silentdial.gfx;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;

/**
 * 맵 버전의 작은 HUD (화면 위쪽 띠). 왼쪽: 남은 시간. 오른쪽: 의심 게이지, 찾은 단서, 청진기, 손전등.
 * 글자 층(Overlay)은 내용이 바뀔 때만 통째로 다시 올리므로, 매 프레임 바뀌는 것(게이지·시간 막대)은 사각형으로 그리고
 * 가끔 바뀌는 것(시간 숫자 1초마다, 단서 수)은 작은 비트맵 두 장만 다시 만든다. 프레임마다 새로 만드는 객체 없음.
 * 발표 모드는 위쪽 150px이 보드 미러 띠라 그 아래로 내린다.
 */
final class Hud {
    private static final int BRASS = 0xd4a85a, INK = 0xeae4d6;
    private static final int STRIP_H = 132, TIME_W = 168, TIME_H = 52, STATE_W = 300, STATE_H = 40;

    private Bitmap strip, time, state;
    private Canvas timeC, stateC;
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG), fp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rf = new RectF();
    private final char[] digits = new char[5];
    private int timeKey = -1, stateKey = -1, timeVer, stateVer;
    private float shown, susShown, hot;
    private int lastHints = -1;
    private long hintAt = -100000;

    void draw(Painter p, RenderSnapshot s, long now, float dt, float lightK) {
        boolean on = s.map && (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE || s.phase == Phase.PAUSED) && s.mode != Mode.OPENING;
        shown += ((on ? 1 : 0) - shown) * (1 - (float) Math.exp(-dt * (on ? 5 : 12)));
        if (!on && shown < 0.02f) { shown = 0; lastHints = -1; return; }
        if (strip == null) build();
        float a = shown, oy = (s.presentation ? 150 : 0) - (1 - shown) * 16;
        boolean close = s.mode != Mode.MAP;   // 확대 화면에서는 조금 옅게
        if (close) a *= 0.8f;

        p.bitmap("hud_strip", 0, strip, 400, oy + STRIP_H / 2f, 800, STRIP_H, 0, a);

        // 남은 시간: 숫자는 1초에 한 번만 다시 그림, 막대는 매 프레임
        int sec = (int) Math.max(0, (s.timeLeftMs + 999) / 1000);
        float frac = s.timeLimitMs > 0 ? Math.max(0f, Math.min(1f, s.timeLeftMs / (float) s.timeLimitMs)) : 0;
        boolean low = frac < 0.2f;
        int key = sec * 2 + (low ? 1 : 0);
        if (key != timeKey) { timeKey = key; timeVer++; drawTime(sec, low); }
        p.bitmap("hud_time", timeVer, time, 34 + TIME_W / 2f, oy + 52 + TIME_H / 2f, TIME_W, TIME_H, 0, a);
        int al = (int) (a * 255);
        float pulse = low ? 0.65f + 0.35f * (float) Math.sin(now / 180.0) : 1;
        p.rect(36, oy + 106, 150, 3, ((int) (a * 70) << 24) | INK);
        p.rect(36, oy + 106, 150 * frac, 3, ((int) (al * pulse) << 24) | (low ? 0xe0533c : BRASS));

        // 의심 게이지 8칸 (보드 LCD와 같은 칸 수). 보이는 중이면 붉게 달아오름
        susShown += (s.suspicion - susShown) * (1 - (float) Math.exp(-dt * 10));
        hot += ((s.seen ? 1 : 0) - hot) * (1 - (float) Math.exp(-dt * 8));
        float cells = susShown * 8 / 100f, x0 = 524, w = 20, gap = 4;
        if (hot > 0.02f) p.glow(x0 + 94, oy + 66, 150, 34, ((int) (a * hot * (70 + 40 * Math.sin(now / 120.0))) << 24) | 0xe0402a, true);
        for (int i = 0; i < 8; i++) {
            float f = Math.max(0f, Math.min(1f, cells - i)), x = x0 + i * (w + gap);
            p.rect(x, oy + 58, w, 14, ((int) (a * 64) << 24) | INK);
            if (f <= 0) continue;
            int col = i >= 6 ? 0xe0533c : i >= 4 ? 0xe89a4a : BRASS;
            p.rect(x, oy + 58, w * f, 14, (al << 24) | col);
        }

        // 단서·청진기·손전등: 바뀔 때만 다시 그림
        int total = Math.max(s.hintsTotal, s.hintsUsed), found = Math.min(s.hintsUsed, total);
        int sk = found | total << 5 | (s.stethoOwned ? 1 << 10 : 0) | Math.max(0, Math.min(15, s.stethoLeft)) << 11 | (s.lightCovered ? 1 << 15 : 0);
        if (sk != stateKey) { stateKey = sk; stateVer++; drawState(found, total, s.stethoOwned, s.stethoLeft, !s.lightCovered); }
        p.bitmap("hud_state", stateVer, state, 712 - STATE_W / 2f, oy + 84 + STATE_H / 2f, STATE_W, STATE_H, 0, a);
        if (lastHints >= 0 && found > lastHints) hintAt = now;
        lastHints = found;
        long hm = now - hintAt;
        if (hm < 900 && found > 0) {   // 방금 찾은 단서: 마름모가 반짝
            float u = hm / 900f, x = diamondX(found - 1, total, s.stethoOwned);
            p.glow(x, oy + 104, 16 + 40 * u, 16 + 40 * u, ((int) (a * (1 - u) * 230) << 24) | 0xffe0a0, true);
            p.ring(x, oy + 104, 10 + 34 * u, ((int) (a * (1 - u) * 200) << 24) | 0xffd890);
        }
        // 손전등 켜짐: 아이콘 앞에 작은 빛
        if (lightK > 0.05f) p.glow(712 - 6, oy + 104, 20, 12, ((int) (a * lightK * 120) << 24) | 0xffd890, true);
    }

    /** 오른쪽 끝에서부터: 손전등(46) · [청진기(64)] · 단서 마름모들 (18 간격). hud_state 비트맵의 왼쪽 = 712 − STATE_W. */
    private static float diamondX(int i, int total, boolean stetho) {
        float right = 712 - 46 - (stetho ? 64 : 0) - 14;
        return right - (total - 1 - i) * 18 - 6;
    }

    private void build() {
        Typeface semi = Fonts.or(Fonts.condSemi, Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        strip = Bitmap.createBitmap(800, STRIP_H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(strip);
        fp.setShader(new LinearGradient(0, 0, 0, STRIP_H, new int[] { 0xc0000000, 0x70000000, 0x00000000 }, new float[] { 0f, 0.55f, 1f },
                Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 800, STRIP_H, fp);
        fp.setShader(null);
        tp.setTypeface(semi); tp.setTextSize(19); tp.setColor(0xff000000 | BRASS);
        tp.setShadowLayer(4, 0, 1, 0xc0000000);
        Overlay.drawTracked(c, tp, "TIME LEFT", 36, 44, 5);
        String t = "SUSPICION";
        Overlay.drawTracked(c, tp, t, 712 - Overlay.tracked(tp, t, 5), 44, 5);
        tp.clearShadowLayer();
        time = Bitmap.createBitmap(TIME_W, TIME_H, Bitmap.Config.ARGB_8888);
        timeC = new Canvas(time);
        state = Bitmap.createBitmap(STATE_W, STATE_H, Bitmap.Config.ARGB_8888);
        stateC = new Canvas(state);
    }

    private void drawTime(int sec, boolean low) {
        timeC.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
        int m = Math.min(99, sec / 60), ss = sec % 60, n = 0;
        if (m >= 10) digits[n++] = (char) ('0' + m / 10);
        digits[n++] = (char) ('0' + m % 10);
        digits[n++] = ':';
        digits[n++] = (char) ('0' + ss / 10);
        digits[n++] = (char) ('0' + ss % 10);
        tp.setTypeface(Fonts.or(Fonts.mono, Typeface.MONOSPACE)); tp.setTextSize(44);
        tp.setColor(low ? 0xffff7a5c : 0xff000000 | INK);
        tp.setShadowLayer(6, 0, 2, 0xd0000000);
        timeC.drawText(digits, 0, n, 0, 42, tp);
        tp.clearShadowLayer();
    }

    private void drawState(int found, int total, boolean stetho, int stethoLeft, boolean lightOn) {
        Canvas c = stateC;
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR);
        float cy = STATE_H / 2f, x = STATE_W;
        // 손전등: 몸통 + 머리, 켜져 있으면 금색·빛살, 꺼져 있으면 옅은 테두리
        x -= 46;
        int col = lightOn ? 0xff000000 | BRASS : 0x90eae4d6;
        fp.setStyle(lightOn ? Paint.Style.FILL : Paint.Style.STROKE); fp.setStrokeWidth(1.6f); fp.setColor(col);
        rf.set(x + 20, cy - 5, x + 40, cy + 5); c.drawRoundRect(rf, 2, 2, fp);
        path.reset();
        path.moveTo(x + 20, cy - 5); path.lineTo(x + 11, cy - 9); path.lineTo(x + 11, cy + 9); path.lineTo(x + 20, cy + 5); path.close();
        c.drawPath(path, fp);
        fp.setStyle(Paint.Style.STROKE);
        if (lightOn) {
            c.drawLine(x + 6, cy, x, cy, fp); c.drawLine(x + 6, cy - 6, x + 1, cy - 10, fp); c.drawLine(x + 6, cy + 6, x + 1, cy + 10, fp);
        } else {
            fp.setColor(0xc0e0533c); c.drawLine(x + 8, cy + 12, x + 42, cy - 12, fp);
        }
        // 청진기: 귀꽂이 고리 + 줄 + 울림판, 옆에 남은 횟수 점
        if (stetho) {
            x -= 64;
            fp.setColor(0xff000000 | BRASS); fp.setStrokeWidth(2f);
            rf.set(x + 6, cy - 22, x + 26, cy + 4); c.drawArc(rf, 0, 180, false, fp);
            c.drawLine(x + 16, cy + 4, x + 16, cy + 9, fp);
            rf.set(x + 16, cy - 2, x + 34, cy + 16); c.drawArc(rf, 90, 90, false, fp);
            fp.setStyle(Paint.Style.FILL);
            c.drawCircle(x + 30, cy + 8, 5.5f, fp);
            for (int i = 0; i < Math.min(3, stethoLeft); i++) c.drawCircle(x + 44 + i * 8, cy + 8, 2.5f, fp);
        }
        // 단서: 찾은 것은 채운 마름모, 남은 것은 테두리
        x -= 14;
        for (int i = total - 1; i >= 0; i--) {
            float dx = x - (total - 1 - i) * 18 - 6;
            path.reset();
            path.moveTo(dx, cy - 7); path.lineTo(dx + 6, cy); path.lineTo(dx, cy + 7); path.lineTo(dx - 6, cy); path.close();
            if (i < found) { fp.setStyle(Paint.Style.FILL); fp.setColor(0xff000000 | BRASS); }
            else { fp.setStyle(Paint.Style.STROKE); fp.setStrokeWidth(1.4f); fp.setColor(0x90eae4d6); }
            c.drawPath(path, fp);
        }
        fp.setStyle(Paint.Style.FILL);
    }
}
