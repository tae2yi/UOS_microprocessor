package uos.silentdial.core;

import java.util.ArrayList;
import java.util.List;

import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;

import static uos.silentdial.core.Types.*;

/**
 * PC에서 도는 규칙 테스트 (JUnit 없이). app/test.sh가 컴파일해 실행한다.
 * 장치·안드로이드 없이 GameEngine에 이벤트를 넣고 출력 명령과 스냅샷을 확인한다.
 */
public final class CoreTest {
    private static int passed, failed;

    public static void main(String[] args) {
        run("dialFilter", CoreTest::dialFilter);
        run("dialSpeedSteady", CoreTest::dialSpeedSteady);
        run("pullRateLimited", CoreTest::pullRateLimited);
        run("lightDetector", CoreTest::lightDetector);
        run("breathDetector", CoreTest::breathDetector);
        run("cycleGuard", CoreTest::cycleGuard);
        run("recordRules", CoreTest::recordRules);
        run("bootProgress", CoreTest::bootProgress);
        run("vibProfile", CoreTest::vibProfile);
        run("menuToPlaying", CoreTest::menuToPlaying);
        run("clearAllSafes", CoreTest::clearAllSafes);
        run("wrongAndCancel", CoreTest::wrongAndCancel);
        run("watchViolation", CoreTest::watchViolation);
        run("breathHint", CoreTest::breathHint);
        run("noStethoscope", CoreTest::noStethoscope);
        run("longPressPause", CoreTest::longPressPause);
        run("timeout", CoreTest::timeout);
        run("caughtBySuspicion", CoreTest::caughtBySuspicion);
        run("safesOnlyNotPosted", CoreTest::safesOnlyNotPosted);
        run("deterministicSeed", CoreTest::deterministicSeed);
        run("mapData", MapTest::mapData);
        run("mapCamera", MapTest::mapCamera);
        run("navGrid", MapTest::navGrid);
        run("guardPatrol", MapTest::guardPatrol);
        run("guardSight", MapTest::guardSight);
        run("guardNoticesLight", MapTest::guardNoticesLight);
        run("lightNoticeSuspicion", MapTest::lightNoticeSuspicion);
        run("guardHears", MapTest::guardHears);
        run("walkAndCollide", MapTest::walkAndCollide);
        run("holdToWalk", MapTest::holdToWalk);
        run("longCenterGoesBack", MapTest::longCenterGoesBack);
        run("doors", MapTest::doors);
        run("inspectDust", MapTest::inspectDust);
        run("inspectClean", MapTest::inspectClean);
        run("keypad", MapTest::keypad);
        run("keypadIdle", MapTest::keypadIdle);
        run("smallSafe", MapTest::smallSafe);
        run("radio", MapTest::radio);
        run("seenRaisesSuspicion", MapTest::seenRaisesSuspicion);
        run("escapeAndClear", MapTest::escapeAndClear);
        run("escapeCaught", MapTest::escapeCaught);
        run("hintsByDifficulty", MapTest::hintsByDifficulty);
        run("titleMenuHasDemo", MapTest::titleMenuHasDemo);
        run("howToPages", MapTest::howToPages);
        run("leaderboardPost", MapTest::leaderboardPost);
        run("leaderboardDeclineAndOffline", MapTest::leaderboardDeclineAndOffline);
        run("recordsScreen", MapTest::recordsScreen);
        run("difficultyTable", MapTest::difficultyTable);
        run("twoGuardsOnHard", MapTest::twoGuardsOnHard);
        run("demoScenario", MapTest::demoScenario);
        run("demoIntro", MapTest::demoIntro);
        run("demoUsesEveryDevice", MapTest::demoUsesEveryDevice);
        run("demoDeterministic", MapTest::demoDeterministic);
        run("demoOneNumberSafe", MapTest::demoOneNumberSafe);
        run("demoCanBeCaught", MapTest::demoCanBeCaught);
        run("demoIsForgiving", MapTest::demoIsForgiving);
        run("demoVisitSpotsTheLight", MapTest::demoVisitSpotsTheLight);
        run("mapDeterministic", MapTest::mapDeterministic);
        run("guardVerticalSpeed", MapTest::guardVerticalSpeed);
        run("pauseKeepsTimers", MapTest::pauseKeepsTimers);
        run("leaveSafeDoesNotWalk", MapTest::leaveSafeDoesNotWalk);
        run("breathWait", MapTest::breathWait);
        run("presentationFields", MapTest::presentationFields);
        run("introShots", MapTest::introShots);
        run("drillBands", MapTest::drillBands);
        run("drillOverheat", MapTest::drillOverheat);
        run("drillBlurRate", MapTest::drillBlurRate);
        run("drillRelease", MapTest::drillRelease);
        run("glassOnHard", MapTest::glassOnHard);
        run("brushAlternative", MapTest::brushAlternative);
        run("pickWires", MapTest::pickWires);
        run("stageWatch", MapTest::stageWatch);
        run("stagePersistence", MapTest::stagePersistence);
        run("endingFlow", MapTest::endingFlow);
        run("versusLobby", VersusTest::versusLobby);
        run("versusLobbyNoWifi", VersusTest::versusLobbyNoWifi);
        run("versusOrderCost", VersusTest::versusOrderCost);
        run("versusOrderPoints", VersusTest::versusOrderPoints);
        run("versusIgnore", VersusTest::versusIgnore);
        run("versusJam", VersusTest::versusJam);
        run("versusPunch", VersusTest::versusPunch);
        run("versusFog", VersusTest::versusFog);
        run("versusNoiseBlur", VersusTest::versusNoiseBlur);
        run("versusLink", VersusTest::versusLink);
        run("versusHqIntercept", VersusTest::versusHqIntercept);
        run("versusResult", VersusTest::versusResult);
        run("versusRouteRules", VersusTest::versusRouteRules);
        run("versusRouteGuard", VersusTest::versusRouteGuard);
        run("versusRouteInPlay", VersusTest::versusRouteInPlay);
        run("versusJson", VersusTest::versusJson);
        run("vibTuning", CoreTest::vibTuning);
        run("vibExampleFile", CoreTest::vibExampleFile);
        run("dialLab", CoreTest::dialLab);
        run("dialFastHides", CoreTest::dialFastHides);
        run("audioHelpers", AudioTest::audioHelpers);
        run("audioMenu", AudioTest::audioMenu);
        run("audioSafesOnly", AudioTest::audioSafesOnly);
        run("audioResults", AudioTest::audioResults);
        run("audioWalk", AudioTest::audioWalk);
        run("audioGuard", AudioTest::audioGuard);
        run("audioInspect", AudioTest::audioInspect);
        run("audioKeypad", AudioTest::audioKeypad);
        run("audioRadio", AudioTest::audioRadio);
        run("audioEscape", AudioTest::audioEscape);
        run("audioSecondGuard", AudioTest::audioSecondGuard);
        run("audioDemo", AudioTest::audioDemo);
        run("audioMainSafe", AudioTest::audioMainSafe);
        run("audioEnding", AudioTest::audioEnding);
        run("audioLobby", AudioTest::audioLobby);
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    interface Body { void run() throws Exception; }

    private static void run(String name, Body b) {
        try { b.run(); passed++; System.out.println("ok   " + name); }
        catch (Throwable t) { failed++; System.out.println("FAIL " + name + ": " + t); t.printStackTrace(System.out); }
    }

    static void check(boolean c, String msg) { if (!c) throw new AssertionError(msg); }
    static void eq(Object exp, Object act, String msg) {
        if (exp == null ? act != null : !exp.equals(act)) throw new AssertionError(msg + ": expected " + exp + " got " + act);
    }

    // ------------------------------------------------------------------
    // 시험 장치
    // ------------------------------------------------------------------

    static final class Rig implements OutputCmd.Sink, GameEngine.Host {
        final List<OutputCmd> sent = new ArrayList<OutputCmd>();
        final List<Boolean> calib = new ArrayList<Boolean>();
        final GameEngine eng;
        long t = 1000;
        boolean kernel;

        Rig(long seed, Leaderboard b) { eng = new GameEngine(this, this, seed, b); }
        Rig() { this(42, null); }

        public void send(OutputCmd c) { sent.add(c); }
        public void calibrateLight(boolean begin) { calib.add(begin); }

        RenderSnapshot s() { return eng.snapshot(); }
        void tick() { t += GameConfig.ENGINE_TICK_MS; eng.handle(GameEvent.tick(t)); }
        void ticks(long ms) { for (long k = 0; k < ms; k += GameConfig.ENGINE_TICK_MS) tick(); }
        void press(int id) {
            eng.handle(GameEvent.button(t, id, true, kernel));
            if (kernel) { t += 80; eng.handle(GameEvent.button(t, id, false, true)); }
        }
        /** 다이얼을 천천히(소음 없이) 목표까지. */
        void dialTo(int v) { t += 200; eng.handle(GameEvent.dial(t, v, 5f)); }
        void cover(boolean c) { eng.handle(GameEvent.light(t, c, c ? 500 : 3400)); }
        int count(OutputCmd.Type type) { int n = 0; for (OutputCmd c : sent) if (c.type == type) n++; return n; }
        boolean sound(Types.Sound snd) { for (OutputCmd c : sent) if (c.type == OutputCmd.Type.PIEZO && c.sound == snd) return true; return false; }

        /** TITLE → 시작 → 난이도 → INTRO → READY → PLAYING */
        void startGame(Types.Difficulty d) {
            tick();                                   // BOOT → TITLE
            eq(Phase.TITLE, s().phase, "title");
            press(BTN_CENTER);                        // 시작
            eq(Phase.DIFFICULTY, s().phase, "difficulty");
            while (Types.Difficulty.values()[s().menuIndex] != d) press(BTN_DOWN);
            press(BTN_CENTER);
            eq(Phase.INTRO, s().phase, "intro");
            press(BTN_DOWN);                          // 인트로 건너뛰기
            eq(Phase.READY, s().phase, "ready");
            ticks(GameConfig.READY_MS + 100);
            eq(Phase.PLAYING, s().phase, "playing");
        }

        int code(int lock, int digit) { return eng.lockForTest(lock).code[digit]; }

        /** 지금 금고의 지금 숫자를 맞추고 확정. */
        void solveDigit() { dialTo(code(s().lockIndex, s().digitIndex)); press(BTN_CENTER); }

        /** 감시 구간을 피하도록 경비원 시계를 주기 시작으로. */
        void calmGuard() { eng.guardForTest().reset(); }
    }

    // ------------------------------------------------------------------
    // 센서 판정
    // ------------------------------------------------------------------

    static void dialFilter() {
        Sensors.DialFilter f = new Sensors.DialFilter();
        check(f.feed(GameConfig.VR_RAW_MIN, 0), "first value reported");
        eq(0, f.value(), "min → 0");
        // 이동평균이 차도록 같은 값을 여러 번
        for (int i = 1; i <= 8; i++) f.feed(GameConfig.VR_RAW_MAX, i * 20);
        eq(GameConfig.DIAL_MAX, f.value(), "max → DIAL_MAX");
        check(f.speed() > 0, "speed measured");
        // 칸 경계 근처 작은 떨림은 무시 (히스테리시스)
        float span = (GameConfig.VR_RAW_MAX - GameConfig.VR_RAW_MIN) / (float) GameConfig.DIAL_MAX;
        int mid = Math.round(GameConfig.VR_RAW_MIN + 50.5f * span);
        Sensors.DialFilter g = new Sensors.DialFilter();
        for (int i = 0; i < 4; i++) g.feed(mid, i);
        int v = g.value();
        boolean changed = false;
        for (int i = 0; i < 20; i++) changed |= g.feed(mid + (i % 2 == 0 ? 3 : -3), 100 + i);
        check(!changed, "no flicker at boundary");
        eq(v, g.value(), "value stable");
    }

    /** #31: 일정한 속도로 돌릴 때 속도 값이 끊기지 않아 기준(40)이 의도대로 동작. VR 노이즈 표준편차 1.9 (실측). */
    static void dialSpeedSteady() {
        eq(0, noisyFraction(25), "25 cells/s never noise");
        eq(0, noisyFraction(30), "30 cells/s never noise (was 35%)");
        int f35 = noisyFraction(35);
        check(f35 < 5, "35 cells/s almost never noise: " + f35 + "%");
        int f60 = noisyFraction(60);
        check(f60 > 90, "60 cells/s is noise: " + f60 + "%");
    }

    /** 일정 속도로 10초 돌릴 때 소음(속도 > NOISE_SPEED)으로 잡힌 숫자 변화의 % (처음 0.3초 제외). */
    private static int noisyFraction(float cellsPerSec) {
        java.util.Random r = new java.util.Random(5);
        Sensors.DialFilter f = new Sensors.DialFilter();
        float span = (GameConfig.VR_RAW_MAX - GameConfig.VR_RAW_MIN) / (float) GameConfig.DIAL_MAX;
        int changes = 0, noisy = 0;
        for (int t = 0; t <= 10000; t += GameConfig.DIAL_POLL_MS) {
            float pos = 5 + cellsPerSec * t / 1000f;
            if (pos > 94) pos = 94 - (pos - 94);   // 끝에서 되돌아옴
            if (pos < 5) pos = 5;
            int raw = Math.round(GameConfig.VR_RAW_MIN + pos * span + (float) r.nextGaussian() * 1.9f);
            if (f.feed(raw, t) && t > 300) { changes++; if (f.speed() > GameConfig.NOISE_SPEED) noisy++; }
        }
        return changes == 0 ? 0 : noisy * 100 / changes;
    }

    /** #31: 금고만 버전에서 빠른 회전 이벤트가 몰려도 순찰 당김은 DIAL_NOISE_COOLDOWN_MS마다 1번. */
    static void pullRateLimited() {
        Rig r = new Rig();
        r.startGame(Types.Difficulty.EASY);
        r.calmGuard();
        long before = r.eng.guardForTest().timeInCycle();
        for (int i = 0; i < 20; i++) { r.t += 50; r.eng.handle(GameEvent.dial(r.t, 10 + i * 3, 60f)); }   // 1초 동안 20번
        long pulled = r.eng.guardForTest().timeInCycle() - before;
        check(pulled <= 2 * GameConfig.CYCLE_GUARD_PULL_MS && pulled > 0, "at most 2 pulls in 1 s: " + pulled);
    }

    static void lightDetector() {
        Sensors.LightDetector d = new Sensors.LightDetector();
        d.startCalibration();
        for (int i = 0; i < 10; i++) d.feed(3450);
        d.endCalibration();
        check(Math.abs(d.bright() - 3450) < 1, "bright baseline");
        check(!d.feed(3140), "hand shadow is not cover");
        check(d.feed(1800), "covered below 0.6");
        check(d.covered(), "covered state");
        check(!d.feed(2500), "between thresholds keeps covered");
        check(d.feed(3000), "exposed above 0.8");
        check(!d.covered(), "exposed state");
    }

    static void breathDetector() {
        Sensors.BreathDetector b = new Sensors.BreathDetector(GameConfig.CLIMATE_POLL_MS);
        for (int i = 0; i < 20; i++) check(!b.feed(40f), "steady air");
        check(b.feed(55f), "breath detected");
        check(!b.feed(70f), "not re-detected while high");
        check(!b.armed(), "disarmed");
        for (int i = 0; i < 5; i++) b.feed(45f);   // 기준선 + 8 아래로
        check(b.armed(), "re-armed");
        check(b.feed(60f), "second breath");
    }

    static void cycleGuard() {
        CycleGuard g = new CycleGuard();
        eq(0, g.level(), "start quiet");
        eq(1, g.tick(8000), "level 1 at 8s");
        g.setTimeForTest(25950);
        eq(4, g.tick(100), "watch at 26s");
        check(g.watching(), "watching");
        check(!g.canViolate(), "grace period");
        g.tick(GameConfig.WATCH_GRACE_MS);
        check(g.canViolate(), "after grace");
        g.markViolated();
        check(!g.canViolate(), "only once per watch");
        eq(0, g.tick(3000), "next cycle quiet");
        // 당기기는 단계 3 전까지만
        g.reset(); g.pull();
        eq(GameConfig.CYCLE_GUARD_PULL_MS, g.timeInCycle(), "pulled");
        g.setTimeForTest(GameConfig.CYCLE_GUARD_STEPS_MS[2] - 50); g.pull();
        eq(GameConfig.CYCLE_GUARD_STEPS_MS[2], g.timeInCycle(), "pull stops at level 3");
        g.pull();
        eq(GameConfig.CYCLE_GUARD_STEPS_MS[2], g.timeInCycle(), "no pull at level 3");
    }

    /**
     * 온라인 기록 규칙 (web-server/PLAN.md §4): 서버 테스트와 같은 web-server/tests/vectors.json으로 점수식·닉네임·서명이 서버와 같은지,
     * 그리고 Record.toJson이 서버가 읽는 필드를 다 넣는지.
     */
    static void recordRules() throws Exception {
        java.io.File f = new java.io.File("../web-server/tests/vectors.json");
        if (!f.isFile()) f = new java.io.File("web-server/tests/vectors.json");
        check(f.isFile(), "vectors.json found");
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> v = (java.util.Map<String, Object>) MiniJson.parse(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"));
        int n = 0;
        for (Object o : (List<?>) v.get("score")) {
            java.util.Map<?, ?> t = (java.util.Map<?, ?>) o, in = (java.util.Map<?, ?>) t.get("in");
            int got = GameEngine.score(num(in, "opened"), (Boolean) in.get("clear"), num(in, "timeLeft"), num(in, "escapeLeft"),
                    (Boolean) in.get("escaped"), num(in, "maxSuspicion"), num(in, "wrong"), num(in, "keypadWrong"), num(in, "hints"));
            eq(num(t, "score"), got, "score vector " + n++);
        }
        java.util.Map<?, ?> h = (java.util.Map<?, ?>) v.get("hmac");
        String kh = (String) h.get("keyHex");
        byte[] key = new byte[kh.length() / 2];
        for (int i = 0; i < key.length; i++) key[i] = (byte) Integer.parseInt(kh.substring(2 * i, 2 * i + 2), 16);
        for (Object o : (List<?>) h.get("request")) {
            java.util.Map<?, ?> t = (java.util.Map<?, ?>) o;
            eq(t.get("sig"), Sign.request(key, (String) t.get("method"), (String) t.get("pathQuery"), ((String) t.get("body")).getBytes("UTF-8")),
                    "request sig " + t.get("pathQuery"));
        }
        for (Object o : (List<?>) h.get("response")) {
            java.util.Map<?, ?> t = (java.util.Map<?, ?>) o;
            eq(t.get("sig"), Sign.response(key, (String) t.get("pathQuery"), ((String) t.get("body")).getBytes("UTF-8")), "response sig");
        }
        String block = new String(java.nio.file.Files.readAllBytes(new java.io.File(f.getParentFile().getParentFile(), "api/blocklist.txt").toPath()), "UTF-8");
        Names.load(block);
        java.util.Map<?, ?> names = (java.util.Map<?, ?>) v.get("names");
        for (Object o : (List<?>) names.get("ok")) eq(null, Names.problem((String) o), "name ok: " + o);
        for (Object o : (List<?>) names.get("bad")) check(Names.problem(Names.normalize((String) o)) != null, "name refused: " + o);
        // 기록 JSON: 서버(rules.check)가 읽는 필드
        Record r = new Record("9f1c2e7a5b3d4c60a1e2f3b4c5d6e7f8", "EASY", "3b0c9a1e5d7f4a2c8e6b1d0f9a3c5e7b", "VIZ", 5181, 3, true,
                211, 17, 38, 1, 0, 2, 251, 8120394471L, 1000);
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> j = (java.util.Map<String, Object>) MiniJson.parse(r.toJson("b6a03c1d9e8f7a6b5c4d3e2f1a0b9c8d", "0.1", 1357000000000L, 1357000360000L));
        for (String k : new String[] { "v", "rid", "board", "app", "rules", "nickname", "cat", "outcome", "ticket", "score", "opened", "escaped",
                "timeLeft", "escapeLeft", "maxSuspicion", "wrong", "keypadWrong", "hints", "playSec", "seed", "clientEndMs", "clientSendMs" })
            check(j.containsKey(k), "record json has " + k);
        eq(1L, j.get("rules"), "rules 1");
        eq(Boolean.TRUE, j.get("escaped"), "escaped is a JSON boolean");
        eq(8120394471L, j.get("seed"), "long seed");
        eq("VIZ", j.get("nickname"), "nickname");
        Names.load(null);
    }

    /** 켤 때 로딩 바 (BootProgress): 끝난 몫만큼 차고, 지금 단계 안에서는 시간에 따라 조금씩 (끝나기 전엔 그 몫의 90%까지), 뒤로 가지 않음. */
    static void bootProgress() {
        BootProgress.reset(0);
        eq(BootProgress.Step.MAP, BootProgress.current(), "first step");
        check(BootProgress.shown(0) == 0f, "starts empty");
        check(BootProgress.shown(100) > 0f && BootProgress.shown(100) < BootProgress.shown(5000), "creeps within the first step");
        int total = 0;
        for (BootProgress.Step st : BootProgress.Step.values()) total += st.weight;
        eq(100, total, "weights add up to 100");
        float cap = BootProgress.Step.MAP.weight / 100f * 0.9f;
        check(BootProgress.shown(10_000_000) <= cap + 1e-6, "never fills a step that has not finished: " + BootProgress.shown(10_000_000));
        BootProgress.done(BootProgress.Step.SOUND, 50);   // 순서와 상관없이 끝날 수 있음
        eq(BootProgress.Step.MAP, BootProgress.current(), "label stays on the first unfinished step");
        check(Math.abs(BootProgress.fraction() - BootProgress.Step.SOUND.weight / 100f) < 1e-6, "sound's share counted");
        float before = BootProgress.shown(60);
        BootProgress.done(BootProgress.Step.MAP, 60);
        check(BootProgress.shown(60) >= before, "finishing a step never moves the bar back");
        for (BootProgress.Step st : BootProgress.Step.values()) BootProgress.done(st, 70);
        check(BootProgress.finished() && BootProgress.current() == null && BootProgress.shown(70) == 1f, "all done: full");
        BootProgress.reset(100);
        check(!BootProgress.finished() && BootProgress.fraction() == 0f, "reset for the next start");
    }

    private static int num(java.util.Map<?, ?> m, String k) { return ((Long) m.get(k)).intValue(); }

    /** 테스트용 아주 작은 JSON 읽기 (객체 → LinkedHashMap, 배열 → ArrayList, 정수 → Long, true/false/null). */
    static final class MiniJson {
        private final String s; private int i;
        private MiniJson(String s) { this.s = s; }
        static Object parse(String s) { MiniJson p = new MiniJson(s); Object v = p.value(); return v; }
        private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
        private Object value() {
            ws();
            char c = s.charAt(i);
            if (c == '{') {
                java.util.Map<String, Object> m = new java.util.LinkedHashMap<String, Object>(); i++; ws();
                if (s.charAt(i) == '}') { i++; return m; }
                while (true) { ws(); String k = str(); ws(); i++; m.put(k, value()); ws(); if (s.charAt(i++) == '}') return m; }
            }
            if (c == '[') {
                List<Object> l = new ArrayList<Object>(); i++; ws();
                if (s.charAt(i) == ']') { i++; return l; }
                while (true) { l.add(value()); ws(); if (s.charAt(i++) == ']') return l; }
            }
            if (c == '"') return str();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            int st = i;
            while (i < s.length() && "-0123456789".indexOf(s.charAt(i)) >= 0) i++;
            return Long.parseLong(s.substring(st, i));
        }
        private String str() {
            StringBuilder b = new StringBuilder(); i++;
            while (true) {
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c == '\\') {
                    char e = s.charAt(i++);
                    if (e == 'u') { b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; }
                    else b.append(e == 'n' ? '\n' : e == 't' ? '\t' : e);
                } else b.append(c);
            }
        }
    }

    static void vibProfile() {
        eq(0, VibProfile.P1.duty(10), "P1 far");
        eq(25, VibProfile.P1.duty(3), "P1 low");
        eq(45, VibProfile.P1.duty(0), "P1 hit");
        eq(0, VibProfile.P4.duty(0), "P4 no continuous");
        eq(26, VibProfile.P4.tickMs(0), "P4 hit tick (12/17 board lab: 10,16,20,26)");
        eq(0, VibProfile.P5.duty(0), "P5 (demo main safe) is tick-only too");
        eq("VIB_TICK(28,80)", VibTuning.dialTick(4, 0).toString(), "P5 hit tick (12/17 board lab: 10,16,20,28 at 95,95,80,80%)");
        eq("VIB_TICK(16,95)", VibTuning.dialTick(4, 5).toString(), "P5 stage 1");
    }

    /** 진동 조정 (VibTuning): key=value 글로 덮어쓰고, 모르는 키·틀린 값은 경고만. dump()를 다시 읽으면 같은 값. */
    static void vibTuning() {
        try {
            VibTuning.reset();
            String def = VibTuning.dump();
            eq(0, VibTuning.applyText(def).size(), "the dump reads back without warnings");
            eq(def, VibTuning.dump(), "and changes nothing");
            List<String> w = VibTuning.applyText("\uFEFF# my lab values\np4.tick = 8, 12, 20, 40\np1.duty=10,20,60\ndrill.in=30,40,80\npick.set=70,90\n"
                    + "glass=200,100,2,90\ntick.duty=80\n");
            eq(0, w.size(), "all accepted: " + w);
            eq(40, VibProfile.P4.tickMs(0), "P4 hit tick from the file");
            eq(8, VibProfile.P4.tickMs(50), "P4 far tick");
            eq(60, VibProfile.P1.duty(0), "P1 hit duty");
            eq(80, VibTuning.tickDuty(), "tick duty");
            eq("VIB_PATTERN(30,40,0,80)", VibTuning.drill(VibTuning.DRILL_IN).toString(), "drill pattern repeats until stopped");
            eq("VIB_PATTERN(200,100,2,90)", VibTuning.glass().toString(), "glass pattern");
            eq("VIB_TICK(70,90)", VibTuning.pickSet().toString(), "pick set buzz from the file");
            check(VibTuning.applyText("pick.tick=10,30\n").size() == 1, "pick.tick is gone (no vibration while probing)");
            eq(35, VibProfile.P2.duty(0), "untouched keys keep their defaults");
            // 한 번 더 돌려도 같다 (dump → apply → dump)
            String mine = VibTuning.dump();
            VibTuning.reset();
            eq(def, VibTuning.dump(), "reset = defaults");
            eq(0, VibTuning.applyText(mine).size(), "round trip");
            eq(mine, VibTuning.dump(), "round trip keeps every value");
            StringBuilder plain = new StringBuilder();
            for (String line : mine.split("\n")) if (line.length() > 0 && line.charAt(0) != '#') plain.append(line).append('\n');
            eq(plain.toString(), VibTuning.dump(false), "short dump = the same values without notes");
            // 틀린 줄은 그 키만 버리고 경고
            VibTuning.reset();
            w = VibTuning.applyText("bogus.key=1\np1.duty=10,20\np2.duty=10,20,101\ndrill.in=0,40,80\np3.zone=3,5,1\npick.set=abc,3\ndrill.over=50,10,90\n");
            eq(6, w.size(), "six warnings: " + w);
            eq("VIB_PATTERN(50,10,0,90)", VibTuning.drill(VibTuning.DRILL_OVER).toString(), "the good line still applies");
            eq(45, VibProfile.P1.duty(0), "bad count ignored");
            eq(35, VibProfile.P2.duty(0), "out of range ignored");
            eq("VIB_PATTERN(28,42,0,100)", VibTuning.drill(VibTuning.DRILL_IN).toString(), "on_ms 0 ignored");
            eq(25, VibProfile.P3.duty(11), "bad zone order ignored");
            java.util.Properties p = new java.util.Properties();
            p.setProperty("open.door", "10,20,3,40");
            eq(0, VibTuning.apply(p).size(), "Properties accepted");
            eq("VIB_PATTERN(10,20,3,40)", VibTuning.openDoor().toString(), "from Properties");
        } finally { VibTuning.reset(); }
        vibProfile();   // 기본값으로 돌아옴
    }

    /** app/vib.properties.example 은 기본값의 dump()와 글자까지 같다 (줄 끝만 무시). */
    static void vibExampleFile() throws Exception {
        VibTuning.reset();
        String file = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("vib.properties.example")), java.nio.charset.StandardCharsets.UTF_8);
        eq(VibTuning.dump(), file.replace("\r\n", "\n"), "example file = dump of the defaults");
        eq(0, VibTuning.applyText(file).size(), "example file applies cleanly");
        eq(VibTuning.dump(), file.replace("\r\n", "\n"), "and is still the default");
    }

    /**
     * 다이얼 시험 모드 (12/17): 금고만 버전에서 경비원·시간·의심도가 없고, LCD에 정답까지 거리·단계·지금 칸 틱 값.
     * 구간마다 틱 세기·떠는 횟수(vib.properties의 pN.tickduty, pN.pulse, tick.gap)가 칸 틱에 그대로 실린다.
     */
    static void dialLab() {
        try {
            VibTuning.reset();
            eq("VIB_TICK(26,75)", VibTuning.dialTick(3, 0).toString(), "default P4 hit tick (12/17 board lab): one 26 ms pulse at 75%");
            eq("VIB_TICK(10,100)", VibTuning.dialTick(3, 40).toString(), "default P4 far tick: 10 ms at 100%");
            eq(30, VibTuning.tickSound(), "speaker tick at 30% (it hid the stage-1 vibration at 100%)");

            Rig r = new Rig();
            r.eng.setDialLab(true);
            r.startGame(Types.Difficulty.HARD);   // 금고만 HARD = 세 금고 모두 P4
            int code = r.code(0, 0), step = code < 50 ? 1 : -1;
            long left = r.s().timeLeftMs;
            r.dialTo(code + 40 * step);
            for (int i = 0; i < 6; i++) { r.t += 40; r.eng.handle(GameEvent.dial(r.t, code + (i % 2 == 0 ? 30 : 40) * step, 400f)); }   // 아주 빨리 돌림
            r.ticks(GameConfig.CYCLE_GUARD_PERIOD_MS * 2);
            eq(left, r.s().timeLeftMs, "no timer in the lab");
            eq(0, r.eng.guardForTest().level(), "no guard in the lab");
            check(r.s().suspicion == 0, "no suspicion in the lab: " + r.s().suspicion);
            eq(Phase.PLAYING, r.s().phase, "still playing");

            VibTuning.applyText("p4.pulse=1,1,2,3\np4.tickduty=60,70,80,100\ntick.gap=25\ntick.sound=40\n");
            r.dialTo(code + 5 * step);
            eq("VIB_TICK(16,70)", String.valueOf(lastOf(r, OutputCmd.Type.VIB_TICK)), "low zone: one pulse at the low strength");
            r.dialTo(code + 2 * step);
            eq("VIB_TICK(20,80,2,25)", String.valueOf(lastOf(r, OutputCmd.Type.VIB_TICK)), "mid zone: two pulses 25 ms apart");
            r.dialTo(code);
            eq("VIB_TICK(26,100,3,25)", String.valueOf(lastOf(r, OutputCmd.Type.VIB_TICK)), "on the code: three pulses");
            r.ticks(100);
            eq("LAB P4 d=00 S3", r.s().lcd1.trim(), "LCD line 1: profile, distance, stage");
            eq("> S1 LEN 16ms", r.s().lcd2.trim(), "LCD line 2: the item picked with the buttons (starts on S1 length)");
            r.dialTo(code + 12 * step);
            r.ticks(300);
            eq("LAB P4 d=12 S0", r.s().lcd1.trim(), "far away = stage 0");

            // 보드 버튼으로 조절: 위·아래 = 칸, 왼쪽·오른쪽 = −/+ (그 단계 틱을 한 번 떨고 파일에 저장)
            VibTuning.reset();
            check(r.s().lab && r.s().labVals.length == VibTuning.LAB_ITEMS, "lab table in the snapshot");
            eq(3, r.s().labItem, "starts on S1 length");
            eq(0, r.s().labZone, "the dial is in stage 0 now");
            r.sent.clear();
            r.press(BTN_RIGHT); r.press(BTN_RIGHT);
            eq(20, VibTuning.labGet(3, 3), "S1 length 16 → 20 ms");
            eq("VIB_TICK(20,90)", String.valueOf(lastOf(r, OutputCmd.Type.VIB_TICK)), "feel the new S1 tick right away");
            OutputCmd save = lastOf(r, OutputCmd.Type.VIB_SAVE);
            check(save != null && save.s1.contains("p4.tick=10,20,20,26\n") && !save.s1.contains("p1.") && !save.s1.contains("drill"),
                    "saves only what differs from the defaults: " + (save == null ? null : save.s1));
            r.press(BTN_DOWN);                                   // S1 세기
            r.press(BTN_RIGHT); r.press(BTN_RIGHT); r.press(BTN_RIGHT); r.press(BTN_RIGHT);
            eq(100, VibTuning.labGet(3, 4), "S1 power 90 → 100 (capped)");
            r.press(BTN_DOWN); r.press(BTN_RIGHT);             // S1 횟수
            eq(2, VibTuning.labGet(3, 5), "S1 taps 1 → 2");
            eq("VIB_TICK(20,100,2,15)", String.valueOf(lastOf(r, OutputCmd.Type.VIB_TICK)), "two taps, 15 ms apart");
            for (int i = 0; i < 6; i++) r.press(BTN_UP);       // S1 횟수(5)에서 위로 6번: 처음(0)을 지나 끝(다시 느껴지기)으로
            eq(VibTuning.LAB_SETTLE, r.s().labItem, "UP wraps from the first item to the last");
            r.press(BTN_UP); r.press(BTN_UP);
            eq(VibTuning.LAB_SOUND, r.s().labItem, "tick sound");
            r.press(BTN_LEFT); r.press(BTN_LEFT);
            eq(10, VibTuning.tickSound(), "tick sound 30 → 10");
            r.ticks(300);
            eq("> SOUND 10%", r.s().lcd2.trim(), "LCD shows the picked item");
            r.press(BTN_DOWN); r.press(BTN_RIGHT);
            eq(16, VibTuning.fastSpeed(), "fast limit 15 → 16 /s from the board");
            int digit = r.s().digitIndex, lock = r.s().lockIndex;
            r.press(BTN_LEFT);
            check(r.s().digitIndex == digit && r.s().lockIndex == lock, "LEFT changes a value, it does not undo a digit in the lab");
            r.solveDigit();
            check(r.s().digitIndex == digit + 1 || r.s().lockIndex == lock + 1 || r.s().mode == Mode.OPENING, "CENTER still sets the digit");

            // 시험 모드 Normal = 데모 메인 금고 프로필 P5
            Rig d = new Rig();
            d.eng.setDialLab(true);
            d.startGame(Types.Difficulty.EASY);
            eq(VibProfile.P5, d.eng.lockForTest(0).profile, "lab Normal tunes the demo profile");
            eq(5, d.s().labProfile, "P5 on the table");

            // 시험 모드가 아니면 그대로 (시간이 흐름)
            Rig n = new Rig();
            n.startGame(Types.Difficulty.HARD);
            long nl = n.s().timeLeftMs;
            n.ticks(1000);
            check(n.s().timeLeftMs < nl, "the normal safes-only game still has a timer");
            check(n.s().lcd1.startsWith("SAFE 1"), "and its own LCD: " + n.s().lcd1);
        } finally { VibTuning.reset(); }
    }

    /**
     * 막 돌리면 거리를 숨김 (12/17): dial.fast보다 빨리 돌리는 동안과 그 뒤 settle ms에는 칸 틱이 늘 far 밖 틱이고
     * 정답 근처 연속 진동(P1~P3)도 꺼짐. 느리게 돌리면 평소대로. 시험 모드가 아니어도 (게임 규칙).
     */
    static void dialFastHides() {
        VibTuning.reset();
        Rig r = new Rig();
        r.startGame(Types.Difficulty.HARD);   // P4: 틱으로만
        int code = r.code(0, 0), step = code < 50 ? 1 : -1;
        r.calmGuard();
        r.dialTo(code + 30 * step);
        r.calmGuard();
        r.t += 40; r.eng.handle(GameEvent.dial(r.t, code, 60f));   // 정답으로 휙
        eq(VibTuning.dialTickZone(3, 0).toString(), String.valueOf(lastOf(r, OutputCmd.Type.VIB_TICK)), "spun onto the code: only the far tick");
        r.t += 40; r.eng.handle(GameEvent.dial(r.t, code + step, 8f));   // 바로 느리게 한 칸: 아직 settle 안
        eq(VibTuning.dialTickZone(3, 0).toString(), String.valueOf(lastOf(r, OutputCmd.Type.VIB_TICK)), "still hidden right after spinning");
        r.ticks(VibTuning.settleMs() + 50);
        r.calmGuard();
        r.dialTo(code);
        eq(VibTuning.dialTick(3, 0).toString(), String.valueOf(lastOf(r, OutputCmd.Type.VIB_TICK)), "slow again after settling: the real code tick");

        // P1 (Normal): 정답 근처의 연속 진동도 빨리 돌리는 동안은 없음, 멈추고 settle이 지나면 생김
        Rig e = new Rig();
        e.startGame(Types.Difficulty.EASY);
        int c1 = e.code(0, 0), s1 = c1 < 50 ? 1 : -1;
        e.calmGuard();
        e.dialTo(c1 + 30 * s1);
        e.sent.clear();
        e.t += 40; e.eng.handle(GameEvent.dial(e.t, c1, 60f));
        check(lastOf(e, OutputCmd.Type.VIB_LEVEL) == null, "no steady vibration while spinning: " + e.sent);
        e.eng.handle(GameEvent.dialIdle(e.t + 10));
        e.calmGuard();
        e.ticks(VibTuning.settleMs() + 100);
        OutputCmd lv = lastOf(e, OutputCmd.Type.VIB_LEVEL);
        check(lv != null && lv.a == VibProfile.P1.duty(0), "steady vibration comes back after settling: " + lv);
    }

    private static OutputCmd lastOf(Rig r, OutputCmd.Type type) {
        OutputCmd got = null;
        for (OutputCmd c : r.sent) if (c.type == type) got = c;
        return got;
    }

    // ------------------------------------------------------------------
    // 엔진
    // ------------------------------------------------------------------

    static void menuToPlaying() {
        Rig r = new Rig();
        eq(Types.Difficulty.EASY, r.s().difficulty, "EASY by default");
        r.startGame(Types.Difficulty.EASY);
        eq(2, r.calib.size(), "calibration begin/end");
        check(r.calib.get(0) && !r.calib.get(1), "calibration order");
        eq(Mode.SAFE, r.s().mode, "safe mode");
        eq(1, r.s().digitCount, "EASY safe1 has 1 digit");
        eq(300_000L, r.s().timeLimitMs, "time limit");
        check(r.s().lcd1.startsWith("SAFE 1  __"), "LCD line1: " + r.s().lcd1);
        check(r.s().fnd.startsWith("11"), "FND safe1 digit1: " + r.s().fnd);
    }

    static void clearAllSafes() {
        Rig r = new Rig();
        r.startGame(Types.Difficulty.HARD);
        int[] digits = Types.Difficulty.HARD.digits;
        for (int lock = 0; lock < 3; lock++) {
            eq(lock, r.s().lockIndex, "lock index");
            for (int d = 0; d < digits[lock]; d++) { r.calmGuard(); r.solveDigit(); }
            eq(Mode.OPENING, r.s().mode, "opening after lock " + lock);
            r.ticks(GameConfig.OPENING_MS + 100);
        }
        eq(Phase.RESULT, r.s().phase, "result (safes-only has no ending cut)");
        eq(Outcome.CLEAR, r.s().outcome, "clear");
        check(!r.s().mainSafe && r.count(OutputCmd.Type.STEP_RUN) == 0 && r.count(OutputCmd.Type.VIB_PATTERN) == 0, "safes-only has no drill stages");
        eq(3, r.eng.statsForTest().safesOpened, "opened 3");
        check(r.s().score > 3000, "score > 3000: " + r.s().score);
        eq(6, r.count(OutputCmd.Type.STEP_MOVE), "stepper out and back per safe");
        check(r.sound(Types.Sound.CLEAR), "clear sound");
    }

    static void wrongAndCancel() {
        Rig r = new Rig();
        r.startGame(Types.Difficulty.HARD);
        int c = r.code(0, 0);
        r.dialTo(c == 50 ? 51 : 50);
        r.press(BTN_CENTER);
        eq((float) GameConfig.WRONG_PENALTY, r.s().suspicion, "wrong penalty");
        eq(1, r.eng.statsForTest().wrongCount, "wrong count");
        r.solveDigit();
        eq(1, r.s().digitIndex, "first digit done");
        r.press(BTN_LEFT);
        eq(0, r.s().digitIndex, "cancelled");
        eq(-1, r.s().entered[0], "entry cleared");
        eq((float) (GameConfig.WRONG_PENALTY + GameConfig.CANCEL_PENALTY), r.s().suspicion, "cancel penalty");
    }

    static void watchViolation() {
        Rig r = new Rig();
        r.startGame(Types.Difficulty.EASY);
        r.cover(false);
        // 감시 직전까지 가림 + 정지
        r.ticks(GameConfig.CYCLE_GUARD_STEPS_MS[3] - 200);
        r.cover(true);
        r.ticks(200 + GameConfig.WATCH_GRACE_MS + 100);
        check(r.s().watching, "watching");
        eq(0xFF & r.s().led, r.s().led, "led mask");
        float before = r.s().suspicion;
        check(before < 1, "covered and still: no penalty (" + before + ")");
        r.dialTo(10);
        eq(before + GameConfig.CAUGHT_MOVE_PENALTY, r.s().suspicion, "moved during watch");
        r.dialTo(20);
        eq(before + GameConfig.CAUGHT_MOVE_PENALTY, r.s().suspicion, "only once per watch");
        check(r.sound(Types.Sound.WARN), "warn sound");

        // 다음 감시에서 손전등을 켜 두면 적발
        Rig q = new Rig();
        q.startGame(Types.Difficulty.EASY);
        q.cover(false);
        q.ticks(GameConfig.CYCLE_GUARD_STEPS_MS[3] + GameConfig.WATCH_GRACE_MS + 200);
        check(q.s().suspicion >= GameConfig.CAUGHT_LIGHT_PENALTY - 1, "light exposed during watch: " + q.s().suspicion);
    }

    static void breathHint() {
        Rig r = new Rig();
        r.startGame(Types.Difficulty.EASY);
        r.eng.handle(GameEvent.breath(r.t, 55f, 40f));
        String expect = (r.code(0, 0) / 10) + "x";
        eq(expect, r.s().hintText, "tens hint");
        check(r.s().lcd2.startsWith("HINT: " + expect), "LCD hint: " + r.s().lcd2);
        r.eng.handle(GameEvent.breath(r.t, 55f, 40f));
        eq(1, r.eng.statsForTest().hintCount, "once per safe");
        r.ticks(GameConfig.HINT_SHOW_MS + 100);
        eq(null, r.s().hintText, "hint hidden after 3s");
    }

    /** 청진기는 12/09에 없앰: 금고 화면의 UP은 아무것도 안 하고, 진동 프로필도 그대로. */
    static void noStethoscope() {
        Rig r = new Rig();
        r.startGame(Types.Difficulty.HARD);   // P4: 연속 진동 없음
        r.dialTo(r.code(0, 0));
        r.sent.clear();
        r.press(BTN_UP);
        eq(0, r.sent.size(), "UP does nothing in the safe: " + r.sent);
        r.dialTo(r.code(0, 0) + 1);
        r.dialTo(r.code(0, 0));
        eq(0, r.count(OutputCmd.Type.VIB_LEVEL), "still no continuous vibration (no easier profile)");
        check(!r.sound(Types.Sound.CLICK), "no tumbler click");
    }

    static void longPressPause() {
        Rig r = new Rig();
        r.kernel = true;
        r.startGame(Types.Difficulty.EASY);
        long left = r.s().timeLeftMs;
        r.eng.handle(GameEvent.button(r.t, BTN_CENTER, true, true));
        r.ticks(GameConfig.LONG_PRESS_MS + 100);
        eq(Phase.PAUSED, r.s().phase, "long press pauses");
        r.eng.handle(GameEvent.button(r.t, BTN_CENTER, false, true));
        eq(0, r.eng.statsForTest().wrongCount, "release after long press is not a confirm");
        long paused = r.s().timeLeftMs;
        r.ticks(2000);
        eq(paused, r.s().timeLeftMs, "timer stopped while paused");
        check(left - paused <= GameConfig.LONG_PRESS_MS + 200, "timer ran until pause");
        r.press(BTN_CENTER);
        eq(Phase.PLAYING, r.s().phase, "resume");
        // 짧게 누르면 확정
        r.solveDigit();
        eq(Mode.OPENING, r.s().mode, "short press confirms");

        // 기존 드라이버: 화면 터치로 일시정지
        Rig q = new Rig();
        q.startGame(Types.Difficulty.EASY);
        q.eng.handle(GameEvent.touch(q.t, GameEvent.TOUCH_PAUSE));
        eq(Phase.PAUSED, q.s().phase, "touch pause");
        q.press(BTN_DOWN);
        eq(Phase.READY, q.s().phase, "restart from pause");
    }

    static void timeout() {
        Rig r = new Rig();
        r.startGame(Types.Difficulty.EASY);
        r.cover(true);   // 감시 적발로 먼저 잡히지 않게
        for (int i = 0; i < 400 && r.s().phase == Phase.PLAYING; i++) r.ticks(1000);
        eq(Phase.RESULT, r.s().phase, "ended");
        eq(Outcome.TIMEOUT, r.s().outcome, "timeout");
    }

    static void caughtBySuspicion() {
        Rig r = new Rig();
        r.startGame(Types.Difficulty.EASY);
        int c = r.code(0, 0);
        for (int i = 0; i < 10; i++) { r.dialTo(c == 50 ? 51 : 50); r.press(BTN_CENTER); r.calmGuard(); }
        eq(Phase.RESULT, r.s().phase, "ended");
        eq(Outcome.CAUGHT, r.s().outcome, "caught");
        check(r.sound(Types.Sound.SIREN), "siren");
    }

    /** 금고만 버전(맵 좌표표 없음)은 온라인 기록에 올리지 않는다: 묻지 않고 티켓도 받지 않음 (web-server/PLAN.md §5.1). */
    static void safesOnlyNotPosted() {
        Rig r = new Rig();
        r.startGame(Types.Difficulty.EASY);
        for (int lock = 0; lock < 3; lock++) { r.calmGuard(); r.solveDigit(); r.ticks(GameConfig.OPENING_MS + 100); }
        eq(Outcome.CLEAR, r.s().outcome, "clear");
        eq(GameEngine.POST_NONE, r.s().post, "safes-only runs are not posted");
        eq(0, r.count(OutputCmd.Type.TICKET_FETCH), "no ticket");
        r.press(BTN_CENTER);
        eq(Phase.TITLE, r.s().phase, "CENTER: back to title");
        eq(0, r.count(OutputCmd.Type.RECORD_SUBMIT), "nothing sent");
    }

    static void deterministicSeed() {
        Rig a = new Rig(7, null), b = new Rig(7, null);
        a.startGame(Types.Difficulty.HARD); b.startGame(Types.Difficulty.HARD);
        for (int i = 0; i < 3; i++) for (int k = 0; k < 2; k++) eq(a.code(i, k), b.code(i, k), "same seed same code");
        // 발표 모드는 고정 시드
        Rig p = new Rig(1, null), q = new Rig(2, null);
        for (Rig x : new Rig[] { p, q }) { x.tick(); x.eng.handle(GameEvent.touch(x.t, GameEvent.TOUCH_PRESENTATION)); }
        check(p.s().presentation, "presentation on");
        p.press(BTN_CENTER); p.press(BTN_CENTER); p.press(BTN_DOWN);   // 인트로 건너뛰기
        q.press(BTN_CENTER); q.press(BTN_CENTER); q.press(BTN_DOWN);
        eq(GameEngine.PRESENTATION_SEED, p.eng.seedForTest(), "fixed seed");
        eq(p.code(0, 0), q.code(0, 0), "presentation codes match");
    }
}
