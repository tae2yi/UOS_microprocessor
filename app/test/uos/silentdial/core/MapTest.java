package uos.silentdial.core;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import uos.silentdial.core.Types.Difficulty;
import uos.silentdial.core.Types.HintKind;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;
import uos.silentdial.core.Types.SafeStage;

import static uos.silentdial.core.CoreTest.check;
import static uos.silentdial.core.CoreTest.eq;
import static uos.silentdial.core.Types.*;

/** 맵 버전 규칙 테스트. 실제 좌표표 (../art/map, ../art/inspect)를 읽는다. CoreTest가 부른다. */
final class MapTest {
    private MapTest() {}

    static MapData load() throws Exception {
        return MapData.parse(read("../art/map/rooms.csv"), read("../art/map/objects.csv"), read("../art/inspect/inspect.csv"));
    }

    private static String read(String p) throws Exception { return new String(Files.readAllBytes(Paths.get(p)), StandardCharsets.UTF_8); }

    /** 맵 판 시험 장치. 수정 드라이버(누름·뗌)로 버튼을 누른다. */
    static final class MapRig implements OutputCmd.Sink {
        final List<OutputCmd> sent = new ArrayList<OutputCmd>();
        final GameEngine eng;
        final MapData map;
        long t = 1000;

        MapRig(long seed) throws Exception { map = load(); eng = new GameEngine(this, null, seed, null, map); }

        public void send(OutputCmd c) { sent.add(c); }
        RenderSnapshot s() { return eng.snapshot(); }
        List<String> trace;      // 있으면 틱마다 상태 한 줄 (데모가 늘 같은지 비교)
        List<Integer> steps;     // 있으면 데모 안내 단계가 바뀔 때마다
        Set<String> texts;       // 있으면 데모 안내 글 전부 (정답이 새지 않는지 검사)
        void tick() {
            t += GameConfig.ENGINE_TICK_MS; eng.handle(GameEvent.tick(t));
            RenderSnapshot s = s();
            if (texts != null && s.tutorial != null) texts.add(s.tutorial);
            if (steps != null && s.tutStep > 0 && (steps.isEmpty() || steps.get(steps.size() - 1) != s.tutStep)) steps.add(s.tutStep);
            if (trace != null) {
                MapGuard g = eng.mapGuardForTest();
                trace.add(s.phase + " " + s.mode + " " + s.room + " " + s.px + "," + s.py + " g=" + g.room + " " + g.x + "," + g.y + " " + g.dirDeg + " " + g.state
                        + " sus=" + s.suspicion + " t=" + s.timeLeftMs + " e=" + s.escapeLeftMs + " step=" + s.tutStep + " dial=" + s.dialValue
                        + " led=" + s.guardLevel + " icon=" + s.guardIcon + " score=" + s.score + " " + s.tutorial);
            }
        }
        void ticks(long ms) { for (long k = 0; k < ms; k += GameConfig.ENGINE_TICK_MS) tick(); }
        boolean stock;           // true: 기존 버튼 드라이버처럼 눌림만 보냄 (뗌 없음)
        void down(int id) { eng.handle(GameEvent.button(t, id, true, !stock)); }
        void up(int id) { if (!stock) eng.handle(GameEvent.button(t, id, false, true)); }
        /** 시간을 보내지 않고 다이얼만 (드릴 강도를 틱 사이에 바꿀 때). */
        void dialNow(int v) { eng.handle(GameEvent.dial(t, v, 5f)); }
        void press(int id) { down(id); t += 80; up(id); }
        void hold(int id, long ms) { down(id); ticks(ms); up(id); }
        void dial(int v, float speed) { t += 200; eng.handle(GameEvent.dial(t, v, speed)); }
        void cover(boolean c) { eng.handle(GameEvent.light(t, c, c ? 500 : 3400)); }
        void breath() { eng.handle(GameEvent.breath(t, 70, 50)); }
        boolean sound(Types.Sound snd) { for (OutputCmd c : sent) if (c.type == OutputCmd.Type.SOUND && c.sound == snd) return true; return false; }

        void startMap(Difficulty d) {
            tick();
            eq(Phase.TITLE, s().phase, "title");
            eq(4, s().titleMenu.length, "map title: SINGLE PLAY, MULTI PLAY, HOW TO PLAY, RECORDS");
            press(BTN_CENTER);   // SINGLE PLAY = 맵 버전
            eq(Phase.DIFFICULTY, s().phase, "single play menu");
            check(s().map, "map flag");
            while (!GameEngine.levelName(d).equals(GameEngine.singleMenu(true)[s().menuIndex])) press(BTN_DOWN);
            press(BTN_CENTER);
            eq(Phase.INTRO, s().phase, "intro");
            press(BTN_DOWN);     // 인트로 건너뛰기
            ticks(GameConfig.READY_MS + 100);
            eq(Phase.PLAYING, s().phase, "playing");
            eq(Mode.MAP, s().mode, "map mode");
        }

        /** 경비원을 멀리(창고 구석) 두고 순찰을 잠시 멈춘 것처럼: 매번 다시 놓는다. */
        /**
         * 경비원을 치워 둠: 키패드 문이 닫혀 있으면 나올 수 없는 금고 방 구석에 (켜진 손전등은 같은 방이면 멀리서도 알아채므로, §5.3.2).
         * 플레이어가 금고 방이면 창고 구석에.
         */
        void parkGuard() {
            for (int i = 0; i < eng.guardCountForTest(); i++) {   // HARD는 2명
                if ("vault".equals(eng.roomForTest())) eng.mapGuardForTest(i).placeForTest("storage", 700, 1150, 0);
                else eng.mapGuardForTest(i).placeForTest("vault", 700, 1150, 0);
            }
        }
        void place(String room, float x, float y) { eng.placeForTest(room, x, y); }

        /** 경비원을 치워 둔 채로 시간을 보냄 (park = false면 그대로 둠: 데모의 대본 경비원). */
        void quiet(long ms, boolean park) { for (long k = 0; k < ms; k += GameConfig.ENGINE_TICK_MS) { if (park) parkGuard(); tick(); } }
        void quiet(long ms) { quiet(ms, true); }

        // ---- 메인 금고 4단계 (DRILL → BLOW → PICK → DIAL) ----
        /** 드릴 강도(다이얼)를 지금 적정 구간의 가운데로 (HARD는 구간이 움직이므로 틱마다 부른다). 시간은 안 감. */
        void aimDrill() {
            RenderSnapshot s = s();
            int v = Math.round((s.drillZoneLo + s.drillZoneHi) / 2 * GameConfig.DIAL_MAX);
            if (v != s.dialValue) eng.handle(GameEvent.dial(t, v, 5f));
        }
        /** 드릴 강도를 매 틱 지금 구간에 맞춰 둔 채 ms 동안 (band: −1 아래, 0 가운데, +1 위). 경비원은 치움. */
        void holdBand(int band, long ms) {
            for (long k = 0; k < ms; k += GameConfig.ENGINE_TICK_MS) {
                RenderSnapshot s = s();
                float p = band < 0 ? s.drillZoneLo - 0.08f : band > 0 ? s.drillZoneHi + 0.08f : (s.drillZoneLo + s.drillZoneHi) / 2;
                int v = Math.max(0, Math.min(GameConfig.DIAL_MAX, Math.round(p * GameConfig.DIAL_MAX)));
                if (v != s.dialValue) eng.handle(GameEvent.dial(t, v, 5f));
                parkGuard(); tick();
            }
        }
        int count(OutputCmd.Type type) { int n = 0; for (OutputCmd c : sent) if (c.type == type) n++; return n; }
        OutputCmd last(OutputCmd.Type type) { OutputCmd l = null; for (OutputCmd c : sent) if (c.type == type) l = c; return l; }

        /** DRILL: 구간에 맞춰 CENTER를 누른 채 관통까지 (놓지는 않음). 걸린 ms. */
        long drillUntilThrough(boolean park) {
            long t0 = t;
            aimDrill();
            if (!s().drillOn) down(BTN_CENTER);
            for (int i = 0; i < 2000 && !s().drillThrough && s().phase == Phase.PLAYING; i++) {
                if (!s().drillOn && !s().drillLocked) down(BTN_CENTER);   // 과열 잠금이 풀리면 다시 누름 (쉬어 가며 뚫기)
                aimDrill(); if (park) parkGuard(); tick();
            }
            check(s().drillThrough, "drilled through");
            return t - t0;
        }

        /** DRILL → BLOW → PICK → DIAL을 제대로 해서 지나간다 (관통하면 바로 놓고, 입김, 철사는 정답 각도). */
        void crackStages(boolean park) {
            check(s().mainSafe && s().mode == Mode.SAFE, "at the main safe");
            if (s().safeStage == SafeStage.DRILL) {
                drillUntilThrough(park);
                up(BTN_CENTER);
                eq(SafeStage.BLOW, s().safeStage, "released in time: blow stage");
            }
            if (s().safeStage == SafeStage.BLOW) {
                breath();
                quiet(GameConfig.BLOW_CLEAR_MS + 100, park);
                eq(SafeStage.PICK, s().safeStage, "chips cleared: pick stage");
            }
            if (s().safeStage == SafeStage.PICK) {
                int[] a = eng.pickAnglesForTest();
                for (int i = s().wireIndex; i < a.length; i++) {
                    dial(a[i], 5);
                    if (park) parkGuard();
                    press(BTN_CENTER);
                    eq(i + 1, s().wireIndex, "wire " + (i + 1) + " set");
                    quiet(GameConfig.PICK_ATTEMPT_MS, park);
                }
                check(s().relockOpen, "relocker open");
                quiet(GameConfig.PICK_DONE_MS + 100, park);
            }
            eq(SafeStage.DIAL, s().safeStage, "dial stage");
        }
        void crackStages() { crackStages(true); }

        /** 메인 금고를 끝까지: 4단계 → 숫자 → OPENING. */
        void openMainSafe() {
            crackStages();
            for (int v : eng.lockForTest(2).code) { parkGuard(); dial(v, 5); press(BTN_CENTER); }
            eq(Mode.OPENING, s().mode, "main safe opening");
        }

        /** 엔딩 컷을 DOWN으로 건너뛰어 결과 화면으로. */
        void skipEnding() {
            eq(Phase.ENDING, s().phase, "ending cut before the result");
            ticks(EndingScript.leadInMs(s().outcome) + GameConfig.ENDING_INPUT_GUARD_MS + 50);   // 성공은 리드인 뒤부터 셈
            press(BTN_DOWN);
            eq(Phase.RESULT, s().phase, "result after the ending");
        }

        /** 타이틀 → DEMO: 난이도 화면 없이 인트로(건너뜀) → READY → PLAYING. */
        void startDemo() {
            tick();
            eq(Phase.TITLE, s().phase, "title");
            press(BTN_CENTER);   // SINGLE PLAY
            while (!"DEMO".equals(GameEngine.singleMenu(true)[s().menuIndex])) press(BTN_UP);
            press(BTN_CENTER);
            eq(Phase.INTRO, s().phase, "demo plays the intro");
            check(s().demo && s().map, "demo flags");
            eq(Difficulty.EASY, s().difficulty, "demo is EASY");
            press(BTN_DOWN);     // 인트로 건너뛰기
            eq(Phase.READY, s().phase, "ready after the intro");
            ticks(GameConfig.READY_MS + 100);
            eq(Phase.PLAYING, s().phase, "playing");
        }

        /** 누르고 있는 걷기로 (tx, ty) 근처까지: 가로 먼저, 그다음 세로. 방이 바뀌거나 판이 끝나면 멈춤. */
        void walkTo(float tx, float ty) {
            String room0 = eng.roomForTest();
            for (int axis = 0; axis < 2; axis++) {
                for (int n = 0; n < 400; n++) {
                    float[] p = eng.playerForTest();
                    float d = axis == 0 ? tx - p[0] : ty - p[1];
                    if (Math.abs(d) < 8 || !room0.equals(eng.roomForTest()) || (s().phase != Phase.PLAYING && s().phase != Phase.ESCAPE)) break;
                    int id = axis == 0 ? (d > 0 ? BTN_RIGHT : BTN_LEFT) : (d > 0 ? BTN_DOWN : BTN_UP);
                    down(id); tick(); up(id);
                }
            }
        }
    }

    // ------------------------------------------------------------------

    static void mapData() throws Exception {
        MapData m = load();
        eq(4, m.rooms.size(), "4 rooms");
        List<MapData.Obj> p = m.patrol();
        eq(6, p.size(), "6 patrol points");
        for (int i = 0; i < p.size(); i++) eq(i + 1, p.get(i).order, "patrol order");
        check(m.doorPath("corridor", "vault", false) == null, "vault closed without keypad");
        eq(2, m.hops("corridor", "vault", true), "corridor→storage→vault");
        eq("c_to_work", m.nextDoor("corridor", "workroom", false).id, "door to workroom");
        float d = m.roomDistance("corridor", 100, 680, "workroom", 700, 680);
        check(d > 0 && d < 200, "rooms next to each other are close through the door: " + d);
        eq(8, m.spots.size(), "inspect spots");
        check(Math.abs(m.spots.get("workbench").rotateDeg + 4) < 0.01, "rotate parsed");
    }

    static void navGrid() throws Exception {
        MapData m = load();
        for (String room : m.rooms) {
            NavGrid g = new NavGrid(m.in(room), false);
            for (MapData.Obj o : m.in(room)) if (o.kind.equals("spawn") || o.kind.equals("patrol")) check(g.free(o.x, o.y), "point free: " + o.id);
        }
        NavGrid c = new NavGrid(m.in("corridor"), false);
        List<float[]> path = c.path(400, 1150, 90, 330 + 110);   // 출구 앞 → 경비원 책상 앞
        check(path != null && !path.isEmpty(), "path found");
        float x = 400, y = 1150;
        for (float[] q : path) { check(c.segmentFree(x, y, q[0], q[1]), "segment free"); x = q[0]; y = q[1]; }
        NavGrid st = new NavGrid(m.in("storage"), false);
        check(!st.free(400, 255), "keypad door blocks when closed");
        check(new NavGrid(m.in("storage"), true).free(400, 255), "keypad door open");
    }

    static void guardPatrol() throws Exception {
        MapData m = load();
        MapGuard g = new MapGuard(m);
        g.reset();
        MapGuard.View v = new MapGuard.View();
        v.room = "vault"; v.x = 400; v.y = 700; v.lightOn = false;
        Set<String> rooms = new HashSet<String>();
        long t = 0;
        for (int i = 0; i < 20 * 150; i++) {   // 150초
            t += 50;
            g.tick(t, 0.05f, v);
            rooms.add(g.room);
            check(new NavGrid(m.in(g.room), false).free(g.x, g.y) || nearDoor(m, g), "guard inside wall at " + g.room + " " + g.x + "," + g.y);
        }
        check(rooms.contains("corridor") && rooms.contains("workroom") && rooms.contains("storage"), "visits 3 rooms: " + rooms);
        check(!rooms.contains("vault"), "never enters the locked vault");
    }

    /** 켜진 손전등은 몸보다 멀리서 알아챔 (§5.3.2, 12/05 결정 A): 렌즈, 빛이 닿은 바닥, 자기를 비추는 빛. 1초 보여야 알아챔. */
    static void guardNoticesLight() throws Exception {
        MapData m = load();
        MapGuard g = new MapGuard(m);
        g.reset();
        MapGuard.View v = new MapGuard.View();
        // 1) 렌즈: 정면 590px (원뿔 380px 밖) — 시작 자리와 같음
        v.room = "corridor"; v.x = 400; v.y = 1150; v.lightOn = true; v.facing = 3;
        g.placeForTest("corridor", 400, 560, 90);
        g.tick(1000, 0, v);
        check(!g.seeing() && !g.lightSeen(), "not yet (needs LIGHT_NOTICE_MS)");
        g.placeForTest("corridor", 400, 560, 90);
        g.tick(1000 + GameConfig.LIGHT_NOTICE_MS - 100, 0, v);
        check(!g.lightSeen(), "still not at 0.9 s");
        g.placeForTest("corridor", 400, 560, 90);
        g.tick(1000 + GameConfig.LIGHT_NOTICE_MS, 0, v);
        check(g.lightSeen() && !g.seeing(), "notices the lens from 590px");
        eq(1, g.icon(), "'?' for a light");
        eq(MapGuard.State.INVESTIGATE, g.state, "comes to look");
        v.lightOn = false;
        g.placeForTest("corridor", 400, 560, 90);
        g.tick(3000, 0, v);
        check(!g.lightSeen(), "light off → not noticed");
        // 2) 빛이 닿은 바닥: 플레이어는 경비원 등 뒤쪽 옆, 아래를 비춤 → 빛이 경비원 정면 바닥에
        MapGuard g2 = new MapGuard(m); g2.reset();
        v.lightOn = true; v.x = 450; v.y = 300; v.facing = 0;
        g2.placeForTest("corridor", 300, 400, 90);
        g2.tick(5000, 0, v);
        g2.placeForTest("corridor", 300, 400, 90);
        g2.tick(5000 + GameConfig.LIGHT_NOTICE_MS, 0, v);
        check(g2.lightSeen() && !g2.seeing(), "notices the lit floor in front");
        // 3) 경비원 등을 비춤 (몸은 시야 밖)
        MapGuard g3 = new MapGuard(m); g3.reset();
        v.x = 300; v.y = 1000; v.facing = 3;
        g3.placeForTest("corridor", 300, 700, 0);
        g3.tick(9000, 0, v);
        g3.placeForTest("corridor", 300, 700, 0);
        g3.tick(9000 + GameConfig.LIGHT_NOTICE_MS, 0, v);
        check(g3.lightSeen(), "notices a light shone on him from behind");
        // 4) 등 뒤에서 반대쪽을 비춤 → 모름
        MapGuard g4 = new MapGuard(m); g4.reset();
        v.x = 400; v.y = 900; v.facing = 0;
        g4.placeForTest("corridor", 400, 560, 270);
        g4.tick(12000, 0, v);
        g4.placeForTest("corridor", 400, 560, 270);
        g4.tick(12000 + 3 * GameConfig.LIGHT_NOTICE_MS, 0, v);
        check(!g4.lightSeen() && !g4.seeing(), "light pointing away behind the guard is not noticed");
    }

    /** 빛만 들키면 의심도가 LIGHT_GAIN/초로 오름 (몸이 보이면 SEEN_GAIN). */
    static void lightNoticeSuspicion() throws Exception {
        MapRig r = new MapRig(3);
        r.startMap(Difficulty.EASY);
        r.place("corridor", 400, 1150);
        r.eng.mapGuardForTest().placeForTest("corridor", 400, 560, 90);
        r.eng.mapGuardForTest().onNoise("corridor", 400, 1150, 2000, r.t);   // 플레이어 쪽으로 걸어오게 (정면에 빛)
        float s0 = r.eng.suspicionForTest();
        r.ticks(GameConfig.LIGHT_NOTICE_MS + 500);
        check(r.eng.mapGuardForTest().lightSeen() && !r.eng.mapGuardForTest().seeing(), "light noticed, body not seen");
        float gain = r.eng.suspicionForTest() - s0;
        check(gain > GameConfig.LIGHT_GAIN * 0.3f && gain < GameConfig.LIGHT_GAIN * 0.8f, "LIGHT_GAIN for ~0.5 s: " + gain);
        r.cover(true);
        r.ticks(200);
        check(!r.eng.mapGuardForTest().lightSeen(), "covering the light ends it");
    }

