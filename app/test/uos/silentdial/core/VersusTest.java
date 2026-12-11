package uos.silentdial.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import uos.silentdial.core.Types.Difficulty;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;

import static uos.silentdial.core.CoreTest.check;
import static uos.silentdial.core.CoreTest.eq;
import static uos.silentdial.core.GameEvent.*;
import static uos.silentdial.core.Types.*;

/** 관제실 대전 규칙 테스트 (docs/multiplayer.md §3~§5). 실제 좌표표로 MapTest.MapRig를 쓴다. CoreTest가 부른다. */
final class VersusTest {
    private VersusTest() {}

    static final int HQ = 48213, SPY = 777;
    static final int IP = 0xC0A82B17;   // 192.168.43.23

    /** 대전 시험 장치: MapRig + 폰 명령. keepAlive면 관제사 스트림이 살아 있는 것처럼 1초마다 ALIVE. park면 틱마다 경비원을 치움. */
    static final class VsRig {
        final MapTest.MapRig r;
        boolean keepAlive = true, park;
        long lastAlive;

        VsRig(long seed) throws Exception { r = new MapTest.MapRig(seed); }

        RenderSnapshot s() { return r.s(); }
        VsState vs() { return r.s().vs; }
        MapGuard guard() { return r.eng.mapGuardForTest(); }
        void cmd(int op, int arg, int client) { r.eng.handle(GameEvent.netCmd(r.t, op, arg, client)); }
        void link() { r.eng.handle(GameEvent.netLink(r.t, IP, 8080)); }
        void join(int client) { cmd(NET_JOIN, 0, client); }
        void order(String room) { cmd(NET_ORDER, VsState.roomIndex(room), HQ); }
        void jam() { cmd(NET_JAM, 0, HQ); }
        void ignore() { cmd(NET_IGNORE, 0, HQ); }
        void tick() {
            if (park) r.parkGuard();
            r.tick();
            VsState v = vs();
            if (keepAlive && v != null && v.operator == HQ && r.t - lastAlive >= 1000) { lastAlive = r.t; cmd(NET_ALIVE, 0, HQ); }
        }
        void run(long ms) { for (long k = 0; k < ms; k += GameConfig.ENGINE_TICK_MS) tick(); }
        /** 지금 상태를 forClient 폰에게 보낼 JSON. */
        String json(int forClient) { StringBuilder sb = new StringBuilder(); vs().toJson(sb, forClient); return sb.toString(); }
        String msgFor(int client) { return vs().msgTo == client ? vs().msg : null; }
        int power() { return vs().power; }

        /** TITLE에서 VERSUS를 골라 LOBBY. */
        void toLobby() {
            if (s().phase == Phase.BOOT) r.tick();
            eq(Phase.TITLE, s().phase, "title");
            while (!"MULTI PLAY".equals(s().titleMenu[s().menuIndex])) r.press(BTN_DOWN);
            r.press(BTN_CENTER);
            eq(Phase.LOBBY, s().phase, "lobby");
        }

        /** 서버 열림 → LOBBY → 관제사 접속 → 가운데 → READY → PLAYING. */
        void start() {
            r.tick();
            link();
            toLobby();
            join(HQ);
            r.press(BTN_CENTER);
            eq(Phase.READY, s().phase, "ready without the intro");
            run(GameConfig.READY_MS + 100);
            eq(Phase.PLAYING, s().phase, "playing");
        }

        /** 도둑을 경비원이 갈 수 없는 안쪽 방(키패드 문 닫힘)에 손전등을 끄고 숨김. */
        void hideThief() { r.place("vault", 400, 700); r.cover(true); }

        /** 경비원이 state가 될 때까지 (최대 ms). */
        boolean runUntil(MapGuard.State st, long ms) {
            for (long k = 0; k < ms; k += GameConfig.ENGINE_TICK_MS) { tick(); if (guard().state == st) return true; }
            return false;
        }
    }

    // ------------------------------------------------------------------

    /** 타이틀 → VERSUS → LOBBY. 관제사 없이는 시작 안 됨, 접속하면 인트로 없이 READY → PLAYING (EASY, 경비원 1명, VS_TIME_SEC). */
    static void versusLobby() throws Exception {
        VsRig v = new VsRig(5);
        MapTest.MapRig r = v.r;
        r.tick();
        eq(Phase.TITLE, v.s().phase, "title");
        eq(null, v.s().vs, "no vs state before the server opens");
        eq("MULTI PLAY", v.s().titleMenu[1], "MULTI PLAY is the second item");
        // HARD를 골라 둔 뒤 대전 → EASY 고정, 나가면 HARD로 돌아옴 (데모와 같음)
        r.press(BTN_CENTER); r.press(BTN_DOWN); r.press(BTN_CENTER);
        r.press(BTN_LEFT); r.press(BTN_LEFT);
        eq(Difficulty.HARD, v.s().difficulty, "HARD chosen");
        v.toLobby();
        check(v.s().versus && v.s().map && !v.s().demo, "versus flags");
        eq(Difficulty.EASY, v.s().difficulty, "versus is EASY");
        eq("VERSUS          ", v.s().lcd1, "lcd 1 without network");
        eq("NO NETWORK      ", v.s().lcd2, "lcd 2 without network");
        r.press(BTN_CENTER);
        eq(Phase.LOBBY, v.s().phase, "no server, no start");
        v.link();
        check(v.vs() != null, "vs state after NET_LINK");
        eq(VsState.LINK_WAITING, v.vs().link, "waiting for HQ");
        eq("LOBBY", v.vs().phase, "phase LOBBY");
        eq("http://192.168.43.23:8080", v.vs().url(), "board address");
        eq("VERSUS  :8080   ", v.s().lcd1, "lcd 1 port");
        eq("192.168.43.23   ", v.s().lcd2, "lcd 2 ip");
        eq(GameConfig.VS_POWER_START, v.vs().power, "lobby shows the start power");
        eq(GameConfig.VS_TIME_SEC * 1000L, v.vs().timeLeft, "lobby shows the full time");
        eq("corridor", v.vs().guardRoom, "guard at its start");
        r.press(BTN_CENTER);
        eq(Phase.LOBBY, v.s().phase, "no operator, no start");
        r.press(BTN_LEFT);
        eq(Phase.TITLE, v.s().phase, "left → title");
        check(!v.s().versus, "versus flag cleared");
        eq(Difficulty.HARD, v.s().difficulty, "difficulty restored");
        eq("TITLE", v.vs().phase, "phone sees TITLE");
        v.toLobby();
        v.join(HQ);
        eq(VsState.LINK_CONNECTED, v.vs().link, "HQ connected");
        eq(HQ, v.vs().operator, "operator id");
        eq("OK", v.msgFor(HQ), "join OK");
        r.press(BTN_CENTER);
        eq(Phase.READY, v.s().phase, "center starts: no intro");
        eq("READY", v.vs().phase, "phone sees READY");
        v.run(GameConfig.READY_MS + 100);
        eq(Phase.PLAYING, v.s().phase, "playing");
        eq(Mode.MAP, v.s().mode, "map mode");
        eq(Difficulty.EASY, v.s().difficulty, "EASY");
        eq(1, v.s().guardCount, "one guard");
        eq(GameConfig.VS_TIME_SEC * 1000L, v.s().timeLimitMs, "versus time limit");
        eq(GameConfig.VS_TIME_SEC * 1000L, v.vs().timeLimit, "versus time limit on the phone");
        check(v.vs().timeLeft <= v.vs().timeLimit && v.vs().timeLeft > v.vs().timeLimit - 1000, "clock running: " + v.vs().timeLeft);
        eq(1, r.eng.lockForTest(0).code.length, "EASY small safe");
        eq(GameConfig.VS_POWER_START, v.vs().power, "start power");
        check(v.s().versus, "still versus");

        // 서버를 못 열면 NO NETWORK
        VsRig n = new VsRig(5);
        n.r.tick();
        n.r.eng.handle(GameEvent.netLink(n.r.t, 0, 0));
        eq(VsState.LINK_NONE, n.vs().link, "port 0 → link 0");
        eq(null, n.vs().url(), "no address");
        n.toLobby();
        eq("NO NETWORK      ", n.s().lcd2, "lcd NO NETWORK");
    }

