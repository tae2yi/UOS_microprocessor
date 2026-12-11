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
        run("rankingCodec", CoreTest::rankingCodec);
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
        run("rankEntry", CoreTest::rankEntry);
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

        Rig(long seed, Ranking r) { eng = new GameEngine(this, this, seed, r); }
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

    static void rankingCodec() {
        Ranking r = new Ranking();
        r.add(new Ranking.Entry("AAA", 3, 120, 40, 8, 5000));
        r.add(new Ranking.Entry("BBB", 1, 0xFFFF, 100, 0, 1200));
        r.add(new Ranking.Entry("CCC", 2, 0xFFFF, 70, 3, 2400));
        byte[] b = r.encode();
        eq(64, b.length, "64 bytes");
        Ranking d = Ranking.decode(b);
        eq(3, d.entries().size(), "count");
        eq("AAA", d.entries().get(0).initials, "sorted 1");
        eq("CCC", d.entries().get(1).initials, "sorted 2");
        eq(0xFFFF, d.entries().get(2).clearSec, "clearSec");
        b[10] ^= 1;
        eq(0, Ranking.decode(b).entries().size(), "bad CRC → empty");
        byte[] junk = new byte[64]; junk[1] = 0x01; junk[12] = 0x0C; junk[25] = 0x19;
        eq(0, Ranking.decode(junk).entries().size(), "old lab data → empty");
        for (int i = 0; i < 4; i++) r.add(new Ranking.Entry("Z" + i + "Z", 0, 0xFFFF, 0, 0, 100 + i));
        eq(5, r.entries().size(), "top 5 only");
        check(!r.qualifies(50), "low score does not qualify");
        check(r.qualifies(1500), "high score qualifies");
    }

    static void vibProfile() {
        eq(0, VibProfile.P1.duty(10), "P1 far");
        eq(25, VibProfile.P1.duty(3), "P1 low");
        eq(45, VibProfile.P1.duty(0), "P1 hit");
        eq(0, VibProfile.P4.duty(0), "P4 no continuous");
        eq(28, VibProfile.P4.tickMs(0), "P4 hit tick (12/11: 10,16,22,28)");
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

    static void rankEntry() {
        Rig r = new Rig();
        r.startGame(Types.Difficulty.EASY);
        for (int lock = 0; lock < 3; lock++) { r.calmGuard(); r.solveDigit(); r.ticks(GameConfig.OPENING_MS + 100); }
        eq(Outcome.CLEAR, r.s().outcome, "clear");
        check(r.s().rankEntry, "empty ranking → entry");
        r.dialTo(0); r.press(BTN_CENTER);                 // A
        r.dialTo(GameConfig.DIAL_MAX); r.press(BTN_CENTER); // Z
        r.press(BTN_LEFT);                                // 지우기
        r.dialTo(4); r.press(BTN_CENTER);                 // B
        r.dialTo(8); r.press(BTN_CENTER);                 // C
        check(!r.s().rankEntry, "entry finished");
        eq(1, r.count(OutputCmd.Type.EEPROM_SAVE), "saved once");
        OutputCmd save = null;
        for (OutputCmd c : r.sent) if (c.type == OutputCmd.Type.EEPROM_SAVE) save = c;
        Ranking back = Ranking.decode(save.data);
        eq("ABC", back.entries().get(0).initials, "initials saved");
        eq(r.s().score, back.entries().get(0).score, "score saved");
        r.press(BTN_CENTER);
        eq(Phase.TITLE, r.s().phase, "back to title");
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
