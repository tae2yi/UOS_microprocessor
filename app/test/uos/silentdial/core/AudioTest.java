package uos.silentdial.core;

import java.util.ArrayList;
import java.util.List;

import uos.silentdial.core.Types.Difficulty;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;
import uos.silentdial.core.Types.SafeStage;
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
                if (c.type == OutputCmd.Type.SOUND || c.type == OutputCmd.Type.TONE || c.type == OutputCmd.Type.VIB_TICK) dir.command(c, before, after, t);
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
            while (!GameEngine.levelName(d).equals(GameEngine.singleMenu(s().map)[s().menuIndex])) press(BTN_DOWN);
            press(BTN_CENTER);
            eq(Phase.INTRO, s().phase, "intro");
            press(BTN_DOWN);
            run(GameConfig.READY_MS + 200);
            eq(Phase.PLAYING, s().phase, "playing");
        }

        boolean noPark;   // true: 경비원을 건드리지 않음 (데모: 대본대로 움직여야 함)
        void parkGuard() {
            if (noPark) return;
            for (int i = 0; i < eng.guardCountForTest(); i++) {   // HARD는 2명
                if ("vault".equals(eng.roomForTest())) eng.mapGuardForTest(i).placeForTest("storage", 700, 1150, 0);
                else eng.mapGuardForTest(i).placeForTest("vault", 700, 1150, 0);
            }
        }

        /** 타이틀 → DEMO (난이도 없이 인트로, 건너뜀) → PLAYING. */
        void startDemo() {
            run(100);
            press(BTN_CENTER);   // SINGLE PLAY
            while (!"DEMO".equals(GameEngine.singleMenu(true)[s().menuIndex])) press(BTN_UP);
            press(BTN_CENTER);
            eq(Phase.INTRO, s().phase, "intro");
            press(BTN_DOWN);
            eq(Phase.READY, s().phase, "ready");
            run(GameConfig.READY_MS + 200);
            eq(Phase.PLAYING, s().phase, "playing");
        }

        void aimDrill() {
            RenderSnapshot s = s();
            int v = Math.round((s.drillZoneLo + s.drillZoneHi) / 2 * GameConfig.DIAL_MAX);
            if (v != s.dialValue) handle(GameEvent.dial(t, v, 5f));
        }
        /** DRILL: 구간에 맞춰 CENTER를 누른 채 관통까지 (놓지는 않음). */
        void drillThrough() {
            aimDrill();
            if (!s().drillOn) down(BTN_CENTER);
            for (int i = 0; i < 2000 && !s().drillThrough; i++) {
                if (!s().drillOn && !s().drillLocked) down(BTN_CENTER);   // 과열 잠금이 풀리면 다시 누름
                aimDrill(); parkGuard(); run(50);
            }
            check(s().drillThrough, "drilled through");
        }
        /** 메인 금고의 DRILL → BLOW → PICK을 제대로 해서 DIAL 단계까지. */
        void crackStages() {
            if (s().safeStage == SafeStage.DRILL) { drillThrough(); up(BTN_CENTER); }
            if (s().safeStage == SafeStage.BLOW) { breath(); quiet(GameConfig.BLOW_CLEAR_MS + 100); }
            if (s().safeStage == SafeStage.PICK) {
                int[] a = eng.pickAnglesForTest();
                for (int i = s().wireIndex; i < a.length; i++) { quiet(GameConfig.PICK_ATTEMPT_MS); dial(a[i], 5); parkGuard(); press(BTN_CENTER); }
                quiet(GameConfig.PICK_DONE_MS + 100);
            }
            eq(SafeStage.DIAL, s().safeStage, "dial stage");
        }
        /** 안쪽 문을 열고 메인 금고 화면(DRILL 단계)까지. */
        void toMainSafe() {
            eng.placeForTest("storage", 400, 300);
            quiet(100);
            parkGuard(); press(BTN_CENTER);
            for (int k : eng.lockForTest(1).code) { parkGuard(); press(k); }
            quiet(GameConfig.OPENING_MS + 200);
            eng.placeForTest("vault", 400, 410);
            quiet(100);
            parkGuard(); press(BTN_CENTER);
            eq(Mode.SAFE, s().mode, "main safe");
            eq(SafeStage.DRILL, s().safeStage, "drill stage");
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
        b.start(0, Difficulty.HARD);     // 금고마다 숫자 2개
        b.cover(true);                   // 손전등을 가려 둠 (감시에 안 걸리게)
        eq(1, b.rec.count("sfx_light_off"), "light off");
        check(Math.abs(b.rec.loop[Cue.L_STEALTH] - Mix.DUCK_SAFE) < 0.05f, "music ducked on the safe screen: " + b.rec.loop[Cue.L_STEALTH]);
        b.rec.clear();

        // 다이얼 한 칸 = 틱 하나
        int code = b.eng.lockForTest(0).code[0];
        int wrong = code > 50 ? code - 20 : code + 20;
        b.dial(wrong, 5); b.dial(wrong + 1, 5); b.dial(wrong, 5);
        eq(3, b.rec.count("sfx_dial_tick"), "one tick per dial step");
        // tick.sound=0 (vib.properties, 12/17): 진동만 나고 스피커 틱 소리는 없음
        try {
            VibTuning.applyText("tick.sound=0\n");
            b.rec.clear();
            b.dial(wrong + 1, 5); b.dial(wrong, 5);
            eq(0, b.rec.count("sfx_dial_tick"), "tick.sound=0 mutes the dial tick");
        } finally { VibTuning.reset(); }
        b.press(BTN_CENTER);
        eq(1, b.rec.count("sfx_dial_wrong"), "wrong number");
        check(!b.rec.has("sfx_key_wrong") && !b.rec.has("sfx_timeout"), "not a keypad / timeout sound");

        // 입김 힌트는 숫자 확정 소리가 아님
        b.breath(); b.run(100);
        eq(1, b.rec.count("sfx_hint"), "breath hint chime");
        check(!b.rec.has("sfx_dial_set"), "hint is not a digit");

        // 청진기는 없앰 (12/09): UP은 소리가 없고 정답 칸에서도 딸깍이 없음
        b.press(BTN_UP);
        b.dial(code, 5);
        check(!b.rec.has("sfx_item") && !b.rec.has("sfx_dial_near"), "no stethoscope sounds: " + b.rec.cues);

        // 첫 숫자: 확정 소리
        b.rec.clear();
        b.press(BTN_CENTER);
        eq(1, b.rec.count("sfx_dial_set"), "digit locked in");
        check(!b.rec.has("sfx_hint") && !b.rec.has("sfx_safe_unlock"), "digit is not a hint or an unlock");

        // 마지막 숫자: 빗장 → 조금 뒤 문
        b.rec.clear();
        b.dial(b.eng.lockForTest(0).code[1], 5);
        b.press(BTN_CENTER);
        eq(Mode.OPENING, b.s().mode, "opening");
        check(b.rec.has("sfx_safe_unlock") && !b.rec.has("sfx_dial_set") && !b.rec.has("sfx_bolt"), "unlock: " + b.rec.cues);
        b.run(Mix.SAFE_OPEN_AFTER_MS + 100);
        eq(1, b.rec.count("sfx_safe_open"), "door swings after the bolts");
        b.run(GameConfig.OPENING_MS);
        eq(1, b.s().lockIndex, "second safe");
        check(!b.rec.has("sfx_drill_start") && b.rec.loop[Cue.L_DRILL] == 0f, "no drill in the safes-only game");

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

        // 금고만 버전은 온라인 기록에 올리지 않음 (묻지 않음, 12/11 이니셜 입력 없앰)
        eq(GameEngine.POST_NONE, d.s().post, "nothing to post");
        d.rec.clear();
        d.press(BTN_CENTER);
        eq(Phase.TITLE, d.s().phase, "title");
        eq(1, d.rec.count("sfx_ui_ok"), "back to title");
        eq(1f, d.rec.loop[Cue.L_TITLE], "title music");
    }

    static void audioWalk() throws Exception {
        Bench b = new Bench(7, true, true);
        b.start(0, Difficulty.EASY);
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
        b.start(0, Difficulty.EASY);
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
        c.start(0, Difficulty.EASY);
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
        b.press(BTN_CENTER); b.press(BTN_UP);   // SINGLE PLAY → DEMO
        b.press(BTN_CENTER);
        eq(Phase.INTRO, b.s().phase, "demo plays the intro first");
        b.press(BTN_DOWN);
        eq(Phase.READY, b.s().phase, "READY after the intro");
        eq(1, b.rec.count("sfx_ready"), "ready sound");
        b.run(GameConfig.READY_MS + 200);
        eq(Phase.PLAYING, b.s().phase, "playing");
        check(b.rec.loop[Cue.L_AMB] > 0.9f && b.rec.loop[Cue.L_STEALTH] > 0, "ambience + stealth music");
        b.rec.clear();
        b.cover(true);   // 경비원은 판 시작 5초 뒤 스스로 들어온다 (12/17). 미리 꺼 둠
        eq(1, b.rec.count("sfx_light_off"), "light off");
        for (int i = 0; i < 600 && b.s().tutStep != 3; i++) b.run(50);
        eq(3, b.s().tutStep, "guard pass over");
        b.run(200);   // 나가는 문 소리는 경비원이 복도를 나간 다음 소리 프레임에서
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
        b.noPark = true;
        b.crackStages();
        check(b.rec.has("sfx_drill_start") && b.rec.has("sfx_drill_through") && b.rec.has("sfx_blow") && b.rec.has("sfx_pick_set") && b.rec.has("sfx_relock_open"),
                "drill, breath, picks: " + b.rec.cues);
        check(!b.rec.has("sfx_dial_tick") && !b.rec.has("sfx_glass_break"), "no dial ticks before the dial stage: " + b.rec.cues);
        b.dial(GameConfig.DEMO_MAIN_CODE - 1, 5); b.dial(GameConfig.DEMO_MAIN_CODE, 5);
        eq(2, b.rec.count("sfx_dial_tick"), "dial ticks");
        b.press(BTN_CENTER);
        check(b.rec.has("sfx_bolt") && !b.rec.has("sfx_safe_unlock"), "main safe: heavy bolts");
        b.run(GameConfig.MAIN_OPENING_MS + 200);
        eq(Phase.ESCAPE, b.s().phase, "escape");
        check(b.rec.has("sfx_wheel") && b.rec.has("sfx_door_heavy") && b.rec.has("sfx_ledger"), "opening beats: " + b.rec.cues);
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
        eq(Phase.ENDING, b.s().phase, "ending cut");
        check(!b.rec.has("sfx_clear") && b.rec.has("sfx_door_heavy"), "out the door; the success sound waits for DAWN: " + b.rec.cues);
    }

    static void audioInspect() throws Exception {
        Bench b = new Bench(11, true, true);
        b.start(0, Difficulty.EASY);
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
        b.start(0, Difficulty.EASY);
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
        b.start(0, Difficulty.EASY);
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
        b.toMainSafe();
        b.crackStages();
        b.rec.clear();
        for (int v : b.eng.lockForTest(2).code) { b.parkGuard(); b.dial(v, 5); b.parkGuard(); b.press(BTN_CENTER); }
        eq(Mode.OPENING, b.s().mode, "opening");
        // 열림 연출: 빗장 → 손잡이 → 문 → 장부 → 경보 (GameConfig.MAIN_OPEN_*)
        eq(1, b.rec.count("sfx_bolt"), "bolts at once");
        check(!b.rec.has("sfx_wheel") && !b.rec.has("sfx_safe_unlock") && !b.rec.has("sfx_safe_open"), "not the small-safe sounds: " + b.rec.cues);
        b.quiet(GameConfig.MAIN_OPEN_WHEEL_MS + 100);
        check(b.rec.has("sfx_wheel") && !b.rec.has("sfx_door_heavy"), "wheel turns: " + b.rec.cues);
        b.quiet(GameConfig.MAIN_OPEN_DOOR_MS - GameConfig.MAIN_OPEN_WHEEL_MS);
        check(b.rec.has("sfx_door_heavy") && !b.rec.has("sfx_ledger"), "door swings: " + b.rec.cues);
        b.quiet(GameConfig.MAIN_OPEN_LEDGER_MS - GameConfig.MAIN_OPEN_DOOR_MS);
        check(b.rec.has("sfx_ledger") && !b.rec.has("sfx_alarm_start"), "ledger: " + b.rec.cues);
        b.quiet(GameConfig.MAIN_OPENING_MS - GameConfig.MAIN_OPEN_LEDGER_MS + 200);
        eq(Phase.ESCAPE, b.s().phase, "escape");
        eq(1, b.rec.count("sfx_bolt") + b.rec.count("sfx_wheel") + b.rec.count("sfx_door_heavy") + b.rec.count("sfx_ledger") - 3, "each beat once");
        eq(1, b.rec.count("sfx_alarm_start"), "alarm once (in the opening or at the escape, not both)");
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
        eq(Phase.ENDING, b.s().phase, "ending cut");
        eq(1, b.rec.count("sfx_caught"), "caught stinger");
        eq(0f, b.rec.loop[Cue.L_ALARM], "alarm off");
        b.run(EndingScript.of(Outcome.CAUGHT)[0].durMs + 200);
        eq(Phase.RESULT, b.s().phase, "result");
        eq(1, b.rec.count("sfx_caught"), "no second stinger on the result screen");
    }

    /** 메인 금고 단계의 소리: 드릴(시작·반복·멈춤·관통), 유리, 쓸기/입김, 철사(가까울수록 높고 큼), 걸쇠. 다이얼 틱은 DIAL 단계만. */
    static void audioMainSafe() throws Exception {
        Bench b = new Bench(21, true, true);
        b.start(0, Difficulty.EASY);
        b.toMainSafe();
        b.rec.clear();
        // 드릴: 강도에 따라 반복 소리 크기만 바뀐다
        int lo = Math.round((b.s().drillZoneLo - 0.08f) * GameConfig.DIAL_MAX), hi = Math.round((b.s().drillZoneHi + 0.08f) * GameConfig.DIAL_MAX);
        b.handle(GameEvent.dial(b.t, lo, 5f));
        check(!b.rec.has("sfx_dial_tick"), "the dial is the drill's power here, no tumbler tick");
        eq(0f, b.rec.loop[Cue.L_DRILL], "drill off");
        b.down(BTN_CENTER); b.quiet(300);
        eq(1, b.rec.count("sfx_drill_start"), "drill start");
        eq(Mix.DRILL_UNDER, b.rec.loop[Cue.L_DRILL], "soft");
        b.aimDrill(); b.quiet(300);
        eq(Mix.DRILL_IN, b.rec.loop[Cue.L_DRILL], "biting");
        b.handle(GameEvent.dial(b.t, hi, 5f)); b.quiet(300);
        eq(Mix.DRILL_OVER, b.rec.loop[Cue.L_DRILL], "straining");
        b.up(BTN_CENTER); b.quiet(300);
        eq(1, b.rec.count("sfx_drill_stop"), "drill stop");
        eq(0f, b.rec.loop[Cue.L_DRILL], "loop off");
        check(!b.rec.has("sfx_noise") && !b.rec.has("sfx_dial_tick"), "the drill's own noise only: " + b.rec.cues);
        // 관통 → 늦게 놓음: 유리 (드릴 멈춤 소리는 유리에 묻힘)
        b.rec.clear();
        b.drillThrough();
        eq(1, b.rec.count("sfx_drill_through"), "break-through");
        eq(Mix.DRILL_FREE, b.rec.loop[Cue.L_DRILL], "free spin");
        int stops = b.rec.count("sfx_drill_stop");   // 도중에 과열로 쉬었으면 그때의 멈춤 소리
        b.quiet(GameConfig.DRILL_REACT_MS[0] + 200);
        eq(1, b.rec.count("sfx_glass_break"), "glass");
        eq(stops, b.rec.count("sfx_drill_stop"), "no stop sound under the glass: " + b.rec.cues);
        eq(0f, b.rec.loop[Cue.L_DRILL], "loop off after the glass");
        b.up(BTN_CENTER);
        // 다시 뚫고 제때 놓음
        b.rec.clear();
        b.drillThrough(); b.up(BTN_CENTER); b.quiet(200);
        eq(SafeStage.BLOW, b.s().safeStage, "blow");
        eq(1, b.rec.count("sfx_drill_stop"), "stop after the break-through");
        // 쓸기: 한 번에 한 소리, 좌우 번갈아. 입김 소리는 아님
        b.rec.clear();
        b.press(BTN_LEFT);
        float pan1 = b.rec.pans[Cue.BRUSH];
        b.press(BTN_RIGHT);
        eq(2, b.rec.count("sfx_brush"), "two strokes");
        check(pan1 * b.rec.pans[Cue.BRUSH] < 0, "left and right: " + pan1 + " / " + b.rec.pans[Cue.BRUSH]);
        for (int i = 2; i < GameConfig.BLOW_BRUSH_PRESSES; i++) { b.parkGuard(); b.press(i % 2 == 0 ? BTN_LEFT : BTN_RIGHT); }
        eq(GameConfig.BLOW_BRUSH_PRESSES, b.rec.count("sfx_brush"), "one per stroke");
        check(!b.rec.has("sfx_blow") && !b.rec.has("sfx_hint"), "brushing is not a breath: " + b.rec.cues);
        b.quiet(GameConfig.BLOW_CLEAR_MS + 100);
        eq(SafeStage.PICK, b.s().safeStage, "pick");
        // 철사: 멀면 낮고 작게, 가까우면 높고 크게, 맞으면 고정
        int[] a = b.eng.pickAnglesForTest();
        int dir = a[0] > 50 ? -1 : 1;
        b.rec.clear();
        b.dial(a[0] + 25 * dir, 5); b.parkGuard(); b.press(BTN_CENTER);
        eq(1, b.rec.count("sfx_pick_ting"), "ting");
        float g1 = b.rec.gains[Cue.PICK_TING], r1 = b.rec.rates[Cue.PICK_TING];
        b.quiet(GameConfig.PICK_ATTEMPT_MS);
        b.dial(a[0] + 5 * dir, 5); b.parkGuard(); b.press(BTN_CENTER);
        check(b.rec.gains[Cue.PICK_TING] > g1 && b.rec.rates[Cue.PICK_TING] > r1, "nearer: louder and higher");
        check(r1 >= Mix.PICK_TING_RATE_MIN && b.rec.rates[Cue.PICK_TING] <= Mix.PICK_TING_RATE_MAX, "rate in range");
        check(!b.rec.has("sfx_dial_tick") && !b.rec.has("sfx_dial_wrong") && !b.rec.has("sfx_pick_set") && !b.rec.has("sfx_radio_beep"), "not dial or radio sounds: " + b.rec.cues);
        float k1 = (r1 - Mix.PICK_TING_RATE_MIN) / (Mix.PICK_TING_RATE_MAX - Mix.PICK_TING_RATE_MIN);
        check(Math.abs(k1 - (1 - 25f / GameConfig.PICK_RANGE)) < 0.01f, "pitch follows the turn, deterministically: " + r1);
        b.quiet(GameConfig.PICK_ATTEMPT_MS);
        b.rec.clear();
        for (int i = 0; i < a.length; i++) { b.dial(a[i], 5); b.parkGuard(); b.press(BTN_CENTER); b.quiet(GameConfig.PICK_ATTEMPT_MS); }
        eq(a.length, b.rec.count("sfx_pick_set"), "one click per wire");
        b.quiet(Mix.RELOCK_AFTER_SET_MS + 100);
        eq(1, b.rec.count("sfx_relock_open"), "relocker");
        check(!b.rec.has("sfx_pick_ting"), "a set wire does not ting");
        b.quiet(GameConfig.PICK_DONE_MS);
        eq(SafeStage.DIAL, b.s().safeStage, "dial");
        b.rec.clear();
        b.dial(b.s().dialValue > 50 ? b.s().dialValue - 1 : b.s().dialValue + 1, 5);
        eq(1, b.rec.count("sfx_dial_tick"), "dial ticks again in the dial stage");
    }

    /** 엔딩 컷: 결과음은 한 번. 영상 장면은 음악을 끄고(영상이 제 소리를 냄), 편지 장면에는 잔잔한 음악과 편지 펴는 소리. */
    static void audioEnding() throws Exception {
        Bench b = new Bench(21, true, true);
        b.start(0, Difficulty.EASY);
        b.toMainSafe();
        b.crackStages();
        for (int v : b.eng.lockForTest(2).code) { b.parkGuard(); b.dial(v, 5); b.parkGuard(); b.press(BTN_CENTER); }
        b.quiet(GameConfig.MAIN_OPENING_MS + 200);
        b.eng.placeForTest("corridor", 400, 1180);
        b.rec.clear();
        b.parkGuard(); b.hold(BTN_DOWN, 300);
        eq(Phase.ENDING, b.s().phase, "ending");
        EndingScript.Shot[] sh = EndingScript.of(Outcome.CLEAR);
        eq(0, b.rec.count("sfx_clear"), "no stinger at the exit");
        eq(1, b.rec.count("sfx_door_heavy"), "pushing the door open");
        check(!b.rec.has("sfx_letter"), "no letter yet");
        b.run(EndingScript.LEAD_IN_MS + sh[0].durMs - 600);
        eq(0, b.s().endShot, "first shot (OUT)");
        eq(0, b.rec.count("sfx_clear"), "still tense through OUT");
        check(b.rec.loop[Cue.L_TITLE] == 0f && b.rec.loop[Cue.L_ESCAPE] == 0f && b.rec.loop[Cue.L_AMB] == 0f && b.rec.loop[Cue.L_ALARM] > 0f,
                "OUT: the video's sound and the alarm behind");
        b.run(700);
        eq(1, b.s().endShot, "DAWN");
        eq(1, b.rec.count("sfx_clear"), "the stinger comes with DAWN, once");
        eq(0f, b.rec.loop[Cue.L_ALARM], "the alarm is gone at dawn");
        b.run(sh[1].durMs - 700);
        eq(1, b.s().endShot, "second shot");
        eq(0f, b.rec.loop[Cue.L_TITLE], "still the video's sound");
        b.run(1000);
        eq(EndingScript.Kind.LETTER, sh[b.s().endShot].kind, "letter shot");
        eq(1, b.rec.count("sfx_letter"), "letter unfolds");
        eq(Mix.ENDING_MUSIC, b.rec.loop[Cue.L_TITLE], "gentle music under the letter");
        b.run(sh[2].durMs);
        eq(3, b.s().endShot, "last shot");
        eq(0f, b.rec.loop[Cue.L_TITLE], "video again");
        b.run(sh[3].durMs);
        eq(Phase.RESULT, b.s().phase, "result");
        b.run(Mix.RESULT_MUSIC_AFTER_MS + 200);
        eq(1, b.rec.count("sfx_clear"), "no second stinger");
        eq(1, b.rec.count("sfx_letter"), "letter once");
        check(b.rec.loop[Cue.L_TITLE] > 0, "music on the result screen");
        check(!b.rec.has("sfx_heartbeat") && !b.rec.has("sfx_gstep") && !b.rec.has("sfx_ui_move"), "nothing else through the ending: " + b.rec.cues);

        // 영상이 없으면(Canvas) 영상 장면에도 음악. 건너뛰어도 결과음은 한 번
        Bench c = new Bench(21, true, false);
        c.start(0, Difficulty.EASY);
        c.cover(true);
        c.eng.placeForTest("vault", 700, 1150);
        c.rec.clear();
        for (int i = 0; i < 700 && c.s().phase == Phase.PLAYING; i++) c.quiet(1000);
        check(c.s().phase == Phase.ENDING && c.s().outcome == Outcome.TIMEOUT, "timeout ending");
        eq(1, c.rec.count("sfx_timeout"), "timeout stinger");
        check(!c.rec.has("sfx_dial_wrong") && !c.rec.has("sfx_letter"), "the engine's FAIL is not a wrong number: " + c.rec.cues);
        c.run(Mix.RESULT_MUSIC_AFTER_MS - 500);
        eq(0f, c.rec.loop[Cue.L_TITLE], "quiet for the stinger");
        c.run(700);
        eq(Phase.RESULT, c.s().phase, "one shot, then the result");
        Bench d = new Bench(21, true, false);
        d.start(0, Difficulty.EASY);
        d.eng.placeForTest("corridor", 400, 900);
        d.rec.clear();
        for (int i = 0; i < 200 && d.s().phase == Phase.PLAYING; i++) { d.eng.mapGuardForTest().placeForTest("corridor", 400, 720, 90); d.run(50); }
        check(d.s().phase == Phase.ENDING && d.s().outcome == Outcome.CAUGHT, "caught ending");
        d.run(GameConfig.ENDING_INPUT_GUARD_MS + 100);
        d.press(BTN_DOWN);
        eq(Phase.RESULT, d.s().phase, "skipped");
        eq(1, d.rec.count("sfx_caught"), "one stinger");
    }

    /** 대전 LOBBY: 들어가면 확인음, 타이틀 음악은 이어짐, 관제사 폰이 붙으면 확인음·떨어지면(LOST, LEAVE) 뒤로음. */
    static void audioLobby() throws Exception {
        Bench b = new Bench(1, true, true);
        b.run(200);
        eq(Phase.TITLE, b.s().phase, "title");
        b.handle(GameEvent.netLink(b.t, VersusTest.IP, 8080));   // 서버 열림
        while (!"MULTI PLAY".equals(b.s().titleMenu[b.s().menuIndex])) b.press(BTN_DOWN);
        b.rec.clear();
        b.press(BTN_CENTER);
        eq(Phase.LOBBY, b.s().phase, "lobby");
        eq(1, b.rec.count("sfx_ui_ok"), "entering the lobby: " + b.rec.cues);
        eq(1f, b.rec.loop[Cue.L_TITLE], "title music keeps playing in the lobby");
        b.run(1000);
        eq(1, b.rec.count("sfx_ui_ok"), "waiting is silent: " + b.rec.cues);
        eq(0, b.rec.count("sfx_ui_back"), "waiting is silent");

        b.handle(GameEvent.netCmd(b.t, GameEvent.NET_JOIN, 0, VersusTest.HQ));
        b.run(200);
        eq(VsState.LINK_CONNECTED, b.s().vs.link, "HQ connected");
        eq(2, b.rec.count("sfx_ui_ok"), "HQ joins");
        b.run(GameConfig.VS_LINK_TIMEOUT_MS + 300);   // 신호 없음 → LOST
        eq(VsState.LINK_LOST, b.s().vs.link, "HQ lost");
        eq(1, b.rec.count("sfx_ui_back"), "HQ drop");
        b.handle(GameEvent.netCmd(b.t, GameEvent.NET_ALIVE, 0, VersusTest.HQ));   // 같은 폰의 신호가 다시 옴
        b.run(200);
        eq(3, b.rec.count("sfx_ui_ok"), "HQ back");
        b.handle(GameEvent.netCmd(b.t, GameEvent.NET_LEAVE, 0, VersusTest.HQ));
        b.run(200);
        eq(VsState.LINK_WAITING, b.s().vs.link, "HQ left");
        eq(2, b.rec.count("sfx_ui_back"), "HQ leaves");
        eq(1f, b.rec.loop[Cue.L_TITLE], "still title music");

        b.press(BTN_LEFT);
        eq(Phase.TITLE, b.s().phase, "back to title");
        eq(3, b.rec.count("sfx_ui_back"), "lobby → title");

        // 이미 붙어 있는 관제사와 LOBBY에 들어감: 들어가는 확인음 하나만 (첫 스냅샷의 연결은 소리 없음)
        b.handle(GameEvent.netCmd(b.t, GameEvent.NET_JOIN, 0, VersusTest.HQ));
        b.run(200);
        while (!"MULTI PLAY".equals(b.s().titleMenu[b.s().menuIndex])) b.press(BTN_DOWN);
        b.rec.clear();
        b.press(BTN_CENTER);
        eq(Phase.LOBBY, b.s().phase, "lobby again");
        eq(VsState.LINK_CONNECTED, b.s().vs.link, "HQ already connected");
        b.run(200);
        eq(1, b.rec.count("sfx_ui_ok"), "only the enter sound: " + b.rec.cues);
        b.press(BTN_CENTER);
        eq(Phase.READY, b.s().phase, "start");
        eq(1, b.rec.count("sfx_ready"), "ready sound from the lobby");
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