    /** 서버는 열렸는데 와이파이 주소가 없음(ip 0): LCD 2줄 NO WI-FI (USB 포워딩으로는 됨). 주소가 생겨 netLink가 다시 오면 IP로. */
    static void versusLobbyNoWifi() throws Exception {
        VsRig v = new VsRig(5);
        v.r.tick();
        v.r.eng.handle(GameEvent.netLink(v.r.t, 0, 8080));
        eq(VsState.LINK_WAITING, v.vs().link, "server up without an address");
        v.toLobby();
        eq("VERSUS  :8080   ", v.s().lcd1, "lcd 1 port");
        eq("NO WI-FI  USB OK", v.s().lcd2, "lcd 2 no wi-fi");
        eq(16, v.s().lcd2.length(), "fits the LCD");
        v.r.tick();
        eq("NO WI-FI  USB OK", v.s().lcd2, "stays while there is no address");
        v.link();   // 5초 뒤 IP 다시 찾기: 핫스팟에 붙음
        eq("VERSUS  :8080   ", v.s().lcd1, "lcd 1 port after the address");
        eq("192.168.43.23   ", v.s().lcd2, "lcd 2 ip after the address");
        v.r.eng.handle(GameEvent.netLink(v.r.t, 0, 8080));   // 와이파이가 다시 끊김
        eq("NO WI-FI  USB OK", v.s().lcd2, "back to no wi-fi");
    }

    /** 지시 비용, NO POWER, 같은 방 반복 ×2, 잘못된 방, 관전자, 기록 5개. */
    static void versusOrderCost() throws Exception {
        VsRig v = new VsRig(7);
        v.start();
        v.hideThief();
        eq(40, v.power(), "start power");
        int seq = v.vs().msgSeq;
        v.order("workroom");
        eq("OK", v.msgFor(HQ), "order OK");
        eq(seq + 1, v.vs().msgSeq, "msgSeq counts replies");
        eq(20, v.power(), "order costs 20");
        eq("[WORKROOM]", java.util.Arrays.toString(v.vs().orders), "order log");
        eq("workroom", v.vs().repeatRoom, "repeat room");
        check(v.vs().repeatLeft > GameConfig.VS_REPEAT_MS - 100, "repeat window: " + v.vs().repeatLeft);
        check(v.guard().ordered() && v.vs().guardOrdered, "guard ordered");
        eq(0, v.vs().guardIcon, "no icon for an order");
        eq(MapGuard.State.INVESTIGATE, v.guard().state, "walking to the point");
        v.order("workroom");
        eq("NO POWER", v.msgFor(HQ), "repeat costs 40 > 20");
        eq(20, v.power(), "nothing spent");
        eq(1, v.vs().orders.length, "refused order not logged");
        r(v).eng.vsPowerForTest(100);
        v.order("workroom");
        eq("OK", v.msgFor(HQ), "repeat with power");
        eq(60, v.power(), "repeat costs 40");
        v.order("storage");
        eq(40, v.power(), "another room costs 20");
        eq("storage", v.vs().repeatRoom, "repeat room follows the last order");
        // 반복 시간이 지나면 같은 방도 20
        v.run(GameConfig.VS_REPEAT_MS + 100);
        eq(null, v.vs().repeatRoom, "repeat window over");
        r(v).eng.vsPowerForTest(50);
        v.order("storage");
        eq(30, v.power(), "after VS_REPEAT_MS the same room costs 20 again");
        // 잘못된 방, 관전자
        v.cmd(NET_ORDER, 99, HQ);
        eq("NOT NOW", v.msgFor(HQ), "unknown room");
        int before = v.power();
        v.cmd(NET_ORDER, 0, SPY);
        eq("NOT HQ", v.msgFor(SPY), "spectator order refused");
        eq(null, v.msgFor(HQ), "the operator does not see the spectator's reply");
        eq(before, v.power(), "spectator spends nothing");
        // 기록은 새것부터 5개
        r(v).eng.vsPowerForTest(100);
        v.order("corridor"); v.order("vault"); v.order("workroom");
        String[] o = v.vs().orders;
        eq(5, o.length, "orders keep 5");
        eq("WORKROOM", o[0], "newest first");
        eq("VAULT", o[1], "vault is logged as VAULT");
        eq("CORRIDOR", o[2], "then corridor");
    }

