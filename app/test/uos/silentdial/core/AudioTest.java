package uos.silentdial.core;

import java.util.ArrayList;
import java.util.List;

import uos.silentdial.core.Types.Difficulty;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;
import uos.silentdial.sfx.AudioDirector;
import uos.silentdial.sfx.AudioSink;
import uos.silentdial.sfx.Cue;
import uos.silentdial.sfx.Mix;

import static uos.silentdial.core.CoreTest.check;
import static uos.silentdial.core.CoreTest.eq;
import static uos.silentdial.core.Types.*;

/**
 * 소리 연결 테스트 (sfx.AudioDirector): 실제 GameEngine을 돌리며 어떤 소리가 언제 나는지 본다. CoreTest가 부른다.
 * 앱의 Hub처럼 handle()마다 그동안 나온 명령을 직전·직후 스냅샷과 함께 넘기고, 40ms마다 tick을 부른다.
 * (엔진 시험 훅을 쓰려고 core 패키지에 둠)
 */
final class AudioTest {
    private AudioTest() {}

    /** 나온 소리를 이름으로 모음. */
    static final class Rec implements AudioSink {
        final List<String> cues = new ArrayList<String>();
        final float[] loop = new float[Cue.LOOP_COUNT];
        final float[] gains = new float[Cue.COUNT], pans = new float[Cue.COUNT], rates = new float[Cue.COUNT];   // 소리마다 마지막 값

        public void play(int cue, float gain, float pan, float rate) {
            cues.add(Cue.NAME[cue]);
            gains[cue] = gain; pans[cue] = pan; rates[cue] = rate;
        }
        public void loop(int l, float volume, int fadeMs) { loop[l] = volume; }

        int count(String name) { int n = 0; for (String c : cues) if (c.equals(name)) n++; return n; }
        boolean has(String name) { return count(name) > 0; }
        int index(String name) { return cues.indexOf(name); }
        void clear() { cues.clear(); }
    }

    static final class Bench implements OutputCmd.Sink {
        final List<OutputCmd> out = new ArrayList<OutputCmd>();
        final Rec rec = new Rec();
        final AudioDirector dir;
        final GameEngine eng;
        long t = 1000;

        Bench(long seed, boolean map, boolean introHasAudio) throws Exception {
            eng = new GameEngine(this, null, seed, null, map ? MapTest.load() : null);
            dir = new AudioDirector(rec, introHasAudio);
        }

        public void send(OutputCmd c) { out.add(c); }
        RenderSnapshot s() { return eng.snapshot(); }

        void handle(GameEvent e) {
            RenderSnapshot before = eng.snapshot();
            out.clear();
            eng.handle(e);
            RenderSnapshot after = eng.snapshot();
            for (OutputCmd c : out)
                if (c.type == OutputCmd.Type.PIEZO || c.type == OutputCmd.Type.PIEZO_TONE || c.type == OutputCmd.Type.VIB_TICK) dir.command(c, before, after, t);
        }

        /** 시간을 ms만큼: 엔진 틱 50ms, 소리 틱 40ms. */
        void run(long ms) {
            long end = t + ms;
            while (t < end) {
                t += 10;
                if (t % GameConfig.ENGINE_TICK_MS == 0) handle(GameEvent.tick(t));
                if (t % Mix.TICK_MS == 0) dir.tick(eng.snapshot(), t);
            }
        }

        void down(int id) { handle(GameEvent.button(t, id, true, true)); }
        void up(int id) { handle(GameEvent.button(t, id, false, true)); }
        void press(int id) { down(id); run(80); up(id); run(80); }
        void hold(int id, long ms) { down(id); run(ms); up(id); }
        void dial(int v, float speed) { run(200); handle(GameEvent.dial(t, v, speed)); }
        void cover(boolean c) { handle(GameEvent.light(t, c, c ? 500 : 3400)); run(80); }
        void breath() { handle(GameEvent.breath(t, 70, 50)); }

        /** 타이틀에서 item번째 항목 → 난이도 → 인트로 건너뛰기 → PLAYING. */
        void start(int item, Difficulty d) {
            run(100);
            eq(Phase.TITLE, s().phase, "title");
            for (int i = 0; i < item; i++) press(BTN_DOWN);
            press(BTN_CENTER);
            while (Difficulty.values()[s().menuIndex] != d) press(BTN_DOWN);
            press(BTN_CENTER);
            eq(Phase.INTRO, s().phase, "intro");
            press(BTN_DOWN);
            run(GameConfig.READY_MS + 200);
            eq(Phase.PLAYING, s().phase, "playing");
        }

        void parkGuard() {
            for (int i = 0; i < eng.guardCountForTest(); i++) {   // HARD는 2명
                if ("vault".equals(eng.roomForTest())) eng.mapGuardForTest(i).placeForTest("storage", 700, 1150, 0);
                else eng.mapGuardForTest(i).placeForTest("vault", 700, 1150, 0);
            }
        }