    /** 인트로: 장면이 길이만큼 지나면 저절로 넘어가고, 마지막 장면이 끝나면 게임 시작. CENTER = 다음, DOWN = 건너뛰기, LEFT = 난이도로. */
    static void introShots() throws Exception {
        IntroScript.Shot[] sh = IntroScript.MAP;
        MapRig r = new MapRig(5);
        r.tick();
        r.press(BTN_CENTER);
        r.press(BTN_CENTER);
        eq(Phase.INTRO, r.s().phase, "intro");
        eq(0, r.s().introShot, "first shot");
        r.press(BTN_CENTER);
        eq(1, r.s().introShot, "CENTER = next shot");
        r.ticks(sh[1].durMs + 100);
        eq(2, r.s().introShot, "advances by itself after its length");
        long rest = 0;
        for (int i = 2; i < sh.length; i++) rest += sh[i].durMs;
        r.ticks(rest - sh[sh.length - 1].durMs + 100);
        eq(sh.length - 1, r.s().introShot, "reaches the last shot (safe opens)");
        r.ticks(sh[sh.length - 1].durMs + 100);
        eq(Phase.READY, r.s().phase, "game starts when the last shot ends");
        // 건너뛰기, 뒤로, 마지막 장면에서 CENTER
        MapRig q = new MapRig(6);
        q.tick(); q.press(BTN_CENTER); q.press(BTN_CENTER);
        q.press(BTN_LEFT);
        eq(Phase.DIFFICULTY, q.s().phase, "LEFT = back to difficulty");
        q.press(BTN_CENTER);
        eq(0, q.s().introShot, "intro starts over");
        q.press(BTN_DOWN);
        eq(Phase.READY, q.s().phase, "DOWN skips the story");
        MapRig w = new MapRig(7);
        w.tick(); w.press(BTN_CENTER); w.press(BTN_CENTER);
        for (int i = 0; i < sh.length - 1; i++) w.press(BTN_CENTER);
        eq(sh.length - 1, w.s().introShot, "CENTER walks through the shots");
        w.press(BTN_CENTER);
        eq(Phase.READY, w.s().phase, "CENTER on the last shot starts");
        // 장면이 영상에서 빈틈없이 이어짐 (겹쳐 바꾸는 0.6초 안쪽)
        for (int i = 1; i < sh.length; i++) check(Math.abs(sh[i - 1].startMs + sh[i - 1].durMs - sh[i].startMs) <= 600, "shots follow each other in the video " + i);
        for (IntroScript.Shot s : sh) check(s.from.length == 3 && s.to.length == 3 && s.durMs > 2000, "shot data");
        eq(sh.length, IntroScript.SAFE.length, "safes-only uses the same video");
    }

    private static boolean nearDoor(MapData m, MapGuard g) {
        for (MapData.Obj o : m.in(g.room)) if (MapData.isDoor(o) && o.dist(g.x, g.y) < 30) return true;
        return false;
    }

    static void guardSight() throws Exception {
        MapData m = load();
        MapGuard g = new MapGuard(m);
        g.reset();
        MapGuard.View v = new MapGuard.View();
        v.room = "corridor"; v.x = 400; v.y = 900; v.lightOn = true;
        g.placeForTest("corridor", 400, 700, 90);
        g.tick(50, 0.0f, v);
        check(g.seeing(), "sees player in front with light on");
        v.lightOn = false;
        g.placeForTest("corridor", 400, 700, 90);
        g.tick(100, 0.0f, v);
        check(!g.seeing(), "dark player at 200px is not seen");
        v.y = 790;
        g.placeForTest("corridor", 400, 700, 90);
        g.tick(150, 0.0f, v);
        check(g.seeing(), "within GUARD_NEAR_PX seen even in the dark");
        // 장식장(blocks_sight) 뒤
        v.x = 640; v.y = 520; v.lightOn = true;
        g.placeForTest("corridor", 640, 295, 90);
        g.tick(200, 0.0f, v);
        check(!g.seeing(), "cabinet blocks the view");
        // 등 뒤
        v.x = 400; v.y = 500;
        g.placeForTest("corridor", 400, 700, 90);
        g.tick(250, 0.0f, v);
        check(!g.seeing(), "not seen from behind");
    }

    static void guardHears() throws Exception {
        MapData m = load();
        MapGuard g = new MapGuard(m);
        g.reset();
        g.placeForTest("workroom", 650, 680, 0);
        check(g.onNoise("corridor", 200, 680, GameConfig.DIAL_NOISE_PX, 0), "hears noise next door");
        eq(MapGuard.State.INVESTIGATE, g.state, "investigating");
        eq(1, g.icon(), "? icon");
        g.placeForTest("storage", 700, 1150, 0);
        check(!g.onNoise("workroom", 100, 1000, GameConfig.BUMP_NOISE_PX, 0), "too far to hear");
    }

    static void walkAndCollide() throws Exception {
        MapRig r = new MapRig(7);
        r.startMap(Difficulty.EASY);
        float[] p0 = r.eng.playerForTest();
        r.parkGuard();
        r.hold(BTN_RIGHT, 1000);
        float[] p1 = r.eng.playerForTest();
        check(Math.abs(p1[0] - p0[0] - GameConfig.PLAYER_SPEED) < 20, "walk ~220px/s: " + (p1[0] - p0[0]));
        r.parkGuard();
        r.hold(BTN_UP, 1000);
        float[] p2 = r.eng.playerForTest();
        check(Math.abs((p1[1] - p2[1]) - GameConfig.PLAYER_SPEED * GameConfig.VERTICAL_SCALE) < 20, "vertical x0.82: " + (p1[1] - p2[1]));
        eq(3, r.s().facing, "facing up");
        r.parkGuard();
        r.hold(BTN_RIGHT, 5000);   // 오른쪽 벽 (c_wall_r2 x=770)
        float[] p3 = r.eng.playerForTest();
        check(p3[0] <= 770 - GameConfig.PLAYER_FOOT_W / 2f + 0.01f, "stopped by wall: " + p3[0]);
        eq("corridor", r.eng.roomForTest(), "still in corridor (below the door)");
    }

    /** 12/11: 방향키는 누르고 있는 동안만 걷고 (누른 순간 돌아서고 뗀 순간 멈춤), 누르기 전의 틱 시간만큼은 걷지 않는다. */
    static void holdToWalk() throws Exception {
        MapRig r = new MapRig(7);
        r.startMap(Difficulty.EASY);
        r.parkGuard();
        float[] p0 = r.eng.playerForTest();
        r.down(BTN_RIGHT);
        check(r.s().moving && r.s().facing == 2, "turns and walks the moment it is pressed");
        r.ticks(500);
        r.up(BTN_RIGHT);
        check(!r.s().moving, "stops the moment it is released");
        float[] p1 = r.eng.playerForTest();
        check(Math.abs(p1[0] - p0[0] - GameConfig.PLAYER_SPEED * 0.5f) < 15, "walked about 0.5 s: " + (p1[0] - p0[0]));
        r.ticks(1000);
        eq(p1[0], r.eng.playerForTest()[0], "no walking after release");
        // 틱 사이 늦게 누름: 그 틱에서 걷는 거리는 누른 뒤의 시간만큼만
        r.t += 20;
        r.down(BTN_RIGHT);
        r.tick();
        r.up(BTN_RIGHT);
        float d = r.eng.playerForTest()[0] - p1[0];
        check(d > 0 && d <= GameConfig.PLAYER_SPEED * GameConfig.ENGINE_TICK_MS / 1000f + 0.5f, "no catch-up for the time before the press: " + d);
    }