    private static MapTest.MapRig r(VsRig v) { return v.r; }

    /** 지시 지점은 실제 좌표표에서 걸을 수 있고, 경비원이 실제로 가서 둘러본 뒤 순찰로 돌아간다 (문을 지나서). */
    static void versusOrderPoints() throws Exception {
        MapData m = MapTest.load();
        eq(VsState.ROOMS.length, GameConfig.VS_ORDER_POINTS.length, "one point per room");
        for (int i = 0; i < VsState.ROOMS.length; i++) {
            int[] p = GameConfig.VS_ORDER_POINTS[i];
            check(m.rooms.contains(VsState.ROOMS[i]), "room exists: " + VsState.ROOMS[i]);
            check(new NavGrid(m.in(VsState.ROOMS[i]), false).free(p[0], p[1]), "order point walkable: " + VsState.ROOMS[i]);
            check(new NavGrid(m.in(VsState.ROOMS[i]), true).free(p[0], p[1]), "order point walkable (keypad open): " + VsState.ROOMS[i]);
            eq(i, VsState.roomIndex(VsState.ROOMS[i]), "roomIndex");
        }
        eq(-1, VsState.roomIndex("garden"), "unknown room");
        check(new NavGrid(m.in("storage"), false).free(GameConfig.VS_KEYPAD_POINT[0], GameConfig.VS_KEYPAD_POINT[1]), "keypad point walkable");
        check(m.get("s_keypad").dist(GameConfig.VS_KEYPAD_POINT[0], GameConfig.VS_KEYPAD_POINT[1]) < 100, "keypad point is in front of the keypad door");

        String[] rooms = { "corridor", "workroom", "storage", "vault", "vault" };
        String[] expectRoom = { "corridor", "workroom", "storage", "storage", "vault" };
        int[][] expectPt = { GameConfig.VS_ORDER_POINTS[0], GameConfig.VS_ORDER_POINTS[1], GameConfig.VS_ORDER_POINTS[2],
                GameConfig.VS_KEYPAD_POINT, GameConfig.VS_ORDER_POINTS[3] };
        VsRig v = new VsRig(11);
        v.start();
        for (int k = 0; k < rooms.length; k++) {
            boolean open = k == 4;
            if (open) {   // 안쪽 문이 열린 판: 도둑은 작업실 구석에 숨김 (경비원은 복도 → 창고 → 안쪽 방)
                r(v).eng.openKeypadForTest();
                v.r.place("workroom", 650, 1050);
                v.r.cover(true);
            } else v.hideThief();
            v.guard().placeForTest("corridor", 400, 560, 90);
            r(v).eng.vsPowerForTest(100);
            v.order(rooms[k]);
            eq("OK", v.msgFor(HQ), "order " + rooms[k]);
            check(v.runUntil(MapGuard.State.LOOK, 60000), "reached the point: " + rooms[k] + (open ? " (open)" : ""));
            MapGuard g = v.guard();
            eq(expectRoom[k], g.room, "room of the point for " + rooms[k] + (open ? " (open)" : ""));
            float d = MapData.hypot(g.x - expectPt[k][0], g.y - expectPt[k][1]);
            check(d < 25, "at the point for " + rooms[k] + ": " + g.x + "," + g.y);
            check(g.ordered() && g.icon() == 0, "still ordered, no icon while looking");
            check(v.runUntil(MapGuard.State.RETURN, GameConfig.GUARD_LOOK_MS + 500), "looks around, then returns");
            check(!g.ordered(), "order done");
            check(v.runUntil(MapGuard.State.PATROL, 60000), "back on patrol after " + rooms[k]);
        }
    }

    /** ignore: 소음을 듣고 가는 중(INVESTIGATE·LOOK)에만. 순찰·지시·도둑을 보는 중이면 NOT NOW. */
    static void versusIgnore() throws Exception {
        VsRig v = new VsRig(13);
        v.start();
        v.hideThief();
        r(v).eng.vsPowerForTest(100);
        MapGuard g = v.guard();
        eq(MapGuard.State.PATROL, g.state, "patrolling");
        v.ignore();
        eq("NOT NOW", v.msgFor(HQ), "nothing to ignore on patrol");
        eq(100, v.power(), "free when refused");
        // 소음
        r(v).eng.noiseForTest(g.room, g.x + 60, g.y, GameConfig.DIAL_NOISE_PX);
        v.tick();
        check(g.noiseDriven() && g.icon() == 1, "heard a noise: '?'");
        v.ignore();
        eq("OK", v.msgFor(HQ), "ignore OK");
        eq(90, v.power(), "ignore costs 10");
        eq(MapGuard.State.RETURN, g.state, "back to patrol at once");
        eq(0, g.icon(), "no icon");
        eq("IGNORE", v.vs().orders[0], "ignore logged");
        // 둘러보는 중(LOOK)도 소음 때문이면 됨
        r(v).eng.noiseForTest(g.room, g.x + 30, g.y, GameConfig.DIAL_NOISE_PX);
        check(v.runUntil(MapGuard.State.LOOK, 10000), "came to look");
        v.ignore();
        eq("OK", v.msgFor(HQ), "ignore while looking");
        eq(MapGuard.State.RETURN, g.state, "returns");
        // 지시로 가는 중이면 NOT NOW
        v.order("storage");
        v.tick();
        v.ignore();
        eq("NOT NOW", v.msgFor(HQ), "an order is not a noise");
        check(g.ordered(), "order kept");
        // 소음은 지시보다 먼저 (평소 AI)
        r(v).eng.noiseForTest(g.room, g.x + 30, g.y, GameConfig.DIAL_NOISE_PX);
        check(!g.ordered() && g.noiseDriven(), "noise overrides the order");
        // 전력이 모자라면 NO POWER
        r(v).eng.vsPowerForTest(5);
        v.ignore();
        eq("NO POWER", v.msgFor(HQ), "no power");
        eq(MapGuard.State.INVESTIGATE, g.state, "still investigating");
        // 도둑을 보는 중이면 NOT NOW (지시도)
        r(v).eng.vsPowerForTest(100);
        v.r.cover(false);
        v.r.place("corridor", 400, 900);
        for (int i = 0; i < 3; i++) { g.placeForTest("corridor", 400, 720, 90); v.tick(); }
        check(g.seeing(), "sees the thief");
        r(v).eng.noiseForTest("corridor", 400, 760, GameConfig.DIAL_NOISE_PX);
        v.ignore();
        eq("NOT NOW", v.msgFor(HQ), "AI first while seeing");
        v.order("workroom");
        eq("NOT NOW", v.msgFor(HQ), "no orders while the guard sees the thief");
        eq(100, v.power(), "nothing spent");
        // 빛을 보고 가는 중('?')은 소음이 아님: 손전등을 끈 뒤에도 NOT NOW
        VsRig w = new VsRig(13);
        w.start();
        r(w).eng.vsPowerForTest(100);
        w.r.place("corridor", 400, 1150);
        for (int i = 0; i < (GameConfig.LIGHT_NOTICE_MS + 200) / GameConfig.ENGINE_TICK_MS; i++) { w.guard().placeForTest("corridor", 400, 560, 90); w.tick(); }
        check(w.guard().lightSeen(), "light noticed");
        w.r.cover(true);
        w.tick();
        check(!w.guard().lightSeen() && w.guard().state == MapGuard.State.INVESTIGATE && w.guard().icon() == 1, "walking to the last light, '?'");
        w.ignore();
        eq("NOT NOW", w.msgFor(HQ), "a light is not a noise");
        eq(100, w.power(), "nothing spent");
    }