        /** 타이틀 → DEMO (난이도 없이 인트로, 건너뜀) → PLAYING. */
        void startDemo() {
            run(100);
            press(BTN_DOWN);
            eq("DEMO", s().titleMenu[s().menuIndex], "DEMO item");
            press(BTN_CENTER);
            eq(Phase.INTRO, s().phase, "intro");
            press(BTN_DOWN);
            eq(Phase.READY, s().phase, "ready");
            run(GameConfig.READY_MS + 200);
            eq(Phase.PLAYING, s().phase, "playing");
        }

        /** 경비원을 치워 둔 채로 시간을 보냄. */
        void quiet(long ms) { for (long k = 0; k < ms; k += 50) { parkGuard(); run(50); } }
    }

    // ------------------------------------------------------------------

    static void audioMenu() throws Exception {
        Bench b = new Bench(1, true, true);
        b.run(200);
        eq(Phase.TITLE, b.s().phase, "title");
        eq(1f, b.rec.loop[Cue.L_TITLE], "title music");
        check(b.rec.cues.isEmpty(), "boot → title is silent: " + b.rec.cues);
        b.press(BTN_DOWN);
        eq(1, b.rec.count("sfx_ui_move"), "menu move");
        b.press(BTN_UP);
        eq(2, b.rec.count("sfx_ui_move"), "menu move back");
        b.press(BTN_CENTER);
        eq(Phase.DIFFICULTY, b.s().phase, "difficulty");
        eq(2, b.rec.count("sfx_ui_move"), "entering a menu is not a move");
        b.press(BTN_DOWN);
        eq(3, b.rec.count("sfx_ui_move"), "difficulty move");
        b.press(BTN_LEFT);
        eq(Phase.TITLE, b.s().phase, "back to title");
        eq(1, b.rec.count("sfx_ui_back"), "back");
        b.press(BTN_CENTER); b.press(BTN_CENTER);
        eq(Phase.INTRO, b.s().phase, "intro");
        eq(0f, b.rec.loop[Cue.L_TITLE], "intro video has its own audio");
        b.press(BTN_DOWN);
        eq(Phase.READY, b.s().phase, "ready");
        eq(1, b.rec.count("sfx_ready"), "ready sound");
        check(b.rec.loop[Cue.L_AMB] > 0.9f && b.rec.loop[Cue.L_STEALTH] > 0, "ambience + music come in");
        b.run(GameConfig.READY_MS + 200);
        eq(Phase.PLAYING, b.s().phase, "playing");
        eq(1, b.rec.count("sfx_ready"), "ready only once");

        // 영상이 없으면(Canvas) 인트로에도 타이틀 음악
        Bench c = new Bench(1, true, false);
        c.run(200); c.press(BTN_CENTER); c.press(BTN_CENTER);
        eq(Phase.INTRO, c.s().phase, "intro");
        eq(Mix.INTRO_MUSIC_NO_VIDEO, c.rec.loop[Cue.L_TITLE], "title music under the still intro");
    }

