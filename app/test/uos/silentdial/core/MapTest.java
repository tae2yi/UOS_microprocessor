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
        void tick() { t += GameConfig.ENGINE_TICK_MS; eng.handle(GameEvent.tick(t)); }
        void ticks(long ms) { for (long k = 0; k < ms; k += GameConfig.ENGINE_TICK_MS) tick(); }
        void down(int id) { eng.handle(GameEvent.button(t, id, true, true)); }
        void up(int id) { eng.handle(GameEvent.button(t, id, false, true)); }
        void press(int id) { down(id); t += 80; up(id); }
        void hold(int id, long ms) { down(id); ticks(ms); up(id); }
        void dial(int v, float speed) { t += 200; eng.handle(GameEvent.dial(t, v, speed)); }
        void cover(boolean c) { eng.handle(GameEvent.light(t, c, c ? 500 : 3400)); }
        void breath() { eng.handle(GameEvent.breath(t, 70, 50)); }
        boolean sound(Types.Sound snd) { for (OutputCmd c : sent) if (c.type == OutputCmd.Type.PIEZO && c.sound == snd) return true; return false; }

        void startMap(Difficulty d) {
            tick();
            eq(Phase.TITLE, s().phase, "title");
            eq(4, s().titleMenu.length, "map title has SAFES ONLY");
            press(BTN_CENTER);   // START = 맵 버전
            eq(Phase.DIFFICULTY, s().phase, "difficulty");
            check(s().map, "map flag");
            while (Difficulty.values()[s().menuIndex] != d) press(BTN_DOWN);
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
            if ("vault".equals(eng.roomForTest())) eng.mapGuardForTest().placeForTest("storage", 700, 1150, 0);
            else eng.mapGuardForTest().placeForTest("vault", 700, 1150, 0);
        }
        void place(String room, float x, float y) { eng.placeForTest(room, x, y); }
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
        r.startMap(Difficulty.NORMAL);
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
        r.startMap(Difficulty.NORMAL);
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

    static void doors() throws Exception {
        MapRig r = new MapRig(7);
        r.startMap(Difficulty.NORMAL);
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
        r.startMap(Difficulty.NORMAL);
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
        r.startMap(Difficulty.NORMAL);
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
        r.startMap(Difficulty.NORMAL);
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
        r.startMap(Difficulty.NORMAL);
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
        r.press(BTN_UP);
        eq(0, r.eng.statsForTest().stethoUsed, "no stethoscope yet");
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
        check(r.s().stethoOwned && r.s().stethoLeft == GameConfig.STETHO_COUNT, "stethoscope found");
        eq(1, Integer.parseInt(r.s().fnd.substring(0, 1)), "FND: 1 lock open");
    }

    static void radio() throws Exception {
        MapRig r = new MapRig(9);
        r.startMap(Difficulty.NORMAL);
        r.place("corridor", 175, 450);   // 경비원 책상 (90,330,170,70) 앞
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.RADIO, r.s().mode, "radio");
        int target = r.eng.radioTargetForTest();
        int far = target > 50 ? 3 : 96;
        r.dial(far, 5);
        r.parkGuard(); r.ticks(1000);
        int tones = 0;
        for (OutputCmd c : r.sent) if (c.type == OutputCmd.Type.PIEZO_TONE) tones++;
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
        r.startMap(Difficulty.NORMAL);
        r.place("corridor", 400, 900);
        for (int i = 0; i < 20; i++) { r.eng.mapGuardForTest().placeForTest("corridor", 400, 720, 90); r.tick(); }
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
        int[] code = r.eng.lockForTest(2).code;
        for (int v : code) { r.dial(v, 5); r.press(BTN_CENTER); }
        eq(Mode.OPENING, r.s().mode, "opening");
        boolean fullTurn = false;
        for (OutputCmd c : r.sent) if (c.type == OutputCmd.Type.STEP_MOVE && c.a == GameConfig.ESCAPE_OPEN_STEPS) fullTurn = true;
        check(fullTurn, "step motor full turn");
        r.ticks(GameConfig.OPENING_MS + 100);
        eq(Phase.ESCAPE, r.s().phase, "escape");
        check(r.s().fnd.startsWith("E0"), "FND escape: " + r.s().fnd);
        eq("!! ALARM !!     ", r.s().lcd1, "alarm LCD");
        // 출구로 순간 이동해 걸어 들어감
        r.place("corridor", 400, 1180);
        r.parkGuard();
        r.hold(BTN_DOWN, 300);
        eq(Phase.RESULT, r.s().phase, "result");
        eq(Outcome.CLEAR, r.s().outcome, "clear");
        check(r.s().escaped, "escaped");
        check(r.s().score > 3000, "score with escape bonus: " + r.s().score);
    }

    static void escapeCaught() throws Exception {
        MapRig r = new MapRig(21);
        r.startMap(Difficulty.EASY);
        openKeypadQuick(r);
        r.place("vault", 400, 410);
        r.parkGuard();
        r.press(BTN_CENTER);
        for (int v : r.eng.lockForTest(2).code) { r.dial(v, 5); r.press(BTN_CENTER); }
        r.ticks(GameConfig.OPENING_MS + 100);
        eq(Phase.ESCAPE, r.s().phase, "escape");
        r.eng.mapGuardForTest().placeForTest("vault", 400, 440, 90);
        r.tick();
        eq(Outcome.CAUGHT, r.s().outcome, "caught during escape");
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
        java.util.Map<String, MapHints.Hint> h = MapHints.generate(m, new int[] { 47 }, new int[] { 12, 80 }, new int[] { BTN_UP, BTN_CENTER, BTN_LEFT },
                Difficulty.NORMAL, rnd);
        eq(HintKind.RANGE, h.get("c_photo").kind, "first S1 slot RANGE");
        eq(HintKind.DIGIT, h.get("workbench").kind, "second S1 slot DIGIT");
        eq("S1 _7", h.get("workbench").memo, "digit memo");
        eq(HintKind.RANGE, h.get("c_clock").kind, "M slot 1");
        eq(HintKind.RELATION, h.get("s_calendar").kind, "M slot 2");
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

    static void safesOnlyFromMapTitle() throws Exception {
        MapRig r = new MapRig(2);
        r.tick();
        r.press(BTN_DOWN);
        eq("SAFES ONLY", r.s().titleMenu[r.s().menuIndex], "menu item");
        r.press(BTN_CENTER);
        check(!r.s().map, "safe-only");
        r.press(BTN_CENTER); r.press(BTN_CENTER);
        r.ticks(GameConfig.READY_MS + 100);
        eq(Mode.SAFE, r.s().mode, "safe screen");
        eq(3, r.s().lockCount, "3 safes");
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
        r.startMap(Difficulty.NORMAL);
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
        for (int v : e.eng.lockForTest(2).code) { e.dial(v, 5); e.press(BTN_CENTER); }
        e.ticks(GameConfig.OPENING_MS + 100);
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
        r.startMap(Difficulty.NORMAL);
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
        r.startMap(Difficulty.NORMAL);
        r.place("workroom", 180, 650);
        r.parkGuard();
        r.breath();   // 맵에서 불어 버림 → 센서가 다시 준비될 때까지 안내
        r.press(BTN_CENTER);
        eq(Mode.INSPECT, r.s().mode, "inspect");
        check(r.s().lcd2.startsWith("BREATH ") && r.s().breathWaitMs > 25000, "breath countdown: " + r.s().lcd2);
        for (int i = 0; i < GameConfig.BREATH_REARM_MS / 1000; i++) { r.parkGuard(); r.ticks(1000); }
        eq("BREATHE ON IT   ", r.s().lcd2, "ready again");
    }

    /** 그리기 연출용 스냅샷 값 (읽기만): 안내 칩 이름, 진짜 힌트 수, 틀린 횟수, 청진기 가까움. 규칙·점수는 그대로. */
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
        eq(0f, r.s().stethoNear, "stethoNear is 0 without the stethoscope");
        int[] code = r.eng.lockForTest(0).code;
        float sus = r.s().suspicion;
        r.dial((code[0] + 50) % (GameConfig.DIAL_MAX + 1), 5); r.press(BTN_CENTER);   // 틀린 숫자
        eq(1, r.s().wrongs, "wrongs follows the wrong count");
        eq(1, r.eng.statsForTest().wrongCount, "stats unchanged by the new field");
        check(r.s().suspicion > sus, "penalty as before");
        r.dial(code[0], 5); r.press(BTN_CENTER);
        r.dial(code[1], 5); r.press(BTN_CENTER);
        r.ticks(GameConfig.OPENING_MS + 100);
        check(r.s().stethoOwned, "stethoscope found");
        // 큰 금고에서 청진기: 정답에 가까울수록 stethoNear가 커진다 (진동 세기와 같은 정보)
        openKeypadQuick(r);
        r.place("vault", 400, 410);
        r.parkGuard();
        r.press(BTN_CENTER);
        eq(Mode.SAFE, r.s().mode, "main safe");
        int[] main = r.eng.lockForTest(2).code;
        r.press(BTN_UP);
        check(r.s().stethoActive, "stethoscope on");
        r.dial((main[0] + 50) % (GameConfig.DIAL_MAX + 1), 5);
        float far = r.s().stethoNear;
        r.dial(main[0], 5);
        float near = r.s().stethoNear;
        check(far >= 0 && near <= 1 && near > far, "stethoNear grows near the code: " + far + " -> " + near);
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
