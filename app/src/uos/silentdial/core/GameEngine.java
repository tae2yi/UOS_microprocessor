package uos.silentdial.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import uos.silentdial.core.Types.Difficulty;
import uos.silentdial.core.Types.HintKind;
import uos.silentdial.core.Types.Mode;
import uos.silentdial.core.Types.Outcome;
import uos.silentdial.core.Types.Phase;
import uos.silentdial.core.Types.Sound;

import static uos.silentdial.core.GameConfig.*;
import static uos.silentdial.core.Types.*;

/**
 * 게임 규칙 전부 (game-schema.md §5). 금고만 버전과 맵 버전을 같은 엔진이 돌린다.
 *
 * 한 스레드(EngineThread)만 handle()을 부른다. 입력은 GameEvent, 출력은 OutputCmd.Sink와 RenderSnapshot뿐이다.
 * 시각은 이벤트의 tMs만 쓰고 난수는 시드로 만들어서, 같은 시드와 입력이면 같은 판이 나온다 (§3.2).
 */
public final class GameEngine {

    /** 장치 출력이 아닌 요청 (센서 보정). 테스트에서는 null이어도 된다. */
    public interface Host { void calibrateLight(boolean begin); }

    public static final long PRESENTATION_SEED = 20261205L;
    public static final String[] TITLE_SAFE = { "START", "HOW TO PLAY", "RECORDS" };
    /** 맵 버전 타이틀. DEMO = 발표용 고정 시나리오 (§5.14, 난이도 화면 없이 인트로 → 시작). 예전 SAFES ONLY 자리 (12/06). */
    public static final String[] TITLE_MAP = { "START", "DEMO", "HOW TO PLAY", "RECORDS" };
    /** 금고만 버전 타이틀 항목 수 (맵 데이터가 없을 때). */
    public static final int TITLE_ITEMS = TITLE_SAFE.length;
    /** 한 판의 경비원 수 상한 (Difficulty.mapGuards). */
    public static final int MAX_GUARDS = 2;
    /** 데모 안내 단계 수 (RenderSnapshot.tutSteps). */
    public static final int DEMO_STEPS = 25;

    public static final class Lock {
        public final String name, objId;   // S1 / K / M (금고만 버전은 1..3)
        public final boolean keypad;
        public final int[] code;           // DIAL: 숫자 / KEYPAD: 버튼 id 3개
        public final VibProfile profile;   // DIAL만
        public final int[] entered;
        public boolean opened, tensHintUsed;

        Lock(int[] code, VibProfile profile) { this(null, null, false, code, profile); }

        Lock(String name, String objId, boolean keypad, int[] code, VibProfile profile) {
            this.name = name; this.objId = objId; this.keypad = keypad;
            this.code = code; this.profile = profile;
            entered = new int[code.length];
            java.util.Arrays.fill(entered, -1);
        }
    }

    public static final class Stats {
        public long playMs;
        public int safesOpened, wrongCount, keypadWrong, caughtCount, hintCount, stethoUsed;
        public float maxSuspicion;
        public boolean escaped;
    }

    private static final class Noise {
        final String room; final float x, y; final int radius; long t;
        Noise(String room, float x, float y, int radius, long t) { this.room = room; this.x = x; this.y = y; this.radius = radius; this.t = t; }
    }

    private final OutputCmd.Sink out;
    private final Host host;
    private final Random seeder;
    private final Ranking ranking;
    private final MapData map;          // null이면 금고만 버전만

    // ---- 상태 (§3.1) ----
    private Phase phase = Phase.BOOT, pausedFrom = Phase.PLAYING;
    private Mode mode = Mode.SAFE;
    private Difficulty difficulty = Difficulty.NORMAL;
    private int menuIndex;
    private boolean presentation, kernelButtons;
    private boolean mapMode;            // 이 판이 맵 버전
    private boolean radioEnabled = RADIO_ENABLED;
    private long seed;
    private Lock[] locks;
    private int lockIndex, digitIndex;
    private int dialValue;
    private float dialSpeed;
    private long lastDialMs;
    private boolean lightCovered;
    private float suspicion;
    private long timeLeftMs, escapeLeftMs;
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

    // ---- 맵 버전 상태 (§5.7~§5.12) ----
    private final MapGuard[] guards = new MapGuard[MAX_GUARDS];   // 맵이 있으면 늘 다 만들어 두고, 판마다 guardCount명만 씀
    private int guardCount = 1;
    private boolean lightNoticed;       // 어느 경비원이든 켜진 손전등을 알아챔
    private final MapGuard.View view = new MapGuard.View();

    // ---- 데모 (§5.14): 고정 시나리오 + 단계 안내 ----
    private boolean demo;
    private Difficulty difficultyBeforeDemo;
    private boolean demoPassStarted, demoPassDone, demoChase;
    private int tutStep;
    private String tutText, tutObjId;
    private final Map<String, NavGrid> grids = new HashMap<String, NavGrid>();
    private String room;
    private float px, py;
    private int facing = 3;
    private boolean moving;
    private long walkUntilMs;
    private final boolean[] held = new boolean[6];
    private long lastBumpMs = -1000000, lastDialNoiseMs = -1000000;
    private boolean stethoOwned, keypadOpen;
    private MapData.Obj focus;
    private Map<String, MapHints.Hint> hintSlots = new HashMap<String, MapHints.Hint>();
    private final List<MapHints.Hint> gained = new ArrayList<MapHints.Hint>();
    private final Set<String> revealed = new HashSet<String>();
    private final List<Integer> keyEntered = new ArrayList<Integer>();
    private long keypadLastMs, dustStartMs = -1, doorFadeMs = -1000000, patrolShowUntilMs, toastUntilMs;
    private String toast;
    private int radioTarget;
    private long radioHoldMs = -1, nextBeepMs;
    private final List<Noise> noises = new ArrayList<Noise>();
    private final Map<String, List<float[]>> patrolSegs = new HashMap<String, List<float[]>>();
    private int mapLevel;
    private boolean seen;
    private long breathReadyAtMs, pausedAtMs;

    // ---- 시각 ----
    private long now, lastTickMs = -1, phaseStartMs, modeStartMs;
    private int introShot; private long shotStartMs;   // INTRO 샷 (IntroScript)
    private long centerDownMs = -1;
    private boolean stepReturned;

    // ---- 보드 출력 중복 제거 (상태성 장치는 바뀔 때만) ----
    private int lastLed = -1, lastDuty = -1;
    private String lastFnd, lastL1, lastL2;

    private volatile RenderSnapshot snapshot;

    public GameEngine(OutputCmd.Sink out, Host host, long seed, Ranking ranking) { this(out, host, seed, ranking, null); }

    public GameEngine(OutputCmd.Sink out, Host host, long seed, Ranking ranking, MapData map) {
        this.out = out; this.host = host;
        this.seeder = new Random(seed);
        this.ranking = ranking != null ? ranking : new Ranking();
        this.map = MAP_ENABLED ? map : null;
        if (this.map != null) for (int i = 0; i < MAX_GUARDS; i++) guards[i] = new MapGuard(this.map);
        snapshot = buildSnapshot();
    }

    public RenderSnapshot snapshot() { return snapshot; }

    /** 기존 피에조 드라이버(500ms 고정)면 무전 대신 순찰 일지 (§5.12). EngineThread가 시작 전에 부른다. */
    public void setRadioEnabled(boolean on) { radioEnabled = RADIO_ENABLED && on; }