    static void audioSafesOnly() throws Exception {
        Bench b = new Bench(42, false, true);
        b.start(0, Difficulty.NORMAL);   // 금고 1: 숫자 1개, 금고 2: 숫자 2개
        b.cover(true);                   // 손전등을 가려 둠 (감시에 안 걸리게)
        eq(1, b.rec.count("sfx_light_off"), "light off");
        check(Math.abs(b.rec.loop[Cue.L_STEALTH] - Mix.DUCK_SAFE) < 0.05f, "music ducked on the safe screen: " + b.rec.loop[Cue.L_STEALTH]);
        b.rec.clear();

        // 다이얼 한 칸 = 틱 하나
        int code = b.eng.lockForTest(0).code[0];
        int wrong = code > 50 ? code - 20 : code + 20;
        b.dial(wrong, 5); b.dial(wrong + 1, 5); b.dial(wrong, 5);
        eq(3, b.rec.count("sfx_dial_tick"), "one tick per dial step");
        b.press(BTN_CENTER);
        eq(1, b.rec.count("sfx_dial_wrong"), "wrong number");
        check(!b.rec.has("sfx_key_wrong") && !b.rec.has("sfx_timeout"), "not a keypad / timeout sound");

        // 입김 힌트는 숫자 확정 소리가 아님
        b.breath(); b.run(100);
        eq(1, b.rec.count("sfx_hint"), "breath hint chime");
        check(!b.rec.has("sfx_dial_set"), "hint is not a digit");

        // 청진기: 켤 때 한 번, 정답 칸에서 딸깍
        b.press(BTN_UP);
        eq(1, b.rec.count("sfx_item"), "stethoscope on");
        check(!b.rec.has("sfx_dial_near"), "no click yet");
        b.dial(code, 5);
        eq(1, b.rec.count("sfx_dial_near"), "tumbler click on the right number");

        // 마지막 숫자: 빗장 → 조금 뒤 문
        b.rec.clear();
        b.press(BTN_CENTER);
        eq(Mode.OPENING, b.s().mode, "opening");
        check(b.rec.has("sfx_safe_unlock") && !b.rec.has("sfx_dial_set"), "unlock: " + b.rec.cues);
        b.run(Mix.SAFE_OPEN_AFTER_MS + 100);
        eq(1, b.rec.count("sfx_safe_open"), "door swings after the bolts");
        b.run(GameConfig.OPENING_MS);
        eq(1, b.s().lockIndex, "second safe");

        // 금고 2의 첫 숫자: 확정 소리
        b.rec.clear();
        b.dial(b.eng.lockForTest(1).code[0], 5);
        b.press(BTN_CENTER);
        eq(1, b.rec.count("sfx_dial_set"), "digit locked in");
        check(!b.rec.has("sfx_hint"), "digit is not a hint");

        // 경비원이 다가옴: 발소리가 커지고, 감시 중에는 멈추고 심장 소리
        b.eng.guardForTest().reset();
        b.rec.clear();
        b.run(GameConfig.CYCLE_GUARD_STEPS_MS[0] - 500);
        check(!b.rec.has("sfx_gstep"), "no steps while the guard is away");
        b.run(2500);
        int near = b.rec.count("sfx_gstep");
        check(near >= 2 && near <= 5, "guard steps at level 1: " + near);
        float g1 = b.rec.gains[Cue.GSTEP];
        b.run(GameConfig.CYCLE_GUARD_STEPS_MS[2] + 1000 - b.eng.guardForTest().timeInCycle());   // 단계 3
        check(b.rec.gains[Cue.GSTEP] > g1, "steps get louder as he comes closer");
        check(b.rec.has("sfx_heartbeat"), "heartbeat when close");
        b.run(GameConfig.CYCLE_GUARD_STEPS_MS[3] + 300 - b.eng.guardForTest().timeInCycle());    // 감시
        check(b.s().watching, "watching");
        b.rec.clear();
        b.run(1500);
        check(!b.rec.has("sfx_gstep"), "he stands at the door: no steps");
        int beats = b.rec.count("sfx_heartbeat");
        check(beats >= 3, "fast heartbeat while watched: " + beats);
        check(b.rec.loop[Cue.L_TENSE] > 0.3f && b.rec.loop[Cue.L_STEALTH] < 0.2f, "tense music over stealth");

        // 감시 중 다이얼을 움직임 → 적발
        b.rec.clear();
        b.handle(GameEvent.dial(b.t, 10, 5f));
        b.run(400);
        eq(1, b.rec.count("sfx_guard_alert"), "caught moving: sting");
        eq(1, b.rec.count("vo_guard_alert"), "and the guard shouts");
        check(!b.rec.has("sfx_dial_tick"), "no tick while watched");
    }

