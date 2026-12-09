package uos.silentdial.gfx;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import uos.silentdial.core.GameConfig;
import uos.silentdial.core.MapCamera;
import uos.silentdial.core.MapData;
import uos.silentdial.core.RenderSnapshot;
import uos.silentdial.core.Types;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Phase;

/**
 * 맵 버전 장면 (game-schema §5.7 그리는 순서): bg_room → (예전 카메라만 fg 물체와) 캐릭터를 먼 것부터 → 밤 빛·손전등·그림자
 * → 순찰 경로·소음 원·아이콘·먼지 → 문 지날 때 문 모양으로 열림. 조사·키패드·무전기 확대 화면과 맵 HUD도 여기서.
 * 게임 좌표는 방마다 MapCamera로 화면에 옮긴다 (contract §3.2). 카메라 B 방은 플레이어를 부드럽게 따라가며 방 그림을 민다.
 * 캐릭터는 3D 모델(Sdm, GL만)이 있으면 Actor로 움직여 색·노멀·깊이 버퍼에 그리고, 없으면 예전 스프라이트로 그린다.
 * GL과 Canvas가 같은 코드를 쓰도록 Painter로만 그린다. 여기 연출은 모두 그리기 쪽 시계로만 돈다 (규칙·시간은 엔진 그대로).
 */
final class MapScene {
    static final int WHITE = 0xffffffff, BRASS = 0xd4a85a;
    /** 키패드 키 가운데 (contract §3.5), 버튼 id 순서 1 C, 2 U, 3 R, 4 D, 5 L. */
    static final float[][] KEY_XY = { null, { 400, 620 }, { 400, 470 }, { 550, 620 }, { 400, 770 }, { 250, 620 } };
    /** 예전 128칸 스프라이트의 손전등 렌즈 위치 (발 기준 화면 px, PR #28). [아래, 왼쪽, 오른쪽, 위]. lens.csv가 있으면 그것. */
    private static final float[][] THIEF_LENS = { { -18, -25 }, { -31, -65 }, { 31, -35 }, { 18, -75 } };
    private static final float[][] GUARD_LENS = { { -24, -25 }, { -30, -69 }, { 30, -29 }, { 24, -74 } };
    private static final float[][] DIR = { { 0, 1 }, { -1, 0 }, { 1, 0 }, { 0, -1 } };
    /** 확대 화면으로 들어갈 때 방을 이만큼 더 보여 주며 다가간다 (ms), 그 뒤 검정에서 밝아짐. */
    static final int ENTER_MS = 340, REVEAL_MS = 260;

    private final MapData map;
    private final Painter.Light light = new Painter.Light();
    private final Map<String, Bitmap> labels = new HashMap<String, Bitmap>();
    private final Map<String, Bitmap> chips = new HashMap<String, Bitmap>();
    private Bitmap radioLcd;
    private int radioVersion = -1;
    private final List<Object[]> sorted = new ArrayList<Object[]>();
    private final float[] pt = new float[2], wd = new float[2], sd = new float[2], scroll = new float[2];
    private float red;
    /** 렌즈 자리를 모를 때 월드에서: 발 앞 0.3m, 오른손 쪽 0.15m, 높이 1.05m. 손전등은 12° 아래로. */
    private static final float LENS_FWD = 0.30f, LENS_SIDE = 0.15f, LENS_UP = 1.05f;
    private static final float TILT_COS = (float) Math.cos(Math.toRadians(12)), TILT_SIN = (float) Math.sin(Math.toRadians(12));
    /** 머리 위 아이콘 높이 (m): 물건 안내 칩, 경비원 '?'·'!' 가운데. */
    private static final float ICON_UP = 1.55f, GUARD_ICON_UP = 2.35f;

    // 그리기 쪽 상태 (렌더 스레드만)
    private final Actor player = new Actor(false);
    /** guard = 스냅샷의 대표 경비원 (손전등·시야를 빛 셰이더가 그림). guard2 = 같은 방에 둘 다 있을 때의 나머지 (HARD, 몸과 표시만). */
    private Actor guard = new Actor(true), guard2 = new Actor(true);
    private int lastGuardIdx;
    private boolean guard2First;
    private RenderSnapshot lastSnap;
    private String camRoom;
    private float camX, camY, camVx, camVy, zoom = 1, lightK = 1, darkK, seenK, coneK, coneR = 0.75f, coneG = 0.85f, coneB = 1f;
    private float viewCx = 400, viewCy = 640, viewOffX, viewOffY, hiK;
    private Mode mode;                 // 지난 프레임의 mode
    private Mode fromMode;
    private long modeAt = -100000, iconAt = -100000, caughtAt = -100000, shakeAt = -100000, hintAt = -100000, dustAt = -100000;
    private int lastIcon;
    private Phase lastPhase;
    private Types.Outcome lastOutcome;
    private float focusX = 400, focusY = 640;   // 다가갈 곳 (G버퍼 좌표)
    private String lastIconObj, hiObj;
    private boolean lastRevealed, lastDustClear;
    private String lastFocus;
    private final float[] motes = new float[64 * 4], sparks = new float[48 * 4];
    private final Hud hud = new Hud();
    // 프레임마다 문자열을 새로 만들지 않게: 방·물건이 바뀔 때만 다시 만든다
    private String bgRoom, bgName = "", bgN, bgZ, bgA;
    private boolean guardFirst;
    private Bitmap chipBmp;
    private int chipVer;
    private String chipVerb, inspImg, inspDust, hintKeyText, hintKeyId;
    private Bitmap hintBmp;
    private int hintVer;

    MapScene(MapData map) { this.map = map; }

    /** 이 스냅샷을 맵 장면으로 그려야 하는지 (금고 화면·메뉴가 아니면). 확대 화면으로 들어가는 동안은 방을 조금 더 그린다. */
    boolean handles(RenderSnapshot s, long now) {
        if (!s.map || s.room == null) return false;
        switch (s.phase) {
            case READY: case PLAYING: case ESCAPE: case PAUSED: case RESULT: break;
            case ENDING: if (s.endLeadMs > 0) break; return false;   // 성공 엔딩의 리드인: 출구 장면이 검게 닫히는 동안 (Stage.drawFront)
            default: return false;
        }
        if (entering(s, now)) return true;
        if (s.mode == Mode.SAFE) return false;
        if (s.mode == Mode.OPENING) return s.lockIndex == 1;   // 키패드 문 열림은 키패드 화면
        return true;
    }

    /** 맵에서 확대 화면(조사·금고·키패드·무전기)으로 막 들어간 참인지: 방을 다가가며 보여 주는 동안. */
    private boolean entering(RenderSnapshot s, long now) {
        Mode from = s.mode != mode ? mode : fromMode;
        long at = s.mode != mode ? now : modeAt;
        return (s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE) && from == Mode.MAP && s.mode != Mode.MAP && s.mode != Mode.OPENING
                && now - at < ENTER_MS;
    }

    void draw(Painter p, RenderSnapshot s, long now, float dt) {
        track(s, now);
        prefetchNear(p, s);
        float k = 1 - (float) Math.exp(-dt * 6);
        red += ((s.escape ? 1f : 0f) - red) * k;
        if (s.phase == Phase.RESULT && s.outcome == Types.Outcome.CLEAR && p.has("ui_letter_bg")) {
            p.setDim(0, 0);
            p.image("ui_letter_bg", 0, 0, 800, 1280, WHITE);
            return;
        }
        if (entering(s, now)) { drawRoom(p, s, now, dt); return; }
        switch (s.mode) {
            case INSPECT: drawInspect(p, s, now); break;
            case KEYPAD: case OPENING: drawKeypad(p, s, now); break;
            case RADIO: drawRadio(p, s, now); break;
            default: drawRoom(p, s, now, dt); break;
        }
    }