    private String[] titleMenu() { return map != null ? TITLE_MAP : TITLE_SAFE; }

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
        if (mapMode && inPlay()) lightReveal();
        if (demo && mapMode && inPlay()) demoStep();
        // 오답·적발로 100이 되면 다음 틱을 기다리지 않고 바로 CAUGHT (탈출 중에는 의심도 무관)
        if (phase == Phase.PLAYING && mode != Mode.OPENING && suspicion >= 100) finish(Outcome.CAUGHT);
        refreshBoard();
        snapshot = buildSnapshot();
    }

    private boolean inPlay() { return phase == Phase.PLAYING || phase == Phase.ESCAPE; }

    private void onTick() {
        long dt = lastTickMs < 0 ? 0 : Math.max(0, Math.min(250, now - lastTickMs));
        lastTickMs = now;
        if (now - lastDialMs > DIAL_IDLE_MS) dialSpeed = 0;
        switch (phase) {
            case BOOT: enter(Phase.TITLE); break;
            case INTRO:   // 장면 길이만큼 지나면 다음 장면, 마지막 장면이 끝나면 게임 시작
                if (now - shotStartMs >= IntroScript.of(mapMode)[introShot].durMs) nextShot();
                break;
            case READY:
                if (now - phaseStartMs >= READY_MS) {
                    if (host != null) host.calibrateLight(false);
                    enter(Phase.PLAYING);
                }
                break;
            case PLAYING:
            case ESCAPE:
                if (centerDownMs >= 0 && now - centerDownMs >= LONG_PRESS_MS) { centerDownMs = -1; pause(); break; }
                if (mapMode) mapTick(dt); else playTick(dt);
                break;
            default: break;
        }
    }

    private void onPress(int id) {
        if (id > 0 && id < held.length) held[id] = true;
        switch (phase) {
            case TITLE: {
                int n = titleMenu().length;
                if (id == BTN_UP) menuIndex = (menuIndex + n - 1) % n;
                else if (id == BTN_DOWN) menuIndex = (menuIndex + 1) % n;
                else if (id == BTN_CENTER) {
                    String item = titleMenu()[menuIndex];
                    if (item.equals("START")) {
                        demo = false;
                        mapMode = map != null;   // 맵 좌표표가 없으면 금고만 버전
                        enter(Phase.DIFFICULTY); menuIndex = difficulty.ordinal();
                    } else if (item.equals("DEMO")) {
                        // 난이도 화면 없이 인트로로: EASY 고정 (끝나고 타이틀로 돌아오면 고르던 난이도로 되돌림)
                        demo = true; mapMode = true;
                        difficultyBeforeDemo = difficulty;
                        difficulty = Difficulty.EASY;
                        enter(Phase.INTRO);
                    } else enter(item.equals("HOW TO PLAY") ? Phase.HOW_TO : Phase.RANKING);
                }
                break;
            }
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
                if (id == BTN_CENTER) nextShot();
                else if (id == BTN_DOWN) newGame();          // 건너뛰기
                else if (id == BTN_LEFT) {
                    if (demo) enterTitle();   // 데모는 난이도 화면이 없음
                    else { enter(Phase.DIFFICULTY); menuIndex = difficulty.ordinal(); }
                }
                break;
            case PLAYING:
            case ESCAPE:
                if (mapMode) { mapPress(id); break; }
                if (mode != Mode.SAFE) break;
                if (id == BTN_CENTER) centerDown();
                else if (id == BTN_UP) stetho();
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

    /** 수정 드라이버면 뗄 때 짧게/길게를 가린다. 기존 드라이버는 눌림만 오므로 바로 짧게. */
    private void centerDown() {
        if (kernelButtons) centerDownMs = now; else centerShort();
    }

    private void onRelease(int id) {
        if (id > 0 && id < held.length) held[id] = false;
        if (id != BTN_CENTER || centerDownMs < 0) return;
        long heldMs = now - centerDownMs;
        centerDownMs = -1;
        if (inPlay() && heldMs < LONG_PRESS_MS) centerShort();
    }

    /** 가운데 짧게: 모드마다 뜻이 다름 (§8.1). */
    private void centerShort() {
        if (!mapMode) { if (mode == Mode.SAFE) confirm(); return; }
        switch (mode) {
            case MAP: interact(); break;
            case INSPECT:
            case RADIO: leaveToMap(); break;
            case SAFE: confirm(); break;
            case KEYPAD: keypadKey(BTN_CENTER); break;
            default: break;
        }
    }

    private void onTouch(int kind) {
        if (kind == GameEvent.TOUCH_PAUSE) {
            if (inPlay()) pause();
            else if (phase == Phase.PAUSED) resume();
        } else if (kind == GameEvent.TOUCH_PRESENTATION && phase == Phase.TITLE) {
            presentation = !presentation;
        }
    }

    // =====================================================================
    // 금고 (§5.2, §5.5)
    // =====================================================================

    private boolean dialing() { return inPlay() && mode == Mode.SAFE; }

    private void onDial(int value, float speed) {
        dialValue = value; dialSpeed = speed; lastDialMs = now;
        if (mapMode && inPlay() && (mode == Mode.SAFE || mode == Mode.RADIO) && speed > NOISE_SPEED
                && now - lastDialNoiseMs >= DIAL_NOISE_COOLDOWN_MS) {
            lastDialNoiseMs = now;
            noise(room, focus != null ? focus.cx() : px, focus != null ? focus.cy() : py, DIAL_NOISE_PX);
        }
        if (!dialing()) return;
        // 금고만 버전: 빠른 회전 1번 = 순찰 당김 1번. 맵 버전 소음과 같이 DIAL_NOISE_COOLDOWN_MS마다 최대 1번 (#31)
        if (!mapMode && speed > NOISE_SPEED && now - lastDialNoiseMs >= DIAL_NOISE_COOLDOWN_MS) {
            lastDialNoiseMs = now;
            guard.pull();
        }
        if (watchingNow()) {
            if (canViolate()) violate(CAUGHT_MOVE_PENALTY);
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

    private void onBreath() {
        breathReadyAtMs = now + BREATH_REARM_MS;   // 센서가 다시 감지할 수 있을 때까지 (화면·LCD 안내용 추정)
        if (mapMode) {
            // 맵 버전: 먼지 물건 확대 화면에서만 (§5.8)
            if (inPlay() && mode == Mode.INSPECT && focus != null && "inspect_dust".equals(focus.kind) && !revealed.contains(focus.id)) {
                dustStartMs = now;
                reveal(focus);
            }
            return;
        }
        // 금고만 버전 입김 힌트: 지금 숫자의 십의 자리 (금고당 1회)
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
        boolean full = mapMode && lockIndex == 2;   // 메인 금고는 한 바퀴 (§5.11)
        out.send(OutputCmd.step(full ? ESCAPE_OPEN_STEPS : OPEN_STEPS, STEP_INTERVAL_MS));
        stepReturned = full;
    }

    private void violate(int penalty) {
        if (mapMode) { for (int i = 0; i < guardCount; i++) if (guards[i].watching()) guards[i].markViolated(); }
        else guard.markViolated();
        stats.caughtCount++;
        suspicion = clamp(suspicion + penalty);
        out.send(OutputCmd.piezo(Sound.WARN));
    }

    /** 감시 중 (금고만: CycleGuard 4단계 / 맵: 금고·키패드 앞에서 경비원 시야 안). */
    private boolean watchingNow() {
        if (!mapMode) return guard.watching();
        if (mode != Mode.SAFE && mode != Mode.KEYPAD) return false;
        for (int i = 0; i < guardCount; i++) if (guards[i].watching()) return true;
        return false;
    }

    private boolean canViolate() {
        if (!mapMode) return guard.canViolate();
        if (mode != Mode.SAFE && mode != Mode.KEYPAD) return false;
        for (int i = 0; i < guardCount; i++) if (guards[i].canViolate(now)) return true;
        return false;
    }

    private boolean stethoActive() { return stethoUntilMs != 0 && now < stethoUntilMs; }

    private VibProfile profile() {
        VibProfile p = locks[lockIndex].profile;
        return stethoActive() ? p.easier() : p;
    }

    private int distance() { return Math.abs(dialValue - locks[lockIndex].code[digitIndex]); }

    /** 연속 진동 세기. 금고를 돌리는 중이 아니거나 감시 중이면 0. */
    private void updateVib() {
        int duty = dialing() && !watchingNow() ? profile().duty(distance()) : 0;
        if (duty != lastDuty) {
            out.send(duty == 0 ? OutputCmd.vibStop() : OutputCmd.vibLevel(duty));
            lastDuty = duty;
        }
    }

    // =====================================================================
    // 금고만 버전 매 TICK (§5.3.1, §5.4)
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
    // 맵 버전 (§5.7~§5.12)
    // =====================================================================

    private void mapPress(int id) {
        switch (mode) {
            case MAP:
                if (id == BTN_CENTER) centerDown();
                else if (!kernelButtons) stepMove(id);   // 기존 드라이버: 누를 때마다 STEP_PX
                break;
            case INSPECT:
            case RADIO:
                if (id == BTN_CENTER) centerDown();
                break;
            case SAFE:
                if (id == BTN_CENTER) centerDown();
                else if (id == BTN_UP) stetho();
                else if (id == BTN_LEFT) cancelDigit();
                else if (id == BTN_DOWN) leaveToMap();
                break;
            case KEYPAD:
                if (id == BTN_CENTER) centerDown(); else keypadKey(id);
                break;
            default: break;
        }
    }

    private void mapTick(long dt) {
        if (mode == Mode.OPENING) {   // 타이머와 경비원 멈춤
            long t = now - modeStartMs;
            if (!stepReturned && t >= 1000) { out.send(OutputCmd.step(-OPEN_STEPS, STEP_INTERVAL_MS)); stepReturned = true; }
            if (t >= OPENING_MS) afterOpen();
            return;
        }
        float s = dt / 1000f;
        stats.playMs += dt;
        if (phase == Phase.ESCAPE) escapeLeftMs -= dt; else timeLeftMs -= dt;

        if (mode == Mode.MAP && kernelButtons) moveHeld(s);
        else if (now >= walkUntilMs) moving = false;
        if (!inPlay()) return;   // 출구에 닿아 끝남

        fillView();
        int before = mapLevel;
        // 경비원이 여럿이면 가장 가까운 단계, 누구든 보면 seen, 누구든 빛을 알아채면 lightNoticed
        mapLevel = 0; seen = false; lightNoticed = false;
        float nearest = Float.MAX_VALUE;
        for (int i = 0; i < guardCount; i++) {
            MapGuard g = guards[i];
            g.tick(now, s, view);
            mapLevel = Math.max(mapLevel, g.ledLevel(view));
            seen |= g.seeing();
            lightNoticed |= g.lightSeen();
            nearest = Math.min(nearest, g.distanceTo(view));
        }
        if (before == 0 && mapLevel > 0) out.send(OutputCmd.piezo(Sound.STEP));
        updateVib();   // 감시 시작·끝에서 진동 정지·재개 (같은 값이면 안 보냄)
        if (canViolate() && !lightCovered) violate(CAUGHT_LIGHT_PENALTY);

        if (phase == Phase.PLAYING) {   // 탈출 중에는 의심도를 갱신하지 않음 (§5.11)
            boolean dialMode = mode == Mode.SAFE || mode == Mode.RADIO;
            if (dialMode && dialSpeed > NOISE_SPEED) suspicion += (dialSpeed - NOISE_SPEED) * NOISE_GAIN * s;
            else if (mapLevel == 0 && !seen && !lightNoticed) suspicion -= SUSPICION_DECAY * s;
            if (seen) suspicion += SEEN_GAIN * s;
            else if (lightNoticed) suspicion += LIGHT_GAIN * s;   // 빛만 들킴: 천천히 (§5.3.2)
            suspicion = clamp(suspicion);
            if (suspicion > stats.maxSuspicion) stats.maxSuspicion = suspicion;
        }

        if (mode == Mode.RADIO) radioTick();
        if (mode == Mode.KEYPAD && now - keypadLastMs >= (demo ? DEMO_KEYPAD_IDLE_MS : KEYPAD_IDLE_MS)) leaveToMap();
        if (stethoUntilMs != 0 && now >= stethoUntilMs) { stethoUntilMs = 0; updateVib(); }
        for (int i = noises.size() - 1; i >= 0; i--) if (now - noises.get(i).t > NOISE_SHOW_MS) noises.remove(i);

        if (phase == Phase.ESCAPE && nearest < CATCH_PX) finish(Outcome.CAUGHT);
        else if (phase == Phase.PLAYING && suspicion >= 100) finish(Outcome.CAUGHT);
        else if (phase == Phase.ESCAPE && escapeLeftMs <= 0) { escapeLeftMs = 0; finish(Outcome.TIMEOUT); }
        else if (phase == Phase.PLAYING && timeLeftMs <= 0) { timeLeftMs = 0; finish(Outcome.TIMEOUT); }
    }

    private void fillView() {
        view.room = room; view.x = px; view.y = py;
        view.lightOn = !lightCovered; view.keypadOpen = keypadOpen; view.escape = phase == Phase.ESCAPE;
        view.facing = facing;
    }

    private NavGrid grid(String r) {
        NavGrid g = grids.get(r);
        if (g == null) { g = new NavGrid(map.in(r), keypadOpen); grids.put(r, g); }
        return g;
    }

    /** 수정 드라이버: 누르고 있는 방향으로 걷기 (§5.7). */
    private void moveHeld(float s) {
        int dx = (held[BTN_RIGHT] ? 1 : 0) - (held[BTN_LEFT] ? 1 : 0);
        int dy = (held[BTN_DOWN] ? 1 : 0) - (held[BTN_UP] ? 1 : 0);
        moving = dx != 0 || dy != 0;
        if (!moving) return;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        face(dx, dy);
        movePlayer(dx / len * PLAYER_SPEED * s, dy / len * PLAYER_SPEED * VERTICAL_SCALE * s);
    }

    /** 기존 드라이버: 한 번 누를 때 STEP_PX (뗌 이벤트가 없어서). */
    private void stepMove(int id) {
        int dx = id == BTN_RIGHT ? 1 : id == BTN_LEFT ? -1 : 0, dy = id == BTN_DOWN ? 1 : id == BTN_UP ? -1 : 0;
        if (dx == 0 && dy == 0) return;
        face(dx, dy);
        moving = true;
        walkUntilMs = now + 250;
        for (int i = 0; i < 4 && mode == Mode.MAP && inPlay(); i++)
            movePlayer(dx * STEP_PX / 4f, dy * STEP_PX * VERTICAL_SCALE / 4f);
    }

    private void face(int dx, int dy) {
        if (dx != 0 && dy != 0) {   // 대각선이면 지금 보는 쪽이 둘 중 하나면 유지
            boolean ok = (dx < 0 && facing == 1) || (dx > 0 && facing == 2) || (dy < 0 && facing == 3) || (dy > 0 && facing == 0);
            if (ok) return;
        }
        facing = dx < 0 ? 1 : dx > 0 ? 2 : dy < 0 ? 3 : 0;
    }

    /** x, y 따로 움직여 벽을 따라 미끄러짐. 막히면(손전등 끔) 부딪힘 소음. */
    private void movePlayer(float dx, float dy) {
        NavGrid g = grid(room);
        boolean blocked = false;
        if (dx != 0) { float m = slide(g, dx, true); if (m != dx) blocked = true; px += m; }
        if (dy != 0) { float m = slide(g, dy, false); if (m != dy) blocked = true; py += m; }
        if (blocked && lightCovered && now - lastBumpMs >= BUMP_COOLDOWN_MS) {
            lastBumpMs = now;
            noise(room, px, py, BUMP_NOISE_PX);
        }
        checkDoors();
    }

    /** 갈 수 있는 만큼 (절반씩 줄여 가며). */
    private float slide(NavGrid g, float d, boolean xAxis) {
        for (int i = 0; i < 4; i++) {
            if (xAxis ? g.free(px + d, py) : g.free(px, py + d)) return d;
            d /= 2;
        }
        return 0;
    }

    private boolean touches(MapData.Obj o) {
        return o.overlaps(px - PLAYER_FOOT_W / 2f, py - PLAYER_FOOT_H / 2f, px + PLAYER_FOOT_W / 2f, py + PLAYER_FOOT_H / 2f);
    }

    private void checkDoors() {
        for (MapData.Obj o : map.in(room)) {
            boolean door = "door".equals(o.kind) || ("keypad_door".equals(o.kind) && keypadOpen);
            if (door && touches(o)) {
                MapData.Obj a = map.arrival(o);
                room = map.targetRoom(o);
                if (a != null) { px = a.x; py = a.y; }
                doorFadeMs = now;
                return;
            }
            if ("exit".equals(o.kind) && phase == Phase.ESCAPE && touches(o)) {
                stats.escaped = true;
                finish(Outcome.CLEAR);
                return;
            }
        }
    }

    private void noise(String r, float x, float y, int radius) {
        noises.add(new Noise(r, x, y, radius, now));
        if (demo) return;   // 데모 경비원은 대본대로만 움직인다: 소음은 화면·소리로만 (§5.14)
        for (int i = 0; i < guardCount; i++) guards[i].onNoise(r, x, y, radius, now);
    }

    /** INTERACT_PX 안의 가장 가까운 조사 물건·금고·키패드 문 (§5.7). */
    private MapData.Obj nearestInteractable() {
        if (phase != Phase.PLAYING) return null;
        MapData.Obj best = null;
        float bd = INTERACT_PX;
        for (MapData.Obj o : map.in(room)) {
            if (!interactable(o)) continue;
            float d = o.dist(px, py);
            if (d <= bd) { bd = d; best = o; }
        }
        return best;
    }

    private boolean interactable(MapData.Obj o) {
        String k = o.kind;
        if (k.equals("inspect_dust") || k.equals("inspect_clean")) return true;
        if (k.equals("safe_small")) return !locks[0].opened;
        if (k.equals("safe_main")) return !locks[2].opened;
        if (k.equals("keypad_door")) return !keypadOpen;
        return false;
    }

    private void interact() {
        MapData.Obj o = nearestInteractable();
        if (o == null) return;
        moving = false;
        String k = o.kind;
        if (k.equals("safe_small")) enterSafe(0, o);
        else if (k.equals("safe_main")) enterSafe(2, o);
        else if (k.equals("keypad_door")) enterKeypad(o);
        else if ("PATROL".equals(o.hint) && radioEnabled) enterRadio(o);
        else enterInspect(o);
    }

    private void setMode(Mode m, MapData.Obj f) {
        mode = m; focus = f; modeStartMs = now;
        // 화면이 바뀌면 누르고 있던 버튼은 잊는다: 금고에서 아래로 나오거나 키패드 셋째 키가 방향이어도
        // 맵에서 걷지 않게 (걸으려면 맵에서 새로 누름)
        java.util.Arrays.fill(held, false);
        moving = false;
        updateVib();
    }

    private void leaveToMap() {
        keyEntered.clear();
        radioHoldMs = -1;
        setMode(Mode.MAP, null);
    }

    private void enterInspect(MapData.Obj o) {
        dustStartMs = -1;
        setMode(Mode.INSPECT, o);
        lightReveal();
    }

    private void enterSafe(int idx, MapData.Obj o) {
        lockIndex = idx;
        int n = 0;
        for (int v : locks[idx].entered) if (v >= 0) n++;
        digitIndex = Math.min(n, locks[idx].code.length - 1);
        setMode(Mode.SAFE, o);
    }

    private void enterKeypad(MapData.Obj o) {
        lockIndex = 1;
        keyEntered.clear();
        keypadLastMs = now;
        setMode(Mode.KEYPAD, o);
        lightReveal();
    }

    private void enterRadio(MapData.Obj o) {
        if (revealed.contains(o.id)) {   // 한 번 성공했으면 바로 다시 보여 줌 (§5.12)
            patrolShowUntilMs = now + PATROL_SHOW_MS;
            showToast("Patrol route on the map");
            return;
        }
        radioHoldMs = -1;
        nextBeepMs = now;
        setMode(Mode.RADIO, o);
    }

    /** 깨끗한 물건·키패드 지문은 손전등이 켜져 있으면 보인다 (§5.8, §5.10). */
    private void lightReveal() {
        if (lightCovered || focus == null) return;
        if (mode == Mode.INSPECT && "inspect_clean".equals(focus.kind)) reveal(focus);
        else if (mode == Mode.KEYPAD) {
            MapHints.Hint h = hintSlots.get("s_keypad");
            if (h != null) gain(h);
        }
    }

    private void reveal(MapData.Obj o) {
        if (!revealed.add(o.id)) return;
        MapHints.Hint h = hintSlots.get(o.id);
        if (h != null) gain(h);
    }

    private void gain(MapHints.Hint h) {
        if (gained.contains(h)) return;
        gained.add(h);
        if (h.real) stats.hintCount++;
        if (h.kind == HintKind.PATROL) patrolShowUntilMs = now + PATROL_SHOW_MS;
        out.send(OutputCmd.piezo(h.real ? Sound.OK : Sound.TICK));
        showToast(h.kind == HintKind.DECOY ? "Just an old note" : h.kind == HintKind.PATROL ? "Patrol route on the map" : "Clue noted on the LCD");
    }

    private void showToast(String s) { toast = s; toastUntilMs = now + CLUE_TOAST_MS; }

    private void keypadKey(int id) {
        if (focus == null) return;
        keypadLastMs = now;
        if (canViolate()) violate(CAUGHT_MOVE_PENALTY);
        keyEntered.add(id);
        out.send(OutputCmd.piezo(Sound.KEY));
        if (keyEntered.size() < KEYPAD_LEN) return;
        Lock l = locks[1];
        boolean ok = true;
        for (int i = 0; i < KEYPAD_LEN; i++) if (keyEntered.get(i) != l.code[i]) ok = false;
        if (ok) {
            for (int i = 0; i < KEYPAD_LEN; i++) l.entered[i] = l.code[i];
            keyEntered.clear();
            openLock();
        } else {
            suspicion = clamp(suspicion + KEYPAD_PENALTY);
            stats.keypadWrong++;
            out.send(OutputCmd.piezo(Sound.FAIL));
            noise(room, focus.cx(), focus.cy(), DIAL_NOISE_PX);
            leaveToMap();
        }
    }

    /** 무전 도청 (§5.12): 삑 간격·음높이로 거리, ±RADIO_RANGE에 RADIO_HOLD_MS 머물면 수신. */
    private void radioTick() {
        float sig = radioSignal();
        if (now >= nextBeepMs) {
            out.send(OutputCmd.tone(Math.round(RADIO_NOTE_MAX * sig), RADIO_BEEP_LEN_MS));
            nextBeepMs = now + Math.round(RADIO_BEEP_SLOW_MS - (RADIO_BEEP_SLOW_MS - RADIO_BEEP_FAST_MS) * sig);
        }
        if (Math.abs(dialValue - radioTarget) <= RADIO_RANGE) {
            if (radioHoldMs < 0) radioHoldMs = now;
            else if (now - radioHoldMs >= RADIO_HOLD_MS) {
                out.send(OutputCmd.piezo(Sound.RADIO));
                MapData.Obj o = focus;
                leaveToMap();
                reveal(o);
            }
        } else radioHoldMs = -1;
    }

    private float radioSignal() {
        float d = Math.abs(dialValue - radioTarget) / (RADIO_SIGNAL_CELLS * 0.98f);
        return (float) (1 / Math.sqrt(1 + d * d));
    }

    private void afterOpen() {
        int idx = lockIndex;
        if (idx == 0) {
            stethoOwned = true;
            stethoLeft = STETHO_COUNT;
            showToast("Grandfather's stethoscope! UP to use");
            if (!KEYPAD_ENABLED) openKeypad();
        } else if (idx == 1) {
            openKeypad();
            showToast("The inner door is open");
        } else if (idx == 2) {
            if (!ESCAPE_ENABLED) { finish(Outcome.CLEAR); return; }
            leaveToMap();
            startEscape();
            return;
        }
        leaveToMap();
    }

    private void openKeypad() {
        keypadOpen = true;
        locks[1].opened = true;
        grids.clear();
    }

    private void startEscape() {
        enter(Phase.ESCAPE);
        escapeLeftMs = (demo ? DEMO_ESCAPE_SEC : ESCAPE_SEC) * 1000L;
        fillView();
        // 데모: 경비원은 플레이어가 복도에 나올 때 작업실에서 뛰어나온다 (demoStep). 막다른 방에서 마주치지 않게
        if (!demo) for (int i = 0; i < guardCount; i++) guards[i].startChase(now, view);
        out.send(OutputCmd.piezo(Sound.WARN));
        showToast("Silent alarm! Run to the exit");
    }

    // =====================================================================
    // 단계 전이 (§5.1)
    // =====================================================================

    private void enter(Phase p) {
        phase = p;
        phaseStartMs = now;
        if (p == Phase.INTRO) { introShot = 0; shotStartMs = now; }
        if (p != Phase.PLAYING && p != Phase.ESCAPE) centerDownMs = -1;
        updateVib();
    }

    private void enterTitle() {
        enter(Phase.TITLE); menuIndex = 0;
        if (demo) {   // 데모가 끝남: 고르던 난이도로 되돌림
            demo = false;
            if (difficultyBeforeDemo != null) difficulty = difficultyBeforeDemo;
        }
        tutText = null; tutObjId = null; tutStep = 0;
    }

    /** 인트로 다음 샷. 마지막 샷이면 게임 시작. */
    private void nextShot() {
        if (introShot + 1 >= IntroScript.of(mapMode).length) { newGame(); return; }
        introShot++; shotStartMs = now;
    }

    private static int[] dialCode(Random r, int n) {
        int[] code = new int[n];
        for (int k = 0; k < n; k++) {
            int v;
            do { v = CODE_MIN + r.nextInt(CODE_MAX - CODE_MIN + 1); } while (k > 0 && v == code[k - 1]);
            code[k] = v;
        }
        return code;
    }

    private void newGame() {
        seed = demo ? DEMO_SEED : presentation ? PRESENTATION_SEED : seeder.nextLong();
        Random r = new Random(seed);
        if (mapMode) newMapGame(r);
        else {
            locks = new Lock[SAFE_COUNT];
            for (int i = 0; i < SAFE_COUNT; i++) locks[i] = new Lock(dialCode(r, difficulty.digits[i]), difficulty.profiles[i]);
            lockIndex = 0; digitIndex = 0;
            mode = Mode.SAFE;
            timeLeftMs = difficulty.timeLimitSec * 1000L;
            stethoLeft = STETHO_COUNT;
            guard.reset();
        }
        suspicion = 0;
        stethoUntilMs = 0;
        stats = new Stats();
        outcome = Outcome.NONE; score = 0; rankEntry = false; initials.setLength(0);
        hintText = null; hintUntilMs = 0; breathReadyAtMs = 0;
        java.util.Arrays.fill(held, false);
        enter(Phase.READY);
        if (host != null) host.calibrateLight(true);   // READY 3초 동안 CDS 밝음 기준
    }

    private void newMapGame(Random r) {
        int[] sc = dialCode(r, difficulty.mapDigits[0]);
        int[] mc = dialCode(r, difficulty.mapDigits[1]);
        if (demo) { sc = new int[] { DEMO_SMALL_CODE }; mc = new int[] { DEMO_MAIN_CODE }; }   // 정답 고정, 숫자 1개씩
        List<Integer> keys = new ArrayList<Integer>();
        for (int k : MapHints.LAYOUT) keys.add(k);
        int[] kc = new int[KEYPAD_LEN];
        for (int i = 0; i < KEYPAD_LEN; i++) kc[i] = keys.remove(r.nextInt(keys.size()));
        if (demo) kc = DEMO_KEYPAD_CODE.clone();   // 키패드 순서 고정
        locks = new Lock[] {
                new Lock("S1", "safe_small", false, sc, difficulty.mapProfiles[0]),
                new Lock("K", "s_keypad", true, kc, null),
                new Lock("M", "safe_main", false, mc, difficulty.mapProfiles[1]),
        };
        radioTarget = CODE_MIN + r.nextInt(CODE_MAX - CODE_MIN + 1);
        if (demo) radioTarget = DEMO_RADIO_TARGET;   // 무전 주파수 고정
        hintSlots = MapHints.generate(map, sc, mc, KEYPAD_ENABLED ? kc : null, difficulty, r);
        gained.clear(); revealed.clear(); noises.clear(); keyEntered.clear(); grids.clear();
        MapData.Obj st = map.get("player_start");
        room = st.room; px = st.x; py = st.y; facing = 3; moving = false;
        keypadOpen = false; stethoOwned = false; stethoLeft = 0;
        focus = null; toast = null; patrolShowUntilMs = 0; doorFadeMs = -1000000;
        lockIndex = 0; digitIndex = 0;
        mode = Mode.MAP;
        timeLeftMs = difficulty.mapTimeSec * 1000L;
        escapeLeftMs = 0;
        guardCount = Math.max(1, Math.min(MAX_GUARDS, demo ? 1 : difficulty.mapGuards));
        guards[0].reset();
        // 둘째부터는 같은 순찰 길을 반 바퀴 어긋나게 (플레이어가 시작하는 방은 피해서 시작)
        for (int i = 1; i < guardCount; i++) guards[i].resetOffset(map.patrol().size() * i / guardCount, st.room);
        mapLevel = 0; seen = false; lightNoticed = false;
        buildPatrolSegs();
        demoPassStarted = demoPassDone = demoChase = false;
        tutText = null; tutObjId = null; tutStep = 0;
        if (demo) setUpDemo();
    }

    // =====================================================================
    // 데모 (§5.14): 발표용 고정 시나리오. 같은 입력이면 늘 같은 판 (시드·정답·힌트·경비원 동선 고정)
    // =====================================================================

    /**
     * 대본: 손전등 끄기 → 경비원이 복도를 한 번 돌고 감 → 손전등 켜기 → 경비원 책상 무전기(다이얼로 주파수) → 가족사진(먼지, 입김) →
     * 창고 → 나무 상자 위 메모(키패드 순서) → 안쪽 문 키패드 → 메인 금고 숫자 1개 → 경보, 창고·복도를 지나 출구로.
     * 보드 장치를 모두 한 번씩 쓴다 (§5.14 표). 작은 금고(작업실)는 대본 밖이고 청진기는 처음부터 갖고 있다.
     * 안내 글에는 메인 금고 정답도 키패드 순서도 넣지 않는다 (게임 안 힌트로 안내).
     */
    private void setUpDemo() {
        stethoOwned = true; stethoLeft = STETHO_COUNT;
        // 키패드 순서 쪽지: 보통 판에서는 작업실 공구함(먼지)에 있지만, 데모는 가는 길에 있는 창고 메모(손전등만 켜면 보임)에도 둔다
        MapHints.Hint order = null;
        for (MapHints.Hint h : hintSlots.values()) if (h.kind == HintKind.ORDER) order = h;
        if (order != null) hintSlots.put(DEMO_KEY_OBJ, new MapHints.Hint(DEMO_KEY_OBJ, "K", HintKind.ORDER, order.memo, order.text, true, -1));
        timeLeftMs = DEMO_TIME_SEC * 1000L;
        locks[2] = new Lock("M", "safe_main", false, locks[2].code, VibProfile.P1);   // 가장 또렷한 진동
        hintSlots.put(DEMO_CLUE_OBJ, new MapHints.Hint(DEMO_CLUE_OBJ, "M", HintKind.RANGE,
                "M " + DEMO_HINT_LO + "-" + DEMO_HINT_HI, DEMO_HINT_LO + " ~ " + DEMO_HINT_HI, true, 0));
        // 경비원: 작업실 문 옆에 서 있다가(순찰 안 함) 대본에 따라 움직인다
        MapGuard g = guards[0];
        g.placeAt(DEMO_POST_ROOM, DEMO_POST_X, DEMO_POST_Y, 0);
        List<MapData.Obj> post = new ArrayList<MapData.Obj>();
        post.add(MapData.Obj.point(DEMO_POST_ROOM, DEMO_POST_X, DEMO_POST_Y));
        g.script(post, 0);
        g.setChaseSpeed(DEMO_CHASE_SPEED);
    }

    /** 대본의 사건(경비원 출발·추격)과 지금 보여 줄 안내. 상태에서 바로 정하므로 순서를 벗어나도 맞는 안내가 나온다. */
    private void demoStep() {
        MapGuard g = guards[0];
        if (phase == Phase.PLAYING && !demoPassStarted && lightCovered) {
            demoPassStarted = true;
            List<MapData.Obj> pass = new ArrayList<MapData.Obj>();
            for (int[] p : DEMO_PASS) pass.add(MapData.Obj.point(DEMO_PASS_ROOM, p[0], p[1]));
            pass.add(MapData.Obj.point(DEMO_POST_ROOM, DEMO_POST_X, DEMO_POST_Y));
            g.script(pass, 0);
        } else if (demoPassStarted && !demoPassDone && g.scriptDone()) {
            demoPassDone = true;
        }
        if (phase == Phase.ESCAPE && !demoChase && DEMO_PASS_ROOM.equals(room)) {
            demoChase = true;
            fillView();
            g.startChase(now, view);
        }
        // 먼지 낀 물건: 입김 센서가 반응하지 않아도 잠시 보고 있으면 걷힘 (발표가 막히지 않게)
        if (mode == Mode.INSPECT && focus != null && "inspect_dust".equals(focus.kind) && !revealed.contains(focus.id)
                && now - modeStartMs >= DEMO_BREATH_AUTO_MS) {
            dustStartMs = now;
            reveal(focus);
        }

        // 한 일: 무전(순찰 경로) → 사진(메인 금고 범위) → 메모(키패드 순서) → 안쪽 문. 안내 글에는 정답·순서를 쓰지 않는다
        boolean radio = revealed.contains(DEMO_RADIO_OBJ), clue = revealed.contains(DEMO_CLUE_OBJ), note = revealed.contains(DEMO_KEY_OBJ);
        int goal = keypadOpen ? 19 : !radio ? 4 : !clue ? 7 : !note ? 11 : 15;   // 지금 향하는 단계 (대본 밖 화면에서 쓸 번호)
        MapData.Obj near = mode == Mode.MAP ? nearestInteractable() : null;
        String nearId = near != null ? near.id : null;
        String focusId = focus != null ? focus.id : null;
        boolean corridor = DEMO_PASS_ROOM.equals(room), storage = "storage".equals(room);
        String back = storage ? "s_to_corr" : "vault".equals(room) ? "v_keypad" : "w_to_corr";   // 복도 쪽으로 나가는 문
        if (phase == Phase.ESCAPE) {
            if ("vault".equals(room)) tut(23, "ALARM! Run back out\nthrough the door at the bottom", "v_keypad");
            else if (storage) tut(24, "Keep running: LEFT door\nto the corridor", "s_to_corr");
            else if (corridor) tut(25, "The guard is coming!\nRun DOWN to the EXIT", "c_exit");
            else tut(25, "Wrong room: back to the corridor,\nthen DOWN to the EXIT", "w_to_corr");
        } else if (mode == Mode.OPENING) {
            if (lockIndex == 2) tut(22, "The safe is open:\nGrandfather's ledger!", null);
            else if (lockIndex == 1) tut(18, "Code accepted:\nthe inner door unlocks", null);
            else tut(goal, "The small safe is open", null);
        } else if (!demoPassStarted) {
            tut(1, "A guard patrols these halls.\nCOVER the light sensor: flashlight OFF", null);
        } else if (!demoPassDone) {
            tut(2, lightCovered ? "Stay dark and still\nuntil the guard walks away" : "He sees your light!\nCOVER the sensor again", null);
        } else if (mode == Mode.MAP && lightCovered) {
            tut(3, "All clear.\nUNCOVER the sensor: flashlight ON", null);
        } else if (mode == Mode.RADIO) {
            tut(6, "Turn the dial: faster, higher beeps\nare closer. Hold the strongest signal", null);
        } else if (mode == Mode.INSPECT) {
            boolean shown = focusId != null && revealed.contains(focusId);
            if (DEMO_CLUE_OBJ.equals(focusId)) {
                if (shown) tut(10, "A clue for the main safe!\nPress CENTER to step back", null);
                else tut(9, "Covered in dust.\nBREATHE on the humidity sensor", null);
            } else if (DEMO_KEY_OBJ.equals(focusId)) {
                if (shown) tut(14, "The door code: three keys, in order.\nRemember it, then CENTER to step back", null);
                else tut(13, "Too dark to read.\nUNCOVER the light sensor", null);
            } else if (DEMO_RADIO_OBJ.equals(focusId)) {   // 무전을 못 쓰는 보드(기존 피에조 드라이버): 순찰 일지
                if (shown) tut(6, "Patrol log: his route is on the map.\nPress CENTER to step back", null);
                else tut(6, "Too dark to read.\nUNCOVER the light sensor", null);
            } else tut(goal, "Not this one.\nPress CENTER to step back", null);
        } else if (mode == Mode.KEYPAD) {
            tut(17, "Press the 3 keys in the note's order.\nWorn keys shine in your light", null);
        } else if (mode == Mode.SAFE) {
            if (lockIndex != 2) tut(goal, "This is the small safe.\nPress DOWN to step back", null);
            else tut(21, "Turn the dial slowly and feel\nthe vibration. Then CENTER to confirm", null);
        } else if (keypadOpen) {
            if ("vault".equals(room)) {
                if ("safe_main".equals(nearId)) tut(20, "Press CENTER\nto crack the main safe", "safe_main");
                else tut(19, "Walk up to the main safe", "safe_main");
            } else if (storage) tut(19, "The inner door is open.\nWalk through it", "s_keypad");
            else if (corridor) tut(19, "Go through the RIGHT door\nto the storage room", "c_to_store");
            else tut(19, "Wrong room: go back\nto the corridor", back);
        } else if (!radio) {
            if (!corridor) tut(4, "Go back to the corridor:\nthe guard's desk is at the top left", back);
            else if (DEMO_RADIO_OBJ.equals(nearId)) tut(5, "Press CENTER\nto pick up the guard's radio", DEMO_RADIO_OBJ);
            else tut(4, "Walk to the guard's desk\nat the top left of the corridor", DEMO_RADIO_OBJ);
        } else if (!clue) {
            if (!corridor) tut(7, "Go back to the corridor\nand find the photo table", back);
            else if (DEMO_CLUE_OBJ.equals(nearId)) tut(8, "Press CENTER\nto inspect the photo", DEMO_CLUE_OBJ);
            else tut(7, "Walk to the photo table\non the right side of the corridor", DEMO_CLUE_OBJ);
        } else if (!note) {
            if (corridor) tut(11, "Go through the RIGHT door\nto the storage room", "c_to_store");
            else if (!storage) tut(11, "Wrong room: go back\nto the corridor", back);
            else if (DEMO_KEY_OBJ.equals(nearId)) tut(13, "Press CENTER\nto read the note", DEMO_KEY_OBJ);
            else tut(12, "Walk to the note on the crate\nat the bottom right", DEMO_KEY_OBJ);
        } else {
            if (corridor) tut(15, "Go through the RIGHT door\nto the storage room", "c_to_store");
            else if (!storage) tut(15, "Wrong room: go back\nto the corridor", back);
            else if ("s_keypad".equals(nearId)) tut(16, "Press CENTER\nto use the keypad", "s_keypad");
            else tut(15, "Walk to the inner door\nat the TOP of the room", "s_keypad");
        }
    }

    private void tut(int step, String text, String targetObj) { tutStep = step; tutText = text; tutObjId = targetObj; }

    /** 순찰 경로를 방별 선분으로 (문을 지나는 구간은 문 가운데까지). 무전 도청 성공 후 화면에 그림. */
    private void buildPatrolSegs() {
        patrolSegs.clear();
        List<MapData.Obj> pts = map.patrol();
        for (int i = 0; i < pts.size(); i++) {
            MapData.Obj a = pts.get(i), b = pts.get((i + 1) % pts.size());
            String r = a.room; float x = a.x, y = a.y;
            List<MapData.Obj> doors = map.doorPath(a.room, b.room, false);
            if (doors == null) continue;
            for (MapData.Obj d : doors) {
                seg(r, x, y, d.cx(), d.cy());
                MapData.Obj arr = map.arrival(d);
                r = map.targetRoom(d); x = arr.x; y = arr.y;
            }
            seg(r, x, y, b.x, b.y);
        }
    }

    private void seg(String r, float x1, float y1, float x2, float y2) {
        List<float[]> l = patrolSegs.get(r);
        if (l == null) { l = new ArrayList<float[]>(); patrolSegs.put(r, l); }
        l.add(new float[] { x1, y1, x2, y2 });
    }

    private void pause() {
        pausedFrom = phase;
        pausedAtMs = now;
        java.util.Arrays.fill(held, false);
        moving = false;
        enter(Phase.PAUSED);
    }

    private void resume() {
        phase = pausedFrom;   // 상태는 그대로, 타이머만 다시 흐름
        shiftClock(now - pausedAtMs);
        updateVib();
    }

    /** 시각으로 저장한 마감·시작을 멈춘 시간만큼 뒤로 (청진기, 키패드 무입력, 무전, 경비원 추격 등). */
    private void shiftClock(long d) {
        if (d <= 0) return;
        if (stethoUntilMs != 0) stethoUntilMs += d;
        if (hintUntilMs != 0) hintUntilMs += d;
        modeStartMs += d;
        keypadLastMs += d;
        if (radioHoldMs >= 0) radioHoldMs += d;
        nextBeepMs += d;
        if (patrolShowUntilMs != 0) patrolShowUntilMs += d;
        if (toastUntilMs != 0) toastUntilMs += d;
        if (dustStartMs >= 0) dustStartMs += d;
        if (breathReadyAtMs != 0) breathReadyAtMs += d;
        doorFadeMs += d; lastBumpMs += d; lastDialNoiseMs += d;
        for (Noise z : noises) z.t += d;
        for (MapGuard g : guards) if (g != null) g.shiftClock(d);
    }

    private int opened() {
        int n = 0;
        if (locks != null) for (Lock l : locks) if (l.opened) n++;
        return n;
    }

    private void finish(Outcome o) {
        outcome = o;
        stethoUntilMs = 0;
        boolean clear = o == Outcome.CLEAR;
        score = score(opened(), clear, (int) (timeLeftMs / 1000), mapMode ? (int) (escapeLeftMs / 1000) : 0, stats.escaped,
                Math.round(stats.maxSuspicion), stats.wrongCount, stats.keypadWrong, stats.hintCount, stats.stethoUsed);
        rankEntry = !demo && ranking.qualifies(score);   // 데모 기록은 랭킹에 넣지 않음
        initials.setLength(0);
        enter(Phase.RESULT);
        out.send(OutputCmd.piezo(clear ? Sound.CLEAR : o == Outcome.CAUGHT ? Sound.SIREN : Sound.FAIL));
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
        int flags = (stats.hintCount > 0 ? 1 : 0) | (stats.stethoUsed > 0 ? 2 : 0) | (difficulty.ordinal() << 3)
                | (mapMode ? 1 << 5 : 0) | (stats.escaped ? 1 << 6 : 0);
        int clearSec = outcome == Outcome.CLEAR ? (int) Math.min(0xFFFE, stats.playMs / 1000) : 0xFFFF;
        ranking.add(new Ranking.Entry(initials.toString(), opened(), clearSec, Math.round(stats.maxSuspicion), flags, score));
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

    /** 의심도 범위. 데모는 DEMO_SUSPICION_MAX까지만 (게이지는 오르지만 탈출 전에는 잡히지 않음). */
    private float clamp(float v) {
        float max = demo ? DEMO_SUSPICION_MAX : 100;
        return v < 0 ? 0 : v > max ? max : v;
    }

    // =====================================================================
    // 보드 출력 (§8.2)
    // =====================================================================

    private void refreshBoard() {
        int led = 0;
        if (inPlay()) {
            if (mapMode) {
                if (phase == Phase.ESCAPE || seen || watchingNow()) led = blink(250) ? 0xFF : 0;
                else led = (1 << (2 * mapLevel)) - 1;
            } else if (guard.watching()) led = blink(250) ? 0xFF : 0;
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

    private boolean escapeShown() { return phase == Phase.ESCAPE || (phase == Phase.PAUSED && pausedFrom == Phase.ESCAPE); }

    private String fndText() {
        switch (phase) {
            case PLAYING: case ESCAPE: case PAUSED: {
                if (mapMode) {
                    if (escapeShown()) return "E000" + two(Math.min(99, (escapeLeftMs + 999) / 1000));
                    long sec = (timeLeftMs + 999) / 1000;
                    return "" + opened() + "0" + two(sec / 60) + two(sec % 60);
                }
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
            case TITLE: return new String[] { "  SILENT  DIAL", "> " + titleMenu()[Math.min(menuIndex, titleMenu().length - 1)] };
            case HOW_TO: return new String[] { "HOW TO PLAY", "SEE THE SCREEN" };
            case RANKING: {
                if (ranking.entries().isEmpty()) return new String[] { "RANKING TOP 5", "NO RECORD" };
                Ranking.Entry e = ranking.entries().get(0);
                return new String[] { "RANKING TOP 5", "1 " + e.initials + "  " + e.score };
            }
            case DIFFICULTY: return new String[] { "SELECT LEVEL", "> " + Difficulty.values()[menuIndex].name() };
            case INTRO: return new String[] { (mapMode ? "THE WORKSHOP " : "THE VAULT ") + (introShot + 1) + "/" + IntroScript.of(mapMode).length,
                    "C:NEXT  D:SKIP" };
            case READY: return new String[] { "GET READY  " + Math.max(1, (READY_MS - (now - phaseStartMs) + 999) / 1000), "DON'T COVER CDS" };
            case PLAYING:
            case ESCAPE: {
                if (mapMode) return mapLcd();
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

    /** 맵 버전 LCD (§8.2). */
    private String[] mapLcd() {
        if (phase == Phase.ESCAPE) return new String[] { "!! ALARM !!", "RUN TO EXIT" };
        switch (mode) {
            case OPENING: return new String[] { locks[lockIndex].name + "  OPEN!", susBar() };
            case SAFE: {
                Lock l = locks[lockIndex];
                String h = safeHint(l);
                return new String[] { l.name + " " + enteredText() + (h.isEmpty() ? "" : " " + h), susBar() };
            }
            case KEYPAD: {
                StringBuilder b = new StringBuilder("KEYPAD  ");
                for (int i = 0; i < KEYPAD_LEN; i++) { if (i > 0) b.append(' '); b.append(i < keyEntered.size() ? '*' : '_'); }
                return new String[] { b.toString(), susBar() };
            }
            case INSPECT: {
                boolean rev = focus != null && revealed.contains(focus.id);
                MapHints.Hint h = focus != null ? hintSlots.get(focus.id) : null;
                long wait = (breathReadyAtMs - now + 999) / 1000;
                String l2 = rev ? (h != null && h.real ? "CLUE NOTED" : "NOTHING USEFUL")
                        : "inspect_dust".equals(focus.kind) ? (wait > 0 ? "BREATH " + wait + "s" : "BREATHE ON IT")
                        : lightCovered ? "TOO DARK" : "";
                return new String[] { englishName(focus), l2 };
            }
            case RADIO: {
                int f = 880 + dialValue;   // 0..99 → 88.0..97.9
                StringBuilder sig = new StringBuilder("SIG ");
                int cells = Math.round(radioSignal() * 8);
                for (int i = 0; i < 8; i++) sig.append(i < cells ? '#' : ' ');
                return new String[] { "RADIO  " + f / 10 + "." + f % 10 + " MHz", sig.toString() };
            }
            default: {
                List<MapHints.Hint> memos = memos();
                String l1 = memos.isEmpty() ? "NO CLUE YET" : memos.get((int) ((now / HINT_CYCLE_MS) % memos.size())).memo;
                return new String[] { l1, susBar() };
            }
        }
    }

    private List<MapHints.Hint> memos() {
        List<MapHints.Hint> l = new ArrayList<MapHints.Hint>();
        for (MapHints.Hint h : gained) if (h.memo != null) l.add(h);
        return l;
    }

    /** 금고 화면 LCD 1줄 끝: 지금 숫자에 해당하는 힌트 (없으면 다른 힌트). */
    private String safeHint(Lock l) {
        MapHints.Hint both = null, any = null;
        for (MapHints.Hint h : gained) {
            if (!l.name.equals(h.lock)) continue;
            if (h.digit == digitIndex) return h.body();
            if (h.digit < 0 && both == null) both = h;   // RELATION: 두 숫자 모두에 해당
            if (any == null) any = h;
        }
        return both != null ? both.body() : any != null ? any.body() : "";
    }

    static String englishName(MapData.Obj o) {
        if (o == null) return "";
        String id = o.id;
        if (id.equals("c_guard_desk")) return "GUARD DESK";
        if (id.equals("s_crate_note")) return "CRATE NOTE";
        if (id.equals("w_toolchest")) return "TOOL CHEST";
        int i = id.indexOf('_');
        String base = i == 1 ? id.substring(2) : id;
        return base.replace('_', ' ').toUpperCase(java.util.Locale.US);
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
        r.titleMenu = titleMenu();
        r.map = mapMode;
        r.lockCount = locks != null ? locks.length : SAFE_COUNT; r.lockIndex = lockIndex;
        if (locks != null && !locks[lockIndex].keypad) {
            Lock l = locks[lockIndex];
            r.digitIndex = digitIndex; r.digitCount = l.code.length;
            r.entered = l.entered.clone();
        } else {
            r.entered = new int[0];
        }
        r.dialValue = dialValue;
        r.lightCovered = lightCovered;
        r.suspicion = suspicion;
        r.timeLeftMs = timeLeftMs;
        r.timeLimitMs = (demo ? DEMO_TIME_SEC : mapMode ? difficulty.mapTimeSec : difficulty.timeLimitSec) * 1000L;
        r.demo = demo;
        boolean playing = inPlay() || phase == Phase.PAUSED;
        if (mapMode) {
            r.guardLevel = playing ? mapLevel : 0;
            r.watching = playing && (seen || watchingNow() || escapeShown());
        } else {
            r.guardLevel = playing ? guard.level() : 0;
            r.watching = playing && guard.watching();
        }
        r.stethoActive = stethoActive();
        r.stethoLeft = stethoLeft;
        r.stethoFrac = r.stethoActive ? (stethoUntilMs - now) / (float) STETHO_DURATION_MS : 0;
        r.hintText = hintText;
        r.readyLeftMs = phase == Phase.READY ? Math.max(0, READY_MS - (now - phaseStartMs)) : 0;
        r.phaseMs = now - phaseStartMs;
        if (phase == Phase.INTRO) { r.introShot = introShot; r.introShotMs = now - shotStartMs; }
        r.openingFrac = mode == Mode.OPENING ? Math.min(1f, (now - modeStartMs) / (float) OPENING_MS) : 0;
        r.outcome = outcome; r.score = score;
        r.rankEntry = rankEntry; r.initials = initials.toString(); r.currentLetter = currentLetter();
        r.ranking = new ArrayList<Ranking.Entry>(ranking.entries());
        r.led = lastLed; r.fnd = lastFnd; r.lcd1 = lastL1; r.lcd2 = lastL2;
        r.hintsUsed = stats.hintCount; r.escaped = stats.escaped;
        r.breathWaitMs = inPlay() ? Math.max(0, breathReadyAtMs - now) : 0;
        r.wrongs = stats.wrongCount + stats.keypadWrong; r.violations = stats.caughtCount;
        r.stethoNear = r.stethoActive && dialing() && !watchingNow() && locks != null && !locks[lockIndex].keypad
                ? Math.min(1f, profile().duty(distance()) / 45f) : 0;
        if (mapMode && room != null) mapSnapshot(r);
        return r;
    }

    private void mapSnapshot(RenderSnapshot r) {
        r.room = room; r.px = px; r.py = py; r.facing = facing; r.moving = moving;
        // 대표 경비원: 같은 방에 있는 첫 경비원, 없으면 '?'·'!'가 뜬 쪽 → 방 거리가 가까운 쪽 (RenderSnapshot 설명)
        int pi = 0, second = -1;
        boolean inRoom = false;
        float best = Float.MAX_VALUE;
        for (int i = 0; i < guardCount; i++) {
            MapGuard g = guards[i];
            if (room.equals(g.room)) {
                if (!inRoom) { inRoom = true; pi = i; } else if (second < 0) second = i;
                continue;
            }
            if (inRoom || guardCount == 1) continue;
            float d = map.roomDistance(g.room, g.x, g.y, room, px, py) - g.icon() * 100000f;
            if (d < best) { best = d; pi = i; }
        }
        MapGuard mguard = guards[pi];
        r.guardCount = guardCount; r.guardIdx = pi;
        r.guardVisible = inRoom;
        r.gx = mguard.x; r.gy = mguard.y; r.gDirDeg = mguard.dirDeg; r.gFacing = mguard.facing(); r.gMoving = mguard.moving;
        r.guardIcon = mguard.icon();
        if (second >= 0) {
            MapGuard g2 = guards[second];
            r.guard2Visible = true;
            r.g2x = g2.x; r.g2y = g2.y; r.g2DirDeg = g2.dirDeg; r.g2Facing = g2.facing(); r.g2Moving = g2.moving;
            r.guard2Icon = g2.icon();
        }
        if (demo && tutText != null && (phase == Phase.PLAYING || phase == Phase.ESCAPE)) {
            r.tutorial = tutText; r.tutStep = tutStep; r.tutSteps = DEMO_STEPS;
            MapData.Obj t = tutObjId != null ? map.get(tutObjId) : null;
            if (t != null && t.room.equals(room)) { r.tutTarget = true; r.tutX = t.cx(); r.tutY = t.cy(); r.tutObj = t.id; }
        }
        r.seen = seen;
        r.escape = escapeShown();
        r.escapeLeftMs = escapeLeftMs;
        r.stethoOwned = stethoOwned; r.keypadOpen = keypadOpen;
        r.toast = toast != null && now < toastUntilMs ? toast : null;
        r.fade = Math.max(0, 1 - (now - doorFadeMs) / (float) DOOR_FADE_MS);
        if (mode == Mode.MAP) {
            MapData.Obj o = nearestInteractable();
            if (o != null) {
                r.iconObj = o.id; r.iconName = englishName(o);
                r.iconKind = o.kind.startsWith("safe") ? "safe" : o.kind.equals("keypad_door") ? "keypad" : "inspect";
                r.iconX = o.cx(); r.iconY = o.y;
            } else if (phase == Phase.ESCAPE) {
                for (MapData.Obj e : map.in(room)) if ("exit".equals(e.kind)) {
                    r.iconObj = e.id; r.iconKind = "exit"; r.iconX = e.cx(); r.iconY = e.y - 20;
                }
            }
        }
        if (focus != null) {
            r.focusId = focus.id; r.focusKind = focus.kind;
            r.focusName = englishName(focus);
            r.focusDust = "inspect_dust".equals(focus.kind);
            r.focusRevealed = revealed.contains(focus.id);
            MapHints.Hint h = hintSlots.get(focus.id);
            r.focusDecoy = h != null && !h.real;
            r.focusText = r.focusRevealed && h != null ? h.text : null;
            r.focusSpot = map.spots.get(focus.inspect != null ? focus.inspect : focus.id);
            if (r.focusDust) {
                if (!r.focusRevealed) r.dustAlpha = 1;
                else if (dustStartMs >= 0) r.dustAlpha = Math.max(0, 1 - (now - dustStartMs) / (float) DUST_CLEAR_MS);
                else r.dustAlpha = 0;
            }
        }
        if (locks != null) r.safeName = lockIndex == 2 ? "safe_main" : "safe_small";
        for (MapHints.Hint h : hintSlots.values()) if (h.real) r.hintsTotal++;
        if (mode == Mode.KEYPAD) {
            r.keypadEntered = new int[keyEntered.size()];
            for (int i = 0; i < keyEntered.size(); i++) r.keypadEntered[i] = keyEntered.get(i);
            if (!lightCovered && KEYPAD_ENABLED) for (int k : locks[1].code) r.smudgeMask |= 1 << k;
        }
        if (mode == Mode.RADIO) {
            r.radioSignal = radioSignal();
            r.radioHold = radioHoldMs < 0 ? 0 : Math.min(1f, (now - radioHoldMs) / (float) RADIO_HOLD_MS);
        }
        if (now < patrolShowUntilMs) {
            List<float[]> segs = patrolSegs.get(room);
            if (segs != null) {
                r.patrolSegs = new float[segs.size() * 4];
                for (int i = 0; i < segs.size(); i++) System.arraycopy(segs.get(i), 0, r.patrolSegs, i * 4, 4);
            }
        }
        int n = 0;
        for (Noise z : noises) if (z.room.equals(room)) n++;
        if (n > 0) {
            r.noises = new float[n * 4];
            int i = 0;
            for (Noise z : noises) if (z.room.equals(room)) {
                r.noises[i++] = z.x; r.noises[i++] = z.y; r.noises[i++] = z.radius;
                r.noises[i++] = Math.min(1f, (now - z.t) / (float) NOISE_SHOW_MS);
            }
        }
    }

    // 테스트용
    Lock lockForTest(int i) { return locks[i]; }
    CycleGuard guardForTest() { return guard; }
    MapGuard mapGuardForTest() { return guards[0]; }
    MapGuard mapGuardForTest(int i) { return guards[i]; }
    int guardCountForTest() { return guardCount; }
    Stats statsForTest() { return stats; }
    long seedForTest() { return seed; }
    int radioTargetForTest() { return radioTarget; }
    Map<String, MapHints.Hint> hintsForTest() { return hintSlots; }
    float[] playerForTest() { return new float[] { px, py }; }
    String roomForTest() { return room; }
    void placeForTest(String r, float x, float y) { room = r; px = x; py = y; }
    float suspicionForTest() { return suspicion; }
}