    static void audioResults() throws Exception {
        // 시간 초과: 결과음 하나만 (엔진의 FAIL을 틀린 숫자로 듣지 않음)
        Bench b = new Bench(42, false, true);
        b.start(0, Difficulty.EASY);
        b.cover(true);
        b.rec.clear();
        b.run(Difficulty.EASY.timeLimitSec * 1000L + 500);
        eq(Phase.RESULT, b.s().phase, "result");
        eq(Outcome.TIMEOUT, b.s().outcome, "timeout");
        eq(1, b.rec.count("sfx_timeout"), "timeout stinger");
        check(!b.rec.has("sfx_dial_wrong") && !b.rec.has("sfx_caught") && !b.rec.has("sfx_clear"), "only one result sound: " + b.rec.cues);
        eq(0f, b.rec.loop[Cue.L_STEALTH], "music stops for the stinger");
        eq(0f, b.rec.loop[Cue.L_TITLE], "quiet first");
        b.rec.clear();
        b.run(Mix.RESULT_MUSIC_AFTER_MS + 200);
        eq(Mix.RESULT_MUSIC, b.rec.loop[Cue.L_TITLE], "then the title music, low");
        check(!b.rec.has("sfx_heartbeat") && !b.rec.has("sfx_gstep"), "nothing ticks on the result screen: " + b.rec.cues);

        // 틀린 숫자로 의심도 100 → 틀린 소리 + 잡힘
        Bench c = new Bench(42, false, true);
        c.start(0, Difficulty.EASY);
        c.cover(true);
        c.rec.clear();
        int code = c.eng.lockForTest(0).code[0];
        c.dial(code > 50 ? 5 : 90, 5);
        for (int i = 0; i < 12 && c.s().phase == Phase.PLAYING; i++) { c.eng.guardForTest().reset(); c.press(BTN_CENTER); }
        eq(Outcome.CAUGHT, c.s().outcome, "caught");
        eq(1, c.rec.count("sfx_caught"), "caught stinger");
        check(c.rec.count("sfx_dial_wrong") >= 9, "every wrong number rattles");
        check(!c.rec.has("sfx_timeout") && !c.rec.has("sfx_clear"), "one result sound");

        // 세 금고를 모두 엶 → 성공
        Bench d = new Bench(42, false, true);
        d.start(0, Difficulty.EASY);
        d.cover(true);
        for (int i = 0; i < 3; i++) {
            d.eng.guardForTest().reset();
            d.dial(d.eng.lockForTest(i).code[0], 5);
            d.press(BTN_CENTER);
            d.run(GameConfig.OPENING_MS + 100);
        }
        eq(Outcome.CLEAR, d.s().outcome, "clear");
        eq(1, d.rec.count("sfx_clear"), "clear stinger");
        eq(3, d.rec.count("sfx_safe_unlock"), "three safes");
        check(!d.rec.has("sfx_caught") && !d.rec.has("sfx_timeout"), "one result sound");

        // 이니셜 입력: 글자 고르기, 확정, 지우기
        check(d.s().rankEntry, "rank entry");
        d.rec.clear();
        d.dial(40, 5); d.run(100);
        eq(1, d.rec.count("sfx_ui_move"), "letter changed");
        d.press(BTN_CENTER);
        eq(1, d.rec.count("sfx_ui_ok"), "letter confirmed");
        d.press(BTN_LEFT);
        eq(1, d.rec.count("sfx_ui_back"), "letter erased");
        d.press(BTN_DOWN);
        eq(2, d.rec.count("sfx_ui_ok"), "skipped");
        d.rec.clear();
        d.press(BTN_CENTER);
        eq(Phase.TITLE, d.s().phase, "title");
        eq(1, d.rec.count("sfx_ui_ok"), "back to title");
        eq(1f, d.rec.loop[Cue.L_TITLE], "title music");
    }

    static void audioWalk() throws Exception {
        Bench b = new Bench(7, true, true);
        b.start(0, Difficulty.NORMAL);
        b.parkGuard();
        b.rec.clear();
        b.down(BTN_RIGHT);
        b.quiet(2000);
        int steps = b.rec.count("sfx_step");
        check(steps >= 5 && steps <= 7, "about 3.1 steps a second: " + steps);
        b.up(BTN_RIGHT);
        b.rec.clear();
        b.quiet(1000);
        check(!b.rec.has("sfx_step"), "steps stop with the player");
        check(!b.rec.has("sfx_gstep"), "guard two rooms away is not heard: " + b.rec.cues);

        // 벽에 막혀 제자리면 발소리 없음
        b.down(BTN_RIGHT);
        b.quiet(4000);
        b.rec.clear();
        b.quiet(1000);
        check(!b.rec.has("sfx_step"), "no steps against the wall");
        b.up(BTN_RIGHT);

        // 손전등
        b.cover(true); b.cover(false);
        eq(1, b.rec.count("sfx_light_off"), "light off");
        eq(1, b.rec.count("sfx_light_on"), "light on");

        // 문
        b.eng.placeForTest("corridor", 70, 680);
        b.quiet(100);
        b.rec.clear();
        b.down(BTN_LEFT); b.quiet(400); b.up(BTN_LEFT);
        eq("workroom", b.eng.roomForTest(), "through the door");
        eq(1, b.rec.count("sfx_door"), "door sound");

        // 일시정지: 모든 반복 소리가 줄고, 발소리·심장 소리는 안 남
        float amb = b.rec.loop[Cue.L_AMB];
        b.handle(GameEvent.touch(b.t, GameEvent.TOUCH_PAUSE));
        b.rec.clear();
        b.run(500);
        eq(Phase.PAUSED, b.s().phase, "paused");
        eq(1, b.rec.count("sfx_ui_ok"), "pause sound");
        check(Math.abs(b.rec.loop[Cue.L_AMB] - amb * Mix.PAUSE_DUCK) < 0.05f, "everything lower while paused: " + b.rec.loop[Cue.L_AMB]);
        eq(1, b.rec.cues.size(), "nothing else while paused: " + b.rec.cues);
    }