    /** 진동 수만 모음. */
    private static List<String> vibs(MapTest.MapRig r, int from) {
        List<String> l = new ArrayList<String>();
        for (int i = from; i < r.sent.size(); i++) {
            OutputCmd c = r.sent.get(i);
            if (c.type == OutputCmd.Type.VIB_LEVEL || c.type == OutputCmd.Type.VIB_STOP || c.type == OutputCmd.Type.VIB_PATTERN || c.type == OutputCmd.Type.VIB_TICK)
                l.add(c.toString());
        }
        return l;
    }

    /** 작은 금고 화면에서 다이얼을 v에 둔 판. */
    private static VsRig atSmallSafe(int dialAt) throws Exception {
        VsRig v = new VsRig(31);
        v.start();
        v.park = true;
        v.r.place("workroom", 400, 380);   // 작은 금고 (340,275,120,70) 앞
        v.r.parkGuard();
        v.r.press(BTN_CENTER);
        eq(Mode.SAFE, v.s().mode, "small safe");
        int code = v.r.eng.lockForTest(0).code[0];
        v.r.dial(dialAt < 0 ? code : dialAt, 5);
        v.run(300);
        return v;
    }

    /** jam: 비용·쿨다운, 금고 화면 진동이 거리와 상관없는 엉터리가 되고 끝나면 되돌아옴, LCD는 어느 모드든 JAMMED. */
    static void versusJam() throws Exception {
        VsRig a = atSmallSafe(-1);                                     // 교란 없음, 정답 위
        int code = a.r.eng.lockForTest(0).code[0];
        VsRig b1 = atSmallSafe(-1), b2 = atSmallSafe(code > 50 ? code - 40 : code + 40);   // 교란, 정답 위 / 먼 곳
        String level = OutputCmd.vibLevel(VibProfile.P1.duty(0)).toString();
        check(vibs(a.r, 0).contains(level), "normal: continuous vibration on the number");
        eq(OutputCmd.vibTick(VibProfile.P1.tickMs(0), VibTuning.tickDuty()).toString(), String.valueOf(lastVib(a.r)), "then the dial tick");
        int ma = a.r.sent.size(), m1 = b1.r.sent.size(), m2 = b2.r.sent.size();
        b1.jam(); b2.jam();
        eq("OK", b1.msgFor(HQ), "jam OK");
        eq(GameConfig.VS_POWER_START - GameConfig.VS_JAM_COST, b1.power(), "jam costs 35");
        eq((long) GameConfig.VS_JAM_MS, b1.vs().jamLeft, "jam left");
        eq((long) GameConfig.VS_JAM_COOLDOWN_MS, b1.vs().jamCooldown, "cooldown from the start");
        eq((long) GameConfig.VS_JAM_MS, b1.s().vsJamLeftMs, "snapshot jam left");
        eq("JAM", b1.vs().orders[0], "jam logged");
        check(b1.s().lcd2.startsWith("!! JAMMED 5s"), "lcd jammed: " + b1.s().lcd2);
        a.run(1000); b1.run(1000); b2.run(1000);
        List<String> va = vibs(a.r, ma), v1 = vibs(b1.r, m1), v2 = vibs(b2.r, m2);
        eq(0, va.size(), "normal: nothing new while the dial rests: " + va);
        check(v1.size() >= 5, "jam: a new vibration every ~200 ms: " + v1);
        eq(v1, v2, "jam vibration does not depend on the dial distance");
        check(!v1.equals(va), "jam differs from the normal output");
        check(b1.s().lcd2.startsWith("!! JAMMED 4s"), "lcd counts down: " + b1.s().lcd2);
        b1.jam();
        eq("COOLDOWN", b1.msgFor(HQ), "cooldown");
        // 교란이 끝나면 평소 진동으로
        b1.run(GameConfig.VS_JAM_MS);
        b2.run(GameConfig.VS_JAM_MS);
        eq(0L, b1.vs().jamLeft, "jam over");
        eq(0L, b1.s().vsJamLeftMs, "snapshot jam over");
        eq(level, String.valueOf(lastVib(b1.r)), "back to the distance vibration on the number");
        eq(OutputCmd.vibStop().toString(), String.valueOf(lastVib(b2.r)), "back to silence far away");
        check(b1.s().lcd2.startsWith("SUS "), "lcd back to normal: " + b1.s().lcd2);
        // 쿨다운이 지나도 전력이 모자라면 NO POWER
        b1.run(GameConfig.VS_JAM_COOLDOWN_MS);
        eq(0L, b1.vs().jamCooldown, "cooldown over");
        b1.r.eng.vsPowerForTest(GameConfig.VS_JAM_COST - 1);
        b1.jam();
        eq("NO POWER", b1.msgFor(HQ), "no power");

        // 맵 화면에서는 진동을 건드리지 않지만 LCD에는 보임
        VsRig c = new VsRig(31);
        c.start();
        c.park = true;
        int mc = c.r.sent.size();
        c.jam();
        c.run(1000);
        eq(0, vibs(c.r, mc).size(), "no vibration on the map");
        check(c.s().lcd2.startsWith("!! JAMMED"), "lcd jammed on the map too: " + c.s().lcd2);
        // 금고 화면에 들어가면 바로 교란, 나오면 멈춤
        c.r.place("workroom", 400, 380);
        c.r.parkGuard();
        c.r.press(BTN_CENTER);
        eq(Mode.SAFE, c.s().mode, "into the safe while jammed");
        check(vibs(c.r, mc).size() >= 1, "jam starts at once in the safe");
        c.r.press(BTN_DOWN);
        eq(Mode.MAP, c.s().mode, "back to the map");
        eq(OutputCmd.vibStop().toString(), String.valueOf(lastVib(c.r)), "vibration stopped on leaving");
    }