    private String prefetched;

    /**
     * 가까운 물건(조사 아이콘이 뜬 것)의 확대 그림을 미리 불러오기 시작한다. 배경 스레드가 디코드하므로
     * 물건에 다가가는 동안 올라가 있고, 처음 조사할 때 렌더 스레드가 0.3~0.6초 멈추지 않는다.
     */
    private void prefetchNear(Painter p, RenderSnapshot s) {
        String id = s.iconObj;
        if (id == null || id.equals(prefetched) || s.iconKind == null) return;
        prefetched = id;
        if (s.iconKind.equals("inspect")) { p.prefetch("obj_" + id); p.prefetch("obj_" + id + "_dust"); }
        else if (s.iconKind.equals("keypad")) p.prefetch("bg_keypad");
        else if (s.iconKind.equals("safe") && !"safe_main".equals(id)) { p.prefetch("safe_small_bg"); p.prefetch("safe_small_open"); }   // 메인 금고는 3D (시작할 때 올림)
    }

    /** 화면(mode·phase)이 바뀐 때를 잰다. 맵 장면이 아닌 프레임(금고 화면)에서도 drawOver가 부른다. */
    private void track(RenderSnapshot s, long now) {
        if (s.mode != mode) { fromMode = mode; mode = s.mode; modeAt = now; }
        if (s.phase != lastPhase || s.outcome != lastOutcome) {
            if (s.phase == Phase.RESULT && s.outcome == Types.Outcome.CAUGHT && lastPhase != Phase.RESULT) caughtAt = now;
            lastPhase = s.phase; lastOutcome = s.outcome;
        }
    }

    // ------------------------------------------------------------------
    // 방
    // ------------------------------------------------------------------

    private void drawRoom(Painter p, RenderSnapshot s, long now, float dt) {
        MapCamera cam = map.camera(s.room);
        player.model = p.model("player"); guard.model = p.model("guard"); guard2.model = guard.model;
        boolean enter = entering(s, now), caught = s.phase == Phase.RESULT && s.outcome == Types.Outcome.CAUGHT;
        actors(s, now, s.phase == Phase.PAUSED ? 0 : dt, enter, caught);
        camera(cam, s, now, dt, enter, caught);
        float sx = (float) Math.floor(camX), sy = (float) Math.floor(camY);   // 정수로: 깊이 그림을 화소 그대로 옮기려고. 나머지는 빛 패스에서 밀기
        p.setDim(0, 0);
        p.beginLit(!s.lightCovered);
        if (!s.room.equals(bgRoom)) {
            bgRoom = s.room; bgName = strip(map.roomBg.get(s.room));
            bgN = bgName + "_n"; bgZ = bgName + "_z"; bgA = bgName + "_a";
        }
        String bg = bgName;
        boolean hasZ = cam.camB && p.has(bgZ);
        p.beginRoom(cam, sx, sy, hasZ ? bgZ : null);

        // 먼 것부터 (깊이가 큰 것부터). 카메라 B 방은 fg 없이 방 그림 + 깊이 그림 → 사람 둘의 순서만 (객체를 만들지 않음)
        sorted.clear();
        guardFirst = s.guardVisible && footDepth(cam, guard.gx, guard.gy) > footDepth(cam, player.gx, player.gy);
        guard2First = s.guard2Visible && footDepth(cam, guard2.gx, guard2.gy) > footDepth(cam, player.gx, player.gy);
        if (!cam.camB) {
            if (s.guard2Visible) sorted.add(new Object[] { -footDepth(cam, guard2.gx, guard2.gy), "guard2" });
            for (MapData.Obj o : map.in(s.room)) if (o.fg != null) sorted.add(new Object[] { -footDepth(cam, o.x + o.w / 2f, o.y + o.h), o });
            sorted.add(new Object[] { -footDepth(cam, player.gx, player.gy), "player" });
            if (s.guardVisible) sorted.add(new Object[] { -footDepth(cam, guard.gx, guard.gy), "guard" });
            Collections.sort(sorted, BY_KEY);
        }

        layers(p, s, now, cam, bg, sx, sy, 0);
        if (p.wantsNormals()) {   // 같은 순서로 노멀 버퍼에 (그림마다 _n, 없으면 바닥 노멀)
            p.beginNormals();
            layers(p, s, now, cam, bg, sx, sy, 1);
            p.setFlat(false, 0);
        }
        if (p.wantsDepth()) {     // 깊이 버퍼: 방 깊이 그림 + 사람 (빛·그림자를 사람 몸 위치에 맞게)
            p.beginDepth();
            layers(p, s, now, cam, bg, sx, sy, 2);
            p.setFlat(false, 0);
        }

        lightFor(cam, s, sx, sy, hasZ, now, dt, bg);
        p.endLit(light);

        // 빛 위에 그리는 것들 (게임 좌표 → 화면)
        if (s.patrolSegs != null) {
            for (int i = 0; i + 3 < s.patrolSegs.length; i += 4) {
                view(cam, s.patrolSegs[i], s.patrolSegs[i + 1], 0, sx, sy, pt);
                float x1 = pt[0], y1 = pt[1];
                view(cam, s.patrolSegs[i + 2], s.patrolSegs[i + 3], 0, sx, sy, pt);
                dashes(p, x1, y1, pt[0], pt[1]);
            }
        }
        float k = cam.ppm / MapCamera.GAME_PX_PER_M * zoom;
        if (s.noises != null) {
            for (int i = 0; i + 3 < s.noises.length; i += 4) {
                float age = s.noises[i + 3];
                int a = (int) ((1 - age) * 170);
                view(cam, s.noises[i], s.noises[i + 1], 0.25f, sx, sy, pt);
                p.ring(pt[0], pt[1], s.noises[i + 2] * (0.25f + 0.75f * age) * 0.5f * k, (a << 24) | 0xffe7c9);
            }
        }
        dust(p, cam, sx, sy, now);
        prompt(p, s, cam, sx, sy, now);
        tutorMark(p, s, cam, sx, sy, now);
        guardMarks(p, s, cam, sx, sy, now);
        guard2Marks(p, s, cam, sx, sy, now);
        if (s.fade > 0) doorWipe(p, s.fade, cam, sx, sy);
        if (enter) {   // 다가가며 어두워짐 → 확대 화면이 검정에서 밝아짐 (drawOver)
            float f = Math.min(1f, (now - modeAt) / (float) ENTER_MS);
            p.rect(0, 0, 800, 1280, ((int) (f * f * 255) << 24));
        }
    }

