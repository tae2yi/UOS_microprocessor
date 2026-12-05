package uos.silentdial.gfx;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import uos.silentdial.core.MapData;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;

/**
 * 맵 버전 장면 (game-schema §5.7 그리는 순서): bg_room → fg 물체와 캐릭터를 발자국 아래쪽 y 순 → 어둠·손전등
 * → 순찰 경로·소음 원·아이콘 → 문 지날 때 검게. 조사·키패드·무전기 확대 화면도 여기서.
 * GL과 Canvas가 같은 코드를 쓰도록 Painter로만 그린다.
 */
final class MapScene {
    static final int WHITE = 0xffffffff;
    /** 키패드 키 가운데 (contract §3.5), 버튼 id 순서 1 C, 2 U, 3 R, 4 D, 5 L. */
    static final float[][] KEY_XY = { null, { 400, 620 }, { 400, 470 }, { 550, 620 }, { 400, 770 }, { 250, 620 } };
    /** 손전등 렌즈 위치 (발 기준, PR #28). [아래, 왼쪽, 오른쪽, 위] */
    private static final float[][] THIEF_LENS = { { -18, -25 }, { -31, -65 }, { 31, -35 }, { 18, -75 } };
    private static final float[][] GUARD_LENS = { { -24, -25 }, { -30, -69 }, { 30, -29 }, { 24, -74 } };
    private static final float[][] DIR = { { 0, 1 }, { -1, 0 }, { 1, 0 }, { 0, -1 } };

    private final MapData map;
    private final Painter.Light light = new Painter.Light();
    private final Map<String, Bitmap> labels = new HashMap<String, Bitmap>();
    private Bitmap radioLcd;
    private int radioVersion = -1;
    private final List<Object[]> sorted = new ArrayList<Object[]>();
    private float red;

    MapScene(MapData map) { this.map = map; }

    /** 이 스냅샷을 맵 장면으로 그려야 하는지 (금고 화면·메뉴가 아니면). */
    boolean handles(RenderSnapshot s) {
        if (!s.map || s.room == null) return false;
        switch (s.phase) {
            case READY: case PLAYING: case ESCAPE: case PAUSED: case RESULT: break;
            default: return false;
        }
        if (s.mode == Mode.SAFE) return false;
        if (s.mode == Mode.OPENING) return s.lockIndex == 1;   // 키패드 문 열림은 키패드 화면
        return true;
    }

    void draw(Painter p, RenderSnapshot s, long now, float dt) {
        float k = 1 - (float) Math.exp(-dt * 6);
        red += ((s.escape ? 1f : 0f) - red) * k;
        if (s.phase == Phase.RESULT && s.outcome == Types.Outcome.CLEAR && p.has("ui_letter_bg")) {
            p.setDim(0, 0);
            p.image("ui_letter_bg", 0, 0, 800, 1280, WHITE);
            return;
        }
        switch (s.mode) {
            case INSPECT: drawInspect(p, s); break;
            case KEYPAD: case OPENING: drawKeypad(p, s, now); break;
            case RADIO: drawRadio(p, s); break;
            default: drawRoom(p, s, now); break;
        }
    }

    // ------------------------------------------------------------------
    // 방
    // ------------------------------------------------------------------

    /** 55° 카메라에서 평평한 바닥의 카메라 공간 노멀 (contract §3.7): 노멀맵이 없는 그림은 이 값으로. */
    static final int FLOOR_N = 0x80c9e8;

