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

import uos.silentdial.core.MapCamera;
import uos.silentdial.core.MapData;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;

/**
 * 맵 버전 장면 (game-schema §5.7 그리는 순서): bg_room → (예전 카메라만 fg 물체와) 캐릭터를 먼 것부터 → 어둠·손전등
 * → 순찰 경로·소음 원·아이콘 → 문 지날 때 검게. 조사·키패드·무전기 확대 화면도 여기서.
 * 게임 좌표는 방마다 MapCamera로 화면에 옮긴다 (contract §3.2). 카메라 B 방은 플레이어를 따라 방 그림을 밀고,
 * 캐릭터가 물건 뒤로 가려지는 것은 방 깊이 그림(_z)으로 GL이 화소마다 정한다.
 * GL과 Canvas가 같은 코드를 쓰도록 Painter로만 그린다.
 */
final class MapScene {
    static final int WHITE = 0xffffffff;
    /** 키패드 키 가운데 (contract §3.5), 버튼 id 순서 1 C, 2 U, 3 R, 4 D, 5 L. */
    static final float[][] KEY_XY = { null, { 400, 620 }, { 400, 470 }, { 550, 620 }, { 400, 770 }, { 250, 620 } };
    /** 예전 128칸 스프라이트의 손전등 렌즈 위치 (발 기준 화면 px, PR #28). [아래, 왼쪽, 오른쪽, 위]. lens.csv가 있으면 그것. */
    private static final float[][] THIEF_LENS = { { -18, -25 }, { -31, -65 }, { 31, -35 }, { 18, -75 } };
    private static final float[][] GUARD_LENS = { { -24, -25 }, { -30, -69 }, { 30, -29 }, { 24, -74 } };
    private static final float[][] DIR = { { 0, 1 }, { -1, 0 }, { 1, 0 }, { 0, -1 } };

    private final MapData map;
    private final Painter.Light light = new Painter.Light();
    private final Map<String, Bitmap> labels = new HashMap<String, Bitmap>();
    private Bitmap radioLcd;
    private int radioVersion = -1;
    private final List<Object[]> sorted = new ArrayList<Object[]>();
    private final float[] pt = new float[2], wd = new float[2], sd = new float[2], scroll = new float[2];
    private float red;
    /** 렌즈 자리를 모를 때 월드에서: 발 앞 0.3m, 오른손 쪽 0.15m, 높이 1.05m. 손전등은 12° 아래로. */
    private static final float LENS_FWD = 0.30f, LENS_SIDE = 0.15f, LENS_UP = 1.05f;
    private static final float TILT_COS = (float) Math.cos(Math.toRadians(12)), TILT_SIN = (float) Math.sin(Math.toRadians(12));
    /** 머리 위 아이콘 높이 (m): 물건 아이콘 가운데, 경비원 '?'·'!' 가운데. */
    private static final float ICON_UP = 1.0f, GUARD_ICON_UP = 2.75f;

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