    /** 캐릭터 위치·방향·동작 갱신 (새 스냅샷이 올 때만 표본을 넣고, 매 프레임 보간). */
    private void actors(RenderSnapshot s, long now, float dt, boolean interacting, boolean caught) {
        if (s != lastSnap) {
            lastSnap = s;
            player.sample(s.tMs, s.room, s.px, s.py);
            if (s.guardIdx != lastGuardIdx) {   // 대표 경비원이 바뀜 (한 명이 방을 나감 등): 캐릭터를 맞바꿔 움직임이 이어지게
                lastGuardIdx = s.guardIdx;
                Actor t = guard; guard = guard2; guard2 = t;
            }
            if (s.guardVisible) guard.sample(s.tMs, s.room, s.gx, s.gy); else guard.reset();
            if (s.guard2Visible) guard2.sample(s.tMs, s.room, s.g2x, s.g2y); else guard2.reset();
        }
        if (s.guard2Visible) {
            double a2 = Math.toRadians(s.g2DirDeg);
            MapCamera.worldDir((float) Math.cos(a2), (float) Math.sin(a2), wd);
            guard2.step(now, dt, Actor.yawOf(wd[0], wd[1]), 0.07f);
            guard2.animateGuard(now, dt, s.g2Moving, s.guard2Icon);
        }
        MapCamera.worldDir(DIR[s.facing][0], DIR[s.facing][1], wd);
        player.step(now, dt, Actor.yawOf(wd[0], wd[1]), 0.045f);
        player.animatePlayer(dt, s.moving, interacting, caught);
        if (s.guardVisible) {
            double a = Math.toRadians(s.gDirDeg);
            MapCamera.worldDir((float) Math.cos(a), (float) Math.sin(a), wd);
            guard.step(now, dt, Actor.yawOf(wd[0], wd[1]), 0.07f);
            guard.animateGuard(now, dt, s.gMoving, s.guardIcon);
        }
        if (s.guardIcon != lastIcon) {
            if (s.guardIcon > lastIcon) { iconAt = now; if (s.guardIcon == 2) shakeAt = now; }
            lastIcon = s.guardIcon;
        }
    }

    /**
     * 카메라: 플레이어 발 위 0.9m에서 보는 쪽으로 조금 앞을 목표로, 임계 감쇠 스프링으로 따라간다 (방 끝에서 멈춤).
     * 확대 화면으로 들어갈 때·잡힐 때 조금 다가가고, 경비원이 '!'가 되는 순간 살짝 흔들린다.
     */
    private void camera(MapCamera cam, RenderSnapshot s, long now, float dt, boolean enter, boolean caught) {
        float tx = 0, ty = 0;
        if (cam.camB) {
            cam.imageOf(player.gx, player.gy, MapCamera.FOLLOW_UP_M, pt);
            MapCamera.worldDir(DIR[s.facing][0], DIR[s.facing][1], wd);
            cam.screenDir(wd[0], wd[1], 0, sd);
            tx = clampView(pt[0] + sd[0] * 46 - MapCamera.VIEW_W / 2, cam.width - MapCamera.VIEW_W);
            ty = clampView(pt[1] + sd[1] * 46 - MapCamera.VIEW_H / 2, cam.height - MapCamera.VIEW_H);
        }
        if (!s.room.equals(camRoom) || !cam.camB) { camRoom = s.room; camX = tx; camY = ty; camVx = camVy = 0; }
        else {
            float w = 6.5f, h = Math.min(dt, 0.05f);
            camVx += (w * w * (tx - camX) - 2 * w * camVx) * h; camX += camVx * h;
            camVy += (w * w * (ty - camY) - 2 * w * camVy) * h; camY += camVy * h;
            camX = clampView(camX, cam.width - MapCamera.VIEW_W); camY = clampView(camY, cam.height - MapCamera.VIEW_H);
        }
        float zt = enter ? 1.16f : caught ? 1.12f : 1f;
        zoom += (zt - zoom) * (1 - (float) Math.exp(-dt * (enter ? 9 : 5)));
        // 다가갈 곳: 들어가는 중이면 그 물건, 아니면 플레이어 가슴께
        cam.imageOf(player.gx, player.gy, 0.9f, pt);
        float fx = pt[0] - (float) Math.floor(camX), fy = pt[1] - (float) Math.floor(camY);
        if (enter) { fx = (fx + focusX) / 2; fy = (fy + focusY) / 2; }
        viewCx += (fx - viewCx) * (zoom < 1.002f ? 1 : 1 - (float) Math.exp(-dt * 10));
        viewCy += (fy - viewCy) * (zoom < 1.002f ? 1 : 1 - (float) Math.exp(-dt * 10));
        float sh = Math.max(0, 1 - (now - shakeAt) / 280f);
        sh = sh * sh * 5;
        viewOffX = -(camX - (float) Math.floor(camX)) + sh * (float) Math.sin(now * 0.09);
        viewOffY = -(camY - (float) Math.floor(camY)) + sh * (float) Math.cos(now * 0.13);
    }

    private static float clampView(float v, float max) { return max <= 0 ? max / 2 : Math.max(0, Math.min(max, v)); }

    private static float footDepth(MapCamera cam, float gx, float gy) {
        return cam.depth(MapCamera.worldX(gx), MapCamera.worldY(gy), 0);
    }

    /** 게임 좌표 (gx, gy) 위 z m → G버퍼 좌표 (빛 패스 전, 확대·밀기 없음). */
    private static void screen(MapCamera cam, float gx, float gy, float z, float sx, float sy, float[] out) {
        cam.imageOf(gx, gy, z, out);
        out[0] -= sx; out[1] -= sy;
    }

    /** 게임 좌표 → 보이는 화면 좌표 (확대·화소 아래 밀기·흔들림까지). 빛 위에 그리는 표시용. */
    private void view(MapCamera cam, float gx, float gy, float z, float sx, float sy, float[] out) {
        screen(cam, gx, gy, z, sx, sy, out);
        toView(out);
    }

