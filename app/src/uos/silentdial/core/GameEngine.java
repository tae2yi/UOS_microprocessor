package uos.silentdial.core;

import java.util.ArrayList;
import java.util.Random;

import uos.silentdial.core.Types.Difficulty;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;
import uos.silentdial.core.Types.Sound;

import static uos.silentdial.core.GameConfig.*;
import static uos.silentdial.core.Types.*;

/**
 * 게임 규칙 전부 (game-schema.md §5). 금고만 버전(MAP_ENABLED=false).
 *
 * 한 스레드(EngineThread)만 handle()을 부른다. 입력은 GameEvent, 출력은 OutputCmd.Sink와 RenderSnapshot뿐이다.
 * 시각은 이벤트의 tMs만 쓰고 난수는 시드로 만들어서, 같은 시드와 입력이면 같은 판이 나온다 (§3.2).
 */
public final class GameEngine {

    /** 장치 출력이 아닌 요청 (센서 보정). 테스트에서는 null이어도 된다. */
    public interface Host { void calibrateLight(boolean begin); }

    public static final long PRESENTATION_SEED = 20261205L;
    public static final int TITLE_ITEMS = 3;   // 시작 / 방법 / 랭킹

    public static final class Lock {
        public final int[] code;
        public final VibProfile profile;
        public final int[] entered;
        public boolean opened, tensHintUsed;

        Lock(int[] code, VibProfile profile) {
            this.code = code; this.profile = profile;
            entered = new int[code.length];
            java.util.Arrays.fill(entered, -1);
        }
    }

    public static final class Stats {
        public long playMs;
        public int safesOpened, wrongCount, caughtCount, hintCount, stethoUsed;
        public float maxSuspicion;
    }

    private final OutputCmd.Sink out;
    private final Host host;
    private final Random seeder;
    private final Ranking ranking;

    // ---- 상태 (§3.1) ----
    private Phase phase = Phase.BOOT;
    private Mode mode = Mode.SAFE;
    private Difficulty difficulty = Difficulty.NORMAL;
    private int menuIndex;
    private boolean presentation, kernelButtons;
    private long seed;
    private Lock[] locks;
    private int lockIndex, digitIndex;
    private int dialValue;
    private float dialSpeed;
    private long lastDialMs;
    private boolean lightCovered;
    private float suspicion;
    private long timeLeftMs;
    private int stethoLeft;
    private long stethoUntilMs;
    private final CycleGuard guard = new CycleGuard();
    private Stats stats = new Stats();
    private Outcome outcome = Outcome.NONE;
    private int score;
    private boolean rankEntry;
    private final StringBuilder initials = new StringBuilder();
    private String hintText;
    private long hintUntilMs;

    // ---- 시각 ----
    private long now, lastTickMs = -1, phaseStartMs, modeStartMs;
    private long centerDownMs = -1;
    private boolean stepReturned;

    // ---- 보드 출력 중복 제거 (상태성 장치는 바뀔 때만) ----
    private int lastLed = -1, lastDuty = -1;
    private String lastFnd, lastL1, lastL2;

    private volatile RenderSnapshot snapshot;

    public GameEngine(OutputCmd.Sink out, Host host, long seed, Ranking ranking) {
        this.out = out; this.host = host;
        this.seeder = new Random(seed);
        this.ranking = ranking != null ? ranking : new Ranking();
        snapshot = buildSnapshot();
    }

    public RenderSnapshot snapshot() { return snapshot; }

    // =====================================================================
    // 입력
    // =====================================================================

    public void handle(GameEvent e) {
        now = e.tMs;
        switch (e.type) {
            case TICK: onTick(); break;
            case BUTTON:
                if (e.c == 1) kernelButtons = true;
                if (e.b == 1) onPress(e.a); else onRelease(e.a);
                break;
            case DIAL_CHANGED: onDial(e.a, e.f); break;
            case DIAL_IDLE: dialSpeed = 0; break;
            case LIGHT_COVERED: lightCovered = true; break;
            case LIGHT_EXPOSED: lightCovered = false; break;
            case BREATH_DETECTED: onBreath(); break;
            case CLIMATE_SAMPLE: break;   // 화면 디버그용, 규칙에는 안 씀
            case TOUCH: onTouch(e.a); break;
        }
        // 오답·적발로 100이 되면 다음 틱을 기다리지 않고 바로 CAUGHT
        if (phase == Phase.PLAYING && mode == Mode.SAFE && suspicion >= 100) finish(Outcome.CAUGHT);
        refreshBoard();
        snapshot = buildSnapshot();
    }