    private void drawRoom(Painter p, RenderSnapshot s, long now) {
        MapCamera cam = map.camera(s.room);
        cam.scroll(s.px, s.py, scroll);
        float sx = Math.round(scroll[0]), sy = Math.round(scroll[1]);   // 정수로: 깊이 그림을 화소 그대로 옮기려고
        p.setDim(0, 0);
        p.beginLit(!s.lightCovered);
        String bg = strip(map.roomBg.get(s.room));
        boolean hasZ = cam.camB && p.has(bg + "_z");
        p.beginRoom(cam, sx, sy, hasZ ? bg + "_z" : null);

        // 먼 것부터 (깊이가 큰 것부터). 카메라 B 방은 fg 없이 방 그림 + 깊이 그림
        sorted.clear();
        if (!cam.camB) for (MapData.Obj o : map.in(s.room)) if (o.fg != null) sorted.add(new Object[] { -footDepth(cam, o.x + o.w / 2f, o.y + o.h), o });
        sorted.add(new Object[] { -footDepth(cam, s.px, s.py), "player" });
        if (s.guardVisible) sorted.add(new Object[] { -footDepth(cam, s.gx, s.gy), "guard" });
        Collections.sort(sorted, BY_KEY);

        layers(p, s, now, cam, bg, sx, sy, 0);
        if (p.wantsNormals()) {   // 같은 순서로 노멀 버퍼에 (그림마다 _n, 없으면 바닥 노멀)
            p.beginNormals();
            layers(p, s, now, cam, bg, sx, sy, 1);
            p.setFlat(false, 0);
        }
        if (p.wantsDepth()) {     // 깊이 버퍼: 방 깊이 그림 + 사람 (빛을 사람 몸 위치에 맞게)
            p.beginDepth();
            layers(p, s, now, cam, bg, sx, sy, 2);
            p.setFlat(false, 0);
        }

        lightFor(cam, s, sx, sy, hasZ);
        p.endLit(light);

        // 빛 위에 그리는 것들 (게임 좌표 → 화면)
        if (s.patrolSegs != null) {
            for (int i = 0; i + 3 < s.patrolSegs.length; i += 4) {
                screen(cam, s.patrolSegs[i], s.patrolSegs[i + 1], 0, sx, sy, pt);
                float x1 = pt[0], y1 = pt[1];
                screen(cam, s.patrolSegs[i + 2], s.patrolSegs[i + 3], 0, sx, sy, pt);
                dashes(p, x1, y1, pt[0], pt[1]);
            }
        }
        float k = cam.ppm / MapCamera.GAME_PX_PER_M;
        if (s.noises != null) {
            for (int i = 0; i + 3 < s.noises.length; i += 4) {
                float age = s.noises[i + 3];
                int a = (int) ((1 - age) * 170);
                screen(cam, s.noises[i], s.noises[i + 1], 0.25f, sx, sy, pt);
                p.ring(pt[0], pt[1], s.noises[i + 2] * (0.25f + 0.75f * age) * 0.5f * k, (a << 24) | 0xffe7c9);
            }
        }
        float bob = (float) Math.sin(now / 220.0) * 6;
        if (s.iconKind != null) {
            String n = "ui_icon_" + s.iconKind;
            screen(cam, s.iconX, s.iconY, ICON_UP, sx, sy, pt);
            if (p.has(n)) p.image(n, pt[0] - 32, pt[1] - 32 + bob, 64, 64, 0xf0ffffff);
        }
        if (s.guardVisible && s.guardIcon > 0) {
            String n = s.guardIcon == 2 ? "ui_icon_alert" : "ui_icon_question";
            int col = s.guardIcon == 2 ? 0xffff5a3c : 0xffffe08a;
            screen(cam, s.gx, s.gy, GUARD_ICON_UP, sx, sy, pt);
            if (p.has(n)) p.image(n, pt[0] - 32, pt[1] - 32 + bob, 64, 64, col);
        }
        if (s.fade > 0) p.rect(0, 0, 800, 1280, ((int) (s.fade * 255) << 24));
    }

    private static float footDepth(MapCamera cam, float gx, float gy) {
        return cam.depth(MapCamera.worldX(gx), MapCamera.worldY(gy), 0);
    }

    /** 게임 좌표 (gx, gy) 위 z m → 화면. */
    private static void screen(MapCamera cam, float gx, float gy, float z, float sx, float sy, float[] out) {
        cam.imageOf(gx, gy, z, out);
        out[0] -= sx; out[1] -= sy;
    }

    private static final Comparator<Object[]> BY_KEY = new Comparator<Object[]>() {
        public int compare(Object[] a, Object[] b) { return Float.compare((Float) a[0], (Float) b[0]); }
    };