    static void audioGuard() throws Exception {
        Bench b = new Bench(13, true, true);
        b.start(0, Difficulty.NORMAL);
        b.cover(true);
        b.eng.placeForTest("corridor", 400, 900);
        b.quiet(200);
        b.rec.clear();

        // 소음을 듣고 옴: '?' 알림음 + 목소리, 다른 방이라 발소리는 작고 가운데
        b.eng.mapGuardForTest().placeForTest("workroom", 650, 680, 0);
        check(b.eng.mapGuardForTest().onNoise("corridor", 200, 680, GameConfig.DIAL_NOISE_PX, b.t), "guard hears");
        b.run(600);
        eq(1, b.s().guardIcon, "? icon");
        eq(1, b.rec.count("sfx_guard_q"), "? sting");
        eq(1, b.rec.count("vo_guard_q"), "guard mutters");
        check(b.rec.index("sfx_guard_q") < b.rec.index("vo_guard_q"), "voice after the sting");
        check(b.rec.has("sfx_gstep"), "muffled steps next door");
        check(!b.s().guardVisible, "still next door");

        // 방에 들어옴: 그쪽(왼쪽)에서 문 소리, 발소리는 위치대로
        b.rec.clear();
        for (int i = 0; i < 100 && !b.s().guardVisible; i++) b.run(50);
        check(b.s().guardVisible, "guard came in");
        b.run(100);
        eq(1, b.rec.count("sfx_door"), "door as he comes in");
        b.rec.clear();
        b.run(1200);
        check(b.rec.count("sfx_gstep") >= 2, "steps in the room");
        check(b.rec.pans[Cue.GSTEP] < 0, "from the left: " + b.rec.pans[Cue.GSTEP]);
        check(b.rec.has("sfx_heartbeat"), "heartbeat with the guard this close");

        // 들킴: '!' 알림음 + 목소리 (한 번만)
        b.rec.clear();
        b.cover(false);
        b.eng.mapGuardForTest().placeForTest("corridor", 400, 720, 90);
        b.run(600);
        eq(2, b.s().guardIcon, "! icon");
        eq(1, b.rec.count("sfx_guard_alert"), "! sting");
        eq(1, b.rec.count("vo_guard_alert"), "guard shouts");
        check(b.rec.loop[Cue.L_TENSE] > 0.8f, "tense music");
        check(b.dir.tension() > 0.95f, "tension up");

        // '?' 가 풀리면 혼잣말
        Bench c = new Bench(13, true, true);
        c.start(0, Difficulty.NORMAL);
        c.cover(true);
        c.eng.placeForTest("corridor", 400, 1100);
        c.eng.mapGuardForTest().placeForTest("workroom", 650, 680, 0);
        c.run(100);
        c.eng.mapGuardForTest().onNoise("workroom", 600, 700, GameConfig.DIAL_NOISE_PX, c.t);
        c.run(300);
        eq(1, c.s().guardIcon, "? icon");
        c.rec.clear();
        c.run(GameConfig.GUARD_LOOK_MS + 2500);
        eq(0, c.s().guardIcon, "calmed down");
        eq(1, c.rec.count("vo_guard_lost"), "must be the wind");
        check(!c.rec.has("sfx_guard_alert"), "no alert");
    }

    /** HARD의 둘째 경비원: 소리는 스냅샷의 대표 경비원(같은 방에 있는 쪽)을 따른다 → 둘째의 '?'·문·발소리도 난다. */
    static void audioSecondGuard() throws Exception {
        Bench b = new Bench(13, true, true);
        b.start(0, Difficulty.HARD);
        eq(2, b.s().guardCount, "two guards");
        b.cover(true);
        b.eng.placeForTest("corridor", 400, 900);
        b.quiet(200);
        b.rec.clear();
        // 첫째는 금고 방에 세워 두고, 둘째가 옆방에서 소음을 듣고 온다
        b.eng.mapGuardForTest(1).placeForTest("workroom", 650, 680, 0);
        check(b.eng.mapGuardForTest(1).onNoise("corridor", 200, 680, GameConfig.DIAL_NOISE_PX, b.t), "second guard hears");
        for (int i = 0; i < 100 && !b.s().guardVisible; i++) { b.eng.mapGuardForTest(0).placeForTest("vault", 700, 1150, 0); b.run(50); }
        check(b.s().guardVisible && b.s().guardIdx == 1, "second guard came in");
        eq(1, b.rec.count("sfx_guard_q"), "? sting for the second guard");
        check(b.rec.has("sfx_gstep"), "muffled steps before he comes in");
        b.run(100);
        eq(1, b.rec.count("sfx_door"), "door as he comes in");
        b.rec.clear();
        for (int i = 0; i < 24; i++) { b.eng.mapGuardForTest(0).placeForTest("vault", 700, 1150, 0); b.run(50); }
        check(b.rec.count("sfx_gstep") >= 2, "second guard's steps in the room");
        check(b.rec.pans[Cue.GSTEP] < 0, "from the left: " + b.rec.pans[Cue.GSTEP]);
    }