    private void onTick() {
        long dt = lastTickMs < 0 ? 0 : Math.max(0, Math.min(250, now - lastTickMs));
        lastTickMs = now;
        if (now - lastDialMs > DIAL_IDLE_MS) dialSpeed = 0;
        switch (phase) {
            case BOOT: enter(Phase.TITLE); break;
            case READY:
                if (now - phaseStartMs >= READY_MS) {
                    if (host != null) host.calibrateLight(false);
                    enter(Phase.PLAYING);
                }
                break;
            case PLAYING:
                if (centerDownMs >= 0 && now - centerDownMs >= LONG_PRESS_MS) { centerDownMs = -1; pause(); break; }
                playTick(dt);
                break;
            default: break;
        }
    }

    private void onPress(int id) {
        switch (phase) {
            case TITLE:
                if (id == BTN_UP) menuIndex = (menuIndex + TITLE_ITEMS - 1) % TITLE_ITEMS;
                else if (id == BTN_DOWN) menuIndex = (menuIndex + 1) % TITLE_ITEMS;
                else if (id == BTN_CENTER) {
                    if (menuIndex == 0) { enter(Phase.DIFFICULTY); menuIndex = difficulty.ordinal(); }
                    else enter(menuIndex == 1 ? Phase.HOW_TO : Phase.RANKING);
                }
                break;
            case HOW_TO:
            case RANKING:
                if (id == BTN_CENTER || id == BTN_LEFT) enterTitle();
                break;
            case DIFFICULTY: {
                int n = Difficulty.values().length;
                if (id == BTN_UP) menuIndex = (menuIndex + n - 1) % n;
                else if (id == BTN_DOWN) menuIndex = (menuIndex + 1) % n;
                else if (id == BTN_LEFT) enterTitle();
                else if (id == BTN_CENTER) { difficulty = Difficulty.values()[menuIndex]; enter(Phase.INTRO); }
                break;
            }
            case INTRO:
                if (id == BTN_CENTER) newGame();
                break;
            case PLAYING:
                if (mode != Mode.SAFE) break;
                if (id == BTN_CENTER) {
                    // 수정 드라이버면 뗄 때 짧게/길게를 가린다. 기존 드라이버는 눌림만 오므로 바로 확정.
                    if (kernelButtons) centerDownMs = now; else confirm();
                } else if (id == BTN_UP) stetho();
                else if (id == BTN_LEFT) cancelDigit();
                break;
            case PAUSED:
                if (id == BTN_CENTER) resume();
                else if (id == BTN_DOWN) newGame();
                else if (id == BTN_LEFT) enterTitle();
                break;
            case RESULT:
                resultPress(id);
                break;
            default: break;
        }
    }

    private void onRelease(int id) {
        if (id != BTN_CENTER || centerDownMs < 0) return;
        long held = now - centerDownMs;
        centerDownMs = -1;
        if (phase == Phase.PLAYING && mode == Mode.SAFE && held < LONG_PRESS_MS) confirm();
    }

    private void onTouch(int kind) {
        if (kind == GameEvent.TOUCH_PAUSE) {
            if (phase == Phase.PLAYING) pause();
            else if (phase == Phase.PAUSED) resume();
        } else if (kind == GameEvent.TOUCH_PRESENTATION && phase == Phase.TITLE) {
            presentation = !presentation;
        }
    }

    // =====================================================================
    // 금고 (§5.2, §5.5)
    // =====================================================================

    private boolean dialing() { return phase == Phase.PLAYING && mode == Mode.SAFE; }