    /**
     * 배경 → 먼 것부터 전경·캐릭터. pass 0 색, 1 노멀 (각 그림의 _n, 없으면 그 그림의 알파로 바닥 노멀),
     * 2 깊이 (방 _z + 사람. 예전 카메라의 fg는 "빈 곳"으로 덮어 바닥으로 보게).
     */
    private void layers(Painter p, RenderSnapshot s, long now, MapCamera cam, String bg, float sx, float sy, int pass) {
        if (pass == 0) {
            if (p.has(bg)) p.image(bg, -sx, -sy, p.width(bg), p.height(bg), WHITE); else p.rect(0, 0, 800, 1280, 0xff2a2620);
        } else {
            String img = bg + (pass == 1 ? "_n" : "_z");
            if (p.has(img) && (pass == 1 || cam.camB)) {
                p.setFlat(false, 0);
                p.image(img, -sx, -sy, p.width(img), p.height(img), WHITE);
            }
        }
        for (Object[] d : sorted) {
            if (d[1] instanceof MapData.Obj) {
                MapData.Obj o = (MapData.Obj) d[1];
                String n = strip(o.fg);
                if (!p.has(n)) continue;
                String img = n;
                if (pass == 1) img = pick(p, n, cam, false);
                else if (pass == 2) p.setFlat(true, 0xffffff);
                p.image(img, o.fgX, o.fgY, p.width(n), p.height(n), WHITE);
            } else if ("player".equals(d[1])) {
                sprite(p, cam, "spr_player", s.px, s.py, s.facing, s.moving, now, 0xff2b3a55, pass, 26, sx, sy);
            } else {
                sprite(p, cam, "spr_guard", s.gx, s.gy, s.gFacing, s.gMoving, now, 0xff6b6f75, pass, 30, sx, sy);
            }
        }
    }

    /** 노멀 패스에서 그릴 그림: _n이 있으면 그것, 없으면 원래 그림을 한 색 노멀로 (물체 = 바닥, 사람 = 카메라를 봄). */
    private static String pick(Painter p, String name, MapCamera cam, boolean upright) {
        if (p.has(name + "_n")) { p.setFlat(false, 0); return name + "_n"; }
        p.setFlat(true, upright ? CAMERA_FACING_N : cam.floorNormalRgb());
        return name;
    }

    /** 카메라를 정면으로 보는 면의 노멀 (contract §3.7: (128, 128, 255)). */
    private static final int CAMERA_FACING_N = 0x8080ff;

    /**
     * 스프라이트: 5열(서 있음 + 걷기 4) × 4줄(아래·왼쪽·오른쪽·위), 칸 = 너비/5, 기준점은 anchorY
     * (contract §3.3: 192칸 → (96,172), 예전 128칸 → (64,120)). 색 패스에서는 먼저 발밑 그림자(반폭 shadowRx)를 깐다.
     */
    private static void sprite(Painter p, MapCamera cam, String name, float gx, float gy, int facing, boolean moving, long now,
            int fallback, int pass, float shadowRx, float sx, float sy) {
        screenFoot(cam, gx, gy, sx, sy, FOOT);
        float fx = FOOT[0], fy = FOOT[1], fd = footDepth(cam, gx, gy);
        float k = cam.ppm / MapCamera.GAME_PX_PER_M;
        if (pass == 0) p.blob(fx, fy - 2, shadowRx * k, shadowRx * k * 0.38f, 0x99000000, fd);
        if (!p.has(name)) {   // 그림이 없으면 발자국 표시만
            if (pass == 0) p.rect(fx - 18, fy - 100, 36, 100, fallback);
            return;
        }
        int cw = p.width(name) / 5, ch = p.height(name) / 4;
        float ax = cw * 0.5f, ay = anchorY(ch);
        int col = moving ? 1 + (int) ((now / 110) % 4) : 0;
        String img = pass == 1 ? pick(p, name, cam, true) : name;
        p.person(img, col * cw, facing * ch, cw, ch, fx - ax, fy - ay, cw, ch, fx, fy, fd, WHITE);
    }

    /** 기준점 y: 192칸 → 172 (옆으로 걸을 때 발이 아래로 14px 나옴), 예전 128칸 → 120. */
    static float anchorY(int cell) { return cell >= 192 ? cell * 172f / 192f : cell * 0.9375f; }