    /** 데모에서도 소리가 그대로: 준비, 손전등, 경비원이 복도를 지나감, 무전, 조사·입김, 키패드, 다이얼, 금고, 경보, 추격, 탈출. */
    static void audioDemo() throws Exception {
        Bench b = new Bench(3, true, true);
        b.run(100);
        b.press(BTN_DOWN);
        b.press(BTN_CENTER);
        eq(Phase.INTRO, b.s().phase, "demo plays the intro first");
        b.press(BTN_DOWN);
        eq(Phase.READY, b.s().phase, "READY after the intro");
        eq(1, b.rec.count("sfx_ready"), "ready sound");
        b.run(GameConfig.READY_MS + 200);
        eq(Phase.PLAYING, b.s().phase, "playing");
        check(b.rec.loop[Cue.L_AMB] > 0.9f && b.rec.loop[Cue.L_STEALTH] > 0, "ambience + stealth music");
        b.rec.clear();
        b.cover(true);
        eq(1, b.rec.count("sfx_light_off"), "light off");
        for (int i = 0; i < 600 && b.s().tutStep != 3; i++) b.run(50);
        eq(3, b.s().tutStep, "guard pass over");
        eq(2, b.rec.count("sfx_door"), "guard's door: in and out of the corridor");
        check(b.rec.count("sfx_gstep") >= 6, "guard footsteps during the pass: " + b.rec.count("sfx_gstep"));
        check(b.rec.has("sfx_heartbeat"), "heartbeat while he is close");
        check(!b.rec.has("sfx_guard_alert") && !b.rec.has("sfx_guard_q"), "not noticed in the dark");
        b.cover(false);
        eq(1, b.rec.count("sfx_light_on"), "light on");
        // 무전기: 주파수 고정, 가까워질수록 삑이 빨라지다가 잡힘
        b.eng.placeForTest("corridor", 175, 440);
        b.run(100);
        b.rec.clear();
        b.press(BTN_CENTER);
        eq(Mode.RADIO, b.s().mode, "radio");
        b.run(1000);
        check(b.rec.has("sfx_radio_beep") && b.rec.loop[Cue.L_RADIO] > 0.5f, "beeps and static far from the signal");
        b.dial(GameConfig.DEMO_RADIO_TARGET, 5);
        b.run(1200);
        eq(Mode.MAP, b.s().mode, "signal locked");
        eq(1, b.rec.count("sfx_radio_lock"), "radio lock");
        eq(0f, b.rec.loop[Cue.L_RADIO], "static off");
        b.eng.placeForTest("corridor", 600, 1000);
        b.run(100);
        b.rec.clear();
        b.press(BTN_CENTER);
        eq(Mode.INSPECT, b.s().mode, "inspect");
        eq(1, b.rec.count("sfx_inspect"), "inspect sound");
        b.breath(); b.run(1500);
        check(b.rec.has("sfx_blow") && b.rec.has("sfx_hint"), "breath + clue: " + b.rec.cues);
        b.press(BTN_CENTER);
        // 안쪽 문 키패드: 순서 고정
        b.eng.placeForTest("storage", 400, 310);
        b.run(100);
        b.press(BTN_CENTER);
        eq(Mode.KEYPAD, b.s().mode, "keypad");
        b.rec.clear();
        for (int k : GameConfig.DEMO_KEYPAD_CODE) b.press(k);
        eq(3, b.rec.count("sfx_key_press"), "three keys");
        eq(1, b.rec.count("sfx_key_ok"), "code accepted");
        b.run(GameConfig.OPENING_MS + 200);
        check(b.s().keypadOpen, "inner door open");
        b.eng.placeForTest("vault", 400, 410);
        b.run(100);
        b.press(BTN_CENTER);
        eq(Mode.SAFE, b.s().mode, "safe");
        b.rec.clear();
        b.dial(GameConfig.DEMO_MAIN_CODE - 1, 5); b.dial(GameConfig.DEMO_MAIN_CODE, 5);
        eq(2, b.rec.count("sfx_dial_tick"), "dial ticks");
        b.press(BTN_CENTER);
        check(b.rec.has("sfx_safe_unlock"), "safe unlock");
        b.run(GameConfig.OPENING_MS + 200);
        eq(Phase.ESCAPE, b.s().phase, "escape");
        eq(1, b.rec.count("sfx_alarm_start"), "alarm");
        check(b.rec.loop[Cue.L_ESCAPE] > 0.5f, "escape music");
        // 복도에 나오면 경비원이 작업실에서 뛰어나온다
        b.eng.placeForTest("corridor", 710, 680);
        b.rec.clear();
        b.run(2500);
        check(b.s().guardVisible, "guard bursts into the corridor");
        check(b.rec.has("vo_guard_alert"), "guard shouts: " + b.rec.cues);
        b.eng.placeForTest("corridor", 400, 1180);
        b.hold(BTN_DOWN, 300);
        eq(Phase.RESULT, b.s().phase, "result");
        eq(1, b.rec.count("sfx_clear"), "clear");
    }