    private static String lastVib(MapTest.MapRig r) {
        List<String> l = vibs(r, 0);
        return l.isEmpty() ? null : l.get(l.size() - 1);
    }

    /** 순찰 시계: PATROL로 순찰점에 닿았고 마지막으로 찍은 방과 다를 때만 +20 (한 바퀴에 4번, 판 시작은 첫 순찰점부터). */
    static void versusPunch() throws Exception {
        VsRig v = new VsRig(17);
        v.start();
        v.hideThief();
        r(v).eng.vsPowerForTest(0);
        List<String> punched = new ArrayList<String>();
        int last = 0;
        for (int i = 0; i < 46000 / GameConfig.ENGINE_TICK_MS; i++) {
            v.tick();
            int p = v.power();
            if (p != last) {
                eq(GameConfig.VS_PUNCH_POWER, p - last, "one punch at a time");
                eq(MapGuard.State.PATROL, v.guard().state, "punch only on patrol");
                punched.add(v.guard().room);
                last = p;
            }
            if (punched.size() >= 5) break;
        }
        // p1 복도 → p2 작업실 (p3 같은 방은 안 셈) → p4 복도 → p5 창고 (p6 같은 방) → p1 복도
        eq("[corridor, workroom, corridor, storage, corridor]", punched.toString(), "punch rooms");
        eq(100, v.power(), "five punches");
        // 상한
        v.run(15000);
        check(v.power() <= GameConfig.VS_POWER_MAX, "capped at max: " + v.power());
        // 지시로 간 방은 찍히지 않음 (RETURN으로 닿은 순찰점도)
        VsRig w = new VsRig(17);
        w.start();
        w.hideThief();
        r(w).eng.vsPowerForTest(20);
        w.order("storage");
        eq(0, w.power(), "spent on the order");
        check(w.runUntil(MapGuard.State.RETURN, 60000), "order done");
        eq(0, w.power(), "no punch while ordered");
    }

    /** 안개: 도둑 위치는 SEEN / LIGHT / ESCAPE 때만. */
    static void versusFog() throws Exception {
        VsRig v = new VsRig(19);
        v.start();
        eq(null, v.vs().thiefWhy, "hidden at the start");
        check(v.json(HQ).contains("\"thief\":null"), "thief null in the JSON");
        v.hideThief();
        v.run(2000);
        eq(null, v.vs().thiefWhy, "hidden in the dark, in another room");
        // 경비원이 봄
        v.r.cover(false);
        v.r.place("corridor", 400, 900);
        for (int i = 0; i < 3; i++) { v.guard().placeForTest("corridor", 400, 720, 90); v.tick(); }
        eq("SEEN", v.vs().thiefWhy, "seen");
        eq("corridor", v.vs().thiefRoom, "thief room");
        eq(400, v.vs().thiefX, "thief x"); eq(900, v.vs().thiefY, "thief y");
        check(v.json(HQ).contains("\"why\":\"SEEN\""), "why in the JSON");
        // 몸은 안 보이고 빛만 (590px, 손전등 켬)
        v.r.place("corridor", 400, 1150);
        for (int i = 0; i < (GameConfig.LIGHT_NOTICE_MS + 200) / GameConfig.ENGINE_TICK_MS; i++) { v.guard().placeForTest("corridor", 400, 560, 90); v.tick(); }
        check(!v.guard().seeing() && v.guard().lightSeen(), "light only");
        eq("LIGHT", v.vs().thiefWhy, "light noticed");
        // 손전등을 끄면 다시 안개
        v.r.cover(true);
        for (int i = 0; i < 3; i++) { v.guard().placeForTest("corridor", 400, 560, 90); v.tick(); }
        eq(null, v.vs().thiefWhy, "dark again");
    }