    private static final float[] FOOT = new float[2];   // 렌더 스레드에서만

    private static void screenFoot(MapCamera cam, float gx, float gy, float sx, float sy, float[] out) { screen(cam, gx, gy, 0, sx, sy, out); }

    /** 손전등: 월드(GL 빛 계산)와 화면(빛줄기·렌즈 반짝임, Canvas). */
    private void lightFor(MapCamera cam, RenderSnapshot s, float sx, float sy, boolean hasZ) {
        light.cam = cam; light.scrollX = sx; light.scrollY = sy; light.roomDepth = hasZ;
        light.on = !s.lightCovered;
        MapCamera.worldDir(DIR[s.facing][0], DIR[s.facing][1], wd);
        aim(cam, "spr_player", s.px, s.py, s.facing, wd, THIEF_LENS, sx, sy, light.pLens, light.pDir);
        light.px = pt[0]; light.py = pt[1]; light.pdx = sd[0]; light.pdy = sd[1];
        light.pFootX = MapCamera.worldX(s.px); light.pFootY = MapCamera.worldY(s.py);
        screen(cam, s.px, s.py, 0, sx, sy, FOOT);
        light.bodyX = FOOT[0]; light.bodyY = FOOT[1] - 50 * cam.ppm / MapCamera.GAME_PX_PER_M;
        light.pLensVis = s.facing == 3 ? 0 : 1;   // 위(등)를 보면 렌즈가 몸에 가려짐
        light.gLensVis = s.gFacing == 3 ? 0 : 1;
        light.guard = s.guardVisible;
        if (s.guardVisible) {
            double a = Math.toRadians(s.gDirDeg);
            MapCamera.worldDir((float) Math.cos(a), (float) Math.sin(a), wd);
            aim(cam, "spr_guard", s.gx, s.gy, s.gFacing, wd, GUARD_LENS, sx, sy, light.gLens, light.gDir);
            light.gx = pt[0]; light.gy = pt[1]; light.gdx = sd[0]; light.gdy = sd[1];
            light.gFootX = MapCamera.worldX(s.gx); light.gFootY = MapCamera.worldY(s.gy);
        }
        light.red = red;
        light.fade = 0;
    }

    /**
     * 손전등 하나: 월드 렌즈 위치·방향(12° 아래)을 lensW·dirW에, 화면 렌즈 위치를 pt에, 화면 방향을 sd에.
     * 화면 렌즈 자리는 lens.csv → 예전 128칸이면 예전 표 → 월드 렌즈를 비춘 자리 순서.
     */
    private void aim(MapCamera cam, String sprite, float gx, float gy, int facing, float[] dir, float[][] oldLens, float sx, float sy,
            float[] lensW, float[] dirW) {
        float X = MapCamera.worldX(gx), Y = MapCamera.worldY(gy);
        lensW[0] = X + dir[0] * LENS_FWD + dir[1] * LENS_SIDE;   // 오른손 쪽 = (dy, −dx)
        lensW[1] = Y + dir[1] * LENS_FWD - dir[0] * LENS_SIDE;
        lensW[2] = LENS_UP;
        dirW[0] = dir[0] * TILT_COS; dirW[1] = dir[1] * TILT_COS; dirW[2] = -TILT_SIN;
        cam.screenDir(dir[0], dir[1], 0, sd);
        screen(cam, gx, gy, 0, sx, sy, FOOT);
        float[][] t = map.lens.get(sprite);
        if (t != null && t[facing] != null) {
            int cell = 192;   // contract §3.3
            pt[0] = FOOT[0] - cell * 0.5f + t[facing][0];
            pt[1] = FOOT[1] - anchorY(cell) + t[facing][1];
        } else if (!cam.camB) {
            pt[0] = FOOT[0] + oldLens[facing][0];
            pt[1] = FOOT[1] + oldLens[facing][1];
        } else {
            cam.image(lensW[0], lensW[1], lensW[2], pt);
            pt[0] -= sx; pt[1] -= sy;
        }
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