    static void audioInspect() throws Exception {
        Bench b = new Bench(11, true, true);
        b.start(0, Difficulty.NORMAL);
        b.eng.placeForTest("workroom", 180, 650);   // 작업대 (먼지)
        b.quiet(3000);                               // 시작할 때 가까이 있던 경비원의 긴장이 가라앉게
        b.rec.clear();
        b.parkGuard(); b.press(BTN_CENTER);
        eq(Mode.INSPECT, b.s().mode, "inspect");
        eq(1, b.rec.count("sfx_inspect"), "lean in");
        check(Math.abs(b.rec.loop[Cue.L_STEALTH] - Mix.DUCK_INSPECT) < 0.05f, "music a little lower");
        b.rec.clear();
        b.parkGuard(); b.breath(); b.run(100);
        eq(1, b.rec.count("sfx_blow"), "blow");
        check(!b.rec.has("sfx_hint"), "chime waits for the breath");
        b.quiet(Mix.HINT_AFTER_BLOW_MS + 100);
        eq(1, b.rec.count("sfx_hint"), "hint chime once");
        check(!b.rec.has("sfx_decoy") && !b.rec.has("sfx_dial_set"), "real hint: " + b.rec.cues);
        b.quiet(600);
        eq(1, b.rec.count("sfx_blow"), "one blow per breath");
        b.rec.clear();
        b.parkGuard(); b.press(BTN_CENTER);
        eq(Mode.MAP, b.s().mode, "map");
        b.quiet(200);
        eq(1, b.rec.count("sfx_ui_back"), "step back");

        // 헛것 메모 (손전등을 켜면 보임)
        b.eng.placeForTest("storage", 650, 1060);
        b.quiet(100);
        b.cover(true);
        b.parkGuard(); b.press(BTN_CENTER);
        eq("s_crate_note", b.s().focusId, "crate note");
        b.rec.clear();
        b.parkGuard(); b.cover(false);
        b.quiet(300);
        eq(1, b.rec.count("sfx_decoy"), "decoy");
        check(!b.rec.has("sfx_hint") && !b.rec.has("sfx_blow"), "no hint, no blow: " + b.rec.cues);
    }

    static void audioKeypad() throws Exception {
        Bench b = new Bench(5, true, true);
        b.start(0, Difficulty.NORMAL);
        b.eng.placeForTest("storage", 400, 300);
        b.quiet(100);
        b.cover(true);
        b.rec.clear();
        b.parkGuard(); b.press(BTN_CENTER);
        eq(Mode.KEYPAD, b.s().mode, "keypad");
        int[] code = b.eng.lockForTest(1).code;
        int[] wrong = { code[1], code[0], code[2] };
        for (int k : wrong) { b.parkGuard(); b.press(k); }
        b.quiet(300);
        eq(Mode.MAP, b.s().mode, "wrong → map");
        eq(3, b.rec.count("sfx_key_press"), "three keys");
        eq(1, b.rec.count("sfx_key_wrong"), "rejected");
        check(!b.rec.has("sfx_dial_wrong") && !b.rec.has("sfx_ui_back") && !b.rec.has("sfx_noise"), "only the buzz: " + b.rec.cues);

        b.rec.clear();
        b.parkGuard(); b.press(BTN_CENTER);
        for (int k : code) { b.parkGuard(); b.press(k); }
        eq(1, b.rec.count("sfx_key_ok"), "accepted");
        check(!b.rec.has("sfx_safe_unlock"), "keypad is not a safe");
        b.quiet(GameConfig.OPENING_MS + 200);
        check(b.s().keypadOpen, "inner door open");
        eq(1, b.rec.count("sfx_door"), "inner door");
        check(!b.rec.has("sfx_safe_open") && !b.rec.has("sfx_ui_back"), "no safe door, no back: " + b.rec.cues);
    }

    static void audioRadio() throws Exception {
        Bench b = new Bench(9, true, true);
        b.start(0, Difficulty.NORMAL);
        b.eng.placeForTest("corridor", 175, 450);   // 경비원 책상의 무전기
        b.quiet(100);
        b.rec.clear();
        b.parkGuard(); b.press(BTN_CENTER);
        eq(Mode.RADIO, b.s().mode, "radio");
        int target = b.eng.radioTargetForTest();
        b.handle(GameEvent.dial(b.t, target > 50 ? 3 : 96, 5f));
        b.quiet(1000);
        check(b.rec.loop[Cue.L_RADIO] > 0.9f, "loud static far from the signal: " + b.rec.loop[Cue.L_RADIO]);
        check(b.rec.loop[Cue.L_STEALTH] <= Mix.DUCK_RADIO + 0.05f, "music ducked");
        int far = b.rec.count("sfx_radio_beep");
        check(far >= 1 && far <= 3, "slow beeps: " + far);
        float lowRate = b.rec.rates[Cue.RADIO_BEEP];
        b.handle(GameEvent.dial(b.t, target + 1, 5f));
        b.quiet(300);
        check(b.rec.rates[Cue.RADIO_BEEP] > lowRate, "beeps rise near the signal");
        check(b.rec.loop[Cue.L_RADIO] < 0.5f, "static drops: " + b.rec.loop[Cue.L_RADIO]);
        b.quiet(900);
        eq(Mode.MAP, b.s().mode, "received");
        eq(1, b.rec.count("sfx_radio_lock"), "locked");
        eq(1, b.rec.count("vo_guard_radio"), "guard chatter");
        eq(1, b.rec.count("sfx_hint"), "patrol hint");
        check(!b.rec.has("sfx_ui_back"), "no back sound: " + b.rec.cues);
        eq(0f, b.rec.loop[Cue.L_RADIO], "static off");
    }