    private void onDial(int value, float speed) {
        dialValue = value; dialSpeed = speed; lastDialMs = now;
        if (!dialing()) return;
        if (speed > NOISE_SPEED) guard.pull();
        if (guard.watching()) {
            if (guard.canViolate()) violate(CAUGHT_MOVE_PENALTY);
            return;   // 감시 중에는 진동 정지
        }
        // 세기를 먼저 바꾸고 틱을 보낸다: 커널 드라이버는 SET_DUTY가 진행 중인 패턴(틱)을 취소하고,
        // 패턴이 끝나면 마지막 SET_DUTY 세기로 돌아간다 (§7.1).
        updateVib();
        int d = distance();
        out.send(OutputCmd.vibTick(profile().tickMs(d), 100));
        if (stethoActive() && d == 0) out.send(OutputCmd.piezo(Sound.CLICK));
    }

    private void confirm() {
        Lock l = locks[lockIndex];
        if (dialValue == l.code[digitIndex]) {
            l.entered[digitIndex] = dialValue;
            digitIndex++;
            if (digitIndex >= l.code.length) { openLock(); return; }
            out.send(OutputCmd.piezo(Sound.OK));
            updateVib();
        } else {
            suspicion = clamp(suspicion + WRONG_PENALTY);
            stats.wrongCount++;
            out.send(OutputCmd.piezo(Sound.FAIL));
        }
    }

    private void cancelDigit() {
        if (digitIndex == 0) return;
        digitIndex--;
        locks[lockIndex].entered[digitIndex] = -1;
        suspicion = clamp(suspicion + CANCEL_PENALTY);
        updateVib();
    }

    private void stetho() {
        if (stethoLeft <= 0 || stethoActive()) return;
        stethoLeft--;
        stats.stethoUsed++;
        stethoUntilMs = now + STETHO_DURATION_MS;
        out.send(OutputCmd.piezo(Sound.CLICK));
        updateVib();
    }

    /** 금고만 버전 입김 힌트: 지금 숫자의 십의 자리 (금고당 1회). */
    private void onBreath() {
        if (!dialing()) return;
        Lock l = locks[lockIndex];
        if (l.tensHintUsed) return;
        l.tensHintUsed = true;
        stats.hintCount++;
        hintText = (l.code[digitIndex] / 10) + "x";
        hintUntilMs = now + HINT_SHOW_MS;
        out.send(OutputCmd.piezo(Sound.OK));
    }

    private void openLock() {
        locks[lockIndex].opened = true;
        stats.safesOpened++;
        mode = Mode.OPENING;
        modeStartMs = now;
        stepReturned = false;
        hintText = null;
        updateVib();
        out.send(OutputCmd.piezo(Sound.OPEN));
        out.send(OutputCmd.step(OPEN_STEPS, STEP_INTERVAL_MS));
    }

    private void violate(int penalty) {
        guard.markViolated();
        stats.caughtCount++;
        suspicion = clamp(suspicion + penalty);
        out.send(OutputCmd.piezo(Sound.WARN));
    }

    private boolean stethoActive() { return stethoUntilMs != 0 && now < stethoUntilMs; }

    private VibProfile profile() {
        VibProfile p = locks[lockIndex].profile;
        return stethoActive() ? p.easier() : p;
    }

    private int distance() { return Math.abs(dialValue - locks[lockIndex].code[digitIndex]); }

    /** 연속 진동 세기. 금고를 돌리는 중이 아니거나 감시 중이면 0. */
    private void updateVib() {
        int duty = dialing() && !guard.watching() ? profile().duty(distance()) : 0;
        if (duty != lastDuty) {
            out.send(duty == 0 ? OutputCmd.vibStop() : OutputCmd.vibLevel(duty));
            lastDuty = duty;
        }
    }

    // =====================================================================
    // 매 TICK (§5.3.1, §5.4)
    // =====================================================================