    /** 소음 고리: 모든 방, 위치는 VS_NOISE_BLUR_PX 안에서 소음마다 한 번 흐림 (판 시드). */
    static void versusNoiseBlur() throws Exception {
        VsRig v = new VsRig(23);
        v.start();
        v.hideThief();
        v.park = true;
        for (int i = 0; i < 40; i++) r(v).eng.noiseForTest("storage", 400, 700, GameConfig.BUMP_NOISE_PX);
        r(v).eng.noiseForTest("workroom", 10, 10, GameConfig.BUMP_NOISE_PX);   // 방 구석: 그림 밖으로 안 나감
        v.tick();
        VsState s = v.vs();
        eq(41, s.noiseCount, "all noises, every room");
        int moved = 0;
        for (int i = 0; i < 40; i++) {
            eq("storage", s.noiseRoom[i], "noise room");
            float d = MapData.hypot(s.noiseX[i] - 400, s.noiseY[i] - 700);
            check(d <= GameConfig.VS_NOISE_BLUR_PX + 1, "within the blur: " + d);
            if (d > 5) moved++;
            eq(GameConfig.BUMP_NOISE_PX, s.noiseR[i], "radius");
            check(s.noiseAge[i] >= 0 && s.noiseAge[i] < 0.2f, "fresh: " + s.noiseAge[i]);
        }
        check(moved > 30, "positions are blurred: " + moved);
        check(s.noiseX[40] >= 0 && s.noiseY[40] >= 0 && s.noiseX[40] <= 90 && s.noiseY[40] <= 90, "clamped inside the room");
        v.tick();
        VsState s2 = v.vs();
        for (int i = 0; i < 41; i++) check(s2.noiseX[i] == s.noiseX[i] && s2.noiseY[i] == s.noiseY[i], "blur fixed per noise");
        check(s2.noiseAge[0] > s.noiseAge[0], "ageing");
        v.run(GameConfig.NOISE_SHOW_MS + 100);
        eq(0, v.vs().noiseCount, "gone after NOISE_SHOW_MS");
        // 같은 시드면 같은 흐림
        VsRig w = new VsRig(23);
        w.start();
        w.hideThief();
        w.park = true;
        for (int i = 0; i < 40; i++) r(w).eng.noiseForTest("storage", 400, 700, GameConfig.BUMP_NOISE_PX);
        r(w).eng.noiseForTest("workroom", 10, 10, GameConfig.BUMP_NOISE_PX);
        w.tick();
        eq(java.util.Arrays.toString(s.noiseX), java.util.Arrays.toString(w.vs().noiseX), "deterministic blur x");
        eq(java.util.Arrays.toString(s.noiseY), java.util.Arrays.toString(w.vs().noiseY), "deterministic blur y");
    }

    /** 연결: 신호가 VS_LINK_TIMEOUT_MS 없으면 LOST, 다시 붙기, 관전자 NOT HQ, 나가기. */
    static void versusLink() throws Exception {
        VsRig v = new VsRig(29);
        v.keepAlive = false;
        v.r.tick();
        v.link();
        eq("TITLE", v.vs().phase, "server open at the title");
        eq(VsState.LINK_WAITING, v.vs().link, "waiting");
        v.join(HQ);
        eq(VsState.LINK_CONNECTED, v.vs().link, "connected");
        int seq = v.vs().msgSeq;
        v.join(SPY);
        eq("NOT HQ", v.msgFor(SPY), "second phone is a spectator");
        eq(HQ, v.vs().operator, "operator kept");
        eq(seq + 1, v.vs().msgSeq, "same msgSeq for everyone");
        check(v.json(HQ).contains("\"msg\":null") && v.json(SPY).contains("\"msg\":\"NOT HQ\""), "reply only to its phone");
        v.cmd(NET_JAM, 0, SPY);
        eq("NOT HQ", v.msgFor(SPY), "spectator command");
        v.cmd(NET_JAM, 0, HQ);
        eq("NOT NOW", v.msgFor(HQ), "commands only while playing");
        v.run(GameConfig.VS_LINK_TIMEOUT_MS - 200);
        eq(VsState.LINK_CONNECTED, v.vs().link, "still connected");
        v.run(400);
        eq(VsState.LINK_LOST, v.vs().link, "lost after the timeout");
        v.cmd(NET_ALIVE, 0, HQ);
        eq(VsState.LINK_CONNECTED, v.vs().link, "the same phone's signal brings it back");
        v.run(GameConfig.VS_LINK_TIMEOUT_MS + 100);
        eq(VsState.LINK_LOST, v.vs().link, "lost again");
        v.join(SPY);
        eq(SPY, v.vs().operator, "a join while LOST takes over");
        eq("OK", v.msgFor(SPY), "new HQ");
        eq(VsState.LINK_CONNECTED, v.vs().link, "connected");
        int s2 = v.vs().msgSeq;
        v.cmd(NET_ALIVE, 0, HQ);
        eq(s2, v.vs().msgSeq, "old phone's ALIVE is ignored");
        v.join(HQ);
        eq("NOT HQ", v.msgFor(HQ), "old phone is a spectator now");
        v.cmd(NET_LEAVE, 0, SPY);
        eq(0, v.vs().operator, "operator left");
        eq(VsState.LINK_WAITING, v.vs().link, "waiting again");
        v.join(HQ);
        eq(HQ, v.vs().operator, "the first phone joins again");

        // 판 중에 끊김: AI만으로 계속, 보드에 HQ OFFLINE, 같은 폰이 다시 붙음
        VsRig g = new VsRig(29);
        g.start();
        g.hideThief();
        g.keepAlive = false;
        g.run(GameConfig.VS_LINK_TIMEOUT_MS + 200);
        eq(VsState.LINK_LOST, g.vs().link, "lost in game");
        eq("HQ OFFLINE", g.s().toast, "board toast");
        eq(Phase.PLAYING, g.s().phase, "the game goes on");
        g.join(HQ);
        eq(VsState.LINK_CONNECTED, g.vs().link, "rejoined");
        eq(HQ, g.vs().operator, "same HQ");
        // ALIVE가 오면 끊기지 않음
        g.keepAlive = true;
        g.run(10000);
        eq(VsState.LINK_CONNECTED, g.vs().link, "kept alive");
    }

    /** 무전 도청 (§4.5): 순찰 경로와 함께 최근 지시 2개. 도청한 뒤 들어온 지시도 그 시간 안이면 반영. */
    static void versusHqIntercept() throws Exception {
        VsRig v = new VsRig(9);
        v.start();
        v.park = true;
        v.r.cover(true);
        r(v).eng.vsPowerForTest(100);
        v.order("workroom");
        v.jam();
        eq("[JAM, WORKROOM]", java.util.Arrays.toString(v.vs().orders), "two orders");
        eq(null, v.s().vsHq, "nothing before the intercept");
        v.r.place("corridor", 175, 450);   // 경비원 책상 앞
        v.r.parkGuard();
        v.r.press(BTN_CENTER);
        eq(Mode.RADIO, v.s().mode, "radio");
        v.r.dial(r(v).eng.radioTargetForTest() + 1, 5);
        v.run(900);
        eq(Mode.MAP, v.s().mode, "received");
        check(v.s().patrolSegs != null, "patrol route shown");
        eq("HQ> JAM, WORKROOM", v.s().vsHq, "last two orders, newest first");
        v.order("storage");
        eq("HQ> STORAGE, JAM", v.s().vsHq, "updated while shown");
        v.run(GameConfig.PATROL_SHOW_MS + 100);
        eq(null, v.s().vsHq, "hidden after PATROL_SHOW_MS");
        // 보통 판에는 없음
        MapTest.MapRig n = new MapTest.MapRig(9);
        n.startMap(Difficulty.EASY);
        check(!n.s().versus && n.s().vs == null && n.s().vsHq == null && n.s().vsJamLeftMs == 0, "no versus fields in a normal game");
    }