    /** 12/11: 가운데 길게 = 한 화면 뒤로. 금고·무전에서는 맵으로, 맵에서는 일시정지. */
    static void longCenterGoesBack() throws Exception {
        MapRig r = new MapRig(3);
        r.startMap(Difficulty.EASY);
        r.place("workroom", 400, 380);   // 작은 금고 앞
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.SAFE, r.s().mode, "safe");
        r.hold(BTN_CENTER, GameConfig.LONG_PRESS_MS + 100);
        eq(Mode.MAP, r.s().mode, "long CENTER in a safe = back to the map");
        eq(Phase.PLAYING, r.s().phase, "not paused");
        r.place("corridor", 175, 450);   // 경비원 책상 (무전)
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.RADIO, r.s().mode, "radio");
        r.hold(BTN_CENTER, GameConfig.LONG_PRESS_MS + 100);
        eq(Mode.MAP, r.s().mode, "long CENTER at the radio = back to the map");
        r.hold(BTN_CENTER, GameConfig.LONG_PRESS_MS + 100);
        eq(Phase.PAUSED, r.s().phase, "long CENTER on the map = pause");
    }

    static void doors() throws Exception {
        MapRig r = new MapRig(7);
        r.startMap(Difficulty.EASY);
        r.place("corridor", 70, 680);
        r.parkGuard();
        r.hold(BTN_LEFT, 300);
        eq("workroom", r.eng.roomForTest(), "through the door");
        float[] p = r.eng.playerForTest();
        check(p[0] < 715 && p[0] > 650, "arrived at w_from_corr: " + p[0]);
        check(r.s().fade > 0, "door fade");
        r.place("storage", 400, 300);
        r.hold(BTN_UP, 600);
        eq("storage", r.eng.roomForTest(), "keypad door is a wall while closed");
    }

    static void inspectDust() throws Exception {
        MapRig r = new MapRig(11);
        r.startMap(Difficulty.EASY);
        r.place("workroom", 180, 650);   // 작업대 (60,520,240,100) 앞
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.INSPECT, r.s().mode, "inspect");
        eq("workbench", r.s().focusId, "workbench");
        check(!r.s().focusRevealed && r.s().dustAlpha == 1, "dusty");
        eq("BREATHE ON IT   ", r.s().lcd2, "lcd asks for breath");
        r.breath();
        check(r.s().focusRevealed, "revealed by breath");
        check(r.s().focusText != null, "hint text");
        eq(1, r.eng.statsForTest().hintCount, "hint counted");
        r.ticks(500);
        check(r.s().dustAlpha > 0 && r.s().dustAlpha < 1, "dust fading");
        r.press(BTN_CENTER);
        eq(Mode.MAP, r.s().mode, "back to map");
        MapHints.Hint h = r.eng.hintsForTest().get("workbench");
        eq(h.memo, r.s().lcd1.trim(), "memo on LCD");
    }

    static void inspectClean() throws Exception {
        MapRig r = new MapRig(11);
        r.startMap(Difficulty.EASY);
        r.place("storage", 650, 1060);   // 상자 위 메모 (600,960,110,70) 앞
        r.parkGuard();
        r.cover(true);
        r.press(BTN_CENTER);
        eq("s_crate_note", r.s().focusId, "crate note");
        check(!r.s().focusRevealed, "too dark");
        eq("TOO DARK        ", r.s().lcd2, "lcd too dark");
        r.cover(false);
        check(r.s().focusRevealed && r.s().focusDecoy, "decoy visible with light");
        eq(0, r.eng.statsForTest().hintCount, "decoy not counted");
    }

    static void keypad() throws Exception {
        MapRig r = new MapRig(5);
        r.startMap(Difficulty.EASY);
        r.place("storage", 400, 300);
        r.parkGuard();
        r.cover(true);
        r.press(BTN_CENTER);
        eq(Mode.KEYPAD, r.s().mode, "keypad");
        eq(0, r.s().smudgeMask, "no smudges in the dark");
        r.cover(false);
        check(r.s().smudgeMask != 0, "smudges with light");
        eq(1, r.eng.statsForTest().hintCount, "smudge hint");
        int[] code = r.eng.lockForTest(1).code;
        // 틀린 순서
        int[] wrong = { code[1], code[0], code[2] };
        for (int k : wrong) r.press(k);
        eq(Mode.MAP, r.s().mode, "wrong → map");
        check(Math.abs(r.eng.suspicionForTest() - GameConfig.KEYPAD_PENALTY) < 1, "keypad penalty");
        eq(1, r.eng.statsForTest().keypadWrong, "keypadWrong");
        r.parkGuard();
        r.press(BTN_CENTER);
        for (int k : code) r.press(k);
        eq(Mode.OPENING, r.s().mode, "opening");
        r.ticks(GameConfig.OPENING_MS + 100);
        eq(Mode.MAP, r.s().mode, "map after open");
        check(r.s().keypadOpen, "door open");
        r.parkGuard();
        r.hold(BTN_UP, 600);
        eq("vault", r.eng.roomForTest(), "walked into the vault");
    }

    static void keypadIdle() throws Exception {
        MapRig r = new MapRig(5);
        r.startMap(Difficulty.EASY);
        r.place("storage", 400, 300);
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.KEYPAD, r.s().mode, "keypad");
        for (int i = 0; i < 6; i++) { r.parkGuard(); r.ticks(1000); }
        eq(Mode.MAP, r.s().mode, "idle → map");
    }

    static void smallSafe() throws Exception {
        MapRig r = new MapRig(3);
        r.startMap(Difficulty.HARD);
        r.place("workroom", 400, 380);   // 작은 금고 (340,275,120,70) 앞
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.SAFE, r.s().mode, "safe");
        eq("safe_small", r.s().safeName, "small safe art");
        int[] code = r.eng.lockForTest(0).code;
        eq(2, code.length, "HARD small safe has 2 numbers");
        r.dial(code[0], 5); r.press(BTN_CENTER);
        r.press(BTN_DOWN);
        eq(Mode.MAP, r.s().mode, "down leaves the safe");
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(1, r.s().digitIndex, "progress kept");
        r.dial(code[1], 5); r.press(BTN_CENTER);
        eq(Mode.OPENING, r.s().mode, "opening");
        r.ticks(GameConfig.OPENING_MS + 100);
        eq(Mode.MAP, r.s().mode, "back on the map");
        check(r.s().toolsOwned, "grandfather's tool roll found");
        check(r.s().toast != null && r.s().toast.startsWith("Grandfather's tool roll"), "tool roll toast: " + r.s().toast);
        eq(1, Integer.parseInt(r.s().fnd.substring(0, 1)), "FND: 1 lock open");
    }

    static void radio() throws Exception {
        MapRig r = new MapRig(9);
        r.startMap(Difficulty.EASY);
        r.place("corridor", 175, 450);   // 경비원 책상 (90,330,170,70) 앞
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.RADIO, r.s().mode, "radio");
        int target = r.eng.radioTargetForTest();
        int far = target > 50 ? 3 : 96;
        r.dial(far, 5);
        r.parkGuard(); r.ticks(1000);
        int tones = 0;
        for (OutputCmd c : r.sent) if (c.type == OutputCmd.Type.TONE) tones++;
        check(tones >= 1 && tones <= 3, "slow beeps far away: " + tones);
        check(r.s().lcd1.startsWith("RADIO"), "radio LCD");
        r.dial(target + 1, 5);
        r.parkGuard(); r.ticks(300);
        eq(Mode.RADIO, r.s().mode, "still tuning");
        r.parkGuard(); r.ticks(500);
        eq(Mode.MAP, r.s().mode, "received → map");
        check(r.s().patrolSegs != null && r.s().patrolSegs.length >= 8, "patrol route shown");
        eq(1, r.eng.statsForTest().hintCount, "patrol hint counted");
        check(r.sound(Types.Sound.RADIO), "radio sound");
    }

    static void seenRaisesSuspicion() throws Exception {
        MapRig r = new MapRig(13);
        r.startMap(Difficulty.EASY);
        r.place("corridor", 400, 900);
        for (int i = 0; i < 1000 / GameConfig.ENGINE_TICK_MS; i++) { r.eng.mapGuardForTest().placeForTest("corridor", 400, 720, 90); r.tick(); }
        float s = r.eng.suspicionForTest();
        check(s > 20 && s < 30, "SEEN_GAIN ~25/s: " + s);
        check(r.s().seen && r.s().watching, "seen flags");
        check(r.s().led == 0 || r.s().led == 0xFF, "led blinking: " + r.s().led);
    }

    static void escapeAndClear() throws Exception {
        MapRig r = new MapRig(21);
        r.startMap(Difficulty.EASY);
        openKeypadQuick(r);
        r.place("vault", 400, 410);   // 메인 금고 (300,275,200,90) 앞
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.SAFE, r.s().mode, "main safe");
        eq("safe_main", r.s().safeName, "main safe art");
        check(r.s().mainSafe && r.s().safeStage == SafeStage.DRILL, "the main safe starts with the drill");
        r.dial(r.eng.lockForTest(2).code[0], 5); r.press(BTN_CENTER);
        eq(Mode.SAFE, r.s().mode, "the dial does nothing before the DIAL stage");
        eq(0, r.s().digitIndex, "no number entered yet");
        r.openMainSafe();
        // 긴 열림 연출: 빗장(진동) → 문이 열리는 박자에 스텝모터 한 바퀴(천천히) → 끝나면 경보
        eq((long) GameConfig.MAIN_OPENING_MS, r.s().openingTotalMs, "long opening for the main safe");
        check(fullTurn(r) == null, "no step turn before the door beat");
        eq(VibTuning.openBolt().toString(), String.valueOf(r.last(OutputCmd.Type.VIB_PATTERN)), "bolt thump on the vibrator");
        r.ticks(GameConfig.MAIN_OPEN_DOOR_MS - 200);
        check(fullTurn(r) == null, "still waiting for the door");
        r.ticks(400);
        OutputCmd turn = fullTurn(r);
        check(turn != null && turn.b == GameConfig.MAIN_OPEN_STEP_MS, "step motor full turn, slowly, as the door swings");
        eq(Mode.OPENING, r.s().mode, "still opening");
        check(r.s().openingMs >= GameConfig.MAIN_OPEN_DOOR_MS && r.s().openingFrac > 0.3f && r.s().openingFrac < 0.4f, "opening clock: " + r.s().openingMs);
        r.ticks(GameConfig.MAIN_OPENING_MS - GameConfig.MAIN_OPEN_DOOR_MS);
        eq(Phase.ESCAPE, r.s().phase, "escape");
        check(r.s().fnd.startsWith("E0"), "FND escape: " + r.s().fnd);
        eq("!! ALARM !!     ", r.s().lcd1, "alarm LCD");
        eq(1, turns(r), "one full turn only");
        // 출구로 순간 이동해 걸어 들어감
        r.place("corridor", 400, 1180);
        r.parkGuard();
        r.hold(BTN_DOWN, 300);
        eq(Phase.ENDING, r.s().phase, "ending cut");
        eq(Outcome.CLEAR, r.s().outcome, "clear");
        check(r.s().escaped, "escaped");
        check(r.s().score > 3000, "score with escape bonus: " + r.s().score);
        r.skipEnding();
        eq(Outcome.CLEAR, r.s().outcome, "still clear on the result screen");
    }

    // ------------------------------------------------------------------
    // 메인 금고 4단계 (docs/upgrade.md §3)
    // ------------------------------------------------------------------

    /** 안쪽 문을 열고 메인 금고 화면(DRILL 단계)까지. */
    private static MapRig atMainSafe(long seed, Difficulty d, boolean stock) throws Exception {
        MapRig r = new MapRig(seed);
        r.stock = stock;
        r.startMap(d);
        openKeypadQuick(r);
        r.place("vault", 400, 410);
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.SAFE, r.s().mode, "main safe");
        eq(SafeStage.DRILL, r.s().safeStage, "drill stage");
        return r;
    }
    private static MapRig atMainSafe(long seed, Difficulty d) throws Exception { return atMainSafe(seed, d, false); }

    private static int below(MapRig r) { return Math.round((r.s().drillZoneLo - 0.08f) * GameConfig.DIAL_MAX); }
    private static int above(MapRig r) { return Math.round((r.s().drillZoneHi + 0.08f) * GameConfig.DIAL_MAX); }

    /** 드릴: 강도가 구간 아래면 진행 없음, 안이면 DRILL_TIME_MS에 100%, 위면 느리고 과열·의심·소음. 명령은 바뀔 때만. */
    static void drillBands() throws Exception {
        MapRig r = atMainSafe(21, Difficulty.EASY);
        RenderSnapshot s = r.s();
        check(Math.abs(s.drillZoneHi - s.drillZoneLo - GameConfig.DRILL_ZONE_W[0]) < 0.001f, "zone width");
        check(s.drillZoneLo >= GameConfig.DRILL_ZONE_EDGE - 0.001f && s.drillZoneHi <= 1 - GameConfig.DRILL_ZONE_EDGE + 0.001f, "zone away from the ends");
        check(!s.drillOn && s.drillProgress == 0 && s.glassBreaks == 0 && s.wireAngles.length == 0 && s.pickAttemptMs > 1000000, "fresh stage fields");
        r.aimDrill(); r.quiet(1000);
        eq(0f, r.s().drillProgress, "no progress without the trigger");
        r.sent.clear();
        r.dialNow(below(r));
        r.down(BTN_CENTER); r.holdBand(-1, 2000);
        check(r.s().drillOn && r.s().drillBand == -1 && r.s().drillProgress == 0, "too soft: spins, no progress");
        eq(GameConfig.DRILL_STEP_IDLE_MS, r.last(OutputCmd.Type.STEP_RUN).a, "motor idles");
        eq(VibTuning.drill(VibTuning.DRILL_UNDER).toString(), r.last(OutputCmd.Type.VIB_PATTERN).toString(), "weak hammer");
        eq(1, r.count(OutputCmd.Type.STEP_RUN), "sent once, not every tick");
        eq(1, r.count(OutputCmd.Type.VIB_PATTERN), "pattern sent once");
        r.aimDrill();
        eq(GameConfig.DRILL_STEP_LOAD_MS, r.last(OutputCmd.Type.STEP_RUN).a, "motor under load, changed on the dial event");
        r.holdBand(0, 2000);
        float p1 = r.s().drillProgress;
        float heatIn = 2000f * GameConfig.DRILL_HEAT_IN_RATE / GameConfig.DRILL_HEAT_UP_MS;
        check(Math.abs(p1 - 2000f / GameConfig.DRILL_TIME_MS[0]) < 0.01f && r.s().drillBand == 0, "in the zone: " + p1);
        check(Math.abs(r.s().drillHeat - heatIn) < 0.02f, "warms slowly in the zone too: " + r.s().drillHeat);
        check(Math.abs(r.s().chipsAlpha - p1) < 0.001f, "chips pile up with progress");
        float sus = r.s().suspicion;
        r.dialNow(above(r));
        eq(GameConfig.DRILL_STEP_OVER_MS, r.last(OutputCmd.Type.STEP_RUN).a, "motor strains");
        r.holdBand(1, 1500);   // (2초면 과열 잠금)
        float p2 = r.s().drillProgress - p1;
        check(Math.abs(p2 - 1500f / GameConfig.DRILL_TIME_MS[0] * GameConfig.DRILL_OVER_RATE) < 0.01f && r.s().drillBand == 1, "too hard: slow " + p2);
        check(Math.abs(r.s().drillHeat - heatIn - 1500f / GameConfig.DRILL_HEAT_UP_MS) < 0.05f, "heats up fast: " + r.s().drillHeat);
        check(Math.abs(r.s().suspicion - sus - 1.5f * (GameConfig.DRILL_OVER_SUS - GameConfig.SUSPICION_DECAY)) < 1f, "suspicion rises (less the usual decay): " + (r.s().suspicion - sus));
        check(r.sound(Types.Sound.GRIND) && r.s().noises != null, "grinding noise");
        r.holdBand(-1, 1000);
        check(Math.abs(r.s().drillHeat - (heatIn + 1500f / GameConfig.DRILL_HEAT_UP_MS - 1000f / GameConfig.DRILL_HEAT_DOWN_MS)) < 0.05f, "cools when too soft: " + r.s().drillHeat);
        eq(0, r.count(OutputCmd.Type.VIB_TICK) + r.count(OutputCmd.Type.VIB_LEVEL), "no dial vibration in the drill stage");
        // 진동 수치를 바꾸면 (조정 파일) 지금 패턴을 새 값으로 다시 보낸다
        try {
            VibTuning.applyText("drill.under=20,30,90");   // 지금은 구간 아래 (식히는 중)
            r.eng.vibTuningChanged();
            eq("VIB_PATTERN(20,30,0,90)", r.last(OutputCmd.Type.VIB_PATTERN).toString(), "retuned pattern");
        } finally { VibTuning.reset(); }
        r.up(BTN_CENTER);
        check(!r.s().drillOn, "trigger released");
        eq(OutputCmd.Type.VIB_STOP, r.sent.get(r.sent.size() - 1).type, "vibration stops");
        eq(1, r.count(OutputCmd.Type.STEP_STOP), "motor stops");
        eq(4, r.count(OutputCmd.Type.STEP_RUN), "four band changes (under, in, over, under), four commands");
        // 구간은 모든 난이도에서 드릴을 돌리는 동안 떠다니고 (HARD는 좁고 빠름), 놓으면 멈춘다
        MapRig e = atMainSafe(21, Difficulty.EASY);
        float e0 = e.s().drillZoneLo;
        e.aimDrill(); e.down(BTN_CENTER); e.holdBand(0, 3000);
        check(Math.abs(e.s().drillZoneLo - e0) > 0.03f, "EASY zone drifts too: " + e0 + " -> " + e.s().drillZoneLo);
        e.up(BTN_CENTER);
        float e1 = e.s().drillZoneLo;
        e.quiet(1000);
        eq(e1, e.s().drillZoneLo, "and rests when the trigger is let go");
        MapRig h = atMainSafe(21, Difficulty.HARD);
        check(Math.abs(h.s().drillZoneHi - h.s().drillZoneLo - GameConfig.DRILL_ZONE_W[1]) < 0.001f, "HARD zone narrower");
        float lo0 = h.s().drillZoneLo, min = 1, max = 0;
        h.quiet(2000);
        eq(lo0, h.s().drillZoneLo, "zone rests while the drill is off");
        h.aimDrill(); h.down(BTN_CENTER);
        for (int i = 0; i < 200; i++) {
            h.aimDrill(); h.parkGuard(); h.tick();
            min = Math.min(min, h.s().drillZoneLo); max = Math.max(max, h.s().drillZoneLo);
            check(h.s().drillZoneLo >= GameConfig.DRILL_ZONE_EDGE - 0.001f && h.s().drillZoneHi <= 1 - GameConfig.DRILL_ZONE_EDGE + 0.001f, "moving zone stays inside");
        }
        check(max - min > GameConfig.DRILL_ZONE_SWING[1], "zone drifts on HARD: " + (max - min));
    }

    /** 과열 잠금 (12/09): 구간 안에서도 천천히 달아올라 1이 되면 드릴이 꺼지고, DRILL_LOCK_MS가 지나고 열이 식어야 다시 돈다. */
    static void drillOverheat() throws Exception {
        MapRig r = atMainSafe(21, Difficulty.EASY);
        r.aimDrill(); r.down(BTN_CENTER);
        r.sent.clear();
        int n = 0;
        while (!r.s().drillLocked && n++ < 400) r.holdBand(0, GameConfig.ENGINE_TICK_MS);
        check(r.s().drillLocked && !r.s().drillOn, "overheats in the zone after a while: " + n * GameConfig.ENGINE_TICK_MS + " ms");
        long expect = (long) (GameConfig.DRILL_HEAT_UP_MS / GameConfig.DRILL_HEAT_IN_RATE);
        check(Math.abs(n * GameConfig.ENGINE_TICK_MS - expect) <= 200, "about " + expect + " ms of steady drilling");
        check(r.s().drillProgress < 1 && r.s().drillProgress > 0.8f, "not through yet: " + r.s().drillProgress);
        eq(VibTuning.drillOverheat().toString(), r.last(OutputCmd.Type.VIB_TICK).toString(), "one short buzz");
        eq(1, r.count(OutputCmd.Type.VIB_TICK), "only one");
        check(r.count(OutputCmd.Type.STEP_STOP) > 0, "motor stops");
        float f0 = r.s().drillLockFrac;
        check(f0 > 0.9f, "lock just started: " + f0);
        r.press(BTN_CENTER);
        check(!r.s().drillOn, "CENTER does nothing while locked");
        r.quiet(1000);
        check(r.s().drillLocked && r.s().drillLockFrac < f0 && r.s().drillHeat < 1, "cooling down: " + r.s().drillLockFrac);
        r.quiet(GameConfig.DRILL_LOCK_MS[0]);
        check(!r.s().drillLocked && r.s().drillLockFrac == 0 && r.s().drillHeat <= GameConfig.DRILL_UNLOCK_HEAT, "unlocked: time passed and cool enough");
        r.down(BTN_CENTER);
        check(r.s().drillOn, "drills again");
    }

    /** 75% 뒤로는 게이지가 흐려지고 시도마다 빠르기가 다르다 (시드로 정해짐: 같은 시드면 같은 시점에 관통). */
    static void drillBlurRate() throws Exception {
        long[] to75 = new long[3], total = new long[3];
        float[] rate = new float[3], rate2 = new float[3];
        long[] seeds = { 21, 21, 22 };
        for (int k = 0; k < 3; k++) {
            MapRig r = atMainSafe(seeds[k], Difficulty.EASY);
            rate[k] = r.eng.drillRateForTest();
            check(rate[k] >= GameConfig.DRILL_RATE_MIN && rate[k] <= GameConfig.DRILL_RATE_MAX, "rate in range: " + rate[k]);
            r.aimDrill(); r.down(BTN_CENTER);
            long on = 0;   // 드릴이 돈 시간만 (과열 잠금으로 쉰 시간은 뺌)
            while (r.s().drillProgress < GameConfig.DRILL_BLUR_FROM) {
                check(r.s().drillBlur == 0, "sharp before 75%");
                if (!r.s().drillOn && !r.s().drillLocked) r.down(BTN_CENTER);
                boolean was = r.s().drillOn; r.aimDrill(); r.parkGuard(); r.tick(); if (was) on += GameConfig.ENGINE_TICK_MS;
            }
            to75[k] = on;
            boolean mid = false;
            while (!r.s().drillThrough) {
                if (!r.s().drillOn && !r.s().drillLocked) r.down(BTN_CENTER);
                boolean was = r.s().drillOn; r.aimDrill(); r.parkGuard(); r.tick(); if (was) on += GameConfig.ENGINE_TICK_MS;
                mid |= r.s().drillBlur > 0 && r.s().drillBlur < 1;
                if (r.s().drillProgress >= GameConfig.DRILL_BLUR_FROM + GameConfig.DRILL_BLUR_SPAN) eq(1f, r.s().drillBlur, "fully blurred");
            }
            check(mid, "blur ramps up");
            total[k] = on;
            float expect = GameConfig.DRILL_TIME_MS[0] * (GameConfig.DRILL_BLUR_FROM + (1 - GameConfig.DRILL_BLUR_FROM) / rate[k]);
            check(Math.abs(total[k] - expect) <= 150, "break-through time follows the rate: " + total[k] + " vs " + expect);
            r.quiet(GameConfig.DRILL_REACT_MS[0] + 100);   // 놓지 않아 유리가 깨짐 → 다음 시도는 다른 빠르기
            eq(1, r.s().glassBreaks, "glass broke");
            rate2[k] = r.eng.drillRateForTest();
        }
        eq(to75[0], to75[1], "same seed: same time to 75%");
        eq(total[0], total[1], "same seed: same break-through");
        eq(rate2[0], rate2[1], "same seed: same second attempt");
        eq(to75[0], to75[2], "up to 75% the seed does not matter");
        check(rate[0] != rate[2] && total[0] != total[2], "another seed breaks through at another time: " + total[0] + " / " + total[2]);
        check(rate2[0] != rate[0], "each attempt has its own rate");
    }

    /** 관통: 모터가 치솟고, 제때 놓으면 다음 단계, 늦으면 유리 파손 (의심도·소음·진행도 되돌림). 기존 버튼 드라이버는 누를 때마다 켬/끔. */
    static void drillRelease() throws Exception {
        MapRig r = atMainSafe(5, Difficulty.EASY);
        r.drillUntilThrough(true);
        eq(GameConfig.DRILL_STEP_FREE_MS, r.last(OutputCmd.Type.STEP_RUN).a, "motor races");
        eq(VibTuning.drill(VibTuning.DRILL_FREE).toString(), r.last(OutputCmd.Type.VIB_PATTERN).toString(), "free-spin pattern");
        eq(1f, r.s().drillProgress, "progress full");
        r.quiet(GameConfig.DRILL_REACT_MS[0] - 100);
        eq(0, r.s().glassBreaks, "still in time");
        r.up(BTN_CENTER);
        eq(SafeStage.BLOW, r.s().safeStage, "released in time");
        check(r.s().stageMs < 100 && r.s().chipsAlpha == 1f, "new stage clock, hole covered in chips");
        eq(OutputCmd.Type.STEP_STOP, r.last(OutputCmd.Type.STEP_STOP).type, "motor stopped");
        // 늦음
        MapRig q = atMainSafe(5, Difficulty.EASY);
        long first = q.drillUntilThrough(true);
        float sus = q.s().suspicion;
        q.sent.clear();
        q.quiet(GameConfig.DRILL_REACT_MS[0] + 100);
        eq(1, q.s().glassBreaks, "too late: glass breaks");
        check(!q.s().drillOn && !q.s().drillThrough && q.s().safeStage == SafeStage.DRILL, "back to drilling");
        check(Math.abs(q.s().drillProgress - GameConfig.DRILL_RETRY_PROGRESS) < 0.001f, "progress falls back");
        check(Math.abs(q.s().suspicion - sus - GameConfig.GLASS_PENALTY) < 0.2f, "glass penalty: " + (q.s().suspicion - sus));
        check(q.sound(Types.Sound.GLASS) && q.s().noises != null, "loud");
        eq(VibTuning.glass().toString(), q.last(OutputCmd.Type.VIB_PATTERN).toString(), "glass pattern after the drill stops");
        eq(1, q.count(OutputCmd.Type.STEP_STOP), "motor stopped");
        eq(Phase.PLAYING, q.s().phase, "EASY: not caught for the glass itself");
        q.up(BTN_CENTER);
        eq(1, q.s().glassBreaks, "letting go afterwards changes nothing");
        long second = q.drillUntilThrough(true);
        check(second < first * 0.6, "second attempt starts from " + GameConfig.DRILL_RETRY_PROGRESS + ": " + second + " vs " + first);
        // 관통한 뒤 늦게 뗀 것도 파손
        MapRig l = atMainSafe(5, Difficulty.EASY);
        l.drillUntilThrough(true);
        l.t += GameConfig.DRILL_REACT_MS[0] + 30;
        l.up(BTN_CENTER);
        eq(1, l.s().glassBreaks, "released late");
        // 기존 버튼 드라이버 (뗌이 안 옴): 한 번 누르면 켜지고 다시 누르면 꺼짐
        MapRig s = atMainSafe(5, Difficulty.EASY, true);
        s.aimDrill(); s.press(BTN_CENTER);
        check(s.s().drillOn, "toggle on");
        s.quiet(1000);
        check(s.s().drillOn && s.s().drillProgress > 0.05f, "keeps drilling without holding");
        s.press(BTN_CENTER);
        check(!s.s().drillOn, "toggle off");
        s.press(BTN_CENTER);
        s.drillUntilThrough(true);
        s.press(BTN_CENTER);
        eq(SafeStage.BLOW, s.s().safeStage, "toggle off in time after the break-through");
    }

    /** HARD는 유리를 두 번 깨면 바로 잡힌다. EASY는 횟수로는 안 잡힌다. */
    static void glassOnHard() throws Exception {
        MapRig h = atMainSafe(8, Difficulty.HARD);
        h.drillUntilThrough(true);
        h.quiet(GameConfig.DRILL_REACT_MS[1] - 100);
        eq(0, h.s().glassBreaks, "HARD reaction time not over yet");
        h.quiet(200);
        eq(1, h.s().glassBreaks, "first break");
        eq(Phase.PLAYING, h.s().phase, "first break: still playing");
        h.up(BTN_CENTER);
        h.drillUntilThrough(true);
        h.quiet(GameConfig.DRILL_REACT_MS[1] + 100);
        eq(Outcome.CAUGHT, h.s().outcome, "HARD: second break is caught");
        eq(Phase.ENDING, h.s().phase, "ending");
        check(h.s().suspicion < 100, "caught for the glass, not for suspicion: " + h.s().suspicion);
        check(h.sound(Types.Sound.SIREN), "siren");
        MapRig e = atMainSafe(8, Difficulty.EASY);
        for (int k = 0; k < 2; k++) { e.drillUntilThrough(true); e.quiet(GameConfig.DRILL_REACT_MS[0] + 100); e.up(BTN_CENTER); }
        eq(2, e.s().glassBreaks, "two breaks on EASY");
        eq(Phase.PLAYING, e.s().phase, "EASY keeps playing");
    }

    /** BLOW: 입김 한 번, 또는 LEFT·RIGHT를 번갈아 BLOW_BRUSH_PRESSES번 (의심도와 작은 소음이 든다). */
    static void brushAlternative() throws Exception {
        MapRig r = atMainSafe(5, Difficulty.EASY);
        r.drillUntilThrough(true); r.up(BTN_CENTER);
        eq(SafeStage.BLOW, r.s().safeStage, "blow stage");
        eq(GameConfig.BLOW_BRUSH_PRESSES, r.s().brushNeeded, "brushNeeded");
        float sus = r.s().suspicion;
        r.sent.clear();
        r.press(BTN_LEFT); r.press(BTN_LEFT); r.press(BTN_LEFT);
        eq(1, r.s().brushCount, "the same button again does not count");
        for (int i = 1; i < GameConfig.BLOW_BRUSH_PRESSES; i++) {
            check(Math.abs(r.s().chipsAlpha - (1f - i / (float) GameConfig.BLOW_BRUSH_PRESSES)) < 0.001f, "chips thin out: " + r.s().chipsAlpha);
            r.parkGuard();
            r.press(i % 2 == 1 ? BTN_RIGHT : BTN_LEFT);
        }
        eq(GameConfig.BLOW_BRUSH_PRESSES, r.s().brushCount, "brushed enough");
        check(Math.abs(r.s().suspicion - sus - GameConfig.BLOW_BRUSH_PRESSES * GameConfig.BLOW_BRUSH_SUS) < 0.01f, "brushing costs suspicion");
        eq(GameConfig.BLOW_BRUSH_PRESSES, r.count(OutputCmd.Type.VIB_TICK), "one tick per stroke");
        check(r.sound(Types.Sound.SWEEP) && r.s().noises != null, "swept clean, with a little noise");
        eq(SafeStage.BLOW, r.s().safeStage, "chips still settling");
        r.press(BTN_LEFT);
        eq(GameConfig.BLOW_BRUSH_PRESSES, r.s().brushCount, "no more strokes once it clears");
        r.quiet(GameConfig.BLOW_CLEAR_MS + 100);
        eq(SafeStage.PICK, r.s().safeStage, "pick stage without the breath sensor");
        eq(0f, r.s().chipsAlpha, "hole clear");
        // 입김: 한 번에
        MapRig b = atMainSafe(5, Difficulty.EASY);
        b.drillUntilThrough(true); b.up(BTN_CENTER);
        float s0 = b.s().suspicion;
        int hints = b.eng.statsForTest().hintCount;
        b.breath();
        b.quiet(GameConfig.BLOW_CLEAR_MS / 2);
        check(b.s().chipsAlpha > 0.2f && b.s().chipsAlpha < 0.8f, "chips blowing away: " + b.s().chipsAlpha);
        b.quiet(GameConfig.BLOW_CLEAR_MS / 2 + 100);
        eq(SafeStage.PICK, b.s().safeStage, "pick stage");
        check(b.s().suspicion <= s0, "breath is free");
        eq(hints, b.eng.statsForTest().hintCount, "not a hint");
    }

    /**
     * PICK: 다이얼 각도가 정답에 가까울수록 실린더가 많이 돈다 (pickTurn). 단서는 피에조 음 높이와 스텝모터 (진동 없음, 고정될 때만 한 번).
     * 오차 안이면 고정. 마지막 철사로 걸쇠가 풀려 DIAL. 지난 시도 기록은 EASY만, 고정되면 지움.
     */
    static void pickWires() throws Exception {
        for (Difficulty d : Difficulty.values()) {
            MapRig r = atMainSafe(31, d);
            int di = d.ordinal(), tol = GameConfig.PICK_TOL[di];
            int[] a = r.eng.pickAnglesForTest();
            eq(GameConfig.PICK_WIRES[di], a.length, "wires");
            for (int i = 0; i < a.length; i++) {
                check(a[i] >= GameConfig.CODE_MIN && a[i] <= GameConfig.CODE_MAX, "angle in range");
                for (int k = 0; k < i; k++) check(Math.abs(a[i] - a[k]) >= GameConfig.PICK_MIN_GAP, "wires apart: " + java.util.Arrays.toString(a));
            }
            r.drillUntilThrough(true); r.up(BTN_CENTER);
            r.breath(); r.quiet(GameConfig.BLOW_CLEAR_MS + 100);
            eq(SafeStage.PICK, r.s().safeStage, "pick stage");
            check(r.s().wireCount == a.length && r.s().wireIndex == 0 && r.s().pickAttempts == 0 && r.s().pickAttemptMs > 1000000, "fresh pick fields");
            int dir = a[0] > 50 ? -1 : 1;
            float sus = r.s().suspicion;
            r.sent.clear();
            r.dialNow(a[0] + 25 * dir); r.down(BTN_CENTER);
            eq(1, r.s().pickAttempts, "attempt on the press, not the release");
            r.up(BTN_CENTER);
            eq(1, r.s().pickAttempts, "release does nothing");
            float far = r.s().pickTurn;
            eq(0, r.count(OutputCmd.Type.VIB_TICK) + r.count(OutputCmd.Type.VIB_PATTERN) + r.count(OutputCmd.Type.VIB_LEVEL), "a miss does not vibrate");
            int farNote = r.last(OutputCmd.Type.TONE).a, farSteps = r.last(OutputCmd.Type.STEP_MOVE).a;
            eq(GameEngine.pickNote(far), farNote, "ting pitch from the turn");
            eq(GameEngine.pickSteps(far), farSteps, "motor turns with the cylinder");
            int hist = GameConfig.PICK_HISTORY[di];
            eq(Math.min(1, hist), r.s().pickHistCount, "history (EASY only)");
            if (hist > 0) check(r.s().pickHistAngles[0] == a[0] + 25 * dir && r.s().pickHistTurn[0] == far, "history keeps the angle and the turn");
            check(Math.abs(far - (1 - 25f / GameConfig.PICK_RANGE)) < 0.001f && r.s().wireIndex == 0, "far: small turn " + far);
            eq(sus + GameConfig.PICK_MISS_SUS[di], r.s().suspicion, "a miss costs a little");
            check(!r.sound(Types.Sound.PING) && r.s().pickAttemptMs == 0, "the ting is a tone now");
            r.dialNow(a[0] + 5 * dir); r.press(BTN_CENTER);
            eq(1, r.s().pickAttempts, "too soon after the last attempt");
            r.quiet(GameConfig.PICK_ATTEMPT_MS);
            check(r.s().pickAttemptMs >= GameConfig.PICK_ATTEMPT_MS, "attempt clock runs");
            r.press(BTN_CENTER);
            float near = r.s().pickTurn;
            check(Math.abs(near - (1 - 5f / GameConfig.PICK_RANGE)) < 0.001f && near > far, "nearer: bigger turn " + near);
            check(r.last(OutputCmd.Type.TONE).a > farNote && r.last(OutputCmd.Type.STEP_MOVE).a > farSteps, "and a higher tone, more motor steps");
            eq(0, r.count(OutputCmd.Type.VIB_TICK), "still no vibration");
            r.quiet(GameConfig.PICK_ATTEMPT_MS);
            r.dialNow(a[0] + (GameConfig.PICK_RANGE + 10) * dir); r.press(BTN_CENTER);
            eq(GameConfig.PICK_TURN_MIN, r.s().pickTurn, "way off: barely moves");
            r.quiet(GameConfig.PICK_ATTEMPT_MS);
            r.dialNow(a[0] + (tol + 1) * dir); r.press(BTN_CENTER);
            check(r.s().wireIndex == 0 && r.s().pickTurn <= GameConfig.PICK_TURN_MAX && r.s().pickTurn < 1, "just outside the tolerance: " + r.s().pickTurn);
            check(r.s().pickTurn < r.s().pickSetTurn, "below the SET mark");
            eq(Math.min(4, hist), r.s().pickHistCount, "history holds the last probes");
            if (hist > 0) eq(a[0] + (tol + 1) * dir, r.s().pickHistAngles[r.s().pickHistCount - 1], "newest last");
            r.sent.clear();
            r.quiet(GameConfig.PICK_ATTEMPT_MS);
            r.dialNow(a[0] + tol * dir); r.press(BTN_CENTER);
            check(r.s().wireIndex == 1 && r.s().pickTurn == 1f, "within the tolerance: set");
            check(r.s().wireAngles.length == 1 && r.s().wireAngles[0] == a[0] + tol * dir, "wire stays where the dial was");
            check(r.sound(Types.Sound.SET) && !r.s().relockOpen, "set click");
            eq(1, r.count(OutputCmd.Type.VIB_TICK), "one short buzz when the wire sets");
            eq(VibTuning.pickSet().toString(), r.last(OutputCmd.Type.VIB_TICK).toString(), "set buzz");
            eq(GameConfig.PICK_STEP_MAX, r.last(OutputCmd.Type.STEP_MOVE).a, "motor turns all the way");
            eq(0, r.s().pickHistCount, "history cleared when the wire sets");
            eq(5, r.s().pickAttempts, "attempts counted");
            for (int i = 1; i < a.length; i++) { r.quiet(GameConfig.PICK_ATTEMPT_MS); r.dialNow(a[i]); r.press(BTN_CENTER); }
            check(r.s().relockOpen && r.s().wireIndex == a.length && r.sound(Types.Sound.RELOCK), "last wire: relocker lets go");
            eq(VibTuning.pickRelease().toString(), r.last(OutputCmd.Type.VIB_PATTERN).toString(), "relock pattern");
            eq(GameConfig.PICK_RELEASE_STEPS, r.last(OutputCmd.Type.STEP_MOVE).a, "motor nudges");
            int n = r.s().pickAttempts;
            r.quiet(GameConfig.PICK_ATTEMPT_MS); r.press(BTN_CENTER);
            eq(n, r.s().pickAttempts, "nothing left to pick");
            r.quiet(GameConfig.PICK_DONE_MS);
            eq(SafeStage.DIAL, r.s().safeStage, "dial stage");
            check(r.s().relockOpen && r.s().wireAngles.length == a.length, "wires stay in the hole");
        }
    }

    /** 감시 중에 드릴을 돌리면 적발 (다이얼과 같음): 진행 없음. */
    static void stageWatch() throws Exception {
        MapRig r = atMainSafe(5, Difficulty.EASY);
        r.cover(true);
        r.aimDrill();
        for (int i = 0; i < 20; i++) { r.eng.mapGuardForTest().placeForTest("vault", 400, 700, 270); r.tick(); }
        check(r.s().watching && !r.s().seen, "guard is looking this way in the dark");
        float sus = r.s().suspicion;
        r.down(BTN_CENTER);
        for (int i = 0; i < 10; i++) { r.eng.mapGuardForTest().placeForTest("vault", 400, 700, 270); r.tick(); }
        eq(sus + GameConfig.CAUGHT_MOVE_PENALTY, r.s().suspicion, "drilling while watched: caught once");
        eq(0f, r.s().drillProgress, "and no progress");
        check(r.sound(Types.Sound.WARN), "warn");
        r.up(BTN_CENTER);
        r.quiet(1000);
        check(!r.s().watching, "guard gone");
        r.crackStages();
        eq(SafeStage.DIAL, r.s().safeStage, "carries on afterwards");
    }

    /** 단계 진행은 금고 화면을 나갔다 와도, 일시정지해도 남는다. 나가거나 멈추면 드릴은 꺼진다. */
    static void stagePersistence() throws Exception {
        MapRig r = atMainSafe(5, Difficulty.HARD);
        r.aimDrill(); r.down(BTN_CENTER);
        for (int i = 0; i < 3000 / GameConfig.ENGINE_TICK_MS; i++) { r.aimDrill(); r.parkGuard(); r.tick(); }
        float p = r.s().drillProgress;
        check(p > 0.2f && r.s().drillOn, "drilling: " + p);
        r.sent.clear();
        r.press(BTN_DOWN);
        eq(Mode.MAP, r.s().mode, "DOWN leaves the safe");
        check(!r.s().mainSafe && !r.s().drillOn && r.s().safeStage == SafeStage.DIAL && r.s().wireAngles != null, "stage fields back to defaults on the map");
        eq(1, r.count(OutputCmd.Type.STEP_STOP), "drill stops when leaving");
        r.up(BTN_CENTER);
        eq(Mode.MAP, r.s().mode, "the late release does nothing");
        r.quiet(500);
        r.press(BTN_CENTER);
        check(r.s().mode == Mode.SAFE && r.s().safeStage == SafeStage.DRILL && r.s().drillProgress == p && !r.s().drillOn, "drill progress kept");
        check(r.s().stageMs < 200, "stage clock restarts on re-entry");
        // 일시정지: 드릴이 꺼지고 진행은 남는다
        r.aimDrill(); r.down(BTN_CENTER); r.quiet(200);
        r.eng.handle(GameEvent.touch(r.t, GameEvent.TOUCH_PAUSE));
        eq(Phase.PAUSED, r.s().phase, "paused");
        float p2 = r.s().drillProgress;
        r.ticks(3000);
        r.eng.handle(GameEvent.touch(r.t, GameEvent.TOUCH_PAUSE));
        r.up(BTN_CENTER);
        check(r.s().phase == Phase.PLAYING && !r.s().drillOn && r.s().drillProgress == p2 && p2 > p, "pause lets go of the trigger");
        // 관통한 채 멈추면 놓은 것으로 친다
        r.drillUntilThrough(true);
        r.eng.handle(GameEvent.touch(r.t, GameEvent.TOUCH_PAUSE));
        r.ticks(5000);
        r.eng.handle(GameEvent.touch(r.t, GameEvent.TOUCH_PAUSE));
        r.up(BTN_CENTER);
        check(r.s().glassBreaks == 0 && r.s().safeStage == SafeStage.BLOW, "pausing after the break-through counts as letting go");
        // BLOW: 쓸던 횟수가 남고, 걷히는 시간은 멈춘 동안 흐르지 않는다
        r.press(BTN_LEFT); r.press(BTN_RIGHT); r.press(BTN_LEFT);
        r.press(BTN_DOWN); r.quiet(300); r.press(BTN_CENTER);
        check(r.s().safeStage == SafeStage.BLOW && r.s().brushCount == 3, "brush strokes kept");
        r.breath(); r.quiet(300);
        r.eng.handle(GameEvent.touch(r.t, GameEvent.TOUCH_PAUSE));
        r.ticks(5000);
        r.eng.handle(GameEvent.touch(r.t, GameEvent.TOUCH_PAUSE));
        r.parkGuard(); r.tick();
        eq(SafeStage.BLOW, r.s().safeStage, "chip timer paused");
        r.quiet(GameConfig.BLOW_CLEAR_MS - 300);
        eq(SafeStage.PICK, r.s().safeStage, "then it clears");
        // PICK: 고정한 철사가 남는다
        int[] a = r.eng.pickAnglesForTest();
        r.dial(a[0], 5); r.parkGuard(); r.press(BTN_CENTER);
        eq(1, r.s().wireIndex, "first wire set");
        r.press(BTN_DOWN); r.quiet(300); r.press(BTN_CENTER);
        check(r.s().safeStage == SafeStage.PICK && r.s().wireIndex == 1 && r.s().wireAngles.length == 1 && r.s().wireAngles[0] == a[0], "wire kept");
        r.quiet(GameConfig.PICK_ATTEMPT_MS);
        r.crackStages();
        // DIAL: 넣은 숫자가 남는다 (기존 규칙)
        int[] code = r.eng.lockForTest(2).code;
        r.parkGuard(); r.dial(code[0], 5); r.press(BTN_CENTER);
        eq(1, r.s().digitIndex, "first number in");
        r.press(BTN_DOWN); r.quiet(300); r.press(BTN_CENTER);
        check(r.s().safeStage == SafeStage.DIAL && r.s().digitIndex == 1 && r.s().relockOpen, "dial progress kept");
        // 작은 금고는 단계가 없다
        MapRig s = new MapRig(3);
        s.startMap(Difficulty.EASY);
        s.place("workroom", 400, 380); s.parkGuard(); s.press(BTN_CENTER);
        check(s.s().mode == Mode.SAFE && !s.s().mainSafe && s.s().safeStage == SafeStage.DIAL && s.s().wireAngles.length == 0, "small safe: dial only");
    }

    /** 맵 판을 성공으로 끝낸다 (ENDING 첫 장면까지). dark = 손전등을 가려 키패드 얼룩(힌트)을 안 봄. */
    private static MapRig clearRun(long seed, boolean dark) throws Exception {
        MapRig r = new MapRig(seed);
        r.startMap(Difficulty.EASY);
        if (dark) r.cover(true);
        openKeypadQuick(r);
        r.place("vault", 400, 410); r.parkGuard(); r.press(BTN_CENTER);
        r.openMainSafe();
        r.ticks(GameConfig.MAIN_OPENING_MS + 100);
        r.place("corridor", 400, 1180); r.parkGuard();
        r.hold(BTN_DOWN, 300);
        eq(Phase.ENDING, r.s().phase, "ending");
        return r;
    }

    static final String TICKET = "3b0c9a1e5d7f4a2c8e6b1d0f9a3c5e7b";

    private static OutputCmd lastCmd(MapRig r, OutputCmd.Type type) {
        OutputCmd got = null;
        for (OutputCmd c : r.sent) if (c.type == type) got = c;
        return got;
    }

    /** 티켓을 받고(ticket) 탈출해 결과 화면까지. */
    private static MapRig postRun(long seed, boolean ticket) throws Exception {
        MapRig r = new MapRig(seed);
        r.startMap(Difficulty.EASY);
        OutputCmd tf = lastCmd(r, OutputCmd.Type.TICKET_FETCH);
        check(tf != null && "EASY".equals(tf.s1), "a ticket is asked for when the run starts (NORMAL = EASY)");
        r.eng.handle(GameEvent.netTicket(r.t, tf.a + 1, "ffffffffffffffffffffffffffffffff"));   // 다른 판의 티켓은 버림
        if (ticket) r.eng.handle(GameEvent.netTicket(r.t, tf.a, TICKET));
        openKeypadQuick(r);
        r.place("vault", 400, 410); r.parkGuard(); r.press(BTN_CENTER);
        r.openMainSafe();
        r.ticks(GameConfig.MAIN_OPENING_MS + 100);
        r.place("corridor", 400, 1180); r.parkGuard();
        r.hold(BTN_DOWN, 300);
        r.skipEnding();
        eq(Phase.RESULT, r.s().phase, "result");
        eq(Outcome.CLEAR, r.s().outcome, "escaped");
        return r;
    }

    /**
     * 온라인 기록판 (12/11, web-server/PLAN.md §5): 티켓을 받은 탈출 판 → "POST TO THE LEDGER?" → 화면 키보드 이름 → 보내기 →
     * 순위. 기록의 점수 요소로 서버처럼 다시 계산해도 같은 점수.
     */
    static void leaderboardPost() throws Exception {
        MapRig r = postRun(21, true);
        eq(GameEngine.POST_ASK, r.s().post, "asked");
        check(r.s().lcd1.startsWith("POST TO LEDGER?") && r.s().lcd2.startsWith("C:YES  L:NO"), "LCD asks: " + r.s().lcd1 + "|" + r.s().lcd2);
        r.press(BTN_CENTER);
        eq(GameEngine.POST_NAMING, r.s().post, "name entry");
        OutputCmd np = lastCmd(r, OutputCmd.Type.NAME_PROMPT);
        check(np != null && np.s1 == null, "name window opens (no name to suggest yet)");
        r.press(BTN_CENTER);
        eq(GameEngine.POST_NAMING, r.s().post, "buttons do nothing while the keyboard is up");
        r.eng.handle(GameEvent.nickname(r.t, null));
        eq(GameEngine.POST_ASK, r.s().post, "cancel: asked again");
        r.press(BTN_CENTER);
        r.eng.handle(GameEvent.nickname(r.t, "admin"));
        eq(GameEngine.POST_ASK, r.s().post, "reserved name refused");
        r.press(BTN_CENTER);
        r.eng.handle(GameEvent.nickname(r.t, " viz "));
        eq(GameEngine.POST_SENDING, r.s().post, "sending");
        OutputCmd sub = lastCmd(r, OutputCmd.Type.RECORD_SUBMIT);
        check(sub != null, "record handed to the network thread");
        Record rec = sub.record;
        eq("VIZ", rec.nickname, "upper case, trimmed");
        eq("EASY", rec.cat, "category");
        eq(TICKET, rec.ticket, "this run's ticket, not the stale one");
        check(rec.rid.matches("[0-9a-f]{32}"), "random record id: " + rec.rid);
        check(rec.escaped && rec.opened >= 2, "escaped: keypad and main safe open (this run skips the small safe; the server takes 2 or 3)");
        eq(r.s().score, rec.score, "score");
        eq(rec.score, GameEngine.score(rec.opened, true, rec.timeLeft, rec.escapeLeft, rec.escaped, rec.maxSuspicion, rec.wrong, rec.keypadWrong,
                rec.hints), "the server's recomputation gives the same score");
        check(Math.abs(rec.playSec - ((Difficulty.EASY.mapTimeSec - rec.timeLeft) + (GameConfig.ESCAPE_SEC - rec.escapeLeft))) <= 5,
                "play time matches the used time (server TIME check): " + rec.playSec + " vs " + rec.timeLeft + "/" + rec.escapeLeft);
        r.eng.handle(GameEvent.netRecord(r.t, "00000000000000000000000000000000", GameEvent.REC_SAVED, 1, 1));
        eq(GameEngine.POST_SENDING, r.s().post, "another record's answer is ignored");
        r.eng.handle(GameEvent.netRecord(r.t, rec.rid, GameEvent.REC_QUEUED, 0, 0));
        eq(GameEngine.POST_QUEUED, r.s().post, "offline: saved, sends later");
        r.eng.handle(GameEvent.netRecord(r.t, rec.rid, GameEvent.REC_SAVED, 3, 41));
        eq(GameEngine.POST_SAVED, r.s().post, "saved");
        check(r.s().lcd2.startsWith("RANK 3/41"), "LCD rank: " + r.s().lcd2);
        eq("VIZ", r.s().nickname, "name on the result");
        r.press(BTN_CENTER);
        eq(Phase.TITLE, r.s().phase, "title");
        // 다음 판의 이름 창은 지난번 이름을 미리 채움
        MapRig n = new MapRig(22);
        n.eng.setLastNickname("VIZ");
        n.tick();
        eq("VIZ", n.s().nickname, "last name remembered");
    }

    /** 올리지 않는 경우: 안 올림(왼쪽), 판 시작 때 티켓을 못 받은 오프라인 판 (묻지 않음). */
    static void leaderboardDeclineAndOffline() throws Exception {
        MapRig r = postRun(23, true);
        r.press(BTN_LEFT);
        eq(GameEngine.POST_DECLINED, r.s().post, "declined");
        r.press(BTN_CENTER);
        eq(Phase.TITLE, r.s().phase, "title");
        eq(0, r.count(OutputCmd.Type.NAME_PROMPT) + r.count(OutputCmd.Type.RECORD_SUBMIT), "nothing asked, nothing sent");
        MapRig o = postRun(24, false);
        eq(GameEngine.POST_OFFLINE, o.s().post, "no ticket: offline run");
        check(o.s().lcd2.startsWith("OFFLINE RUN"), "LCD: " + o.s().lcd2);
        o.press(BTN_CENTER);
        eq(Phase.TITLE, o.s().phase, "CENTER: title (no question)");
        eq(0, o.count(OutputCmd.Type.NAME_PROMPT), "not asked");
    }

    /** RECORDS 화면: 들어가면 목록을 다시 받고, 왼쪽·오른쪽으로 NORMAL · HIGH · VERSUS · DEMO, LCD에 1등. */
    static void recordsScreen() throws Exception {
        MapRig r = new MapRig(25);
        r.tick();
        while (!"RECORDS".equals(r.s().titleMenu[r.s().menuIndex])) r.press(BTN_DOWN);
        r.press(BTN_CENTER);
        eq(Phase.RANKING, r.s().phase, "records");
        eq(1, r.count(OutputCmd.Type.RECORDS_FETCH), "asks the server for the tables");
        eq(0, r.s().recordsTab, "NORMAL first");
        check(r.s().lcd2.startsWith("OFFLINE"), "nothing loaded yet: " + r.s().lcd2);
        List<Leaderboard.Row> rows = new ArrayList<Leaderboard.Row>();
        rows.add(new Leaderboard.Row(1, "VIZ", 5181));
        rows.add(new Leaderboard.Row(2, "KIM", 4800));
        Leaderboard b = Leaderboard.EMPTY.with(new Leaderboard.Table("EASY", 2, "12/11 14:05", rows));
        r.eng.handle(GameEvent.netTop(r.t, b, 2, true));
        check(r.s().lcd1.startsWith("RECORDS  NORMAL"), "LCD: " + r.s().lcd1);
        eq("1 VIZ       5181", r.s().lcd2, "LCD: first place");
        eq(2, r.s().pendingCount, "runs waiting to send");
        r.press(BTN_RIGHT);
        eq(1, r.s().recordsTab, "RIGHT: HIGH");
        check(r.s().lcd2.startsWith("NO RECORD"), "empty table: " + r.s().lcd2);
        r.press(BTN_LEFT); r.press(BTN_LEFT);
        eq(3, r.s().recordsTab, "LEFT wraps round to DEMO");
        r.press(BTN_CENTER);
        eq(Phase.TITLE, r.s().phase, "CENTER: title");
        eq("RECORDS", r.s().titleMenu[r.s().menuIndex], "cursor stays on RECORDS");
    }

    /** 엔딩 컷 (맵 버전): 판이 끝나면 결과 화면 앞에 장면들. 길이만큼 지나거나 CENTER면 다음, DOWN이면 결과 화면. */
    static void endingFlow() throws Exception {
        check(GameConfig.ENDING_ENABLED, "ending on");
        MapRig r = clearRun(21, true);
        EndingScript.Shot[] sh = EndingScript.of(Outcome.CLEAR);
        check(r.s().endShot == 0 && r.s().endShotMs == 0 && r.s().endLeadMs > 0, "lead-in: the door closes to black, first shot waits at 0");
        check(r.s().endNoHints, "no hints used: extra line in the letter");
        int score = r.s().score;
        check(score > 0 && r.s().fnd.equals(String.valueOf(1000000 + score).substring(1)), "FND shows the score: " + r.s().fnd);
        check(r.s().lcd1.startsWith("THE END  1/" + sh.length), "LCD: " + r.s().lcd1);
        check(!r.sound(Types.Sound.CLEAR), "no success sound at the exit (it comes with DAWN)");
        r.press(BTN_CENTER); r.press(BTN_DOWN);
        check(r.s().phase == Phase.ENDING && r.s().endShot == 0, "buttons still held from the run are ignored at first");
        r.ticks(Math.max(0, r.s().endLeadMs - 100));
        check(r.s().endShot == 0 && r.s().endShotMs == 0 && r.s().endLeadMs > 0, "still the lead-in: shot 0 held at 0");
        r.ticks(200);
        check(r.s().endShot == 0 && r.s().endLeadMs == 0 && r.s().endShotMs > 0 && r.s().endShotMs <= 150, "OUT starts after the lead-in");
        r.press(BTN_CENTER);
        eq(0, r.s().endShot, "the button guard counts from the end of the lead-in");
        r.ticks(GameConfig.ENDING_INPUT_GUARD_MS);
        r.sent.clear();
        r.press(BTN_CENTER);
        check(r.s().endShot == 1 && r.s().endShotMs < 200, "CENTER: next shot, clock from 0");
        check(r.sound(Types.Sound.CLEAR), "success sound when DAWN starts");
        r.ticks(sh[1].durMs - 300);
        eq(1, r.s().endShot, "shot lasts its length");
        check(r.s().endShotMs > sh[1].durMs - 600, "shot clock runs");
        r.ticks(400);
        eq(2, r.s().endShot, "then the next by itself");
        eq(EndingScript.Kind.LETTER, sh[2].kind, "the letter");
        check(r.s().endNoHints, "endNoHints stays the same through the ending");
        r.eng.handle(GameEvent.touch(r.t, GameEvent.TOUCH_PAUSE));
        eq(Phase.ENDING, r.s().phase, "no pause in the ending");
        r.press(BTN_CENTER); r.press(BTN_CENTER);
        eq(Phase.RESULT, r.s().phase, "CENTER on the last shot: result");
        check(r.s().score == score && r.s().outcome == Outcome.CLEAR, "same score on the result screen");
        eq(GameEngine.POST_OFFLINE, r.s().post, "no ticket in this run: offline, not recorded");
        // 저절로 끝까지, 힌트를 봤으면 endNoHints 아님
        MapRig a = clearRun(21, false);
        check(!a.s().endNoHints, "smudge hint seen: plain letter");
        long total = 0;
        for (EndingScript.Shot s : sh) total += s.durMs;
        a.ticks(a.s().endLeadMs + total - 1000);   // 리드인 뒤부터
        check(a.s().phase == Phase.ENDING && a.s().endShot == sh.length - 1, "last shot");
        a.ticks(1200);
        eq(Phase.RESULT, a.s().phase, "result when the shots run out");
        // 시간 초과: 한 장면
        MapRig t = new MapRig(21);
        t.startMap(Difficulty.EASY);
        t.cover(true);
        t.place("vault", 700, 1150);
        for (int i = 0; i < 500 && t.s().phase == Phase.PLAYING; i++) t.quiet(1000);
        check(t.s().phase == Phase.ENDING && t.s().outcome == Outcome.TIMEOUT, "timeout ending");
        eq(1, EndingScript.of(Outcome.TIMEOUT).length, "one shot");
        check(t.s().lcd1.startsWith("TIMEOUT  1/1") && !t.s().endNoHints, "LCD: " + t.s().lcd1);
        t.skipEnding();
        // 잡힘: LED가 결과 화면처럼 깜빡인다
        MapRig c = new MapRig(13);
        c.startMap(Difficulty.EASY);
        c.place("corridor", 400, 900);
        for (int i = 0; i < 200 && c.s().phase == Phase.PLAYING; i++) { c.eng.mapGuardForTest().placeForTest("corridor", 400, 720, 90); c.tick(); }
        // 방 안에서 잡혀도, 금고 작업 중에 잡혀도 붙잡힘 컷 → 결과 (12/09)
        check(c.s().phase == Phase.ENDING && c.s().outcome == Outcome.CAUGHT, "caught in a room: ending cut");
        MapRig g = new MapRig(21);
        g.startMap(Difficulty.EASY);
        openKeypadQuick(g);
        g.place("vault", 400, 410);
        g.parkGuard();
        g.press(BTN_CENTER);
        eq(Mode.SAFE, g.s().mode, "at the safe");
        for (int i = 0; i < 4000 && g.s().phase == Phase.PLAYING; i++) { g.eng.mapGuardForTest().placeForTest("vault", 400, 560, 270); g.tick(); }
        check(g.s().phase == Phase.ENDING && g.s().outcome == Outcome.CAUGHT, "caught at the safe: ending cut, got " + g.s().phase);
        Set<Integer> leds = new HashSet<Integer>();
        for (int i = 0; i < 40; i++) { g.tick(); leds.add(g.s().led); }
        check(leds.contains(0) && leds.contains(0xFF), "LEDs blink: " + leds);
        g.ticks(EndingScript.of(Outcome.CAUGHT)[0].durMs);
        eq(Phase.RESULT, g.s().phase, "result");
    }

    private static OutputCmd fullTurn(MapRig r) {
        for (OutputCmd c : r.sent) if (c.type == OutputCmd.Type.STEP_MOVE && c.a == GameConfig.ESCAPE_OPEN_STEPS) return c;
        return null;
    }

    private static int turns(MapRig r) {
        int n = 0;
        for (OutputCmd c : r.sent) if (c.type == OutputCmd.Type.STEP_MOVE && c.a == GameConfig.ESCAPE_OPEN_STEPS) n++;
        return n;
    }

    static void escapeCaught() throws Exception {
        MapRig r = new MapRig(21);
        r.startMap(Difficulty.EASY);
        openKeypadQuick(r);
        r.place("vault", 400, 410);
        r.parkGuard();
        r.press(BTN_CENTER);
        r.openMainSafe();
        r.ticks(GameConfig.MAIN_OPEN_SKIP_MS - 300);
        r.press(BTN_CENTER);
        eq(Mode.OPENING, r.s().mode, "cannot skip the opening right away");
        r.ticks(400);
        r.press(BTN_CENTER);
        eq(Phase.ESCAPE, r.s().phase, "CENTER skips the rest of the opening");
        OutputCmd turn = fullTurn(r);
        check(turn != null && turn.b == GameConfig.STEP_INTERVAL_MS, "skipped: the motor still makes its turn, fast");
        r.eng.mapGuardForTest().placeForTest("vault", 400, 440, 90);
        r.tick();
        eq(Outcome.CAUGHT, r.s().outcome, "caught during escape");
        eq(Phase.ENDING, r.s().phase, "caught: ending cut");
    }

    private static void openKeypadQuick(MapRig r) {
        r.place("storage", 400, 300);
        r.parkGuard();
        r.press(BTN_CENTER);
        for (int k : r.eng.lockForTest(1).code) r.press(k);
        r.ticks(GameConfig.OPENING_MS + 100);
        check(r.s().keypadOpen, "keypad open");
    }

    static void hintsByDifficulty() throws Exception {
        MapData m = load();
        java.util.Random rnd = new java.util.Random(1);
        java.util.Map<String, MapHints.Hint> h = MapHints.generate(m, new int[] { 47 }, new int[] { 12 }, new int[] { BTN_UP, BTN_CENTER, BTN_LEFT },
                Difficulty.EASY, rnd);
        eq(HintKind.RANGE, h.get("c_photo").kind, "first S1 slot RANGE");
        eq(HintKind.DIGIT, h.get("workbench").kind, "second S1 slot DIGIT");
        eq("S1 _7", h.get("workbench").memo, "digit memo");
        eq(HintKind.RANGE, h.get("c_clock").kind, "M slot 1");
        eq(HintKind.DIGIT, h.get("s_calendar").kind, "M slot 2");
        eq("K U>C>L", h.get("w_toolchest").memo, "order memo");
        eq("K ULC", h.get("s_keypad").memo, "smudge memo in layout order");
        check(!h.get("v_portrait").real && !h.get("s_crate_note").real, "decoys");
        MapHints.Hint range = h.get("c_photo");
        String[] lohi = range.memo.substring(3).split("-");
        int lo = Integer.parseInt(lohi[0]), hi = Integer.parseInt(lohi[1]);
        check(lo <= 47 && 47 <= hi && hi - lo + 1 == 20, "range contains answer: " + range.memo);
        for (int v = 0; v <= 99; v++) {   // EXCLUDE는 답을 빼지 않음
            MapHints.Hint e = MapHints.make("x", "S1", HintKind.EXCLUDE, new int[] { v }, 0, 20, rnd);
            int x = Integer.parseInt(e.memo.substring(5));
            check(e.memo.contains("!<") ? v >= x : v <= x, "exclude keeps answer " + v + " " + e.memo);
        }
    }

    /** HOW TO PLAY (12/11): 그림 쪽 넘기기. 오른쪽·가운데 = 다음, 왼쪽 = 앞, 첫 쪽에서 왼쪽·마지막 쪽에서 다음 = 타이틀의 HOW TO PLAY. */
    static void howToPages() throws Exception {
        MapRig r = new MapRig(3);
        r.tick();
        while (!"HOW TO PLAY".equals(r.s().titleMenu[r.s().menuIndex])) r.press(BTN_DOWN);
        r.press(BTN_CENTER);
        eq(Phase.HOW_TO, r.s().phase, "how to play");
        eq(0, r.s().menuIndex, "first page");
        r.press(BTN_RIGHT); r.press(BTN_CENTER);
        eq(2, r.s().menuIndex, "RIGHT and CENTER both turn the page");
        r.press(BTN_LEFT);
        eq(1, r.s().menuIndex, "LEFT goes back a page");
        for (int i = 0; i < GameEngine.HOW_PAGES_MAP - 2; i++) r.press(BTN_RIGHT);
        eq(GameEngine.HOW_PAGES_MAP - 1, r.s().menuIndex, "last page");
        eq(Phase.HOW_TO, r.s().phase, "still reading");
        r.press(BTN_CENTER);
        eq(Phase.TITLE, r.s().phase, "past the last page: title");
        eq("HOW TO PLAY", r.s().titleMenu[r.s().menuIndex], "cursor stays on HOW TO PLAY");
        r.press(BTN_CENTER); r.press(BTN_LEFT);
        eq(Phase.TITLE, r.s().phase, "LEFT on the first page: title");
    }

    /**
     * 타이틀 (12/11): SINGLE PLAY · MULTI PLAY · HOW TO PLAY · RECORDS, SINGLE PLAY 안은 DEMO · NORMAL · HIGH.
     * 맵 좌표표가 없으면 MULTI PLAY·DEMO 없이 금고만 버전 (CoreTest가 그 판을 검사).
     */
    static void titleMenuHasDemo() throws Exception {
        MapRig r = new MapRig(2);
        r.tick();
        eq("[SINGLE PLAY, MULTI PLAY, HOW TO PLAY, RECORDS]", java.util.Arrays.toString(r.s().titleMenu), "map title");
        GameEngine noMap = new GameEngine(r, null, 1, null);
        noMap.handle(GameEvent.tick(100));
        eq("[SINGLE PLAY, HOW TO PLAY, RECORDS]", java.util.Arrays.toString(noMap.snapshot().titleMenu), "no map data: no MULTI PLAY");
        // DEMO를 끝내고 돌아오면 고르던 난이도 그대로 (데모는 EASY 고정이지만 난이도 선택을 바꾸지 않음)
        r.press(BTN_CENTER);
        eq(Phase.DIFFICULTY, r.s().phase, "single play menu");
        eq(1, r.s().menuIndex, "NORMAL is selected first (DEMO above it)");
        r.press(BTN_DOWN);
        eq("HIGH", GameEngine.singleMenu(true)[r.s().menuIndex], "HIGH below NORMAL");
        r.press(BTN_CENTER);                    // HIGH를 고름 → 인트로
        eq(Difficulty.HARD, r.s().difficulty, "HIGH = HARD");
        r.press(BTN_LEFT);
        eq(Phase.DIFFICULTY, r.s().phase, "LEFT in the intro = back to the single play menu");
        eq("HIGH", GameEngine.singleMenu(true)[r.s().menuIndex], "still on HIGH");
        r.press(BTN_LEFT);
        eq(Phase.TITLE, r.s().phase, "back at the title with HIGH chosen");
        eq("SINGLE PLAY", r.s().titleMenu[r.s().menuIndex], "title points at SINGLE PLAY again");
        r.press(BTN_CENTER); r.press(BTN_UP); r.press(BTN_UP);
        eq("DEMO", GameEngine.singleMenu(true)[r.s().menuIndex], "DEMO is the first item");
        r.press(BTN_CENTER);
        eq(Phase.INTRO, r.s().phase, "demo starts with the intro");
        r.press(BTN_DOWN);
        eq(Phase.READY, r.s().phase, "intro skipped");
        r.ticks(GameConfig.READY_MS + 100);
        r.hold(BTN_CENTER, GameConfig.LONG_PRESS_MS + 100);
        eq(Phase.PAUSED, r.s().phase, "paused");
        r.press(BTN_LEFT);
        eq(Phase.TITLE, r.s().phase, "title");
        check(!r.s().demo, "demo flag cleared");
        r.press(BTN_CENTER);
        eq(Phase.DIFFICULTY, r.s().phase, "single play menu again");
        eq("HIGH", GameEngine.singleMenu(true)[r.s().menuIndex], "chosen difficulty kept");
    }

    /** 난이도 표 (12/08): EASY / HARD 둘. HARD는 경비원 2명, 금고마다 숫자 2개, 틱 길이로만. 메인 금고가 길어져 맵 제한 시간이 늘었다. */
    static void difficultyTable() throws Exception {
        eq("[EASY, HARD]", java.util.Arrays.toString(Difficulty.values()), "two levels");
        Difficulty e = Difficulty.EASY, h = Difficulty.HARD;
        eq("[1, 1]", java.util.Arrays.toString(e.mapDigits), "EASY map numbers");
        eq("[2, 2]", java.util.Arrays.toString(h.mapDigits), "HARD map numbers");
        eq("[1, 1, 1]", java.util.Arrays.toString(e.digits), "EASY safe-only numbers");
        eq("[2, 2, 2]", java.util.Arrays.toString(h.digits), "HARD safe-only numbers");
        eq(1, e.mapGuards, "EASY guards"); eq(2, h.mapGuards, "HARD guards");
        eq(420, e.mapTimeSec, "EASY time"); eq(540, h.mapTimeSec, "HARD time");
        eq(300, e.timeLimitSec, "EASY safe-only time");
        eq(420, h.timeLimitSec, "HARD safe-only time");
        // 랭킹 기록의 난이도 값은 예전 기록(EASY 0 / NORMAL 1 / HARD 2)과 맞게 그대로
        eq(0, e.code, "EASY rank code"); eq(2, h.code, "HARD rank code");
        for (VibProfile p : h.mapProfiles) eq(VibProfile.P4, p, "HARD is tick-length only (old EXTREME)");
        check(h.ticksOnly(true) && h.ticksOnly(false) && !e.ticksOnly(true) && !e.ticksOnly(false), "ticksOnly");
        eq(Difficulty.values().length, GameConfig.HINT_RANGE_WIDTH.length, "one hint width per level");
        // 메인 금고 4단계 수치는 난이도마다 한 칸, HARD가 더 어렵다
        int n = Difficulty.values().length;
        check(GameConfig.DRILL_ZONE_W.length == n && GameConfig.DRILL_ZONE_SWING.length == n && GameConfig.DRILL_ZONE_PERIOD_MS.length == n && GameConfig.DRILL_LOCK_MS.length == n && GameConfig.DRILL_TIME_MS.length == n
                && GameConfig.DRILL_REACT_MS.length == n && GameConfig.GLASS_CAUGHT_AT.length == n && GameConfig.PICK_WIRES.length == n
                && GameConfig.PICK_TOL.length == n && GameConfig.PICK_MISS_SUS.length == n, "one stage value per level");
        check(GameConfig.DRILL_ZONE_W[1] < GameConfig.DRILL_ZONE_W[0] && GameConfig.DRILL_TIME_MS[1] > GameConfig.DRILL_TIME_MS[0]
                && GameConfig.DRILL_REACT_MS[1] < GameConfig.DRILL_REACT_MS[0] && GameConfig.PICK_WIRES[1] > GameConfig.PICK_WIRES[0]
                && GameConfig.PICK_TOL[1] < GameConfig.PICK_TOL[0], "HARD stages are harder");
        check(h.mapGuards <= GameEngine.MAX_GUARDS, "guards fit");
        // HARD 힌트 표 (예전 EXTREME 줄): S1 = EXCLUDE, RANGE / M = RELATION, EXCLUDE
        java.util.Map<String, MapHints.Hint> hh = MapHints.generate(load(), new int[] { 47, 12 }, new int[] { 12, 80 },
                new int[] { BTN_UP, BTN_CENTER, BTN_LEFT }, h, new java.util.Random(1));
        eq(HintKind.EXCLUDE, hh.get("c_photo").kind, "HARD S1 slot 1");
        eq(HintKind.RANGE, hh.get("workbench").kind, "HARD S1 slot 2");
        eq(HintKind.RELATION, hh.get("c_clock").kind, "HARD M slot 1");
        eq(HintKind.EXCLUDE, hh.get("s_calendar").kind, "HARD M slot 2");
        // 실제 판
        MapRig r = new MapRig(4);
        r.startMap(Difficulty.HARD);
        eq(2, r.eng.lockForTest(0).code.length, "HARD small safe: 2 numbers");
        eq(2, r.eng.lockForTest(2).code.length, "HARD main safe: 2 numbers");
        eq(540000L, r.s().timeLimitMs, "HARD time limit");
        eq(2, r.s().guardCount, "HARD: 2 guards");
        eq(GameConfig.PICK_WIRES[1], r.eng.pickAnglesForTest().length, "HARD: 3 wires");
        MapRig q = new MapRig(4);
        q.startMap(Difficulty.EASY);
        eq(1, q.s().guardCount, "EASY: 1 guard");
        eq(420000L, q.s().timeLimitMs, "EASY time limit");
        eq(GameConfig.PICK_WIRES[0], q.eng.pickAnglesForTest().length, "EASY: 2 wires");
        // SINGLE PLAY 메뉴: DEMO · NORMAL · HIGH 사이를 돈다 (처음엔 NORMAL)
        MapRig p = new MapRig(4);
        p.tick(); p.press(BTN_CENTER);
        eq(Phase.DIFFICULTY, p.s().phase, "single play menu");
        eq("NORMAL", GameEngine.singleMenu(true)[p.s().menuIndex], "NORMAL first");
        p.press(BTN_DOWN);
        eq("HIGH", GameEngine.singleMenu(true)[p.s().menuIndex], "then HIGH");
        p.press(BTN_DOWN);
        eq("DEMO", GameEngine.singleMenu(true)[p.s().menuIndex], "and round to DEMO");
    }

    /** HARD의 둘째 경비원: 따로 순찰하고, 보고, 스냅샷에 나오고, 탈출 때 잡는다. */
    static void twoGuardsOnHard() throws Exception {
        MapRig r = new MapRig(8);
        r.startMap(Difficulty.HARD);
        MapGuard g0 = r.eng.mapGuardForTest(0), g1 = r.eng.mapGuardForTest(1);
        eq("corridor", g0.room, "first guard starts in the corridor");
        check(!g1.room.equals(r.eng.roomForTest()), "second guard does not start in the player's room: " + g1.room);
        // 순찰: 플레이어를 닫힌 금고 방에 두고(손전등 끔) 90초. 둘이 붙어 다니지 않고, 각자 여러 방을 돈다
        r.cover(true);
        r.place("vault", 700, 1150);
        Set<String> rooms0 = new HashSet<String>(), rooms1 = new HashSet<String>();
        int together = 0;
        for (int i = 0; i < 1800; i++) {
            r.tick();
            rooms0.add(g0.room); rooms1.add(g1.room);
            if (g0.room.equals(g1.room) && MapData.hypot(g0.x - g1.x, g0.y - g1.y) < 150) together++;
            eq(MapGuard.State.PATROL, g0.state, "guard 1 keeps patrolling");
            eq(MapGuard.State.PATROL, g1.state, "guard 2 keeps patrolling");
        }
        check(together < 1800 / 10, "the two patrols only cross paths (same loop, half a lap apart): " + together + " ticks close");
        check(rooms0.size() >= 3 && rooms1.size() >= 3, "both cover the rooms: " + rooms0 + " " + rooms1);
        check(!r.s().guardVisible && !r.s().guard2Visible, "nobody in the vault");

        // 둘째가 본다: 첫째는 멀리, 둘째가 복도에서 플레이어를 정면으로
        r.cover(false);
        r.place("corridor", 400, 900);
        float before = r.eng.suspicionForTest();
        for (int i = 0; i < 1000 / GameConfig.ENGINE_TICK_MS; i++) {
            g0.placeForTest("vault", 700, 1150, 0);
            g1.placeForTest("corridor", 400, 720, 90);
            r.tick();
        }
        check(r.s().seen && r.eng.suspicionForTest() > before + 20, "second guard sees the player: " + r.eng.suspicionForTest());
        check(r.s().guardVisible && r.s().guardIdx == 1 && !r.s().guard2Visible, "snapshot shows the guard who is in the room");
        eq(2, r.s().guardIcon, "! over the second guard");
        check(Math.abs(r.s().gx - g1.x) < 0.01f && Math.abs(r.s().gy - g1.y) < 0.01f, "snapshot position = second guard");
        eq(4, r.s().guardLevel, "LED level from the nearest guard");
        // 둘 다 같은 방: 대표는 첫째, 둘째는 guard2 칸에
        g0.placeForTest("corridor", 200, 400, 0);
        g1.placeForTest("corridor", 600, 400, 180);
        r.cover(true);
        r.tick();
        check(r.s().guardVisible && r.s().guard2Visible && r.s().guardIdx == 0, "both in the room");
        check(Math.abs(r.s().g2x - g1.x) < 0.01f && Math.abs(r.s().g2y - g1.y) < 0.01f, "guard2 fields = second guard");

        // 소음은 둘 다 듣는다
        MapRig n = new MapRig(8);
        n.startMap(Difficulty.HARD);
        n.cover(true);
        n.place("corridor", 60, 900);
        n.eng.mapGuardForTest(0).placeForTest("corridor", 250, 800, 270);
        n.eng.mapGuardForTest(1).placeForTest("corridor", 250, 1000, 270);
        n.tick();
        n.hold(BTN_LEFT, 300);   // 어둠 속에서 벽에 부딪힘
        eq(MapGuard.State.INVESTIGATE, n.eng.mapGuardForTest(0).state, "guard 1 hears the bump");
        eq(MapGuard.State.INVESTIGATE, n.eng.mapGuardForTest(1).state, "guard 2 hears the bump");
        // 손전등이 켜져 있어도 부딪히면 소음 (12/17). 벽에 대고 밀어도 BUMP_COOLDOWN_MS마다 한 번
        MapRig b = new MapRig(8);
        b.startMap(Difficulty.HARD);
        b.cover(false);
        b.place("corridor", 60, 900);
        b.eng.mapGuardForTest(0).placeForTest("vault", 700, 1150, 0);
        b.eng.mapGuardForTest(1).placeForTest("workroom", 700, 1150, 0);
        b.tick();
        check(b.s().noises == null, "no noise before the bump");
        b.hold(BTN_LEFT, 300);
        check(b.s().noises != null && b.s().noises.length / 4 == 1, "bump with the light on makes one noise");
        b.hold(BTN_LEFT, 400);   // 0.7초: 쿨다운 안이라 새 소음 없음
        check(b.s().noises != null && b.s().noises.length / 4 == 1, "still one noise inside the cooldown");
        b.hold(BTN_LEFT, GameConfig.BUMP_COOLDOWN_MS);   // 1.7초: 첫 소음은 NOISE_SHOW_MS(0.9초)에 사라졌으니 보이는 것은 새로 부딪힌 소음
        check(b.s().noises != null && b.s().noises.length / 4 == 1, "next bump after the cooldown");

        // 탈출: 둘 다 쫓고, 둘째에게 닿아도 잡힌다
        MapRig e = new MapRig(8);
        e.startMap(Difficulty.HARD);
        openKeypadQuick(e);
        e.place("vault", 400, 410);
        e.parkGuard();
        e.press(BTN_CENTER);
        e.openMainSafe();
        e.ticks(GameConfig.MAIN_OPENING_MS + 100);
        eq(Phase.ESCAPE, e.s().phase, "escape");
        eq(MapGuard.State.CHASE, e.eng.mapGuardForTest(0).state, "guard 1 chases");
        eq(MapGuard.State.CHASE, e.eng.mapGuardForTest(1).state, "guard 2 chases");
        e.eng.mapGuardForTest(0).placeForTest("corridor", 400, 400, 0);
        e.eng.mapGuardForTest(1).placeForTest("vault", 400, 440, 90);
        e.tick();
        eq(Outcome.CAUGHT, e.s().outcome, "caught by the second guard");
    }

    /**
     * 데모 한 판을 안내대로 (§5.14). pauseMs = 단계마다 안내를 읽는 시간. PLAYING 시작부터 결과 화면까지 걸린 ms.
     * 모든 입력은 판 시작 기준 같은 시각에 들어가므로, 두 번 돌리면 틱마다 상태가 같아야 한다 (demoDeterministic).
     */
    static long playDemo(MapRig r, long pauseMs) {
        r.startDemo();
        long t0 = r.t;
        r.tick();
        eq(1, r.s().tutStep, "step 1: cover the light when he comes");
        check(r.s().tutorial.contains("COVER"), "instruction text: " + r.s().tutorial);
        eq(GameEngine.DEMO_STEPS, r.s().tutSteps, "step count");
        check(!r.s().guardVisible, "guard waits in the workroom at first");
        // 12/17: 판 시작 5초 뒤 경비원이 시작 방(복도)에 들어온다 (손전등을 끄지 않아도)
        r.ticks(GameConfig.DEMO_PASS_DELAY_MS - 100);
        check(!r.s().guardVisible, "still out of sight just before the 5 s mark");
        int wait = 0;
        while (wait < 400 && !r.s().guardVisible) { r.tick(); wait++; }
        check(r.s().guardVisible, "guard walks into the start room by himself");
        eq(1, r.s().tutStep, "step 1 while he comes in and the light is on");
        r.ticks(pauseMs < 1000 ? 0 : 500);   // 설명하는 동안 잠깐 켜 둠 (알아채기 전, LIGHT_NOTICE_MS)
        r.cover(true); r.tick();
        eq(2, r.s().tutStep, "step 2: wait for the guard");
        int inCorridor = 0; boolean looked = false;
        for (int i = 0; i < 600 && r.s().tutStep == 2; i++) {
            r.tick();
            if (r.s().guardVisible) inCorridor++;
            looked |= r.eng.mapGuardForTest().state == MapGuard.State.LOOK;
        }
        check(looked, "he stops and looks around the room");
        check(inCorridor >= 100, "guard is in the corridor for 5 s or more: " + inCorridor * 50 + " ms");
        check(!"corridor".equals(r.eng.mapGuardForTest().room), "step 3 once he has left the room");
        eq(3, r.s().tutStep, "step 3: light back on");
        eq(0f, r.s().suspicion, "hiding in the dark costs nothing");
        r.ticks(pauseMs);
        r.cover(false); r.tick();
        // 무전기 (다이얼 + 피에조 삑): 경비원 책상은 복도 왼쪽 위
        eq(4, r.s().tutStep, "step 4: go to the guard's desk");
        check(r.s().tutTarget && GameConfig.DEMO_RADIO_OBJ.equals(r.s().tutObj), "target marker on the guard's desk");
        r.ticks(pauseMs);
        r.walkTo(400, 440); r.walkTo(175, 440); r.tick();
        eq(5, r.s().tutStep, "step 5: pick up the radio");
        eq(GameConfig.DEMO_RADIO_OBJ, r.s().iconObj, "prompt on the desk");
        r.ticks(pauseMs);
        r.press(BTN_CENTER); r.tick();
        eq(Mode.RADIO, r.s().mode, "radio view");
        eq(6, r.s().tutStep, "step 6: tune");
        eq(GameConfig.DEMO_RADIO_TARGET, r.eng.radioTargetForTest(), "fixed frequency");
        r.ticks(pauseMs);
        for (int v = 8; v < GameConfig.DEMO_RADIO_TARGET; v += 8) { r.dial(v, 5); r.tick(); }   // 천천히 돌려 올라감
        r.dial(GameConfig.DEMO_RADIO_TARGET, 5);
        for (int i = 0; i < 40 && r.s().mode == Mode.RADIO; i++) r.tick();
        eq(Mode.MAP, r.s().mode, "signal locked: back on the map");
        check(r.sound(Types.Sound.RADIO), "radio lock sound");
        check(r.s().patrolSegs != null, "patrol route drawn on the map");
        // 가족사진 (입김)
        eq(7, r.s().tutStep, "step 7: go to the photo");
        check(r.s().tutTarget && GameConfig.DEMO_CLUE_OBJ.equals(r.s().tutObj), "target marker on the photo table");
        r.ticks(pauseMs);
        r.walkTo(400, 1000); r.walkTo(600, 1000); r.tick();
        eq(8, r.s().tutStep, "step 8: inspect");
        eq(GameConfig.DEMO_CLUE_OBJ, r.s().iconObj, "prompt on the photo");
        r.ticks(pauseMs);
        r.press(BTN_CENTER); r.tick();
        eq(Mode.INSPECT, r.s().mode, "inspect view");
        eq(9, r.s().tutStep, "step 9: breathe");
        r.ticks(Math.max(pauseMs, 500));
        r.breath(); r.tick();
        eq(10, r.s().tutStep, "step 10: clue read");
        eq(GameConfig.DEMO_HINT_LO + " ~ " + GameConfig.DEMO_HINT_HI, r.s().focusText, "fixed clue (on the photo, as in the real game)");
        r.ticks(pauseMs);
        r.press(BTN_CENTER); r.tick();
        eq(Mode.MAP, r.s().mode, "back on the map");
        eq(11, r.s().tutStep, "step 11: to the storage room");
        r.ticks(pauseMs);
        r.walkTo(540, 680); r.walkTo(795, 680); r.tick();
        eq("storage", r.s().room, "storage");
        // 키패드 순서 쪽지 (손전등이 켜져 있으면 보임) → 안쪽 문 키패드
        eq(12, r.s().tutStep, "step 12: go to the note");
        check(!r.s().keypadOpen, "inner door is locked");
        check(r.s().tutTarget && GameConfig.DEMO_KEY_OBJ.equals(r.s().tutObj), "target marker on the note");
        r.ticks(pauseMs);
        r.walkTo(300, 995); r.walkTo(570, 995); r.tick();
        eq(13, r.s().tutStep, "step 13: read the note");
        eq(GameConfig.DEMO_KEY_OBJ, r.s().iconObj, "prompt on the note");
        r.ticks(pauseMs);
        r.press(BTN_CENTER); r.tick();
        eq(Mode.INSPECT, r.s().mode, "note view");
        eq(14, r.s().tutStep, "step 14: key order read");
        String order = r.s().focusText;
        check(order != null && order.contains("1 ") && order.contains("2 ") && order.contains("3 "), "note shows the key order: " + order);
        check(!r.s().tutorial.contains("↑") && !r.s().tutorial.contains("→") && !r.s().tutorial.contains("●"), "banner does not print the keys");
        r.ticks(pauseMs);
        r.press(BTN_CENTER); r.tick();
        eq(15, r.s().tutStep, "step 15: go to the inner door");
        r.ticks(pauseMs);
        r.walkTo(400, 995); r.walkTo(400, 310); r.tick();
        eq(16, r.s().tutStep, "step 16: use the keypad");
        eq("s_keypad", r.s().iconObj, "prompt on the door");
        r.ticks(pauseMs);
        r.press(BTN_CENTER); r.tick();
        eq(Mode.KEYPAD, r.s().mode, "keypad view");
        eq(17, r.s().tutStep, "step 17: press the keys");
        check(!r.s().tutorial.contains("↑") && !r.s().tutorial.contains("→") && !r.s().tutorial.contains("●")
                && !r.s().tutorial.contains("UP") && !r.s().tutorial.contains("RIGHT"), "banner does not print the code: " + r.s().tutorial);
        r.ticks(pauseMs);
        for (int k : GameConfig.DEMO_KEYPAD_CODE) { r.press(k); r.tick(); }
        eq(Mode.OPENING, r.s().mode, "door unlocking");
        eq(18, r.s().tutStep, "step 18: door opens");
        r.ticks(GameConfig.OPENING_MS + 100);
        check(r.s().keypadOpen, "inner door open");
        eq(19, r.s().tutStep, "step 19: through the door");
        r.ticks(pauseMs);
        r.walkTo(400, 200); r.tick();
        eq("vault", r.s().room, "vault");
        eq(19, r.s().tutStep, "step 19: walk up to the main safe");
        r.walkTo(400, 390); r.tick();
        eq(20, r.s().tutStep, "step 20: crack it");
        eq("safe_main", r.s().iconObj, "at the main safe");
        r.ticks(pauseMs);
        r.press(BTN_CENTER); r.tick();
        eq(Mode.SAFE, r.s().mode, "safe view");
        eq(1, r.s().digitCount, "one number");
        check(r.s().mainSafe, "main safe scene");
        // 1) 드릴: 구간에 맞추고 CENTER를 누른 채. 75% 뒤로는 게이지가 흐려지고 모터(스텝모터)를 보라는 안내
        eq(SafeStage.DRILL, r.s().safeStage, "drill first");
        eq(21, r.s().tutStep, "step 21: drill");
        check(r.s().tutorial.contains("Hold CENTER"), "drill instruction: " + r.s().tutorial);
        check(Math.abs(r.s().drillZoneHi - r.s().drillZoneLo - GameConfig.DEMO_DRILL_ZONE_W) < 0.001f, "wide zone in the demo");
        r.ticks(pauseMs);
        r.aimDrill();
        r.down(BTN_CENTER); r.tick();
        check(r.s().drillOn && r.s().drillBand == 0, "drilling in the zone");
        for (int i = 0; i < 400 && r.s().drillProgress < GameConfig.DRILL_BLUR_FROM; i++) r.tick();
        r.tick();
        eq(22, r.s().tutStep, "step 22: watch the motor");
        check(r.s().lcd1.startsWith("M DRILL  ??%"), "LCD hides the progress too: " + r.s().lcd1);
        for (int i = 0; i < 400 && !r.s().drillThrough; i++) r.tick();
        check(r.s().drillThrough, "through");
        r.up(BTN_CENTER); r.tick();
        // 경비원 방문 (12/11): 드릴 소리에 경비원이 안쪽 방으로 온다 → 물러나서 손전등 끄고 기둥 뒤에 숨기 → 나가면 금고로
        eq(23, r.s().tutStep, "step 23: footsteps, step away");
        r.ticks(pauseMs);
        r.press(BTN_DOWN); r.tick();
        eq(Mode.MAP, r.s().mode, "stepped away from the safe");
        eq(24, r.s().tutStep, "step 24: flashlight off");
        r.ticks(pauseMs);
        r.cover(true); r.tick();
        eq(25, r.s().tutStep, "step 25: hide behind the pillar");
        r.walkTo(720, 410); r.walkTo(720, 800); r.tick();
        int maxLed = 0;
        boolean entered = false;
        for (int i = 0; i < 60000 / GameConfig.ENGINE_TICK_MS && r.s().tutStep == 25; i++) {
            r.tick();
            maxLed = Math.max(maxLed, r.s().guardLevel);
            entered |= "vault".equals(r.s().room) && r.s().gx > 0 && r.eng.mapGuardForTest().room.equals("vault");
        }
        check(entered, "the guard came into the vault");
        check(maxLed >= 3, "LEDs climbed as he came close: " + maxLed);
        eq(Phase.PLAYING, r.s().phase, "not caught behind the pillar, light off");
        eq(26, r.s().tutStep, "step 26: he is gone");
        r.ticks(pauseMs);
        r.cover(false); r.tick();
        r.walkTo(720, 410); r.walkTo(400, 410); r.walkTo(400, 390); r.tick();
        r.press(BTN_CENTER); r.tick();
        eq(Mode.SAFE, r.s().mode, "back at the safe");
        // 2) 쇳가루: 입김
        eq(SafeStage.BLOW, r.s().safeStage, "blow stage");
        eq(27, r.s().tutStep, "step 27: blow the dust");
        r.ticks(Math.max(pauseMs, 300));
        r.breath();
        r.ticks(GameConfig.BLOW_CLEAR_MS + 100);
        // 3) 철사 2개: 한 번은 빗나갔다가 맞춤
        eq(SafeStage.PICK, r.s().safeStage, "pick stage");
        eq(28, r.s().tutStep, "step 28: pick");
        eq(GameConfig.DEMO_PICK_ANGLES.length, r.s().wireCount, "two wires");
        r.ticks(pauseMs);
        for (int i = 0; i < GameConfig.DEMO_PICK_ANGLES.length; i++) {
            int a = GameConfig.DEMO_PICK_ANGLES[i];
            r.dial(a + 8, 5); r.press(BTN_CENTER); r.tick();
            eq(i, r.s().wireIndex, "a miss sets nothing");
            check(r.s().pickTurn > 0.5f && r.s().pickTurn < 1f, "but the cylinder turns part of the way: " + r.s().pickTurn);
            r.ticks(GameConfig.PICK_ATTEMPT_MS);
            r.dial(a, 5); r.press(BTN_CENTER); r.tick();
            eq(i + 1, r.s().wireIndex, "wire set");
            r.ticks(GameConfig.PICK_ATTEMPT_MS);
        }
        eq(29, r.s().tutStep, "step 29: relocker open");
        check(r.s().relockOpen, "relocker open");
        r.ticks(GameConfig.PICK_DONE_MS + 100);
        // 4) 다이얼: 안내는 정답도 방향도 말하지 않고, 정답 위에 있어도 글이 바뀌지 않는다
        eq(SafeStage.DIAL, r.s().safeStage, "dial stage");
        eq(30, r.s().tutStep, "step 30: dial by the ticks");
        String dialText = r.s().tutorial;
        r.ticks(pauseMs);
        int from = r.s().dialValue, code = GameConfig.DEMO_MAIN_CODE, dir = code < from ? -1 : 1;
        for (int v = from + dir; v != code + 7 * dir; v += dir) {   // 정답을 지나쳤다가
            r.dial(v, 5); r.tick();
            eq(30, r.s().tutStep, "still step 30 at " + v);
            eq(dialText, r.s().tutorial, "same text whatever the dial shows (" + v + ")");
        }
        for (int v = code + 5 * dir; v != code - dir; v -= dir) r.dial(v, 5);   // 틱이 가장 긴 곳으로 돌아옴
        r.tick();
        eq(30, r.s().tutStep, "no separate 'you are on it' step");
        eq(dialText, r.s().tutorial, "same text on the answer");
        r.press(BTN_CENTER); r.tick();
        eq(Mode.OPENING, r.s().mode, "one number opens the safe");
        eq(31, r.s().tutStep, "step 31: open");
        r.ticks(GameConfig.MAIN_OPENING_MS + 100);
        eq(Phase.ESCAPE, r.s().phase, "escape");
        eq(32, r.s().tutStep, "step 32: run");
        r.ticks(pauseMs);
        r.walkTo(400, 1275); r.tick();
        eq("storage", r.s().room, "back in the storage room");
        eq(33, r.s().tutStep, "step 33: to the corridor");
        r.walkTo(400, 680); r.walkTo(5, 680); r.tick();
        eq("corridor", r.s().room, "corridor");
        eq(34, r.s().tutStep, "step 34: exit");
        r.walkTo(400, 1275);
        eq(Phase.ENDING, r.s().phase, "ending cut");
        eq(Outcome.CLEAR, r.s().outcome, "clear");
        check(r.s().escaped, "escaped");
        r.skipEnding();
        eq("DEMO", r.s().recordCat, "demo runs go to their own DEMO table");
        eq(GameEngine.POST_OFFLINE, r.s().post, "no ticket in the test: offline run");
        return r.t - t0;
    }

    /** 데모: 안내 단계가 순서대로 나오고, 단계마다 4초씩 읽어도 4분 안에 끝난다 (인트로 뒤 PLAYING부터 엔딩을 건너뛴 결과까지). */
    static void demoScenario() throws Exception {
        MapRig r = new MapRig(1);
        r.steps = new ArrayList<Integer>();
        long brisk = playDemo(r, 0);
        StringBuilder all = new StringBuilder("[");
        for (int i = 1; i <= GameEngine.DEMO_STEPS; i++) all.append(i == 1 ? "" : ", ").append(i);
        eq(all.append("]").toString(), r.steps.toString(), "steps in order");
        check(r.sound(Types.Sound.CLEAR) && r.sound(Types.Sound.OPEN) && r.sound(Types.Sound.WARN), "board sounds as usual");
        MapRig calm = new MapRig(1);
        long slow = playDemo(calm, 4000);   // 단계마다 4초씩 읽음
        System.out.println("     demo: " + brisk / 1000 + " s without pauses, " + slow / 1000 + " s reading 4 s per step");
        // 메인 금고가 4단계 + 긴 열림 연출이 되어 예전(2분 / 3분)보다 길다
        check(brisk < 150000, "brisk run under 2.5 minutes: " + brisk);
        check(slow < 240000, "calm run under 4 minutes: " + slow);
        check(calm.s().timeLeftMs > 5 * 60 * 1000L, "plenty of time left for talking: " + calm.s().timeLeftMs);
        // 끝나면 가운데로 타이틀
        calm.press(BTN_CENTER);
        eq(Phase.TITLE, calm.s().phase, "title after the demo");
    }

    /** DEMO도 인트로 컷신을 본다: 장면마다 가운데로 넘기거나 아래로 건너뛰고, 왼쪽은 (난이도 화면이 없으니) 타이틀로. */
    static void demoIntro() throws Exception {
        MapRig r = new MapRig(6);
        r.tick();
        r.press(BTN_CENTER); r.press(BTN_UP); r.press(BTN_CENTER);   // SINGLE PLAY → DEMO
        eq(Phase.INTRO, r.s().phase, "intro first");
        check(r.s().demo && r.s().map && r.s().difficulty == Difficulty.EASY, "demo, map, EASY");
        eq(0, r.s().introShot, "first scene");
        int n = IntroScript.of(true).length;
        for (int i = 1; i < n; i++) { r.press(BTN_CENTER); eq(i, r.s().introShot, "CENTER: next scene"); }
        r.press(BTN_CENTER);
        eq(Phase.READY, r.s().phase, "after the last scene the demo starts");
        check(r.s().demo, "still the demo");
        r.ticks(GameConfig.READY_MS + 100);
        r.tick();
        eq(1, r.s().tutStep, "demo banner");
        // 저절로 넘어가도 끝나면 시작
        MapRig a = new MapRig(6);
        a.tick();
        a.press(BTN_CENTER); a.press(BTN_UP); a.press(BTN_CENTER);   // SINGLE PLAY → DEMO
        long total = 0;
        for (IntroScript.Shot sh : IntroScript.of(true)) total += sh.durMs;
        a.ticks(a.s().endLeadMs + total - 1000);   // 리드인 뒤부터
        eq(Phase.INTRO, a.s().phase, "still the intro");
        a.ticks(1200);
        eq(Phase.READY, a.s().phase, "intro ran out: demo starts");
        // 왼쪽: SINGLE PLAY 메뉴의 DEMO로 (고르던 난이도는 그대로)
        MapRig b = new MapRig(6);
        b.tick();
        b.press(BTN_CENTER); b.press(BTN_DOWN); b.press(BTN_CENTER);   // SINGLE PLAY → HIGH를 고름 → 인트로
        b.press(BTN_LEFT); b.press(BTN_LEFT);                           // SINGLE PLAY 메뉴 → 타이틀
        eq(Difficulty.HARD, b.s().difficulty, "HIGH (HARD) chosen");
        b.press(BTN_CENTER); b.press(BTN_UP); b.press(BTN_UP); b.press(BTN_CENTER);   // SINGLE PLAY → DEMO
        eq(Phase.INTRO, b.s().phase, "demo intro");
        eq(Difficulty.EASY, b.s().difficulty, "the demo itself is EASY");
        b.press(BTN_LEFT);
        eq(Phase.DIFFICULTY, b.s().phase, "LEFT in the demo intro: back to the single play menu");
        eq("DEMO", GameEngine.singleMenu(true)[b.s().menuIndex], "on DEMO");
        check(!b.s().demo, "demo flag cleared");
        eq(Difficulty.HARD, b.s().difficulty, "difficulty restored");
    }

    /**
     * 데모는 보드 장치를 모두 쓴다 (§5.14 표): 입력 4종은 대본의 손동작(가림, 입김, 다이얼, 버튼 5개), 출력은 여기서 명령으로 확인.
     * EEPROM 랭킹은 12/11에 없앴다 (온라인 기록판, 데모는 DEMO 종류로 따로).
     * 그리고 안내 글·LCD 어디에도 메인 금고 정답이 나오지 않는다.
     */
    static void demoUsesEveryDevice() throws Exception {
        MapRig r = new MapRig(9);
        r.texts = new HashSet<String>();
        playDemo(r, 0);
        Set<OutputCmd.Type> types = new HashSet<OutputCmd.Type>();
        Set<Integer> leds = new HashSet<Integer>(), tones = new HashSet<Integer>();
        Set<String> fnd = new HashSet<String>();
        List<String> lcd = new ArrayList<String>();
        int steps = 0, strong = 0, longTick = 0;
        Set<Integer> runs = new HashSet<Integer>();
        Set<String> patterns = new HashSet<String>();
        for (OutputCmd c : r.sent) {
            types.add(c.type);
            if (c.type == OutputCmd.Type.LED_SET) leds.add(c.a);
            if (c.type == OutputCmd.Type.TONE) tones.add(c.a);
            if (c.type == OutputCmd.Type.FND_SHOW) fnd.add(c.s1.substring(0, 2));
            if (c.type == OutputCmd.Type.LCD_SHOW) lcd.add(c.s1 + "|" + c.s2);
            if (c.type == OutputCmd.Type.STEP_MOVE) steps++;
            if (c.type == OutputCmd.Type.STEP_RUN) runs.add(c.a);
            if (c.type == OutputCmd.Type.VIB_PATTERN) patterns.add(c.toString());
            if (c.type == OutputCmd.Type.VIB_LEVEL) strong = Math.max(strong, c.a);
            if (c.type == OutputCmd.Type.VIB_TICK) longTick = Math.max(longTick, c.a);
        }
        // 진동: 메인 금고는 틱 길이로만 (연속 진동 없음, 12/08), 드릴 해머 패턴, 관통 패턴, 금고 열림
        eq(0, strong, "vibrator: no continuous level in the demo (tick length only)");
        check(types.contains(OutputCmd.Type.VIB_TICK) && longTick >= VibProfile.P5.tickMs(0), "vibrator: longest tick on the answer: " + longTick);
        check(patterns.contains(VibTuning.drill(VibTuning.DRILL_IN).toString()) && patterns.contains(VibTuning.drill(VibTuning.DRILL_FREE).toString())
                && patterns.contains(VibTuning.openBolt().toString()) && patterns.contains(VibTuning.openDoor().toString())
                && patterns.contains(VibTuning.pickRelease().toString()), "vibrator patterns: drill, break-through, relocker, bolts, door: " + patterns);
        // 스텝모터: 드릴이 도는 동안 연속 회전, 관통하면 급가속, 놓으면 멈춤
        check(runs.contains(GameConfig.DRILL_STEP_LOAD_MS) && runs.contains(GameConfig.DRILL_STEP_FREE_MS), "step motor: drill speed, then racing: " + runs);
        check(types.contains(OutputCmd.Type.STEP_STOP), "step motor stops when the trigger is let go");
        check(leds.contains(0x03) && leds.contains(0x0F) && leds.contains(0x3F) && leds.contains(0xFF), "LEDs: guard distance levels and the alarm blink: " + leds);
        check(fnd.contains("00") && fnd.contains("10") && fnd.contains("20") && fnd.contains("E0"), "FND: timer with 0, 1, 2 locks open, then the escape countdown: " + fnd);
        check(types.contains(OutputCmd.Type.LCD_SHOW), "LCD");
        boolean radioLcd = false, keypadLcd = false, clueLcd = false, alarmLcd = false;
        for (String l : lcd) {
            radioLcd |= l.startsWith("RADIO "); keypadLcd |= l.startsWith("KEYPAD"); alarmLcd |= l.startsWith("!! ALARM");
            clueLcd |= l.startsWith("M " + GameConfig.DEMO_HINT_LO + "-" + GameConfig.DEMO_HINT_HI);
        }
        check(radioLcd && keypadLcd && clueLcd && alarmLcd, "LCD: radio frequency, keypad, clue memo, alarm");
        check(tones.size() >= 5, "piezo: radio beeps climb in pitch: " + tones);
        check(tones.contains(GameConfig.RADIO_NOTE_MAX), "highest beep on the signal");
        for (Types.Sound snd : new Types.Sound[] { Types.Sound.STEP, Types.Sound.RADIO, Types.Sound.OK, Types.Sound.KEY, Types.Sound.OPEN, Types.Sound.WARN, Types.Sound.CLEAR,
                Types.Sound.SWEEP, Types.Sound.SET, Types.Sound.RELOCK })   // 철사 찔러 보기는 TONE (음 높이)
            check(r.sound(snd), "piezo: " + snd);
        check(steps >= 4, "step motor: inner door (out and back), the relocker, and the main safe (full turn): " + steps);
        check(types.contains(OutputCmd.Type.TICKET_FETCH), "online ledger: the demo asks for a ticket when it starts");
        // 정답이 새지 않음: 안내 글 전부, 그리고 확정 전까지의 LCD
        String code = String.valueOf(GameConfig.DEMO_MAIN_CODE);
        check(r.texts.size() >= GameEngine.DEMO_STEPS - 1, "banner texts recorded: " + r.texts.size());
        for (String t : r.texts) {
            check(!t.contains(code), "banner must not show the answer: " + t);
            check(!t.matches("(?s).*\\d\\d.*"), "no two-digit number in any banner: " + t);
            check(!t.contains("LEFT to") && !t.contains("RIGHT to") && !t.contains("clockwise"), "no turn-direction hint: " + t);
            for (String line : t.split("\n")) check(line.length() <= 38, "banner line fits: " + line);
        }
        boolean drillLcd = false, pickLcd = false;
        for (String l : lcd) {
            if (l.startsWith("M  OPEN!")) break;   // 금고가 열린 뒤
            drillLcd |= l.startsWith("M DRILL"); pickLcd |= l.startsWith("M PICK");
            if (l.startsWith("M DRILL") || l.startsWith("M BLOW")) continue;   // 드릴 진행 %, 입김 센서 대기 초 (정답과 무관한 숫자)
            check(!l.contains(code), "LCD must not show the answer before it is confirmed: " + l);
        }
        check(drillLcd && pickLcd, "LCD: drill progress and wire count");
        check(fnd.contains("11") && fnd.contains("12") && fnd.contains("13") && fnd.contains("14"), "FND: stage 1..4 of the main safe: " + fnd);
        for (String l : lcd) for (int a : GameConfig.DEMO_PICK_ANGLES)
            check(!l.startsWith("M PICK") || !l.contains(String.valueOf(a)), "LCD must not show a wire angle: " + l);
    }

    /** 데모는 늘 같은 판: 엔진 시드가 달라도, 같은 엔진에서 다시 해도 틱마다 상태가 같다. */
    static void demoDeterministic() throws Exception {
        MapRig a = new MapRig(5), b = new MapRig(987654321L);
        a.trace = new ArrayList<String>(); b.trace = new ArrayList<String>();
        // 다른 판을 한 번 하고 와도 (시드 난수를 써 버려도) 같다
        b.startMap(Difficulty.HARD);
        b.hold(BTN_CENTER, GameConfig.LONG_PRESS_MS + 100);
        b.press(BTN_LEFT);
        eq(Phase.TITLE, b.s().phase, "title");
        b.trace.clear();
        playDemo(a, 1000); playDemo(b, 1000);
        eq(GameConfig.DEMO_SEED, a.eng.seedForTest(), "fixed seed");
        eq(GameConfig.DEMO_SEED, b.eng.seedForTest(), "fixed seed");
        for (int i = 0; i < 3; i++)
            eq(java.util.Arrays.toString(a.eng.lockForTest(i).code), java.util.Arrays.toString(b.eng.lockForTest(i).code), "lock " + i);
        eq(a.eng.radioTargetForTest(), b.eng.radioTargetForTest(), "radio target");
        eq(a.eng.hintsForTest().keySet().toString(), b.eng.hintsForTest().keySet().toString(), "clue placement");
        for (String k : a.eng.hintsForTest().keySet()) eq(a.eng.hintsForTest().get(k).text, b.eng.hintsForTest().get(k).text, "clue " + k);
        // b는 판 앞의 틱 수가 다르므로 PLAYING 첫 틱부터 맞춰 비교
        List<String> ta = playing(a.trace), tb = playing(b.trace);
        eq(ta.size(), tb.size(), "same length");
        for (int i = 0; i < ta.size(); i++) eq(ta.get(i), tb.get(i), "tick " + i);
        eq(a.s().score, b.s().score, "same score");
        // 같은 엔진에서 한 번 더
        List<String> first = ta;
        a.press(BTN_CENTER);
        a.dial(0, 5);   // 다이얼 손잡이도 처음 자리로 (입력까지 같아야 같은 판)
        a.trace = new ArrayList<String>();
        playDemo(a, 1000);
        List<String> again = playing(a.trace);
        eq(first.size(), again.size(), "second run: same length");
        for (int i = 0; i < first.size(); i++) eq(first.get(i), again.get(i), "second run tick " + i);
    }

    private static List<String> playing(List<String> trace) {
        int i = 0;
        while (i < trace.size() && !trace.get(i).startsWith("PLAYING")) i++;
        return new ArrayList<String>(trace.subList(i, trace.size()));
    }

    /** 데모 금고: 정답 고정, 숫자 1개 (EASY의 메인 금고도 1개지만 데모는 값까지 고정). */
    static void demoOneNumberSafe() throws Exception {
        MapRig r = new MapRig(77);
        r.startDemo();
        GameEngine.Lock main = r.eng.lockForTest(2), small = r.eng.lockForTest(0);
        eq("[" + GameConfig.DEMO_MAIN_CODE + "]", java.util.Arrays.toString(main.code), "main safe: one fixed number");
        eq("[" + GameConfig.DEMO_SMALL_CODE + "]", java.util.Arrays.toString(small.code), "small safe: one fixed number");
        eq(VibProfile.P5, main.profile, "the demo main safe has its own tick-only profile (12/17: easier than P4)");
        eq(java.util.Arrays.toString(GameConfig.DEMO_PICK_ANGLES), java.util.Arrays.toString(r.eng.pickAnglesForTest()), "fixed wire angles");
        check(GameConfig.DEMO_MAIN_CODE >= GameConfig.DEMO_HINT_LO && GameConfig.DEMO_MAIN_CODE <= GameConfig.DEMO_HINT_HI, "clue covers the answer");
        MapHints.Hint h = r.eng.hintsForTest().get(GameConfig.DEMO_CLUE_OBJ);
        eq("M", h.lock, "photo clue is for the main safe");
        check(!r.s().keypadOpen && r.s().toolsOwned, "inner door locked (keypad step), tool roll in hand");
        eq(java.util.Arrays.toString(GameConfig.DEMO_KEYPAD_CODE), java.util.Arrays.toString(r.eng.lockForTest(1).code), "fixed keypad order");
        eq(GameConfig.DEMO_RADIO_TARGET, r.eng.radioTargetForTest(), "fixed radio frequency");
        MapHints.Hint k = r.eng.hintsForTest().get(GameConfig.DEMO_KEY_OBJ);
        check(k != null && k.kind == HintKind.ORDER && k.real, "the crate note carries the key order");
        eq("1 ↑   2 →   3 ●", k.text, "key order as drawn on the note");
        eq(k.text, r.eng.hintsForTest().get("w_toolchest").text, "same order as the tool chest clue of the real game");
        check(Math.abs(GameConfig.DEMO_RADIO_TARGET - GameConfig.DEMO_MAIN_CODE) > 20, "radio frequency is nowhere near the safe answer");
        eq(1, r.s().guardCount, "one guard");
        eq(GameConfig.DEMO_TIME_SEC * 1000L, r.s().timeLimitMs, "time limit");
        r.place("vault", 400, 410);
        r.press(BTN_CENTER);
        eq(Mode.SAFE, r.s().mode, "safe");
        eq(1, r.s().digitCount, "digitCount 1");
        check(Math.abs((r.s().drillZoneLo + r.s().drillZoneHi) / 2 - GameConfig.DEMO_DRILL_ZONE_C) < 0.001f, "fixed drill zone");
        r.crackStages(false);
        r.sent.clear();
        r.dial(GameConfig.DEMO_MAIN_CODE - 1, 5);
        r.dial(GameConfig.DEMO_MAIN_CODE, 5);
        eq(0, r.count(OutputCmd.Type.VIB_LEVEL), "no continuous vibration");
        eq(VibProfile.P5.tickMs(0), r.last(OutputCmd.Type.VIB_TICK).a, "longest tick on the code");
        r.press(BTN_CENTER);
        eq(Mode.OPENING, r.s().mode, "a single confirm opens it");
        r.ticks(GameConfig.MAIN_OPENING_MS + 100);
        eq(Phase.ESCAPE, r.s().phase, "escape");
        eq(GameConfig.DEMO_ESCAPE_SEC * 1000L, r.s().escapeLeftMs / 1000 * 1000 + (r.s().escapeLeftMs % 1000 > 0 ? 1000 : 0), "long escape timer");
    }

    /**
     * 데모도 잡힐 수 있다 (12/09: 발표에서 붙잡힘 장면을 보여 주려고). 의심도 상한이 없어서 계속 들키면 CAUGHT → 붙잡힘 엔딩 컷.
     * 경비원은 소음을 들으러 오고, 조용하면 대본 자리로 돌아간다.
     */
    static void demoCanBeCaught() throws Exception {
        MapRig r = new MapRig(3);
        r.startDemo();
        r.place("corridor", 400, 900);
        for (int i = 0; i < 400 && r.s().phase == Phase.PLAYING; i++) { r.eng.mapGuardForTest().placeForTest("corridor", 400, 720, 90); r.tick(); }   // 20초 동안 들킴
        eq(Outcome.CAUGHT, r.s().outcome, "caught in the demo too");
        eq(Phase.ENDING, r.s().phase, "caught ending shot");
        // 소음: 데모 경비원도 들으러 온다
        MapRig n = new MapRig(3);
        n.startDemo();
        n.cover(true);
        n.place("corridor", 60, 900);
        n.eng.mapGuardForTest().placeForTest("corridor", 250, 800, 270);
        n.tick();
        eq(MapGuard.State.PATROL, n.eng.mapGuardForTest().state, "standing at the scripted post");
        n.hold(BTN_LEFT, 300);   // 어둠 속에서 벽에 부딪힘
        eq(MapGuard.State.INVESTIGATE, n.eng.mapGuardForTest().state, "the demo guard hears the bump");
    }

    /** 데모는 봐준다: 계속 틀려도, 유리를 깨도 유리 횟수로는 끝나지 않고, 입김 센서가 없어도 먼지가 걷힌다. 의심도는 보통 판과 같음. */
    /** 데모 금고 방 방문 (12/11): 숨지 않고 손전등을 켠 채 금고 앞에 있으면 경비원이 알아챈다 (방문이 겉치레가 아님). */
    static void demoVisitSpotsTheLight() throws Exception {
        MapRig r = new MapRig(3);
        r.startDemo();
        r.eng.openKeypadForTest();   // 대본에서는 금고 방에 올 때 안쪽 문이 늘 열려 있음 (경비원도 그 문으로 옴)
        r.eng.mapGuardForTest().placeForTest("workroom", 640, 680, 0);
        r.place("vault", 400, 410);
        r.press(BTN_CENTER);
        r.drillUntilThrough(false);
        r.up(BTN_CENTER); r.tick();
        eq(SafeStage.BLOW, r.s().safeStage, "through: the guard sets off");
        boolean noticed = false;
        for (int i = 0; i < 40000 / GameConfig.ENGINE_TICK_MS && !noticed && r.s().phase == Phase.PLAYING; i++) {
            r.tick();
            noticed = r.s().suspicion > 0 || r.s().guardIcon > 0;
        }
        check(noticed || r.s().phase != Phase.PLAYING, "a lit flashlight at the safe gets noticed");
    }

    static void demoIsForgiving() throws Exception {
        MapRig r = new MapRig(3);
        r.startDemo();
        r.eng.mapGuardForTest().placeForTest("workroom", 640, 680, 0);
        r.place("vault", 400, 410);
        r.press(BTN_CENTER);
        // 드릴을 관통하고도 계속 누르고 있음: 데모는 반응 시간이 길고, 유리가 깨져도 잡히지 않고 다시 뚫으면 된다
        r.drillUntilThrough(false);
        r.ticks(GameConfig.DEMO_DRILL_REACT_MS - 200);
        eq(0, r.s().glassBreaks, "long reaction time in the demo");
        r.ticks(400);
        eq(1, r.s().glassBreaks, "held too long: the glass breaks");
        check(!r.s().drillOn && Math.abs(r.s().drillProgress - GameConfig.DRILL_RETRY_PROGRESS) < 0.001f, "drill stops, progress falls back");
        r.up(BTN_CENTER);
        r.drillUntilThrough(false);   // 한 번 더 깸 (HARD는 두 번째에 잡히지만 데모는 횟수로 끝나지 않음. 의심도는 보통 판처럼 오름)
        r.ticks(GameConfig.DEMO_DRILL_REACT_MS + 200);
        r.up(BTN_CENTER);
        eq(2, r.s().glassBreaks, "broken twice");
        eq(Phase.PLAYING, r.s().phase, "broken glass does not end the demo");
        check(r.s().suspicion >= 2 * GameConfig.GLASS_PENALTY - 10 && r.s().suspicion < 100, "suspicion as usual: " + r.s().suspicion);
        // 입김 없이: 쇳가루도 잠시 보고 있으면 걷힌다
        r.drillUntilThrough(false);
        r.up(BTN_CENTER);
        eq(SafeStage.BLOW, r.s().safeStage, "blow stage");
        r.ticks(GameConfig.DEMO_BREATH_AUTO_MS - 300);
        eq(SafeStage.BLOW, r.s().safeStage, "chips still there");
        r.ticks(400 + GameConfig.BLOW_CLEAR_MS);
        eq(SafeStage.PICK, r.s().safeStage, "chips clear without the breath sensor");
        r.crackStages(false);
        for (int i = 0; i < 3; i++) { r.dial(80, 5); r.press(BTN_CENTER); }   // 몇 번 틀림 (의심도는 보통 판처럼 오름)
        eq(3, r.s().wrongs, "wrongs counted");
        // 입김 없이: 먼지 낀 사진을 보고만 있어도 걷힌다
        MapRig q = new MapRig(3);
        q.startDemo();
        q.cover(true); q.tick();
        for (int i = 0; i < 800 && q.s().tutStep != 3; i++) q.tick();   // 대본대로: 경비원이 복도에 들렀다 나갈 때까지 어둠 속에서 기다림
        eq(3, q.s().tutStep, "guard came and went");
        q.cover(false);
        q.place("corridor", 600, 1000);
        q.press(BTN_CENTER);
        eq(Mode.INSPECT, q.s().mode, "inspect");
        q.ticks(GameConfig.DEMO_BREATH_AUTO_MS - 500);
        check(!q.s().focusRevealed, "not yet");
        q.ticks(700);
        check(q.s().focusRevealed, "dust clears without the breath sensor");
        // 키패드를 틀리거나 다이얼을 시끄럽게 돌리면 소음 (12/09: 데모 경비원도 보통 판처럼 들을 수 있는 거리면 온다)
        MapRig k = new MapRig(3);
        k.startDemo();
        k.cover(true); k.tick();
        for (int i = 0; i < 800 && k.s().tutStep != 3; i++) k.tick();
        eq(3, k.s().tutStep, "guard came and went");
        k.cover(false); k.tick();
        MapGuard g = k.eng.mapGuardForTest();
        for (int i = 0; i < 200 && !(g.x == GameConfig.DEMO_POST_X && g.y == GameConfig.DEMO_POST_Y); i++) k.tick();   // 작업실 자리로 돌아갈 때까지
        eq(GameConfig.DEMO_POST_ROOM, g.room, "back at his post");
        float gx = g.x, gy = g.y;
        k.place("storage", 400, 310);
        k.press(BTN_CENTER);
        eq(Mode.KEYPAD, k.s().mode, "keypad");
        k.ticks(GameConfig.KEYPAD_IDLE_MS + 3000);
        eq(Mode.KEYPAD, k.s().mode, "keypad view waits while the presenter talks");
        k.press(BTN_LEFT); k.press(BTN_LEFT); k.press(BTN_LEFT);
        eq(Mode.MAP, k.s().mode, "wrong code: back to the room");
        eq(1, k.s().wrongs, "wrong counted");
        check(k.s().noises != null, "noise ring still shown");
        k.tick();
        eq(4, k.s().tutStep, "banner points back to the script (radio not done yet)");
        k.place("corridor", 175, 440);
        k.press(BTN_CENTER);
        eq(Mode.RADIO, k.s().mode, "radio");
        for (int i = 0; i < 20; i++) { k.dial(i % 2 == 0 ? 5 : 60, 200); k.tick(); }   // 마구 돌림
        k.tick();
        // 무전기는 작업실 경비원 자리에서 DIAL_NOISE_PX 밖이라 들리지 않음: 보통 판 규칙 그대로 (가까운 소음에 오는 것은 demoCanBeCaught)
        check(g.state == MapGuard.State.PATROL && g.x == gx && g.y == gy, "too far to hear the radio dial");
        check(k.s().outcome == Outcome.CAUGHT || k.s().suspicion > 50, "spinning wildly costs suspicion as usual (no demo cap): " + k.s().suspicion);
    }


    static void guardVerticalSpeed() throws Exception {
        MapData m = load();
        MapGuard h = new MapGuard(m);
        h.reset();   // guard_start (400,560) → p1 (400,620): 곧게 아래로
        MapGuard.View v = new MapGuard.View();
        v.room = "vault"; v.x = 400; v.y = 700;
        long t = 0;
        for (int i = 0; i < 10; i++) { t += 50; h.tick(t, 0.05f, v); }   // 0.5초
        float moved = h.y - 560;
        float expect = GameConfig.GUARD_SPEED * GameConfig.VERTICAL_SCALE * 0.5f;
        check(Math.abs(moved - expect) < 3, "vertical walk x0.82 like the player: " + moved + " vs " + expect);
    }

    static void pauseKeepsTimers() throws Exception {
        MapRig r = new MapRig(9);
        r.startMap(Difficulty.EASY);
        r.place("storage", 400, 300);
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.KEYPAD, r.s().mode, "keypad");
        r.ticks(3000);
        r.eng.handle(GameEvent.touch(r.t, GameEvent.TOUCH_PAUSE));
        eq(Phase.PAUSED, r.s().phase, "paused");
        r.ticks(6000);
        r.eng.handle(GameEvent.touch(r.t, GameEvent.TOUCH_PAUSE));
        r.parkGuard(); r.tick();
        eq(Mode.KEYPAD, r.s().mode, "keypad idle timer paused");
        r.parkGuard(); r.ticks(2100);
        eq(Mode.MAP, r.s().mode, "then times out");
        // 탈출 중 추격은 멈춘 동안 놓치지 않음
        MapRig e = new MapRig(21);
        e.startMap(Difficulty.EASY);
        e.place("storage", 400, 300); e.parkGuard(); e.press(BTN_CENTER);
        for (int k : e.eng.lockForTest(1).code) e.press(k);
        e.ticks(GameConfig.OPENING_MS + 100);
        e.place("vault", 400, 410); e.parkGuard(); e.press(BTN_CENTER);
        e.openMainSafe();
        // 긴 열림 연출 중에 멈추면 연출 시계도 멈춘다
        e.ticks(2000);
        long opening = e.s().openingMs;
        e.eng.handle(GameEvent.touch(e.t, GameEvent.TOUCH_PAUSE));
        eq(Phase.PAUSED, e.s().phase, "paused in the opening");
        e.ticks(5000);
        eq(opening, e.s().openingMs, "opening clock stopped while paused");
        e.eng.handle(GameEvent.touch(e.t, GameEvent.TOUCH_PAUSE));
        e.tick();
        eq(Mode.OPENING, e.s().mode, "opening goes on");
        check(e.s().openingMs - opening <= 100, "opening clock picks up where it was: " + opening + " -> " + e.s().openingMs);
        e.ticks(GameConfig.MAIN_OPENING_MS - 2000 + 100);
        eq(Phase.ESCAPE, e.s().phase, "escape");
        eq(MapGuard.State.CHASE, e.eng.mapGuardForTest().state, "chasing");
        e.eng.handle(GameEvent.touch(e.t, GameEvent.TOUCH_PAUSE));
        e.ticks(GameConfig.GUARD_LOSE_MS + 1000);
        e.eng.handle(GameEvent.touch(e.t, GameEvent.TOUCH_PAUSE));
        e.tick();
        eq(MapGuard.State.CHASE, e.eng.mapGuardForTest().state, "still chasing after pause");
    }

    static void leaveSafeDoesNotWalk() throws Exception {
        MapRig r = new MapRig(3);
        r.startMap(Difficulty.EASY);
        r.place("workroom", 400, 380);
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.SAFE, r.s().mode, "safe");
        r.down(BTN_DOWN);
        eq(Mode.MAP, r.s().mode, "left the safe");
        float[] p0 = r.eng.playerForTest();
        r.parkGuard(); r.ticks(300);
        float[] p1 = r.eng.playerForTest();
        r.up(BTN_DOWN);
        check(p0[1] == p1[1], "still held DOWN does not walk: " + p0[1] + " -> " + p1[1]);
    }

    static void breathWait() throws Exception {
        MapRig r = new MapRig(11);
        r.startMap(Difficulty.EASY);
        r.place("workroom", 180, 650);
        r.parkGuard();
        r.breath();   // 맵에서 불어 버림 → 센서가 다시 준비될 때까지 안내
        r.press(BTN_CENTER);
        eq(Mode.INSPECT, r.s().mode, "inspect");
        check(r.s().lcd2.startsWith("BREATH ") && r.s().breathWaitMs > 25000, "breath countdown: " + r.s().lcd2);
        for (int i = 0; i < GameConfig.BREATH_REARM_MS / 1000; i++) { r.parkGuard(); r.ticks(1000); }
        eq("BREATHE ON IT   ", r.s().lcd2, "ready again");
    }

    /** 그리기 연출용 스냅샷 값 (읽기만): 안내 칩 이름, 진짜 힌트 수, 틀린 횟수. 규칙·점수는 그대로. */
    static void presentationFields() throws Exception {
        MapRig r = new MapRig(3);
        r.startMap(Difficulty.HARD);
        int real = 0;
        for (MapHints.Hint h : r.eng.hintsForTest().values()) if (h.real) real++;
        check(real > 0, "has real hints");
        eq(real, r.s().hintsTotal, "hintsTotal = real hints");
        eq(0, r.s().wrongs, "no wrong answers yet");
        eq(0, r.s().violations, "no violations yet");
        r.place("workroom", 400, 380);   // 작은 금고 앞
        r.parkGuard(); r.tick();
        eq("safe_small", r.s().iconObj, "icon object");
        check(r.s().iconName != null && r.s().iconName.length() > 0, "iconName for the prompt chip");
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.SAFE, r.s().mode, "safe");
        check(r.s().iconName == null, "no prompt in the safe view");
        int[] code = r.eng.lockForTest(0).code;
        float sus = r.s().suspicion;
        r.dial((code[0] + 50) % (GameConfig.DIAL_MAX + 1), 5); r.press(BTN_CENTER);   // 틀린 숫자
        eq(1, r.s().wrongs, "wrongs follows the wrong count");
        eq(1, r.eng.statsForTest().wrongCount, "stats unchanged by the new field");
        check(r.s().suspicion > sus, "penalty as before");
        r.dial(code[0], 5); r.press(BTN_CENTER);
        r.dial(code[1], 5); r.press(BTN_CENTER);
        r.ticks(GameConfig.OPENING_MS + 100);
        check(r.s().toolsOwned, "tool roll found");
    }

    static void mapDeterministic() throws Exception {
        MapRig a = new MapRig(99), b = new MapRig(99);
        a.startMap(Difficulty.HARD); b.startMap(Difficulty.HARD);
        for (int i = 0; i < 3; i++) eq(java.util.Arrays.toString(a.eng.lockForTest(i).code), java.util.Arrays.toString(b.eng.lockForTest(i).code), "lock " + i);
        eq(a.eng.radioTargetForTest(), b.eng.radioTargetForTest(), "radio target");
        for (String k : a.eng.hintsForTest().keySet()) eq(a.eng.hintsForTest().get(k).memo, b.eng.hintsForTest().get(k).memo, "hint " + k);
        for (int i = 0; i < 200; i++) { a.tick(); b.tick(); }
        check(a.eng.mapGuardForTest().x == b.eng.mapGuardForTest().x && a.eng.mapGuardForTest().y == b.eng.mapGuardForTest().y, "guard same path");
    }

    /** 카메라 (contract §3.2·§3.7·§3.8·§4.4): 예전 카메라는 게임 좌표 그대로, 카메라 B는 확인값대로, 깊이로 위치를 되살릴 수 있음. */
    static void mapCamera() {
        float[] o = new float[2];
        MapCamera old = MapCamera.legacy();
        old.imageOf(123, 456, 0, o);
        check(Math.abs(o[0] - 123) < 0.01f && Math.abs(o[1] - 456) < 0.01f, "예전 카메라 바닥 = 게임 좌표 " + o[0] + "," + o[1]);
        old.imageOf(123, 456, 1, o);
        check(Math.abs(o[1] - (456 - 90 * Math.sin(Math.toRadians(35)))) < 0.01f, "예전 카메라 높이 1m = 위로 51.6px");
        eq(0x80c9e8, old.floorNormalRgb(), "예전 바닥 노멀 (128,201,232)");
        MapCamera b = MapCamera.cameraB(1300, 1420, 100, 1500, -12, 14);
        eq(0x80d1e1, b.floorNormalRgb(), "카메라 B 바닥 노멀 (128,209,225)");
        check(Math.abs(b.depth(2, 3, 0) - (-0.2198f * 2 + 0.6040f * 3)) < 0.001f, "바닥 깊이 = -0.220X + 0.604Y");
        check(Math.abs(b.depthPerPxUp() - 0.766f / (95 * 0.6428f)) < 0.0002f, "세로 판 깊이/px");
        // 셰이더처럼 되살리기: a = (u-u0)/ppm, b = (v0-v)/ppm, d → P = a·r + b·u + d·f
        float X = 4.2f, Y = 7.5f, Z = 1.3f;
        b.image(X, Y, Z, o);
        float a = (o[0] - b.u0) / b.ppm, bb = (b.v0 - o[1]) / b.ppm, d = b.depth(X, Y, Z);
        float[] P = new float[3];
        for (int k = 0; k < 3; k++) P[k] = a * b.r[k] + bb * b.u[k] + d * b.f[k];
        check(Math.abs(P[0] - X) < 0.001f && Math.abs(P[1] - Y) < 0.001f && Math.abs(P[2] - Z) < 0.001f, "깊이로 위치 되살리기");
        // 깊이가 없을 때 바닥으로: d = -b·u.z/f.z 이면 Z = 0
        b.image(X, Y, 0, o);
        a = (o[0] - b.u0) / b.ppm; bb = (b.v0 - o[1]) / b.ppm; d = -bb * b.u[2] / b.f[2];
        check(Math.abs(a * b.r[2] + bb * b.u[2] + d * b.f[2]) < 0.001f && Math.abs(a * b.r[1] + bb * b.u[1] + d * b.f[1] - Y) < 0.001f, "바닥으로 되살리기");
        // 따라가는 화면은 방 끝에서 멈춤
        float[] sc = new float[2];
        for (float gx = 0; gx <= 800; gx += 100) for (float gy = 0; gy <= 1280; gy += 160) {
            b.scroll(gx, gy, sc);
            check(sc[0] >= 0 && sc[0] <= 500 && sc[1] >= 0 && sc[1] <= 140, "화면이 방 그림 안 " + sc[0] + "," + sc[1]);
        }
        old.scroll(400, 600, sc);
        check(sc[0] == 0 && sc[1] == 0, "예전 카메라는 안 밀림");
        java.util.Map<String, MapCamera> m = MapCamera.parse("room,width,height,u0,v0,zmin,zmax\ncorridor,1300,1420,512.5,1388,-3,21\nbad,x,1,2,3,4,5\n");
        check(m.size() == 1 && m.get("corridor").width == 1300 && m.get("corridor").u0 == 512.5f && m.get("corridor").camB, "camera.csv 읽기");
        MapData md = new MapData();
        md.loadView(null, "sprite,facing,x,y\nplayer,0,67,131\nspr_guard,3,131,98\n");
        check(md.lens.get("spr_player")[0][0] == 67 && md.lens.get("spr_guard")[3][1] == 98, "lens.csv 이름 (player, spr_guard)");
    }
}