    static void audioEscape() throws Exception {
        Bench b = new Bench(21, true, true);
        b.start(0, Difficulty.EASY);
        b.eng.placeForTest("storage", 400, 300);
        b.quiet(100);
        b.parkGuard(); b.press(BTN_CENTER);
        for (int k : b.eng.lockForTest(1).code) { b.parkGuard(); b.press(k); }
        b.quiet(GameConfig.OPENING_MS + 200);
        b.eng.placeForTest("vault", 400, 410);
        b.quiet(100);
        b.parkGuard(); b.press(BTN_CENTER);
        eq(Mode.SAFE, b.s().mode, "main safe");
        b.rec.clear();
        for (int v : b.eng.lockForTest(2).code) { b.parkGuard(); b.dial(v, 5); b.parkGuard(); b.press(BTN_CENTER); }
        eq(Mode.OPENING, b.s().mode, "opening");
        b.quiet(GameConfig.OPENING_MS + 300);
        eq(Phase.ESCAPE, b.s().phase, "escape");
        eq(1, b.rec.count("sfx_safe_unlock"), "unlock");
        eq(1, b.rec.count("sfx_safe_open"), "open");
        eq(1, b.rec.count("sfx_alarm_start"), "alarm");
        check(!b.rec.has("sfx_guard_alert"), "the alarm stands in for the alert sting: " + b.rec.cues);
        check(b.rec.loop[Cue.L_ALARM] > 0.5f && b.rec.loop[Cue.L_ESCAPE] > 0.9f, "alarm bell + escape music");
        eq(0f, b.rec.loop[Cue.L_STEALTH], "stealth music off");
        eq(0f, b.rec.loop[Cue.L_TENSE], "tense music off");

        // 경비원이 달려 들어옴: 목소리, 빠른 발소리 → 잡힘
        b.rec.clear();
        b.eng.mapGuardForTest().placeForTest("vault", 400, 1100, 270);
        b.run(700);
        check(b.rec.has("vo_guard_alert"), "stop right there");
        check(b.rec.count("sfx_gstep") >= 2, "running steps: " + b.rec.count("sfx_gstep"));
        b.eng.mapGuardForTest().placeForTest("vault", 400, 440, 90);
        b.run(200);
        eq(Outcome.CAUGHT, b.s().outcome, "caught");
        eq(1, b.rec.count("sfx_caught"), "caught stinger");
        eq(0f, b.rec.loop[Cue.L_ALARM], "alarm off");
    }

    static void audioHelpers() {
        check(AudioDirector.pan(0) == 0, "centre");
        check(AudioDirector.pan(-10000) == -Mix.PAN_MAX && AudioDirector.pan(10000) == Mix.PAN_MAX, "pan is limited");
        check(AudioDirector.pan(100) > 0 && AudioDirector.pan(100) < AudioDirector.pan(200), "pan grows with distance");
        eq(1f, AudioDirector.attenuation(0), "full at the source");
        check(Math.abs(AudioDirector.attenuation(Mix.GUARD_HALF_PX) - 0.5f) < 0.001f, "half at GUARD_HALF_PX");
        check(AudioDirector.attenuation(1200) < 0.2f, "quiet far away");
        // 이름표: 빠짐없이, 겹치지 않게
        for (int i = 0; i < Cue.COUNT; i++) {
            check(Cue.NAME[i] != null && Cue.GAIN[i] > 0 && Cue.PRIORITY[i] > 0, "cue " + i + " defined");
            eq(i, Cue.find(Cue.NAME[i]), "cue name unique");
        }
        for (int i = 0; i < Cue.LOOP_COUNT; i++) eq(i, Cue.findLoop(Cue.LOOP_NAME[i]), "loop name unique");
        check(Cue.PRIORITY[Cue.STEP] < Cue.PRIORITY[Cue.UI_OK] && Cue.PRIORITY[Cue.UI_OK] < Cue.PRIORITY[Cue.DIAL_TICK]
                && Cue.PRIORITY[Cue.DIAL_TICK] < Cue.PRIORITY[Cue.GUARD_ALERT], "steps never starve ui / dial / stings");
    }
}