    private void drawRoom(Painter p, RenderSnapshot s, long now) {
        p.setDim(0, 0);
        p.beginLit(!s.lightCovered);
        String bg = strip(map.roomBg.get(s.room));
        sorted.clear();
        for (MapData.Obj o : map.in(s.room)) if (o.fg != null) sorted.add(new Object[] { (float) (o.y + o.h), o });
        sorted.add(new Object[] { s.py, "player" });
        if (s.guardVisible) sorted.add(new Object[] { s.gy, "guard" });
        Collections.sort(sorted, BY_Y);

        layers(p, s, now, bg, false);
        if (p.wantsNormals()) {   // 같은 순서로 노멀 버퍼에 (그림자리마다 _n, 없으면 바닥 노멀)
            p.beginNormals();
            layers(p, s, now, bg, true);
            p.setFlat(false, 0);
        }

        float[] lens = THIEF_LENS[s.facing];
        light.on = !s.lightCovered;
        light.px = s.px + lens[0]; light.py = s.py + lens[1];
        light.pdx = DIR[s.facing][0]; light.pdy = DIR[s.facing][1];
        light.bodyX = s.px; light.bodyY = s.py - 50;
        light.footX = s.px; light.footY = s.py;
        light.gFootX = s.gx; light.gFootY = s.gy;
        light.pLensVis = s.facing == 3 ? 0 : 1;   // 위(등)를 보면 렌즈가 몸에 가려짐
        light.gLensVis = s.gFacing == 3 ? 0 : 1;
        light.guard = s.guardVisible;
        if (s.guardVisible) {
            float[] gl = GUARD_LENS[s.gFacing];
            double a = Math.toRadians(s.gDirDeg);
            light.gx = s.gx + gl[0]; light.gy = s.gy + gl[1];
            light.gdx = (float) Math.cos(a); light.gdy = (float) Math.sin(a);
        }
        light.red = red;
        light.fade = 0;
        p.endLit(light);

        // 빛 위에 그리는 것들
        if (s.patrolSegs != null) {
            for (int i = 0; i + 3 < s.patrolSegs.length; i += 4) dashes(p, s.patrolSegs[i], s.patrolSegs[i + 1], s.patrolSegs[i + 2], s.patrolSegs[i + 3]);
        }
        if (s.noises != null) {
            for (int i = 0; i + 3 < s.noises.length; i += 4) {
                float age = s.noises[i + 3];
                int a = (int) ((1 - age) * 170);
                p.ring(s.noises[i], s.noises[i + 1] - 20, s.noises[i + 2] * (0.25f + 0.75f * age) * 0.5f, (a << 24) | 0xffe7c9);
            }
        }
        float bob = (float) Math.sin(now / 220.0) * 6;
        if (s.iconKind != null) {
            String n = "ui_icon_" + s.iconKind;
            if (p.has(n)) p.image(n, s.iconX - 32, s.iconY - 84 + bob, 64, 64, 0xf0ffffff);
        }
        if (s.guardVisible && s.guardIcon > 0) {
            String n = s.guardIcon == 2 ? "ui_icon_alert" : "ui_icon_question";
            int col = s.guardIcon == 2 ? 0xffff5a3c : 0xffffe08a;
            if (p.has(n)) p.image(n, s.gx - 32, s.gy - 200 + bob, 64, 64, col);
        }
        if (s.fade > 0) p.rect(0, 0, 800, 1280, ((int) (s.fade * 255) << 24));
    }

    private static final Comparator<Object[]> BY_Y = new Comparator<Object[]>() {
        public int compare(Object[] a, Object[] b) { return Float.compare((Float) a[0], (Float) b[0]); }
    };

    /** 배경 → y 순 전경·캐릭터. normals면 각 그림의 _n (없으면 그 그림의 알파로 바닥 노멀). */
    private void layers(Painter p, RenderSnapshot s, long now, String bg, boolean normals) {
        if (!normals) {
            if (p.has(bg)) p.image(bg, 0, 0, 800, 1280, WHITE); else p.rect(0, 0, 800, 1280, 0xff2a2620);
        } else if (p.has(bg + "_n")) {
            p.setFlat(false, 0);
            p.image(bg + "_n", 0, 0, 800, 1280, WHITE);
        }
        for (Object[] d : sorted) {
            if (d[1] instanceof MapData.Obj) {
                MapData.Obj o = (MapData.Obj) d[1];
                String n = strip(o.fg);
                if (!p.has(n)) continue;
                String img = pick(p, n, normals);
                p.image(img, o.fgX, o.fgY, p.width(n), p.height(n), WHITE);
            } else if ("player".equals(d[1])) {
                sprite(p, "spr_player", s.px, s.py, s.facing, s.moving, now, 0xff2b3a55, normals, 26);
            } else {
                sprite(p, "spr_guard", s.gx, s.gy, s.gFacing, s.gMoving, now, 0xff6b6f75, normals, 30);
            }
        }
    }

    /** 노멀 패스에서 그릴 그림: _n이 있으면 그것, 없으면 원래 그림을 바닥 노멀 한 색으로. */
    private static String pick(Painter p, String name, boolean normals) {
        if (!normals) { return name; }
        if (p.has(name + "_n")) { p.setFlat(false, 0); return name + "_n"; }
        p.setFlat(true, FLOOR_N);
        return name;
    }