    private void playTick(long dt) {
        if (mode == Mode.OPENING) {   // 타이머와 경비원 멈춤
            long t = now - modeStartMs;
            if (!stepReturned && t >= 1000) { out.send(OutputCmd.step(-OPEN_STEPS, STEP_INTERVAL_MS)); stepReturned = true; }
            if (t >= OPENING_MS) nextLock();
            return;
        }
        stats.playMs += dt;
        timeLeftMs -= dt;

        int level = guard.tick(dt);
        if (level == 1) out.send(OutputCmd.piezo(Sound.STEP));
        if (level >= 0) updateVib();   // 감시 시작·끝에서 진동 정지·재개
        if (guard.canViolate() && !lightCovered) violate(CAUGHT_LIGHT_PENALTY);

        float s = dt / 1000f;
        if (dialSpeed > NOISE_SPEED) suspicion += (dialSpeed - NOISE_SPEED) * NOISE_GAIN * s;
        else if (guard.level() == 0) suspicion -= SUSPICION_DECAY * s;
        suspicion = clamp(suspicion);
        if (suspicion > stats.maxSuspicion) stats.maxSuspicion = suspicion;

        if (stethoUntilMs != 0 && now >= stethoUntilMs) { stethoUntilMs = 0; updateVib(); }
        if (hintText != null && now >= hintUntilMs) hintText = null;

        if (suspicion >= 100) finish(Outcome.CAUGHT);
        else if (timeLeftMs <= 0) { timeLeftMs = 0; finish(Outcome.TIMEOUT); }
    }

    private void nextLock() {
        if (lockIndex + 1 >= locks.length) { finish(Outcome.CLEAR); return; }
        lockIndex++;
        digitIndex = 0;
        mode = Mode.SAFE;
        modeStartMs = now;
        updateVib();
    }

    // =====================================================================
    // 단계 전이 (§5.1)
    // =====================================================================

    private void enter(Phase p) {
        phase = p;
        phaseStartMs = now;
        if (p != Phase.PLAYING) centerDownMs = -1;
        updateVib();
    }

    private void enterTitle() { enter(Phase.TITLE); menuIndex = 0; }

    private void newGame() {
        seed = presentation ? PRESENTATION_SEED : seeder.nextLong();
        Random r = new Random(seed);
        locks = new Lock[SAFE_COUNT];
        for (int i = 0; i < SAFE_COUNT; i++) {
            int[] code = new int[difficulty.digits[i]];
            for (int k = 0; k < code.length; k++) {
                int v;
                do { v = CODE_MIN + r.nextInt(CODE_MAX - CODE_MIN + 1); } while (k > 0 && v == code[k - 1]);
                code[k] = v;
            }
            locks[i] = new Lock(code, difficulty.profiles[i]);
        }
        lockIndex = 0; digitIndex = 0;
        mode = Mode.SAFE;
        suspicion = 0;
        timeLeftMs = difficulty.timeLimitSec * 1000L;
        stethoLeft = STETHO_COUNT; stethoUntilMs = 0;
        guard.reset();
        stats = new Stats();
        outcome = Outcome.NONE; score = 0; rankEntry = false; initials.setLength(0);
        hintText = null;
        enter(Phase.READY);
        if (host != null) host.calibrateLight(true);   // READY 3초 동안 CDS 밝음 기준
    }

    private void pause() { enter(Phase.PAUSED); }

    private void resume() {
        phase = Phase.PLAYING;   // 상태는 그대로, 타이머만 다시 흐름
        updateVib();
    }

    private void finish(Outcome o) {
        outcome = o;
        stethoUntilMs = 0;
        score = score(stats.safesOpened, o == Outcome.CLEAR, (int) (timeLeftMs / 1000), 0, false,
                Math.round(stats.maxSuspicion), stats.wrongCount, 0, stats.hintCount, stats.stethoUsed);
        rankEntry = ranking.qualifies(score);
        initials.setLength(0);
        enter(Phase.RESULT);
        out.send(OutputCmd.piezo(o == Outcome.CLEAR ? Sound.CLEAR : o == Outcome.CAUGHT ? Sound.SIREN : Sound.FAIL));
    }

    private void resultPress(int id) {
        if (!rankEntry) { if (id == BTN_CENTER) enterTitle(); return; }
        if (id == BTN_CENTER) {
            initials.append(currentLetter());
            if (initials.length() == 3) saveRank();
        } else if (id == BTN_LEFT && initials.length() > 0) {
            initials.setLength(initials.length() - 1);
        } else if (id == BTN_DOWN) {
            rankEntry = false;   // 건너뛰기
        }
    }