    /** 대전 결과: ESCAPE 중 도둑 위치, 명령은 NOT NOW, 랭킹에 안 넣음, outcome, 타이틀로 나가면 phase TITLE (나머지는 마지막 값). */
    static void versusResult() throws Exception {
        VsRig v = new VsRig(21);
        v.start();
        MapTest.MapRig r = v.r;
        r.place("storage", 400, 300);
        r.parkGuard();
        r.press(BTN_CENTER);
        for (int k : r.eng.lockForTest(1).code) r.press(k);
        v.run(GameConfig.OPENING_MS + 100);
        check(r.s().keypadOpen, "keypad open");
        r.place("vault", 400, 410);
        r.parkGuard();
        r.press(BTN_CENTER);
        r.openMainSafe();
        v.run(GameConfig.MAIN_OPENING_MS);
        eq(Phase.ESCAPE, v.s().phase, "escape");
        eq("ESCAPE", v.vs().phase, "phone sees ESCAPE");
        eq("ESCAPE", v.vs().thiefWhy, "thief shown while escaping");
        v.order("corridor");
        eq("NOT NOW", v.msgFor(HQ), "no orders during the escape");
        r.place("corridor", 400, 1180);
        r.parkGuard();
        r.hold(BTN_DOWN, 300);
        eq(Outcome.CLEAR, v.s().outcome, "thief wins");
        r.skipEnding();
        eq(Phase.RESULT, v.s().phase, "result");
        check(v.s().versus, "result still versus (THIEF WINS / HQ WINS)");
        eq("VERSUS", v.s().recordCat, "a thief's escape goes to the VERSUS table");
        eq(GameEngine.POST_OFFLINE, v.s().post, "no ticket in the test: offline run, not asked");
        eq("CLEAR", v.vs().outcome, "outcome on the phone");
        eq("RESULT", v.vs().phase, "phase RESULT");
        eq("THIEF WINS      ", v.s().lcd1, "lcd: thief wins");
        r.press(BTN_CENTER);
        eq(Phase.TITLE, v.s().phase, "title");
        check(!v.s().versus, "versus over");
        eq("TITLE", v.vs().phase, "phone sees TITLE");
        eq("CLEAR", v.vs().outcome, "last values kept");

        // 시간 초과 = 관제사 승
        VsRig t = new VsRig(27);
        t.start();
        t.hideThief();
        t.park = true;
        for (int i = 0; i < 400 && t.s().phase == Phase.PLAYING; i++) t.run(1000);
        eq(Outcome.TIMEOUT, t.s().outcome, "timeout");
        eq("TIMEOUT", t.vs().outcome, "HQ wins by timeout");
        eq(0L, t.vs().timeLeft, "no time left");
        check(t.s().versus && t.s().post == GameEngine.POST_NONE, "HQ win: nothing to post");
        t.run(GameConfig.ENDING_INPUT_GUARD_MS + 100);
        t.r.press(BTN_DOWN);
        eq(Phase.RESULT, t.s().phase, "result");
        eq("HQ WINS         ", t.s().lcd1, "lcd: HQ wins");
    }