    private void toView(float[] p) {
        p[0] = viewCx + (p[0] - viewCx) * zoom + viewOffX;
        p[1] = viewCy + (p[1] - viewCy) * zoom + viewOffY;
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
            String img = pass == 1 ? bgN : bgZ;
            if (p.has(img) && (pass == 1 || cam.camB)) {
                p.setFlat(false, 0);
                p.image(img, -sx, -sy, p.width(img), p.height(img), WHITE);
            }
        }
        if (cam.camB) {
            if (guard2First) person2(p, s, now, cam, pass, sx, sy);
            if (guardFirst) person(p, s, now, cam, true, pass, sx, sy);
            person(p, s, now, cam, false, pass, sx, sy);
            if (s.guardVisible && !guardFirst) person(p, s, now, cam, true, pass, sx, sy);
            if (s.guard2Visible && !guard2First) person2(p, s, now, cam, pass, sx, sy);
            return;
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
            } else if ("guard2".equals(d[1])) person2(p, s, now, cam, pass, sx, sy);
            else person(p, s, now, cam, !"player".equals(d[1]), pass, sx, sy);
        }
    }

    /** 같은 방의 둘째 경비원 (HARD): 몸만 그린다. 손전등 빛·시야는 빛 셰이더가 대표 경비원 것만 그림 (guard2Marks가 시야 테두리를 대신). */
    private void person2(Painter p, RenderSnapshot s, long now, MapCamera cam, int pass, float sx, float sy) {
        if (guard2.model != null) p.drawModel(guard2);
        else sprite(p, cam, "spr_guard", guard2.gx, guard2.gy, s.g2Facing, s.g2Moving, now, 0xff6b6f75, pass, 30, sx, sy);
    }

    private void person(Painter p, RenderSnapshot s, long now, MapCamera cam, boolean isGuard, int pass, float sx, float sy) {
        if (!isGuard) {
            if (player.model != null) p.drawModel(player);
            else sprite(p, cam, "spr_player", player.gx, player.gy, s.facing, s.moving, now, 0xff2b3a55, pass, 26, sx, sy);
        } else {
            if (guard.model != null) p.drawModel(guard);
            else sprite(p, cam, "spr_guard", guard.gx, guard.gy, s.gFacing, s.gMoving, now, 0xff6b6f75, pass, 30, sx, sy);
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
     * 스프라이트 (3D 모델이 없을 때): 5열(서 있음 + 걷기 4) × 4줄(아래·왼쪽·오른쪽·위), 칸 = 너비/5, 기준점은 anchorY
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

    /** 손전등·밤 빛·시야·화면 변환: 월드(GL 빛 계산)와 화면(빛줄기·렌즈 번짐, Canvas). */
    private void lightFor(MapCamera cam, RenderSnapshot s, float sx, float sy, boolean hasZ, long now, float dt, String bg) {
        Painter.Light l = light;
        l.cam = cam; l.scrollX = sx; l.scrollY = sy; l.roomDepth = hasZ;
        l.on = !s.lightCovered;
        lightK += ((l.on ? 1 : 0) - lightK) * (1 - (float) Math.exp(-dt * 14));
        // 꺼진 정도: 일정한 빠르기로 0↔1 (GFX_DARK_FADE_MS), 양 끝은 부드럽게
        float dstep = dt * 1000f / Math.max(1, GameConfig.GFX_DARK_FADE_MS);
        darkK = l.on ? Math.max(0f, darkK - dstep) : Math.min(1f, darkK + dstep);
        l.dark = darkK * darkK * (3 - 2 * darkK);
        l.ambient = bgA; l.ambientGain = 1f;
        l.zoom = zoom; l.viewCx = viewCx; l.viewCy = viewCy; l.viewOffX = viewOffX; l.viewOffY = viewOffY;
        l.time = (now % 600000) / 1000f;
        l.pModel = player.model != null; l.gModel = guard.model != null;
        l.pFootX = player.wx; l.pFootY = player.wy;
        if (l.pModel) {
            modelLight(cam, player, sx, sy, l.pLens, l.pDir);
            l.px = pt[0]; l.py = pt[1]; l.pdx = sd[0]; l.pdy = sd[1];
            l.pLensD = cam.depth(l.pLens[0], l.pLens[1], l.pLens[2]);
            l.pLensVis = lensVis(cam, l.pDir);
        } else {
            MapCamera.worldDir(DIR[s.facing][0], DIR[s.facing][1], wd);
            aim(cam, "spr_player", player.gx, player.gy, s.facing, wd, THIEF_LENS, sx, sy, l.pLens, l.pDir);
            l.px = pt[0]; l.py = pt[1]; l.pdx = sd[0]; l.pdy = sd[1];
            l.pLensD = -100;   // 스프라이트는 깊이 판정 없이
            l.pLensVis = s.facing == 3 ? 0 : 1;   // 위(등)를 보면 렌즈가 몸에 가려짐
        }
        // 빛줄기 가운데가 바닥에 닿는 곳 (최대 4.2m)
        float t = Math.min(4.2f, l.pLens[2] / Math.max(0.05f, -l.pDir[2]));
        for (int i = 0; i < 3; i++) l.pHit[i] = l.pLens[i] + l.pDir[i] * t;
        screen(cam, player.gx, player.gy, 0, sx, sy, FOOT);
        l.bodyX = FOOT[0]; l.bodyY = FOOT[1] - 50 * cam.ppm / MapCamera.GAME_PX_PER_M;
        l.guard = s.guardVisible;
        if (s.guardVisible) {
            l.gFootX = guard.wx; l.gFootY = guard.wy;
            if (l.gModel) {
                modelLight(cam, guard, sx, sy, l.gLens, l.gDir);
                l.gLensD = cam.depth(l.gLens[0], l.gLens[1], l.gLens[2]);
                l.gLensVis = lensVis(cam, l.gDir);
            } else {
                double a = Math.toRadians(s.gDirDeg);
                MapCamera.worldDir((float) Math.cos(a), (float) Math.sin(a), wd);
                aim(cam, "spr_guard", guard.gx, guard.gy, s.gFacing, wd, GUARD_LENS, sx, sy, l.gLens, l.gDir);
                l.gLensD = -100;
                l.gLensVis = s.gFacing == 3 ? 0 : 1;
            }
            l.gx = pt[0]; l.gy = pt[1]; l.gdx = sd[0]; l.gdy = sd[1];
            // 시야 (규칙과 같은 게임 좌표, GameConfig.GUARD_VIEW_*): 보는 방향은 부드럽게 돌린 몸 방향에서
            float fxw = (float) Math.sin(guard.yaw), fyw = -(float) Math.cos(guard.yaw);
            float gdx = fxw * MapCamera.GAME_PX_PER_M, gdy = -fyw * MapCamera.GAME_Y_PER_M, gl = (float) Math.sqrt(gdx * gdx + gdy * gdy);
            l.gGameX = guard.gx; l.gGameY = guard.gy; l.gFwdX = gdx / gl; l.gFwdY = gdy / gl;
            l.coneCos = (float) Math.cos(Math.toRadians(GameConfig.GUARD_VIEW_ANGLE / 2f)); l.coneRange = GameConfig.GUARD_VIEW_DIST;
        }
        // 시야 색: 평소 옅은 푸른빛 → '?' 노랑 → '!' 빨강
        float tr = s.guardIcon == 2 ? 1f : s.guardIcon == 1 ? 1f : 0.70f, tg = s.guardIcon == 2 ? 0.25f : s.guardIcon == 1 ? 0.80f : 0.84f,
                tb = s.guardIcon == 2 ? 0.18f : s.guardIcon == 1 ? 0.30f : 1f;
        float ck = 1 - (float) Math.exp(-dt * 8);
        coneR += (tr - coneR) * ck; coneG += (tg - coneG) * ck; coneB += (tb - coneB) * ck;
        coneK += ((s.guardVisible ? (s.guardIcon == 0 ? 0.55f : 1f) : 0f) - coneK) * ck;
        l.coneRgb = (int) (coneR * 255) << 16 | (int) (coneG * 255) << 8 | (int) (coneB * 255);
        l.cone = coneK;
        seenK += ((s.seen && s.phase != Phase.RESULT ? 1f : 0f) - seenK) * (1 - (float) Math.exp(-dt * 7));
        l.seen = seenK * (0.55f + 0.25f * (float) Math.sin(now / 150.0));
        float cf = Math.max(0, 1 - (now - caughtAt) / 520f);
        l.flash = cf * cf * 0.9f;
        l.red = red;
        l.fade = 0;
        // 가까운 물건 강조: 발자국을 기억해 두고 세기만 부드럽게 (멀어지면 그 자리에서 사라짐)
        MapData.Obj o = s.iconKind != null && s.mode == Mode.MAP && !s.iconKind.equals("exit") ? map.get(s.iconObj) : null;
        if (o != null) { l.hiX = o.x + o.w / 2f; l.hiY = o.y + o.h / 2f; l.hiW = o.w / 2f; l.hiH = o.h / 2f; }
        hiK += ((o != null ? 1f : 0f) - hiK) * (1 - (float) Math.exp(-dt * 9));
        l.hiK = hiK * (0.72f + 0.28f * (float) Math.sin(now / 380.0));
    }

    /** 모델의 lens 소켓 → 월드 렌즈·방향 (Actor가 섞어 둔 값), 화면 자리를 pt에, 화면 방향을 sd에. */
    private void modelLight(MapCamera cam, Actor a, float sx, float sy, float[] lensW, float[] dirW) {
        System.arraycopy(a.lens, 0, lensW, 0, 3);
        System.arraycopy(a.dir, 0, dirW, 0, 3);
        cam.image(lensW[0], lensW[1], lensW[2], pt);
        pt[0] -= sx; pt[1] -= sy;
        cam.screenDir(dirW[0], dirW[1], dirW[2], sd);
    }

    /** 렌즈 유리가 카메라 쪽에서 보이는 정도: 빛이 카메라에서 멀어지는 쪽이면 손전등 뒤통수만 보임. */
    private static float lensVis(MapCamera cam, float[] dir) {
        float d = dir[0] * cam.f[0] + dir[1] * cam.f[1] + dir[2] * cam.f[2];
        return Math.max(0, Math.min(1, 1 - 2.5f * (d - 0.1f)));
    }

    /**
     * 손전등 하나 (스프라이트일 때): 월드 렌즈 위치·방향(12° 아래)을 lensW·dirW에, 화면 렌즈 위치를 pt에, 화면 방향을 sd에.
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
    // 방 위의 표시: 먼지, 물건 안내, 경비원 표시, 문
    // ------------------------------------------------------------------

    /** 빛줄기 속에 떠다니는 먼지 (최대 44개, 드로우콜 1번). 위치는 시간으로 정해서 상태 없음. */
    private void dust(Painter p, MapCamera cam, float sx, float sy, long now) {
        if (lightK < 0.05f) return;
        Painter.Light l = light;
        float[] L = l.pLens, D = l.pDir;
        // 빛 방향에 수직인 두 축 (옆, 위)
        float hx = -D[1], hy = D[0], hl = (float) Math.sqrt(hx * hx + hy * hy);
        if (hl < 1e-3f) return;
        hx /= hl; hy /= hl;
        float ux = -D[2] * hy * -1, uy = D[2] * hx * -1, uz = D[0] * hy - D[1] * hx;   // D × side
        double t = now / 1000.0;
        int n = 0;
        for (int i = 0; i < 44; i++) {
            double h1 = hash(i * 3 + 1), h2 = hash(i * 3 + 2), h3 = hash(i * 3 + 3);
            float along = 0.45f + (float) ((h1 * 3.4 + t * (0.05 + 0.08 * h2)) % 3.4);
            float spread = along * 0.32f;
            float a = (float) (h3 * 6.283 + t * (0.15 + 0.25 * h1)), rr = (float) Math.sqrt(h2) * spread;
            float ox = (float) Math.cos(a) * rr, oz = (float) Math.sin(a) * rr + 0.04f * (float) Math.sin(t * (0.6 + h3) + i);
            float X = L[0] + D[0] * along + hx * ox + ux * oz, Y = L[1] + D[1] * along + hy * ox + uy * oz, Z = L[2] + D[2] * along + uz * oz;
            if (Z < 0.05f) continue;
            cam.image(X, Y, Z, pt);
            pt[0] -= sx; pt[1] -= sy;
            toView(pt);
            float tw = 0.5f + 0.5f * (float) Math.sin(t * (1.1 + h2 * 1.7) + i * 2.3);
            float al = lightK * (0.10f + 0.30f * tw) * Math.min(1f, (along - 0.45f) * 3f) * Math.min(1f, (3.85f - along) * 1.2f);
            motes[n * 4] = pt[0]; motes[n * 4 + 1] = pt[1]; motes[n * 4 + 2] = (1.6f + 2.2f * (float) h2) * zoom; motes[n * 4 + 3] = al;
            n++;
        }
        p.blobs(motes, n, 0xffe2b0, true);
    }

    /**
     * 가까운 물건 안내: 물건 발자국에 따뜻한 빛 고리가 숨 쉬듯 (빛 셰이더는 깊이를 알아서 물건 표면을 따라 그린다 → Light.hi*),
     * 그 위에 "● INSPECT  WORKBENCH" 칩. 칩 글자는 물건마다 한 번만 비트맵으로 만든다.
     */
    private void prompt(Painter p, RenderSnapshot s, MapCamera cam, float sx, float sy, long now) {
        if (s.iconKind == null || s.mode != Mode.MAP) { lastIconObj = null; return; }
        boolean newObj = !s.iconObj.equals(lastIconObj);
        if (newObj) { lastIconObj = s.iconObj; hintAt = now; }
        screen(cam, s.iconX, s.iconY, 0.6f, sx, sy, pt);
        focusX = pt[0]; focusY = pt[1];
        float in = Math.min(1f, (now - hintAt) / 220f);
        float e = 1 - (1 - in) * (1 - in) * (1 - in);
        MapData.Obj o = map.get(s.iconObj);
        float up = o != null && o.h <= 30 ? 2.0f : ICON_UP;   // 벽에 걸린 것은 더 위에
        view(cam, s.iconX, s.iconY, up, sx, sy, pt);
        float top = s.presentation ? 300 : 150;   // 위쪽 HUD 띠(발표 모드는 보드 미러까지) 아래
        float cx = Math.max(150, Math.min(650, pt[0])), cy = Math.max(top, pt[1]);
        String verb = s.iconKind.equals("safe") ? "CRACK" : s.iconKind.equals("keypad") ? "ENTER CODE" : s.iconKind.equals("exit") ? "EXIT"
                : "c_guard_desk".equals(s.iconObj) && GameConfig.RADIO_ENABLED ? "LISTEN" : "INSPECT";
        String name = s.iconKind.equals("exit") ? "" : s.iconName != null ? s.iconName : "";
        if (chipBmp == null || newObj || !verb.equals(chipVerb)) {   // 물건이 바뀔 때만 (프레임마다 문자열을 잇지 않음)
            String key = verb + "|" + name;
            chipBmp = chips.get(key);
            if (chipBmp == null) {
                if (chips.size() > 16) chips.clear();
                chipBmp = chip(verb, name, !s.iconKind.equals("exit"));
                chips.put(key, chipBmp);
            }
            chipVerb = verb; chipVer = key.hashCode();
        }
        Bitmap b = chipBmp;
        // 칩이 플레이어 몸을 가리면 머리 위로 올림 (벽에 붙은 물건 앞에 섰을 때)
        view(cam, player.gx, player.gy, 2.15f, sx, sy, wd);
        float headX = wd[0], headY = wd[1];
        view(cam, player.gx, player.gy, 0, sx, sy, wd);
        if (Math.abs(cx - headX) < b.getWidth() / 2f + 30 && cy + 25 > headY && cy - 25 < wd[1]) cy = Math.max(top, headY - 34);
        cy += (1 - e) * 14 + (float) Math.sin(now / 420.0) * 3;
        // 물건에서 칩까지 가는 선과 작은 점
        view(cam, s.iconX, s.iconY, up - 0.45f, sx, sy, sd);
        int a = (int) (e * 200);
        p.line(sd[0], sd[1], cx, cy + b.getHeight() / 2f - 4, 1.5f, (a << 24) | BRASS);
        p.glow(sd[0], sd[1], 7, 7, ((int) (e * 255) << 24) | 0xffd890, true);
        p.bitmap("chip", chipVer, b, cx, cy, b.getWidth(), b.getHeight(), 0, e);
    }

    /** 안내 칩 비트맵: [●] 동사  이름. 어두운 알약 모양 + 가는 금색 테두리 (Overlay의 알림과 같은 모양). */
    private static Bitmap chip(String verb, String name, boolean cap) {
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        tp.setTypeface(Fonts.condSemi != null ? Fonts.condSemi : Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setTextSize(25);
        float vw = Overlay.tracked(tp, verb, 3), nw = name.isEmpty() ? 0 : Overlay.tracked(tp, name, 3) + 18;
        float capW = cap ? 40 : 0;
        int w = (int) Math.ceil(26 + capW + vw + nw + 26), h = 50;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF r = new RectF(1.5f, 1.5f, w - 1.5f, h - 1.5f);
        f.setColor(0xe00d0e11);
        c.drawRoundRect(r, 24, 24, f);
        f.setStyle(Paint.Style.STROKE); f.setStrokeWidth(1.5f); f.setColor(0xb0d4a85a);
        c.drawRoundRect(r, 24, 24, f);
        float x = 24;
        if (cap) {   // 가운데 버튼 모양
            f.setColor(0xccd9d3c6);
            c.drawRoundRect(new RectF(x, 11, x + 28, 39), 7, 7, f);
            f.setStyle(Paint.Style.FILL); f.setColor(0xffffe0a0);
            c.drawCircle(x + 14, 25, 5, f);
            x += capW;
        }
        tp.setColor(0xffd4a85a);
        Overlay.drawTracked(c, tp, verb, x, 34, 3);
        if (!name.isEmpty()) { tp.setColor(0xffeae4d6); Overlay.drawTracked(c, tp, name, x + vw + 18, 34, 3); }
        return b;
    }

    /** 경비원 머리 위 '?'·'!' (뜰 때 튀어 오르며 커졌다 제자리로), 화면 밖이면 가장자리에 방향 표시. */
    private void guardMarks(Painter p, RenderSnapshot s, MapCamera cam, float sx, float sy, long now) {
        if (!s.guardVisible) return;
        view(cam, guard.gx, guard.gy, GUARD_ICON_UP, sx, sy, pt);
        float gx = pt[0], gy = pt[1];
        int col = s.guardIcon == 2 ? 0xff5a3c : s.guardIcon == 1 ? 0xffe08a : 0xbcd4ff;
        if (s.guardIcon > 0) {
            String n = s.guardIcon == 2 ? "ui_icon_alert" : "ui_icon_question";
            float u = Math.min(1f, (now - iconAt) / 340f);
            float sc = u < 1 ? 1 + 0.9f * (float) (Math.exp(-u * 4.5) * Math.cos(u * 9.0)) : 1;   // 튀어 오름
            float lift = (1 - u) * (1 - u) * -18, bob = (float) Math.sin(now / 220.0) * 4;
            float sz = 64 * sc;
            if (u < 1) p.ring(gx, gy + bob, 30 + 70 * u, ((int) ((1 - u) * 190) << 24) | col);
            p.glow(gx, gy + bob + lift, 46, 46, 0x50000000, false);
            if (p.has(n)) p.image(n, gx - sz / 2, gy - sz / 2 + bob + lift, sz, sz, 0xff000000 | col);
        }
        // 화면 밖: 가장자리에 화살표
        view(cam, guard.gx, guard.gy, 1.0f, sx, sy, pt);
        float bx = pt[0], by = pt[1];
        if (bx < 10 || bx > 790 || by < 10 || by > 1270) {
            float cx = Math.max(34, Math.min(766, bx)), cy = Math.max(96, Math.min(1230, by));
            float dx = bx - cx, dy = by - cy, dl = (float) Math.sqrt(dx * dx + dy * dy);
            if (dl < 1) return;
            dx /= dl; dy /= dl;
            float pulse = s.guardIcon > 0 ? 0.75f + 0.25f * (float) Math.sin(now / 110.0) : 0.6f;
            int a = (int) (pulse * 255);
            p.glow(cx, cy, 40, 40, ((int) (pulse * 110) << 24) | col, true);
            // 갈매기 모양 (끝이 경비원 쪽)
            float tx = cx + dx * 12, ty = cy + dy * 12, nx = -dy, ny = dx;
            p.line(tx, ty, tx - dx * 16 + nx * 12, ty - dy * 16 + ny * 12, 4, (a << 24) | col);
            p.line(tx, ty, tx - dx * 16 - nx * 12, ty - dy * 16 - ny * 12, 4, (a << 24) | col);
        }
    }

    /**
     * 둘째 경비원 표시 (HARD, 같은 방에 둘 다 있을 때): 시야 원뿔의 테두리 선(규칙과 같은 게임 좌표)과 머리 위 '?'·'!'.
     * 빛 셰이더는 경비원 한 명의 손전등·시야만 그리므로, 둘째는 선으로 알려 준다.
     */
    private void guard2Marks(Painter p, RenderSnapshot s, MapCamera cam, float sx, float sy, long now) {
        if (!s.guard2Visible) return;
        int col = s.guard2Icon == 2 ? 0xff5a3c : s.guard2Icon == 1 ? 0xffe08a : 0xbcd4ff;
        int a = (s.guard2Icon > 0 ? 0xb0 : 0x70) << 24;
        float half = GameConfig.GUARD_VIEW_ANGLE / 2f, range = GameConfig.GUARD_VIEW_DIST;
        view(cam, guard2.gx, guard2.gy, 0.05f, sx, sy, pt);
        float ox = pt[0], oy = pt[1], lx = 0, ly = 0;
        for (int i = 0; i <= 4; i++) {   // 양 끝 선 + 호를 선분 4개로
            double ang = Math.toRadians(s.g2DirDeg - half + i * half / 2);
            view(cam, guard2.gx + (float) Math.cos(ang) * range, guard2.gy + (float) Math.sin(ang) * range, 0.05f, sx, sy, pt);
            if (i == 0 || i == 4) p.line(ox, oy, pt[0], pt[1], 2.5f, a | col);
            if (i > 0) p.line(lx, ly, pt[0], pt[1], 2.5f, a | col);
            lx = pt[0]; ly = pt[1];
        }
        if (s.guard2Icon > 0) {
            view(cam, guard2.gx, guard2.gy, GUARD_ICON_UP, sx, sy, pt);
            String n = s.guard2Icon == 2 ? "ui_icon_alert" : "ui_icon_question";
            float bob = (float) Math.sin(now / 220.0) * 4;
            p.glow(pt[0], pt[1] + bob, 46, 46, 0x50000000, false);
            if (p.has(n)) p.image(n, pt[0] - 32, pt[1] - 32 + bob, 64, 64, 0xff000000 | col);
        }
    }

    /**
     * 데모 안내의 목적지 (RenderSnapshot.tutTarget): 바닥에 금색 고리가 퍼지고 그 위에 아래를 가리키는 갈매기 표시가 까딱인다.
     * 화면 밖이면 가장자리에 방향 표시. 가까이 가서 그 물건의 안내 칩이 뜨면 겹치지 않게 그리지 않는다.
     */
    private void tutorMark(Painter p, RenderSnapshot s, MapCamera cam, float sx, float sy, long now) {
        if (!s.tutTarget || s.mode != Mode.MAP) return;
        if (s.iconObj != null && s.iconObj.equals(s.tutObj)) return;
        view(cam, s.tutX, s.tutY, 0.05f, sx, sy, pt);
        float fx = pt[0], fy = pt[1];
        float u = (now % 1200) / 1200f;
        if (fx < 20 || fx > 780 || fy < 150 || fy > 1260) {   // 화면 밖: 가장자리 화살표 (경비원 것과 같은 모양, 금색)
            float cx = Math.max(40, Math.min(760, fx)), cy = Math.max(176, Math.min(1040, fy));
            float dx = fx - cx, dy = fy - cy, dl = (float) Math.sqrt(dx * dx + dy * dy);
            if (dl < 1) return;
            dx /= dl; dy /= dl;
            float push = 8 * (float) Math.sin(now / 160.0);
            float tx = cx + dx * (14 + push), ty = cy + dy * (14 + push), nx = -dy, ny = dx;
            p.glow(cx, cy, 44, 44, 0x70000000 | BRASS, true);
            p.line(tx, ty, tx - dx * 20 + nx * 15, ty - dy * 20 + ny * 15, 5, 0xff000000 | BRASS);
            p.line(tx, ty, tx - dx * 20 - nx * 15, ty - dy * 20 - ny * 15, 5, 0xff000000 | BRASS);
            return;
        }
        p.ring(fx, fy, 16 + 44 * u, ((int) ((1 - u) * 220) << 24) | BRASS);
        p.glow(fx, fy, 30, 18, 0x60000000 | BRASS, true);
        view(cam, s.tutX, s.tutY, 1.9f, sx, sy, pt);
        float ax = pt[0], ay = Math.max(170, pt[1]) + 8 * (float) Math.sin(now / 180.0);
        p.line(ax, ay + 16, ax - 16, ay - 4, 5, 0xff000000 | BRASS);
        p.line(ax, ay + 16, ax + 16, ay - 4, 5, 0xff000000 | BRASS);
    }

    /** 문을 지날 때: 플레이어 자리에서 문 모양(세로로 긴 사각형)이 열리며 새 방이 보인다. f = 1 → 0. */
    private void doorWipe(Painter p, float f, MapCamera cam, float sx, float sy) {
        view(cam, player.gx, player.gy, 0.9f, sx, sy, pt);
        float e = 1 - f; e = e * e * (3 - 2 * e);
        float hw = 30 + 520 * e, hh = 70 + 1250 * e;
        float l = Math.max(0, pt[0] - hw), r = Math.min(800, pt[0] + hw), t = Math.max(0, pt[1] - hh), b = Math.min(1280, pt[1] + hh);
        int blk = 0xff000000;
        if (t > 0) p.rect(0, 0, 800, t, blk);
        if (b < 1280) p.rect(0, b, 800, 1280 - b, blk);
        if (l > 0) p.rect(0, t, l, b - t, blk);
        if (r < 800) p.rect(r, t, 800 - r, b - t, blk);
        p.rect(l, t, r - l, b - t, ((int) (f * f * 200) << 24));
        // 문틀에 걸린 빛
        int a = (int) (f * 150);
        p.rect(l - 3, t, 3, b - t, (a << 24) | BRASS);
        p.rect(r, t, 3, b - t, (a << 24) | BRASS);
    }

    private static double hash(int n) { double v = Math.sin(n * 12.9898) * 43758.5453; return v - Math.floor(v); }

    // ------------------------------------------------------------------
    // 장면 위에 그리는 것 (맵이 아닌 화면에서도): 확대 화면 밝아지기, HUD
    // ------------------------------------------------------------------

    /** 글자 층 바로 아래: 확대 화면이 검정에서 밝아지기, 맵 HUD. mapView = 이번 프레임에 draw()를 불렀는지. */
    void drawOver(Painter p, RenderSnapshot s, long now, float dt, boolean mapView) {
        if (!mapView) track(s, now);
        if (!s.map || s.room == null) return;
        boolean play = s.phase == Phase.PLAYING || s.phase == Phase.ESCAPE;
        p.setDim(0, 0);
        if (play && fromMode != null && now - modeAt < ENTER_MS + REVEAL_MS) {
            float a = 0;
            if (fromMode == Mode.MAP && mode != Mode.MAP && mode != Mode.OPENING) {
                long t = now - modeAt - ENTER_MS;
                if (t >= 0) a = 1 - t / (float) REVEAL_MS;
            } else if (mode == Mode.MAP && fromMode != Mode.MAP) {
                a = 1 - (now - modeAt) / (float) REVEAL_MS;
                if (now - modeAt < 40) zoom = 1.10f;   // 물러나며 돌아옴
            }
            if (a > 0) p.rect(0, 0, 800, 1280, ((int) (a * a * 255) << 24));
        }
        hud.draw(p, s, now, dt, lightK);
    }

    // ------------------------------------------------------------------
    // 확대 화면
    // ------------------------------------------------------------------

    private static void dimFor(Painter p, RenderSnapshot s, float darkWhenOff) {
        if (s.lightCovered) p.setDim(1, darkWhenOff); else p.setDim(0, 0);
    }

    /** 확대 화면이 살아 보이게: 아주 느린 줌 (숨 쉬듯 1.5%), 손전등 빛이 살짝 흔들림. 그림 사각형을 out[x, y, w, h]에. */
    private static void breathe(long now, float[] out) {
        double t = now / 1000.0;
        float z = 1.012f + 0.010f * (float) Math.sin(t * 2 * Math.PI / 9);
        float w = 800 * z, h = 1280 * z;
        out[0] = (800 - w) / 2 + 2.5f * (float) Math.sin(t * 0.7); out[1] = (1280 - h) / 2 + 2.5f * (float) Math.cos(t * 0.53);
        out[2] = w; out[3] = h;
    }

    private final float[] box = new float[4];

    private void drawInspect(Painter p, RenderSnapshot s, long now) {
        boolean clean = !s.focusDust;
        dimFor(p, s, clean && !s.focusRevealed ? 0.8f : 0.5f);
        if (!s.focusId.equals(lastFocus)) { inspImg = "obj_" + s.focusId; inspDust = inspImg + "_dust"; hintKeyText = null; }
        String img = inspImg;
        if (!s.focusId.equals(lastFocus)) { lastFocus = s.focusId; lastRevealed = s.focusRevealed; lastDustClear = s.dustAlpha < 0.99f; hintAt = lastRevealed ? -100000 : hintAt; dustAt = -100000; }
        if (s.focusRevealed && !lastRevealed) { hintAt = now; if (s.focusDust) dustAt = now; }
        lastRevealed = s.focusRevealed;
        if (p.has(img)) p.image(img, 0, 0, 800, 1280, WHITE); else p.rect(0, 0, 800, 1280, 0xff3a3226);
        float rv = Math.min(1f, (now - hintAt - (s.focusDust ? 350 : 0)) / 900f);   // 힌트가 드러나는 정도 (먼지는 조금 걷힌 뒤부터)
        if (s.focusText != null && s.focusSpot != null) {
            MapData.Spot sp = s.focusSpot;
            if (hintBmp == null || !s.focusText.equals(hintKeyText) || !s.focusId.equals(hintKeyId)) {
                String key = s.focusId + "|" + s.focusText;
                hintBmp = labels.get(key);
                if (hintBmp == null) {
                    if (labels.size() > 12) labels.clear();   // 판마다 글씨가 바뀌므로 오래된 것은 버림
                    hintBmp = label(s.focusText, sp.style, sp.w, sp.h);
                    labels.put(key, hintBmp);
                }
                hintKeyText = s.focusText; hintKeyId = s.focusId; hintVer = key.hashCode();
            }
            Bitmap b = hintBmp;
            float e = Math.max(0, rv); e = e * e * (3 - 2 * e);
            p.bitmap("hint", hintVer, b, sp.x + sp.w / 2f, sp.y + sp.h / 2f, sp.w * (1.06f - 0.06f * e), sp.h * (1.06f - 0.06f * e), sp.rotateDeg, e);
            if (rv > 0 && rv < 1 && !s.lightCovered) {   // 글씨 위를 빛이 한 번 훑고 지나감
                float gx = sp.x - 40 + (sp.w + 80) * rv, ga = (float) Math.sin(rv * Math.PI);
                p.glow(gx, sp.y + sp.h / 2f, 70, sp.h * 0.9f + 30, ((int) (ga * 120) << 24) | 0xfff0c8, true);
                p.glow(gx, sp.y + sp.h / 2f, 16, 16, ((int) (ga * 230) << 24) | 0xffffff, true);
            }
        }
        if (s.focusDust && s.dustAlpha > 0.001f && p.has(inspDust)) {
            int a = Math.round(s.dustAlpha * 255);
            p.image(inspDust, 0, 0, 800, 1280, (a << 24) | 0xffffff);
        }
        p.setDim(0, 0);
        // 입김에 먼지가 날아감: 글씨 자리에서 위·옆으로 흩어지는 알갱이 (1.3초)
        long dm = now - dustAt;
        if (s.focusDust && dm >= 0 && dm < 1300 && s.focusSpot != null) {
            MapData.Spot sp = s.focusSpot;
            float u = dm / 1300f;
            int n = 0;
            for (int i = 0; i < 44; i++) {
                float h1 = (float) hash(i * 5 + 11), h2 = (float) hash(i * 5 + 12), h3 = (float) hash(i * 5 + 13), h4 = (float) hash(i * 5 + 14);
                float delay = h4 * 0.25f, v = Math.max(0, (u - delay) / (1 - delay));
                if (v <= 0) continue;
                float ang = -1.57f + (h1 - 0.5f) * 2.6f, dist = (90 + 330 * h2) * (1 - (1 - v) * (1 - v));
                float x = sp.x + sp.w * h3 + (float) Math.cos(ang) * dist + 30 * (float) Math.sin(v * 5 + i);
                float y = sp.y + sp.h * h1 + (float) Math.sin(ang) * dist * 0.8f - 40 * v;
                sparks[n * 4] = x; sparks[n * 4 + 1] = y; sparks[n * 4 + 2] = 2 + 6 * h2 * (0.6f + v); sparks[n * 4 + 3] = (1 - v) * 0.85f * (s.lightCovered ? 0.35f : 1);
                n++;
            }
            float puff = (1 - u) * (1 - u) * (s.lightCovered ? 0.10f : 0.26f);   // 뿌옇게 피어올랐다 가라앉는 먼지구름
            p.glow(sp.x + sp.w / 2f, sp.y + sp.h / 2f - 60 * u, sp.w * (0.6f + 0.7f * u), sp.h * (0.9f + 1.2f * u), ((int) (puff * 255) << 24) | 0xcfc6b6, false);
            p.blobs(sparks, n, 0xe6dccb, false);
        }
    }

    private void drawKeypad(Painter p, RenderSnapshot s, long now) {
        dimFor(p, s, 0.6f);
        if (p.has("bg_keypad")) p.image("bg_keypad", 0, 0, 800, 1280, WHITE); else p.rect(0, 0, 800, 1280, 0xff23262b);
        p.setDim(0, 0);
        if (s.smudgeMask != 0 && p.has("fx_smudge")) {
            for (int id = 1; id <= 5; id++) if ((s.smudgeMask >> id & 1) != 0)
                p.image("fx_smudge", KEY_XY[id][0] - 64, KEY_XY[id][1] - 64, 128, 128, 0xc8ffffff);
        }
        int n = s.keypadEntered == null ? 0 : s.keypadEntered.length;
        if (n != keyCount) { if (n > keyCount) keyAt = now; else if (keyCount >= GameConfig.KEYPAD_LEN && s.mode != Mode.OPENING) wrongAt = now; keyCount = n; }
        if (n > 0) {   // 방금 누른 키: 눌린 빛이 번졌다 가라앉음
            int last = s.keypadEntered[n - 1];
            float u = Math.min(1f, (now - keyAt) / 260f);
            p.ring(KEY_XY[last][0], KEY_XY[last][1], 60 + 14 * u, ((int) ((1 - 0.6f * u) * 170) << 24) | 0xffd27a);
            if (u < 1) p.glow(KEY_XY[last][0], KEY_XY[last][1], 80, 80, ((int) ((1 - u) * 150) << 24) | 0xffd890, true);
        }
        long wm = now - wrongAt;
        if (wm >= 0 && wm < 420) {   // 틀림: 붉게 번쩍
            float u = wm / 420f;
            p.rect(0, 0, 800, 1280, ((int) ((1 - u) * (1 - u) * 110) << 24) | 0xc02010);
        }
        if (s.mode == Mode.OPENING) {
            float f = s.openingFrac;
            p.ring(400, 620, 120 + 200 * f, ((int) ((1 - f) * 200) << 24) | 0x8cff9a);
            p.glow(400, 620, 260 + 300 * f, 260 + 300 * f, ((int) ((1 - f) * 90) << 24) | 0x8cff9a, true);
        }
    }

    private int keyCount;
    private long keyAt = -100000, wrongAt = -100000;

    private void drawRadio(Painter p, RenderSnapshot s, long now) {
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
        // 표시창 불빛: 신호가 셀수록 밝게 깜빡임
        float gl = 0.25f + 0.55f * s.radioSignal * (0.8f + 0.2f * (float) Math.sin(now / 60.0));
        p.glow(sp.x + sp.w / 2f, sp.y + sp.h / 2f, sp.w * 0.9f, sp.h * 1.3f, ((int) (gl * 90) << 24) | 0x80ff60, true);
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
        int mid = text.length() / 2, cut = -1, end = -1;
        // 넓은 빈칸(2칸 이상)으로 묶음을 나눈 글("1 ↑   2 →   3 ●")은 묶음 사이에서만 자름 (번호와 화살표가 다른 줄로 갈리지 않게)
        for (int i = text.indexOf("  "); i >= 0; ) {
            int j = i;
            while (j < text.length() && text.charAt(j) == ' ') j++;
            if (cut < 0 || Math.abs((i + j) / 2 - mid) <= Math.abs((cut + end) / 2 - mid)) { cut = i; end = j; }
            i = text.indexOf("  ", j);
        }
        if (cut < 0) {
            for (int d = 0; d < mid; d++) {
                if (mid + d < text.length() && text.charAt(mid + d) == ' ') { cut = mid + d; break; }
                if (text.charAt(mid - d) == ' ') { cut = mid - d; break; }
            }
            end = cut + 1;
        }
        if (cut < 0) return one;
        List<String> two = new ArrayList<String>();
        two.add(text.substring(0, cut)); two.add(text.substring(end));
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