    private void saveRank() {
        int flags = (stats.hintCount > 0 ? 1 : 0) | (stats.stethoUsed > 0 ? 2 : 0) | (difficulty.ordinal() << 3);
        int clearSec = outcome == Outcome.CLEAR ? (int) Math.min(0xFFFE, stats.playMs / 1000) : 0xFFFF;
        ranking.add(new Ranking.Entry(initials.toString(), stats.safesOpened, clearSec,
                Math.round(stats.maxSuspicion), flags, score));
        out.send(OutputCmd.eepromSave(ranking.encode()));
        rankEntry = false;
    }

    private char currentLetter() { return (char) ('A' + Math.min(25, dialValue * 26 / (DIAL_MAX + 1))); }

    /** 점수 (§6, 잠정). 금고만 버전은 escapeLeftSec=0, escaped=false. */
    public static int score(int opened, boolean clear, int timeLeftSec, int escapeLeftSec, boolean escaped,
                            int maxSuspicion, int wrong, int keypadWrong, int hints, int stetho) {
        int s = opened * 1000 + (escaped ? 1000 : 0)
                + (clear ? timeLeftSec * 5 + escapeLeftSec * 10 : 0)
                + (100 - maxSuspicion) * 3
                - wrong * 30 - keypadWrong * 30 - hints * 100 - stetho * 50;
        return Math.max(0, Math.min(65535, s));
    }

    private static float clamp(float v) { return v < 0 ? 0 : v > 100 ? 100 : v; }

    // =====================================================================
    // 보드 출력 (§8.2)
    // =====================================================================

    private void refreshBoard() {
        int led = 0;
        if (phase == Phase.PLAYING) {
            if (guard.watching()) led = blink(250) ? 0xFF : 0;
            else led = (1 << (2 * guard.level())) - 1;
        } else if (phase == Phase.RESULT && outcome == Outcome.CAUGHT) {
            led = blink(250) ? 0xFF : 0;
        }
        if (led != lastLed) { out.send(OutputCmd.led(led)); lastLed = led; }

        String fnd = fndText();
        if (!fnd.equals(lastFnd)) { out.send(OutputCmd.fnd(fnd)); lastFnd = fnd; }

        String[] lcd = lcdText();
        String l1 = pad(lcd[0]), l2 = pad(lcd[1]);
        if (!l1.equals(lastL1) || !l2.equals(lastL2)) { out.send(OutputCmd.lcd(l1, l2)); lastL1 = l1; lastL2 = l2; }
    }

    private boolean blink(int ms) { return (now / ms) % 2 == 0; }

    private String fndText() {
        switch (phase) {
            case PLAYING: case PAUSED: {
                long sec = (timeLeftMs + 999) / 1000;
                int digit = Math.min(digitIndex, locks[lockIndex].code.length - 1);
                return "" + (lockIndex + 1) + (digit + 1) + two(sec / 60) + two(sec % 60);
            }
            case RESULT: return String.valueOf(1000000 + Math.min(score, 999999)).substring(1);
            default: return "000000";
        }
    }

    private String[] lcdText() {
        switch (phase) {
            case BOOT:
            case TITLE: return new String[] { "  SILENT  DIAL", "> " + new String[] { "START", "HOW TO PLAY", "RANKING" }[menuIndex] };
            case HOW_TO: return new String[] { "HOW TO PLAY", "SEE THE SCREEN" };
            case RANKING: {
                if (ranking.entries().isEmpty()) return new String[] { "RANKING TOP 5", "NO RECORD" };
                Ranking.Entry e = ranking.entries().get(0);
                return new String[] { "RANKING TOP 5", "1 " + e.initials + "  " + e.score };
            }
            case DIFFICULTY: return new String[] { "SELECT LEVEL", "> " + Difficulty.values()[menuIndex].name() };
            case INTRO: return new String[] { "THE VAULT", "CENTER: START" };
            case READY: return new String[] { "GET READY  " + Math.max(1, (READY_MS - (now - phaseStartMs) + 999) / 1000), "DON'T COVER CDS" };
            case PLAYING: {
                String l1 = mode == Mode.OPENING ? "SAFE " + (lockIndex + 1) + "  OPEN!" : "SAFE " + (lockIndex + 1) + "  " + enteredText();
                String l2 = hintText != null ? "HINT: " + hintText : susBar();
                return new String[] { l1, l2 };
            }
            case PAUSED: return new String[] { "PAUSED", "C:GO D:RE L:MENU" };
            case RESULT: {
                String l2 = rankEntry ? "NAME: " + initials + currentLetter() : "CENTER: TITLE";
                return new String[] { outcome.name() + "  " + score, l2 };
            }
            default: return new String[] { "", "" };
        }
    }