    /** toJson: 올바른 JSON이고 §5.3의 키를 그 순서로 모두 담음. 같은 시드·입력이면 같은 글. */
    static void versusJson() throws Exception {
        String[] keys = { "v", "phase", "you", "operator", "link", "timeLeft", "timeLimit", "escapeLeft", "suspicion", "power", "powerMax",
                "cost", "repeatRoom", "repeatLeft", "jamLeft", "jamCooldown", "guard", "view", "noises", "thief", "orders", "msg", "msgSeq", "outcome" };
        // 문자열 이스케이프
        StringBuilder e = new StringBuilder();
        String nasty = "a\"b\\c\nd\te\u0001fé한/";
        VsState.str(e, nasty);
        eq(nasty, Json.parse(e.toString()), "string round trip");
        StringBuilder f = new StringBuilder();
        VsState.frac(f, 0.3f); f.append(' '); VsState.frac(f, 1f); f.append(' '); VsState.frac(f, 0.004f);
        eq("0.30 1.00 0.00", f.toString(), "fractions");

        List<String> runA = scenario(), runB = scenario();
        eq(runA.size(), runB.size(), "same length");
        for (int i = 0; i < runA.size(); i++) eq(runA.get(i), runB.get(i), "same JSON at step " + i);
        for (String js : runA) {
            Object o = Json.parse(js);
            check(o instanceof Map, "object");
            @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) o;
            eq(java.util.Arrays.asList(keys), new ArrayList<String>(m.keySet()), "keys in order");
            eq(1L, m.get("v"), "v");
            check(Long.valueOf(HQ).equals(m.get("you")) || Long.valueOf(SPY).equals(m.get("you")), "you");
            if (Long.valueOf(SPY).equals(m.get("you"))) eq(null, m.get("msg"), "a spectator does not see HQ's reply");
            Map<?, ?> cost = (Map<?, ?>) m.get("cost");
            eq("[order, jam, ignore]", cost.keySet().toString(), "cost keys");
            eq((long) GameConfig.VS_ORDER_COST, cost.get("order"), "order cost");
            Map<?, ?> g = (Map<?, ?>) m.get("guard");
            eq("[room, x, y, dir, state, icon, ordered]", g.keySet().toString(), "guard keys");
            check(g.get("ordered") instanceof Boolean, "ordered is a boolean");
            long dir = (Long) g.get("dir");
            check(dir >= 0 && dir < 360, "dir 0..359: " + dir);
            eq("[dist, angle]", ((Map<?, ?>) m.get("view")).keySet().toString(), "view keys");
            for (Object n : (List<?>) m.get("noises")) {
                eq("[room, x, y, r, age]", ((Map<?, ?>) n).keySet().toString(), "noise keys");
                Object age = ((Map<?, ?>) n).get("age");
                check(age instanceof Double && (Double) age >= 0 && (Double) age <= 1, "age 0..1: " + age);
            }
            Object th = m.get("thief");
            if (th != null) eq("[room, x, y, why]", ((Map<?, ?>) th).keySet().toString(), "thief keys");
            for (Object s : (List<?>) m.get("orders")) check(s instanceof String, "orders are strings");
            check(m.get("msg") == null || m.get("msg") instanceof String, "msg");
        }
        // 시나리오 중간에 도둑·소음·지시·반복·교란이 실제로 다 나왔는지
        String all = runA.toString();
        check(all.contains("\"why\":\"SEEN\"") && all.contains("\"age\":") && all.contains("\"orders\":[\"JAM\",\"WORKROOM\"]")
                && all.contains("\"repeatRoom\":\"workroom\"") && all.contains("\"jamLeft\":5000") && all.contains("\"phase\":\"LOBBY\"")
                && all.contains("\"phase\":\"TITLE\"") && all.contains("\"ordered\":true"), "scenario covers the fields");
    }

    /** JSON 시험용 판: LOBBY → 지시·교란·소음·들킴 → 타이틀. 틱마다 관제사에게 보낼 JSON. */
    private static List<String> scenario() throws Exception {
        List<String> out = new ArrayList<String>();
        VsRig v = new VsRig(37);
        v.r.tick();
        v.link();
        out.add(v.json(HQ));
        v.toLobby();
        out.add(v.json(HQ));
        v.join(HQ);
        v.r.press(BTN_CENTER);
        out.add(v.json(HQ));
        v.run(GameConfig.READY_MS + 100);
        eq(Phase.PLAYING, v.s().phase, "playing");
        v.hideThief();
        r(v).eng.vsPowerForTest(100);
        v.order("workroom");
        out.add(v.json(HQ));
        v.jam();
        out.add(v.json(HQ));
        for (int i = 0; i < 40; i++) { v.tick(); out.add(v.json(HQ)); }
        r(v).eng.noiseForTest("corridor", 400, 700, GameConfig.DIAL_NOISE_PX);
        v.tick();
        out.add(v.json(HQ));
        v.r.cover(false);
        v.r.place("corridor", 400, 900);
        for (int i = 0; i < 3; i++) { v.guard().placeForTest("corridor", 400, 720, 90); v.tick(); out.add(v.json(HQ)); }
        out.add(v.json(SPY));
        v.r.eng.handle(GameEvent.touch(v.r.t, GameEvent.TOUCH_PAUSE));
        eq(Phase.PAUSED, v.s().phase, "paused");
        out.add(v.json(HQ));
        v.r.press(BTN_LEFT);
        eq(Phase.TITLE, v.s().phase, "title");
        out.add(v.json(HQ));
        return out;
    }

    // ------------------------------------------------------------------
    // 작은 JSON 읽기 (검사용): 틀리면 예외. 객체 = LinkedHashMap (키 순서 유지, 중복 키 금지), 수 = Long 또는 Double
    // ------------------------------------------------------------------

    static final class Json {
        private final String s;
        private int i;
        private Json(String s) { this.s = s; }

        static Object parse(String s) {
            Json j = new Json(s);
            j.ws();
            Object v = j.value();
            j.ws();
            if (j.i != s.length()) throw j.err("trailing text");
            return v;
        }

        private RuntimeException err(String m) { return new IllegalArgumentException(m + " at " + i + " in " + s); }
        private void ws() { while (i < s.length() && " \t\r\n".indexOf(s.charAt(i)) >= 0) i++; }
        private char peek() { if (i >= s.length()) throw err("end"); return s.charAt(i); }
        private void expect(char c) { if (peek() != c) throw err("expected " + c); i++; }

        private Object value() {
            char c = peek();
            if (c == '{') return obj();
            if (c == '[') return arr();
            if (c == '"') return str();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            return num();
        }

        private Map<String, Object> obj() {
            expect('{');
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            ws();
            if (peek() == '}') { i++; return m; }
            while (true) {
                ws();
                String k = str();
                if (m.containsKey(k)) throw err("duplicate key " + k);
                ws(); expect(':'); ws();
                m.put(k, value());
                ws();
                if (peek() == ',') { i++; continue; }
                expect('}');
                return m;
            }
        }

        private List<Object> arr() {
            expect('[');
            List<Object> l = new ArrayList<Object>();
            ws();
            if (peek() == ']') { i++; return l; }
            while (true) {
                ws();
                l.add(value());
                ws();
                if (peek() == ',') { i++; continue; }
                expect(']');
                return l;
            }
        }

        private String str() {
            expect('"');
            StringBuilder b = new StringBuilder();
            while (true) {
                char c = peek(); i++;
                if (c == '"') return b.toString();
                if (c < 0x20) throw err("control char in string");
                if (c != '\\') { b.append(c); continue; }
                char e = peek(); i++;
                switch (e) {
                    case '"': case '\\': case '/': b.append(e); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'u':
                        if (i + 4 > s.length()) throw err("short \\u");
                        b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: throw err("bad escape");
                }
            }
        }

        private Object num() {
            int st = i;
            if (peek() == '-') i++;
            if (peek() == '0') i++;
            else if (peek() >= '1' && peek() <= '9') { while (i < s.length() && Character.isDigit(s.charAt(i))) i++; }
            else throw err("bad value");
            boolean real = false;
            if (i < s.length() && s.charAt(i) == '.') {
                real = true; i++;
                if (!Character.isDigit(peek())) throw err("bad fraction");
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                real = true; i++;
                if (peek() == '+' || peek() == '-') i++;
                if (!Character.isDigit(peek())) throw err("bad exponent");
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
            String t = s.substring(st, i);
            return real ? (Object) Double.valueOf(t) : (Object) Long.valueOf(t);
        }
    }
}