    /**
     * 스프라이트 640×512, 128칸, 열 = 서 있음 + 걷기 4, 줄 = 아래·왼쪽·오른쪽·위, 기준점 (64,120) (contract §3.3).
     * 색 패스에서는 먼저 발밑 그림자(반폭 shadowRx)를 깔고, 사람 표시를 켠 채 그린다 (다른 사람 손전등 그림자가 몸 위에 안 생기게).
     */
    private static void sprite(Painter p, String name, float x, float y, int facing, boolean moving, long now, int fallback,
            boolean normals, float shadowRx) {
        if (!normals) {
            p.blob(x, y - 2, shadowRx, shadowRx * 0.38f, 0x99000000);
            p.setPerson(true);
        }
        if (!p.has(name)) {   // 그림이 없으면 발자국 표시만
            if (!normals) p.rect(x - 18, y - 100, 36, 100, fallback);
        } else {
            int col = moving ? 1 + (int) ((now / 110) % 4) : 0;
            String img = pick(p, name, normals);
            p.imageSrc(img, col * 128, facing * 128, 128, 128, x - 64, y - 120, 128, 128, WHITE);
        }
        if (!normals) p.setPerson(false);
    }

    private static void dashes(Painter p, float x1, float y1, float x2, float y2) {
        float dx = x2 - x1, dy = y2 - y1, len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1) return;
        float ux = dx / len, uy = dy / len;
        for (float d = 0; d < len; d += 30) {
            float e = Math.min(len, d + 15);
            p.line(x1 + ux * d, y1 + uy * d, x1 + ux * e, y1 + uy * e, 6, 0xd8ffc864);
        }
    }

    // ------------------------------------------------------------------
    // 확대 화면
    // ------------------------------------------------------------------

    private static void dimFor(Painter p, RenderSnapshot s, float darkWhenOff) {
        if (s.lightCovered) p.setDim(1, darkWhenOff); else p.setDim(0, 0);
    }

    private void drawInspect(Painter p, RenderSnapshot s) {
        boolean clean = !s.focusDust;
        dimFor(p, s, clean && !s.focusRevealed ? 0.8f : 0.5f);
        String img = "obj_" + s.focusId;
        if (p.has(img)) p.image(img, 0, 0, 800, 1280, WHITE); else p.rect(0, 0, 800, 1280, 0xff3a3226);
        if (s.focusText != null && s.focusSpot != null) {
            MapData.Spot sp = s.focusSpot;
            String key = s.focusId + "|" + s.focusText;
            Bitmap b = labels.get(key);
            if (b == null) {
                if (labels.size() > 12) labels.clear();   // 판마다 글씨가 바뀌므로 오래된 것은 버림
                b = label(s.focusText, sp.style, sp.w, sp.h);
                labels.put(key, b);
            }
            p.bitmap("hint", key.hashCode(), b, sp.x + sp.w / 2f, sp.y + sp.h / 2f, sp.w, sp.h, sp.rotateDeg, 1);
        }
        if (s.focusDust && s.dustAlpha > 0.001f && p.has(img + "_dust")) {
            int a = Math.round(s.dustAlpha * 255);
            p.image(img + "_dust", 0, 0, 800, 1280, (a << 24) | 0xffffff);
        }
        p.setDim(0, 0);
    }

    private void drawKeypad(Painter p, RenderSnapshot s, long now) {
        dimFor(p, s, 0.6f);
        if (p.has("bg_keypad")) p.image("bg_keypad", 0, 0, 800, 1280, WHITE); else p.rect(0, 0, 800, 1280, 0xff23262b);
        p.setDim(0, 0);
        if (s.smudgeMask != 0 && p.has("fx_smudge")) {
            for (int id = 1; id <= 5; id++) if ((s.smudgeMask >> id & 1) != 0)
                p.image("fx_smudge", KEY_XY[id][0] - 64, KEY_XY[id][1] - 64, 128, 128, 0xc8ffffff);
        }
        if (s.keypadEntered != null && s.keypadEntered.length > 0) {   // 방금 누른 키에 잠깐 빛
            int last = s.keypadEntered[s.keypadEntered.length - 1];
            p.ring(KEY_XY[last][0], KEY_XY[last][1], 66, 0x90ffd27a);
        }
        if (s.mode == Mode.OPENING) {
            float f = s.openingFrac;
            p.ring(400, 620, 120 + 200 * f, ((int) ((1 - f) * 200) << 24) | 0x8cff9a);
        }
    }

    private void drawRadio(Painter p, RenderSnapshot s) {
        dimFor(p, s, 0.5f);
        String img = "obj_c_guard_desk";
        if (p.has(img)) p.image(img, 0, 0, 800, 1280, WHITE); else p.rect(0, 0, 800, 1280, 0xff2c2a26);
        p.setDim(0, 0);
        MapData.Spot sp = s.focusSpot;
        if (sp == null) return;
        int bars = Math.round(s.radioSignal * 8);
        int ver = s.dialValue * 1000 + bars * 10 + Math.round(s.radioHold * 9);
        if (ver != radioVersion || radioLcd == null) {
            radioLcd = radioLabel(s.dialValue, bars, s.radioHold, sp.w, sp.h);
            radioVersion = ver;
        }
        p.bitmap("radio", ver, radioLcd, sp.x + sp.w / 2f, sp.y + sp.h / 2f, sp.w, sp.h, sp.rotateDeg, 1);
    }

    // ------------------------------------------------------------------
    // 글씨 비트맵 (contract §4.3 style)
    // ------------------------------------------------------------------

    static Bitmap label(String text, String style, int w, int h) {
        Bitmap b = Bitmap.createBitmap(Math.max(8, w), Math.max(8, h), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextAlign(Paint.Align.CENTER);
        String st = style == null ? "print" : style;
        if (st.equals("scratch")) {
            p.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
            p.setColor(0xffeee6d4);
            p.setShadowLayer(2f, 1.5f, 1.5f, 0xcc000000);
        } else if (st.equals("pencil")) {
            p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC));
            p.setColor(0xe0262626);
        } else if (st.equals("chalk")) {
            p.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            p.setColor(0xf2f4f4ee);
            p.setShadowLayer(3f, 0, 0, 0x88ffffff);
        } else if (st.equals("lcd")) {
            p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            p.setColor(0xffa6f07a);
            p.setShadowLayer(6f, 0, 0, 0x8060ff40);
        } else {
            p.setTypeface(Typeface.MONOSPACE);
            p.setColor(0xff1b1b1b);
        }
        List<String> lines = fit(p, text, w * 0.92f, h);
        Paint.FontMetrics fm = p.getFontMetrics();
        float lh = fm.descent - fm.ascent;
        float y0 = h / 2f - lh * lines.size() / 2f - fm.ascent;
        for (int i = 0; i < lines.size(); i++) c.drawText(lines.get(i), w / 2f, y0 + i * lh, p);
        return b;
    }

    /** 한 줄 또는 두 줄로 나눠 사각형에 맞는 글자 크기를 고른다. */
    private static List<String> fit(Paint p, String text, float maxW, float h) {
        List<String> one = new ArrayList<String>();
        one.add(text);
        float size = h * 0.62f;
        p.setTextSize(size);
        while (size > 12 && p.measureText(text) > maxW) { size -= 2; p.setTextSize(size); }
        if (size >= h * 0.34f || text.indexOf(' ') < 0) return one;
        // 두 줄: 가운데 가까운 공백에서 자름
        int mid = text.length() / 2, cut = -1;
        for (int d = 0; d < mid; d++) {
            if (mid + d < text.length() && text.charAt(mid + d) == ' ') { cut = mid + d; break; }
            if (text.charAt(mid - d) == ' ') { cut = mid - d; break; }
        }
        if (cut < 0) return one;
        List<String> two = new ArrayList<String>();
        two.add(text.substring(0, cut)); two.add(text.substring(cut + 1));
        size = h * 0.36f;
        p.setTextSize(size);
        while (size > 12 && Math.max(p.measureText(two.get(0)), p.measureText(two.get(1))) > maxW) { size -= 2; p.setTextSize(size); }
        return two;
    }

    /** 무전기 표시창: 주파수 (0..99 → 88.0..97.9 MHz)와 신호 막대 8칸, 수신 유지 막대. */
    static Bitmap radioLabel(int dial, int bars, float hold, int w, int h) {
        Bitmap b = Bitmap.createBitmap(Math.max(8, w), Math.max(8, h), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        p.setColor(0xffa6f07a);
        p.setShadowLayer(6f, 0, 0, 0x8060ff40);
        int f = 880 + dial;
        String txt = (f / 10) + "." + (f % 10);
        p.setTextSize(h * 0.52f);
        p.setTextAlign(Paint.Align.LEFT);
        c.drawText(txt, w * 0.06f, h * 0.58f, p);
        float bx = w * 0.62f, bw = (w * 0.34f) / 8f;
        for (int i = 0; i < 8; i++) {
            float bh = h * (0.12f + 0.05f * i);
            p.setAlpha(i < bars ? 255 : 60);
            c.drawRect(bx + i * bw + 1, h * 0.62f - bh, bx + (i + 1) * bw - 2, h * 0.62f, p);
        }
        p.setAlpha(255);
        if (hold > 0) c.drawRect(w * 0.06f, h * 0.78f, w * 0.06f + w * 0.88f * hold, h * 0.86f, p);
        return b;
    }

    static String strip(String file) {
        if (file == null) return "";
        return file.endsWith(".png") ? file.substring(0, file.length() - 4) : file;
    }
}