    private String enteredText() {
        StringBuilder b = new StringBuilder();
        int[] en = locks[lockIndex].entered;
        for (int i = 0; i < en.length; i++) {
            if (i > 0) b.append('-');
            b.append(en[i] < 0 ? "__" : two(en[i]));
        }
        return b.toString();
    }

    /** "SUS " + 막대 8칸 + 퍼센트 = 16자. */
    private String susBar() {
        int pct = Math.round(suspicion);
        StringBuilder b = new StringBuilder("SUS ");
        int cells = Math.round(suspicion * 8 / 100f);
        for (int i = 0; i < 8; i++) b.append(i < cells ? '#' : ' ');
        String p = pct + "%";
        while (p.length() < 4) p = " " + p;
        return b.append(p).toString();
    }

    private static String two(long v) { return v < 10 ? "0" + v : String.valueOf(v); }

    private static String pad(String s) {
        if (s.length() >= 16) return s.substring(0, 16);
        StringBuilder b = new StringBuilder(s);
        while (b.length() < 16) b.append(' ');
        return b.toString();
    }

    // =====================================================================
    // 화면 스냅샷 (§4.3)
    // =====================================================================

    private RenderSnapshot buildSnapshot() {
        RenderSnapshot r = new RenderSnapshot();
        r.tMs = now;
        r.phase = phase; r.mode = mode; r.difficulty = difficulty; r.menuIndex = menuIndex;
        r.presentation = presentation; r.kernelButtons = kernelButtons;
        r.lockCount = SAFE_COUNT; r.lockIndex = lockIndex;
        if (locks != null) {
            Lock l = locks[lockIndex];
            r.digitIndex = digitIndex; r.digitCount = l.code.length;
            r.entered = l.entered.clone();
        } else {
            r.entered = new int[0];
        }
        r.dialValue = dialValue;
        r.lightCovered = lightCovered;
        r.suspicion = suspicion;
        r.timeLeftMs = timeLeftMs; r.timeLimitMs = difficulty.timeLimitSec * 1000L;
        boolean playing = phase == Phase.PLAYING || phase == Phase.PAUSED;
        r.guardLevel = playing ? guard.level() : 0;
        r.watching = playing && guard.watching();
        r.stethoActive = stethoActive();
        r.stethoLeft = stethoLeft;
        r.stethoFrac = r.stethoActive ? (stethoUntilMs - now) / (float) STETHO_DURATION_MS : 0;
        r.hintText = hintText;
        r.readyLeftMs = phase == Phase.READY ? Math.max(0, READY_MS - (now - phaseStartMs)) : 0;
        r.openingFrac = mode == Mode.OPENING ? Math.min(1f, (now - modeStartMs) / (float) OPENING_MS) : 0;
        r.outcome = outcome; r.score = score;
        r.rankEntry = rankEntry; r.initials = initials.toString(); r.currentLetter = currentLetter();
        r.ranking = new ArrayList<Ranking.Entry>(ranking.entries());
        r.led = lastLed; r.fnd = lastFnd; r.lcd1 = lastL1; r.lcd2 = lastL2;
        return r;
    }

    // 테스트용
    Lock lockForTest(int i) { return locks[i]; }
    CycleGuard guardForTest() { return guard; }
    Stats statsForTest() { return stats; }
    long seedForTest() { return seed; }
}
